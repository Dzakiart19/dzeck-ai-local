package com.dzeck.ailocal.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Execution policy metadata for a tool. */
data class ToolPolicy(
    /** Read-only tools may run automatically and are deduplicated per request. */
    val readOnly: Boolean = true,
    /** The tool mutates local state (memory writes). */
    val hasSideEffects: Boolean = false,
    /** Requires explicit user approval; denied automatically by default. */
    val requiresUserApproval: Boolean = false,
    /** Requires internet connectivity. */
    val requiresNetwork: Boolean = false,
    /** Requires a configured search provider (API key present). */
    val requiresSearchProvider: Boolean = false,
    /** Safe to run concurrently with others (parallel execution is off anyway). */
    val concurrencySafe: Boolean = true,
    /** Output contains untrusted external content (web pages, documents). */
    val outputIsUntrustedContent: Boolean = false
)

/**
 * Structured tool contract: name, description, JSON Schema parameters and
 * policy. This is exactly what gets rendered into the model request.
 */
data class ToolDefinition(
    val name: String,
    val description: String,
    val parametersJsonSchema: String,
    val policy: ToolPolicy = ToolPolicy(),
    /** UI metadata. */
    val category: String = CATEGORY_UTILITY,
    val uiLabel: String = name,
    /** Title shown on the execution card while running, e.g. "Mencari di web...". */
    val runningTitle: String = "Menjalankan tool..."
) {
    val parsedSchema: JsonObject by lazy {
        runCatching {
            Json.parseToJsonElement(parametersJsonSchema) as JsonObject
        }.getOrDefault(JsonObject(emptyMap()))
    }

    companion object {
        const val CATEGORY_WEB = "web"
        const val CATEGORY_UTILITY = "utility"
        const val CATEGORY_MEMORY = "memory"
        const val CATEGORY_FILE = "file"
    }
}
