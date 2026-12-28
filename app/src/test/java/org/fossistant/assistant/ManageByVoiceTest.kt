package org.fossistant.assistant

import kotlinx.serialization.json.Json
import org.fossistant.assistant.features.EMPTY_CHECKLIST
import org.fossistant.assistant.features.ListEdits
import org.fossistant.assistant.features.ListEdits.Action
import org.fossistant.assistant.features.LocalNote
import org.fossistant.assistant.features.Reminder
import org.fossistant.assistant.features.ReminderEdits
import org.fossistant.assistant.features.ReminderEdits.Entry
import org.fossistant.assistant.features.ReminderEdits.Pick
import org.fossistant.assistant.features.ReminderRepeat
import org.fossistant.assistant.features.Reminders
import org.fossistant.assistant.features.ScheduledTask
import org.fossistant.assistant.features.TaskRepeat
import org.fossistant.assistant.model.SavedUndo
import org.fossistant.assistant.model.ToolExecutionResult
import org.fossistant.assistant.tools.SpokenMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDateTime

class ManageByVoiceTest {

    // ---- Matching ----

    @Test
    fun `items are found by what the user says`() {
        val items = listOf("Milk", "Oat milk", "12 Eggs", "Crème fraîche", "Strawberries", "牛乳を買う")
        fun found(query: String) = SpokenMatch.find(query, items).map { items[it] }
        assertEquals(listOf("Milk"), found("milk"))
        assertEquals(listOf("Oat milk"), found("oat milk"))
        assertEquals(listOf("12 Eggs"), found("egg"))
        assertEquals(listOf("Crème fraîche"), found("creme fraiche"))
        assertEquals(listOf("Strawberries"), found("strawberry"))
        assertEquals(listOf("牛乳を買う"), found("牛乳"))
        for (other in listOf("almond milk", "mil", "bread", "", "!")) assertEquals(other, emptyList<String>(), found(other))
        assertTrue(!SpokenMatch.sameWord("car", "carrot") && !SpokenMatch.sameWord("bread", "break"))
    }

    // ---- Lists ----

    private val shopping = LocalNote(title = "Shopping", content = "For Friday\n- [ ] Milk\n- [x] Bread\n- [ ] 12 Eggs\n- [ ] Salt and pepper")
    private val packing = LocalNote(title = "Packing list", content = "- [ ] Passport\n- [ ] Milk\n- [ ] Black socks\n- [ ] White socks")
    private val plain = LocalNote(title = "Garden", content = "* Rake\n* Hose")
    private val notes = listOf(shopping, packing, plain)

    private fun edit(title: String, items: String, action: Action) = ListEdits.edit(notes, title, items, action)
    private fun done(title: String, items: String, action: Action) = edit(title, items, action) as ListEdits.Result.Done

    @Test
    fun `items are ticked off, unticked and removed`() {
        val ticked = done("my shopping list", "milk; eggs", Action.CHECK)
        assertEquals(listOf("Milk", "12 Eggs"), ticked.changed)
        assertEquals("For Friday\n- [x] Milk\n- [x] Bread\n- [x] 12 Eggs\n- [ ] Salt and pepper", ticked.content)
        assertEquals("For Friday\n- [ ] Milk\n- [ ] Bread\n- [ ] 12 Eggs\n- [ ] Salt and pepper", done("shopping", "bread", Action.UNCHECK).content)
        assertEquals("For Friday\n- [ ] Milk\n- [x] Bread\n- [ ] 12 Eggs", done("Shopping", "salt and pepper", Action.REMOVE).content)
        // Written as a sentence instead of with ';'.
        assertEquals(listOf("Milk", "12 Eggs", "Salt and pepper"), done("shopping", "milk, eggs and pepper", Action.CHECK).changed)
        assertEquals(listOf("Bread"), done("shopping", "bread", Action.CHECK).already)
    }

    @Test
    fun `all items and the ticked ones can be meant`() {
        assertEquals("For Friday\n- [ ] Milk\n- [ ] 12 Eggs\n- [ ] Salt and pepper", done("shopping", "done", Action.REMOVE).content)
        assertEquals(4, done("shopping", "all", Action.REMOVE).changed.size)
        assertEquals(listOf("Bread"), done("shopping", "everything", Action.CHECK).already)
        assertEquals(EMPTY_CHECKLIST, done("packing", "all", Action.REMOVE).content)
        assertTrue(edit("packing", "done", Action.REMOVE) is ListEdits.Result.NotFound)
        // Without a list, "all" would hit every one.
        assertTrue(edit("", "all", Action.REMOVE) is ListEdits.Result.Ask)
    }

