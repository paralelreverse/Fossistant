package org.fossistant.assistant.features

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.fossistant.assistant.engine.GemmaLiteRtEngine
import org.fossistant.assistant.model.SavedUndo
import org.fossistant.assistant.model.ToolExecutionResult
import org.fossistant.assistant.tools.DeviceAndWebToolExecutor
import org.fossistant.assistant.tools.ReminderTime
import org.fossistant.assistant.tools.SpokenMatch

/**
 * The assistant features beyond chat: skills, projects, scheduled tasks, reminders, connectors, recordings and Deep
 * Research. One instance lives in [org.fossistant.assistant.FossistantApp].
 */
class Features(
    private val context: Context,
    private val engine: GemmaLiteRtEngine,
    executor: DeviceAndWebToolExecutor,
    eagerLoad: Boolean = true
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = context.filesDir

    val skills = JsonListStore(dir, "skills.json", Skill.serializer(), { it.id }, eagerLoad = eagerLoad) { Skill.DEFAULTS }
    val projects = JsonListStore(dir, "projects.json", Project.serializer(), { it.id }, eagerLoad = eagerLoad)
    val tasks = JsonListStore(dir, "tasks.json", ScheduledTask.serializer(), { it.id }, eagerLoad = eagerLoad)
    val reminders = JsonListStore(dir, "reminders.json", Reminder.serializer(), { it.id }, eagerLoad = eagerLoad)
    val recordings = JsonListStore(dir, "recordings.json", Recording.serializer(), { it.id }, eagerLoad = eagerLoad)
    val notes = JsonListStore(dir, "notes.json", LocalNote.serializer(), { it.id }, eagerLoad = eagerLoad)
    val connectors = ConnectorManager(
        JsonListStore(dir, "connectors.json", Connector.serializer(), { it.id }, eagerLoad = eagerLoad)
    ) { summary -> engine.connectorToolsSummary = summary }
    val research = DeepResearch(engine, executor)

    private val recordingMutex = Mutex()

    init {
        if (eagerLoad) {
            migrateBuiltInSkills()
            ProjectShortcutsPublisher.sync(context, projects.items.value)
            scope.launch {
                projects.items.drop(1).collect { ProjectShortcutsPublisher.sync(context, it) }
            }
        }
    }

    /** Loads all persisted stores and runs one-time migrations off the Main thread. */
    fun loadAllStoresAndMigrate() {
        skills.loadIfNeeded()
        projects.loadIfNeeded()
        tasks.loadIfNeeded()
        reminders.loadIfNeeded()
        recordings.loadIfNeeded()
        notes.loadIfNeeded()
        connectors.store.loadIfNeeded()
        migrateBuiltInSkills()
        connectors.publishToolSummary()
        ProjectShortcutsPublisher.sync(context, projects.items.value)
        scope.launch {
            projects.items.drop(1).collect { ProjectShortcutsPublisher.sync(context, it) }
        }
    }

    private fun migrateBuiltInSkills() {
        // Skills added in later versions reach people who already have a saved skill list (once).
        val prefs = context.getSharedPreferences("fossistant_prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("skill_pdf_added", false)) {
            Skill.DEFAULTS.firstOrNull { it.name == "Make a PDF" }?.let { pdf ->
                if (skills.items.value.none { it.name == pdf.name }) skills.upsert(pdf)
            }
            prefs.edit().putBoolean("skill_pdf_added", true).apply()
        }
    }

    /** The skill whose trigger matches [prompt], if any. */
    fun matchingSkill(prompt: String): Skill? = skills.items.value.firstOrNull { it.matches(prompt) }

    /**
     * Extra context for one chat turn: the matching skill's instructions and, inside a project, its
     * instructions and the most relevant excerpts from its files. Null when there's nothing to add.
     */
    fun turnContext(prompt: String, projectId: String?): String? {
        val parts = mutableListOf<String>()
        projectId?.let { projects.get(it) }?.let { parts.add(ProjectFiles.turnContext(it, prompt)) }
        matchingSkill(prompt)?.let { parts.add("Follow the \"${it.name}\" skill for this request: ${it.instructions}") }
        return parts.joinToString("\n\n").ifBlank { null }
    }

    fun processRecording(recordingId: String) {
        scope.launch {
            recordingMutex.withLock {
                runCatching {
                    RecordingProcessor.process(recordingId)
                }.onFailure { t ->
                    recordings.update(recordingId) { it.copy(status = "Couldn't transcribe: ${t.message ?: "unexpected error"}") }
                }
            }
        }
    }

    /** Backs the `schedule_task` tool. */
    fun scheduleFromTool(
        instruction: String,
        time: String,
        repeat: String,
        speakResult: Boolean = false
    ): ToolExecutionResult {
        val (hour, minute) = TaskScheduler.parseTime(time)
            ?: return ToolExecutionResult("schedule_task", false, "I need a time like 07:30 for the task.")
        if (instruction.isBlank()) return ToolExecutionResult("schedule_task", false, "The task needs an instruction.")
        val task = ScheduledTask(
            title = instruction.trim().take(40),
            instruction = instruction.trim(),
            hour = hour,
            minute = minute,
            repeat = TaskRepeat.parse(repeat),
            speakResult = speakResult
        )
        tasks.upsert(task)
        TaskScheduler.scheduleAll(context)
        val whenText = when (task.repeat) {
            TaskRepeat.HOURLY -> "every hour at :%02d".format(minute)
            else -> "%s at %d:%02d".format(task.repeat.label.lowercase(), hour, minute)
        }
        return ToolExecutionResult("schedule_task", true, "Scheduled \"${task.title}\" $whenText. You can change it in Tools > Scheduled tasks.")
    }

    /** Backs the `set_reminder` tool. */
    fun setReminderFromTool(text: String, time: String, repeat: String): ToolExecutionResult {
        val reminder = when (val request = Reminders.request(text, time, repeat)) {
            is Reminders.Request.Unclear -> return ToolExecutionResult("set_reminder", false, request.message)
            is Reminders.Request.Ok -> request.reminder
        }
        reminders.loadIfNeeded()
        // Gemma sometimes makes the same call twice.
        val known = reminders.items.value.any {
            it.text.equals(reminder.text, ignoreCase = true) && it.at == reminder.at && it.repeat == reminder.repeat && it.lastRungMs == 0L
        }
        if (!known) Reminders.save(context, reminder)
        val whenText = Reminders.format(Reminders.toMs(reminder.start), context) +
            if (reminder.repeat == ReminderRepeat.ONCE) "" else " (${reminder.repeat.label.lowercase()})"
        val detail = "${reminder.text} • $whenText"
        if (!Reminders.canNotify(context)) {
            runCatching {
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return ToolExecutionResult(
                "set_reminder", false,
                "The reminder is saved ($detail), but it can't show up while Fossistant's notifications are off. " +
                    "Ask the user to turn them on in the settings page that just opened.",
                displayDetail = detail
            )
        }
        return ToolExecutionResult("set_reminder", true, "Reminder set: $detail.", displayDetail = detail)
    }

    /** Backs the `create_pdf` tool; empty [content] means the last answer in the chat. */
    fun createPdfFromTool(title: String, content: String): ToolExecutionResult {
        val text = content.ifBlank { engine.lastAssistantText() }
        if (text.isBlank()) return ToolExecutionResult("create_pdf", false, "There's no text to put in the PDF yet.")
        return PdfExporter.export(context, title, text).fold(
            onSuccess = { saved ->
                PdfExporter.open(context, saved.uri)
                ToolExecutionResult("create_pdf", true, "Saved the PDF to ${saved.displayPath} and opened it.")
            },
            onFailure = { ToolExecutionResult("create_pdf", false, "Couldn't make the PDF: ${it.message}") }
        )
    }

    /** Backs the `create_note` and `append_note` tools with offline local storage. */
    fun saveNoteFromTool(title: String, content: String, append: Boolean = false): ToolExecutionResult {
        notes.loadIfNeeded()
        val cleanTitle = title.trim().ifBlank { "Quick Note" }
        val cleanContent = content.trim()
        val now = System.currentTimeMillis()
        val saved = notes.items.value
        val existing = saved.firstOrNull { it.title.equals(cleanTitle, ignoreCase = true) }
            // "Add eggs to my shopping list" means the list called "Shopping".
            ?: if (append) SpokenMatch.find(cleanTitle, saved.map { it.title }, ListEdits.LIST_WORDS).singleOrNull()?.let { saved[it] } else null
        return if (append && existing != null) {
            notes.update(existing.id) { it.copy(content = ListEdits.append(it.content, cleanContent), updatedMs = now) }
            ToolExecutionResult("append_note", true, "Added to \"${existing.title}\" (Tools > Notes & lists).")
        } else if (append) {
            notes.upsert(LocalNote(title = cleanTitle, content = cleanContent, updatedMs = now))
            ToolExecutionResult("append_note", true, "Created note \"$cleanTitle\" offline (Tools > Notes & lists).")
        } else {
            val note = existing?.copy(content = cleanContent, updatedMs = now)
                ?: LocalNote(title = cleanTitle, content = cleanContent, updatedMs = now)
            notes.upsert(note)
            ToolExecutionResult(
                "create_note",
                true,
                if (existing != null) "Updated note \"${existing.title}\" offline (Tools > Notes & lists)."
                else "Saved note \"$cleanTitle\" offline (Tools > Notes & lists)."
            )
        }
    }

    /** Backs the `read_notes` tool. */
    fun readNotesFromTool(query: String): ToolExecutionResult {
        notes.loadIfNeeded()
        val q = query.trim()
        val sorted = notes.items.value.sortedWith(compareByDescending<LocalNote> { it.pinned }.thenByDescending { it.updatedMs })
        val matches = if (q.isBlank()) {
            sorted.take(10)
        } else {
            sorted.filter {
                it.title.contains(q, ignoreCase = true) || it.content.contains(q, ignoreCase = true)
            }.ifEmpty { SpokenMatch.find(q, sorted.map { it.title }, ListEdits.LIST_WORDS).map { sorted[it] } }.take(10)
        }
        if (matches.isEmpty()) {
            val msg = if (q.isBlank()) "You don't have any saved notes yet." else "No saved notes match \"$q\"."
            return ToolExecutionResult("read_notes", true, msg, rawPayload = msg)
        }
        val body = matches.joinToString("\n\n") { note ->
            val pinTag = if (note.pinned) "[Pinned] " else ""
            val text = note.content.ifBlank { "(empty)" }
            "$pinTag${note.title}:\n$text"
        }.take(1400)
        val summary = "Found ${matches.size} note(s):\n$body"
        return ToolExecutionResult("read_notes", true, summary, rawPayload = summary)
    }

    /** Backs the `update_list` tool. */
    fun updateListFromTool(title: String, items: String, action: String): ToolExecutionResult {
        val name = "update_list"
        val what = ListEdits.Action.parse(action)
            ?: return ToolExecutionResult(name, false, "Unknown action \"$action\". Use check, uncheck or remove.")
        notes.loadIfNeeded()
        val sorted = notes.items.value.sortedByDescending { it.updatedMs }
        val done = when (val result = ListEdits.edit(sorted, title, items, what)) {
            is ListEdits.Result.NotFound -> return ToolExecutionResult(name, false, result.message)
            is ListEdits.Result.Ask -> return ToolExecutionResult(name, true, result.message, needsUser = true)
            is ListEdits.Result.Done -> result
        }
        val before = done.note
        val after = if (done.changed.isEmpty()) before
        else notes.update(before.id) { it.copy(content = done.content, updatedMs = System.currentTimeMillis()) }
            ?: return ToolExecutionResult(name, false, "\"${before.title}\" was just deleted.")
        val open = checklistItemsOf(after.content).filterNot { it.checked }.map { it.text }
        val summary = listOfNotNull(
            done.changed.takeIf { it.isNotEmpty() }?.let { "${what.done} ${it.joinToString(", ")} ${if (what == ListEdits.Action.REMOVE) "from" else "on"} \"${before.title}\"." },
            done.already.takeIf { it.isNotEmpty() }?.let { "${it.joinToString(", ")}: nothing to change." },
            done.problems.takeIf { it.isNotEmpty() }?.let { "Not done, tell the user: ${it.joinToString(" ")}" },
            if (open.isEmpty()) "Nothing is left to do on it." else "Still open: ${open.take(15).joinToString(", ")}."
        ).joinToString(" ")
        return ToolExecutionResult(
            name, true, summary,
            displayDetail = "${what.done}: ${done.changed.ifEmpty { done.already }.joinToString(", ")} • ${before.title}",
            needsUser = done.problems.isNotEmpty(),
            undoSaved = if (after == before) null else savedUndo(
                SavedUndo.Kind.NOTE, before.title, LocalNote.serializer(), listOf(before), listOf(after)
            )
        )
    }

    /** Backs the `manage_reminders` tool, for reminders and scheduled tasks. */
    fun manageRemindersFromTool(action: String, which: String, time: String): ToolExecutionResult {
        val name = "manage_reminders"
        reminders.loadIfNeeded()
        tasks.loadIfNeeded()
        val now = java.time.LocalDateTime.now()
        val nowMs = System.currentTimeMillis()
        val zone = java.time.ZoneId.systemDefault()
        fun local(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()
        val reminderEntries = reminders.items.value.map {
            ReminderEdits.Entry(it.id, false, it.text, Reminders.nextRingMs(it)?.let(::local) ?: it.start, it.setAtMs)
        }
        val taskEntries = tasks.items.value.mapNotNull { task ->
            TaskScheduler.nextRunMs(task)?.let { ReminderEdits.Entry(task.id, true, task.title, local(it)) }
        }
        fun describe(entry: ReminderEdits.Entry): String {
            val repeat = if (entry.isTask) tasks.get(entry.id)?.repeat?.takeIf { it != TaskRepeat.ONCE }?.label
            else reminders.get(entry.id)?.repeat?.takeIf { it != ReminderRepeat.ONCE }?.label
            val past = entry.at?.isBefore(now) == true
            return entry.text + (entry.at?.let { ", ${Reminders.format(Reminders.toMs(it), context)}" } ?: "") +
                (repeat?.let { " (${it.lowercase()})" } ?: "") + (if (past) " (not marked done)" else "") + if (entry.isTask) " [task]" else ""
        }
        fun describeAll(entries: List<ReminderEdits.Entry>) = entries.take(15).joinToString("; ") { describe(it) } +
            if (entries.size > 15) "; and ${entries.size - 15} more" else ""
        fun failed(message: String) = ToolExecutionResult(name, false, message)

        val what = action.trim().lowercase()
        val entries = when (what) {
            // These only make sense for a reminder.
            "done", "complete", "finish", "snooze" -> reminderEntries
            else -> reminderEntries + taskEntries
        }.sortedBy { it.at ?: java.time.LocalDateTime.MAX }
        if (what in setOf("", "list", "show", "read", "get")) {
            val found = (ReminderEdits.pick(which, entries, now, many = true) as? ReminderEdits.Pick.Found)?.entries
            val text = when {
                entries.isEmpty() -> "There are no reminders or scheduled tasks."
                found == null -> "None fits \"$which\". Saved: ${describeAll(entries)}"
                else -> describeAll(found)
            }
            return ToolExecutionResult(name, true, text, displayDetail = found?.let { "${it.size} found" })
        }
        if (what !in setOf("cancel", "delete", "remove", "stop", "done", "complete", "finish", "snooze", "move", "change", "reschedule", "postpone")) {
            return failed("Unknown action \"$action\". Use list, cancel, done, snooze or move.")
        }
        val found = when (val pick = ReminderEdits.pick(which, entries, now)) {
            is ReminderEdits.Pick.Found -> pick.entries
            is ReminderEdits.Pick.Ask ->
                return ToolExecutionResult(name, true, "Nothing changed yet. Ask which one: ${describeAll(pick.entries)}?", needsUser = true)
            ReminderEdits.Pick.None -> return failed(
                if (entries.isEmpty()) "There are no reminders${if (what == "snooze" || what == "done") "" else " or scheduled tasks"} set."
                else "Nothing fits \"$which\". Saved: ${describeAll(entries)}"
            )
        }
        if (what in setOf("cancel", "delete", "remove", "stop", "done", "complete", "finish")) {
            val isDone = what in setOf("done", "complete", "finish")
            val described = describeAll(found)
            val oldReminders = found.filterNot { it.isTask }.mapNotNull { reminders.get(it.id) }
            val oldTasks = found.filter { it.isTask }.mapNotNull { tasks.get(it.id) }
            oldReminders.forEach { if (isDone) Reminders.done(context, it.id) else Reminders.delete(context, it.id) }
            oldTasks.forEach {
                TaskScheduler.cancel(context, it.id)
                tasks.delete(it.id)
            }
            val gone = oldReminders.filter { reminders.get(it.id) == null }
            val undo = when {
                gone.isNotEmpty() && oldTasks.isEmpty() ->
                    savedUndo(SavedUndo.Kind.REMINDER, gone.joinToString(", ") { it.text }, Reminder.serializer(), gone, gone.map { null })
                oldTasks.isNotEmpty() && gone.isEmpty() ->
                    savedUndo(SavedUndo.Kind.TASK, oldTasks.joinToString(", ") { it.title }, ScheduledTask.serializer(), oldTasks, oldTasks.map { null })
                else -> null
            }
            return ToolExecutionResult(
                name, true, "${if (isDone) "Marked done" else "Cancelled"}: $described.",
                displayDetail = "${if (isDone) "Done" else "Cancelled"}: ${found.joinToString(", ") { it.text }}", undoSaved = undo
            )
        }

        val entry = found.singleOrNull()
            ?: return ToolExecutionResult(name, true, "Nothing changed yet. Ask which one: ${describeAll(found)}?", needsUser = true)
        if (entry.isTask) {
            val old = tasks.get(entry.id) ?: return failed("That task was just deleted.")
            val moved = ReminderEdits.move(old, time, now)
                ?: return failed("\"$time\" isn't a time of day a scheduled task can move to. Ask for one, e.g. 8:00.")
            tasks.upsert(moved)
            TaskScheduler.scheduleAll(context)
            val next = TaskScheduler.nextRunMs(moved)?.let { Reminders.format(it, context) }.orEmpty()
            return ToolExecutionResult(
                name, true, "Moved: ${moved.title}, next $next.", displayDetail = "${moved.title} • $next",
                undoSaved = savedUndo(SavedUndo.Kind.TASK, old.title, ScheduledTask.serializer(), listOf(old), listOf(moved))
            )
        }
        val old = reminders.get(entry.id) ?: return failed("That reminder was just deleted.")
        val hasRung = old.lastRungMs > 0L || old.snoozedUntilMs > 0L
        val changed = if (what == "snooze" && (hasRung || old.repeat != ReminderRepeat.ONCE)) {
            val until = when {
                time.isBlank() -> nowMs + DEFAULT_SNOOZE_MINUTES * 60_000L
                else -> ReminderEdits.shift(time, bare = true)?.let { nowMs + it.toMillis() }
                    ?: ReminderTime.parse(time, now)?.let { Reminders.toMs(it.at) }
            }
            if (until == null || until <= nowMs) return failed("I couldn't tell how long \"$time\" is. Ask how long to snooze.")
            old.copy(snoozedUntilMs = until)
        } else {
            // One that hasn't rung yet is put off from its own time.
            val target = if (what != "snooze") time else when {
                time.isBlank() -> "+$DEFAULT_SNOOZE_MINUTES minutes"
                ReminderEdits.shift(time, bare = true) != null -> "+${ReminderEdits.shift(time, bare = true)!!.toMinutes()} minutes"
                else -> time
            }
            when (val request = ReminderEdits.move(old, target, now)) {
                is Reminders.Request.Unclear -> return failed(request.message)
                is Reminders.Request.Ok -> request.reminder
            }
        }
        Reminders.save(context, changed)
        val next = Reminders.nextRingMs(changed)?.let { Reminders.format(it, context) }.orEmpty()
        return ToolExecutionResult(
            name, true, "${if (what == "snooze") "Snoozed" else "Moved"}: ${changed.text}, now $next.", displayDetail = "${changed.text} • $next",
            undoSaved = savedUndo(SavedUndo.Kind.REMINDER, old.text, Reminder.serializer(), listOf(old), listOf(changed))
        )
    }

    private val undoJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun <T> savedUndo(
        kind: SavedUndo.Kind,
        label: String,
        serializer: kotlinx.serialization.KSerializer<T>,
        before: List<T>,
        after: List<T?>
    ) = SavedUndo(
        kind, label,
        before.map { undoJson.encodeToString(serializer, it) },
        after.map { item -> item?.let { undoJson.encodeToString(serializer, it) } }
    )

    /** Puts back what `update_list` or `manage_reminders` changed. Null when done, otherwise why not. */
    fun undoSaved(undo: SavedUndo): String? {
        val changedSince = "\"${undo.label}\" has changed since, so it wasn't undone."
        fun <T> pairs(serializer: kotlinx.serialization.KSerializer<T>) = undo.before.zip(undo.after) { before, after ->
            undoJson.decodeFromString(serializer, before) to after?.let { undoJson.decodeFromString(serializer, it) }
        }
        return runCatching {
            when (undo.kind) {
                SavedUndo.Kind.NOTE -> pairs(LocalNote.serializer()).all { (before, after) ->
                    notes.loadIfNeeded()
                    if (notes.get(before.id)?.content != after?.content) return changedSince
                    notes.update(before.id) { it.copy(content = before.content, updatedMs = System.currentTimeMillis()) } != null
                }
                SavedUndo.Kind.REMINDER -> {
                    reminders.loadIfNeeded()
                    val all = pairs(Reminder.serializer())
                    if (all.any { (before, after) -> reminders.get(before.id) != after }) return changedSince
                    all.forEach { (before, _) -> Reminders.save(context, before) }
                    true
                }
                SavedUndo.Kind.TASK -> {
                    tasks.loadIfNeeded()
                    val all = pairs(ScheduledTask.serializer())
                    if (all.any { (before, after) -> tasks.get(before.id) != after }) return changedSince
                    all.forEach { (before, _) -> tasks.upsert(before) }
                    TaskScheduler.scheduleAll(context)
                    true
                }
            }
        }.fold({ null }, { "Couldn't undo it: ${it.message}" })
    }

    private companion object {
        const val DEFAULT_SNOOZE_MINUTES = 10
    }
}
