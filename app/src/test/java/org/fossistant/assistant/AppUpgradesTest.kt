package org.fossistant.assistant

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import org.fossistant.assistant.engine.GemmaLiteRtEngine
import org.fossistant.assistant.features.ChatExporter
import org.fossistant.assistant.features.JsonListStore
import org.fossistant.assistant.features.LocalNote
import org.fossistant.assistant.features.isChecklistLine
import org.fossistant.assistant.model.ChatMessage
import org.fossistant.assistant.model.MediaAttachment
import org.fossistant.assistant.model.MediaModality
import org.fossistant.assistant.model.ToolExecutionResult
import org.fossistant.assistant.ui.PreviousChatSession
import org.fossistant.assistant.ui.components.MarkdownBlock
import org.fossistant.assistant.ui.components.SimpleMarkdownParser
import org.fossistant.assistant.ui.components.buildInlineMarkdownString
import org.fossistant.assistant.util.StorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class AppUpgradesTest {

    @Test
    fun markdownParserHandlesTablesChecklistsAndStrikethrough() {
        val sample = """
            # Plan
            - [ ] Milk
            - [X] Eggs
            
            | Model | Speed |
            | --- | ---: |
            | Gemma | 22 t/s |
            | Whisper |
            
            Done with ~~old approach~~ today.
        """.trimIndent()

        val blocks = SimpleMarkdownParser.parse(sample)
        val checklist = blocks.filterIsInstance<MarkdownBlock.Checklist>().single()
        assertEquals(2, checklist.items.size)
        assertFalse(checklist.items[0].checked)
        assertEquals("Milk", checklist.items[0].text)
        assertTrue(checklist.items[1].checked)
        assertEquals("Eggs", checklist.items[1].text)

        val table = blocks.filterIsInstance<MarkdownBlock.Table>().single()
        assertEquals(listOf("Model", "Speed"), table.headers)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("Gemma", "22 t/s"), table.rows[0])
        assertEquals(listOf("Whisper", ""), table.rows[1])

        val annotated = buildInlineMarkdownString("Done with ~~old approach~~ today.", Color.Cyan, Color.Black)
        assertEquals("Done with old approach today.", annotated.text)
        assertTrue(
            annotated.spanStyles.any { it.item.textDecoration == TextDecoration.LineThrough }
        )
    }

    @Test
    fun localNotesChecklistToggleAndPersistenceWork() {
        val dir = createTempDirectory("notes_test").toFile()
        try {
            val store = JsonListStore(dir, "notes.json", LocalNote.serializer(), { it.id }, eagerLoad = true)
            val note = LocalNote(title = "Groceries", content = "Header\n- [ ] Milk\n- [x] Bread", pinned = true)
            store.upsert(note)

            val items = org.fossistant.assistant.features.checklistItemsOf(note.content)
            val toggled = org.fossistant.assistant.features.composeNote(note.content, "Header", listOf(items[0].copy(checked = true), items[1]))
            assertEquals("Header\n- [x] Milk\n- [x] Bread", toggled)
            assertFalse(isChecklistLine("Header"))
            assertTrue(isChecklistLine("- [ ] Milk"))

            // Reload from disk via a second JsonListStore instance once the background writer is done
            fun reload() = JsonListStore(dir, "notes.json", LocalNote.serializer(), { it.id }, eagerLoad = true).get(note.id)
            val deadline = System.currentTimeMillis() + 10_000
            while (reload() == null && System.currentTimeMillis() < deadline) Thread.sleep(20)
            val saved = reload()
            assertTrue(saved != null)
            assertEquals("Groceries", saved?.title)
            assertTrue(saved?.pinned == true)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun storageManagerFormatsSizesAndWalksDirectories() {
        assertEquals("512 B", StorageManager.formatBytes(512L))
        assertEquals("2.0 KB", StorageManager.formatBytes(2048L))
        assertEquals("5.0 MB", StorageManager.formatBytes(5L * 1024L * 1024L))
        assertEquals("2.00 GB", StorageManager.formatBytes(2L * 1024L * 1024L * 1024L))

        val dir = createTempDirectory("storage_test").toFile()
        try {
            File(dir, "nested").apply { mkdirs() }.resolve("a.bin").writeBytes(ByteArray(1500))
            File(dir, "b.bin").writeBytes(ByteArray(500))
            assertEquals(2000L, StorageManager.dirSizeBytes(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun chatExporterFormatsMarkdownAndSanitizesFilename() {
        assertEquals("Project_Q4Plan.md", ChatExporter.safeFileName("Project: Q4/Plan?", "md"))
        assertEquals("fossistant_chat.pdf", ChatExporter.safeFileName("!!!", ".pdf"))

        val session = PreviousChatSession(
            id = "chat-1",
            title = "Trip to Tokyo",
            messages = listOf(
                ChatMessage(
                    id = "m1",
                    isUser = true,
                    text = "Plan 3 days",
                    attachments = listOf(MediaAttachment("a1", "file:///tmp/notes.txt", "notes.txt", MediaModality.LARGE_TEXT, "text/plain"))
                ),
                ChatMessage(
                    id = "m2",
                    isUser = false,
                    text = "Here is your plan.",
                    toolExecutions = listOf(ToolExecutionResult("search_web", true, "Found 4 results"))
                )
            )
        )
        val md = ChatExporter.formatMarkdown(session, "Nova", exportedAtMs = 1_700_000_000_000L)
        assertTrue(md.startsWith("# Trip to Tokyo"))
        assertTrue(md.contains("## You"))
        assertTrue(md.contains("Attachments: notes.txt"))
        assertTrue(md.contains("## Nova"))
        assertTrue(md.contains("Here is your plan."))
        assertTrue(md.contains("Tool `search_web`: Found 4 results"))
    }

    @Test
    fun effectiveContextCapRespectsDeviceLimitAndUserOverride() {
        assertEquals(32768, GemmaLiteRtEngine.effectiveContextCap(32768, isUnder12GbRam = false, userCap = 0))
        assertEquals(16384, GemmaLiteRtEngine.effectiveContextCap(32768, isUnder12GbRam = true, userCap = 0))
        assertEquals(8192, GemmaLiteRtEngine.effectiveContextCap(32768, isUnder12GbRam = false, userCap = 8192))
        assertEquals(16384, GemmaLiteRtEngine.effectiveContextCap(32768, isUnder12GbRam = true, userCap = 32768))
    }
}
