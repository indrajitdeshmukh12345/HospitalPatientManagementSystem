package com.clinic.records

import android.app.Application
import com.clinic.records.backup.BackupState
import com.clinic.records.backup.Backups
import com.clinic.records.data.ClinicDatabase
import com.clinic.records.data.ClinicRepository
import com.clinic.records.security.KeystoreSecretBox
import com.clinic.records.security.Vault
import com.clinic.records.voice.CloudflareSpeech
import com.clinic.records.voice.MicRecorder
import com.clinic.records.voice.Recorder
import com.clinic.records.voice.Speech

open class ClinicApp : Application() {
    val vault by lazy { createVault() }
    val database by lazy { openDatabase() }
    val backupState by lazy { BackupState(getSharedPreferences("backup", MODE_PRIVATE)) }
    val repository by lazy { ClinicRepository(database, onChange = backupState::recordsChanged) }
    val backups by lazy { Backups(this, { database }, vault, backupState) }

    val recorder by lazy { createRecorder() }
    val speech by lazy { createSpeech() }

    // Tests replace these, because secure hardware, SQLCipher and a microphone only exist on a device.
    protected open fun createVault() = Vault(getSharedPreferences("vault", MODE_PRIVATE), KeystoreSecretBox())
    protected open fun createRecorder(): Recorder = MicRecorder()
    protected open fun createSpeech(): Speech = CloudflareSpeech()
    protected open fun openDatabase() = ClinicDatabase.openEncrypted(this, vault.databaseKey())
}
