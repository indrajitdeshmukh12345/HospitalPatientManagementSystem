package com.clinic.records.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/** The only place that writes records. [onChange] runs after every write, so backup knows there is something new. */
class ClinicRepository(
    private val db: ClinicDatabase,
    private val now: () -> Long = System::currentTimeMillis,
    private val onChange: () -> Unit = {},
) {
    val dao = db.dao()

    fun search(query: String): Flow<List<PatientRow>> {
        val digits = query.filter { it.isAsciiDigit() }
        if (query.isBlank()) return dao.recentPatients()
        if (digits.isNotEmpty() && query.none { it.isLetter() }) return dao.searchByPhone(phoneKey(digits))
        val words = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).map(::escapeLike)
        return dao.searchByName(words.first(), words.getOrElse(1) { "" })
    }

    suspend fun othersWithPhone(phone: String, exceptId: Long): List<Patient> {
        val key = phoneKey(phone)
        return if (key.length < 7) emptyList() else dao.patientsWithPhone(key, exceptId)
    }

    suspend fun savePatient(patient: Patient): Long {
        val time = now()
        val clean = patient.copy(
            name = patient.name.trim().replace(Regex("\\s+"), " "),
            phone = patient.phone.trim(),
            phoneDigits = phoneKey(patient.phone),
            searchName = " " + patient.name.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " "),
            allergies = patient.allergies.trim(),
            conditions = patient.conditions.trim(),
            createdAt = if (patient.id == 0L) time else patient.createdAt,
            updatedAt = time,
        )
        require(clean.name.isNotEmpty()) { "A patient needs a name" }
        val id = if (clean.id == 0L) dao.insertPatient(clean) else clean.id.also { dao.updatePatient(clean) }
        onChange()
        return id
    }

    suspend fun saveDraft(patientId: Long, visitId: Long, content: VisitContent) {
        if (content.isBlank) dao.deleteDraft(patientId, visitId)
        else dao.upsertDraft(Draft(patientId, visitId, content.toJson(), now()))
        onChange()
    }

    /** Saves a new visit, or a correction when [visitId] is not 0, and removes the draft in the same step. */
    suspend fun saveVisit(patientId: Long, visitId: Long, content: VisitContent): Long {
        val problems = VisitRules.check(content).blocking
        require(problems.isEmpty()) { problems.joinToString(" ") }
        val time = now()
        val savedId = db.withTransaction {
            val id = if (visitId == 0L) {
                dao.insertVisit(Visit(patientId = patientId, visitedAt = time, contentJson = content.toJson(), updatedAt = time))
            } else {
                val old = requireNotNull(dao.visit(visitId)) { "The visit being corrected no longer exists" }
                require(old.patientId == patientId) { "The visit belongs to another patient" }
                if (VisitContent.fromJson(old.contentJson) != content) {
                    dao.insertVersion(VisitVersion(visitId = old.id, contentJson = old.contentJson, writtenAt = old.updatedAt, replacedAt = time))
                    dao.updateVisit(old.copy(contentJson = content.toJson(), updatedAt = time, corrections = old.corrections + 1))
                }
                visitId
            }
            content.medicines.forEach { rememberMedicine(it) }
            dao.deleteDraft(patientId, visitId)
            id
        }
        onChange()
        return savedId
    }

    /** The newest earlier visit that has medicines, marked unconfirmed so each one must be checked again. */
    suspend fun lastPrescription(patientId: Long, exceptVisitId: Long): List<Prescription> =
        dao.visitsOnce(patientId).asSequence()
            .filter { it.id != exceptVisitId }
            .map { VisitContent.fromJson(it.contentJson).medicines }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
            .map { it.copy(confirmed = false) }

    private suspend fun rememberMedicine(p: Prescription) {
        val known = dao.medicineNamed(p.name.trim())
        if (known == null) {
            dao.insertMedicines(listOf(Medicine(name = p.name.trim(), strengths = p.strength.trim(), timesUsed = 1)))
        } else {
            val strengths = known.strengthList
            val merged = if (p.strength.isBlank() || strengths.any { it.equals(p.strength.trim(), true) }) strengths else strengths + p.strength.trim()
            dao.updateMedicine(known.copy(strengths = merged.joinToString("|"), timesUsed = known.timesUsed + 1))
        }
    }

    suspend fun saveMedicine(medicine: Medicine) {
        val clean = medicine.copy(name = medicine.name.trim(), strengths = medicine.strengthList.joinToString("|"))
        if (clean.name.isEmpty()) return
        val existing = dao.medicineNamed(clean.name)
        when {
            existing != null -> dao.updateMedicine(existing.copy(strengths = clean.strengths))
            clean.id == 0L -> dao.insertMedicines(listOf(clean))
            else -> dao.updateMedicine(clean)
        }
        onChange()
    }

    suspend fun deleteMedicine(medicine: Medicine) { dao.deleteMedicine(medicine); onChange() }

    suspend fun addQuickPick(kind: String, text: String) {
        if (text.isBlank()) return
        dao.insertQuickPicks(listOf(QuickPick(kind = kind, text = text.trim(), position = dao.nextPosition(kind))))
        onChange()
    }

    suspend fun deleteQuickPick(pick: QuickPick) { dao.deleteQuickPick(pick); onChange() }

    suspend fun addStarterLists() = db.withTransaction {
        dao.insertQuickPicks(StarterLists.complaints.mapIndexed { i, t -> QuickPick(kind = QuickPick.COMPLAINT, text = t, position = i) })
        dao.insertQuickPicks(StarterLists.diagnoses.mapIndexed { i, t -> QuickPick(kind = QuickPick.DIAGNOSIS, text = t, position = i) })
        dao.insertMedicines(StarterLists.medicines.map { (name, strengths) -> Medicine(name = name, strengths = strengths) })
    }

    companion object {
        private fun Char.isAsciiDigit() = this in '0'..'9'
        fun phoneKey(phone: String): String = phone.filter { it.isAsciiDigit() }.takeLast(10)
        private fun escapeLike(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

        /** Orders matches by names that start with the typed text, then by how often the doctor uses them. */
        fun matchMedicines(all: List<Medicine>, typed: String): List<Medicine> {
            val q = typed.trim().lowercase(Locale.ROOT)
            if (q.isEmpty()) return all.filter { it.timesUsed > 0 }.sortedByDescending { it.timesUsed }.take(12)
            val exact = all.filter { it.name.lowercase(Locale.ROOT).contains(q) }
            if (exact.isEmpty()) return soundsLike(all, q)
            return exact.sortedWith(
                    compareByDescending<Medicine> { it.name.lowercase(Locale.ROOT).startsWith(q) }
                        .thenByDescending { it.timesUsed }.thenBy { it.name },
                ).take(12)
        }

        /**
         * Finds medicines whose name is spelled nearly like something in [q]. Used for typing slips and
         * for speech, where a name may be misheard or sit inside a longer sentence. These are only
         * suggestions: the doctor always taps the right one.
         */
        private fun soundsLike(all: List<Medicine>, q: String): List<Medicine> {
            val words = q.split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
            val spoken = (words + words.zipWithNext { a, b -> a + b }).filter { it.length >= 4 }
            return all.map { m ->
                val parts = m.name.lowercase(Locale.ROOT).split(Regex("[^\\p{L}]+")).filter { it.length >= 4 }
                m to (parts.maxOfOrNull { p -> spoken.maxOfOrNull { likeness(it, p) } ?: 0.0 } ?: 0.0)
            }.filter { it.second >= 0.65 }
                .sortedWith(compareByDescending<Pair<Medicine, Double>> { it.second }.thenByDescending { it.first.timesUsed })
                .map { it.first }.take(6)
        }

        /** 1.0 for the same word, falling with every letter that has to be changed, added or removed. */
        private fun likeness(a: String, b: String): Double {
            var row = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val next = IntArray(b.length + 1)
                next[0] = i
                for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                row = next
            }
            return 1.0 - row[b.length].toDouble() / maxOf(a.length, b.length)
        }

        /** Puts a strength first when its number was typed or said, as in "paracetamol 650". */
        fun orderStrengths(strengths: List<String>, typed: String): List<String> {
            val numbers = Regex("\\d+(\\.\\d+)?").findAll(typed).map { it.value }.toSet()
            return strengths.sortedByDescending { s -> Regex("\\d+(\\.\\d+)?").find(s)?.value in numbers }
        }
    }
}
