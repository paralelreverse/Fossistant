package org.fossistant.assistant.features

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A list of items saved as JSON in the app's private storage, written on a background thread. Used for
 * skills, projects, scheduled tasks, connectors and recordings.
 */
class JsonListStore<T>(
    storageDir: File?,
    fileName: String,
    private val serializer: KSerializer<T>,
    private val idOf: (T) -> String,
    eagerLoad: Boolean = true,
    private val defaults: () -> List<T> = { emptyList() }
) {
    private val file: File? = storageDir?.let { File(it, "features").apply { mkdirs() }.resolve(fileName) }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listSerializer = ListSerializer(serializer)
    private val writer = sharedWriter
    private val diskLoaded = AtomicBoolean(false)

    private val _items = MutableStateFlow(emptyList<T>())
    val items: StateFlow<List<T>> = _items.asStateFlow()

    init {
        if (eagerLoad) loadIfNeeded()
    }

    /** Loads persisted items once from disk (or falls back to [defaults]), safe for `Dispatchers.IO`. */
    fun loadIfNeeded() {
        if (diskLoaded.get()) return
        // A second caller waits here: going on with a half-loaded list would save it over the full one.
        synchronized(diskLoaded) {
            if (diskLoaded.get()) return
            _items.value = load() ?: defaults()
            diskLoaded.set(true)
        }
    }

    fun get(id: String): T? = _items.value.firstOrNull { idOf(it) == id }

    fun upsert(item: T) {
        loadIfNeeded()
        _items.update { current ->
            val index = current.indexOfFirst { idOf(it) == idOf(item) }
            if (index >= 0) current.toMutableList().apply { set(index, item) } else current + item
        }
        persist()
    }

    /** Changes the item with [id] as it is now and returns it; null (and nothing saved) when it's been deleted. */
    fun update(id: String, change: (T) -> T): T? {
        loadIfNeeded()
        var changed: T? = null
        _items.update { current ->
            val index = current.indexOfFirst { idOf(it) == id }
            if (index < 0) {
                changed = null
                current
            } else {
                current.toMutableList().apply { set(index, change(get(index)).also { changed = it }) }
            }
        }
        if (changed != null) persist()
        return changed
    }

    fun delete(id: String) {
        loadIfNeeded()
        _items.update { current -> current.filterNot { idOf(it) == id } }
        persist()
    }

    /**
     * Reads the items one by one, so a single one this version can't read doesn't empty the whole list. The
     * original file is then kept as `<name>.unreadable`, because the next save replaces it.
     */
    private fun load(): List<T>? {
        val source = file?.takeIf { it.exists() } ?: return null
        val array = runCatching { json.parseToJsonElement(source.readText()) as? JsonArray }.getOrNull()
        val readable = array?.mapNotNull { runCatching { json.decodeFromJsonElement(serializer, it) }.getOrNull() }
        if (array == null || readable == null || readable.size < array.size) {
            org.fossistant.assistant.util.AppLogger.w(
                "JsonListStore", "Could not read ${if (readable == null) "" else "all of "}${source.name}"
            )
            runCatching { source.copyTo(File(source.parentFile, "${source.name}.unreadable"), overwrite = true) }
        }
        return readable
    }

    private fun persist() {
        val target = file ?: return
        writer.execute {
            // Read here, not before queueing: two threads saving at once could otherwise write the older list last.
            val snapshot = _items.value
            try {
                val temp = File(target.parentFile, "${target.name}.tmp")
                temp.writeText(json.encodeToString(listSerializer, snapshot))
                if (!temp.renameTo(target)) {
                    target.delete()
                    temp.renameTo(target)
                }
            } catch (t: Throwable) {
                org.fossistant.assistant.util.AppLogger.w("JsonListStore", "Could not save ${target.name}: ${t.message}")
            }
        }
    }

    private companion object {
        val sharedWriter = Executors.newSingleThreadExecutor {
            Thread(it, "FeatureStoreWriter").apply { isDaemon = true }
        }
    }
}

fun newId(): String = UUID.randomUUID().toString()

