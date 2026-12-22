package com.clinic.records.backup

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

class DriveException(val code: Int, message: String) : IOException(message)

object DriveAuth {
    /** Only files this app creates. It cannot see anything else in the doctor's Drive. */
    private const val SCOPE = "https://www.googleapis.com/auth/drive.file"

    /** If the result has a resolution, the doctor must approve access on screen first. */
    suspend fun authorize(context: Context): AuthorizationResult =
        Identity.getAuthorizationClient(context)
            .authorize(AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build())
            .await()
}

/** The few Google Drive calls the backup needs. Only encrypted files ever pass through here. */
class DriveClient(
    private val token: String,
    private val api: String = "https://www.googleapis.com",
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    fun list(): List<RemoteBackup> {
        val folder = findFolder() ?: return emptyList()
        val found = mutableListOf<RemoteBackup>()
        var page: String? = null
        do {
            val query = "'$folder' in parents and trashed = false"
            val reply = getJson(
                "/drive/v3/files?pageSize=200&spaces=drive&q=${enc(query)}" +
                    "&fields=${enc("nextPageToken,files(id,name,createdTime,size)")}" + (page?.let { "&pageToken=${enc(it)}" } ?: ""),
            )
            val files = reply.getJSONArray("files")
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                if (!f.getString("name").endsWith(EXTENSION)) continue
                val created = Instant.parse(f.getString("createdTime"))
                found += RemoteBackup(f.getString("id"), f.getString("name"), created.atZone(zone).toLocalDate(), created.toEpochMilli(), f.optLong("size"))
            }
            page = reply.optString("nextPageToken").ifEmpty { null }
        } while (page != null)
        return found.sortedByDescending { it.createdAt }
    }

    /** Uploads [file] and checks that Drive received exactly the same bytes. */
    fun upload(file: File, name: String) {
        val folder = findFolder() ?: createFolder()
        val meta = JSONObject().put("name", name).put("parents", org.json.JSONArray().put(folder)).put("mimeType", "application/octet-stream")
        val session = open("POST", "$api/upload/drive/v3/files?uploadType=resumable&fields=id,md5Checksum").run {
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Upload-Content-Type", "application/octet-stream")
            setRequestProperty("X-Upload-Content-Length", file.length().toString())
            doOutput = true
            outputStream.use { it.write(meta.toString().toByteArray()) }
            finish(this) { getHeaderField("Location") } ?: throw IOException("Google Drive did not accept the upload.")
        }
        val reply = open("PUT", session).run {
            doOutput = true
            setFixedLengthStreamingMode(file.length())
            outputStream.use { out -> file.inputStream().use { it.copyTo(out) } }
            finish(this) { JSONObject(inputStream.bufferedReader().readText()) }
        }
        if (!reply.optString("md5Checksum").equals(md5(file), ignoreCase = true)) {
            runCatching { delete(reply.getString("id")) }
            throw IOException("The uploaded backup did not match the original.")
        }
    }

    fun download(id: String): InputStream {
        val c = open("GET", "$api/drive/v3/files/${enc(id)}?alt=media")
        return finish(c) { inputStream }
    }

    fun delete(id: String) = finish(open("DELETE", "$api/drive/v3/files/${enc(id)}")) { }

    private fun findFolder(): String? {
        val query = "name = '$FOLDER' and mimeType = '$FOLDER_TYPE' and trashed = false"
        val files = getJson("/drive/v3/files?spaces=drive&orderBy=createdTime&q=${enc(query)}&fields=${enc("files(id)")}").getJSONArray("files")
        return if (files.length() == 0) null else files.getJSONObject(0).getString("id")
    }

    private fun createFolder(): String = open("POST", "$api/drive/v3/files?fields=id").run {
        setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        doOutput = true
        outputStream.use { it.write(JSONObject().put("name", FOLDER).put("mimeType", FOLDER_TYPE).toString().toByteArray()) }
        finish(this) { JSONObject(inputStream.bufferedReader().readText()).getString("id") }
    }

    private fun getJson(path: String) = finish(open("GET", api + path)) { JSONObject(inputStream.bufferedReader().readText()) }

    private fun open(method: String, url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 20_000
        readTimeout = 60_000
        setRequestProperty("Authorization", "Bearer $token")
    }

    private fun <T> finish(c: HttpURLConnection, read: HttpURLConnection.() -> T): T {
        val code = c.responseCode
        if (code in 200..299) return c.read()
        val body = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
        throw DriveException(
            code,
            when {
                code == 401 -> "Google sign-in has expired. Connect Google Drive again."
                "storageQuotaExceeded" in body -> "Google Drive is full. Free some space in the Google account."
                code == 403 -> "Google Drive refused access. Connect Google Drive again."
                else -> "Google Drive returned an error ($code)."
            },
        )
    }

    companion object {
        const val FOLDER = "Clinic records backup"
        const val EXTENSION = ".clinicbackup"
        private const val FOLDER_TYPE = "application/vnd.google-apps.folder"
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        private fun md5(file: File): String {
            val digest = MessageDigest.getInstance("MD5")
            file.inputStream().use { input ->
                val b = ByteArray(64 * 1024)
                while (true) { val n = input.read(b); if (n < 0) break; digest.update(b, 0, n) }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
