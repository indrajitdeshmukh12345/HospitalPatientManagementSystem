package com.clinic.records.backup

import androidx.room.withTransaction
import com.clinic.records.data.AppJson
import com.clinic.records.data.ClinicDatabase
import com.clinic.records.data.Draft
import com.clinic.records.data.Medicine
import com.clinic.records.data.Patient
import com.clinic.records.data.QuickPick
import com.clinic.records.data.Visit
import com.clinic.records.data.VisitVersion
import com.clinic.records.security.RecoveryKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** One line of a backup. The JSON is compressed, then encrypted by [BackupCrypto]. */
@Serializable
private sealed interface Line {
    @Serializable @SerialName("start") data class Start(val format: Int, val createdAt: Long) : Line
    @Serializable @SerialName("patient") data class P(val v: Patient) : Line
    @Serializable @SerialName("visit") data class V(val v: Visit) : Line
    @Serializable @SerialName("version") data class Ver(val v: VisitVersion) : Line
    @Serializable @SerialName("draft") data class D(val v: Draft) : Line
    @Serializable @SerialName("pick") data class Q(val v: QuickPick) : Line
    @Serializable @SerialName("medicine") data class M(val v: Medicine) : Line
    @Serializable @SerialName("end") data class End(val patients: Int, val visits: Int) : Line
}

data class BackupSummary(val patients: Int, val visits: Int, val createdAt: Long)

object BackupFile {
    private const val FORMAT = 1
    private const val PAGE = 300

    /** Writes one consistent picture of all records and closes [out]. */
    suspend fun write(db: ClinicDatabase, out: OutputStream, key: RecoveryKey, now: Long): BackupSummary {
        val dao = db.dao()
        var patients = 0
        var visits = 0
        GZIPOutputStream(BackupCrypto.encrypt(out, key)).bufferedWriter().use { w ->
            fun put(line: Line) { w.write(AppJson.encodeToString(Line.serializer(), line)); w.write("\n") }
            db.withTransaction {
                put(Line.Start(FORMAT, now))
                var after = 0L
                while (true) {
                    val page = dao.patientPage(after, PAGE).ifEmpty { break }
                    page.forEach { put(Line.P(it)); patients++ }
                    after = page.last().id
                }
                after = 0
                while (true) {
                    val page = dao.visitPage(after, PAGE).ifEmpty { break }
                    page.forEach { put(Line.V(it)); visits++ }
                    after = page.last().id
                }
                after = 0
                while (true) {
                    val page = dao.versionPage(after, PAGE).ifEmpty { break }
                    page.forEach { put(Line.Ver(it)) }
                    after = page.last().id
                }
                dao.allDrafts().forEach { put(Line.D(it)) }
                dao.allQuickPicks().forEach { put(Line.Q(it)) }
                dao.allMedicines().forEach { put(Line.M(it)) }
                put(Line.End(patients, visits))
            }
        }
        return BackupSummary(patients, visits, now)
    }

    /**
     * Restores into a database that has no patients. Any problem undoes everything, so a damaged
     * file can never leave half of the records behind.
     */
    suspend fun restore(db: ClinicDatabase, input: InputStream, key: RecoveryKey): BackupSummary {
        val dao = db.dao()
        val lines = try {
            GZIPInputStream(BackupCrypto.decrypt(input, key)).bufferedReader()
        } catch (e: BadBackupException) {
            input.close(); throw e
        }
        return lines.use { reader ->
            db.withTransaction {
                check(dao.patientCount() == 0) { "This tablet already has patient records." }
                dao.clearQuickPicks()
                dao.clearMedicines()
                var start: Line.Start? = null
                var end: Line.End? = null
                while (true) {
                    val text = reader.readLine() ?: break
                    when (val line = AppJson.decodeFromString(Line.serializer(), text)) {
                        is Line.Start -> {
                            if (line.format > FORMAT) throw BadBackupException("This backup was made by a newer version of the app. Update the app first.")
                            start = line
                        }
                        is Line.P -> dao.insertPatient(line.v)
                        is Line.V -> dao.insertVisit(line.v)
                        is Line.Ver -> dao.insertVersion(line.v)
                        is Line.D -> dao.upsertDraft(line.v)
                        is Line.Q -> dao.insertQuickPicks(listOf(line.v))
                        is Line.M -> dao.insertMedicines(listOf(line.v))
                        is Line.End -> end = line
                    }
                }
                val first = start ?: throw BadBackupException("The backup file is empty.")
                val last = end ?: throw BadBackupException("The backup file is incomplete.")
                if (dao.patientCount() != last.patients || dao.visitCount() != last.visits) {
                    throw BadBackupException("The backup file is missing some records.")
                }
                BackupSummary(last.patients, last.visits, first.createdAt)
            }
        }
    }
}
