package org.fossistant.assistant.tools

import java.time.DateTimeException
import java.time.LocalDate
import java.util.Locale

/**
 * Finds the calendar date in a spoken or typed time such as "28 December at 3pm", "Dec 28th", "2026-12-28 15:00",
 * "in 3 days" or "next week", so its numbers aren't taken for a time of day.
 */
internal object SpokenDate {

    /** [date] and the rest of the text ("at 3pm"), which may hold a time. */
    data class Found(val date: LocalDate, val rest: String)

    private val MONTHS = listOf(
        "jan(?:uary)?", "feb(?:ruary)?", "mar(?:ch)?", "apr(?:il)?", "may", "june?", "july?", "aug(?:ust)?",
        "sept?(?:ember)?", "oct(?:ober)?", "nov(?:ember)?", "dec(?:ember)?"
    )
    private val MONTH = "\\b(${MONTHS.joinToString("|")})\\b\\.?"
    private val YEAR = "(?:,?\\s+(20\\d{2})\\b(?!:))?"

    private val ISO = Regex("\\b(\\d{4})-(\\d{1,2})-(\\d{1,2})t?")
    private val DAY_MONTH = Regex("\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?$MONTH$YEAR")
    private val MONTH_DAY = Regex("$MONTH\\s+(?:the\\s+)?(\\d{1,2})(?:st|nd|rd|th)?\\b(?!\\s*(?::|\\.\\d|[ap]\\.?m))$YEAR")
    private val SLASHES = Regex("\\b(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}|\\d{2}))?\\b(?!\\s*(?:an?\\s+)?hour)")
    private val DOTS = Regex("\\b(\\d{1,2})\\.(\\d{1,2})\\.(?:(\\d{4})\\b|(?=\\s+\\S))")
    private val DAY_AFTER_TOMORROW = Regex("\\b(?:the\\s+)?day after tomorrow\\b")
    private val NEXT_PERIOD = Regex("\\bnext\\s+(week|month)\\b")
    private val AMOUNT = Regex("(?:\\b(in|by)\\s+)?\\b(\\d{1,3})\\s+(days?|weeks?|months?)\\b(?:\\s+(from now|later|earlier|back|ahead))?")

    /**
     * The date in [text], or null when it names none. A date without a year is the next one from [today];
     * "by 2 days" and "2 days later" count from [from] (the event being moved), "in 2 days" from [today].
     */
    fun find(
        text: String,
        today: LocalDate,
        from: LocalDate = today,
        monthFirst: Boolean = Locale.getDefault().country == "US"
    ): Found? {
        val lower = text.lowercase(Locale.ENGLISH)

        fun found(match: MatchResult, date: LocalDate?): Found? =
            date?.let { Found(it, lower.removeRange(match.range).trim()) }

        ISO.find(lower)?.let { m ->
            val (year, month, day) = m.destructured
            found(m, dateOf(year.toInt(), month.toInt(), day.toInt()))?.let { return it }
        }
        DAY_MONTH.find(lower)?.let { m ->
            val (day, month, year) = m.destructured
            found(m, upcoming(year, monthNumber(month), day.toInt(), today))?.let { return it }
        }
        MONTH_DAY.find(lower)?.let { m ->
            val (month, day, year) = m.destructured
            found(m, upcoming(year, monthNumber(month), day.toInt(), today))?.let { return it }
        }
        SLASHES.find(lower)?.let { m ->
            val (a, b, year) = m.destructured
            val first = a.toInt()
            val second = b.toInt()
            val monthIsFirst = if (first > 12) false else if (second > 12) true else monthFirst
            val date = if (monthIsFirst) upcoming(year, first, second, today) else upcoming(year, second, first, today)
            found(m, date)?.let { return it }
        }
        DOTS.find(lower)?.let { m ->
            val (day, month, year) = m.destructured
            found(m, upcoming(year, month.toInt(), day.toInt(), today))?.let { return it }
        }
        DAY_AFTER_TOMORROW.find(lower)?.let { m -> return found(m, today.plusDays(2)) }
        NEXT_PERIOD.find(lower)?.let { m ->
            if (m.groupValues[1] == "month") return found(m, from.plusMonths(1))
            // "Friday next week": that week's Friday, not the coming one.
            val weekday = java.time.DayOfWeek.entries.firstOrNull { it.name.lowercase(Locale.ENGLISH) in lower }
            return found(m, if (weekday == null) from.plusWeeks(1) else today.plusWeeks(1).with(weekday))
        }
        AMOUNT.find(lower)?.let { m ->
            val (lead, amount, unit, tail) = m.destructured
            if (lead.isEmpty() && tail.isEmpty()) return null
            val base = if (lead == "in" || tail == "from now") today else from
            val n = if (tail == "earlier") -amount.toLong() else amount.toLong()
            val date = when {
                unit.startsWith("day") -> base.plusDays(n)
                unit.startsWith("week") -> base.plusWeeks(n)
                else -> base.plusMonths(n)
            }
            return found(m, date)
        }
        return null
    }

    private fun monthNumber(name: String): Int = MONTHS.indexOfFirst { Regex(it).matches(name) } + 1

    private fun upcoming(year: String, month: Int, day: Int, today: LocalDate): LocalDate? {
        if (year.isNotEmpty()) return dateOf(year.toInt().let { if (it < 100) 2000 + it else it }, month, day)
        val thisYear = dateOf(today.year, month, day)
        return if (thisYear == null || thisYear.isBefore(today)) dateOf(today.year + 1, month, day) ?: thisYear else thisYear
    }

    private fun dateOf(year: Int, month: Int, day: Int): LocalDate? = try {
        LocalDate.of(year, month, day)
    } catch (_: DateTimeException) {
        null
    }
}
