package org.fossistant.assistant.engine

import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.reflect.KFunction
import kotlin.reflect.full.declaredMemberFunctions
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.instanceParameter
import kotlin.reflect.full.valueParameters

/**
 * Exposes the `@Tool` methods of [FossistantGemmaToolSet] (every group of it) to LFM3 / manual-tool models:
 * JSON schemas for the prompt, deferred tool search, and execution of the calls the model writes.
 */
class Lfm3ToolCatalog(toolSet: FossistantGemmaToolSet) {

    private data class Entry(val owner: Any, val function: KFunction<*>, val schema: JsonObject)

    private val toolSets = toolSet.allToolSets

    private val entries: Map<String, Entry> by lazy {
        toolSets.flatMap { owner -> owner::class.declaredMemberFunctions.map { owner to it } }.mapNotNull { (owner, function) ->
            val tool = function.findAnnotation<Tool>() ?: return@mapNotNull null
            val name = camelToSnake(function.name)
            val params = function.valueParameters.filter { it.name != null }
            val schema = buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", name)
                    put("description", tool.description)
                    put("parameters", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            params.forEach { param ->
                                val paramJsonName = camelToSnake(param.name!!)
                                put(paramJsonName, buildJsonObject {
                                    put("type", jsonType(param.type.classifier))
                                    put("description", param.findAnnotation<ToolParam>()?.description.orEmpty())
                                })
                            }
                        })
                        put("required", buildJsonArray {
                            params.filter { !it.isOptional }.forEach { add(JsonPrimitive(camelToSnake(it.name!!))) }
                        })
                    })
                })
            }
            name to Entry(owner, function, schema)
        }.toMap()
    }

    /** Every registered snake_case tool name in this catalog. */
    val toolNames: Set<String> get() = entries.keys

    /** The `{"name", "description", "parameters"}` object for only the tools named in [include], one per line. */
    fun functionLinesFor(include: Set<String>): List<String> =
        entries.filterKeys { it in include }.values.map { it.schema.getValue("function").toString() }

    /**
     * Keyword lookup over deferred tool schemas in [candidates], returning up to [limit] JSON function definitions
     * formatted for `<additional_tools>`. Falls back to the first [limit] candidates if no keyword matches.
     */
    fun searchDeferredTools(query: String, candidates: Set<String>, limit: Int = 6): List<String> {
        val candidateEntries = candidates.mapNotNull { name -> entries[name]?.let { name to it } }
        if (candidateEntries.isEmpty()) return emptyList()
        val rawTerms = query.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 }
        val terms = rawTerms.flatMap { term ->
            val stem = if (term.length > 3 && term.endsWith("s")) term.dropLast(1) else term
            listOf(term, stem) + SEARCH_SYNONYMS[stem].orEmpty()
        }.toSet()
        if (terms.isEmpty()) {
            return candidateEntries.take(limit).map { it.second.schema.getValue("function").toString() }
        }
        val scored = candidateEntries.map { (name, entry) ->
            val fnObj = entry.schema.getValue("function").jsonObject
            val nameTokens = name.lowercase().split('_').toSet()
            val descText = fnObj["description"]?.jsonPrimitive?.content.orEmpty().lowercase()
            val paramsText = fnObj["parameters"]?.toString().orEmpty().lowercase()
            var score = 0
            for (term in terms) {
                if (name.lowercase().contains(term) || term in nameTokens) score += 4
                if (descText.contains(term) || paramsText.contains(term)) score += 2
            }
            Triple(score, name, entry.schema.getValue("function").toString())
        }
        val positive = scored.filter { it.first > 0 }.sortedByDescending { it.first }
        val chosen = if (positive.isNotEmpty()) positive else scored
        return chosen.take(limit).map { it.third }
    }

    /** Runs tool [name] with string [arguments], accepting snake_case or camelCase keys and names. */
    fun invoke(name: String, arguments: Map<String, String>): String {
        val cleanName = name.trim()
        val entry = entries[cleanName]
            ?: entries[camelToSnake(cleanName)]
            ?: entries[cleanName.lowercase()]
            ?: return "Error: unknown tool '$name'."
        return try {
            val function = entry.function
            val args = mutableMapOf<kotlin.reflect.KParameter, Any?>()
            function.instanceParameter?.let { args[it] = entry.owner }
            function.valueParameters.forEach { param ->
                val pName = param.name ?: return@forEach
                val snake = camelToSnake(pName)
                val raw = arguments[pName]
                    ?: arguments[snake]
                    ?: arguments.entries.firstOrNull {
                        it.key.equals(pName, ignoreCase = true) || it.key.equals(snake, ignoreCase = true)
                    }?.value
                if (raw == null && param.isOptional) return@forEach
                args[param] = toolArgument(param, raw)
            }
            function.callBy(args)?.toString().orEmpty()
        } catch (t: Throwable) {
            "Error: ${t.cause?.message ?: t.message}"
        }
    }

    private companion object {
        /** Everyday words for what a tool does, mapped to the words its schema uses. */
        val SEARCH_SYNONYMS: Map<String, List<String>> = buildMap {
            listOf("reminder", "remind", "later").forEach { put(it, listOf("schedule_task")) }
            listOf("meeting", "appointment", "agenda").forEach { put(it, listOf("calendar", "event")) }
            listOf("direction", "map", "route", "drive", "driving", "gps").forEach { put(it, listOf("navigate_to")) }
            listOf("todo", "checklist", "grocery", "groceries", "memo").forEach { put(it, listOf("note", "list")) }
            listOf("graph", "plot").forEach { put(it, listOf("show_chart")) }
            put("infographic", listOf("show_diagram"))
            listOf("document", "report").forEach { put(it, listOf("pdf")) }
            listOf("link", "website", "site", "article", "page").forEach { put(it, listOf("webpage")) }
            listOf("mail", "gmail").forEach { put(it, listOf("email")) }
        }
    }

    private fun jsonType(classifier: Any?): String = when (classifier) {
        Int::class, Long::class -> "integer"
        Boolean::class -> "boolean"
        Float::class, Double::class -> "number"
        else -> "string"
    }

    private fun camelToSnake(name: String): String =
        name.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").lowercase()
}

