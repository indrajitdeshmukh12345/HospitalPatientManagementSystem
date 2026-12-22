package com.clinic.records.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.clinic.records.data.Medicine
import com.clinic.records.data.QuickPick

private val tabs = listOf("Backup", "Quick picks", "Medicines", "Voice", "PIN and recovery key")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(model: AppViewModel) = Page("Settings", model) {
    var tab by rememberSaveable { mutableStateOf(0) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { tabs.forEachIndexed { i, t -> Pick(t, tab == i) { tab = i } } }
    when (tab) {
        0 -> BackupTab(model)
        1 -> QuickPickTab(model)
        2 -> MedicineTab(model)
        3 -> VoiceTab(model)
        else -> SecurityTab(model)
    }
}

@Composable
private fun BackupTab(model: AppViewModel) {
    val s by model.backupStatus.collectAsState()
    val connect = rememberDriveConnect(onToken = { model.driveConnected() }, onProblem = { model.message = it })
    val saveCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { it?.let(model::backUpTo) }
    Column(Modifier.widthIn(max = 900.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        Text(s.lastSuccessAt?.let { "Last backup: ${dateTimeText(it)}" } ?: "Never backed up", style = MaterialTheme.typography.titleMedium)
        if (!s.hasNewRecords && s.lastSuccessAt != null) Quiet("Everything is backed up.")
        s.lastError?.let { Notice(it, true) }
        Panel("Automatic backup to Google Drive") {
            Quiet("Runs by itself during the day whenever there is internet and something new. Files are encrypted before they leave the tablet, so Google cannot read them. The app can only see its own backup files.")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (s.driveOn) {
                    MainButton("Back up now", onClick = { model.backUpNow() })
                    SideButton("Connect again", onClick = connect)
                    LinkButton("Turn off") { model.disconnectDrive() }
                } else MainButton("Connect Google Drive", onClick = connect)
            }
        }
        Panel("Backup copy") {
            Quiet("Saves one encrypted file where you choose, such as a USB drive or Google Drive. Do this by hand until automatic backup is connected.")
            SideButton("Save a backup copy") { saveCopy.launch(model.backups.suggestedName()) }
        }
    }
}

@Composable
private fun QuickPickTab(model: AppViewModel) {
    val picks by remember { model.quickPicks }.collectAsState(emptyList())
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        PickList("Complaints", QuickPick.COMPLAINT, picks, model)
        PickList("Diagnoses", QuickPick.DIAGNOSIS, picks, model)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickList(title: String, kind: String, all: List<QuickPick>, model: AppViewModel) = Panel(title) {
    var typed by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Field("Add to the list", typed, Modifier.weight(1f)) { typed = it }
        MainButton("Add", enabled = typed.isNotBlank()) { model.addQuickPick(kind, typed); typed = "" }
    }
    Quiet("Tap one to remove it. Saved visits do not change.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.filter { it.kind == kind }.forEach { p -> Pick("${p.text}  ×", false) { model.deleteQuickPick(p) } }
    }
}

@Composable
private fun MedicineTab(model: AppViewModel) {
    val all by remember { model.medicines }.collectAsState(emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    var strengths by rememberSaveable { mutableStateOf("") }
    Notice("The starting list is only a sample. The doctor should check every name and strength before using it.", false)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Field("Medicine name", name, Modifier.weight(1f)) { name = it }
        Field("Strengths, separated by commas", strengths, Modifier.weight(1f)) { strengths = it }
        MainButton("Save", enabled = name.isNotBlank()) {
            model.saveMedicine(Medicine(name = name, strengths = strengths.replace(",", "|"))); name = ""; strengths = ""
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(all.filter { it.name.contains(name.trim(), true) }, key = { it.id }) { m ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(m.name); Quiet(m.strengthList.joinToString(", ").ifEmpty { "No strengths" }) }
                LinkButton("Edit") { name = m.name; strengths = m.strengthList.joinToString(", ") }
                LinkButton("Remove") { model.deleteMedicine(m) }
            }
        }
    }
}

@Composable
private fun SecurityTab(model: AppViewModel) {
    var pin by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var show by remember { mutableStateOf<String?>(null) }
    Column(Modifier.widthIn(max = 620.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        Quiet("The app locks after 5 minutes without use, or after 1 minute in the background.")
        when (show) {
            null -> {
                OutlinedTextField(
                    pin, { t -> pin = t.filter { it in '0'..'9' }.take(8) }, Modifier.fillMaxWidth(), label = { Text("Current PIN") }, isError = problem != null,
                    supportingText = { problem?.let { Text(it) } }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), singleLine = true,
                )
                fun go(to: String) { model.withPin(pin, { problem = it }) { problem = null; show = to }; pin = "" }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MainButton("Change PIN", enabled = pin.length >= 4) { go("pin") }
                    SideButton("Show recovery key", enabled = pin.length >= 4) { go("key") }
                }
            }
            "pin" -> NewPin("Choose a new PIN") { model.changePin(it); show = null }
            else -> {
                Panel("Recovery key") { Text(remember { model.recoveryKeyText() }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleLarge) }
                SideButton("Hide") { show = null }
            }
        }
    }
}
