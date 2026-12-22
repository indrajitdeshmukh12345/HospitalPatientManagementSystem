package com.clinic.records

import android.app.Application
import com.clinic.records.backup.BackupState
import com.clinic.records.backup.Backups
import com.clinic.records.data.ClinicDatabase
import com.clinic.records.data.ClinicRepository
import com.clinic.records.security.KeystoreSecretBox
import com.clinic.records.security.Vault

open class ClinicApp : Application() {
    val vault by lazy { createVault() }
    val database by lazy { openDatabase() }
    val backupState by lazy { BackupState(getSharedPreferences("backup", MODE_PRIVATE)) }
    val repository by lazy { ClinicRepository(database, onChange = backupState::recordsChanged) }
    val backups by lazy { Backups(this, { database }, vault, backupState) }

    // Tests replace these two, because Android's secure hardware and SQLCipher only exist on a device.
    protected open fun createVault() = Vault(getSharedPreferences("vault", MODE_PRIVATE), KeystoreSecretBox())
    protected open fun openDatabase() = ClinicDatabase.openEncrypted(this, vault.databaseKey())
}
