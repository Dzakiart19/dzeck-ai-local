package com.dzeck.ailocal.tools.web

import com.dzeck.ailocal.agent.ToolDefinition
import com.dzeck.ailocal.agent.ToolPolicy
import com.dzeck.ailocal.search.ResolvedSearchProvider
import com.dzeck.ailocal.search.SearchProviderException
import com.dzeck.ailocal.tools.AgentTool
import com.dzeck.ailocal.tools.ToolContext
import com.dzeck.ailocal.tools.ToolExecutionException
import com.dzeck.ailocal.tools.ToolOutput
import kotlinx.serialization.json.jsonPrimitive

/**
 * web_search: real-time web search through the configured provider
 * (Tavily by default, Brave as alternative). Fails honestly when offline,
 * unconfigured, rate-limited or on any provider error - never fabricates
 * results.
 */
class WebSearchTool : AgentTool {

    override val definition = ToolDefinition(
        name = "web_search",
        description =
            "Search the web for current information using the configured search provider. " +
                "Returns numbered results with title, URL and snippet.",
        parametersJsonSchema = """
            {
              "type": "object",
              "properties": {
                "query": {
                  "type": "string",
                  "description": "Search query text",
                  "minLength": 1,
                  "maxLength": 400
                },
                "max_results": {
                  "type": "integer",
                  "description": "Maximum number of results (1-10)",
                  "minimum": 1,
                  "maximum": 10
                }
              },
              "required": ["query"],
              "additionalProperties": false
            }
        """.trimIndent(),
        policy = ToolPolicy(
            readOnly = true,
            requiresNetwork = true,
            requiresSearchProvider = true,
            outputIsUntrustedContent = true
        ),
        category = ToolDefinition.CATEGORY_WEB,
        uiLabel = "Pencarian Web",
        runningTitle = "Mencari di web..."
    )

    override suspend fun execute(arguments: kotlinx.serialization.json.JsonObject, context: ToolContext): ToolOutput {
        if (!context.networkMonitor.isOnline.value) {
            throw ToolExecutionException(
                "WEB_TOOLS_OFFLINE",
                "Pencarian web tidak tersedia: perangkat sedang offline."
            )
        }
        val query = arguments["query"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (query.isEmpty()) {
            throw ToolExecutionException("EMPTY_QUERY", "Query pencarian kosong.")
        }
        val maxResults = arguments["max_results"]?.jsonPrimitive?.content?.toIntOrNull() ?: 5

        val resolved = context.searchManager.resolve()
        val available = resolved as? ResolvedSearchProvider.Available
            ?: throw ToolExecutionException(
                "SEARCH_PROVIDER_NOT_CONFIGURED",
                "Pencarian web belum dikonfigurasi: ${(resolved as ResolvedSearchProvider.NotConfigured).reason}. " +
                    "Minta pengguna mengatur API key di Pengaturan."
            )

        val searchResult = try {
            available.provider.search(available.config, query, maxResults)
        } catch (providerException: SearchProviderException) {
            throw ToolExecutionException(
                providerException.code,
                "Pencarian web gagal: ${providerException.message}"
            )
        }

        if (searchResult.results.isEmpty()) {
            return ToolOutput(
                contentForModel = "Pencarian untuk \"$query\" tidak menghasilkan apa pun.",
                uiSummary = "Tidak ada hasil"
            )
        }

        val body = StringBuilder()
        body.append("Hasil pencarian web untuk \"$query\" (${searchResult.provider}, ")
            .append(searchResult.results.size).append(" hasil):\n\n")
        searchResult.results.forEachIndexed { index, citation ->
            body.append('[').append(index + 1).append("] ").append(citation.title).append('\n')
            body.append("URL: ").append(citation.url).append('\n')
            if (citation.publishedAt != null) {
                body.append("Tanggal: ").append(citation.publishedAt).append('\n')
            }
            body.append("Cuplikan: ").append(citation.snippet).append("\n\n")
        }
        body.append("Gunakan penanda [n] saat mengutip sumber di atas dalam jawaban.")

        return ToolOutput(
            contentForModel = body.toString(),
            uiSummary = "${searchResult.results.size} sumber ditemukan (${searchResult.provider})",
            citations = searchResult.results
        )
    }
}
