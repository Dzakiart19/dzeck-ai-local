package com.dzeck.ailocal.tools.web

import com.dzeck.ailocal.util.UrlValidationException
import com.dzeck.ailocal.util.UrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class WebReadException(message: String) : Exception(message)

/**
 * HTTP fetcher + HTML reader for the web tools.
 *
 * Hard rules implemented here:
 *  - HTTPS/HTTP only, every hop (including redirects) validated against
 *    localhost/private ranges (SSRF protection via [UrlValidator]);
 *  - redirects followed manually (max 5) so each target is validated;
 *  - 15 second timeouts and a 2 MB body cap;
 *  - HTML parsed with Jsoup - JavaScript is NEVER executed and script/style
 *    content is stripped;
 *  - extracted text is sanitized (control characters removed) and truncated;
 *  - robots.txt is respected with a small cached parser.
 */
class WebReader(private val client: OkHttpClient) {

    private val robotsChecker = RobotsChecker(client)

    data class WebPage(
        val finalUrl: String,
        val statusCode: Int,
        val title: String?,
        val description: String?,
        val siteName: String?,
        val articleText: String,
        val truncated: Boolean,
        val byteCount: Long
    )

    suspend fun read(rawUrl: String, maxContentChars: Int): WebPage =
        withContext(Dispatchers.IO) {
            var current: HttpUrl = try {
                UrlValidator.parsePublicHttpUrl(rawUrl)
            } catch (validation: UrlValidationException) {
                throw WebReadException(validation.message ?: "URL tidak valid")
            }

            if (!robotsChecker.isAllowed(current)) {
                throw WebReadException(
                    "Halaman ini tidak mengizinkan pembacaan otomatis (robots.txt)."
                )
            }

            var redirectCount = 0
            var response: okhttp3.Response? = null
            while (true) {
                val request = Request.Builder()
                    .url(current)
                    .header("User-Agent", USER_AGENT)
                    .header(
                        "Accept",
                        "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5"
                    )
                    .get()
                    .build()
                val currentResponse = try {
                    client.newCall(request).execute()
                } catch (ioException: IOException) {
                    throw WebReadException(
                        "Gagal terhubung ke ${current.host}: ${ioException.message ?: "kesalahan jaringan"}"
                    )
                }
                if (currentResponse.code in REDIRECT_CODES) {
                    val location = currentResponse.header("Location")
                    currentResponse.close()
                    if (location.isNullOrBlank()) {
                        throw WebReadException("Redirect tanpa lokasi tujuan.")
                    }
                    redirectCount++
                    if (redirectCount > MAX_REDIRECTS) {
                        throw WebReadException("Terlalu banyak redirect (maks $MAX_REDIRECTS).")
                    }
                    val next = current.resolve(location)
                        ?: throw WebReadException("Redirect menuju URL yang tidak valid.")
                    current = try {
                        UrlValidator.parsePublicHttpUrl(next.toString())
                    } catch (validation: UrlValidationException) {
                        throw WebReadException(
                            "Redirect ditolak: ${validation.message ?: "target tidak valid"}"
                        )
                    }
                    continue
                }
                response = currentResponse
                break
            }

            response!!.use { finalResponse ->
                if (!finalResponse.isSuccessful) {
                    throw WebReadException(
                        "Server menjawab HTTP ${finalResponse.code} untuk ${current.host}."
                    )
                }
                val body = finalResponse.body
                    ?: throw WebReadException("Respons tidak memiliki body.")
                val bytes = readCapped(body.byteStream(), MAX_BODY_BYTES)
                val truncatedByBytes = bytes.size >= MAX_BODY_BYTES
                val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                val content = String(bytes, charset)
                val contentType = finalResponse.header("Content-Type") ?: ""

                val page = if (contentType.contains("html", ignoreCase = true)) {
                    parseHtml(content, current, maxContentChars)
                } else {
                    val text = sanitizeText(content)
                    WebPage(
                        finalUrl = current.toString(),
                        statusCode = finalResponse.code,
                        title = null,
                        description = null,
                        siteName = current.host,
                        articleText = text.take(maxContentChars),
                        truncated = text.length > maxContentChars,
                        byteCount = bytes.size.toLong()
                    )
                }
                page.copy(truncated = page.truncated || truncatedByBytes)
            }
        }

    private fun parseHtml(html: String, baseUrl: HttpUrl, maxContentChars: Int): WebPage {
        val document: Document = Jsoup.parse(html, baseUrl.toString())
        val title = document.title()?.takeIf { it.isNotBlank() }
            ?: document.selectFirst("meta[property=og:title]")?.attr("content")?.takeIf { it.isNotBlank() }
        val description = document.selectFirst("meta[name=description]")?.attr("content")
            ?: document.selectFirst("meta[property=og:description]")?.attr("content")
        val siteName = document.selectFirst("meta[property=og:site_name]")?.attr("content")

        val articleText = extractArticleText(document)
        val truncated = articleText.length > maxContentChars
        return WebPage(
            finalUrl = baseUrl.toString(),
            statusCode = 200,
            title = title,
            description = description?.takeIf { it.isNotBlank() },
            siteName = siteName?.takeIf { it.isNotBlank() } ?: baseUrl.host,
            articleText = if (truncated) articleText.take(maxContentChars) else articleText,
            truncated = truncated,
            byteCount = html.length.toLong()
        )
    }

