package com.dzeck.ailocal.agent

/**
 * Provider-independent internal tool-call contract (Nanobot-style, addendum B).
 * Adapted from verified llama.cpp structured output only; never inferred from
 * assistant prose.
 */
data class AgentToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String
)

/**
 * Result of one tool call as returned to the model and the UI.
 * Failures are reported honestly - never disguised as success.
 */
data class AgentToolResult(
    val toolCallId: String,
    val name: String,
    val status: Status,
    val content: String,
    val errorCode: String? = null
) {
    enum class Status { SUCCESS, ERROR, DENIED, CANCELLED }
}
