package com.clinic.records.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.clinic.records.backup.DriveAuth
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Returns a function that asks for Google Drive access, showing Google's own screen when it is needed. */
@Composable
fun rememberDriveConnect(onToken: (String) -> Unit, onProblem: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun explain(e: Exception) = onProblem(
        if (e is ApiException) "Google Drive could not be connected (code ${e.statusCode}). The app may not be registered with Google yet."
        else "Google Drive could not be connected. Check the internet and try again.",
    )

    val approve = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            onProblem("Google Drive was not connected.")
        } else {
            try {
                val token = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data).accessToken
                if (token != null) onToken(token) else onProblem("Google Drive was not connected.")
            } catch (e: ApiException) {
                explain(e)
            }
        }
    }
    return {
        scope.launch {
            try {
                val r = DriveAuth.authorize(context)
                val token = r.accessToken
                val pending = r.pendingIntent
                when {
                    r.hasResolution() && pending != null -> approve.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                    token != null -> onToken(token)
                    else -> onProblem("Google Drive was not connected.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                explain(e)
            }
        }
    }
}