/**
 * Saved instructions that apply when a prompt starts with or contains one of the [triggers] ("proofread:",
 * "plan a trip"), like Gemini Skills or custom GPTs.
 */
@Serializable
data class Skill(
    val id: String = newId(),
    val name: String,
    val triggers: List<String>,
    val instructions: String,
    val enabled: Boolean = true
) {
    fun matches(prompt: String): Boolean {
        val text = prompt.trim().lowercase()
        return enabled && triggers.any { trigger ->
            val t = trigger.trim().lowercase()
            t.isNotEmpty() && (text.startsWith(t) || wordBoundaryRegex(t).containsMatchIn(text))
        }
    }

    companion object {
        private val triggerRegexCache = ConcurrentHashMap<String, Regex>()

        private fun wordBoundaryRegex(trigger: String): Regex =
            triggerRegexCache.computeIfAbsent(trigger) { Regex("\\b${Regex.escape(it)}\\b") }

        val DEFAULTS = listOf(
            Skill(
                name = "Proofreader",
                triggers = listOf("proofread", "fix my grammar"),
                instructions = "Correct spelling, grammar and punctuation in the user's text. Keep their wording and tone. Reply with the corrected text only, then one short line listing the main fixes."
            ),
            Skill(
                name = "Trip planner",
                triggers = listOf("plan a trip", "itinerary"),
                instructions = "Plan the trip day by day with morning, afternoon and evening ideas, travel times between places, and a rough budget. Search the web for opening hours and prices when useful."
            ),
            Skill(
                name = "Explain simply",
                triggers = listOf("eli5", "explain like i'm 5", "explain simply"),
                instructions = "Explain it to a curious 10-year-old: short sentences, one everyday analogy, no jargon."
            ),
            Skill(
                name = "Make a PDF",
                triggers = listOf("make a pdf", "create a pdf", "save as pdf", "as a pdf", "into a pdf"),
                instructions = "Write the complete document the user asks for (title, '# ' headings, '- ' bullets), then call create_pdf with that full text so it is saved as a PDF in Downloads. Reply with one short line saying it's saved."
            ),
            Skill(
                name = "Quiz me",
                triggers = listOf("quiz me", "test me on"),
                instructions = "Act as a tutor. Ask one question at a time about the topic, wait for the answer, say whether it was right and why, then ask the next one. Get harder as the user gets answers right."
            )
        )
    }
}

/** A chat workspace with its own instructions and files, like ChatGPT Projects or Perplexity Spaces. */
@Serializable
data class Project(
    val id: String = newId(),
    val name: String,
    val instructions: String = "",
    val files: List<ProjectFile> = emptyList()
)

@Serializable
data class ProjectFile(
    val id: String = newId(),
    val name: String,
    val chunks: List<String>,
    val charCount: Int = chunks.sumOf { it.length }
)

/** How often a [ScheduledTask] repeats. */
@Serializable
enum class TaskRepeat(val label: String) {
    ONCE("Once"), DAILY("Every day"), WEEKDAYS("Weekdays"), HOURLY("Every hour");

    companion object {
        fun parse(text: String?): TaskRepeat = when (text?.trim()?.lowercase()) {
            "daily", "every day", "everyday", "each day" -> DAILY
            "weekdays", "weekday", "every weekday", "workdays", "every workday", "monday to friday" -> WEEKDAYS
            "hourly", "every hour", "each hour" -> HOURLY
            else -> ONCE
        }
    }
}

/** A request the assistant runs by itself at a set time (ChatGPT Tasks, Gemini scheduled actions). */
@Serializable
data class ScheduledTask(
    val id: String = newId(),
    val title: String,
    val instruction: String,
    val hour: Int,
    val minute: Int,
    val repeat: TaskRepeat = TaskRepeat.DAILY,
    val enabled: Boolean = true,
    val speakResult: Boolean = false,
    val lastRunMs: Long = 0L,
    val lastResult: String = ""
)

