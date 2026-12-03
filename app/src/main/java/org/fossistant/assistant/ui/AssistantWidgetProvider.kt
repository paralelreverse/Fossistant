package org.fossistant.assistant.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.fossistant.assistant.FossistantApp
import org.fossistant.assistant.R
import org.fossistant.assistant.ui.overlay.AssistOverlayActivity

/**
 * Multi-action home-screen widget:
 * - Logo + label opens the floating voice assistant overlay
 * - Quick buttons launch Chat, Voice mode, Live Camera Vision, or Voice Memo recording
 */
class AssistantWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val aiName = FossistantApp.customAiName.ifBlank { "Fossistant" }
        val assistIntent = Intent(context, AssistOverlayActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val chatIntent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val voiceIntent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_QUICK_VOICE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val cameraIntent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_CAMERA_VISION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val recordIntent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_RECORD_MEMO)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val askPending = PendingIntent.getActivity(context, 0, assistIntent, flags)
        val chatPending = PendingIntent.getActivity(context, 1, chatIntent, flags)
        val micPending = PendingIntent.getActivity(context, 2, voiceIntent, flags)
        val cameraPending = PendingIntent.getActivity(context, 3, cameraIntent, flags)
        val recordPending = PendingIntent.getActivity(context, 4, recordIntent, flags)

        appWidgetIds.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_assistant).apply {
                setTextViewText(R.id.widget_title, "Ask $aiName")
                setOnClickPendingIntent(R.id.widget_ask, askPending)
                setOnClickPendingIntent(R.id.widget_chat, chatPending)
                setOnClickPendingIntent(R.id.widget_mic, micPending)
                setOnClickPendingIntent(R.id.widget_camera, cameraPending)
                setOnClickPendingIntent(R.id.widget_record, recordPending)
            }
            appWidgetManager.updateAppWidget(id, views)
        }
    }

    companion object {
        fun refreshAll(context: Context) {
            runCatching {
                val mgr = AppWidgetManager.getInstance(context) ?: return
                val ids = mgr.getAppWidgetIds(ComponentName(context, AssistantWidgetProvider::class.java))
                if (ids.isNotEmpty()) {
                    AssistantWidgetProvider().onUpdate(context, mgr, ids)
                }
            }
        }
    }
}
