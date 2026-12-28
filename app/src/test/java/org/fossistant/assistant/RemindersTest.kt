package org.fossistant.assistant

import org.fossistant.assistant.features.Reminder
import org.fossistant.assistant.features.ReminderRepeat
import org.fossistant.assistant.features.Reminders
import org.fossistant.assistant.tools.ReminderTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RemindersTest {

    /** Thursday morning. */
    private val now = LocalDateTime.of(2026, 12, 24, 10, 0)
    private val zone = ZoneId.of("Europe/Budapest")

    private fun at(text: String, now: LocalDateTime = this.now) = ReminderTime.parse(text, now)?.at
    private fun dec(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)
    private fun ms(time: LocalDateTime, zone: ZoneId = this.zone) = Reminders.toMs(time, zone)

    @Test
    fun `days and times`() {
        val expected = mapOf(
            "friday 17:00" to dec(25, 17), "Friday at 5" to dec(25, 17), "Friday at 5 am" to dec(25, 5),
            "friday 05:00" to dec(25, 5), "friday" to dec(25, 9), "tomorrow" to dec(25, 9),
            "tomorrow morning" to dec(25, 9), "tomorrow at 7" to dec(25, 7), "tomorrow night at 9" to dec(25, 21),
            "28 december 9:00" to dec(28, 9), "2026-12-28 15:00" to dec(28, 15), "2026-12-28T05:30" to dec(28, 5, 30),
            "next week friday 8:00" to LocalDateTime.of(2027, 1, 1, 8, 0), "in 3 days at 18:00" to dec(27, 18),
            "today 17:00" to dec(24, 17), "tonight" to dec(24, 20), "tonight at 8" to dec(24, 20),
            "tonight at 1 am" to dec(25, 1), "this evening" to dec(24, 19), "midnight" to dec(25, 0),
            "half past 5" to dec(24, 17, 30), "quarter to 6" to dec(24, 17, 45), "noon" to dec(24, 12)
        )
        for ((text, time) in expected) assertEquals(text, time, at(text))
    }

    @Test
    fun `a bare time is the next one`() {
        assertEquals(dec(24, 11), at("at 11"))
        assertEquals(dec(24, 21), at("at 9"))
        assertEquals(dec(25, 8), at("08:00"))
        assertEquals(dec(25, 7), at("7", dec(24, 23)))
        // Said on a Thursday.
        assertEquals(dec(24, 17), at("thursday at 5"))
        assertEquals(dec(31, 9), at("thursday 09:00"))
        assertEquals(dec(31, 17), at("next thursday at 5"))
    }

    @Test
    fun `amounts of time`() {
        assertEquals(dec(24, 10, 20), at("in 20 minutes"))
        assertEquals(dec(24, 11), at("in an hour"))
        assertEquals(dec(24, 10, 30), at("in half an hour"))
        assertEquals(dec(24, 11, 30), at("in 1 hour and 30 minutes"))
        assertEquals(dec(24, 12, 30), at("2.5 hours"))
    }

    @Test
    fun `unreadable times are refused`() {
        for (text in listOf("", "soon", "when I get home", "today", "every 2 hours", "every other day", "25:00")) assertNull(text, at(text))
    }

    @Test
    fun `repeats in the time or on their own`() {
        fun parsed(text: String) = ReminderTime.parse(text, now)
        assertEquals(ReminderTime.Parsed(dec(28, 9), ReminderRepeat.WEEKLY), parsed("every monday at 9"))
        assertEquals(ReminderRepeat.WEEKDAYS, parsed("every weekday 08:00")?.repeat)
        assertEquals(ReminderTime.Parsed(dec(24, 22), ReminderRepeat.DAILY, hasDate = false), parsed("every night at 10"))
        assertEquals(ReminderRepeat.WEEKLY, ReminderRepeat.parse("every friday"))
        assertEquals(ReminderRepeat.ONCE, ReminderRepeat.parse(""))
        assertNull(ReminderRepeat.parse("every 2 hours"))
    }

    private fun ok(text: String, time: String, repeat: String = "once") =
        (Reminders.request(text, time, repeat, now) as Reminders.Request.Ok).reminder

    @Test
    fun `requests from Gemma`() {
        ok("to call Mom", "friday 17:00").let {
            assertEquals("Call Mom", it.text)
            assertEquals(dec(25, 17), it.start)
        }
        // A daily 8:00 set at 10:00 starts tomorrow at 8:00, not tonight at 20:00.
        assertEquals(dec(25, 8), ok("Pills", "8:00", "daily").start)
        assertEquals(dec(25, 17), ok("Bins", "17:00", "every friday").start)
        assertEquals(dec(28, 8), Reminders.nextOccurrence(ok("Standup", "8:00", "weekdays").start, ReminderRepeat.WEEKDAYS, dec(25, 12)))
        for ((text, time, repeat) in listOf(
            Triple("", "17:00", "once"), Triple("X", "today 08:00", "once"), Triple("X", "soon", "once"), Triple("X", "9:00", "every 2 hours")
        )) assertTrue("$text/$time/$repeat", Reminders.request(text, time, repeat, now) is Reminders.Request.Unclear)
    }

    @Test
    fun `monthly on the 31st survives short months`() {
        val start = LocalDateTime.of(2027, 1, 31, 9, 0)
        val february = Reminders.nextOccurrence(start, ReminderRepeat.MONTHLY, start)
        assertEquals(LocalDateTime.of(2027, 2, 28, 9, 0), february)
        assertEquals(LocalDateTime.of(2027, 3, 31, 9, 0), Reminders.nextOccurrence(start, ReminderRepeat.MONTHLY, february))
    }

    @Test
    fun `a one-off rings once, also when it was missed`() {
        val reminder = Reminder(text = "X", at = dec(24, 11).toString(), setAtMs = ms(now))
        assertNull("too early", Reminders.rung(reminder, ms(now), zone))
        // The phone was off until 15:00.
        val rung = Reminders.rung(reminder, ms(dec(24, 15)), zone)
        assertNotNull(rung)
        assertNull(Reminders.nextRingMs(rung!!, zone))
        assertNull("second alarm", Reminders.rung(rung, ms(dec(24, 15)), zone))
    }

    @Test
    fun `a repeating one rings once per time and once for all it missed`() {
        val daily = Reminder(text = "X", at = dec(24, 11).toString(), repeat = ReminderRepeat.DAILY, setAtMs = ms(now))
        val rung = Reminders.rung(daily, ms(dec(24, 11)), zone)!!
        assertNull(Reminders.rung(rung, ms(dec(24, 11)) + 500, zone))
        assertEquals(ms(dec(25, 11)), Reminders.nextRingMs(rung, zone))
        val late = Reminders.rung(rung, ms(dec(28, 15)), zone)!!
        assertEquals(ms(dec(29, 11)), Reminders.nextRingMs(late, zone))
    }

    @Test
    fun `snoozing rings again without losing the next time`() {
        val once = Reminder(text = "X", at = dec(24, 11).toString(), setAtMs = ms(now), lastRungMs = ms(dec(24, 11)), snoozedUntilMs = ms(dec(24, 11, 10)))
        assertEquals(ms(dec(24, 11, 10)), Reminders.nextRingMs(once, zone))
        assertNull(Reminders.nextRingMs(Reminders.rung(once, ms(dec(24, 11, 10)), zone)!!, zone))
        val daily = once.copy(repeat = ReminderRepeat.DAILY)
        assertEquals(ms(dec(25, 11)), Reminders.nextRingMs(Reminders.rung(daily, ms(dec(24, 11, 10)), zone)!!, zone))
    }

    @Test
    fun `17 o'clock stays 17 o'clock in another time zone`() {
        val reminder = Reminder(text = "X", at = dec(25, 17).toString(), setAtMs = ms(now))
        val newYork = ZoneId.of("America/New_York")
        assertEquals(ms(dec(25, 17), newYork), Reminders.nextRingMs(reminder, newYork))
        assertEquals("Tomorrow, 17:00", Reminders.format(Reminders.toMs(dec(25, 17)), now = now))
    }
}
