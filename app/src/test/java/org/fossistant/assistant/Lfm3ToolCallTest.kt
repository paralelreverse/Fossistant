package org.fossistant.assistant

import org.fossistant.assistant.engine.AiMemoryManager
import org.fossistant.assistant.engine.FossistantGemmaToolSet
import org.fossistant.assistant.engine.GemmaLiteRtEngine
import org.fossistant.assistant.engine.Lfm3ChatFormat
import org.fossistant.assistant.engine.Lfm3ToolCatalog
import org.fossistant.assistant.engine.ToolSetInvoker
import org.fossistant.assistant.model.ModelDelivery
import org.fossistant.assistant.model.PrimaryLlmModel
import org.fossistant.assistant.model.ToolExecutionResult
import org.fossistant.assistant.tools.DeviceAndWebToolExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** LFM3-VL as the language model: its own tool-call text, thinking stream, and deferred tools. */
class Lfm3ToolCallTest {

    private val lfm3Reply = "<think></think>Turning it on.<tool_call>\n<function=change_device_setting>\n" +
        "<parameter=setting>\nflashlight\n</parameter>\n<parameter=value>\non\n</parameter>\n" +
        "<parameter=reply>\nFlashlight on.\n</parameter>\n</function>\n</tool_call>"

    @Test
    fun parsesLfm3ToolCalls() {
        val calls = Lfm3ChatFormat.parseToolCalls(lfm3Reply)
        assertEquals(1, calls.size)
        assertEquals("change_device_setting", calls[0].name)
        assertEquals(mapOf("setting" to "flashlight", "value" to "on", "reply" to "Flashlight on."), calls[0].arguments)
    }

    @Test
    fun showsNeitherReasoningNorCallMarkup() {
        assertEquals("Turning it on.", Lfm3ChatFormat.visibleText(lfm3Reply))
        assertEquals("", Lfm3ChatFormat.visibleText("<think>The user wants"))
        assertEquals("Hi", Lfm3ChatFormat.visibleText("<think>greet</think>Hi<tool_ca"))
    }

    @Test
    fun lfm3IsAnOptionNextToGemma() {
        val lfm3 = PrimaryLlmModel.LFM3_VL_2B
        assertEquals(lfm3, PrimaryLlmModel.fromName("LFM3_VL_2B"))
        assertEquals(PrimaryLlmModel.GEMMA_4_E2B, PrimaryLlmModel.fromName(null))
        assertTrue(lfm3.manualToolCalls && lfm3.cpuVisionOnly && lfm3.supportsVision)
        assertFalse(lfm3.supportsAudio || lfm3.hasMtpDrafter)
        assertFalse(PrimaryLlmModel.GEMMA_4_E2B.manualToolCalls)
        assertEquals(ModelDelivery.DOWNLOAD, lfm3.delivery)
    }

    @Test
    fun parsesPromptOpenedThinkingAndPartialTags() {
        val midThink = Lfm3ChatFormat.parseStream("Step 1: check</thin", enableThinking = true)
        assertTrue(midThink.isStillThinking)
        assertEquals("", midThink.visibleAnswer)
        assertEquals("Step 1: check", midThink.reasoningTrace)

        val doneThink = Lfm3ChatFormat.parseStream("Step 1: check state</think>Done!", enableThinking = true)
        assertFalse(doneThink.isStillThinking)
        assertEquals("Step 1: check state", doneThink.reasoningTrace)
        assertEquals("Done!", doneThink.visibleAnswer)

        val viaChannel = Lfm3ChatFormat.parseStream("Hi<|im_en", channelThought = "Reasoning", enableThinking = true)
        assertFalse(viaChannel.isStillThinking)
        assertEquals("Reasoning", viaChannel.reasoningTrace)
        assertEquals("Hi", viaChannel.visibleAnswer)

        val explicitThink = Lfm3ChatFormat.parseStream("<think>Plan</think>Sure!<tool_ca", enableThinking = false)
        assertFalse(explicitThink.isStillThinking)
        assertNull(explicitThink.reasoningTrace)
        assertEquals("Sure!", explicitThink.visibleAnswer)
    }

    @Test
    fun lfm3SystemPromptOmitsGemmaThinkToken() {
        val tempDir = Files.createTempDirectory("fossistant_lfm3_sys").toFile().apply { deleteOnExit() }
        val engine = GemmaLiteRtEngine(
            context = null,
            toolExecutor = DeviceAndWebToolExecutor(context = null),
            memoryManager = AiMemoryManager(storageDir = tempDir)
        )
        engine.activeModel = PrimaryLlmModel.LFM3_VL_2B
        val sys = engine.buildSystemPromptText(enableThinking = true)
        assertFalse(sys.contains("<|think|>"))
        engine.nativeVoiceInput = true
        assertFalse("LFM3 has no audio input", engine.buildSystemPromptText().contains("arrive as recordings"))
        assertTrue(sys.contains("Think step-by-step"))
    }

