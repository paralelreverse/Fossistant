package org.fossistant.assistant.features

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.fossistant.assistant.FossistantApp
import org.fossistant.assistant.R
import org.fossistant.assistant.tools.ReminderTime
import org.fossistant.assistant.ui.features.FeaturesActivity
import org.fossistant.assistant.util.AppLogger
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** How often a [Reminder] rings. */
@Serializable
enum class ReminderRepeat(val label: String) {
    ONCE("Once"), DAILY("Every day"), WEEKDAYS("Weekdays"), WEEKLY("Every week"), MONTHLY("Every month");

    companion object {
        /** Null for a repeat reminders don't have ("every 2 hours"). */
        fun parse(text: String): ReminderRepeat? = when (val t = text.trim().lowercase()) {
            "", "once", "one time", "none", "no", "never", "null", "false" -> ONCE
            "daily", "every day", "everyday", "each day" -> DAILY
            "weekdays", "weekday", "every weekday", "workdays", "every workday", "monday to friday" -> WEEKDAYS
            "weekly", "every week", "each week" -> WEEKLY
            "monthly", "every month", "each month" -> MONTHLY
            else -> if (Regex("(?:every |each |on )?\\w+").matches(t) && ReminderTime.WEEKDAY_NAME.containsMatchIn(t)) WEEKLY else null
        }
    }
}

/**
 * Something to be reminded of. It rings as a plain notification, without the language model. [at] is local time
 * ("2026-12-25T17:00"), so 17:00 stays 17:00 in another time zone.
 */
@Serializable
data class Reminder(
    val id: String = newId(),
    val text: String,
    val at: String,
    val repeat: ReminderRepeat = ReminderRepeat.ONCE,
    /** When it was created or last edited; a repeating one doesn't ring for times before this. */
    val setAtMs: Long = System.currentTimeMillis(),
    val lastRungMs: Long = 0L,
    val snoozedUntilMs: Long = 0L
) {
    val start: LocalDateTime get() = LocalDateTime.parse(at)
}

/** Works out reminder times, sets their alarms and shows them. */
object Reminders {
    const val CHANNEL = "reminders"
    private const val TAG = "Reminders"
    private const val NOTIFICATION_TAG = "reminder"
    /** An alarm this much early still counts as on time. */
    private const val EARLY_MS = 1_000L

    sealed interface Request {
        data class Ok(val reminder: Reminder) : Request
        data class Unclear(val message: String) : Request
    }

    /** Builds a reminder from what Gemma passed on: "Call Mom", "friday 17:00", "once". */
    internal fun request(text: String, time: String, repeat: String, now: LocalDateTime = LocalDateTime.now()): Request {
        val what = text.trim().replace(Regex("^(?:remind me\\s+)?(?:to|that|about)\\s+", RegexOption.IGNORE_CASE), "")
            .replaceFirstChar { it.uppercase() }
        if (what.isBlank()) return Request.Unclear("The reminder needs a text. Ask what it is for.")
        val asked = ReminderRepeat.parse(repeat)
            ?: return Request.Unclear("Reminders can repeat every day, on weekdays, every week or every month, not \"$repeat\".")
        // "17:00" with the repeat "every friday".
        val whenText = if (asked == ReminderRepeat.WEEKLY && ReminderTime.WEEKDAY_NAME.containsMatchIn(repeat.lowercase())) "$repeat $time" else time
        val parsed = ReminderTime.parse(whenText, now, repeats = asked != ReminderRepeat.ONCE)
            ?: return Request.Unclear("I couldn't tell when \"$time\" is, so no reminder was set. Ask for the day and time.")
        val every = if (asked != ReminderRepeat.ONCE) asked else parsed.repeat
        if (every == ReminderRepeat.ONCE && !parsed.at.isAfter(now)) {
            return Request.Unclear("\"$time\" has already passed, so no reminder was set. Ask for another time.")
        }
        val first = nextOccurrence(parsed.at, every, now)
        return Request.Ok(Reminder(text = what, at = first.toString(), repeat = every, setAtMs = toMs(now)))
    }

