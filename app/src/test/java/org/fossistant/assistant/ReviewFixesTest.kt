package org.fossistant.assistant

import org.fossistant.assistant.engine.AiMemoryManager
import org.fossistant.assistant.features.DataBackup
import org.fossistant.assistant.features.JsonListStore
import org.fossistant.assistant.features.LocalNote
import org.fossistant.assistant.features.ScheduledTask
import org.fossistant.assistant.features.TaskRepeat
import org.fossistant.assistant.features.TaskScheduler
import org.fossistant.assistant.tools.AppShortcutsAndAssistantApiBridge
import org.fossistant.assistant.tools.DeviceAndWebToolExecutor
import org.fossistant.assistant.tools.SpokenDate
import org.fossistant.assistant.tools.SystemControls
import org.fossistant.assistant.ui.ChatHistoryStore
import org.fossistant.assistant.ui.PreviousChatSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class ReviewFixesTest {

    private val zone = ZoneId.systemDefault()
    private val now = LocalDateTime.of(2026, 12, 23, 10, 0) // a Wednesday
    private fun ms(time: LocalDateTime) = time.atZone(zone).toInstant().toEpochMilli()
    private fun event(text: String): LocalDateTime? =
        (org.fossistant.assistant.tools.CalendarEvents.plan("X", text, now) as? org.fossistant.assistant.tools.CalendarEvents.Plan.Ok)?.event?.start

    private fun tempDir(): File = Files.createTempDirectory("review").toFile().apply { deleteOnExit() }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < deadline)
            Thread.sleep(10)
        }
    }

    @Test
    fun `calendar dates are read as dates, not as times`() {
        val dec28at3pm = LocalDateTime.of(2026, 12, 28, 15, 0)
        for (text in listOf(
            "Dec 28 at 3pm", "28 December at 3 pm", "28th of December 15:00", "Monday 28 December at 3 p.m.",
            "2026-12-28 15:00", "2026-12-28T15:00", "3pm on December 28th", "December 28, 2026 at 3pm", "28.12.2026 15:00"
        )) assertEquals(text, dec28at3pm, event(text))
        assertEquals(LocalDateTime.of(2027, 1, 3, 10, 0), event("3 January at 10:00"))
        assertEquals(LocalDateTime.of(2026, 12, 25, 9, 0), event("in two days at 9am"))
        assertEquals(LocalDateTime.of(2026, 12, 25, 9, 0), event("day after tomorrow at 9am"))
        assertEquals(LocalDateTime.of(2027, 1, 1, 12, 0), event("next week Friday at noon"))
        assertEquals(LocalDateTime.of(2026, 12, 24, 15, 0), event("tomorrow 3pm"))
        assertEquals(LocalDateTime.of(2026, 12, 23, 12, 0), event("in 2 hours"))
        assertEquals(LocalDateTime.of(2026, 12, 23, 20, 5), event("today at 20.05."))
        assertNull(event("sometime soon"))
    }

    @Test
    fun `slash dates follow the region and moves count from the event`() {
        val today = LocalDate.of(2026, 12, 23)
        assertEquals(LocalDate.of(2027, 2, 1), SpokenDate.find("1/2", today, monthFirst = false)?.date)
        assertEquals(LocalDate.of(2027, 1, 2), SpokenDate.find("1/2", today, monthFirst = true)?.date)
        assertEquals(LocalDate.of(2026, 12, 28), SpokenDate.find("28/12", today, monthFirst = true)?.date)
        assertNull(SpokenDate.find("tomorrow at 11am", today))

        val old = LocalDateTime.of(2026, 12, 30, 14, 0)
        fun moved(text: String) = AppShortcutsAndAssistantApiBridge.parseWhenMs(ms(old), text, ms(now))
        assertEquals(ms(old.plusDays(2)), moved("2 days later"))
        assertEquals(ms(old.plusWeeks(1)), moved("next week"))
        assertEquals(ms(old.plusHours(1)), moved("an hour later"))
        assertEquals(ms(old.plusMinutes(30)), moved("half an hour later"))
    }

    @Test
    fun `clock times with dots and words`() {
        assertEquals(19 to 30, TaskScheduler.parseTime("7:30 p.m."))
        assertEquals(12 to 0, TaskScheduler.parseTime("noon"))
        assertEquals(0 to 0, TaskScheduler.parseTime("at midnight"))
        assertNull(TaskScheduler.parseTime("soon"))
        assertEquals(TaskRepeat.WEEKDAYS, TaskRepeat.parse("every weekday"))
    }

    @Test
    fun `an all-day event belongs to one day only`() {
        val day = LocalDate.of(2026, 12, 23)
        val begin = day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val end = begin + 86_400_000L
        for (id in listOf("Europe/Warsaw", "America/Los_Angeles", "UTC", "Pacific/Auckland")) {
            val z = ZoneId.of(id)
            fun on(d: LocalDate) = AppShortcutsAndAssistantApiBridge.allDayEventIsOnDay(
                begin, end, d.atStartOfDay(z).toInstant().toEpochMilli(), z
            )
            assertTrue(id, on(day))
            assertFalse(id, on(day.plusDays(1)))
            assertFalse(id, on(day.minusDays(1)))
        }
    }

    @Test
    fun `recipe steps keep decimals and lose numbering`() {
        assertEquals(
            listOf("Mix 2.5 dl milk with flour", "Fry for 3 minutes"),
            AppShortcutsAndAssistantApiBridge.splitRecipeSteps("1. Mix 2.5 dl milk with flour. 2. Fry for 3 minutes.")
        )
        assertEquals(listOf("Boil", "Serve"), AppShortcutsAndAssistantApiBridge.splitRecipeSteps("- Boil\n- Serve"))
    }

    @Test
    fun `volume changes always move and never mute by accident`() {
        // 7 steps, now at 3 (42%): +10 means 52%, which used to round down to the same step.
        assertEquals(4, SystemControls.volumeStep(52, 3, 7, relative = true))
        assertEquals(2, SystemControls.volumeStep(38, 3, 7, relative = true))
        assertEquals(1, SystemControls.volumeStep(5, 3, 7, relative = false))
        assertEquals(0, SystemControls.volumeStep(0, 3, 7, relative = false))
        assertEquals(3, SystemControls.volumeStep(45, 3, 7, relative = false))
        assertEquals(7, SystemControls.volumeStep(100, 7, 7, relative = true))
        assertEquals(55, SystemControls.relativePercent("up", 40))
        assertEquals(0, SystemControls.relativePercent("mute", 40))
    }

    @Test
    fun `failed bridge actions count as failed`() {
        val executor = DeviceAndWebToolExecutor(null)
        assertFalse(executor.isBridgeSuccess("Audiobook playback error: no player"))
        assertFalse(executor.isBridgeSuccess("AppSearch query failed: timeout"))
        assertFalse(executor.isBridgeSuccess("No notifications matching 'Ann'."))
        assertTrue(executor.isBridgeSuccess("Opened Bluetooth settings"))
        assertEquals("Freezing rain", executor.decodeWmoWeatherCode(66))
    }

    @Test
    fun `saving before the saved list is loaded keeps what was saved`() {
        val dir = tempDir()
        fun notes(eager: Boolean) = JsonListStore(dir, "notes.json", LocalNote.serializer(), { it.id }, eagerLoad = eager)
        notes(true).upsert(LocalNote(id = "old", title = "Old"))
        waitFor("first save") { notes(true).items.value.size == 1 }
        notes(false).upsert(LocalNote(id = "new", title = "New"))
        waitFor("second save") { notes(true).items.value.map { it.id } == listOf("old", "new") }

        AiMemoryManager(storageDir = dir).rememberFact("Fact one")
        AiMemoryManager(storageDir = dir, eagerLoad = false).rememberFact("Fact two")
        assertEquals(setOf("Fact one", "Fact two"), AiMemoryManager(storageDir = dir).facts.value.map { it.fact }.toSet())

        fun chat(id: String) = PreviousChatSession(id = id, title = id, messages = emptyList())
        ChatHistoryStore(dir).upsert(chat("a"))
        waitFor("chat save") { ChatHistoryStore(dir).sessions.value.size == 1 }
        ChatHistoryStore(dir, eagerLoad = false).upsert(chat("b"))
        waitFor("both chats") { ChatHistoryStore(dir).sessions.value.map { it.id }.toSet() == setOf("a", "b") }
    }

    @Test
    fun `one unreadable item doesn't empty the list, and a deleted one stays deleted`() {
        val dir = tempDir()
        val file = File(dir, "features").apply { mkdirs() }.resolve("notes.json")
        file.writeText("""[{"id":"1","title":"Good"},{"id":"2","title":{"broken":true}}]""")
        val store = JsonListStore(dir, "notes.json", LocalNote.serializer(), { it.id })
        assertEquals(listOf("Good"), store.items.value.map { it.title })
        assertTrue(File(file.parentFile, "notes.json.unreadable").exists())

        assertEquals("Better", store.update("1") { it.copy(title = "Better") }?.title)
        store.delete("1")
        assertNull(store.update("1") { it.copy(title = "Back again") })
        assertTrue(store.items.value.isEmpty())
    }

    @Test
    fun `a task edited while it runs keeps the edit`() {
        val started = ScheduledTask(id = "t", title = "T", instruction = "x", hour = 8, minute = 0, repeat = TaskRepeat.ONCE)
        val done = TaskScheduler.withRunResult(started, started, "ok", 5L)
        assertFalse(done.enabled)
        assertEquals(5L, done.lastRunMs)
        val moved = TaskScheduler.withRunResult(started.copy(hour = 20), started, "ok", 5L)
        assertTrue(moved.enabled)
        assertEquals(0L, moved.lastRunMs)
        assertEquals("ok", moved.lastResult)
    }

    @Test
    fun `backups may hold an hour of recording`() {
        val oneHour = 3_600L * 16_000 * 2
        assertTrue(DataBackup.MAX_SINGLE_ENTRY_BYTES > oneHour)
        assertTrue(DataBackup.MAX_TOTAL_UNCOMPRESSED_BYTES > 10 * oneHour)
    }
}
