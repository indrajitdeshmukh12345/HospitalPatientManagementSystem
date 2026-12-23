package com.clinic.records

import android.app.Application
import com.clinic.records.data.ClinicRepository
import com.clinic.records.data.Medicine
import com.clinic.records.data.StarterLists
import com.clinic.records.voice.Audio
import com.clinic.records.voice.CloudflareSpeech
import com.clinic.records.voice.SpeechException
import com.clinic.records.voice.SpeechStage
import com.clinic.records.voice.SpokenLanguage
import com.clinic.records.voice.SpokenText
import com.clinic.records.voice.VoiceAccount
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class)
class VoiceTest {
    private var status = 200
    private var reply = """{"result":{"text":" ताप and cough. ","word_count":3},"success":true,"errors":[]}"""
    private lateinit var path: String
    private lateinit var auth: String
    private lateinit var sent: JSONObject
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            path = x.requestURI.path; auth = x.requestHeaders.getFirst("Authorization"); sent = JSONObject(String(x.requestBody.readBytes()))
            val b = reply.toByteArray(); x.sendResponseHeaders(status, b.size.toLong()); x.responseBody.use { it.write(b) }
        }
        start()
    }
    private val speech = CloudflareSpeech("http://127.0.0.1:${server.address.port}")
    private val account = VoiceAccount.parse(" 0123456789ABCDEF0123456789abcdef\n", "k".repeat(40))!!
    @After fun stop() = server.stop(0)

    private val stages = mutableListOf<SpeechStage>()
    private fun ask() = runBlocking { speech.toText(account, byteArrayOf(1, 2, 3), SpokenLanguage.MARATHI, "hint") { stages += it } }
    private fun failure(code: Int, body: String): SpeechException { status = code; reply = body; return assertThrows(SpeechException::class.java) { ask() } }

    @Test fun `sends the sound the way Cloudflare expects and reads the text`() {
        assertEquals("ताप and cough.", ask())
        assertEquals("/client/v4/accounts/0123456789abcdef0123456789abcdef/ai/run/@cf/openai/whisper-large-v3-turbo", path)
        assertEquals("Bearer " + "k".repeat(40), auth)
        assertArrayEquals(byteArrayOf(1, 2, 3), Base64.getDecoder().decode(sent.getString("audio")))
        assertEquals("mr", sent.getString("language")); assertEquals("hint", sent.getString("initial_prompt")); assertTrue(sent.getBoolean("vad_filter"))
        assertEquals(listOf(SpeechStage.Connecting, SpeechStage.Sending(0), SpeechStage.Waiting), stages)
    }

    /** Accepts connections, then reads everything or nothing, and never answers. */
    private fun <T> withSilentServer(reads: Boolean, test: (String) -> T): T {
        val socket = ServerSocket().apply { receiveBufferSize = 4096; bind(InetSocketAddress("127.0.0.1", 0)) }
        val open = mutableListOf<Socket>()
        thread(isDaemon = true) {
            runCatching { while (true) { val s = socket.accept(); open += s; if (reads) thread(isDaemon = true) { runCatching { s.getInputStream().readBytes() } } } }
        }
        try { return test("http://127.0.0.1:${socket.localPort}") } finally { socket.close(); open.forEach { it.close() } }
    }

    @Test fun `a stalled upload or a missing answer ends in time and says which it was`() {
        fun message(reads: Boolean) = withSilentServer(reads) { url ->
            val start = System.nanoTime()
            val e = assertThrows(SpeechException::class.java) {
                runBlocking { CloudflareSpeech(url, limitMs = 1_500).toText(account, ByteArray(20_000_000), SpokenLanguage.ENGLISH, "") {} }
            }
            assertTrue((System.nanoTime() - start) / 1e9 < 8)
            assertTrue(e.canRetry)
            e.message!!
        }
        assertTrue("Sending" in message(reads = false))
        assertTrue("did not answer" in message(reads = true))
    }

    @Test fun `cancelling stops the request at once`() = withSilentServer(reads = true) { url ->
        runBlocking {
            val job = launch(Dispatchers.IO) { CloudflareSpeech(url).toText(account, ByteArray(100), SpokenLanguage.ENGLISH, "") {} }
            delay(500)
            withTimeout(1_000) { job.cancelAndJoin() }
        }
    }

    @Test fun `failures say what to do`() {
        fun error(n: Int) = """{"success":false,"errors":[{"code":$n,"message":"x"}]}"""
        failure(429, error(3036)).let { assertTrue("5:30" in it.message!!); assertFalse(it.canRetry) }
        failure(429, error(3040)).let { assertTrue(it.canRetry) }
        failure(401, error(10000)).let { assertTrue("Settings" in it.message!!); assertFalse(it.canRetry) }
        failure(500, "<html>").let { assertTrue(it.canRetry) }
        failure(200, "{}").let { assertTrue("could not read" in it.message!!) }
        server.stop(0)
        assertTrue("internet" in assertThrows(SpeechException::class.java) { ask() }.message!!)
    }

    @Test fun `account details are checked and never printed`() {
        assertNull(VoiceAccount.parse("k".repeat(40), "0123456789abcdef0123456789abcdef"))
        assertNull(VoiceAccount.parse("0123456789abcdef0123456789abcdef", "a\u0000b".repeat(20)))
        assertFalse("kkk" in account.toString())
    }

    @Test fun `silence is not sent, a quiet voice is`() {
        assertFalse(Audio.hasSound(ShortArray(0)))
        assertFalse(Audio.hasSound(ShortArray(Audio.RATE * 3) { (it % 7).toShort() }))
        assertTrue(Audio.hasSound(ShortArray(Audio.RATE) { if (it > 8000) (if (it % 40 < 20) 300 else -300).toShort() else 0 }))
        val wav = Audio.wav(shortArrayOf(1, -1))
        assertEquals(48, wav.size); assertEquals("RIFF", String(wav, 0, 4)); assertEquals(1, wav[44].toInt()); assertEquals(-1, wav[46].toInt())
    }

    @Test fun `spoken words are added, never put in place of typed ones`() {
        assertEquals("Fever, cough", SpokenText.append("Fever", "cough.", ", "))
        assertEquals("cough", SpokenText.append(" ", " cough. ", ", "))
        assertEquals("Rest. Drink water.", SpokenText.append("Rest.", "Drink water.", " "))
        assertEquals("Fever", SpokenText.append("Fever", " . ", ", "))
        assertTrue(SpokenText.hint("x", List(500) { "medicine$it" }).length < 510)
    }

    @Test fun `misheard medicine names still find the right one`() {
        val all = StarterLists.medicines.mapIndexed { i, (n, s) -> Medicine(i + 1L, n, s) }
        fun top(q: String) = ClinicRepository.matchMedicines(all, q).firstOrNull()?.name
        assertEquals("Paracetamol", top("Parasitamol 650 mg three times a day"))
        assertEquals("Metformin", top("met formin five hundred"))
        assertEquals("Azithromycin", top("give azithromicin for 3 days"))
        assertEquals("Pantoprazole", top("pantaprazol"))
        assertEquals("Amlodipine", top("Amlodipin 5"))
        assertNull(top("three times a day after food"))
        assertNull(top("ताप"))
        assertEquals(listOf("650 mg", "500 mg"), ClinicRepository.orderStrengths(listOf("500 mg", "650 mg"), "para 650"))
        assertNotNull(top("paracetamol"))
    }
}
