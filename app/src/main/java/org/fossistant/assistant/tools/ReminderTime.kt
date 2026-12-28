package org.fossistant.assistant.tools

import org.fossistant.assistant.features.ReminderRepeat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Reads when a reminder should ring from text such as "friday 17:00", "in 20 minutes" or "every monday at 9". */
internal object ReminderTime {

    /** The (first) time to ring, and how often when the text says so ("every monday"). */
    data class Parsed(
        val at: LocalDateTime,
        val repeat: ReminderRepeat,
        /** False when the text named only a day ("friday"), which then counts as the morning. */
        val hasTime: Boolean = true,
        /** False when the text named only a time ("17:00"). */
        val hasDate: Boolean = true
    )

    private val DAY = "(mon(?:day)?|tue(?:s(?:day)?)?|wed(?:nesday)?|thu(?:rs(?:day)?)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?)"
    val WEEKDAY_NAME = Regex("\\b${DAY}s?\\b")

    private val REPEATS = listOf(
        Regex("\\b(?:every|each)\\s+(?:weekday|workday)s?\\b|\\b(?:on\\s+)?(?:weekdays|workdays)\\b") to ReminderRepeat.WEEKDAYS,
        Regex("\\b(?:every\\s?day|each\\s+day|daily)\\b") to ReminderRepeat.DAILY,
        Regex("\\b(?:every|each)\\s+(?=morning|afternoon|evening|night)") to ReminderRepeat.DAILY,
        Regex("\\b(?:every|each)\\s+(?=$DAY\\b)") to ReminderRepeat.WEEKLY,
        Regex("\\b(?:(?:every|each)\\s+week|weekly)\\b") to ReminderRepeat.WEEKLY,
        Regex("\\b(?:(?:every|each)\\s+month|monthly)\\b") to ReminderRepeat.MONTHLY
    )
    /** "every 2 hours", "every other day": repeats a reminder can't do, better refused than set once. */
    private val OTHER_REPEAT = Regex("\\b(?:every|each|hourly|yearly|annually)\\b")

    private val DURATION = Regex("(\\d+(?:\\.\\d+)?)\\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)\\b")
    private val DURATION_FILLER = Regex("\\b(?:in|after|and|from now|about)\\b|,")

    private val CLOCK = Regex("(?<![\\d.:])(\\d{1,2})(?:[:.h](\\d{2})(?::\\d{2})?)?(?![\\d:])\\s*(?:([ap])\\.?\\s?m\\b)?")
    private val PAST_HOUR = Regex("\\b(half|quarter)\\s+(past|to)\\s+(\\d{1,2})\\b")
    private val DEFAULT_TIME = LocalTime.of(9, 0)

    /**
     * When [text] says to ring, or null when it names no time this can read. [repeats] is true when the reminder is
     * known to repeat already. The result can lie in the past ("today at 8" said at noon); the caller says so.
     */
    fun parse(
        text: String,
        now: LocalDateTime,
        repeats: Boolean = false,
        monthFirst: Boolean = Locale.getDefault().country == "US"
    ): Parsed? {
        var rest = AppShortcutsAndAssistantApiBridge.numberWordsToDigits(text.trim().lowercase(Locale.ENGLISH))
        if (rest.isEmpty()) return null

        var repeat = ReminderRepeat.ONCE
        for ((regex, value) in REPEATS) {
            val match = regex.find(rest) ?: continue
            repeat = value
            rest = rest.removeRange(match.range).trim()
            break
        }
        if (OTHER_REPEAT.containsMatchIn(rest)) return null
        val repeating = repeats || repeat != ReminderRepeat.ONCE

        durationSeconds(rest)?.let { return Parsed(now.withNano(0).plusSeconds(it), repeat) }

        val today = now.toLocalDate()
        val isIso = Regex("\\b\\d{4}-\\d").containsMatchIn(rest)
        val named = SpokenDate.find(rest, today, monthFirst = monthFirst)
        val tonight = Regex("\\btonight\\b").containsMatchIn(rest)
        val isToday = tonight || Regex("\\b(?:today|this\\s+(?:morning|afternoon|evening))\\b").containsMatchIn(rest)
        val weekday = WEEKDAY_NAME.find(rest)?.let { m -> DayOfWeek.entries.first { it.name.startsWith(m.groupValues[1].take(3).uppercase()) } }
        val date = when {
            named != null -> named.date
            Regex("\\b(?:tomorrow|tmrw)\\b").containsMatchIn(rest) -> today.plusDays(1)
            isToday -> today
            else -> null // a weekday depends on whether today's time has passed, see below
        }
        rest = PAST_HOUR.replace(named?.rest ?: rest) { m ->
            val (part, side, hourText) = m.destructured
            val hour = hourText.toInt()
            val minutes = if (part == "half") 30 else 15
            if (side == "past") "$hour:%02d".format(minutes)
            else "%d:%02d".format(if (hour == 1) 12 else hour - 1, 60 - minutes)
        }

        val partOfDay = when {
            Regex("\\bmorning\\b").containsMatchIn(rest) -> PartOfDay.MORNING
            Regex("\\bafternoon\\b").containsMatchIn(rest) -> PartOfDay.AFTERNOON
            Regex("\\bevening\\b").containsMatchIn(rest) -> PartOfDay.EVENING
            Regex("\\b(?:tonight|night)\\b").containsMatchIn(rest) -> PartOfDay.NIGHT
            else -> null
        }
        val clock = clockIn(rest, exact24h = isIso)

        // "Friday at 5" on a Friday morning means today; "next Friday" never does.
        if (weekday != null && named == null && date == null) {
            val coming = today.with(TemporalAdjusters.nextOrSame(weekday))
            val at = at(coming, clock, partOfDay, preferNext = false, now)
            val skipToday = coming == today && (!at.isAfter(now) || Regex("\\bnext\\b").containsMatchIn(rest))
            return Parsed(if (skipToday) at.plusWeeks(1) else at, repeat, hasTime = clock != null || partOfDay != null)
        }
        if (clock == null && partOfDay == null) {
            // A day without a time rings in the morning; "today" alone doesn't say enough.
            val saysEnough = if (date != null) date != today else repeating
            return if (saysEnough) Parsed((date ?: today).atTime(DEFAULT_TIME), repeat, hasTime = false, hasDate = date != null) else null
        }
        if (date != null) {
            val at = at(date, clock, partOfDay, preferNext = date == today && !repeating, now)
            // "Tonight at 1 am" is after midnight.
            return Parsed(if (tonight && at.hour < 6 && !at.isAfter(now)) at.plusDays(1) else at, repeat)
        }
        val next = at(today, clock, partOfDay, preferNext = !repeating, now)
        return Parsed(if (next.isAfter(now) || repeating) next else at(today.plusDays(1), clock, partOfDay, preferNext = false, now), repeat, hasDate = false)
    }

