package com.dzeck.ailocal.agent

import com.dzeck.ailocal.inference.FinishReason
import kotlinx.serialization.Serializable

/**
 * Persisted, UI-safe record of one tool execution. Contains no secrets and
 * only bounded previews of results.
 */
@Serializable
data class ToolEventRecord(
    val toolCallId: String,
    val toolName: String,
    /** SUCCESS | ERROR | DENIED | CANCELLED. */
    val status: String,
    /** Real execution title, e.g. "Mencari di web..." -> "5 sumber ditemukan". */
    val title: String,
    val argumentsJson: String,
    val resultPreview: String? = null,
    val errorCode: String? = null,
    val durationMs: Long? = null,
    val timestamp: Long = 0L
)

/** Lifecycle events emitted by [AgentOrchestrator]; the UI renders these. */
sealed class AgentEvent {
    data class TurnStarted(val turnId: String) : AgentEvent()

    data class ModelRequestStarted(val iteration: Int) : AgentEvent()

    /** Streamed visible text. */
    data class TokenDelta(val text: String) : AgentEvent()

    data class ModelResponse(val iteration: Int, val finishReason: FinishReason) : AgentEvent()

    /** A call was rejected during validation (unknown tool, bad args, policy). */
    data class ToolCallRejected(
        val toolCallId: String,
        val toolName: String,
        val errorCode: String,
        val message: String
    ) : AgentEvent()

    data class ToolExecutionStarted(
        val toolCallId: String,
        val toolName: String,
        val title: String
    ) : AgentEvent()

    data class ToolExecutionFinished(val record: ToolEventRecord) : AgentEvent()

    data class BudgetExhausted(val reason: String, val iterationsUsed: Int) : AgentEvent()

    data class TurnCancelled(val iterationsUsed: Int) : AgentEvent()

    data class TurnCompleted(val status: TurnStatus, val iterationsUsed: Int) : AgentEvent()
}