/**
 * LFM3's own text format. LiteRT-LM has no tool-call parser for the LFM3-VL bundle, so the app reads
 * `<think>` reasoning and `<tool_call><function=name><parameter=p>value</parameter></function></tool_call>`
 * blocks out of the streamed text itself.
 */
object Lfm3ChatFormat {

    data class ToolCall(val name: String, val arguments: Map<String, String>)

    private val TOOL_CALL = Regex("<tool_call>\\s*(.*?)\\s*</tool_call>", RegexOption.DOT_MATCHES_ALL)
    private val FUNCTION = Regex(
        """<function(?:=|\s+name=)[\"']?([^>\"'\s]+)[\"']?>(.*?)(?:</function>|$)""",
        RegexOption.DOT_MATCHES_ALL
    )
    private val PARAMETER = Regex(
        """<parameter=[\"']?([^>\"'\s]+)[\"']?>(?:\r?\n)?(.*?)(?:\r?\n)?(?:</parameter>|(?=<parameter=|</function>|$))""",
        RegexOption.DOT_MATCHES_ALL
    )
    private val PYTHONIC_BLOCK = Regex(
        """<\|tool_call_start\|>\s*\[?(.*?)\]?\s*(?:<\|tool_call_end\|>|$)""",
        RegexOption.DOT_MATCHES_ALL
    )
    private val PYTHONIC_CALL = Regex("""([a-zA-Z_][a-zA-Z0-9_]*)\((.*?)\)""", RegexOption.DOT_MATCHES_ALL)
    private val PYTHONIC_ARG = Regex(
        """([a-zA-Z_][a-zA-Z0-9_]*)\s*=\s*(?:\"((?:\\.|[^\"])*)\"|'((?:\\.|[^'])*)'|([^,\s)]+))"""
    )

