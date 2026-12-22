package com.clinic.records.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun ClinicUi(model: AppViewModel) = ClinicTheme {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model.message) {
        model.message?.let { snackbar.showSnackbar(it); model.message = null }
    }
    LaunchedEffect(Unit) { while (true) { delay(5_000); model.lockIfIdle() } }

    // A dark screen would stop the recording.
    val view = LocalView.current
    LaunchedEffect(model.voiceBusy) { view.keepScreenOn = model.voiceBusy }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            when (model.stage) {
                Stage.SETUP -> SetupScreen(model)
                Stage.LOCKED -> LockScreen(model)
                Stage.OPEN -> {
                    BackHandler(enabled = model.screen != Screen.Home) { model.back() }
                    when (val s = model.screen) {
                        Screen.Home -> HomeScreen(model)
                        Screen.PatientEdit -> PatientEditScreen(model)
                        is Screen.History -> HistoryScreen(model, s.patientId)
                        Screen.VisitEdit -> VisitEditScreen(model)
                        Screen.Review -> ReviewScreen(model)
                        Screen.Settings -> SettingsScreen(model)
                    }
                }
            }
            model.busy?.let { label ->
                Surface(Modifier.align(Alignment.Center), shape = MaterialTheme.shapes.large, shadowElevation = 6.dp) {
                    Row(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text(label)
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** A screen with a back button, a title and buttons on the right. */
@Composable
fun Page(title: String, model: AppViewModel, actions: @Composable () -> Unit = {}, body: @Composable () -> Unit) =
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (model.screen != Screen.Home) SideButton("Back") { model.back() }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            actions()
        }
        body()
    }