    /** The first time after [after] that a reminder starting at [start] rings; [start] itself for a one-off. */
    internal fun nextOccurrence(start: LocalDateTime, repeat: ReminderRepeat, after: LocalDateTime): LocalDateTime {
        if (repeat == ReminderRepeat.ONCE) return start
        fun nth(n: Long): LocalDateTime = when (repeat) {
            ReminderRepeat.WEEKLY -> start.plusWeeks(n)
            // Counted from the start, so the 31st comes back after a shorter month.
            ReminderRepeat.MONTHLY -> start.plusMonths(n)
            else -> start.plusDays(n)
        }
        val unit = when (repeat) {
            ReminderRepeat.WEEKLY -> ChronoUnit.WEEKS
            ReminderRepeat.MONTHLY -> ChronoUnit.MONTHS
            else -> ChronoUnit.DAYS
        }
        var n = unit.between(start, after).coerceAtLeast(0)
        while (true) {
            val candidate = nth(n++)
            if (!candidate.isAfter(after)) continue
            if (repeat == ReminderRepeat.WEEKDAYS && candidate.dayOfWeek in WEEKEND) continue
            return candidate
        }
    }

    /** When [reminder] rings next; in the past if it was missed (phone off), null when a one-off has rung. */
    internal fun nextRingMs(reminder: Reminder, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val planned = if (reminder.repeat == ReminderRepeat.ONCE) {
            reminder.start.takeIf { reminder.lastRungMs == 0L }
        } else {
            val after = maxOf(reminder.lastRungMs, reminder.setAtMs)
            nextOccurrence(reminder.start, reminder.repeat, Instant.ofEpochMilli(after).atZone(zone).toLocalDateTime())
        }
        return listOfNotNull(planned?.let { toMs(it, zone) }, reminder.snoozedUntilMs.takeIf { it > 0L }).minOrNull()
    }

