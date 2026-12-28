package org.fossistant.assistant.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.fossistant.assistant.FossistantApp
import org.fossistant.assistant.engine.ModelDownloadManager
import org.fossistant.assistant.model.BlobMoodTheme
import org.fossistant.assistant.util.AppUpdater
import org.fossistant.assistant.util.UpdateChecker

private val DialogBackground = Color(0xFF101420)
private val DialogText = Color(0xFFE2E8F0)
private val DialogMuted = Color(0xFF94A3B8)

/** Settings rows for the daily update check and for checking right now. */
@Composable
internal fun UpdateSettingsRows(moodTheme: BlobMoodTheme) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var daily by remember { mutableStateOf(FossistantApp.updateChecksEnabled) }
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UpdateChecker.Result?>(null) }

    SettingsGlassRowToggle(
        title = if (daily) "Daily Update Check: On (asks GitHub)" else "Daily Update Check: Off",
        checked = daily,
        moodTheme = moodTheme,
        onCheckedChange = {
            daily = it
            FossistantApp.updateChecksEnabled = it
            FossistantApp.savePreferences(context)
        }
    )
    SettingsGlassRowChevron(
        title = if (checking) "Checking for Updates…" else "Check for Updates Now (installed: ${UpdateChecker.installedVersion})",
        moodTheme = moodTheme,
        onClick = {
            if (!checking) {
                checking = true
                scope.launch {
                    try {
                        result = UpdateChecker.checkNow(context)
                    } finally {
                        checking = false
                    }
                }
            }
        }
    )

    result?.let { UpdateResultDialog(it, moodTheme, startNow = false) { result = null } }
}

/** What the check found, with the update itself when there is one. */
@Composable
private fun UpdateResultDialog(result: UpdateChecker.Result, moodTheme: BlobMoodTheme, startNow: Boolean, onDismiss: () -> Unit) {
    if (result is UpdateChecker.Result.Available) {
        UpdateDialog(result, moodTheme, startNow, onDismiss)
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = DialogBackground,
            title = { Text(result.title, color = Color.White, fontWeight = FontWeight.Bold) },
            text = { Text(result.message, color = DialogText) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK", color = moodTheme.secondaryAccent) } }
        )
    }
}

/**
 * Downloads and installs the update. The installation starts from here on purpose: this only runs while the dialog
 * is on screen, and installing closes the app.
 */
@Composable
private fun UpdateDialog(found: UpdateChecker.Result.Available, moodTheme: BlobMoodTheme, startNow: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val state by AppUpdater.state.collectAsState()
    val onMobileData = remember { !ModelDownloadManager.isOnUnmeteredNetwork(context) }

    LaunchedEffect(Unit) {
        if (startNow && !(onMobileData && FossistantApp.downloadOverWifiOnly)) AppUpdater.download(context, found.release)
    }
    LaunchedEffect(state) {
        when (val now = state) {
            is AppUpdater.State.Ready -> AppUpdater.install(context)
            is AppUpdater.State.Confirm -> runCatching { context.startActivity(now.prompt) }
            else -> Unit
        }
    }

    val working = state is AppUpdater.State.Downloading || state is AppUpdater.State.Checking || state is AppUpdater.State.Installing
    fun close() {
        AppUpdater.reset()
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = { if (!working) close() },
        containerColor = DialogBackground,
        title = { Text(found.title, color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                when (val now = state) {
                    is AppUpdater.State.Downloading -> {
                        Text("Downloading… ${now.bytes / MB} of ${now.total / MB} MB", color = DialogText)
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { now.fraction },
                            modifier = Modifier.fillMaxWidth(),
                            color = moodTheme.secondaryAccent,
                            trackColor = Color(0xFF262D3F)
                        )
                    }
                    is AppUpdater.State.Checking, is AppUpdater.State.Ready -> Text("Checking the download…", color = DialogText)
                    is AppUpdater.State.Installing ->
                        Text("Installing. Fossistant closes for this; open it again afterwards.", color = DialogText)
                    is AppUpdater.State.Confirm ->
                        Text("Confirm the update in Android's window. The first time, Android asks you to allow installing apps from Fossistant.", color = DialogText)
                    is AppUpdater.State.Failed -> Text(now.message, color = DialogText)
                    is AppUpdater.State.Idle ->
                        Text(found.message + if (onMobileData) "\n\nYou're not on Wi-Fi, so this may use your mobile data." else "", color = DialogText)
                }
            }
        },
        confirmButton = {
            when (val now = state) {
                is AppUpdater.State.Idle, is AppUpdater.State.Failed ->
                    TextButton(onClick = { AppUpdater.download(context, found.release) }) {
                        Text(if (now is AppUpdater.State.Failed) "Try again" else "Update", color = moodTheme.secondaryAccent)
                    }
                is AppUpdater.State.Confirm ->
                    TextButton(onClick = { runCatching { context.startActivity(now.prompt) } }) {
                        Text("Install", color = moodTheme.secondaryAccent)
                    }
                is AppUpdater.State.Downloading ->
                    TextButton(onClick = { AppUpdater.cancel() }) { Text("Stop", color = DialogMuted) }
                else -> Unit
            }
        },
        dismissButton = {
            if (state is AppUpdater.State.Failed) {
                TextButton(onClick = {
                    runCatching { context.startActivity(UpdateChecker.downloadIntent(found.release)) }
                        .onSuccess { close() }
                        .onFailure { Toast.makeText(context, "No browser found to download it with.", Toast.LENGTH_LONG).show() }
                }) { Text("Use browser", color = DialogMuted) }
            }
            if (!working) TextButton(onClick = { close() }) { Text("Later", color = DialogMuted) }
        }
    )
}

/** Opened by the "update available" notice: looks up the newest release and starts updating to it. */
class UpdateActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val moodTheme = FossistantApp.currentMoodTheme
            var result by remember { mutableStateOf<UpdateChecker.Result?>(null) }
            LaunchedEffect(Unit) { result = UpdateChecker.checkNow(this@UpdateActivity) }
            val found = result
            if (found == null) {
                AlertDialog(
                    onDismissRequest = { finish() },
                    containerColor = DialogBackground,
                    title = { Text("Fossistant update", color = Color.White, fontWeight = FontWeight.Bold) },
                    text = { Text("Checking…", color = DialogText) },
                    confirmButton = { TextButton(onClick = { finish() }) { Text("Cancel", color = DialogMuted) } }
                )
            } else {
                UpdateResultDialog(found, moodTheme, startNow = savedInstanceState == null) { finish() }
            }
        }
    }
}

private const val MB = 1024L * 1024
