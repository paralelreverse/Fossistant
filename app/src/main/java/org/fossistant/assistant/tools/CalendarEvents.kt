package org.fossistant.assistant.tools

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.core.content.ContextCompat
import org.fossistant.assistant.features.ReminderRepeat
import org.fossistant.assistant.features.Reminders
import org.fossistant.assistant.model.CalendarUndo
import org.fossistant.assistant.model.ToolExecutionResult
import org.fossistant.assistant.util.AppLogger
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/** Adds events to the phone's calendar for the `create_calendar_event` tool, and takes them back out for Undo. */
internal object CalendarEvents {
    private const val TOOL = "create_calendar_event"
    private const val TAG = "CalendarEvents"
    /** The notice an event gets; the calendar editor would have added one too. */
    private const val NOTICE_MINUTES = 30

    /** An event to add. An all-day one starts at midnight and ends at the next. */
    data class Event(
        val title: String,
        val start: LocalDateTime,
        val end: LocalDateTime,
        val allDay: Boolean = false,
        val rrule: String? = null,
        val repeatLabel: String? = null
    )

    sealed interface Plan {
        data class Ok(val event: Event) : Plan
        data class Unclear(val message: String) : Plan
    }

    // ---- Reading "friday 15:00-16:30" ----

    private const val MONTH = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*"
    private const val TO = "\\s*(?:-|–|—|\\bto\\b|\\buntil\\b|\\btill\\b)\\s*"
    private const val DAY = "\\d{1,2}(?:st|nd|rd|th)?"
    private val SEVERAL_DAYS = listOf(
        Regex("\\b$DAY$TO$DAY\\s+(?:of\\s+)?$MONTH\\b"),
        Regex("\\b$DAY\\s+(?:of\\s+)?$MONTH$TO$DAY\\s+(?:of\\s+)?$MONTH\\b"),
        Regex("\\b$MONTH\\s+$DAY$TO(?:$MONTH\\s+)?$DAY\\b(?!\\s*(?::|[ap]\\.?m))"),
        Regex("\\d{4}-\\d{1,2}-\\d{1,2}$TO\\d{4}-\\d"),
        Regex("\\bfor\\s+(?:(?!1\\s)\\d+\\s+days?|\\d+\\s+(?:weeks?|months?))\\b"),
        Regex("${ReminderTime.WEEKDAY_NAME.pattern}$TO${ReminderTime.WEEKDAY_NAME.pattern}")
    )
    private val YEARLY = Regex("\\b(?:(?:every|each)\\s+year|yearly|annually)\\b")
    private val ALL_DAY = Regex("\\b(?:all[\\s-]day|for\\s+1\\s+day)\\b")
    private val LENGTH = Regex("\\bfor\\s+(?:about\\s+)?(\\d+(?:\\.\\d+)?)\\s*(h|m)(?:ours?|rs?|in(?:ute)?s?)?\\b(?:\\s*(?:and\\s+)?(\\d+)\\s*m(?:in(?:ute)?s?)?\\b)?")
    private const val CLOCK = "(\\d{1,2})(?:[:.](\\d{2}))?\\s*(?:([ap])\\.?m\\b\\.?)?"
    private val RANGE = Regex("(?:\\bfrom\\s+)?(?<![\\d:.\\-/])$CLOCK$TO$CLOCK(?![\\d:/\\-])")
    private val DAY_NAMED = Regex("\\b(?:today|tomorrow|tonight)\\b")

