package org.fossistant.assistant

import org.fossistant.assistant.engine.AiMemoryManager
import org.fossistant.assistant.engine.FossistantGemmaToolSet
import org.fossistant.assistant.engine.ModelDownloadManager
import org.fossistant.assistant.engine.ToolSetInvoker
import org.fossistant.assistant.model.ToolExecutionResult
import org.fossistant.assistant.tools.DeviceAndWebToolExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Tool inputs a small model gets wrong, and what is left on the phone of a removed model. */
class ToolArgumentTest {

    /** A tool set that records what ran, for calls the app runs itself. */
    private fun recordingToolSet(results: MutableList<ToolExecutionResult>): FossistantGemmaToolSet {
        val tempDir = Files.createTempDirectory("fossistant_tool_args").toFile().apply { deleteOnExit() }
        return FossistantGemmaToolSet(
            executor = DeviceAndWebToolExecutor(context = null),
            memoryManager = AiMemoryManager(storageDir = tempDir),
            onToolFinished = { results.add(it) },
            onConfirmationNeeded = {}
        )
    }

    @Test
    fun missingOrUnreadableNumbersNeverSetAMidnightAlarm() {
        val results = mutableListOf<ToolExecutionResult>()
        val toolSet = recordingToolSet(results)
        val invoke = ToolSetInvoker(toolSet)::invoke
        assertTrue(invoke("set_alarm", mapOf("hour" to "7:30", "reply" to "Done.")).startsWith("Error"))
        assertTrue(invoke("set_alarm", mapOf("minute" to "30")).startsWith("Error"))
        assertTrue(invoke("set_timer", mapOf("seconds" to "5 minutes")).startsWith("Error"))
        assertTrue("Nothing may have run: $results", results.isEmpty())

        // "Alarm at 7" has no minutes, which is fine.
        assertTrue(invoke("set_alarm", mapOf("hour" to "7", "label" to "")).contains("07:00"))
        assertTrue(results.single().success)
    }

    @Test
    fun impossibleTimesAreReportedAsNotSet() {
        val executor = DeviceAndWebToolExecutor(context = null)
        assertFalse(executor.setAlarm(25, 0, "x").success)
        assertFalse(executor.setAlarm(7, 60, "x").success)
        assertTrue(executor.setAlarm(0, 0, "x").success)
        assertFalse(executor.setTimer(0, "x").success)
        assertTrue(executor.setTimer(90, "x").success)
    }

    @Test
    fun aRemovedModelLeavesNothingBehind() {
        val dir = Files.createTempDirectory("fossistant_models").toFile().apply { deleteOnExit() }
        File(dir, "old.litertlm").writeBytes(ByteArray(10))
        File(dir, "old.litertlm.part").writeBytes(ByteArray(5))
        val kept = File(dir, "gemma.litertlm").apply { writeBytes(ByteArray(3)) }
        assertEquals(15L, ModelDownloadManager.deleteModelFiles(dir, "old.litertlm"))
        assertEquals(listOf(kept), dir.listFiles()!!.toList())
        assertEquals(0L, ModelDownloadManager.deleteModelFiles(dir, "old.litertlm"))
    }
}
