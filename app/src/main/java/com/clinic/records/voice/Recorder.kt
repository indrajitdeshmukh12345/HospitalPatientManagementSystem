package com.clinic.records.voice

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

interface Recorder {
    /** Records until [keepGoing] is false or the time limit is reached. Returns 16-bit mono samples at [Audio.RATE]. */
    suspend fun record(keepGoing: () -> Boolean, onSecond: (Int) -> Unit): ShortArray
}

/** Keeps the sound in memory only. Nothing is ever written to the tablet's storage. */
class MicRecorder : Recorder {
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    override suspend fun record(keepGoing: () -> Boolean, onSecond: (Int) -> Unit): ShortArray = withContext(Dispatchers.IO) {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val smallest = AudioRecord.getMinBufferSize(Audio.RATE, channel, encoding)
        if (smallest <= 0) throw IOException("This tablet cannot record sound for voice entry.")
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Audio.RATE, channel, encoding, maxOf(smallest, Audio.RATE * 2))
        try {
            if (mic.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone could not be opened.")
            mic.startRecording()
            if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("The microphone is being used by another app.")
            val all = ShortArray(Audio.RATE * Audio.MAX_SECONDS)
            var used = 0
            while (keepGoing() && used < all.size) {
                coroutineContext.ensureActive()
                val n = mic.read(all, used, minOf(Audio.RATE / 10, all.size - used))
                if (n < 0) throw IOException("The microphone stopped working.")
                val before = used / Audio.RATE
                used += n
                if (used / Audio.RATE != before) onSecond(used / Audio.RATE)
            }
            all.copyOf(used)
        } finally {
            mic.release()
        }
    }
}

object Audio {
    const val RATE = 16_000
    const val MAX_SECONDS = 60

    /**
     * False for a recording with no sound in it. The speech service can invent words for silence, so
     * silence is never sent. The limit is low on purpose: a quiet voice must still get through.
     */
    fun hasSound(samples: ShortArray): Boolean {
        val window = RATE / 10
        if (samples.size < window * 3) return false
        return (0..samples.size - window step window).count { start ->
            var sum = 0.0
            for (i in start until start + window) sum += samples[i].toDouble() * samples[i]
            sqrt(sum / window) > 120
        } >= 2
    }

    fun wav(samples: ShortArray): ByteArray {
        val bytes = samples.size * 2
        val b = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(bytes)
        samples.forEach { b.putShort(it) }
        return b.array()
    }
}
