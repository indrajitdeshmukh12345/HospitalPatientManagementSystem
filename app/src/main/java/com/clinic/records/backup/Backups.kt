package com.clinic.records.backup

import android.content.Context
import android.net.Uri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.clinic.records.ClinicApp
import com.clinic.records.data.ClinicDatabase
import com.clinic.records.security.RecoveryKey
import com.clinic.records.security.Vault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

class Backups(
    private val context: Context,
    private val db: () -> ClinicDatabase,
    private val vault: Vault,
    val state: BackupState,
) {
    private val oneAtATime = Mutex()

    fun suggestedName(): String =
        "clinic-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm"))}${DriveClient.EXTENSION}"

    private suspend fun <T> withBackupFile(use: suspend (File) -> T): T = withContext(Dispatchers.IO) {
        oneAtATime.withLock {
            val file = File(context.cacheDir, "backup.tmp")
            try {
                val version = state.dataVersion
                val started = System.currentTimeMillis()
                val key = checkNotNull(vault.recoveryKey) { "No recovery key has been set" }
                BackupFile.write(db(), file.outputStream().buffered(), key, started)
                use(file).also { state.succeeded(version, started) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.failed(e.message ?: "The backup did not finish.")
                throw e
            } finally {
                file.delete()
            }
        }
    }

    suspend fun toDrive() = withBackupFile { file ->
        val auth = DriveAuth.authorize(context)
        val token = auth.accessToken
        if (auth.hasResolution() || token == null) throw DriveException(401, "Google Drive needs permission. Connect Google Drive again.")
        val drive = DriveClient(token)
        drive.upload(file, suggestedName())
        // The new copy is safe already, so a failed clean-up must not count as a failed backup.
        runCatching { Retention.toDelete(drive.list()).forEach { drive.delete(it.id) } }
        Unit
    }

    suspend fun toFile(target: Uri) = withBackupFile { file ->
        val out = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException("The chosen place cannot be written to.")
        out.use { o -> file.inputStream().use { it.copyTo(o) } }
        Unit
    }

    suspend fun restoreFile(source: Uri, key: RecoveryKey): BackupSummary = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source) ?: throw IOException("The file cannot be opened.")
        BackupFile.restore(db(), input.buffered(), key)
    }

    suspend fun driveBackups(token: String): List<RemoteBackup> = withContext(Dispatchers.IO) { DriveClient(token).list() }

    suspend fun restoreDrive(token: String, id: String, key: RecoveryKey): BackupSummary = withContext(Dispatchers.IO) {
        // Downloaded first, so a dropped connection does not hold the database open.
        val file = File(context.cacheDir, "restore.tmp")
        try {
            DriveClient(token).download(id).use { input -> file.outputStream().use { input.copyTo(it) } }
            BackupFile.restore(db(), file.inputStream().buffered(), key)
        } finally {
            file.delete()
        }
    }

    /** Every four hours with internet, so the day's visits are backed up by the end of the day. */
    fun schedule() {
        val work = PeriodicWorkRequestBuilder<BackupWorker>(4, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("daily-backup", ExistingPeriodicWorkPolicy.KEEP, work)
    }

    fun unschedule() { WorkManager.getInstance(context).cancelUniqueWork("daily-backup") }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as ClinicApp
        val status = app.backups.state.status.value
        if (!app.vault.isSetUp || !status.driveOn || !status.hasNewRecords) return Result.success()
        return try {
            app.backups.toDrive()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Signing in again needs the doctor, so retrying would not help. The home screen shows the problem.
            if (e is IOException && !(e is DriveException && e.code in 400..499) && runAttemptCount < 4) Result.retry() else Result.success()
        }
    }
}