    @Test
    fun lfm3ToolCatalogMatchesSnakeAndCamelCaseParamsAndHandlesOptionalReply() {
        val tempDir = Files.createTempDirectory("fossistant_lfm3_cat").toFile().apply { deleteOnExit() }
        val results = mutableListOf<ToolExecutionResult>()
        val toolSet = FossistantGemmaToolSet(
            executor = DeviceAndWebToolExecutor(context = null),
            memoryManager = AiMemoryManager(storageDir = tempDir),
            onToolFinished = { results.add(it) },
            onConfirmationNeeded = {}
        )
        val catalog = Lfm3ToolCatalog(toolSet)

        catalog.invoke("change_device_setting", mapOf("setting" to "flashlight", "value" to "on"))
        assertEquals("change_device_setting", results.last().toolName)
        assertEquals("flashlight on", results.last().displayDetail)

        catalog.invoke("openApp", mapOf("app_name" to "Settings", "reply" to "Opening Settings."))
        assertEquals("open_app", results.last().toolName)
        assertEquals("Settings", results.last().displayDetail)
    }

    @Test
    fun deferredToolSearchLoadsSpecialistSchemasAndExecutesDirectly() {
        val tempDir = Files.createTempDirectory("fossistant_lfm3_def").toFile().apply { deleteOnExit() }
        val engine = GemmaLiteRtEngine(
            context = null,
            toolExecutor = DeviceAndWebToolExecutor(context = null),
            memoryManager = AiMemoryManager(storageDir = tempDir)
        )
        val block = engine.lfm3ToolsBlock()
        assertTrue(block.contains("\"name\":\"search_tools\""))
        GemmaLiteRtEngine.LFM3_CORE_TOOLS.forEach { assertTrue("$it is in the prompt", block.contains("\"name\":\"$it\"")) }
        // The prompt has to leave most of the 8K starting window to the chat (about 3.5 characters a token).
        assertTrue("LFM3's tools take ${block.length} characters", block.length < 10_000)
        assertFalse("Specialist tools should be deferred", block.contains("\"name\":\"get_calendar_events\""))
        assertFalse("Specialist tools should be deferred", block.contains("\"name\":\"create_pdf\""))

        val searchResult = engine.executeLfm3ToolCall(
            Lfm3ChatFormat.ToolCall("search_tools", mapOf("query" to "calendar pdf")),
            emptySet()
        )
        assertTrue(searchResult.startsWith("<additional_tools>"))
        assertTrue(searchResult.contains("get_calendar_events") || searchResult.contains("create_pdf"))

        val hiddenGroupSearch = engine.executeLfm3ToolCall(
            Lfm3ChatFormat.ToolCall("search_tools", mapOf("query" to "control_screen reply_notification")),
            emptySet()
        )
        assertFalse(hiddenGroupSearch.contains("\"name\":\"control_screen\""))
        assertFalse(hiddenGroupSearch.contains("\"name\":\"reply_notification\""))

        val activeGroupSearch = engine.executeLfm3ToolCall(
            Lfm3ChatFormat.ToolCall("search_tools", mapOf("query" to "control_screen reply_notification")),
            setOf(GemmaLiteRtEngine.SCREEN_AGENT_GROUP, GemmaLiteRtEngine.NOTIFICATIONS_GROUP)
        )
        assertTrue(activeGroupSearch.contains("control_screen") || activeGroupSearch.contains("reply_notification"))

        val directResult = engine.executeLfm3ToolCall(
            Lfm3ChatFormat.ToolCall("calculate", mapOf("expression" to "6 * 7")),
            emptySet()
        )
        assertTrue(directResult.contains("42"))
    }

