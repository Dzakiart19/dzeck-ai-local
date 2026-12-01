package com.dzeck.ailocal.search

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Alternative search provider. Calls
 * GET https://api.search.brave.com/res/v1/web/search with the
 * X-Subscription-Token header configured by the user in Settings.
 */
class BraveSearchProvider(
    private val client: OkHttpClient
) : WebSearchProvider {

    override val kind: SearchProviderKind = SearchProviderKind.BRAVE

    override suspend fun search(
        config: WebSearchConfig,
        query: String,
        maxResults: Int
    ): SearchResult {
        val limit = maxResults.coerceIn(1, 10)
        val url = okhttp3.HttpUrl.Builder()
            .scheme("https")
            .host("api.search.brave.com")
            .addPathSegment("res")
            .addPathSegment("v1")
            .addPathSegment("web")
            .addPathSegment("search")
            .addQueryParameter("q", query)
            .addQueryParameter("count", limit.toString())
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Accept-Encoding", "gzip")
            .header("X-Subscription-Token", config.apiKey.trim())
            .get()
            .build()

        val root = SearchHttp.executeJson(client, request)
        val web = root["web"] as? JsonObject
        val resultsArray = web?.get("results") as? JsonArray ?: JsonArray(emptyList())
        val citations = resultsArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val urlText = obj["url"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val title = obj["title"]?.jsonPrimitive?.content ?: urlText
            val snippet = obj["description"]?.jsonPrimitive?.content
                ?: obj["text"]?.jsonPrimitive?.content ?: ""
            val publishedAt = obj["date"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            SearchCitation(
                title = title,
                url = urlText,
                domain = urlText.toHttpUrlOrNull()?.host ?: "",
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
}