    /** Works out the event Gemma asked for: [title], and [time] such as "tomorrow 15:00-16:00" or "28 december". */
    fun plan(title: String, time: String, now: LocalDateTime = LocalDateTime.now()): Plan {
        val name = title.trim().ifBlank { "Event" }.replaceFirstChar { it.uppercase() }
        if (time.isBlank()) return Plan.Unclear("No day or time was given, so nothing was added. Ask when \"$name\" is.")
        val unreadable = Plan.Unclear("I couldn't tell when \"$time\" is, so nothing was added. Ask for the day and time.")

        var text = AppShortcutsAndAssistantApiBridge.numberWordsToDigits(time.trim().lowercase(Locale.ENGLISH))
        if (SEVERAL_DAYS.any { it.containsMatchIn(text) }) {
            return Plan.Unclear("Events over several days can't be added from here, so nothing was added. Tell the user to add it in the calendar app.")
        }
        val yearly = YEARLY.containsMatchIn(text)
        val saidAllDay = ALL_DAY.containsMatchIn(text)
        text = ALL_DAY.replace(YEARLY.replace(text, " "), " ")

        val length = LENGTH.find(text)?.let { m ->
            text = text.removeRange(m.range)
            val minutes = m.groupValues[1].toDouble() * (if (m.groupValues[2] == "h") 60 else 1)
            Duration.ofMinutes(minutes.toLong() + (m.groupValues[3].toLongOrNull() ?: 0L))
        }
        if (length != null && (length < Duration.ofMinutes(1) || length > Duration.ofDays(1))) return unreadable

        val range = RANGE.find(text)?.takeIf { m ->
            // A bare "3-5" is a time only next to a day; otherwise it could be a date.
            val clear = m.groupValues.let { it[2] + it[3] + it[5] + it[6] }.isNotEmpty() || Regex("[a-z]{2}").containsMatchIn(m.value)
            clear || DAY_NAMED.containsMatchIn(text) || ReminderTime.WEEKDAY_NAME.containsMatchIn(text)
        }
        range?.let { text = text.replaceRange(it.range, startOf(it)) }

        val parsed = ReminderTime.parse(text, now)
            ?: if (text.trim() == "today") ReminderTime.Parsed(now, ReminderRepeat.ONCE, hasTime = false) else return unreadable
        if (!parsed.hasTime && (range != null || length != null)) return unreadable
        val first = Reminders.nextOccurrence(parsed.at, parsed.repeat, now)

        val allDay = saidAllDay || !parsed.hasTime
        val start = if (allDay) first.toLocalDate().atStartOfDay() else first
        val end = when {
            allDay -> start.plusDays(1)
            range != null -> endOf(range, start) ?: return unreadable
            else -> start.plus(length ?: Duration.ofHours(1))
        }
        val rule = when (parsed.repeat) {
            ReminderRepeat.DAILY -> "FREQ=DAILY"
            ReminderRepeat.WEEKDAYS -> "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"
            ReminderRepeat.WEEKLY -> "FREQ=WEEKLY"
            ReminderRepeat.MONTHLY -> "FREQ=MONTHLY"
            ReminderRepeat.ONCE -> if (yearly) "FREQ=YEARLY" else null
        }
        val label = if (parsed.repeat != ReminderRepeat.ONCE) parsed.repeat.label.lowercase() else if (yearly) "every year" else null
        return Plan.Ok(Event(name, start, end, allDay, rule, label))
    }

    /** The start of "3 to 5 pm" is 3 pm too, that of "11 to 1 pm" isn't. */
    private fun startOf(range: MatchResult): String {
        val (hour, minute, half, endHour, _, endHalf) = range.destructured
        val shared = half.isEmpty() && endHalf.isNotEmpty() && !hour.startsWith("0") &&
            hour.toInt() <= 12 && hour.toInt() % 12 < endHour.toInt() % 12
        val suffix = half.ifEmpty { if (shared) endHalf else "" }
        return " $hour${if (minute.isEmpty()) "" else ":$minute"}${if (suffix.isEmpty()) "" else " ${suffix}m"} "
    }