    private fun parseToolCallBody(body: String): ToolCall? {
        FUNCTION.find(body)?.let { fn ->
            val params = PARAMETER.findAll(fn.groupValues[2]).associate {
                it.groupValues[1].trim() to it.groupValues[2].trim()
            }
            return ToolCall(fn.groupValues[1].trim(), params)
        }
        return runCatching {
            val json = Json.parseToJsonElement(body.trim()).jsonObject
            val fnObj = (json["function"] as? JsonObject) ?: json
            val name = fnObj["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@runCatching null
            val rawArgs = fnObj["arguments"]
            val argsObj = when (rawArgs) {
                is JsonObject -> rawArgs
                is JsonPrimitive -> runCatching { Json.parseToJsonElement(rawArgs.content).jsonObject }.getOrNull()
                else -> null
            }.orEmpty()
            ToolCall(
                name,
                argsObj.mapValues { (_, value) -> (value as? JsonPrimitive)?.content ?: value.toString() }
            )
        }.getOrNull()
    }

    /**
     * Extracts tool calls from LFM3's output: supports XML `<tool_call>` blocks (including trailing
     * unclosed `<tool_call>` blocks truncated at end-of-turn), JSON fallback formats, and Liquid AI
     * `<|tool_call_start|>[fn(k="v")]<|tool_call_end|>` calls.
     */
    fun parseToolCalls(raw: String): List<ToolCall> {
        // A call it only considered while reasoning isn't one to run, unless nothing follows the reasoning.
        val text = raw.substringAfter("</think>", "").replace("<|im_end|>", "").ifBlank { raw }
        val completedMatches = TOOL_CALL.findAll(text).toList()
        val parsed = completedMatches.mapNotNull { parseToolCallBody(it.groupValues[1]) }.toMutableList()
        val searchFrom = completedMatches.lastOrNull()?.range?.last?.plus(1) ?: 0
        val trailingOpen = text.indexOf("<tool_call>", startIndex = searchFrom)
        if (trailingOpen >= 0) {
            val tailBody = text.substring(trailingOpen + "<tool_call>".length).replace("<|im_end|>", "").trim()
            parseToolCallBody(tailBody)?.let { parsed.add(it) }
        }
        if (parsed.isNotEmpty()) return parsed

        return PYTHONIC_BLOCK.findAll(text).flatMap { block ->
            PYTHONIC_CALL.findAll(block.groupValues[1]).map { call ->
                val fnName = call.groupValues[1].trim()
                val argsText = call.groupValues[2]
                val args = PYTHONIC_ARG.findAll(argsText).associate { m ->
                    val key = m.groupValues[1].trim()
                    val value = when {
                        m.groupValues[2].isNotEmpty() || argsText.contains("${m.groupValues[1]}=\"\"") ->
                            m.groupValues[2].replace("\\\"", "\"").replace("\\n", "\n")
                        m.groupValues[3].isNotEmpty() ->
                            m.groupValues[3].replace("\\'", "'").replace("\\n", "\n")
                        else -> m.groupValues[4].trim()
                    }
                    key to value
                }
                ToolCall(fnName, args)
            }
        }.toList()
    }

    private val COMPLETED_CALL = Regex(
        "<tool_call>\\s*.*?\\s*</tool_call>|<\\|tool_call_start\\|>\\s*.*?\\s*<\\|tool_call_end\\|>",
        RegexOption.DOT_MATCHES_ALL
    )
    private val PARTIAL_TAGS = listOf(
        "<tool_call>", "<|tool_call_start|>", "<|im_end|>", "<|endoftext|>", "<think>", "</think>"
    )

    private fun firstCallTagIndex(text: String): Int {
        val xml = text.indexOf("<tool_call>")
        val py = text.indexOf("<|tool_call_start|>")
        return when {
            xml >= 0 && py >= 0 -> minOf(xml, py)
            xml >= 0 -> xml
            else -> py
        }
    }

    private fun stripMarkup(input: String): String {
        var text = input.replace("<think></think>", "")
        text = COMPLETED_CALL.replace(text, "")
        val openCall = firstCallTagIndex(text)
        if (openCall >= 0) text = text.substring(0, openCall)
        text = text
            .replace("<|im_end|>", "")
            .replace("<|im_start|>", "")
            .replace("<|endoftext|>", "")
        val lastLt = text.lastIndexOf('<')
        if (lastLt >= 0 && !text.substring(lastLt).contains('>')) {
            val tail = text.substring(lastLt)
            if (PARTIAL_TAGS.any { it.startsWith(tail) }) {
                text = text.substring(0, lastLt)
            }
        }
        return text
    }

    private fun stripPartialCloseThink(input: String): String {
        val lastLt = input.lastIndexOf('<')
        if (lastLt >= 0 && !input.substring(lastLt).contains('>')) {
            val tail = input.substring(lastLt)
            if ("</think>".startsWith(tail)) {
                return input.substring(0, lastLt)
            }
        }
        return input
    }

    /**
     * Splits LFM3's output into [ParsedReasoningOutput.reasoningTrace], [ParsedReasoningOutput.visibleAnswer],
     * and [ParsedReasoningOutput.isStillThinking]. Handles `LFM3.jinja`'s prompt-opened `<think>` mode,
     * explicit `<think>...</think>`, `channels["thought"]`, and mid-stream `<tool_call>` prefixes cleanly.
     */
    internal fun parseStream(
        raw: String,
        channelThought: String = "",
        enableThinking: Boolean = false
    ): ParsedReasoningOutput {
        if (channelThought.isNotEmpty()) {
            val visible = stripMarkup(raw).trim()
            val hasCall = firstCallTagIndex(raw) >= 0
            return ParsedReasoningOutput(
                reasoningTrace = if (enableThinking) channelThought.trim().ifEmpty { null } else null,
                visibleAnswer = visible,
                isStillThinking = enableThinking && visible.isEmpty() && !hasCall && raw.isBlank()
            )
        }

        val closeIdx = raw.indexOf("</think>")
        if (closeIdx >= 0) {
            val beforeClose = raw.substring(0, closeIdx)
            val openIdx = beforeClose.indexOf("<think>")
            val trace = (if (openIdx >= 0) beforeClose.substring(openIdx + "<think>".length) else beforeClose).trim()
            val afterClose = raw.substring(closeIdx + "</think>".length)
            val visible = stripMarkup(afterClose).trim()
            val hasCall = firstCallTagIndex(afterClose) >= 0
            return ParsedReasoningOutput(
                reasoningTrace = if (enableThinking) trace.ifEmpty { null } else null,
                visibleAnswer = visible,
                isStillThinking = enableThinking && visible.isEmpty() && !hasCall && afterClose.isBlank()
            )
        }

        val openIdx = raw.indexOf("<think>")
        if (openIdx >= 0) {
            val prefixVisible = stripMarkup(raw.substring(0, openIdx)).trim()
            val body = raw.substring(openIdx + "<think>".length)
            val callIdx = firstCallTagIndex(body)
            return if (callIdx >= 0) {
                val trace = body.substring(0, callIdx).trim()
                ParsedReasoningOutput(
                    reasoningTrace = if (enableThinking) trace.ifEmpty { null } else null,
                    visibleAnswer = prefixVisible,
                    isStillThinking = false
                )
            } else {
                val traceSoFar = stripPartialCloseThink(body).trim()
                ParsedReasoningOutput(
                    reasoningTrace = if (enableThinking) traceSoFar.ifEmpty { null } else null,
                    visibleAnswer = prefixVisible,
                    isStillThinking = true
                )
            }
        }

        if (enableThinking) {
            val callIdx = firstCallTagIndex(raw)
            return if (callIdx >= 0) {
                val trace = raw.substring(0, callIdx).trim()
                ParsedReasoningOutput(
                    reasoningTrace = trace.ifEmpty { null },
                    visibleAnswer = "",
                    isStillThinking = false
                )
            } else {
                val traceSoFar = stripPartialCloseThink(raw).trim()
                ParsedReasoningOutput(
                    reasoningTrace = traceSoFar.ifEmpty { null },
                    visibleAnswer = "",
                    isStillThinking = true
                )
            }
        }

        return ParsedReasoningOutput(
            reasoningTrace = null,
            visibleAnswer = stripMarkup(raw).trim(),
            isStillThinking = false
        )
    }

    /** What to show of LFM3's raw text: no `<think>` reasoning, no `<tool_call>` markup (also mid-stream). */
    internal fun visibleText(raw: String, enableThinking: Boolean = false): String =
        parseStream(raw, "", enableThinking).visibleAnswer
}
