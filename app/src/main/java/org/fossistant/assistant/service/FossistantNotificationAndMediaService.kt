package org.fossistant.assistant.service

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.ConcurrentHashMap

/**
 * Provides two critical capabilities that the original Google Assistant used via system bindings:
 *
 * 1. **Direct Messaging Notification Reading & Inline Reply (`RemoteInput`)**:
 *    - Reads incoming notifications from WhatsApp, Telegram, Signal, Messages, etc.
 *    - Extracts `Notification.Action` entries containing `RemoteInput` so the user can say
 *      *"Reply to Alex saying I'll be there in 5 minutes"* without ever opening the app.
 *
 * 2. **Global Active `MediaSessionManager` Control**:
 *    - Queries `MediaSessionManager.getActiveSessions(ComponentName)` to obtain rich
 *      `MediaController.TransportControls` (exact track metadata, seek, playFromSearch, skip, pause).
 */
class FossistantNotificationAndMediaService : NotificationListenerService() {

    data class ReplyableNotification(
        val key: String,
        val packageName: String,
        val senderTitle: String,
        val messageText: String,
        val timestampMs: Long,
        val action: Notification.Action,
        val remoteInputs: List<RemoteInput>
    )

    data class CachedNotification(
        val key: String,
        val packageName: String,
        val appLabel: String,
        val title: String,
        val messageText: String,
        val timestampMs: Long,
        val hasDirectReply: Boolean
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        runCatching { activeNotifications?.forEach { recordNotification(it) } }
    }

    override fun onListenerDisconnected() {
        if (activeInstance === this) {
            activeInstance = null
        }
        replyableNotifications.clear()
        recentNotifications.clear()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        recordNotification(sbn)
    }