    /** The first such time after [start]; without am or pm, 5 is whichever comes first. */
    private fun endOf(range: MatchResult, start: LocalDateTime): LocalDateTime? {
        val (hourText, minuteText, half) = range.groupValues.takeLast(3)
        val hour = hourText.toInt()
        val minute = minuteText.toIntOrNull() ?: 0
        if (hour > 24 || minute > 59) return null
        val hours = when {
            half == "a" -> listOf(hour % 12)
            half == "p" -> listOf(hour % 12 + 12)
            hour in 1..12 && !hourText.startsWith("0") -> listOf(hour % 12, hour % 12 + 12)
            else -> listOf(hour % 24)
        }
        val today = hours.map { start.toLocalDate().atTime(it, minute) }
        return (today + today.map { it.plusDays(1) }).first { it.isAfter(start) }
    }

    /** "Fri, Dec 25, 15:00–16:00", "Tomorrow, all day", with "(every week)" for a repeating one. */
    fun describe(event: Event, context: Context?, now: LocalDateTime = LocalDateTime.now()): String {
        val times = if (event.allDay) "all day" else
            "${Reminders.formatTime(event.start.toLocalTime(), context)}–${Reminders.formatTime(event.end.toLocalTime(), context)}"
        return "${Reminders.formatDay(event.start.toLocalDate(), now.toLocalDate())}, $times" + (event.repeatLabel?.let { " ($it)" } ?: "")
    }

    // ---- The phone's calendar ----

    data class CalendarRow(val id: Long, val isPrimary: Boolean, val isGoogle: Boolean, val isVisible: Boolean)

    /** Where a new event goes: a calendar the user sees, their account's main one if there is one. */
    fun choose(calendars: List<CalendarRow>): CalendarRow? = calendars.minWithOrNull(
        compareByDescending<CalendarRow> { it.isVisible }.thenByDescending { it.isPrimary }.thenByDescending { it.isGoogle }.thenBy { it.id }
    )

