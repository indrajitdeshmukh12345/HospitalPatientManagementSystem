package com.clinic.records.security

import android.content.SharedPreferences
import androidx.core.content.edit
import com.clinic.records.voice.VoiceAccount
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

sealed interface PinResult {
    data object Ok : PinResult
    data class Wrong(val triesLeft: Int) : PinResult
    data class Wait(val seconds: Long) : PinResult
}

/**
 * Holds the database key, the recovery key and the PIN check, each sealed by [box].
 *
 * The PIN decides who may use the app. It does not encrypt the records: the database key is sealed
 * by the tablet's hardware, so the daily backup can still run while the app is locked.
 */
class Vault(
    private val prefs: SharedPreferences,
    private val box: SecretBox,
    private val now: () -> Long = System::currentTimeMillis,
) {
    val isSetUp: Boolean get() = prefs.getBoolean("setUp", false)

    fun databaseKey(): ByteArray = get("dbKey") ?: ByteArray(32).also { SecureRandom().nextBytes(it); put("dbKey", it) }

    var recoveryKey: RecoveryKey?
        get() = get("recoveryKey")?.let(::RecoveryKey)
        set(value) = put("recoveryKey", requireNotNull(value).bytes)

    /** The clinic's own Cloudflare account. It stays on this tablet and is not part of a backup. */
    var voiceAccount: VoiceAccount?
        get() {
            val id = get("voiceId") ?: return null
            val token = get("voiceToken") ?: return null
            return VoiceAccount(String(id), String(token))
        }
        set(value) {
            if (value == null) prefs.edit(commit = true) { remove("voiceId"); remove("voiceToken") }
            else { put("voiceId", value.accountId.toByteArray()); put("voiceToken", value.token.toByteArray()) }
        }

    fun finishSetup() = prefs.edit(commit = true) { putBoolean("setUp", true) }

    fun setPin(pin: String) {
        require(isValidPin(pin))
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        put("pin", salt + stretch(pin, salt))
        prefs.edit(commit = true) { putInt("wrong", 0); putLong("lockedUntil", 0) }
    }

    fun checkPin(pin: String): PinResult {
        val wait = secondsLocked()
        if (wait > 0) return PinResult.Wait(wait)
        val stored = get("pin") ?: error("No PIN has been set")
        val salt = stored.copyOf(16)
        // Counted before the answer is known, so stopping the app cannot give free tries.
        val wrong = prefs.getInt("wrong", 0) + 1
        prefs.edit(commit = true) { putInt("wrong", wrong) }
        if (MessageDigest.isEqual(stored.copyOfRange(16, stored.size), stretch(pin, salt))) {
            prefs.edit(commit = true) { putInt("wrong", 0); putLong("lockedUntil", 0) }
            return PinResult.Ok
        }
        if (wrong < FREE_TRIES) return PinResult.Wrong(FREE_TRIES - wrong)
        val delay = (30L shl minOf(wrong - FREE_TRIES, 5)).coerceAtMost(900)
        prefs.edit(commit = true) { putLong("lockedUntil", now() + delay * 1000) }
        return PinResult.Wait(delay)
    }

    fun secondsLocked(): Long {
        val left = prefs.getLong("lockedUntil", 0) - now()
        return if (left <= 0) 0 else (left + 999) / 1000
    }

    private fun put(name: String, value: ByteArray) =
        prefs.edit(commit = true) { putString(name, Base64.getEncoder().encodeToString(box.seal(value))) }

    private fun get(name: String): ByteArray? =
        prefs.getString(name, null)?.let { box.open(Base64.getDecoder().decode(it)) }

    companion object {
        const val FREE_TRIES = 5
        fun isValidPin(pin: String) = pin.length in 4..8 && pin.all { it in '0'..'9' }

        private fun stretch(pin: String, salt: ByteArray): ByteArray =
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(PBEKeySpec(pin.toCharArray(), salt, 60_000, 256)).encoded
    }
}