    private enum class PartOfDay(val usualTime: LocalTime) {
        MORNING(LocalTime.of(9, 0)), AFTERNOON(LocalTime.of(15, 0)), EVENING(LocalTime.of(19, 0)), NIGHT(LocalTime.of(20, 0))
    }

    /** A time as written; [ambiguous] when 5 could be morning or afternoon ("5", "5:30", but not "05:30" or "5 am"). */
    private data class Clock(val hour: Int, val minute: Int, val ambiguous: Boolean, val midnight: Boolean = false)

    private fun clockIn(text: String, exact24h: Boolean): Clock? {
        if (Regex("\\bnoon\\b").containsMatchIn(text)) return Clock(12, 0, ambiguous = false)
        if (Regex("\\bmidnight\\b").containsMatchIn(text)) return Clock(0, 0, ambiguous = false, midnight = true)
        val match = CLOCK.find(text) ?: return null
        val hour = match.groupValues[1].toInt()
        val minute = match.groupValues[2].ifEmpty { "0" }.toInt()
        if (hour > 23 || minute > 59) return null
        return when (match.groupValues[3]) {
            "p" -> Clock(if (hour < 12) hour + 12 else hour, minute, ambiguous = false)
            "a" -> Clock(if (hour == 12) 0 else hour, minute, ambiguous = false)
            else -> Clock(hour, minute, ambiguous = !exact24h && hour in 1..12 && !match.groupValues[1].startsWith("0"))
        }
    }

    /**
     * [clock] on [date]. For an ambiguous hour the part of the day decides, then (with [preferNext]) whichever comes
     * next, then habit: 1 to 6 is the afternoon, 7 to 11 the morning.
     */
    private fun at(date: LocalDate, clock: Clock?, part: PartOfDay?, preferNext: Boolean, now: LocalDateTime): LocalDateTime {
        if (clock == null) return date.atTime(part?.usualTime ?: DEFAULT_TIME)
        // "Midnight" of today is the one ahead.
        if (clock.midnight) return if (date == now.toLocalDate()) date.plusDays(1).atStartOfDay() else date.atStartOfDay()
        if (!clock.ambiguous) return date.atTime(clock.hour, clock.minute)
        val morning = date.atTime(clock.hour % 12, clock.minute)
        val afternoon = morning.plusHours(12)
        return when (part) {
            PartOfDay.MORNING -> if (clock.hour == 12) afternoon else morning
            PartOfDay.AFTERNOON, PartOfDay.EVENING -> afternoon
            PartOfDay.NIGHT -> if (clock.hour in 6..11) afternoon else morning.plusDays(1)
            null -> when {
                clock.hour == 12 -> afternoon
                preferNext && morning.isAfter(now) -> morning
                preferNext && afternoon.isAfter(now) -> afternoon
                clock.hour <= 6 -> afternoon
                else -> morning
            }
        }
    }

    /** "in 1 hour and 30 minutes" in seconds; null when [text] is more than an amount of time. */
    private fun durationSeconds(text: String): Long? {
        val parts = DURATION.findAll(text).toList()
        if (parts.isEmpty() || DURATION_FILLER.replace(DURATION.replace(text, ""), "").isNotBlank()) return null
        return parts.sumOf { m ->
            val unit = when (m.groupValues[2].first()) { 'h' -> 3600.0; 'm' -> 60.0; else -> 1.0 }
            (m.groupValues[1].toDouble() * unit).toLong()
        }.takeIf { it > 0 }
    }
}
