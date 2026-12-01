package com.dzeck.ailocal.agent

import com.dzeck.ailocal.tools.AgentTool
import com.dzeck.ailocal.tools.ToolContext
import com.dzeck.ailocal.tools.ToolExecutionException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One executed (or rejected) tool call with everything both the model and UI need. */
data class ExecutedToolCall(
    val record: ToolEventRecord,
    /** Content handed back to the model as the tool-result message body. */
    val contentForModel: String,
    val citations: List<com.dzeck.ailocal.search.SearchCitation> = emptyList()
)

/**
 * Validates and dispatches tool calls. Executor boundary rules:
 *  - re-validates everything the parser checked (defense in depth);
 *  - never evaluates generated code or shell commands;
 *  - enforces policy (user approval, network requirements);
 *  - runs each tool on a background dispatcher with a timeout;
 *  - returns honest ERROR/DENIED results that the model can recover from.
 */
class ToolExecutor(
    private val registry: ToolRegistry,
    private val json: Json = Json { ignoreUnknownKeys = false }
) {

    fun createSession(): ToolExecutionSession = ToolExecutionSession()

    class ToolExecutionSession internal constructor() {
        internal val dedupCache = LinkedHashMap<String, String>()
    }

    @Suppress("LongMethod")
    suspend fun execute(
        call: AgentToolCall,
        session: ToolExecutionSession,
        context: ToolContext,
        allowedTools: Map<String, AgentTool>,
        seenCallIds: MutableSet<String>,
        policy: AgentExecutionPolicy,
        onEvent: (AgentEvent) -> Unit
    ): ExecutedToolCall {
        val startedAt = System.currentTimeMillis()

        fun record(
            status: AgentToolResult.Status,
            title: String,
            preview: String?,
            errorCode: String?
        ): ToolEventRecord = ToolEventRecord(
            toolCallId = call.id,
            toolName = call.name,
            status = status.name,
            title = title,
            argumentsJson = call.argumentsJson.take(2_000),
            resultPreview = preview?.take(600),
            errorCode = errorCode,
            durationMs = System.currentTimeMillis() - startedAt,
            timestamp = startedAt
        )

        fun errorBody(code: String, message: String): String = buildJsonObject {
            put("error", code)
            put("message", message)
        }.toString()

        // 1. Non-empty call ID.
        if (call.id.isBlank()) {
            return ExecutedToolCall(
                record(AgentToolResult.Status.ERROR, "Panggilan tool ditolak", null, "INVALID_TOOL_CALL_ID"),
                errorBody("INVALID_TOOL_CALL_ID", "Tool call ID kosong atau tidak valid."),
                emptyList()
            )
        }

        // 2. Unique ID within the request.
        if (!seenCallIds.add(call.id)) {
            return ExecutedToolCall(
                record(AgentToolResult.Status.ERROR, "ID duplikat: ${call.id}", null, "DUPLICATE_TOOL_CALL_ID"),
                errorBody("DUPLICATE_TOOL_CALL_ID", "ID tool call '${call.id}' sudah dipakai dalam permintaan ini."),
                emptyList()
            )
        }

        // 3. Exact-name lookup against the allow-list for this request.
        val tool = allowedTools[call.name]
        if (tool == null) {
            val registered = registry.findExactly(call.name)
            val code = if (registered == null) "UNKNOWN_TOOL" else "TOOL_NOT_AVAILABLE"
            val message = if (registered == null) {
                "Tool '${call.name}' tidak dikenal. Gunakan hanya tool yang terdaftar."
            } else {
                "Tool '${call.name}' tidak tersedia untuk permintaan ini " +
                    "(dinonaktifkan, mode terbatas, sedang offline, atau provider belum dikonfigurasi)."
            }
            onEvent(AgentEvent.ToolCallRejected(call.id, call.name, code, message))
            return ExecutedToolCall(
                record(AgentToolResult.Status.ERROR, "Tool ditolak: ${call.name}", null, code),
                errorBody(code, message),
                emptyList()
            )
        }

        val definition = tool.definition

        // 4. Policy: approval-gated tools are denied by default.
        if (definition.policy.requiresUserApproval && !policy.allowDestructiveTools) {
            val message = "Tool '${call.name}' memerlukan persetujuan pengguna dan tidak dijalankan otomatis."
            onEvent(AgentEvent.ToolCallRejected(call.id, call.name, "TOOL_REQUIRES_APPROVAL", message))
            return ExecutedToolCall(
                record(AgentToolResult.Status.DENIED, "Butuh persetujuan pengguna", null, "TOOL_REQUIRES_APPROVAL"),
                errorBody("TOOL_REQUIRES_APPROVAL", message),
                emptyList()
            )
        }

        // 5. Network-dependent tools while offline.
        if (definition.policy.requiresNetwork && !context.networkMonitor.isOnline.value) {
            val message = "Tool web tidak tersedia: perangkat sedang offline."
            onEvent(AgentEvent.ToolCallRejected(call.id, call.name, "WEB_TOOLS_OFFLINE", message))
            return ExecutedToolCall(
                record(AgentToolResult.Status.ERROR, "Tidak tersedia saat offline", null, "WEB_TOOLS_OFFLINE"),
                errorBody("WEB_TOOLS_OFFLINE", message),
                emptyList()
            )
        }

        // 6. Arguments must parse as a JSON object.
        val arguments: JsonObject = try {
            json.parseToJsonElement(call.argumentsJson) as? JsonObject
                ?: throw IllegalArgumentException("bukan objek")
        } catch (exception: Exception) {
            val message = "Argumen tool bukan objek JSON yang valid."
            onEvent(AgentEvent.ToolCallRejected(call.id, call.name, "INVALID_ARGUMENTS_JSON", message))
            return ExecutedToolCall(
                record(AgentToolResult.Status.ERROR, "Argumen tidak valid", null, "INVALID_ARGUMENTS_JSON"),
                errorBody("INVALID_ARGUMENTS_JSON", message),
                emptyList()
            )
        }

        // 7. Schema validation - strict, no coercion.
        val schemaErrors = JsonSchemaValidator.validate(arguments, definition.parsedSchema)
        if (schemaErrors.isNotEmpty()) {
            val message = "Argumen tidak sesuai skema: ${schemaErrors.take(3).joinToString("; ")}"
            onEvent(AgentEvent.ToolCallRejected(call.id, call.name, "SCHEMA_VALIDATION_FAILED", message))
            return ExecutedToolCall(
                record(AgentToolResult.Status.ERROR, "Argumen ditolak skema", null, "SCHEMA_VALIDATION_FAILED"),
                errorBody("SCHEMA_VALIDATION_FAILED", message),
                emptyList()
            )
        }

        // 8. Bounded dedup of read-only lookups.
        val dedupKey = "${call.name}\u0000${call.argumentsJson}"
        if (policy.dedupReadOnlyLookups && definition.policy.readOnly) {
            session.dedupCache[dedupKey]?.let { cached ->
                return ExecutedToolCall(
                    record(AgentToolResult.Status.SUCCESS, "Duplikat panggilan (hasil digunakan ulang)", "Hasil sama dengan panggilan sebelumnya.", null),
                    cached,
                    emptyList()
                )
            }
        }

        // 9. Execute sequentially on a background dispatcher with a timeout.
        onEvent(AgentEvent.ToolExecutionStarted(call.id, call.name, definition.runningTitle))
        val output = try {
            withContext(Dispatchers.IO) {
                withTimeout(policy.perToolTimeoutMs) {
                    tool.execute(arguments, context)
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            val message = "Tool '${call.name}' melebihi batas waktu ${policy.perToolTimeoutMs / 1000} detik."
            return ExecutedToolCall(
                record(AgentToolResult.Status.ERROR, "Waktu habis", null, "TOOL_TIMEOUT"),
                errorBody("TOOL_TIMEOUT", message),
                emptyList()
            )
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (toolException: ToolExecutionException) {
            return ExecutedToolCall(
                record(AgentToolResult.Status.ERROR, "Gagal: ${definition.uiLabel}", toolException.message?.take(200), toolException.errorCode),
                errorBody(toolException.errorCode, toolException.message ?: "Tool gagal dijalankan."),
                emptyList()
            )
        } catch (exception: Exception) {
            return ExecutedToolCall(
                record(AgentToolResult.Status.ERROR, "Gagal: ${definition.uiLabel}", null, "INTERNAL_TOOL_ERROR"),
                errorBody("INTERNAL_TOOL_ERROR", "Tool gagal dijalankan (kesalahan internal)."),
                emptyList()
            )
        }

        var content = output.contentForModel
        if (content.length > policy.maxToolResultChars) {
            content = content.take(policy.maxToolResultChars) +
                "\n[Hasil dipotong karena batas panjang ${policy.maxToolResultChars} karakter]"
        }
        if (policy.dedupReadOnlyLookups && definition.policy.readOnly) {
            session.dedupCache[dedupKey] = content
            if (session.dedupCache.size > policy.maxDedupEntries) {
                session.dedupCache.remove(session.dedupCache.keys.first())
            }
        }
        val successRecord = record(
            AgentToolResult.Status.SUCCESS,
            output.uiSummary ?: "Selesai",
            content.take(300),
            null
        )
        return ExecutedToolCall(successRecord, content, output.citations)
    }
}
