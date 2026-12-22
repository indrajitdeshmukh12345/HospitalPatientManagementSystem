package com.clinic.records

import android.content.Context
import androidx.room.Room
import com.clinic.records.data.ClinicDatabase
import com.clinic.records.security.SecretBox
import com.clinic.records.security.Vault
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

fun memoryDb(context: Context): ClinicDatabase =
    Room.inMemoryDatabaseBuilder(context, ClinicDatabase::class.java).allowMainThreadQueries().build()

/** Stands in for Android's secure hardware. */
class FakeSecretBox : SecretBox {
    private val key = SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "AES")
    override fun seal(plain: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, key); iv + doFinal(plain) }
    override fun open(sealed: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12)); doFinal(sealed, 12, sealed.size - 12)
    }
}

class TestApp : ClinicApp() {
    override fun createVault() = Vault(getSharedPreferences("vault", MODE_PRIVATE), FakeSecretBox())
    override fun openDatabase() = memoryDb(this)
}