    private fun recordNotification(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        if (sbn.packageName == packageName) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        val extras = notification.extras ?: return
        val baseTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        var title = baseTitle
        var text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()

        // Parse MessagingStyle EXTRA_MESSAGES so group chats expose the actual sender name.
        val msgBundles = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            }
        }.getOrNull()
        val lastBundle = msgBundles?.lastOrNull() as? Bundle
        if (lastBundle != null) {
            val senderName = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val person = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        lastBundle.getParcelable("sender_person", android.app.Person::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        lastBundle.getParcelable<android.app.Person>("sender_person")
                    }
                    person?.name?.toString()?.trim()
                } else {
                    null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: lastBundle.getCharSequence("sender")?.toString()?.trim()?.takeIf { it.isNotBlank() }
            val msgText = lastBundle.getCharSequence("text")?.toString()?.trim()
            if (!msgText.isNullOrBlank()) text = msgText
            if (!senderName.isNullOrBlank()) {
                title = if (baseTitle.isNotBlank() && !baseTitle.equals(senderName, ignoreCase = true)) {
                    "$senderName ($baseTitle)"
                } else {
                    senderName
                }
            }
        }

        if (title.isEmpty() && text.isEmpty()) return

        val actions = notification.actions.orEmpty()
        var replyAction: Pair<Notification.Action, List<RemoteInput>>? = null
        for (action in actions) {
            val remoteInputs = action.remoteInputs
            if (!remoteInputs.isNullOrEmpty()) {
                replyAction = action to remoteInputs.toList()
                break
            }
        }

        val now = System.currentTimeMillis()
        recentNotifications.entries.removeIf { now - it.value.timestampMs > MAX_NOTIFICATION_AGE_MS }
        replyableNotifications.entries.removeIf { now - it.value.timestampMs > MAX_NOTIFICATION_AGE_MS }

        val appLabel = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault(sbn.packageName.substringAfterLast('.'))

        recentNotifications[sbn.key] = CachedNotification(
            key = sbn.key,
            packageName = sbn.packageName,
            appLabel = appLabel,
            title = title.ifBlank { appLabel },
            messageText = text.take(240),
            timestampMs = sbn.postTime,
            hasDirectReply = replyAction != null
        )
        while (recentNotifications.size > MAX_CACHED_NOTIFICATIONS) {
            val oldestKey = recentNotifications.values.minByOrNull { it.timestampMs }?.key ?: break
            recentNotifications.remove(oldestKey)
        }

        if (replyAction != null) {
            replyableNotifications[sbn.key] = ReplyableNotification(
                key = sbn.key,
                packageName = sbn.packageName,
                senderTitle = title,
                messageText = text,
                timestampMs = sbn.postTime,
                action = replyAction.first,
                remoteInputs = replyAction.second
            )
            while (replyableNotifications.size > MAX_CACHED_NOTIFICATIONS) {
                val oldestKey = replyableNotifications.values.minByOrNull { it.timestampMs }?.key ?: break
                replyableNotifications.remove(oldestKey)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.key?.let {
            replyableNotifications.remove(it)
            recentNotifications.remove(it)
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    /**
     * Replies directly to the most recent notification matching [senderNameQuery] (or the latest
     * messaging notification if [senderNameQuery] is blank) using Android's `RemoteInput` API.
     */
    fun replyToNotification(senderNameQuery: String, replyBody: String): String {
        val candidates = replyableNotifications.values.sortedByDescending { it.timestampMs }
        if (candidates.isEmpty()) {
            return "No recent replyable messaging notifications found."
        }
        val target = if (senderNameQuery.isBlank()) {
            candidates.first()
        } else {
            candidates.firstOrNull {
                it.senderTitle.contains(senderNameQuery, ignoreCase = true)
            } ?: return "No recent notification from '$senderNameQuery' with direct reply support."
        }

        return try {
            val fillInIntent = Intent()
            val resultsBundle = Bundle()
            for (remoteInput in target.remoteInputs) {
                resultsBundle.putCharSequence(remoteInput.resultKey, replyBody)
            }
            RemoteInput.addResultsToIntent(target.remoteInputs.toTypedArray(), fillInIntent, resultsBundle)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                RemoteInput.setResultsSource(fillInIntent, RemoteInput.SOURCE_FREE_FORM_INPUT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val opts = android.app.ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle()
                target.action.actionIntent.send(this, 0, fillInIntent, null, null, null, opts)
            } else {
                target.action.actionIntent.send(this, 0, fillInIntent)
            }
            replyableNotifications.remove(target.key)
            recentNotifications.remove(target.key)
            "Replied to ${target.senderTitle}: \"$replyBody\""
        } catch (e: Exception) {
            "Failed to send notification reply: ${e.message}"
        }
    }

    /** Marks matching notifications as read (when an action is offered) or dismisses them cleanly. */
    fun dismissOrMarkRead(query: String = "", markAsRead: Boolean = false): String {
        val q = query.trim().lowercase()
        val matches = recentNotifications.values
            .sortedByDescending { it.timestampMs }
            .filter { n ->
                q.isBlank() ||
                    n.title.lowercase().contains(q) ||
                    n.appLabel.lowercase().contains(q) ||
                    n.messageText.lowercase().contains(q)
            }
        if (matches.isEmpty()) {
            return if (q.isBlank()) "No recent notifications to clear." else "No notifications matching '$query'."
        }
        var count = 0
        for (entry in matches) {
            if (markAsRead) {
                val sbn = runCatching { activeNotifications?.firstOrNull { it.key == entry.key } }.getOrNull()
                val readAction = sbn?.notification?.actions?.firstOrNull { act ->
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                        act.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ) ||
                        act.title?.toString()?.contains("read", ignoreCase = true) == true
                }
                if (readAction?.actionIntent != null) {
                    runCatching { readAction.actionIntent.send() }.onSuccess { count++ }
                } else {
                    runCatching { cancelNotification(entry.key) }.onSuccess { count++ }
                }
            } else {
                runCatching { cancelNotification(entry.key) }.onSuccess { count++ }
            }
            recentNotifications.remove(entry.key)
            replyableNotifications.remove(entry.key)
        }
        return if (count > 0) {
            if (markAsRead) "Marked $count notification(s) as read." else "Dismissed $count notification(s)."
        } else {
            "Failed to update notifications."
        }
    }

    /**
     * Summarizes the latest unread notifications for *"Read my notifications"* and daily briefings.
     */
    fun getRecentMessagesSummary(limit: Int = 8): String {
        val allRecent = recentNotifications.values
            .sortedByDescending { it.timestampMs }
            .take(limit)
        if (allRecent.isNotEmpty()) {
            return allRecent.joinToString("\n") {
                val prefix = if (it.appLabel.isNotBlank() && !it.title.equals(it.appLabel, ignoreCase = true)) {
                    "[${it.appLabel}] ${it.title}"
                } else {
                    it.title
                }
                "• $prefix: ${it.messageText}"
            }
        }
        val replyable = replyableNotifications.values
            .sortedByDescending { it.timestampMs }
            .take(limit)
        if (replyable.isEmpty()) return "You have no recent unread notifications."
        return replyable.joinToString("\n") { "• ${it.senderTitle}: ${it.messageText}" }
    }

    /**
     * Controls the active `MediaController` via `MediaSessionManager.getActiveSessions`.
     */
    fun controlActiveMediaSession(action: String, seekPositionMs: Long = 0L, value: String = ""): String? {
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
        val component = ComponentName(this, FossistantNotificationAndMediaService::class.java)
        val controllers: List<MediaController> = try {
            msm.getActiveSessions(component)
        } catch (_: SecurityException) {
            return null
        }
        // The app that is actually playing, not just the top session (a paused app can rank above it).
        val activeController = controllers.firstOrNull {
            it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull() ?: return null
        val metadata = activeController.metadata
        val trackTitle = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        val track = trackTitle?.let { if (artist.isNotEmpty()) "$it by $artist" else it } ?: "the music"

        val controls = activeController.transportControls
        val state = activeController.playbackState
        // Where playback is now (the saved position moves on while playing).
        fun position(): Long {
            val s = state ?: return 0L
            val elapsed = if (s.state == android.media.session.PlaybackState.STATE_PLAYING) {
                ((android.os.SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
            } else 0L
            return (s.position + elapsed).coerceAtLeast(0L)
        }
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
        fun seekBy(deltaMs: Long): String {
            val target = (position() + deltaMs).let { if (duration != null) it.coerceAtMost(duration) else it }.coerceAtLeast(0L)
            controls.seekTo(target)
            return "${if (deltaMs >= 0) "Skipped ahead" else "Went back"} ${kotlin.math.abs(deltaMs) / 1000} seconds."
        }
        val amountMs = parseDurationMs(value)

        return when (action.trim().lowercase().replace(' ', '_')) {
            "pause" -> { controls.pause(); "Paused $track." }
            "stop" -> { controls.stop(); "Stopped $track." }
            "play", "resume" -> { controls.play(); "Playing $track." }
            "next", "skip" -> { controls.skipToNext(); "Skipped to the next track." }
            "previous", "prev", "back" -> { controls.skipToPrevious(); "Went back to the previous track." }
            "restart", "replay", "start_over" -> { controls.seekTo(0L); controls.play(); "Started $track from the beginning." }
            "forward", "fast_forward", "skip_forward" -> seekBy(amountMs ?: 30_000L)
            "rewind", "skip_back", "skip_backward" -> seekBy(-(amountMs ?: 15_000L))
            "seek" -> {
                val target = amountMs ?: seekPositionMs
                controls.seekTo(target)
                "Moved to ${target / 60_000}:${"%02d".format((target / 1000) % 60)} in $track."
            }
            "shuffle_on", "shuffle" -> { compatMode(controls, "SHUFFLE", 1); "Shuffle on." }
            "shuffle_off" -> { compatMode(controls, "SHUFFLE", 0); "Shuffle off." }
            "repeat_one" -> { compatMode(controls, "REPEAT", 1); "Repeating this track." }
            "repeat", "repeat_all", "repeat_on" -> { compatMode(controls, "REPEAT", 2); "Repeat on." }
            "repeat_off" -> { compatMode(controls, "REPEAT", 0); "Repeat off." }
            "speed" -> {
                val speed = value.trim().removeSuffix("x").toFloatOrNull()?.coerceIn(0.25f, 4f) ?: return "Say a speed like 1.5."
                controls.setPlaybackSpeed(speed)
                "Playback speed set to ${speed}x."
            }
            "like", "thumbs_up" -> { controls.setRating(android.media.Rating.newThumbRating(true)); "Liked $track." }
            "dislike", "thumbs_down" -> { controls.setRating(android.media.Rating.newThumbRating(false)); "Disliked $track." }
            "whats_playing", "now_playing" -> if (trackTitle != null) {
                val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(activeController.packageName, 0)) }.getOrNull()
                "Now playing: $track${app?.let { " in $it" }.orEmpty()}."
            } else "Nothing is playing right now."
            else -> null
        }
    }

    /**
     * Shuffle / repeat: the framework controller has no call for them, but apps built on MediaSessionCompat or
     * Media3 (nearly all players) accept the support library's custom actions. [kind] is SHUFFLE (0 off, 1 all)
     * or REPEAT (0 off, 1 one, 2 all).
     */
    private fun compatMode(controls: MediaController.TransportControls, kind: String, mode: Int) {
        val prefix = "android.support.v4.media.session.action"
        controls.sendCustomAction("$prefix.SET_${kind}_MODE", Bundle().apply { putInt("$prefix.ARGUMENT_${kind}_MODE", mode) })
    }

    companion object {
        /** `30`, `30s`, `2 min`, `1:30` -> milliseconds; null when empty or unreadable. */
        fun parseDurationMs(value: String): Long? {
            val v = value.trim().lowercase()
            if (v.isEmpty()) return null
            Regex("^(\\d+):(\\d{1,2})$").find(v)?.let { return (it.groupValues[1].toLong() * 60 + it.groupValues[2].toLong()) * 1000 }
            val m = Regex("^(\\d+)\\s*(s|sec|secs|seconds?|m|min|mins|minutes?)?$").find(v) ?: return null
            val n = m.groupValues[1].toLong()
            return if (m.groupValues[2].startsWith("m")) n * 60_000 else n * 1000
        }

        private const val MAX_CACHED_NOTIFICATIONS = 25
        private const val MAX_NOTIFICATION_AGE_MS = 24 * 60 * 60 * 1000L

        @Volatile
        var activeInstance: FossistantNotificationAndMediaService? = null
            private set

        private val replyableNotifications = ConcurrentHashMap<String, ReplyableNotification>()
        private val recentNotifications = ConcurrentHashMap<String, CachedNotification>()
    }
}
