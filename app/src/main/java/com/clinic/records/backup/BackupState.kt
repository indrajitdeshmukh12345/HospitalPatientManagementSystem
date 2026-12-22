package com.clinic.records.backup

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class BackupStatus(
    val driveOn: Boolean,
    val lastSuccessAt: Long?,
    val lastError: String?,
    val hasNewRecords: Boolean,
    /** When the oldest record that is not in any backup was written. */
    val waitingSince: Long?,
) {
    fun isOverdue(now: Long): Boolean = hasNewRecords && waitingSince != null && now - waitingSince > OVERDUE_MS

    companion object { const val OVERDUE_MS = 2L * 24 * 60 * 60 * 1000 }
}

/** Remembers which records have been backed up. Holds no patient details. */
class BackupState(private val prefs: SharedPreferences, private val now: () -> Long = System::currentTimeMillis) {
    private val flow = MutableStateFlow(read())
    val status: StateFlow<BackupStatus> = flow

    val dataVersion: Long get() = prefs.getLong("dataVersion", 0)

    @Synchronized fun recordsChanged() {
        prefs.edit {
            putLong("dataVersion", dataVersion + 1)
            if (!prefs.contains("waitingSince")) putLong("waitingSince", now())
        }
        flow.value = read()
    }

    /** [version] is what [dataVersion] was before the backup began, so later writes still count as new. */
    @Synchronized fun succeeded(version: Long, startedAt: Long) {
        prefs.edit {
            putLong("backedUpVersion", version); putLong("lastSuccess", now()); remove("lastError")
            if (version == dataVersion) remove("waitingSince") else putLong("waitingSince", startedAt)
        }
        flow.value = read()
    }

    @Synchronized fun failed(message: String) { prefs.edit { putString("lastError", message) }; flow.value = read() }

    @Synchronized fun setDriveOn(on: Boolean) {
        prefs.edit { putBoolean("driveOn", on); if (!on) remove("lastError") }
        flow.value = read()
    }

    private fun read() = BackupStatus(
        driveOn = prefs.getBoolean("driveOn", false),
        lastSuccessAt = prefs.getLong("lastSuccess", 0).takeIf { it > 0 },
        lastError = prefs.getString("lastError", null),
        hasNewRecords = dataVersion != prefs.getLong("backedUpVersion", 0),
        waitingSince = prefs.getLong("waitingSince", 0).takeIf { it > 0 },
    )
}
