package com.dzeck.ailocal.tools

import android.content.Context
import com.dzeck.ailocal.agent.ToolDefinition
import com.dzeck.ailocal.data.db.MemoryDao
import com.dzeck.ailocal.search.SearchCitation
import com.dzeck.ailocal.search.WebSearchProviderManager
import com.dzeck.ailocal.tools.file.SafDocumentStore
import com.dzeck.ailocal.tools.web.WebReader
import com.dzeck.ailocal.util.NetworkMonitor
import kotlinx.serialization.json.JsonObject

/** Thrown by tools for honest, model-readable failures. */
class ToolExecutionException(
    val errorCode: String,
    message: String
) : Exception(message)

/** Output of a successful tool execution. */
data class ToolOutput(
    /** Body of the tool-result message returned to the model. */
    val contentForModel: String,
    /** Short honest summary for the UI card, e.g. "5 sumber ditemukan". */
    val uiSummary: String? = null,
    /** Citations collected during execution (web tools). */
    val citations: List<SearchCitation> = emptyList()
)

/**
 * Contract every registered tool implements. Arguments arrive pre-validated
 * against the tool's JSON Schema; implementations must still be defensive.
 * Tools never receive secrets and never execute generated code.
 */
interface AgentTool {
    val definition: ToolDefinition

    suspend fun execute(arguments: JsonObject, context: ToolContext): ToolOutput
}

/**
 * Application services handed to tools at execution time. Constructed once
 * in AppContainer.
 */
class ToolContext(
    val appContext: Context,
    val webReader: WebReader,
    val searchManager: WebSearchProviderManager,
    val networkMonitor: NetworkMonitor,
    val memoryDao: MemoryDao,
    val documentStore: SafDocumentStore
)