    fun canWrite(context: Context): Boolean = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        .all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** Backs the `create_calendar_event` tool. */
    fun add(context: Context?, title: String, time: String): ToolExecutionResult {
        val event = when (val plan = plan(title, time)) {
            is Plan.Unclear -> return ToolExecutionResult(TOOL, false, plan.message)
            is Plan.Ok -> plan.event
        }
        val detail = "${event.title} • ${describe(event, context)}"
        val saved = ToolExecutionResult(TOOL, true, "Added to the calendar: $detail.", displayDetail = detail)
        if (context == null) return saved
        val allowed = canWrite(context)
        if (allowed) {
            try {
                val calendar = writableCalendar(context)
                if (calendar != null) {
                    // Gemma sometimes makes the same call twice. What was there before gets no Undo.
                    if (exists(context, calendar, event)) return saved.copy(summary = "Already in the calendar: $detail.")
                    insert(context, calendar, event)?.let { id ->
                        return saved.copy(undo = CalendarUndo(id, event.title, startMs(event)))
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "Couldn't save an event directly: ${e.message}", e)
            }
        }
        return openEditor(context, event, detail, allowed)
    }

    /** Without calendar access (or a calendar to write to) the user saves the event in their calendar app. */
    private fun openEditor(context: Context, event: Event, detail: String, allowed: Boolean): ToolExecutionResult = try {
        context.startActivity(
            Intent(Intent.ACTION_INSERT, Events.CONTENT_URI)
                .putExtra(Events.TITLE, event.title)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs(event))
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs(event))
                .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, event.allDay)
                .apply { event.rrule?.let { putExtra(Events.RRULE, it) } }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        ToolExecutionResult(
            TOOL, true,
            "Not saved yet: the calendar app is open with $detail filled in. Tell the user to tap Save there." +
                if (allowed) "" else " If they allow Calendar access in Settings > Setup & guide, events are saved directly.",
            displayDetail = detail,
            needsUser = true
        )
    } catch (e: Exception) {
        ToolExecutionResult(TOOL, false, "The event wasn't added: ${if (allowed) "no calendar on this phone accepts it" else "Calendar access isn't allowed"}.")
    }

    private fun writableCalendar(context: Context): Long? {
        val rows = mutableListOf<CalendarRow>()
        context.contentResolver.query(
            Calendars.CONTENT_URI,
            arrayOf(Calendars._ID, Calendars.IS_PRIMARY, Calendars.ACCOUNT_TYPE, Calendars.VISIBLE, Calendars.OWNER_ACCOUNT, Calendars.ACCOUNT_NAME),
            "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR}", null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val isPrimary = c.getInt(1) == 1 || !c.getString(4).isNullOrBlank() && c.getString(4) == c.getString(5)
                rows += CalendarRow(c.getLong(0), isPrimary, isGoogle = c.getString(2) == "com.google", isVisible = c.getInt(3) == 1)
            }
        }
        return choose(rows)?.id
    }

    private fun exists(context: Context, calendar: Long, event: Event): Boolean = context.contentResolver.query(
        Events.CONTENT_URI, arrayOf(Events._ID),
        "${Events.CALENDAR_ID} = ? AND ${Events.TITLE} = ? AND ${Events.DTSTART} = ? AND ${Events.DELETED} = 0",
        arrayOf(calendar.toString(), event.title, startMs(event).toString()), null
    )?.use { it.count > 0 } ?: false

    private fun insert(context: Context, calendar: Long, event: Event): Long? {
        val values = ContentValues().apply {
            put(Events.CALENDAR_ID, calendar)
            put(Events.TITLE, event.title)
            put(Events.DTSTART, startMs(event))
            put(Events.EVENT_TIMEZONE, if (event.allDay) "UTC" else ZoneId.systemDefault().id)
            put(Events.ALL_DAY, if (event.allDay) 1 else 0)
            if (event.rrule == null) {
                put(Events.DTEND, endMs(event))
            } else {
                // Repeating events have a length instead of an end.
                put(Events.RRULE, event.rrule)
                put(Events.DURATION, if (event.allDay) "P1D" else "PT${Duration.between(event.start, event.end).toMinutes()}M")
            }
        }
        val id = context.contentResolver.insert(Events.CONTENT_URI, values)?.let(ContentUris::parseId) ?: return null
        if (!event.allDay) runCatching {
            context.contentResolver.insert(
                CalendarContract.Reminders.CONTENT_URI,
                ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, id)
                    put(CalendarContract.Reminders.MINUTES, NOTICE_MINUTES)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                }
            )
        }
        return id
    }

    /** Takes an added event out again. Null when that worked, otherwise why not. */
    fun undo(context: Context, undo: CalendarUndo): String? {
        if (!canWrite(context)) return "Calendar access isn't allowed any more, so \"${undo.title}\" is still in your calendar."
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, undo.eventId)
        return try {
            val unchanged = context.contentResolver.query(uri, arrayOf(Events.TITLE, Events.DTSTART, Events.DELETED), null, null, null)?.use { c ->
                if (!c.moveToFirst() || c.getInt(2) == 1) return null // already gone
                c.getString(0) == undo.title && c.getLong(1) == undo.startMs
            }
            if (unchanged != true) return "\"${undo.title}\" was changed in the meantime, so it stays. You can delete it in your calendar app."
            if (context.contentResolver.delete(uri, null, null) > 0) null else "The calendar didn't remove \"${undo.title}\"."
        } catch (e: Exception) {
            AppLogger.w(TAG, "Undo failed: ${e.message}", e)
            "Couldn't remove \"${undo.title}\" from the calendar."
        }
    }

    /** Calendars keep all-day events at midnight UTC. */
    private fun ms(time: LocalDateTime, allDay: Boolean): Long =
        time.atZone(if (allDay) ZoneOffset.UTC else ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun startMs(event: Event): Long = ms(event.start, event.allDay)
    private fun endMs(event: Event): Long = ms(event.end, event.allDay)
}