    @Test
    fun `the list is only guessed when one fits`() {
        assertEquals("Shopping", done("", "eggs", Action.CHECK).note.title)
        assertEquals("Packing list", done("my list", "passport", Action.CHECK).note.title)
        val which = edit("", "milk", Action.CHECK) as ListEdits.Result.Ask
        assertTrue(which.message, "Shopping, Packing list" in which.message)
        val other = edit("party list", "passport", Action.REMOVE) as ListEdits.Result.Ask
        assertTrue(other.message, "Packing list" in other.message)
        assertTrue(edit("party", "balloons", Action.CHECK) is ListEdits.Result.NotFound)
        assertTrue(ListEdits.edit(emptyList(), "", "milk", Action.CHECK) is ListEdits.Result.NotFound)
    }

    @Test
    fun `unclear and missing items are reported`() {
        val socks = edit("packing", "socks", Action.CHECK) as ListEdits.Result.Ask
        assertTrue(socks.message, "Black socks, White socks" in socks.message)
        val some = done("shopping", "milk; caviar", Action.CHECK)
        assertEquals(listOf("Milk") to 1, some.changed to some.problems.size)
        val missing = edit("shopping", "caviar", Action.CHECK) as ListEdits.Result.NotFound
        assertTrue(missing.message, "Milk, Bread, 12 Eggs" in missing.message)
    }

    @Test
    fun `lists without checkboxes work too`() {
        assertEquals("* Hose", done("garden", "rake", Action.REMOVE).content)
        assertEquals("- [x] Rake\n- [ ] Hose", done("garden", "rake", Action.CHECK).content)
    }

    @Test
    fun `lines added to a checklist become items`() {
        assertEquals("- [ ] Milk\n- [ ] Eggs\n- [ ] Tea", ListEdits.append("- [ ] Milk", "Eggs\n- Tea"))
        assertEquals("- [ ] Eggs", ListEdits.append(EMPTY_CHECKLIST, "- [ ] Eggs"))
        assertEquals("Some text\nMore", ListEdits.append("Some text", "More"))
    }

    // ---- Reminders and tasks ----

    /** Thursday morning. */
    private val now = LocalDateTime.of(2026, 12, 24, 10, 0)
    private fun dec(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)
    private val mom = Entry("1", false, "Call Mom", dec(24, 17), 5)
    private val dentist = Entry("2", false, "Dentist appointment", dec(25, 9, 30), 9)
    private val pills = Entry("3", false, "Take 2 pills", dec(24, 20), 1)
    private val bank = Entry("4", false, "Call the bank", dec(28, 17), 2)
    private val brief = Entry("5", true, "Morning brief", dec(25, 7))
    private val all = listOf(mom, pills, brief, dentist, bank)

    private fun pick(which: String, from: List<Entry> = all) = ReminderEdits.pick(which, from, now)
    private fun one(which: String) = (pick(which) as? Pick.Found)?.entries?.singleOrNull()

    @Test
    fun `a reminder is found by its words or its time`() {
        val expected = mapOf(
            "call mom" to mom, "the reminder about calling mom" to mom, "call mom today" to mom, "mom" to mom,
            "dentist" to dentist, "dentist tomorrow" to dentist, "9:30" to dentist, "tomorrow 9:30" to dentist,
            "8 pm" to pills, "20:00" to pills, "2 pills" to pills, "the 8 o'clock reminder" to pills, "monday" to bank,
            "monday 17:00" to bank, "bank" to bank, "morning brief" to brief, "the task" to brief, "7:00" to brief,
            "last" to dentist, "the last reminder" to dentist, "next" to mom, "tonight at 8" to pills
        )
        for ((which, entry) in expected) assertEquals(which, entry, one(which))
    }

