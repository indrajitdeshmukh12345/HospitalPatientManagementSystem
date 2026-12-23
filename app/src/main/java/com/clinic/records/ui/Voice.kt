package com.clinic.records.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.clinic.records.voice.Audio
import com.clinic.records.voice.SpeechStage

val AppViewModel.voiceBusy: Boolean get() = voice is VoiceState.Listening || voice is VoiceState.Writing

@Composable
fun SpeakButton(model: AppViewModel, target: VoiceTarget) {
    val context = LocalContext.current
    val askMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) model.startVoice(target)
        else model.message = "Voice needs the microphone. Allow it in Android Settings, Apps, Clinic Records."
    }
    val v = model.voice
    when {
        v is VoiceState.Listening && v.target == target -> MainButton("Stop, ${v.seconds} s") { model.stopVoice() }
        v is VoiceState.Writing && v.target == target -> SideButton("Cancel") { model.cancelVoice() }
        else -> SideButton("Speak", enabled = !model.voiceBusy) {
            when {
                !model.voiceReady -> model.message = "Voice is not set up yet. Open Settings, Voice. Typing works as usual."
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> model.startVoice(target)
                else -> askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}

/** Shows what went wrong, or asks the doctor to read the words that were just added. */
@Composable
fun VoiceNote(model: AppViewModel, target: VoiceTarget) {
    val v = model.voice
    when {
        v is VoiceState.Listening && v.target == target -> Quiet("Listening. Do not say the patient's name. Stops by itself after ${Audio.MAX_SECONDS} seconds.")
        v is VoiceState.Writing && v.target == target -> Quiet(
            when (val stage = v.stage) {
                SpeechStage.Connecting -> "Connecting to the voice service"
                is SpeechStage.Sending -> "Sending the recording, ${stage.percent}%"
                SpeechStage.Waiting -> "Waiting for the text"
            } + if (v.seconds > 0) ", ${v.seconds} s" else "",
        )
        v is VoiceState.Failed && v.target == target -> {
            Notice(v.message, true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (v.canRetry) SideButton("Try again") { model.retryVoice() }
                LinkButton("Dismiss") { model.cancelVoice() }
            }
        }
        model.lastSpoken == target -> Quiet(
            if (target == VoiceTarget.MEDICINE) "Heard as shown below. Tap the right medicine, and check the strength." else "Added from speech. Please read it, because words can be wrong.",
        )
    }
}

@Composable
fun VoiceTab(model: AppViewModel) = Column(Modifier.widthIn(max = 900.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
    var id by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf(false) }
    Quiet(
        "Voice uses the clinic's own free Cloudflare account and needs internet. Only the sound is sent, never the patient's name or record. " +
            "The recording is not kept on this tablet.",
    )
    if (model.voiceReady) Panel("Voice is set up") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Quiet("Try it with any sentence.", Modifier.weight(1f))
            SpeakButton(model, VoiceTarget.TEST)
        }
        VoiceNote(model, VoiceTarget.TEST)
        model.voiceTestText?.let { Text(it) }
        LinkButton("Remove the Cloudflare account") { model.removeVoiceAccount() }
    }
    Panel(if (model.voiceReady) "Change the Cloudflare account" else "Set up voice") {
        Quiet("In the Cloudflare dashboard, open Workers AI, then Use REST API. Create a Workers AI API token there, and copy the token and the account ID into these boxes.")
        Field("Account ID, 32 letters and numbers", id, error = problem) { id = it; problem = false }
        OutlinedTextField(
            token, { token = it; problem = false }, Modifier.fillMaxWidth(), label = { Text("API token") }, singleLine = true, isError = problem,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        if (problem) Notice("One of these does not look right. Copy both again from Cloudflare.", true)
        MainButton("Save", enabled = id.isNotBlank() && token.isNotBlank()) {
            if (model.saveVoiceAccount(id, token)) { id = ""; token = "" } else problem = true
        }
    }
}
