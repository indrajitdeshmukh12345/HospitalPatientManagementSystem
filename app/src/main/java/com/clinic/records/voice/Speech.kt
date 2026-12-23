package com.clinic.records.voice

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

enum class SpokenLanguage(val code: String, val label: String) { ENGLISH("en", "English"), MARATHI("mr", "Marathi") }

/** The clinic's own free Cloudflare account. */
data class VoiceAccount(val accountId: String, val token: String) {
    override fun toString() = "VoiceAccount(hidden)"

    companion object {
        /** Null when what was typed cannot be right, for example a token pasted into the account box. */
        fun parse(accountId: String, token: String): VoiceAccount? {
            val id = accountId.filterNot { it.isWhitespace() }.lowercase()
            val key = token.filterNot { it.isWhitespace() }
            val idOk = id.length == 32 && id.all { it in '0'..'9' || it in 'a'..'f' }
            val keyOk = key.length in 30..200 && key.all { it.code in 33..126 }
            return if (idOk && keyOk) VoiceAccount(id, key) else null
        }
    }
}

class SpeechException(message: String, val canRetry: Boolean) : IOException(message)

/** How far a recording has got, so the doctor can see that something is happening. */
sealed interface SpeechStage {
    data object Connecting : SpeechStage
    data class Sending(val percent: Int) : SpeechStage
    data object Waiting : SpeechStage
}

/** Turns speech into text. Another service can take over by replacing the one class that implements this. */
fun interface Speech {
    /**
     * Always ends within a known time, and stops at once when the caller is cancelled.
     * [hint] lists words that are likely to be said. It must never contain anything about a patient.
     */
    suspend fun toText(account: VoiceAccount, wav: ByteArray, language: SpokenLanguage, hint: String, onStage: (SpeechStage) -> Unit): String
}

/**
 * Whisper large-v3-turbo on Cloudflare Workers AI.
 *
 * Uses OkHttp because Android's own HttpURLConnection has no time limit for sending, so a weak
 * upload could leave the app waiting for good.
 */
class CloudflareSpeech(private val api: String = "https://api.cloudflare.com", private val limitMs: Long = 40_000) : Speech {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(limitMs, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun toText(account: VoiceAccount, wav: ByteArray, language: SpokenLanguage, hint: String, onStage: (SpeechStage) -> Unit): String {
        val json = JSONObject()
            .put("audio", Base64.getEncoder().encodeToString(wav))
            .put("task", "transcribe")
            .put("language", language.code)
            .put("vad_filter", true)
            .put("condition_on_previous_text", false)
        if (hint.isNotBlank()) json.put("initial_prompt", hint)

        var stage: SpeechStage = SpeechStage.Connecting
        fun now(s: SpeechStage) { if (s != stage) { stage = s; onStage(s) } }
        onStage(stage)
        val request = Request.Builder()
            .url("$api/client/v4/accounts/${account.accountId}/ai/run/@cf/openai/whisper-large-v3-turbo")
            .header("Authorization", "Bearer ${account.token}")
            .post(Body(json.toString().toByteArray(), ::now))
            .build()
        try {
            val (code, text) = client.newCall(request).await()
            if (code !in 200..299) throw explain(code, text)
            return JSONObject(text).getJSONObject("result").getString("text").trim()
        } catch (e: SpeechException) {
            throw e
        } catch (e: JSONException) {
            throw SpeechException("The voice service sent an answer the app could not read.", true)
        } catch (e: InterruptedIOException) {
            throw SpeechException(
                when (stage) {
                    SpeechStage.Connecting -> "Could not connect to Cloudflare in time. Check the internet."
                    is SpeechStage.Sending -> "Sending the recording took too long. The internet is slow, so try a shorter sentence."
                    SpeechStage.Waiting -> "Cloudflare received the recording but did not answer in time."
                },
                true,
            )
        } catch (e: IOException) {
            throw SpeechException("The voice service could not be reached. Check the internet.", true)
        }
    }

    private class Body(private val bytes: ByteArray, private val onStage: (SpeechStage) -> Unit) : RequestBody() {
        override fun contentType() = "application/json".toMediaType()
        override fun contentLength() = bytes.size.toLong()
        override fun writeTo(sink: BufferedSink) {
            var at = 0
            while (at < bytes.size) {
                onStage(SpeechStage.Sending((at * 100L / bytes.size).toInt()))
                val n = minOf(16 * 1024, bytes.size - at)
                sink.write(bytes, at, n)
                sink.flush()
                at += n
            }
            onStage(SpeechStage.Waiting)
        }
    }

    /** Reads the whole answer off the main thread, and drops the connection when cancelled. */
    private suspend fun Call.await(): Pair<Int, String> = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (waiting.isActive) waiting.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                val answer = runCatching { response.use { it.code to it.body.string() } }
                if (waiting.isActive) waiting.resumeWith(answer)
            }
        })
    }

    private fun explain(code: Int, body: String): SpeechException {
        val internal = runCatching { JSONObject(body).getJSONArray("errors").getJSONObject(0).getInt("code") }.getOrNull()
        return when {
            internal == 3036 -> SpeechException("Today's free voice allowance is used up. It starts again at 5:30 AM India time. Typing still works.", false)
            code == 401 || code == 403 || internal == 7003 || internal == 10000 ->
                SpeechException("Cloudflare did not accept the account ID or token. Check them in Settings, Voice.", false)
            code == 429 || code == 408 || code >= 500 -> SpeechException("The voice service is busy.", true)
            else -> SpeechException("The voice service returned an error ($code${internal?.let { ", $it" }.orEmpty()}).", true)
        }
    }
}

object SpokenText {
    /** Adds what was said after what is already there. Never replaces typed text. */
    fun append(old: String, spoken: String, separator: String): String {
        val text = if (separator == ", ") spoken.trim().trimEnd('.', '।', ' ') else spoken.trim()
        return when {
            text.isEmpty() -> old
            old.isBlank() -> text
            else -> old.trimEnd().trimEnd(',') + separator + text
        }
    }

    /** Whisper reads only a short hint, so the words the doctor uses most should come first. */
    fun hint(start: String, words: List<String>): String {
        val text = StringBuilder(start)
        for (w in words) { if (text.length + w.length > 500) break; text.append(' ').append(w).append(',') }
        return text.toString().trimEnd(',') + "."
    }
}
