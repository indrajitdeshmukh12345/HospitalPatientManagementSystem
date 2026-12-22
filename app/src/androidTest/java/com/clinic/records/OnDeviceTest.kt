package com.clinic.records

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.clinic.records.data.ClinicDatabase
import com.clinic.records.data.ClinicRepository
import com.clinic.records.data.Patient
import com.clinic.records.data.VisitContent
import com.clinic.records.security.KeystoreSecretBox
import com.clinic.records.security.PinResult
import com.clinic.records.security.Vault
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Checks the two parts that only exist on a real device: SQLCipher and Android's key store. Erases the debug app's data. */
@RunWith(AndroidJUnit4::class)
class OnDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before fun clean() { context.deleteDatabase(ClinicDatabase.FILE); context.getSharedPreferences("t", 0).edit().clear().commit() }

    @Test fun records_are_encrypted_on_disk_and_open_again_with_the_same_key() = runBlocking {
        val vault = Vault(context.getSharedPreferences("t", 0), KeystoreSecretBox("test"))
        val db = ClinicDatabase.openEncrypted(context, vault.databaseKey())
        val repo = ClinicRepository(db)
        repo.addStarterLists()
        val p = repo.savePatient(Patient(name = "Asha Patil", createdAt = 0, updatedAt = 0))
        repo.saveVisit(p, 0, VisitContent("Fever"))
        db.close()

        val raw = context.getDatabasePath(ClinicDatabase.FILE).readBytes()
        assertFalse(String(raw, Charsets.ISO_8859_1).contains("Asha"))
        assertFalse(String(raw, Charsets.ISO_8859_1).startsWith("SQLite format"))

        val again = ClinicDatabase.openEncrypted(context, Vault(context.getSharedPreferences("t", 0), KeystoreSecretBox("test")).databaseKey())
        assertEquals("Asha Patil", ClinicRepository(again).search("pat").first().single().patient.name)
        again.close()

        val wrong = ClinicDatabase.openEncrypted(context, ByteArray(32))
        assertThrows(Exception::class.java) { runBlocking { wrong.dao().patientCount() } }
        wrong.close()
    }

    @Test fun pin_and_keys_survive_a_restart() {
        val prefs = context.getSharedPreferences("t", 0)
        val a = Vault(prefs, KeystoreSecretBox("test")).apply { setPin("4821") }
        val b = Vault(prefs, KeystoreSecretBox("test"))
        assertArrayEquals(a.databaseKey(), b.databaseKey())
        assertEquals(PinResult.Ok, b.checkPin("4821"))
        assertEquals(PinResult.Wrong(4), b.checkPin("1111"))
    }
}