    @Test
    fun parsesTruncatedJsonAndPythonicToolCalls() {
        val truncated = "<tool_call>\n<function=get_weather>\n<parameter=location>\nWarsaw"
        val tCalls = Lfm3ChatFormat.parseToolCalls(truncated)
        assertEquals(1, tCalls.size)
        assertEquals("get_weather", tCalls[0].name)
        assertEquals("Warsaw", tCalls[0].arguments["location"])

        val jsonCall = "<tool_call>{\"name\":\"calculate\",\"arguments\":{\"expression\":\"2+3\"}}</tool_call>"
        val jCalls = Lfm3ChatFormat.parseToolCalls(jsonCall)
        assertEquals(1, jCalls.size)
        assertEquals("calculate", jCalls[0].name)
        assertEquals("2+3", jCalls[0].arguments["expression"])

        val pythonic = "<|tool_call_start|>[open_app(app_name=\"Spotify\", reply=\"Opening Spotify.\")]<|tool_call_end|>"
        val pCalls = Lfm3ChatFormat.parseToolCalls(pythonic)
        assertEquals(1, pCalls.size)
        assertEquals("open_app", pCalls[0].name)
        assertEquals("Spotify", pCalls[0].arguments["app_name"])
        assertEquals("Opening Spotify.", pCalls[0].arguments["reply"])
    }

    /** A tool set that records what ran, with the engine's catalog and Gemma's recovery invoker on top. */
    private fun recordingToolSet(results: MutableList<ToolExecutionResult>): FossistantGemmaToolSet {
        val tempDir = Files.createTempDirectory("fossistant_lfm3_rec").toFile().apply { deleteOnExit() }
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
        val catalog = Lfm3ToolCatalog(toolSet)
        val recovery = ToolSetInvoker(toolSet)
        listOf<(String, Map<String, String>) -> String>(catalog::invoke, recovery::invoke).forEach { invoke ->
            results.clear()
            assertTrue(invoke("set_alarm", mapOf("hour" to "7:30", "reply" to "Done.")).startsWith("Error"))
            assertTrue(invoke("set_alarm", mapOf("minute" to "30")).startsWith("Error"))
            assertTrue(invoke("set_timer", mapOf("seconds" to "5 minutes")).startsWith("Error"))
            assertTrue("Nothing may have run: $results", results.isEmpty())

            // "Alarm at 7" has no minutes, which is fine.
            assertTrue(invoke("set_alarm", mapOf("hour" to "7", "label" to "")).contains("07:00"))
            assertTrue(results.single().success)
        }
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
    fun everydayWordsFindTheirTools() {
        val catalog = Lfm3ToolCatalog(recordingToolSet(mutableListOf()))
        val deferred = catalog.toolNames - GemmaLiteRtEngine.LFM3_CORE_TOOLS
        mapOf(
            "reminder" to "schedule_task", "remind me" to "schedule_task",
            "meeting" to "create_calendar_event", "appointments" to "get_calendar_events",
            "directions" to "navigate_to", "map" to "navigate_to",
            "todo" to "create_note", "graph" to "show_chart", "document" to "create_pdf", "link" to "read_webpage",
            "calendar" to "get_calendar_events", "email" to "assistant_feature"
        ).forEach { (query, tool) ->
            val found = catalog.searchDeferredTools(query, deferred)
            assertTrue("'$query' should find $tool, got $found", found.any { it.contains("\"name\":\"$tool\"") })
        }
    }

    @Test
    fun callsOnlyConsideredWhileReasoningAreNotRun() {
        val call = "<tool_call><function=open_app><parameter=app_name>Maps</parameter></function></tool_call>"
        assertTrue(Lfm3ChatFormat.parseToolCalls("<think>I could write $call here.</think>No app needed.").isEmpty())
        assertEquals("open_app", Lfm3ChatFormat.parseToolCalls("<think>Open Maps.</think>$call").single().name)
        // Nothing after the reasoning: the call in it was meant.
        assertEquals("open_app", Lfm3ChatFormat.parseToolCalls("<think>$call</think><|im_end|>").single().name)
        assertEquals("open_app", Lfm3ChatFormat.parseToolCalls("<think>$call").single().name)
    }

    @Test
    fun aCallThatNeverRanLeavesNoRunningChip() {
        val tempDir = Files.createTempDirectory("fossistant_lfm3_chip").toFile().apply { deleteOnExit() }
        val engine = GemmaLiteRtEngine(
            context = null,
            toolExecutor = DeviceAndWebToolExecutor(context = null),
            memoryManager = AiMemoryManager(storageDir = tempDir)
        )
        val chips = kotlinx.coroutines.runBlocking {
            engine.runLfm3ToolCallsForTest(
                listOf(
                    Lfm3ChatFormat.ToolCall("make_coffee", mapOf("size" to "large")),
                    Lfm3ChatFormat.ToolCall("calculate", mapOf("expression" to "6*7")),
                    Lfm3ChatFormat.ToolCall("set_timer", mapOf("seconds" to "soon"))
                )
            )
        }
        assertEquals(listOf("calculate"), chips.map { it.toolName })
        assertFalse(chips.single().isPending)
    }
}
