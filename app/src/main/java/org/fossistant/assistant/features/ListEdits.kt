package org.fossistant.assistant.features

import org.fossistant.assistant.tools.SpokenMatch

/** Ticks off and removes items of saved lists for the `update_list` tool. */
internal object ListEdits {

    enum class Action(val done: String) {
        CHECK("Ticked off"), UNCHECK("Unticked"), REMOVE("Removed");

        companion object {
            fun parse(text: String): Action? = when (text.trim().lowercase().replace('_', ' ')) {
                "check", "check off", "tick", "tick off", "cross off", "mark", "mark done", "done", "complete" -> CHECK
                "uncheck", "untick", "unmark", "undo", "not done" -> UNCHECK
                "remove", "delete", "clear", "take off" -> REMOVE
                else -> null
            }
        }
    }

    sealed interface Result {
        /** [changed] and [already] are items, [problems] what couldn't be done, in words for the user. */
        data class Done(
            val note: LocalNote,
            val content: String,
            val changed: List<String>,
            val already: List<String>,
            val problems: List<String>
        ) : Result
        /** Nothing was changed: the user has to say which one. */
        data class Ask(val message: String) : Result
        data class NotFound(val message: String) : Result
    }

    /** Words that say "a list" rather than which one. */
    val LIST_WORDS = setOf("list", "lists", "checklist", "note", "notes", "my", "the", "a", "an", "our", "items", "to", "do", "todo")
    private val ALL = setOf("all", "everything", "all items", "every item")
    private val TICKED = setOf("done", "checked", "ticked", "completed", "finished", "ticked off", "checked off", "done items", "checked items", "ticked items", "completed items", "all done", "all checked", "all completed")
    private val SEPARATOR = Regex("[;\\n]")
    private val LOOSE_SEPARATOR = Regex("\\s*[,&]\\s*|\\s+and\\s+", RegexOption.IGNORE_CASE)
    private val BULLET = Regex("^\\s*(?:[-*•]|\\d+[.)])\\s+")
    /** A longer line of a note without checkboxes is text, not an item. */
    private const val MAX_PLAIN_ITEM_CHARS = 80
    private const val MAX_NAMED = 15

    private class SavedList(val note: LocalNote, val items: List<ChecklistItem>)
    private class Found(val list: SavedList, val change: List<ChecklistItem>, val already: List<ChecklistItem>, val problems: List<String>) {
        val hits get() = change.size + already.size
    }

    fun edit(notes: List<LocalNote>, title: String, items: String, action: Action): Result {
        val parts = items.split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return Result.NotFound("No item was named. Ask which one.")
        // "My to-do list" names a list only if one is called that.
        val named = SpokenMatch.find(title, notes.map { it.title }).ifEmpty { SpokenMatch.find(title, notes.map { it.title }, LIST_WORDS) }
        val asksForList = SpokenMatch.words(title, LIST_WORDS).isNotEmpty()
        val pool = if (named.isNotEmpty()) {
            named.map { notes[it] }.map { SavedList(it, checklistItemsOf(it.content).ifEmpty { plainItems(it.content) }) }
        } else {
            notes.map { SavedList(it, checklistItemsOf(it.content)) }
        }.filter { it.items.isNotEmpty() }
        if (pool.isEmpty()) {
            return Result.NotFound(if (named.isEmpty()) "There are no saved lists with items." else "\"${notes[named.first()].title}\" is empty.")
        }

        val hits = pool.map { resolve(it, parts, action) }.filter { it.hits > 0 }
        val best = hits.filter { it.problems.isEmpty() }.ifEmpty { hits }
        val asked = parts.joinToString(", ")
        val unsure = if (best.isEmpty()) pool.firstNotNullOfOrNull { list -> resolve(list, parts, action).problems.firstOrNull { it.startsWith(UNSURE) } } else null
        return when {
            unsure != null -> Result.Ask("Nothing changed yet. $unsure")
            best.isEmpty() && named.isEmpty() && asksForList ->
                Result.NotFound("There's no list called \"$title\". Saved lists: ${names(pool.map { it.note.title })}.")
            best.isEmpty() && pool.size == 1 -> {
                val why = resolve(pool.single(), parts, action).problems
                Result.NotFound("${why.joinToString(" ")} \"${pool.single().note.title}\" has: ${names(pool.single().items.map { it.text })}.")
            }
            best.isEmpty() -> Result.NotFound("\"$asked\" isn't on any list (${names(pool.map { it.note.title })}).")
            best.size > 1 -> Result.Ask("Nothing changed yet. Ask which list: ${names(best.map { it.list.note.title })}?")
            named.isEmpty() && asksForList ->
                Result.Ask("Nothing changed yet. There's no list called \"$title\", but \"$asked\" is on \"${best.single().list.note.title}\". Ask if that's the one.")
            else -> best.single().let { found ->
                Result.Done(
                    note = found.list.note,
                    content = apply(found, action),
                    changed = found.change.map { it.text },
                    already = found.already.map { it.text },
                    problems = found.problems
                )
            }
        }
    }

