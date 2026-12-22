package com.clinic.records.backup

import com.clinic.records.security.RecoveryKey
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class BadBackupException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * File layout: 8-byte magic, 16-byte random salt, then AES-256-GCM chunks of up to 64 KB.
 *
 * Each file has its own key, derived from the recovery key and the salt. The chunk number and a
 * last-chunk flag form the nonce, so chunks cannot be reordered, dropped or cut off unnoticed.
 * No chunk is handed to the reader before it has been authenticated.
 */
object BackupCrypto {
    private val MAGIC = "CLINBK01".toByteArray(Charsets.US_ASCII)
    private const val CHUNK = 64 * 1024
    private const val TAG = 16

    private fun fileKey(recovery: RecoveryKey, salt: ByteArray): SecretKeySpec {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(recovery.bytes, "HmacSHA256")) }
        mac.update("clinic-records backup v1".toByteArray(Charsets.US_ASCII))
        return SecretKeySpec(mac.doFinal(salt), "AES")
    }

    private fun cipher(mode: Int, key: SecretKeySpec, index: Long, last: Boolean, header: ByteArray): Cipher {
        val nonce = ByteBuffer.allocate(12).putLong(index).putInt(if (last) 1 else 0).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(TAG * 8, nonce)); updateAAD(header) }
    }

    fun encrypt(out: OutputStream, recovery: RecoveryKey): OutputStream {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val header = MAGIC + salt
        val key = fileKey(recovery, salt)
        out.write(header)
        return object : OutputStream() {
            private val buffer = ByteArray(CHUNK)
            private var used = 0
            private var index = 0L
            private var closed = false

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                var from = off
                var left = len
                while (left > 0) {
                    if (used == CHUNK) flushChunk(last = false)
                    val n = minOf(left, CHUNK - used)
                    b.copyInto(buffer, used, from, from + n)
                    used += n; from += n; left -= n
                }
            }

            private fun flushChunk(last: Boolean) {
                out.write(cipher(Cipher.ENCRYPT_MODE, key, index++, last, header).doFinal(buffer, 0, used))
                used = 0
            }

            override fun close() {
                if (closed) return
                closed = true
                flushChunk(last = true)
                out.close()
            }
        }
    }

    fun decrypt(input: InputStream, recovery: RecoveryKey): InputStream {
        val data = DataInputStream(input)
        val header = ByteArray(MAGIC.size + 16)
        try { data.readFully(header) } catch (e: EOFException) { throw BadBackupException("This is not a clinic backup file.", e) }
        if (!header.copyOf(MAGIC.size).contentEquals(MAGIC)) throw BadBackupException("This is not a clinic backup file.")
        val key = fileKey(recovery, header.copyOfRange(MAGIC.size, header.size))

        return object : InputStream() {
            private var ahead = readUpTo(CHUNK + TAG)
            private var plain = ByteArray(0)
            private var at = 0
            private var index = 0L
            private var done = false

            private fun readUpTo(size: Int): ByteArray {
                val b = ByteArray(size)
                var n = 0
                while (n < size) { val r = data.read(b, n, size - n); if (r < 0) break; n += r }
                return b.copyOf(n)
            }

            /** False at the end of the file. */
            private fun fill(): Boolean {
                while (at == plain.size) {
                    if (done) return false
                    val current = ahead
                    ahead = if (current.size == CHUNK + TAG) readUpTo(CHUNK + TAG) else ByteArray(0)
                    done = ahead.isEmpty()
                    plain = try {
                        cipher(Cipher.DECRYPT_MODE, key, index, done, header).doFinal(current)
                    } catch (e: GeneralSecurityException) {
                        throw BadBackupException(
                            if (index == 0L) "The recovery key does not match this backup, or the file is damaged."
                            else "The backup file is damaged or incomplete.", e,
                        )
                    }
                    index++
                    at = 0
                }
                return true
            }

            override fun read(): Int = if (fill()) plain[at++].toInt() and 0xff else -1

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!fill()) return -1
                val n = minOf(len, plain.size - at)
                plain.copyInto(b, off, at, at + n)
                at += n
                return n
            }

            override fun close() = data.close()
        }
    }
}
