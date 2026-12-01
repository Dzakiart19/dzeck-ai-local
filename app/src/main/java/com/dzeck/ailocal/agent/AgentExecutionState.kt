package com.dzeck.ailocal.agent

import com.dzeck.ailocal.search.SearchCitation

/**
 * Usage modes. CHAT sends no tool schemas and runs no tools; SEARCH limits
 * the agent to web tools; AGENT exposes every enabled and available tool.
 */
enum class AppMode(val displayName: String, val description: String) {
    CHAT("Chat", "Percakapan lokal tanpa internet"),
    SEARCH("Search", "Web tools untuk info terkini"),
    AGENT("Agent", "Multi-step dengan semua tools");

    fun allowsTool(toolName: String): Boolean = when (this) {
        CHAT -> false
        SEARCH -> toolName in SEARCH_TOOLS
        AGENT -> true
    }

    companion object {
        val SEARCH_TOOLS = setOf("web_search", "open_url", "read_webpage")

        fun fromName(raw: String?): AppMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CHAT
    }
}

/** High-level phase of the running agent, mirrored by the UI. */
enum class AgentPhase { IDLE, MODEL_THINKING, TOOL_EXECUTING }

/** Terminal status of one agent turn. */
enum class TurnStatus { COMPLETED, CANCELLED, FAILED, BUDGET_EXHAUSTED }

/** Observable state for the chat UI. */
data class AgentExecutionState(
    val running: Boolean = false,
    val phase: AgentPhase = AgentPhase.IDLE,
    val iteration: Int = 0,
    val maxIterations: Int = 8,
    val activeToolName: String? = null
)

/** Final outcome of one agent turn. */
data class TurnResult(
    val status: TurnStatus,
    val finalText: String,
    val toolEvents: List<ToolEventRecord> = emptyList(),
    val citations: List<SearchCitation> = emptyList(),
    val iterationsUsed: Int = 0,
    /** Honest terminal note (cancelled, budget exhausted, failure reason). */
    val note: String? = null
)
