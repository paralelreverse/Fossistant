package org.fossistant.assistant.features

import org.fossistant.assistant.tools.AppShortcutsAndAssistantApiBridge
import org.fossistant.assistant.tools.ReminderTime
import org.fossistant.assistant.tools.SpokenMatch
import java.time.Duration
import java.time.LocalDateTime
import java.util.Locale

/** Finds and moves saved reminders and scheduled tasks for the `manage_reminders` tool. */
internal object ReminderEdits {

    /** A reminder or a scheduled task. [at] is when it's next due, or was due if it's still open. */
    data class Entry(val id: String, val isTask: Boolean, val text: String, val at: LocalDateTime?, val createdMs: Long = 0L)

    sealed interface Pick {
        data class Found(val entries: List<Entry>) : Pick
        /** More than one fits. */
        data class Ask(val entries: List<Entry>) : Pick
        data object None : Pick
    }

    private val TASK_WORDS = setOf("task", "tasks")
    private val REMINDER_WORDS = setOf("reminder", "reminders")
    private val FILLER = TASK_WORDS + REMINDER_WORDS +
        setOf("scheduled", "the", "my", "a", "an", "about", "to", "for", "at", "on", "of", "one", "i", "set", "just", "oclock", "o", "clock", "in", "from")
    private val ALL = setOf("all", "every", "everything", "both")
    private val TIME_WORD = Regex(
        "\\d{1,4}(?:am|pm|h|st|nd|rd|th)?|am|pm|p|m|today|tomorrow|tonight|morning|afternoon|evening|night|noon|midnight|this|next|" +
            "half|quarter|past|(?:mon|tues|wednes|thurs|fri|satur|sun)days?|january|february|march|april|may|june|july|august|september|october|november|december"
    )
    private val SAYS_HALF_OF_DAY = Regex("\\d\\s*[ap]\\.?\\s?m\\b|\\b(?:0\\d|1[3-9]|2\\d)[:.h]\\d{2}|morning|afternoon|evening|night|noon")

    /** What [which] ("call mom", "5 o'clock", "tomorrow", "all tasks") means. [many]: several are fine, to list them. */
    fun pick(which: String, entries: List<Entry>, now: LocalDateTime, many: Boolean = false): Pick {
        val said = SpokenMatch.words(which)
        val wantsTask = said.any { it in TASK_WORDS }
        val wantsReminder = said.any { it in REMINDER_WORDS }
        val pool = if (wantsTask == wantsReminder) entries else entries.filter { it.isTask == wantsTask }
        if (pool.isEmpty()) return Pick.None

        val rest = said.filterNot { it in FILLER || it in ALL }
        val all = many || said.any { it in ALL }
        fun answer(found: List<Entry>): Pick = when {
            found.isEmpty() -> Pick.None
            all || found.size == 1 -> Pick.Found(found)
            else -> Pick.Ask(found)
        }
        if (rest.isEmpty()) {
            // "Cancel everything" doesn't say if that includes the scheduled tasks.
            val unclear = !many && all && !wantsTask && !wantsReminder && pool.any { it.isTask } && pool.any { !it.isTask }
            return if (unclear) Pick.Ask(pool) else answer(pool)
        }
        when (rest.singleOrNull()) {
            "last", "latest", "newest" -> return Pick.Found(listOf(pool.filterNot { it.isTask }.maxByOrNull { it.createdMs } ?: pool.last()))
            "next" -> pool.filter { it.at?.isAfter(now) == true }.minByOrNull { it.at!! }?.let { return Pick.Found(listOf(it)) }
        }

        val texts = pool.map { it.text }
        // A time that isn't part of the text has to be right: "call mom on friday" isn't Tuesday's call.
        val spoken = AppShortcutsAndAssistantApiBridge.numberWordsToDigits(which.lowercase(Locale.ENGLISH))
        val (timeWords, otherWords) = SpokenMatch.words(spoken, FILLER + ALL).partition { TIME_WORD.matches(it) }
        val byText = SpokenMatch.find(which, texts, FILLER + ALL)
            .ifEmpty { SpokenMatch.find(otherWords.joinToString(" "), texts, FILLER + ALL) }
            .ifEmpty { SpokenMatch.findInside(which, texts, FILLER) }
            .map { pool[it] }
        val extraTime = timeWords.any { word -> byText.none { word in SpokenMatch.words(it.text) } }
        if (byText.isNotEmpty() && !extraTime) return answer(byText)
        if (byText.isEmpty() && otherWords.isNotEmpty()) return Pick.None
        return answer(atTime(spoken, byText.ifEmpty { pool }, now) ?: byText)
    }

    /** The day, the time or both that [text] names; null when it names neither. */
    private fun read(text: String, now: LocalDateTime): ReminderTime.Parsed? =
        ReminderTime.parse(text, now, repeats = true)?.takeIf { it.hasDate || it.hasTime }