    /** Main-article heuristic extraction; scripts/styles/nav are stripped. */
    private fun extractArticleText(document: Document): String {
        val candidates = listOf(
            "article", "main", "[role=main]", ".post-content",
            ".article-content", ".entry-content", "#content", ".content"
        )
        var root: Element? = null
        for (selector in candidates) {
            val found = document.selectFirst(selector)
            if (found != null) {
                root = found
                if (found.text().length >= MIN_ARTICLE_LENGTH) break
            }
        }
        val element = root ?: document.body() ?: return ""
        element.select(
            "script,style,noscript,nav,header,footer,aside,form,iframe,svg,button,template,link,meta"
        ).remove()

        val blockTexts = element
            .select("p,h1,h2,h3,h4,h5,h6,li,pre,blockquote,dd,dt,figcaption")
            .mapNotNull { block -> block.text().takeIf { it.isNotBlank() } }
        val joined = if (blockTexts.size >= 3) {
            blockTexts.joinToString("\n")
        } else {
            element.text()
        }
        return sanitizeText(joined)
    }

    private fun sanitizeText(text: String): String =
        text.replace(CONTROL_CHARACTERS, "")
            .replace(Regex("[ \\t]{2,}"), " ")
            .trim()

    private fun readCapped(input: java.io.InputStream, cap: Long): ByteArray {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        val output = ByteArrayOutputStream()
        var total = 0L
        while (total < cap) {
            val read = input.read(buffer)
            if (read < 0) break
            val allowed = if (total + read > cap) (cap - total).toInt() else read
            output.write(buffer, 0, allowed)
            total += allowed
        }
        return output.toByteArray()
    }

    companion object {
        const val MAX_BODY_BYTES: Long = 2L * 1024 * 1024
        const val MAX_REDIRECTS = 5
        const val MIN_ARTICLE_LENGTH = 200
        const val USER_AGENT = "DzeckAILocal/1.0 (Android; personal agent)"
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val CONTROL_CHARACTERS = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")
    }
}

/**
 * Minimal robots.txt checker: caches per-origin rules for 30 minutes,
 * honors "User-agent: *" (and the Dzeck agent token), matches Disallow
 * path prefixes. Fail-open on fetch/parse errors. Allow rules other than
 * the root are ignored (documented simplification).
 */
class RobotsChecker(private val client: OkHttpClient) {

    private data class CachedRules(val disallowPaths: List<String>, val fetchedAt: Long)

    private val cache = ConcurrentHashMap<String, CachedRules>()

    suspend fun isAllowed(url: HttpUrl): Boolean {
        val defaultPort = if (url.scheme == "https") 443 else 80
        val origin = "${url.scheme}://${url.host}" +
            if (url.port != defaultPort) ":${url.port}" else ""
        val cached = cache[origin]
        val rules = when {
            cached != null && System.currentTimeMillis() - cached.fetchedAt < CACHE_TTL_MS ->
                cached

            else -> fetchRules(origin)?.also { cache[origin] = it }
        } ?: return true // Fail open when robots.txt cannot be read.
        val path = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
        return rules.disallowPaths.none { disallow -> path.startsWith(disallow) }
    }

    private suspend fun fetchRules(origin: String): CachedRules? =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("$origin/robots.txt")
                    .header("User-Agent", WebReader.USER_AGENT)
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body?.string() ?: return@use null
                    CachedRules(parseDisallowPaths(body), System.currentTimeMillis())
                }
            } catch (exception: Exception) {
                null
            }
        }

    private fun parseDisallowPaths(body: String): List<String> {
        val disallowPaths = mutableListOf<String>()
        var appliesToUs = false
        var previousWasUserAgent = false
        for (rawLine in body.lines()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val separator = line.indexOf(':')
            if (separator <= 0) continue
            val field = line.substring(0, separator).trim().lowercase()
            val value = line.substring(separator + 1).trim()
            when (field) {
                "user-agent" -> {
                    appliesToUs = if (previousWasUserAgent) {
                        appliesToUs || value == "*" || value.equals("dzeck", ignoreCase = true)
                    } else {
                        value == "*" || value.equals("dzeck", ignoreCase = true)
                    }
                    previousWasUserAgent = true
                }

                "disallow" -> {
                    previousWasUserAgent = false
                    if (appliesToUs && value.isNotBlank()) {
                        disallowPaths += value
                    }
                }

                else -> previousWasUserAgent = false
            }
        }
        return disallowPaths
    }

    companion object {
        private const val CACHE_TTL_MS = 30L * 60 * 1000
    }
}