    /** [addition] below [existing]; on a checklist its lines become items. */
    fun append(existing: String, addition: String): String {
        val isChecklist = existing.lines().any(::isChecklistLine)
        val added = addition.trim().lines().filter { it.isNotBlank() }.map { line ->
            if (!isChecklist || isChecklistLine(line)) line else "- [ ] ${line.replace(BULLET, "").trim()}"
        }
        // An empty item is what a list without items holds.
        val kept = existing.trim().lines().filterNot { isChecklistLine(it) && checklistItemsOf(it).isEmpty() }
        return (kept + added).joinToString("\n").trim('\n')
    }

    private const val UNSURE = "Ask which"

    private fun resolve(list: SavedList, parts: List<String>, action: Action): Found {
        val change = linkedSetOf<ChecklistItem>()
        val already = linkedSetOf<ChecklistItem>()
        val problems = mutableListOf<String>()
        fun isDue(item: ChecklistItem) = when (action) {
            Action.CHECK -> !item.checked
            Action.UNCHECK -> item.checked
            Action.REMOVE -> true
        }
        fun take(part: String, canSplit: Boolean) {
            val matches = SpokenMatch.find(part, list.items.map { it.text }).map { list.items[it] }
            val due = matches.filter(::isDue)
            val phrase = SpokenMatch.words(part).joinToString(" ")
            when {
                due.isNotEmpty() && due.distinctBy { SpokenMatch.words(it.text) }.size > 1 ->
                    problems += "$UNSURE \"$part\" they mean: ${names(due.map { it.text })}."
                due.isNotEmpty() -> change += due.first()
                matches.isNotEmpty() -> already += matches.first()
                phrase in ALL -> list.items.partition(::isDue).let { (due, rest) -> change += due; already += rest }
                action == Action.REMOVE && phrase in TICKED -> {
                    val ticked = list.items.filter { it.checked }
                    if (ticked.isEmpty()) problems += "Nothing is ticked off." else change += ticked
                }
                canSplit && LOOSE_SEPARATOR.containsMatchIn(part) ->
                    part.split(LOOSE_SEPARATOR).filter { it.isNotBlank() }.forEach { take(it.trim(), canSplit = false) }
                else -> problems += "\"$part\" isn't on the list."
            }
        }
        parts.forEach { take(it, canSplit = true) }
        return Found(list, change.toList(), (already - change).toList(), problems)
    }

    private fun apply(found: Found, action: Action): String {
        val content = found.list.note.content
        val isChecklist = content.lines().any(::isChecklistLine)
        if (!isChecklist && action == Action.REMOVE) {
            val gone = found.change.map { it.line }.toSet()
            return lines(content).filterIndexed { index, _ -> index !in gone }.joinToString("\n")
        }
        val items = found.list.items.mapNotNull { item ->
            when {
                item !in found.change -> item
                action == Action.REMOVE -> null
                else -> item.copy(checked = action == Action.CHECK)
            }
        }
        // Ticking something off in a note without checkboxes turns its lines into items.
        val base = if (isChecklist) content else {
            val byLine = found.list.items.associateBy { it.line }
            lines(content).mapIndexed { index, line -> byLine[index]?.toLine() ?: line }.joinToString("\n")
        }
        return composeNote(base, noteTextOf(base), items).ifBlank { EMPTY_CHECKLIST }
    }

    private fun lines(content: String) = content.replace("\r\n", "\n").split('\n')

    private fun plainItems(content: String): List<ChecklistItem> = lines(content).mapIndexedNotNull { index, line ->
        val text = line.replace(BULLET, "").trim()
        if (text.isEmpty() || text.length > MAX_PLAIN_ITEM_CHARS) null else ChecklistItem(text, line = index)
    }

    private fun names(all: List<String>): String =
        all.take(MAX_NAMED).joinToString(", ") + if (all.size > MAX_NAMED) " and ${all.size - MAX_NAMED} more" else ""
}