    @Test
    fun `nothing is picked when it isn't clear`() {
        for (unclear in listOf("call", "17:00", "5 o'clock", "today", "", "reminder", "all")) assertTrue(unclear, pick(unclear) is Pick.Ask)
        // Right words, wrong time; a time with words that fit nothing; nothing at all.
        for (none in listOf("call mom on friday", "party at 5", "8 am", "swimming", "call mom at 18:00")) assertEquals(none, Pick.None, pick(none))
        assertEquals(Pick.None, pick("the task", listOf(mom)))
        assertEquals(Pick.None, pick("", emptyList()))
    }

    @Test
    fun `all means one kind`() {
        assertEquals(listOf(mom, pills, dentist, bank), (pick("all reminders") as Pick.Found).entries)
        assertEquals(listOf(brief), (pick("all tasks") as Pick.Found).entries)
        assertEquals(listOf(mom, pills), (pick("all reminders today") as Pick.Found).entries)
        assertEquals(all, (ReminderEdits.pick("", all, now, many = true) as Pick.Found).entries)
        assertEquals(listOf(mom), (pick("all", listOf(mom)) as Pick.Found).entries)
    }

    @Test
    fun `a new time keeps the day and a new day keeps the time`() {
        val at = dec(26, 17)
        val expected = mapOf(
            "18:00" to dec(26, 18), "6" to dec(26, 18), "6 pm" to dec(26, 18), "9:15 am" to dec(26, 9, 15),
            "monday" to dec(28, 17), "tomorrow" to dec(25, 17), "28 december 8:00" to dec(28, 8), "in 2 hours" to dec(24, 12),
            "1 hour later" to dec(26, 18), "+30 minutes" to dec(26, 17, 30), "2 days later" to dec(28, 17), "half an hour earlier" to dec(26, 16, 30)
        )
        for ((text, time) in expected) assertEquals(text, time, ReminderEdits.movedTime(at, text, now))
        assertNull(ReminderEdits.movedTime(at, "sometime", now))
        assertEquals(dec(24, 18), ReminderEdits.movedTime(dec(24, 17), "6", now))
        assertEquals(Duration.ofMinutes(10), ReminderEdits.shift("10 minutes", bare = true))
        assertNull(ReminderEdits.shift("10 minutes"))
    }

    private fun moved(reminder: Reminder, time: String) = (ReminderEdits.move(reminder, time, now) as? Reminders.Request.Ok)?.reminder

    @Test
    fun `moving a reminder keeps how it repeats`() {
        val once = Reminder(text = "x", at = dec(24, 17).toString(), lastRungMs = 3, snoozedUntilMs = 4)
        assertEquals(dec(24, 18), moved(once, "18:00")?.start)
        assertEquals(0L to 0L, moved(once, "18:00")!!.let { it.lastRungMs to it.snoozedUntilMs })
        assertNull(moved(once, "today 8:00")) // already passed
        val monthly = Reminder(text = "x", at = "2026-10-31T09:00", repeat = ReminderRepeat.MONTHLY)
        assertEquals("2026-10-31T20:00", moved(monthly, "20:00")?.at)
        val weekly = Reminder(text = "x", at = dec(21, 9).toString(), repeat = ReminderRepeat.WEEKLY)
        val tuesday = moved(weekly, "tuesday")!!
        assertEquals(dec(29, 9) to ReminderRepeat.WEEKLY, tuesday.start to tuesday.repeat)
    }

    @Test
    fun `a task moves to a time of day`() {
        val task = ScheduledTask(title = "Brief", instruction = "x", hour = 7, minute = 0, repeat = TaskRepeat.DAILY)
        fun time(text: String) = ReminderEdits.move(task, text, now)?.let { it.hour to it.minute }
        assertEquals(8 to 30, time("8:30"))
        assertEquals(20 to 0, time("8 pm"))
        assertEquals(7 to 30, time("30 minutes later"))
        assertNull(time("friday"))
        assertNull(time("soon"))
    }

    @Test
    fun `undo survives saving the chat and old chats still load`() {
        val json = Json { encodeDefaults = true }
        val result = ToolExecutionResult("update_list", true, "x", undoSaved = SavedUndo(SavedUndo.Kind.REMINDER, "Call", listOf("{}"), listOf(null)))
        assertEquals(result, json.decodeFromString<ToolExecutionResult>(json.encodeToString(ToolExecutionResult.serializer(), result)))
        assertNull(json.decodeFromString<ToolExecutionResult>("""{"toolName":"x","success":true,"summary":"y"}""").undoSaved)
    }
}
