package com.dzeck.ailocal.search

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Default search provider. Calls POST https://api.tavily.com/search with a
 * Bearer API key configured by the user in Settings.
 */
class TavilySearchProvider(
    private val client: OkHttpClient
) : WebSearchProvider {

    override val kind: SearchProviderKind = SearchProviderKind.TAVILY

    override suspend fun search(
        config: WebSearchConfig,
        query: String,
        maxResults: Int
    ): SearchResult {
        val limit = maxResults.coerceIn(1, 10)
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("query", query)
            put("max_results", limit)
            put("search_depth", "basic")
            put("include_answer", false)
        }
        val request = Request.Builder()
            .url(ENDPOINT)
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val root = SearchHttp.executeJson(client, request)
        val resultsArray = root["results"] as? JsonArray ?: JsonArray(emptyList())
        val citations = resultsArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val url = obj["url"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val title = obj["title"]?.jsonPrimitive?.content ?: url
            val snippet = obj["content"]?.jsonPrimitive?.content ?: ""
            val publishedAt = obj["published_date"]?.jsonPrimitive?.content
                ?.takeIf { it.isNotBlank() }
            SearchCitation(
                title = title,
                url = url,
                domain = url.toHttpUrlOrNull()?.host ?: "",
                snippet = snippet.trim().take(500),
                publishedAt = publishedAt
            )
        }
        return SearchResult(
            query = query,
            provider = kind.displayName,
            results = citations
        )
    }

    companion object {
        const val ENDPOINT = "https://api.tavily.com/search"
    }
}
