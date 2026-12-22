package com.clinic.records.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.clinic.records.security.RecoveryKey
import com.clinic.records.security.Vault

@Composable
private fun Centered(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    Column(
        Modifier.widthIn(max = 620.dp).verticalScroll(rememberScrollState()).padding(24.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)

@Composable
fun KeyField(value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text("Recovery key, 9 groups of 4") },
    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
    isError = value.filter { it.isLetterOrDigit() }.length >= RecoveryKey.LENGTH && RecoveryKey.parse(value) == null,
)

@Composable
fun SetupScreen(model: AppViewModel) = Centered {
    when (model.setupStep) {
        SetupStep.WELCOME -> {
            Title("Clinic Records")
            Text("Patient history for one doctor on one tablet. Records stay encrypted on this tablet and work without internet.", textAlign = TextAlign.Center)
            MainButton("Start with no patients", Modifier.fillMaxWidth(), onClick = model::startNew)
            SideButton("Restore from a backup", Modifier.fillMaxWidth(), onClick = model::startRestore)
        }
        SetupStep.SHOW_KEY -> {
            val key = model.newKey?.text.orEmpty()
            var typed by remember { mutableStateOf("") }
            Title("Write down the recovery key")
            Text(
                "Backups can only be opened with this key. If the tablet is lost and the key is lost too, nobody can recover the records. Write it on paper and keep it away from the tablet.",
                textAlign = TextAlign.Center,
            )
            Panel {
                Text(
                    key.split("-").chunked(3).joinToString("\n") { it.joinToString("  ") }, Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
                )
            }
            Field("Type the last group from your paper", typed) { typed = it }
            MainButton("I have written it down", Modifier.fillMaxWidth(), typed.trim().uppercase() == key.takeLast(4), model::keyWrittenDown)
            LinkButton("Back", onClick = model::backInSetup)
        }
        SetupStep.RESTORE -> RestoreStep(model)
        SetupStep.PIN -> {
            model.restored?.let {
                Notice("Restored ${it.patients} patients and ${it.visits} visits from the backup of ${dateTimeText(it.createdAt)}.", false)
            }
            NewPin("Choose a PIN", model::finishSetup)
        }
    }
}

@Composable
private fun RestoreStep(model: AppViewModel) {
    var typed by remember { mutableStateOf("") }
    val key = RecoveryKey.parse(typed)
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && key != null) model.restoreFromFile(uri, key)
    }
    val connect = rememberDriveConnect(onToken = model::loadDriveFiles, onProblem = { model.message = it })
    Title("Restore from a backup")
    Text("Type the recovery key from your paper, then choose where the backup is.", textAlign = TextAlign.Center)
    KeyField(typed) { typed = it }
    MainButton("Find backups in Google Drive", Modifier.fillMaxWidth(), key != null, connect)
    SideButton("Choose a backup file", Modifier.fillMaxWidth(), key != null) { pickFile.launch(arrayOf("*/*")) }
    model.driveFiles?.let { files ->
        if (files.isEmpty()) Text("No backups were found in this Google account.")
        files.take(10).forEach { f ->
            SideButton("Restore ${dateTimeText(f.createdAt)} (${f.size / 1024} KB)", Modifier.fillMaxWidth(), key != null) {
                if (key != null) model.restoreFromDrive(f, key)
            }
        }
    }
    LinkButton("Back", onClick = model::backInSetup)
}

/** Asks for the PIN twice. */
@Composable
fun NewPin(title: String, onDone: (String) -> Unit) {
    var first by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    Title(if (first == null) title else "Type the PIN again")
    Quiet(problem ?: "4 to 8 digits. Avoid a birth year or 1234.")
    PinPad(pin, { pin = it }, if (first == null) "Next" else "Set PIN") {
        val before = first
        when {
            before == null -> { first = pin; problem = null }
            before == pin -> onDone(pin)
            else -> { first = null; problem = "The two PINs were different. Choose again." }
        }
        pin = ""
    }
}

@Composable
fun PinPad(pin: String, onChange: (String) -> Unit, done: String, onDone: () -> Unit) {
    Text(
        if (pin.isEmpty()) " " else "●".repeat(pin.length), Modifier.semantics { contentDescription = "${pin.length} digits typed" },
        style = MaterialTheme.typography.headlineMedium,
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("Clear", "0", "Delete")).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { k ->
                    FilledTonalButton(
                        onClick = {
                            onChange(when (k) { "Clear" -> ""; "Delete" -> pin.dropLast(1); else -> (pin + k).take(8) })
                        },
                        modifier = Modifier.size(104.dp, 64.dp), shape = RoundedCornerShape(12.dp),
                    ) { Text(k, style = if (k.length == 1) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
    MainButton(done, Modifier.widthIn(min = 332.dp), Vault.isValidPin(pin), onDone)
}

@Composable
fun LockScreen(model: AppViewModel) = Centered {
    var pin by remember { mutableStateOf("") }
    var forgot by remember { mutableStateOf(false) }
    if (!forgot) {
        Title("Clinic Records")
        Text(model.pinMessage ?: "Enter your PIN", color = if (model.pinMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        PinPad(pin, { pin = it }, "Unlock") { model.unlock(pin); pin = "" }
        LinkButton("Forgot PIN") { forgot = true }
    } else {
        var typed by remember { mutableStateOf("") }
        val key = RecoveryKey.parse(typed)
        Title("Set a new PIN")
        Text(model.pinMessage ?: "Type the recovery key from your paper.")
        KeyField(typed) { typed = it }
        if (key != null) NewPin("Choose a new PIN") { model.resetPin(key, it) }
        LinkButton("Back") { forgot = false }
    }
}
