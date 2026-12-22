package com.clinic.records

import android.app.Application
import com.clinic.records.backup.DriveClient
import com.clinic.records.backup.DriveException
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.security.MessageDigest

/** Runs the Drive calls against a small imitation of the Drive API on this machine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class)
class DriveClientTest {
    private val files = linkedMapOf<String, Pair<JSONObject, ByteArray>>()
    private var damage = false
    private var full = false
    private var pending: JSONObject? = null

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { createContext("/", ::handle); start() }
    private val base = "http://127.0.0.1:${server.address.port}"
    @After fun stop() = server.stop(0)

    private fun handle(x: HttpExchange) {
        val body = x.requestBody.readBytes()
        val path = x.requestURI.path
        val query = x.requestURI.query.orEmpty()
        fun reply(code: Int, b: ByteArray) { x.sendResponseHeaders(code, if (b.isEmpty()) -1 else b.size.toLong()); x.responseBody.use { if (b.isNotEmpty()) it.write(b) } }
        fun store(meta: JSONObject, b: ByteArray): String { val id = "f${files.size}"; files[id] = meta.put("id", id).put("createdTime", "2026-12-2${files.size}T10:00:00Z").put("size", "${b.size}") to b; return id }
        when {
            x.requestHeaders.getFirst("Authorization") != "Bearer good" -> reply(401, "{}".toByteArray())
            path == "/upload/drive/v3/files" -> if (full) reply(403, "storageQuotaExceeded".toByteArray()) else {
                pending = JSONObject(String(body)); x.responseHeaders.add("Location", "$base/session"); reply(200, ByteArray(0))
            }
            path == "/session" -> {
                val id = store(pending!!, body)
                val md5 = MessageDigest.getInstance("MD5").digest(if (damage) byteArrayOf(1) else body).joinToString("") { "%02x".format(it) }
                reply(200, JSONObject().put("id", id).put("md5Checksum", md5).toString().toByteArray())
            }
            x.requestMethod == "POST" -> reply(200, JSONObject().put("id", store(JSONObject(String(body)), ByteArray(0))).toString().toByteArray())
            x.requestMethod == "DELETE" -> { files.remove(path.substringAfterLast('/')); reply(204, ByteArray(0)) }
            "alt=media" in query -> reply(200, files.getValue(path.substringAfterLast('/')).second)
            else -> {
                val folders = "mimeType = " in query
                val found = files.values.map { it.first }.filter { it.optString("mimeType").endsWith("folder") == folders }
                reply(200, JSONObject().put("files", JSONArray(found)).toString().toByteArray())
            }
        }
    }

    private val local = File.createTempFile("backup", ".tmp").apply { writeBytes(ByteArray(200_000) { it.toByte() }) }

    @Test fun `uploads into one folder, lists, downloads and deletes`() {
        val drive = DriveClient("good", base)
        assertTrue(drive.list().isEmpty())
        drive.upload(local, "a.clinicbackup"); drive.upload(local, "b.clinicbackup")
        assertEquals(1, files.values.count { it.first.getString("mimeType").endsWith("folder") })
        val list = drive.list()
        assertEquals(listOf("b.clinicbackup", "a.clinicbackup"), list.map { it.name })
        assertArrayEquals(local.readBytes(), drive.download(list[0].id).use { it.readBytes() })
        drive.delete(list[0].id)
        assertEquals(1, drive.list().size)
    }

    @Test fun `a damaged upload is an error and is removed`() {
        damage = true
        assertThrows(IOException::class.java) { DriveClient("good", base).upload(local, "a.clinicbackup") }
        assertTrue(DriveClient("good", base).list().isEmpty())
    }

    @Test fun `problems are explained`() {
        assertEquals(401, assertThrows(DriveException::class.java) { DriveClient("old", base).list() }.code)
        full = true
        assertTrue(assertThrows(DriveException::class.java) { DriveClient("good", base).upload(local, "a.clinicbackup") }.message!!.contains("full"))
    }
}
