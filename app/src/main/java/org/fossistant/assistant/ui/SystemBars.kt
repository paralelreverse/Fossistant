package org.fossistant.assistant.ui

import android.app.Activity
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import org.fossistant.assistant.model.WhisperModelChoice

/** Dark status and navigation bar icons on a light [background], light ones on a dark one. */
internal fun Activity.matchSystemBars(isLight: Boolean, background: Color) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        // Before Android 15 the bars have their own colour instead of showing the app behind them.
        val color = if (isLight) background.toArgb() else android.graphics.Color.BLACK
        @Suppress("DEPRECATION")
        window.statusBarColor = color
        @Suppress("DEPRECATION")
        window.navigationBarColor = color
    }
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = isLight
        isAppearanceLightNavigationBars = isLight
    }
}

/** What the download banner says: the [languageModel] and / or the voice model that isn't on the phone. */
internal fun modelsToDownloadText(languageModel: String?, voiceModel: WhisperModelChoice?): String = when {
    languageModel != null && voiceModel != null -> "$languageModel and the voice model need to be downloaded"
    voiceModel != null ->
        "${voiceModel.displayName} needs to be downloaded (${org.fossistant.assistant.engine.ModelDownloadManager.formatBytes(voiceModel.downloadSizeBytes)})"
    else -> "$languageModel needs to be downloaded"
}
