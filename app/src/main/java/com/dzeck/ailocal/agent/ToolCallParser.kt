package com.dzeck.ailocal.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

/**
 * Converts ONLY verified structured tool-call output into typed internal
 * [AgentToolCall]s. Model-specific parsing lives here and in the native
 * adapter - never inside the tools themselves.
 *
 * Accepted sources:
 *  1. The native contract: a JSON array of
 *     [{"id":"...","name":"...","arguments":{...}}].
 *  2. Streamed Hermes-style tool-call markup, filtered out of the visible
 *     text by [StreamFilter].
 *
 * A strict single-JSON-envelope text fallback ([parseStrictEnvelope]) is
 * implemented but OFF by default; it must be enabled explicitly per model
 * (capability toolFormat = "json-fallback") and only accepts a schema-shaped
 * envelope, never free-form prose.
 */
class ToolCallParser(
    private val json: Json = Json { ignoreUnknownKeys = false }
) {

    /**
     * Parses the native structured contract. All-or-nothing: if any entry is
     * malformed (blank id/name, non-object arguments) or ids repeat, the
     * whole batch is discarded and the output is treated as plain text.
     */
    fun parseStructuredToolCalls(rawJson: String?): List<AgentToolCall> {
        if (rawJson.isNullOrBlank()) return emptyList()
        val element = try {
            json.parseToJsonElement(rawJson)
        } catch (exception: Exception) {
            return emptyList()
        }
        val array = element as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        if (array.isEmpty()) return emptyList()

        val calls = mutableListOf<AgentToolCall>()
        for (entry in array) {
            val obj = entry as? JsonObject ?: return emptyList()
            val id = obj["id"]?.jsonPrimitiveSafe()?.trim()
            val name = obj["name"]?.jsonPrimitiveSafe()?.trim()
            if (id.isNullOrEmpty() || name.isNullOrEmpty()) return emptyList()
            val arguments = obj["arguments"] ?: return emptyList()
            val argumentsObject = when (arguments) {
                is JsonObject -> arguments
                is JsonPrimitive -> try {
                    json.parseToJsonElement(arguments.content).jsonObject
                } catch (exception: Exception) {
                    return emptyList()
                }

                else -> return emptyList()
            }
            calls += AgentToolCall(id = id, name = name, argumentsJson = argumentsObject.toString())
        }
        if (calls.map { it.id }.distinct().size != calls.size) return emptyList()
        return calls
    }

    /**
     * Optional strict text fallback. Accepts a single JSON envelope such as
     * {"tool":"web_search","arguments":{"query":"..."}} only when the whole
     * text is that object. Returns null otherwise - the text then stays a
     * normal answer and no tool runs.
     */
    fun parseStrictEnvelope(text: String): AgentToolCall? {
        val trimmed = text.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val obj = try {
            json.parseToJsonElement(trimmed).jsonObject
        } catch (exception: Exception) {
            return null
        }
        val name = obj["tool"]?.jsonPrimitiveSafe()
            ?: obj["name"]?.jsonPrimitiveSafe()
            ?: return null
        if (name.isBlank()) return null
        val arguments = obj["arguments"] as? JsonObject ?: return null
        val id = obj["id"]?.jsonPrimitiveSafe()?.takeIf { it.isNotBlank() }
            ?: "fallback-${UUID.randomUUID().toString().take(8)}"
        return AgentToolCall(id = id, name = name.trim(), argumentsJson = arguments.toString())
    }

    private fun kotlinx.serialization.json.JsonElement.jsonPrimitiveSafe(): String? = try {
        jsonPrimitive.content
    } catch (exception: Exception) {
        null
    }

    /**
     * Filters streamed tool-call markup out of the visible text and collects
     * the calls it encloses. Only complete envelopes become calls; anything
     * incomplete is dropped (never guessed into arguments).
     */
    class StreamFilter {

        private val pending = StringBuilder()
        private val swallowBuffer = StringBuilder()
        private val completed = mutableListOf<AgentToolCall>()
        private var swallowing = false

        /** Returns the visible portion of [fragment]; null when fully swallowed. */
        fun process(fragment: String): String? {
            if (swallowing) {
                swallowBuffer.append(fragment)
                processSwallowBuffer()
                return null
            }
            pending.append(fragment)
            return emitVisible()
        }

        /** Flushes trailing text once generation ends. */
        fun drain(): String? {
            if (swallowing) {
                processSwallowBuffer()
                if (swallowing) return null
            }
            if (pending.isEmpty()) return null
            val text = pending.toString()
            pending.clear()
            return text
        }

        fun extractedCalls(): List<AgentToolCall> = completed.toList()

        private fun emitVisible(): String? {
            if (pending.isEmpty()) return null
            val text = pending.toString()
            var searchFrom = 0
            while (true) {
                val tagStart = text.indexOf(TAG_OPEN[0], searchFrom)
                if (tagStart < 0) {
                    // No '<' that could start a tag: everything is visible.
                    pending.clear()
                    return text
                }
                val tail = text.substring(tagStart)
                if (tail.startsWith(TAG_OPEN)) {
                    // A complete opening tag: emit the head, swallow the rest.
                    val head = text.substring(0, tagStart)
                    pending.clear()
                    enterSwallow()
                    swallowBuffer.append(tail)
                    processSwallowBuffer()
                    return head.ifEmpty { null }
                }
                if (TAG_OPEN.startsWith(tail)) {
                    // Partial tag prefix at the end: hold it back.
                    val head = text.substring(0, tagStart)
                    pending.clear()
                    pending.append(tail)
                    return head.ifEmpty { null }
                }
                searchFrom = tagStart + 1
            }
        }

        private fun enterSwallow() {
            swallowing = true
            swallowBuffer.clear()
        }

        private fun processSwallowBuffer() {
            var closeIndex = swallowBuffer.indexOf(TAG_CLOSE)
            while (closeIndex >= 0) {
                val inner = swallowBuffer.substring(TAG_OPEN.length, closeIndex)
                parseInnerCall(inner)?.let { completed += it }
                swallowBuffer.delete(0, closeIndex + TAG_CLOSE.length)
                if (swallowBuffer.startsWith(TAG_OPEN)) {
                    closeIndex = swallowBuffer.indexOf(TAG_CLOSE)
                } else {
                    swallowing = false
                    val trailing = swallowBuffer.toString()
                    swallowBuffer.clear()
                    if (trailing.isNotEmpty()) pending.append(trailing)
                    return
                }
            }
        }

        private fun parseInnerCall(inner: String): AgentToolCall? {
            val obj = try {
                Json.parseToJsonElement(inner).jsonObject
            } catch (exception: Exception) {
                return null
            }
            val name = obj["name"]?.jsonPrimitiveContent()
                ?: obj["tool"]?.jsonPrimitiveContent()
                ?: (obj["function"] as? JsonObject)?.get("name")?.jsonPrimitiveContent()
                ?: return null
            if (name.isBlank()) return null
            val rawArguments = obj["arguments"]
                ?: obj["parameters"]
                ?: (obj["function"] as? JsonObject)?.get("arguments")
                ?: return null
            val argumentsObject = when (rawArguments) {
                is JsonObject -> rawArguments
                is JsonPrimitive -> try {
                    Json.parseToJsonElement(rawArguments.content).jsonObject
                } catch (exception: Exception) {
                    return null
                }

                else -> return null
            }
            val id = obj["id"]?.jsonPrimitiveContent()?.takeIf { it.isNotBlank() }
                ?: "stream-${UUID.randomUUID().toString().take(8)}"
            return AgentToolCall(id = id, name = name.trim(), argumentsJson = argumentsObject.toString())
        }

        private fun kotlinx.serialization.json.JsonElement.jsonPrimitiveContent(): String? = try {
            jsonPrimitive.content
        } catch (exception: Exception) {
            null
        }

        companion object {
            // Built by concatenation so the literal protocol tag never
            // appears verbatim in source files.
            private val TAG_OPEN = "<" + "tool" + "_call" + ">"
            private val TAG_CLOSE = "<" + "/" + "tool" + "_call" + ">"
        }
    }

    fun createStreamFilter(): StreamFilter = StreamFilter()
}