    /** [reminder] after ringing at [nowMs], or null when it isn't due (already rung, moved, or snoozed meanwhile). */
    internal fun rung(reminder: Reminder, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Reminder? {
        val due = nextRingMs(reminder, zone) ?: return null
        if (due > nowMs + EARLY_MS) return null
        return reminder.copy(lastRungMs = maxOf(nowMs, due), snoozedUntilMs = 0L)
    }

    internal fun toMs(time: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): Long = time.atZone(zone).toInstant().toEpochMilli()

    /** "Today, 17:00", "Fri, Dec 25, 5:00 PM". */
    fun format(ms: Long, context: Context? = null, now: LocalDateTime = LocalDateTime.now()): String {
        val time = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime()
        return "${formatDay(time.toLocalDate(), now.toLocalDate())}, ${formatTime(time.toLocalTime(), context)}"
    }

    fun formatDay(day: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(today, day)) {
        0L -> "Today"
        1L -> "Tomorrow"
        -1L -> "Yesterday"
        else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "EEE, MMM d" else "EEE, MMM d yyyy", Locale.ENGLISH))
    }

    fun formatTime(time: LocalTime, context: Context?): String {
        val is24Hour = context == null || android.text.format.DateFormat.is24HourFormat(context)
        return time.format(DateTimeFormatter.ofPattern(if (is24Hour) "H:mm" else "h:mm a", Locale.ENGLISH))
    }

    // ---- Alarms ----

    private fun store() = FossistantApp.instance?.features?.reminders

    fun save(context: Context, reminder: Reminder) {
        store()?.upsert(reminder) ?: return
        hide(context, reminder.id)
        schedule(context, reminder)
    }

    fun delete(context: Context, id: String) {
        store()?.delete(id)
        context.getSystemService(AlarmManager::class.java)?.cancel(broadcast(context, id, ReminderReceiver.ACTION_RING))
        hide(context, id)
    }

    /** "Done": a one-off is finished, a repeating one waits for its next time. */
    fun done(context: Context, id: String) {
        val reminder = store()?.apply { loadIfNeeded() }?.get(id)
        if (reminder == null || reminder.repeat == ReminderRepeat.ONCE) {
            delete(context, id)
        } else {
            store()?.update(id) { it.copy(snoozedUntilMs = 0L) }?.let { schedule(context, it) }
            hide(context, id)
        }
    }

    fun snooze(context: Context, id: String, minutes: Int) {
        val until = System.currentTimeMillis() + minutes * 60_000L
        store()?.update(id) { it.copy(snoozedUntilMs = until) }?.let { schedule(context, it) }
        hide(context, id)
    }

    /** Sets the alarm of every reminder again; they're lost on a reboot, an app update or a force stop. */
    fun scheduleAll(context: Context) {
        store()?.items?.value?.forEach { schedule(context, it) }
    }

    private fun schedule(context: Context, reminder: Reminder) {
        val pending = broadcast(context, reminder.id, ReminderReceiver.ACTION_RING)
        val next = runCatching { nextRingMs(reminder) }.getOrNull()
        if (next == null) context.getSystemService(AlarmManager::class.java)?.cancel(pending)
        else TaskScheduler.setAlarm(context, next, pending)
    }

    /** Shows the reminder if it's due; a second alarm for the same time does nothing. */
    fun ring(context: Context, id: String, nowMs: Long = System.currentTimeMillis()) {
        var dueMs: Long? = null
        val reminder = store()?.update(id) { current ->
            val rung = rung(current, nowMs)
            dueMs = if (rung != null) nextRingMs(current) else null
            rung ?: current
        } ?: return
        dueMs?.let { show(context, reminder, it) }
        schedule(context, reminder)
    }

    /** One-offs that rang but weren't marked done come back after a restart, which clears all notifications. */
    fun showUnfinished(context: Context) {
        store()?.items?.value
            ?.filter { it.repeat == ReminderRepeat.ONCE && it.lastRungMs > 0L && it.snoozedUntilMs == 0L }
            ?.forEach { show(context, it, toMs(it.start)) }
    }

    // ---- Notification ----

    fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) }
        )
    }

    /** False when the user (or Android) has turned off Fossistant's notifications or this kind of them. */
    fun canNotify(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun show(context: Context, reminder: Reminder, dueMs: Long) {
        if (!canNotify(context)) {
            AppLogger.w(TAG, "A reminder is due but notifications are off")
            return
        }
        val open = PendingIntent.getActivity(
            context,
            reminder.id.hashCode(),
            Intent(context, FeaturesActivity::class.java)
                .putExtra(FeaturesActivity.EXTRA_SCREEN, "REMINDERS")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun action(label: String, name: String) =
            Notification.Action.Builder(null, label, broadcast(context, reminder.id, name)).build()
        val hiddenOnLockScreen = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile_assistant)
            .setContentTitle("Reminder")
            .build()
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile_assistant)
            .setContentTitle(reminder.text)
            .setContentText("Reminder • ${format(dueMs, context)}")
            .setStyle(Notification.BigTextStyle().bigText("${reminder.text}\n${format(dueMs, context)}"))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(hiddenOnLockScreen)
            .setWhen(dueMs)
            .setShowWhen(true)
            .setContentIntent(open)
            .addAction(action("Done", ReminderReceiver.ACTION_DONE))
            .addAction(action("In 10 min", ReminderReceiver.ACTION_SNOOZE_10))
            .addAction(action("In 1 hour", ReminderReceiver.ACTION_SNOOZE_60))
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_TAG, reminder.id.hashCode(), notification)
    }

    private fun hide(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_TAG, id.hashCode())
    }

    private fun broadcast(context: Context, id: String, action: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ReminderReceiver::class.java).setAction(action).setData(Uri.parse("fossistant://reminder/$id")),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
}

/** A reminder's alarm, and the buttons on its notification. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.lastPathSegment ?: return
        val app = FossistantApp.instance ?: return
        app.startedInBackground = true
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        app.appScope.launch(Dispatchers.IO) {
            try {
                app.features.reminders.loadIfNeeded()
                when (intent.action) {
                    ACTION_RING -> Reminders.ring(appContext, id)
                    ACTION_DONE -> Reminders.done(appContext, id)
                    ACTION_SNOOZE_10 -> Reminders.snooze(appContext, id, 10)
                    ACTION_SNOOZE_60 -> Reminders.snooze(appContext, id, 60)
                }
            } catch (t: Throwable) {
                AppLogger.w("ReminderReceiver", "Reminder failed: ${t.message}", t)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_RING = "org.fossistant.assistant.REMINDER_RING"
        const val ACTION_DONE = "org.fossistant.assistant.REMINDER_DONE"
        const val ACTION_SNOOZE_10 = "org.fossistant.assistant.REMINDER_SNOOZE_10"
        const val ACTION_SNOOZE_60 = "org.fossistant.assistant.REMINDER_SNOOZE_60"
    }
}
