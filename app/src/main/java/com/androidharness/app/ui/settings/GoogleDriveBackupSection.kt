package com.androidharness.app.ui.settings

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.androidharness.app.data.drive.*
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun GoogleDriveBackupSection() {
    val context = LocalContext.current
    val store = remember(context) { DriveStore(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf(store.account()) }
    var wide by remember { mutableStateOf(account?.wide ?: false) }
    var jobs by remember { mutableStateOf(store.accountJobs()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun accept(token: String?) {
        if (token.isNullOrBlank()) { message = "No Google access token returned."; busy = false; return }
        scope.launch {
            try {
                account = withContext(Dispatchers.IO) { DriveAuth.complete(context.applicationContext, token, wide) }
                message = "Google Drive connected."
            } catch (_: Exception) { message = "Could not verify Google Drive access. Check OAuth registration and consent." }
            finally { busy = false }
        }
    }
    val authorization = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) { busy = false; message = "Google authorization canceled." }
        else {
            try { accept(Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data).accessToken) }
            catch (_: Exception) { busy = false; message = "Google authorization failed. Check app registration." }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch {
            var added = 0
            withContext(Dispatchers.IO) {
                uris.forEach { uri -> try { store.select(uri); added++ } catch (_: Exception) { } }
            }
            message = added.toString() + " backup files authorized; " + (uris.size - added) + " unavailable."
            jobs = store.accountJobs()
        }
    }
    LaunchedEffect(store) {
        while (true) {
            jobs = withContext(Dispatchers.IO) { store.accountJobs() }
            delay(1500)
        }
    }
    SettingsPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Google Drive", style = MaterialTheme.typography.titleMedium)
            Text("Select backups once, then queue them here or ask the agent to upload. Files remain on your device.", style = MaterialTheme.typography.bodySmall)
            Text(account?.email?.takeIf { it.isNotBlank() } ?: if (account != null) "Connected" else "Not connected")
            Row {
                Checkbox(checked = wide, onCheckedChange = { wide = it }, enabled = !busy)
                Text("Also allow read-only inventory of existing Drive files", modifier = Modifier.padding(top = 10.dp))
            }
            Button(enabled = !busy, onClick = {
                busy = true
                Identity.getAuthorizationClient(context).authorize(DriveAuth.request(wide))
                    .addOnSuccessListener { result ->
                        if (result.hasResolution()) {
                            val pending = result.pendingIntent
                            if (pending == null) { busy = false; message = "Google authorization unavailable." }
                            else authorization.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                        } else accept(result.accessToken)
                    }.addOnFailureListener { busy = false; message = "Google sign-in unavailable. Check OAuth registration for this APK." }
            }) { Text(if (account == null) "Connect Google account" else "Reconnect Google account") }
            if (account != null) {
                OutlinedButton(onClick = {
                    store.disconnect(); account = null; jobs = emptyList(); message = "Disconnected; uploads paused. Existing remote files remain."
                }, enabled = !busy) { Text("Disconnect") }
                OutlinedButton(onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val quota = withContext(Dispatchers.IO) { DriveAuth.api(context, requireNotNull(account)).about().optJSONObject("storageQuota") }
                            message = "Drive quota (bytes): " + quota
                        } catch (_: Exception) { message = "Quota unavailable; reconnect Google Drive." }
                        finally { busy = false }
                    }
                }, enabled = !busy) { Text("Check available storage") }
                Button(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Select backup files to authorize") }
                jobs.take(50).forEach { j ->
                    val id = j.getString("id")
                    val state = j.optString("state")
                    HorizontalDivider()
                    Text(j.getString("name"), style = MaterialTheme.typography.bodyMedium)
                    Text(state + " · " + j.optLong("offset") + " / " + j.optLong("size") + " bytes",
                        style = MaterialTheme.typography.bodySmall)
                    if (j.optString("detail").isNotBlank()) Text(j.optString("detail"), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (state == "Verified") {
                            TextButton(enabled = !busy, onClick = {
                                scope.launch {
                                    busy = true
                                    try { message = if (verifyDriveJob(context, id)) "Verified again; local file retained." else "Verification failed; keep local file." }
                                    catch (_: Exception) { message = "Unable to verify; keep local file." }
                                    finally { busy = false }
                                }
                            }) { Text("Verify") }
                        } else {
                            TextButton(onClick = {
                                try { store.enqueue(id); message = "Upload queued." } catch (_: Exception) { message = "Cannot queue; check Google account." }
                            }) { Text("Upload / resume") }
                            TextButton(onClick = { store.pause(id); message = "Pause requested." }) { Text("Pause") }
                        }
                    }
                }
            }
            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
        }
    }
}
