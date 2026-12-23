package org.fossistant.assistant.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Request
import org.fossistant.assistant.BuildConfig
import org.fossistant.assistant.R
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Looks for a newer Fossistant release on GitHub, at most once a day, and posts one notification per new version.
 * Tapping the notification downloads that release's APK at once: it opens the APK file's own link in the browser,
 * not the release page. GitHub's "latest" release is never a pre-release or a draft, so those are not offered.
 */
object UpdateChecker {
    private const val TAG = "UpdateChecker"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/paralelreverse/Fossistant/releases/latest"
    private const val CHANNEL_ID = "app_updates"
    private const val NOTIFICATION_ID = 4107
    private const val PREFS = "fossistant_updates"
    private const val KEY_NEXT_CHECK = "next_check_ms"
    private const val KEY_NOTIFIED_VERSION = "notified_version"
    private const val CHECK_EVERY_MS = 24L * 60 * 60 * 1000
    private const val RETRY_AFTER_FAILURE_MS = 60L * 60 * 1000
    private const val MAX_RESPONSE_BYTES = 512 * 1024

    /** One file attached to a release. */
    internal data class ReleaseAsset(val name: String, val url: String, val sizeBytes: Long)

    /** A published release: its tag ("v1.2.0") and the APK to download. */
    internal data class Release(val tag: String, val apk: ReleaseAsset)

    private val checking = AtomicBoolean(false)

    /** When the next check is due; read from storage on the first call. */
    @Volatile
    private var nextCheckAtMs = 0L

    /**
     * Checks in the background when a day has passed since the last check (an hour after a failed one). Cheap to call
     * on every screen resume.
     */
    fun checkIfDue(context: Context, scope: CoroutineScope) {
        if (System.currentTimeMillis() < nextCheckAtMs || !checking.compareAndSet(false, true)) return
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            try {
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                nextCheckAtMs = prefs.getLong(KEY_NEXT_CHECK, 0L)
                if (System.currentTimeMillis() < nextCheckAtMs) return@launch
                delay(5_000) // out of the way of app start-up
                val result = runCatching { fetchLatestRelease() }
                    .onFailure { AppLogger.w(TAG, "Update check failed: ${it.message}") }
                nextCheckAtMs = System.currentTimeMillis() + if (result.isSuccess) CHECK_EVERY_MS else RETRY_AFTER_FAILURE_MS
                prefs.edit().putLong(KEY_NEXT_CHECK, nextCheckAtMs).apply()
                val release = result.getOrNull() ?: return@launch
                val installed = BuildConfig.VERSION_NAME
                when {
                    !isNewer(release.tag, installed) -> {
                        // Up to date, perhaps just updated: an earlier "update available" notice no longer applies.
                        app.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
                    }
                    prefs.getString(KEY_NOTIFIED_VERSION, null) == release.tag -> Unit
                    notifyUpdate(app, release) -> {
                        prefs.edit().putString(KEY_NOTIFIED_VERSION, release.tag).apply()
                        AppLogger.i(TAG, "Update available: ${release.tag} (installed $installed)")
                    }
                }
            } finally {
                checking.set(false)
            }
        }
    }

    /** The latest release with an APK, or null when there is none; throws when GitHub can't be reached. */
    private fun fetchLatestRelease(): Release? {
        val request = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Fossistant/${BuildConfig.VERSION_NAME}")
            .build()
        val body = SharedHttp.client.newCall(request).execute().use { response ->
            if (response.code == 404) return null // no release published yet
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            SharedHttp.readCappedText(response.body, MAX_RESPONSE_BYTES)
        }
        val json = JSONObject(body)
        if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
        val tag = json.optString("tag_name").takeIf { it.isNotBlank() } ?: return null
        val assetsJson = json.optJSONArray("assets") ?: return null
        val assets = (0 until assetsJson.length()).mapNotNull { i ->
            assetsJson.optJSONObject(i)?.let {
                ReleaseAsset(it.optString("name"), it.optString("browser_download_url"), it.optLong("size"))
            }
        }
        return pickApk(assets)?.let { Release(tag, it) }
    }

    /** Posts the "update available" notice; false when notifications are off (the next check tries again). */
    private fun notifyUpdate(context: Context, release: Release): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Tells you when a new version of Fossistant is out."
            }
        )
        val download = Intent(Intent.ACTION_VIEW, Uri.parse(release.apk.url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .apply {
                // Resolved like a plain web link, so the browser downloads the file instead of an app that
                // opens GitHub links (such as the GitHub app) showing a page.
                selector = Intent(Intent.ACTION_VIEW, Uri.parse("https://")).addCategory(Intent.CATEGORY_BROWSABLE)
            }
        val tapIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            download,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val version = versionNumbers(release.tag).joinToString(".")
        val size = if (release.apk.sizeBytes > 0) " (${release.apk.sizeBytes / (1024 * 1024)} MB)" else ""
        val text = "Tap to download the update$size, then open it to install. Your chats and models stay."
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_assistant)
            .setContentTitle("Fossistant $version is available")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(tapIntent)
            .setAutoCancel(true)
            .build()
        return runCatching { manager.notify(NOTIFICATION_ID, notification) }
            .onFailure { AppLogger.w(TAG, "Can't post the update notice: ${it.message}") }
            .isSuccess
    }

    /** The numbers of a version or tag: "v1.2.0" and "1.2.0-slim" both give [1, 2, 0]. */
    internal fun versionNumbers(version: String): List<Int> =
        Regex("""\d+(?:\.\d+)*""").find(version)?.value?.split('.')?.map { it.toIntOrNull() ?: 0 }.orEmpty()

    /** True when [latest] is a higher version than [installed]; "1.2" and "1.2.0" are the same version. */
    internal fun isNewer(latest: String, installed: String): Boolean {
        val new = versionNumbers(latest)
        val current = versionNumbers(installed)
        if (new.isEmpty() || current.isEmpty()) return false
        for (i in 0 until maxOf(new.size, current.size)) {
            val a = new.getOrElse(i) { 0 }
            val b = current.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /**
     * The APK to offer from a release's files: the slim one (code only, installs over either build and keeps the
     * models), else any APK. Only GitHub download links are taken.
     */
    internal fun pickApk(assets: List<ReleaseAsset>): ReleaseAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) && it.url.startsWith("https://github.com/") }
        return apks.firstOrNull { it.name.contains("slim", ignoreCase = true) } ?: apks.firstOrNull()
    }
}
