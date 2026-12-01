package com.dzeck.ailocal.data.db

import com.dzeck.ailocal.agent.ToolEventRecord
import com.dzeck.ailocal.search.SearchCitation
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * kotlinx-serialization converters for the JSON columns of [MessageEntity].
 * Decoding failures fall back to empty lists so a corrupted blob can never
 * crash the chat UI.
 */
object DbJson {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeToolEvents(events: List<ToolEventRecord>): String =
        json.encodeToString(events)

    fun decodeToolEvents(raw: String?): List<ToolEventRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<ToolEventRecord>>(raw) }
            .getOrDefault(emptyList())
    }

    fun encodeCitations(citations: List<SearchCitation>): String =
        json.encodeToString(citations)

    fun decodeCitations(raw: String?): List<SearchCitation> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<SearchCitation>>(raw) }
            .getOrDefault(emptyList())
    }
}
