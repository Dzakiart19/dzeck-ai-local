package com.dzeck.ailocal.agent

/**
 * Runtime budget for one agent turn. The iteration budget defaults to 8
 * (configurable 2..16 in Settings); wall-clock and per-tool timeouts bound
 * runaway work. At exhaustion the agent returns an honest partial answer -
 * it never claims completion.
 */
data class AgentExecutionPolicy(
    val maxIterations: Int = 8,
    val wallClockBudgetMs: Long = 180_000L,
    val perToolTimeoutMs: Long = 25_000L,
    val maxToolResultChars: Int = 12_000,
    /** Bounded per-request deduplication of read-only lookups. */
    val dedupReadOnlyLookups: Boolean = true,
    val maxDedupEntries: Int = 16,
    /** Destructive tools (delete_memory) require approval; off by default. */
    val allowDestructiveTools: Boolean = false,
    /** Sequential execution by default; parallel stays opt-in. */
    val parallelToolCalls: Boolean = false
) {
    init {
        require(maxIterations in 2..16) { "maxIterations must be within 2..16" }
        require(perToolTimeoutMs > 0) { "perToolTimeoutMs must be positive" }
    }
}
