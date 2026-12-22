package com.clinic.records.voice

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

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

/** Turns speech into text. Another service can take over by replacing the one class that implements this. */
fun interface Speech {
    /** [hint] lists words that are likely to be said. It must never contain anything about a patient. */
    fun toText(account: VoiceAccount, wav: ByteArray, language: SpokenLanguage, hint: String): String
}

/** Whisper large-v3-turbo on Cloudflare Workers AI. */
class CloudflareSpeech(private val api: String = "https://api.cloudflare.com") : Speech {
    override fun toText(account: VoiceAccount, wav: ByteArray, language: SpokenLanguage, hint: String): String {
        val body = JSONObject()
            .put("audio", Base64.getEncoder().encodeToString(wav))
            .put("task", "transcribe")
            .put("language", language.code)
            .put("vad_filter", true)
            .put("condition_on_previous_text", false)
        if (hint.isNotBlank()) body.put("initial_prompt", hint)
        val bytes = body.toString().toByteArray()

        val c = URL("$api/client/v4/accounts/${account.accountId}/ai/run/@cf/openai/whisper-large-v3-turbo").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = 45_000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer ${account.token}")
            c.setRequestProperty("Content-Type", "application/json")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            if (code !in 200..299) throw explain(code, c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty())
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONObject("result").getString("text").trim()
        } catch (e: SpeechException) {
            throw e
        } catch (e: JSONException) {
            throw SpeechException("The voice service sent an answer the app could not read.", true)
        } catch (e: IOException) {
            throw SpeechException("The voice service could not be reached. Check the internet.", true)
        } finally {
            c.disconnect()
        }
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
