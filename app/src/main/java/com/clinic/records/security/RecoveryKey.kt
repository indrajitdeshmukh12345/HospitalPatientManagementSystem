package com.clinic.records.security

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 160 random bits that lock every backup. Written on paper as nine groups of four, using letters and
 * digits that are hard to mix up. The last group is a checksum, so a copying mistake is caught.
 */
class RecoveryKey(val bytes: ByteArray) {
    init { require(bytes.size == SIZE) }

    val text: String get() = encode(bytes + checksum(bytes)).take(LENGTH).chunked(4).joinToString("-")

    override fun equals(other: Any?) = other is RecoveryKey && MessageDigest.isEqual(bytes, other.bytes)
    override fun hashCode() = bytes.contentHashCode()
    override fun toString() = "RecoveryKey(hidden)"

    companion object {
        private const val SIZE = 20
        const val LENGTH = 36
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

        fun generate() = RecoveryKey(ByteArray(SIZE).also { SecureRandom().nextBytes(it) })

        /** Null when the text is not a valid key, for example after a copying mistake. */
        fun parse(typed: String): RecoveryKey? {
            val clean = typed.uppercase().filterNot { it.isWhitespace() || it == '-' }
                .replace('O', '0').replace('I', '1').replace('L', '1')
            if (clean.length != LENGTH || clean.any { it !in ALPHABET }) return null
            val bits = clean.take(32).map { ALPHABET.indexOf(it) }
            val bytes = ByteArray(SIZE)
            bits.forEachIndexed { i, v ->
                for (b in 0 until 5) if (v shr (4 - b) and 1 == 1) {
                    val at = i * 5 + b
                    bytes[at / 8] = (bytes[at / 8].toInt() or (0x80 shr (at % 8))).toByte()
                }
            }
            return RecoveryKey(bytes).takeIf { it.text.replace("-", "") == clean }
        }

        private fun checksum(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).copyOf(5)

        private fun encode(b: ByteArray): String = buildString {
            for (i in 0 until b.size * 8 / 5) {
                var v = 0
                for (k in 0 until 5) {
                    val at = i * 5 + k
                    v = v shl 1 or (b[at / 8].toInt() shr (7 - at % 8) and 1)
                }
                append(ALPHABET[v])
            }
        }
    }
}
