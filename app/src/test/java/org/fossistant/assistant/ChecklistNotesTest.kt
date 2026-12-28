package org.fossistant.assistant

import org.fossistant.assistant.features.ChecklistItem
import org.fossistant.assistant.features.EMPTY_CHECKLIST
import org.fossistant.assistant.features.checklistItemsOf
import org.fossistant.assistant.features.composeNote
import org.fossistant.assistant.features.noteTextOf
import org.fossistant.assistant.features.readableNote
import org.fossistant.assistant.model.WhisperModelChoice
import org.fossistant.assistant.ui.modelsToDownloadText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecklistNotesTest {

    private val note = "For Friday\n- [ ] Milk\n  * [x] Oat\n\nAsk Anna"

    @Test
    fun `an unchanged note is saved as it was`() {
        for (content in listOf(note, "", "Just text\n\nmore", "- [ ] Milk", "[ ] Milk\ntext")) {
            assertEquals(content, composeNote(content, noteTextOf(content), checklistItemsOf(content)))
        }
        assertEquals("For Friday\n\nAsk Anna", noteTextOf(note))
    }

    @Test
    fun `ticking, renaming, removing and adding keep the other lines in place`() {
        val (milk, oat) = checklistItemsOf(note)
        assertEquals("Milk" to false, milk.text to milk.checked)
        assertEquals("Oat" to true, oat.text to oat.checked)
        val items = listOf(milk.copy(text = "Milk 2 l", checked = true), ChecklistItem("Eggs"))
        assertEquals("For Friday\n- [x] Milk 2 l\n- [ ] Eggs\n\nAsk Anna", composeNote(note, noteTextOf(note), items))
    }

    @Test
    fun `a changed text goes above the list`() {
        assertEquals("For Saturday\n- [ ] Milk\n  * [x] Oat", composeNote(note, "For Saturday\n", checklistItemsOf(note)))
        assertEquals("- [ ] Milk\n  * [x] Oat", composeNote(note, "", checklistItemsOf(note)))
    }

    @Test
    fun `a new checklist has no empty item`() {
        assertTrue(checklistItemsOf(EMPTY_CHECKLIST).isEmpty())
        assertEquals("- [ ] Milk\n- [ ] Eggs", composeNote(EMPTY_CHECKLIST, "", listOf(ChecklistItem("Milk"), ChecklistItem(" "), ChecklistItem("Eggs"))))
        assertEquals("", composeNote(EMPTY_CHECKLIST, "", emptyList()))
        // Saved by an earlier version.
        assertEquals("- [ ] Milk", composeNote("- [ ] \n- [ ] Milk", "", checklistItemsOf("- [ ] \n- [ ] Milk")))
    }

    @Test
    fun `lists are shown with boxes`() {
        assertEquals("For Friday\n☐ Milk\n☑ Oat\n\nAsk Anna", readableNote(note))
        assertEquals("", readableNote(EMPTY_CHECKLIST))
    }

    @Test
    fun `the download banner names what is missing`() {
        val tiny = WhisperModelChoice.WHISPER_TINY
        assertEquals("Gemma needs to be downloaded", modelsToDownloadText("Gemma", null))
        assertEquals("Gemma and the voice model need to be downloaded", modelsToDownloadText("Gemma", tiny))
        assertEquals("Whisper Tiny (Fastest) needs to be downloaded (78 MB)", modelsToDownloadText(null, tiny))
    }
}
