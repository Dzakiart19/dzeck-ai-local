package com.dzeck.ailocal.agent

import com.dzeck.ailocal.data.db.AgentTraceDao
import com.dzeck.ailocal.data.db.AgentTraceEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Records truthful agent lifecycle events for transparency and debugging.
 *
 * Hard rules:
 *  - no API keys, authorization headers, raw arguments or full documents;
 *  - summaries are bounded and sanitized;
 *  - a retention policy keeps the table small.
 */
class AgentTraceRepository(
    private val dao: AgentTraceDao,
    private val scope: CoroutineScope
) {

    fun trace(
        conversationId: Long?,
        turnId: String,
        eventType: String,
        toolName: String? = null,
        toolCallId: String? = null,
        status: String? = null,
        summary: String = "",
        durationMs: Long? = null
    ) {
        val sanitized = sanitize(summary)
        val entity = AgentTraceEntity(
            conversationId = conversationId,
            turnId = turnId,
            eventType = eventType,
            toolName = toolName,
            toolCallId = toolCallId,
            status = status,
            summary = sanitized,
            durationMs = durationMs,
            timestamp = System.currentTimeMillis()
        )
        scope.launch {
            runCatching {
                dao.insert(entity)
                dao.trim(MAX_TRACES)
            }
        }
    }

    /**
     * Bounds and cleans a summary: truncates and redacts key-shaped tokens
     * (Tavily / Brave key prefixes) as defense in depth - keys should never
     * reach this layer in the first place.
     */
    fun sanitize(text: String): String {
        var cleaned = text.take(MAX_SUMMARY_CHARS)
        cleaned = KEY_LIKE_REGEX.replace(cleaned, "[redacted]")
        return cleaned.replace('\n', ' ').trim()
    }

    companion object {
        private const val MAX_TRACES = 500
        private const val MAX_SUMMARY_CHARS = 300
        private val KEY_LIKE_REGEX =
            Regex("(tvly-|BSA)[A-Za-z0-9_\\-]{8,}")
    }
}
