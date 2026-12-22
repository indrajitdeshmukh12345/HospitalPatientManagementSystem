package com.clinic.records

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.clinic.records.ui.AppViewModel
import com.clinic.records.ui.ClinicUi

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keeps patient details out of screenshots and the recent-apps view.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent { ClinicUi(model) }
    }

    override fun onUserInteraction() { super.onUserInteraction(); model.touched() }
    override fun onStop() { model.flushDraft(); model.touched(); super.onStop() }
    override fun onStart() { super.onStart(); model.lockIfIdle(AppViewModel.AWAY_LOCK_MS) }
}