    /** The [entries] due at the time in [text]; null when it holds none this can read. */
    private fun atTime(text: String, entries: List<Entry>, now: LocalDateTime): List<Entry>? {
        val asked = read(text, now)
            ?: return if (Regex("\\btoday\\b").containsMatchIn(text)) entries.filter { it.at?.toLocalDate() == now.toLocalDate() } else null
        val onDay = entries.filter { it.at != null && (!asked.hasDate || it.at.toLocalDate() == asked.at.toLocalDate()) }
        if (!asked.hasTime) return onDay
        val exact = onDay.filter { it.at!!.hour == asked.at.hour && it.at.minute == asked.at.minute }
        // "5 o'clock" can be either.
        if (exact.isNotEmpty() || SAYS_HALF_OF_DAY.containsMatchIn(text)) return exact
        return onDay.filter { it.at!!.hour % 12 == asked.at.hour % 12 && it.at.minute == asked.at.minute }
    }

    private val SHIFT = Regex("^(?:by\\s+)?\\+?(\\d+(?:\\.\\d+)?|an?|half an?)\\s*(m|mins?|minutes?|h|hrs?|hours?|days?|weeks?)\\s*(later|earlier|forward|back|after|before|sooner)?$")

    /** "1 hour later", "+30 minutes" as a duration; null for anything else. "30 minutes" alone counts with [bare]. */
    internal fun shift(text: String, bare: Boolean = false): Duration? {
        val t = AppShortcutsAndAssistantApiBridge.numberWordsToDigits(text.trim().lowercase(Locale.ENGLISH))
        val match = SHIFT.find(t) ?: return null
        val (amount, unit, direction) = match.destructured
        if (direction.isEmpty() && !bare && '+' !in t && !t.startsWith("by ")) return null
        val count = when { amount.startsWith("half") -> 0.5; amount.startsWith("a") -> 1.0; else -> amount.toDouble() }
        val minutes = count * when (unit.first()) { 'm' -> 1; 'h' -> 60; 'd' -> 24 * 60; else -> 7 * 24 * 60 }
        val sign = if (direction in setOf("earlier", "before", "sooner")) -1 else 1
        return Duration.ofMinutes(sign * minutes.toLong()).takeIf { !it.isZero }
    }

    /**
     * [current] (a reminder's next time) moved to [text]: a new time keeps the day, a new day keeps the time. Null
     * when [text] names no time.
     */
    internal fun movedTime(current: LocalDateTime, text: String, now: LocalDateTime): LocalDateTime? {
        shift(text)?.let { return (if (current.isAfter(now)) current else now.withSecond(0).withNano(0)).plus(it) }
        val asked = read(text, now) ?: return null
        val isLater = current.toLocalDate().isAfter(now.toLocalDate())
        return when {
            asked.hasDate && asked.hasTime -> asked.at
            asked.hasDate -> asked.at.toLocalDate().atTime(current.toLocalTime())
            // Read as a time of another day, so "6" is 18:00 whatever the clock says now.
            isLater -> current.toLocalDate().atTime((ReminderTime.parse("tomorrow $text", now) ?: asked).at.toLocalTime())
            else -> (ReminderTime.parse(text, now) ?: asked).at
        }
    }

    /** [reminder] moved to [time], or a message that says why not. */
    fun move(reminder: Reminder, time: String, now: LocalDateTime): Reminders.Request {
        val repeats = reminder.repeat != ReminderRepeat.ONCE
        val nowMs = Reminders.toMs(now)
        val next = if (repeats) Reminders.nextOccurrence(reminder.start, reminder.repeat, now) else reminder.start
        val target = movedTime(next, time, now)
            ?: return Reminders.Request.Unclear("I couldn't tell when \"$time\" is, so nothing was moved. Ask for the new time.")
        // Only the time changed: keep the day it counts from, so "every 31st" stays that.
        val start = if (repeats && target.toLocalDate() == next.toLocalDate()) reminder.start.toLocalDate().atTime(target.toLocalTime()) else target
        val at = Reminders.nextOccurrence(start, reminder.repeat, now)
        if (!at.isAfter(now)) return Reminders.Request.Unclear("\"$time\" has already passed, so nothing was moved. Ask for another time.")
        return Reminders.Request.Ok(
            reminder.copy(at = (if (repeats) start else at).toString(), setAtMs = nowMs, lastRungMs = 0L, snoozedUntilMs = 0L)
        )
    }

    /** [task] moved to [time] (it only has a time of day), or null when that isn't one. */
    fun move(task: ScheduledTask, time: String, now: LocalDateTime): ScheduledTask? {
        val today = now.toLocalDate().atTime(task.hour, task.minute)
        val next = if (today.isAfter(now)) today else today.plusDays(1)
        val target = shift(time)?.let { today.plus(it) } ?: run {
            val asked = read(time, now)?.takeIf { it.hasTime } ?: return null
            if (task.repeat == TaskRepeat.ONCE && asked.hasDate && asked.at.toLocalDate() != now.toLocalDate() && asked.at.isAfter(now.plusDays(1))) return null
            movedTime(next, time, now) ?: return null
        }
        return task.copy(
            hour = target.hour, minute = target.minute, enabled = true,
            lastRunMs = if (task.repeat == TaskRepeat.ONCE) 0L else task.lastRunMs
        )
    }
}
