package org.fossistant.assistant

import org.fossistant.assistant.model.CalendarUndo
import org.fossistant.assistant.model.ToolExecutionResult
import org.fossistant.assistant.tools.CalendarEvents
import org.fossistant.assistant.tools.CalendarEvents.CalendarRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class CalendarEventsTest {

    /** Thursday morning. */
    private val now = LocalDateTime.of(2026, 12, 24, 10, 0)
    private fun dec(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)
    private fun event(time: String) = (CalendarEvents.plan("dentist", time, now) as? CalendarEvents.Plan.Ok)?.event

    @Test
    fun `an event lasts an hour unless its end or length is said`() {
        val expected = mapOf(
            "friday 17:00" to (dec(25, 17) to dec(25, 18)),
            "tomorrow 15:00-16:30" to (dec(25, 15) to dec(25, 16, 30)),
            "tomorrow from 3 to 5 pm" to (dec(25, 15) to dec(25, 17)),
            "tomorrow 3pm to 5pm" to (dec(25, 15) to dec(25, 17)),
            "tomorrow 9 to 11" to (dec(25, 9) to dec(25, 11)),
            "tomorrow 11 to 1pm" to (dec(25, 11) to dec(25, 13)),
            "tomorrow 11:00-12:00" to (dec(25, 11) to dec(25, 12)),
            "friday 3-5" to (dec(25, 15) to dec(25, 17)),
            "28 december 22:00-01:00" to (dec(28, 22) to dec(29, 1)),
            "2026-12-28 15:00-16:00" to (dec(28, 15) to dec(28, 16)),
            "28.12.2026 15:00 until 18:00" to (dec(28, 15) to dec(28, 18)),
            "friday 17:00 for 2 hours" to (dec(25, 17) to dec(25, 19)),
            "friday 17:00 for an hour and a half" to (dec(25, 17) to dec(25, 18, 30)),
            "friday 17:00 for 1 hour and 15 minutes" to (dec(25, 17) to dec(25, 18, 15)),
            "in 2 hours" to (dec(24, 12) to dec(24, 13))
        )
        for ((text, times) in expected) assertEquals(text, times, event(text)?.let { it.start to it.end })
        assertEquals("Dentist", event("friday 17:00")?.title)
    }

    @Test
    fun `a day without a time is an all-day event`() {
        for (text in listOf("28 december", "2026-12-28", "monday", "all day monday", "in 4 days", "monday all day")) {
            val event = event(text)
            assertTrue(text, event?.allDay == true)
            assertEquals(text, dec(28, 0) to dec(29, 0), event!!.start to event.end)
            assertEquals("midnight UTC", dec(28, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), CalendarEvents.startMs(event))
        }
        assertEquals(dec(24, 0), event("today")?.start)
        assertFalse(event("tomorrow morning")!!.allDay)
    }

    @Test
    fun `repeating events`() {
        assertEquals("FREQ=WEEKLY", event("every monday 9:00-10:00")?.rrule)
        assertEquals(dec(28, 9), event("every monday 9:00-10:00")?.start)
        assertEquals("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", event("every weekday 08:00")?.rrule)
        assertEquals(dec(25, 8), event("every weekday 08:00")?.start)
        val birthday = event("5 march every year")!!
        assertEquals("FREQ=YEARLY", birthday.rrule)
        assertTrue(birthday.allDay)
        assertEquals(LocalDateTime.of(2027, 3, 5, 0, 0), birthday.start)
        assertNull(event("friday 17:00")?.rrule)
    }

    @Test
    fun `nothing is added for a time it can't read`() {
        for (text in listOf(
            "", "sometime soon", "every 2 weeks", "28 to 30 december", "december 28-30", "28 december to 2 january",
            "2026-12-28 to 2026-12-30", "monday to wednesday", "friday for 3 days", "friday for 2 hours", "friday 17:00 for 2 months"
        )) assertNull(text, event(text))
        val result = CalendarEvents.add(null, "Dentist", "")
        assertFalse(result.success)
    }

    @Test
    fun `the chip says what was really saved`() {
        assertEquals("Tomorrow, 15:00–16:30", CalendarEvents.describe(event("tomorrow 15:00-16:30")!!, null, now))
        assertEquals("Mon, Dec 28, all day (every year)", CalendarEvents.describe(event("28 december yearly")!!, null, now))
    }

    @Test
    fun `new events go to the main visible calendar`() {
        val holidays = CalendarRow(1, isPrimary = false, isGoogle = true, isVisible = true)
        val local = CalendarRow(2, isPrimary = true, isGoogle = false, isVisible = true)
        val main = CalendarRow(3, isPrimary = true, isGoogle = true, isVisible = true)
        val hidden = CalendarRow(0, isPrimary = true, isGoogle = true, isVisible = false)
        assertEquals(main, CalendarEvents.choose(listOf(hidden, holidays, local, main)))
        assertEquals(local, CalendarEvents.choose(listOf(hidden, holidays, local)))
        assertEquals(hidden, CalendarEvents.choose(listOf(hidden)))
        assertNull(CalendarEvents.choose(emptyList()))
    }

    @Test
    fun `undo survives saving the chat and old chats still load`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = false }
        val result = ToolExecutionResult("create_calendar_event", true, "Added", undo = CalendarUndo(7, "Dentist", 5L))
        assertEquals(result, json.decodeFromString<ToolExecutionResult>(json.encodeToString(ToolExecutionResult.serializer(), result)))
        assertNull(json.decodeFromString<ToolExecutionResult>("""{"toolName":"x","success":true,"summary":"y"}""").undo)
    }
}
