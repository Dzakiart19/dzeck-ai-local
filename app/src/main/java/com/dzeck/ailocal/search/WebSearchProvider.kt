package com.dzeck.ailocal.search

import com.dzeck.ailocal.data.prefs.SecureApiKeyStore
import com.dzeck.ailocal.data.prefs.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Raised for any honest search failure (bad key, rate limit, network). */
class SearchProviderException(
    message: String,
    val code: String = "SEARCH_ERROR",
    cause: Throwable? = null
) : Exception(message, cause)

interface WebSearchProvider {
    val kind: SearchProviderKind

    /**
     * Executes a web search. Throws [SearchProviderException] on failure;
     * never returns fabricated results.
     */
    suspend fun search(config: WebSearchConfig, query: String, maxResults: Int): SearchResult
}

/** Outcome of resolving the currently configured provider + key. */
sealed class ResolvedSearchProvider {
    data class Available(
        val provider: WebSearchProvider,
        val config: WebSearchConfig
    ) : ResolvedSearchProvider()

    data class NotConfigured(
        val kind: SearchProviderKind,
        val reason: String
    ) : ResolvedSearchProvider()
}

/**
 * Chooses the user-configured provider and validates that an API key exists.
 * Reads settings + encrypted key store at call time so changes apply
 * immediately.
 */
class WebSearchProviderManager(
    private val settingsRepository: SettingsRepository,
    private val keyStore: SecureApiKeyStore,
    private val client: OkHttpClient
) {
    private val tavilyProvider = TavilySearchProvider(client)
    private val braveProvider = BraveSearchProvider(client)

    suspend fun resolve(): ResolvedSearchProvider {
        val settings = settingsRepository.settings.first()
        val kind = SearchProviderKind.fromId(settings.searchProvider)
        val apiKey = when (kind) {
            SearchProviderKind.TAVILY -> keyStore.tavilyKey
            SearchProviderKind.BRAVE -> keyStore.braveKey
        }.trim()
        if (apiKey.isEmpty()) {
            return ResolvedSearchProvider.NotConfigured(
                kind = kind,
                reason = "API key ${kind.displayName} belum diatur di Pengaturan"
            )
        }
        val config = WebSearchConfig(
            provider = kind,
            apiKey = apiKey,
            timeoutMs = 15_000L,
            maxResults = 5
        )
        val provider = when (kind) {
            SearchProviderKind.TAVILY -> tavilyProvider
            SearchProviderKind.BRAVE -> braveProvider
        }
        return ResolvedSearchProvider.Available(provider, config)
    }
}

/** Shared HTTP helper for providers: error mapping, 429 backoff, JSON parsing. */
internal object SearchHttp {

    private val json = Json { ignoreUnknownKeys = true }
    private val BACKOFF_DELAYS_MS = longArrayOf(1_500L, 4_000L)

    /**
     * Executes [request]. Retries rate-limited (429) and 5xx responses with a
     * bounded exponential backoff. Returns the parsed JSON object or throws
     * [SearchProviderException] with a stable error code.
     */
    suspend fun executeJson(client: OkHttpClient, request: Request): JsonObject =
        withContext(Dispatchers.IO) {
            var attempt = 0
            var lastRetryable: SearchProviderException? = null
            var parsed: JsonObject? = null

            while (parsed == null && attempt <= BACKOFF_DELAYS_MS.size) {
                if (attempt > 0) delay(BACKOFF_DELAYS_MS[attempt - 1])
                attempt++
                parsed = try {
                    client.newCall(request).execute().use { response ->
                        when {
                            response.code == 429 -> {
                                lastRetryable = SearchProviderException(
                                    "Batas laju penyedia pencarian tercapai (HTTP 429)",
                                    "RATE_LIMITED"
                                )
                                null
                            }

                            response.code == 401 || response.code == 403 -> throw SearchProviderException(
                                "API key tidak valid atau tidak diizinkan (HTTP ${response.code})",
                                "INVALID_API_KEY"
                            )

                            response.code in 500..599 -> {
                                lastRetryable = SearchProviderException(
                                    "Penyedia pencarian mengalami gangguan (HTTP ${response.code})",
                                    "PROVIDER_SERVER_ERROR"
                                )
                                null
                            }

                            response.isSuccessful -> {
                                val body = response.body?.string()
                                if (body.isNullOrBlank()) {
                                    throw SearchProviderException(
                                        "Respons penyedia pencarian kosong",
                                        "EMPTY_RESPONSE"
                                    )
                                }
                                val element = try {
                                    json.parseToJsonElement(body)
                                } catch (serializationException: Exception) {
                                    throw SearchProviderException(
                                        "Format respons penyedia tidak valid",
                                        "INVALID_RESPONSE"
                                    )
                                }
                                element as? JsonObject ?: throw SearchProviderException(
                                    "Format respons penyedia tidak valid (bukan objek)",
                                    "INVALID_RESPONSE"
                                )
                            }

                            else -> throw SearchProviderException(
                                "Permintaan pencarian gagal (HTTP ${response.code})",
                                "HTTP_ERROR"
                            )
                        }
                    }
                } catch (ioException: IOException) {
                    throw SearchProviderException(
                        "Gagal menghubungi penyedia pencarian: ${ioException.message ?: "kesalahan jaringan"}",
                        "NETWORK_ERROR",
                        ioException
                    )
                }
            }

            parsed ?: throw (lastRetryable ?: SearchProviderException(
                "Pencarian gagal setelah beberapa percobaan",
                "SEARCH_ERROR"
            ))
        }
}
