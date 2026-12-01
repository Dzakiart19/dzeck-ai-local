package com.dzeck.ailocal.search

import kotlinx.serialization.Serializable

/**
 * A single citable web source. Citations always originate from real provider
 * or reader responses; the app never fabricates them.
 */
@Serializable
data class SearchCitation(
    val title: String,
    val url: String,
    val domain: String,
    val snippet: String,
    val publishedAt: String? = null
)

/** Result set returned by a search provider. */
data class SearchResult(
    val query: String,
    val provider: String,
    val results: List<SearchCitation>,
    val answer: String? = null
)

enum class SearchProviderKind(val id: String, val displayName: String) {
    TAVILY("tavily", "Tavily"),
    BRAVE("brave", "Brave Search");

    companion object {
        fun fromId(id: String?): SearchProviderKind =
            entries.firstOrNull { it.id == id } ?: TAVILY
    }
}

/** User-owned search configuration. The API key is never hardcoded. */
data class WebSearchConfig(
    val provider: SearchProviderKind = SearchProviderKind.TAVILY,
    val apiKey: String = "",
    val timeoutMs: Long = 15_000L,
    val maxResults: Int = 5
)
