package com.clinic.records

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.clinic.records.backup.BackupCrypto
import com.clinic.records.backup.BackupFile
import com.clinic.records.backup.BackupState
import com.clinic.records.backup.BackupStatus
import com.clinic.records.backup.BadBackupException
import com.clinic.records.data.ClinicRepository
import com.clinic.records.data.Patient
import com.clinic.records.data.Prescription
import com.clinic.records.data.VisitContent
import com.clinic.records.data.Vitals
import com.clinic.records.security.PinResult
import com.clinic.records.security.RecoveryKey
import com.clinic.records.security.Vault
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class)
class RecordsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var clock = 1_000L
    private val db = memoryDb(context)
    private val repo = ClinicRepository(db, now = { clock })
    @After fun close() = db.close()

    private suspend fun add(name: String, phone: String = "", allergies: String = "") =
        repo.savePatient(Patient(name = name, phone = phone, allergies = allergies, sex = "F", birthEpochDay = 0, createdAt = 0, updatedAt = 0))

    private suspend fun names(q: String) = repo.search(q).first().map { it.patient.name }

    private val fever = VisitContent("Fever", Vitals("120", "80"), "Viral fever", listOf(Prescription("Paracetamol", "500 mg", "3 times a day", 3)), "ताप", 20_000)

    @Test fun `search finds any word of a name and any part of a phone number`() = runBlocking {
        add("Asha Patil", "+91 98220 14821"); add("Ramesh Patil", "9822014821"); add("Kiran 100% Joshi"); add("आशा पाटील")
        assertEquals(listOf("Asha Patil", "Ramesh Patil"), names("pati"))
        assertEquals(listOf("Asha Patil"), names("patil ash"))
        assertEquals(listOf("Asha Patil"), names("  ASHA  pat "))
        assertEquals(emptyList<String>(), names("atil"))
        assertEquals(listOf("Asha Patil", "Ramesh Patil"), names("4821"))
        assertEquals(2, names("+91 98220 14821").size)
        assertEquals(listOf("Kiran 100% Joshi"), names("100%"  + " jo"))
        assertEquals(emptyList<String>(), names("%a"))
        assertEquals(listOf("आशा पाटील"), names("पाटी"))
        assertEquals(4, names("").size)
    }

    @Test fun `a shared phone number is found however it is written`() = runBlocking {
        val asha = add("Asha", "+91 98220 14821")
        assertEquals(listOf("Asha"), repo.othersWithPhone("098220-14821", 0).map { it.name })
        assertTrue(repo.othersWithPhone("9822014821", asha).isEmpty())
        add("No phone"); assertTrue(repo.othersWithPhone("", 0).isEmpty())
    }

    @Test fun `saving removes the draft and correcting keeps the earlier version`() = runBlocking {
        val p = add("Asha")
        repo.saveDraft(p, 0, fever)
        assertEquals(fever, VisitContent.fromJson(repo.dao.draft(p, 0)!!.contentJson))
        val v = repo.saveVisit(p, 0, fever)
        assertEquals(null, repo.dao.draft(p, 0))

        clock = 2_000
        repo.saveVisit(p, v, fever.copy(diagnosis = "Dengue"))
        repo.saveVisit(p, v, fever.copy(diagnosis = "Dengue"))
        val saved = repo.dao.visit(v)!!
        assertEquals(1_000L, saved.visitedAt)
        assertEquals(1, saved.corrections)
        assertEquals("Dengue", VisitContent.fromJson(saved.contentJson).diagnosis)
        assertEquals(fever, VisitContent.fromJson(repo.dao.versions(v).single().contentJson))
    }

    @Test fun `an unconfirmed medicine or a visit of another patient cannot be saved`() {
        runBlocking {
            val a = add("A"); val b = add("B")
            val v = repo.saveVisit(a, 0, fever)
            val copied = repo.lastPrescription(a, 0)
            assertFalse(copied.single().confirmed)
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.saveVisit(a, 0, fever.copy(medicines = copied)) } }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.saveVisit(b, v, fever) } }
            assertEquals(1, repo.dao.visitCount())
        }
    }

    @Test fun `new medicines and strengths are remembered`() = runBlocking {
        repo.addStarterLists()
        val p = add("Asha")
        repo.saveVisit(p, 0, fever.copy(medicines = listOf(Prescription("paracetamol", "125 mg"), Prescription("Newmed", "1 mg"))))
        assertTrue("125 mg" in repo.dao.medicineNamed("Paracetamol")!!.strengthList)
        assertEquals(1, repo.dao.medicineNamed("newmed")!!.timesUsed)
    }

    @Test fun `a backup restores everything on another tablet`() = runBlocking {
        repo.addStarterLists()
        repeat(700) { i -> val p = add("Patient $i", "98220$i"); repo.saveVisit(p, 0, fever.copy(notes = "note $i")) }
        repo.saveVisit(5, 5, fever.copy(notes = "corrected"))
        repo.saveDraft(6, 0, fever)
        val key = RecoveryKey.generate()
        val file = ByteArrayOutputStream().also { BackupFile.write(db, it, key, 42) }.toByteArray()
        assertFalse(String(file, Charsets.ISO_8859_1).contains("Patient"))

        val other = memoryDb(context)
        val summary = BackupFile.restore(other, ByteArrayInputStream(file), RecoveryKey.parse(key.text)!!)
        assertEquals(700, summary.patients); assertEquals(700, summary.visits); assertEquals(42L, summary.createdAt)
        val a = db.dao(); val b = other.dao()
        assertEquals(a.patientPage(0, 9999), b.patientPage(0, 9999))
        assertEquals(a.visitPage(0, 9999), b.visitPage(0, 9999))
        assertEquals(a.versionPage(0, 9999), b.versionPage(0, 9999)); assertEquals(1, b.versionPage(0, 9999).size)
        assertEquals(a.allDrafts(), b.allDrafts())
        assertEquals(a.allMedicines().toSet(), b.allMedicines().toSet())
        assertEquals(a.allQuickPicks().toSet(), b.allQuickPicks().toSet())
        // A second restore must not mix two sets of patients.
        assertThrows(IllegalStateException::class.java) { runBlocking { BackupFile.restore(other, ByteArrayInputStream(file), key) } }
        other.close()
    }

    @Test fun `a wrong key or damaged backup is refused and leaves nothing behind`() {
        runBlocking {
            repeat(50) { add("Patient $it") }
            val key = RecoveryKey.generate()
            val good = ByteArrayOutputStream().also { BackupFile.write(db, it, key, 1) }.toByteArray()
            val other = memoryDb(context)
            fun refused(bytes: ByteArray, k: RecoveryKey = key) {
                assertThrows(BadBackupException::class.java) { runBlocking { BackupFile.restore(other, ByteArrayInputStream(bytes), k) } }
                assertEquals(0, runBlocking { other.dao().patientCount() })
            }
            refused(good, RecoveryKey.generate())
            refused(good.copyOf(good.size - 1))
            refused(good.clone().also { it[good.size / 2] = (it[good.size / 2] + 1).toByte() })
            refused(ByteArray(0)); refused("not a backup at all, just text".toByteArray())
            other.close()
        }
    }

    @Test fun `encryption handles every size and notices a missing or swapped chunk`() {
        val key = RecoveryKey.generate()
        val chunk = 64 * 1024
        fun enc(b: ByteArray) = ByteArrayOutputStream().also { o -> BackupCrypto.encrypt(o, key).use { it.write(b) } }.toByteArray()
        fun dec(b: ByteArray) = BackupCrypto.decrypt(ByteArrayInputStream(b), key).readBytes()
        listOf(0, 1, chunk - 1, chunk, chunk + 1, 3 * chunk).forEach { n ->
            val plain = ByteArray(n) { (it * 31).toByte() }
            assertArrayEquals(plain, dec(enc(plain)))
        }
        val three = enc(ByteArray(3 * chunk) { it.toByte() })
        val sealed = chunk + 16
        assertThrows(BadBackupException::class.java) { dec(three.copyOf(24 + 2 * sealed)) }
        val swapped = three.copyOf(24) + three.copyOfRange(24 + sealed, 24 + 2 * sealed) + three.copyOfRange(24, 24 + sealed) + three.copyOfRange(24 + 2 * sealed, three.size)
        assertThrows(BadBackupException::class.java) { dec(swapped) }
    }

    @Test fun `wrong PINs lead to longer and longer pauses`() {
        var now = 1_000_000L
        val prefs = context.getSharedPreferences("v", 0)
        val vault = Vault(prefs, FakeSecretBox()) { now }
        vault.setPin("4821")
        assertEquals(PinResult.Ok, vault.checkPin("4821"))
        repeat(4) { assertEquals(PinResult.Wrong(4 - it), vault.checkPin("0000")) }
        assertEquals(PinResult.Wait(30), vault.checkPin("0000"))
        assertEquals(PinResult.Wait(30), vault.checkPin("4821"))
        now += 30_000
        assertEquals(PinResult.Wait(60), vault.checkPin("0000"))
        now += 60_000
        assertEquals(PinResult.Ok, vault.checkPin("4821"))
        assertArrayEquals(vault.databaseKey(), vault.databaseKey())
        assertFalse(prefs.all.toString().contains("4821"))
    }

    @Test fun `records written during a backup still count as new, and are overdue after two days`() {
        var now = 1_000L
        val state = BackupState(context.getSharedPreferences("b", 0)) { now }
        assertFalse(state.status.value.hasNewRecords)
        state.recordsChanged()
        val version = state.dataVersion
        state.recordsChanged()
        state.succeeded(version, now)
        assertTrue(state.status.value.hasNewRecords)
        assertFalse(state.status.value.isOverdue(now))
        assertTrue(state.status.value.isOverdue(now + BackupStatus.OVERDUE_MS + 1))
        state.succeeded(state.dataVersion, now)
        assertFalse(state.status.value.isOverdue(now + 99 * BackupStatus.OVERDUE_MS))
    }
}