/** An MCP server reachable over HTTP (Streamable HTTP transport). */
@Serializable
data class Connector(
    val id: String = newId(),
    val name: String,
    val url: String,
    val token: String = "",
    val enabled: Boolean = true,
    val tools: List<ConnectorTool> = emptyList(),
    val lastError: String = ""
)

@Serializable
data class ConnectorTool(
    val name: String,
    val description: String,
    val inputSchema: String = "{}",
    val parameterNames: List<String> = emptyList()
)

/** A recorded meeting, lecture or memo with its on-device transcript and summary. */
@Serializable
data class Recording(
    val id: String = newId(),
    val title: String,
    val createdMs: Long = System.currentTimeMillis(),
    val durationMs: Long = 0L,
    val audioPath: String,
    val transcript: String = "",
    val summary: String = "",
    val status: String = ""
)

/** An offline note or checklist saved on the device. */
@Serializable
data class LocalNote(
    val id: String = newId(),
    val title: String,
    val content: String = "",
    val pinned: Boolean = false,
    val updatedMs: Long = System.currentTimeMillis()
)

private val CHECKLIST_LINE_REGEX = Regex("^(\\s*(?:[-*•]\\s+)?\\[)([ xX])(\\]\\s*.*)$")

/** Returns true if [line] is a Markdown task checkbox (`- [ ] ...` or `- [x] ...`). */
internal fun isChecklistLine(line: String): Boolean = CHECKLIST_LINE_REGEX.matches(line)

/** What a new, still empty checklist holds. */
internal const val EMPTY_CHECKLIST = "- [ ] "

/** One checklist line of a note. [line] is where it stands in the saved note, -1 when it's new. */
internal data class ChecklistItem(val text: String, val checked: Boolean = false, val line: Int = -1, val prefix: String = "- ") {
    fun toLine() = "$prefix[${if (checked) "x" else " "}] ${text.trim()}"
}

private fun noteLines(content: String) = content.replace("\r\n", "\n").split('\n')

/** The checklist in [content], without items that were left empty. */
internal fun checklistItemsOf(content: String): List<ChecklistItem> = noteLines(content).mapIndexedNotNull { index, line ->
    val match = CHECKLIST_LINE_REGEX.matchEntire(line) ?: return@mapIndexedNotNull null
    val text = match.groupValues[3].drop(1).trim()
    if (text.isEmpty()) null
    else ChecklistItem(text, !match.groupValues[2].isBlank(), index, match.groupValues[1].dropLast(1))
}

/** [content] without its checklist. */
internal fun noteTextOf(content: String): String = noteLines(content).filterNot(::isChecklistLine).joinToString("\n")

/**
 * The note [original] with its [text] and checklist [items] as edited. Lines stay where they are unless the text
 * changed; then the checklist goes below it. Items without a text are dropped.
 */
internal fun composeNote(original: String, text: String, items: List<ChecklistItem>): String {
    val kept = items.filter { it.text.isNotBlank() }
    if (text != noteTextOf(original)) {
        return (listOf(text.trimEnd()).filter { it.isNotEmpty() } + kept.map { it.toLine() }).joinToString("\n")
    }
    val lines = noteLines(original)
    val lastItem = lines.indexOfLast(::isChecklistLine).let { if (it < 0) lines.lastIndex else it }
    val result = mutableListOf<String>()
    lines.forEachIndexed { index, line ->
        if (isChecklistLine(line)) kept.firstOrNull { it.line == index }?.let { result += it.toLine() } else result += line
        if (index == lastItem) kept.filter { it.line < 0 }.forEach { result += it.toLine() }
    }
    return result.joinToString("\n")
}

/** [content] with ticked and empty boxes instead of "- [x]" and "- [ ]", for lists and sharing. */
internal fun readableNote(content: String): String = noteLines(content).mapNotNull { line ->
    val match = CHECKLIST_LINE_REGEX.matchEntire(line) ?: return@mapNotNull line
    val text = match.groupValues[3].drop(1).trim()
    if (text.isEmpty()) null else "${if (match.groupValues[2].isBlank()) "☐" else "☑"} $text"
}.joinToString("\n")
