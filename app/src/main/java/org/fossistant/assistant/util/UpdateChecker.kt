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
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.fossistant.assistant.BuildConfig
import org.fossistant.assistant.FossistantApp
import org.fossistant.assistant.R
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Looks for a newer Fossistant release on GitHub, at most once a day unless that is switched off in Settings (or
 * when the user asks, [checkNow]), and posts one notification per new version.
 * Tapping the notification opens [org.fossistant.assistant.ui.UpdateActivity], which downloads that release's APK and
 * installs it with [AppUpdater]; the browser is only the way out when that fails. GitHub's "latest" release is never a pre-release or a draft, so those are not offered.
 */
object UpdateChecker {
    private const val TAG = "UpdateChecker"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/paralelreverse/Fossistant/releases/latest"
    private const val CHANNEL_ID = "app_updates"
    private const val NOTIFICATION_ID = 4111 // 4107-4110 belong to the foreground services
    private val SHA256_DIGEST = Regex("sha256:([0-9a-fA-F]{64})")
    private const val PREFS = "fossistant_updates"
    private const val KEY_NEXT_CHECK = "next_check_ms"
    private const val KEY_NOTIFIED_VERSION = "notified_version"
    private const val CHECK_EVERY_MS = 24L * 60 * 60 * 1000
    private const val RETRY_AFTER_FAILURE_MS = 60L * 60 * 1000
    private const val MAX_RESPONSE_BYTES = 512 * 1024

    /** One file attached to a release; [sha256] as GitHub computed it on upload. */
    internal data class ReleaseAsset(val name: String, val url: String, val sizeBytes: Long, val sha256: String? = null)

    /** A published release: its tag ("v1.2.0") and the APK to download. */
    internal data class Release(val tag: String, val apk: ReleaseAsset)

    /** What [checkNow] found, in words for the user. */
    internal sealed interface Result {
        val title: String
        val message: String

        data class Available(val release: Release) : Result {
            override val title get() = "Fossistant ${release.version} is available"
            override val message
                get() = "You have $installedVersion. Fossistant can download the update${release.sizeText} and install it. " +
                    "Your chats and models stay."
        }
        data object UpToDate : Result {
            override val title get() = "No update"
            override val message get() = "You have the latest version ($installedVersion)."
        }
        data object Failed : Result {
            override val title get() = "Couldn't check"
            override val message get() = "GitHub didn't answer. Check your internet connection and try again."
        }
    }

    private val Release.version get() = versionNumbers(tag).joinToString(".")
    private val Release.sizeText get() = if (apk.sizeBytes > 0) " (${apk.sizeBytes / (1024 * 1024)} MB)" else ""

    /** "1.2.0", without the build's "-slim". */
    val installedVersion: String get() = versionNumbers(BuildConfig.VERSION_NAME).joinToString(".")

    private val checking = AtomicBoolean(false)

    /** When the next check is due; read from storage on the first call. */
    @Volatile
    private var nextCheckAtMs = 0L

    /**
     * Checks in the background when a day has passed since the last check (an hour after a failed one). Cheap to call
     * on every screen resume. Does nothing while it's switched off, or before the setup has told the user about it.
     */
    fun checkIfDue(context: Context, scope: CoroutineScope) {
        if (!isAllowed() || System.currentTimeMillis() < nextCheckAtMs || !checking.compareAndSet(false, true)) return
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            try {
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                nextCheckAtMs = prefs.getLong(KEY_NEXT_CHECK, 0L)
                if (System.currentTimeMillis() < nextCheckAtMs) return@launch
                delay(5_000) // out of the way of app start-up
                if (!isAllowed()) return@launch // switched off meanwhile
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

    internal fun isAllowed() = FossistantApp.updateChecksEnabled && FossistantApp.isOnboardingCompleted

    /** Checks right away because the user asked, also with the daily check switched off. */
    internal suspend fun checkNow(context: Context): Result = withContext(Dispatchers.IO) {
        val release = try {
            fetchLatestRelease()
        } catch (e: Exception) {
            AppLogger.w(TAG, "Update check failed: ${e.message}")
            return@withContext Result.Failed
        }
        nextCheckAtMs = System.currentTimeMillis() + CHECK_EVERY_MS
        val result = resultFor(release, BuildConfig.VERSION_NAME)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            putLong(KEY_NEXT_CHECK, nextCheckAtMs)
            // Shown on screen, so no notification about the same version.
            if (result is Result.Available) putString(KEY_NOTIFIED_VERSION, result.release.tag)
        }.apply()
        result
    }

    internal fun resultFor(release: Release?, installed: String): Result =
        if (release != null && isNewer(release.tag, installed)) Result.Available(release) else Result.UpToDate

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
                ReleaseAsset(it.optString("name"), it.optString("browser_download_url"), it.optLong("size"), sha256Of(it.optString("digest")))
            }
        }
        return pickApk(assets)?.let { Release(tag, it) }
    }

    /** The hash in GitHub's "sha256:..." digest, null when there is none. */
    internal fun sha256Of(digest: String): String? = SHA256_DIGEST.matchEntire(digest)?.groupValues?.get(1)?.lowercase()

    /** Opens the APK's own link in the browser, which downloads it. */
    internal fun downloadIntent(release: Release): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(release.apk.url))
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .apply {
            // Resolved like a plain web link, so the browser downloads the file instead of an app that
            // opens GitHub links (such as the GitHub app) showing a page.
            selector = Intent(Intent.ACTION_VIEW, Uri.parse("https://")).addCategory(Intent.CATEGORY_BROWSABLE)
        }

    /** Posts the "update available" notice; false when notifications are off (the next check tries again). */
    private fun notifyUpdate(context: Context, release: Release): Boolean {
        val text = "Tap to download${release.sizeText} and install it. Your chats and models stay."
        val open = Intent(context, org.fossistant.assistant.ui.UpdateActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return post(context, "Fossistant ${release.version} is available", text, open)
    }

    /** After an update by [AppUpdater], which closed the app: a way back in. */
    internal fun notifyUpdated(context: Context) {
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        post(context, "Fossistant was updated to $installedVersion", "Tap to open it.", open)
    }

    private fun post(context: Context, title: String, text: String, open: Intent): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Tells you when a new version of Fossistant is out."
            }
        )
        val tapIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_assistant)
            .setContentTitle(title)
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
