package com.dzeck.ailocal.util

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress
import java.net.UnknownHostException

class UrlValidationException(message: String) : Exception(message)

/**
 * Validates URLs used by the web tools.
 *
 * Rules:
 *  - Only http and https schemes are allowed.
 *  - The host must not be localhost (or any *.localhost subdomain).
 *  - The host must resolve to public addresses only. Loopback (127/8, ::1),
 *    private ranges (10/8, 172.16/12, 192.168/16), link-local (169.254/16,
 *    fe80::/10), unique-local IPv6 (fc00::/7), unspecified addresses,
 *    multicast and carrier-grade NAT (100.64/10) are all rejected.
 *  - Redirect targets must pass the same validation (WebReader calls this
 *    for every hop).
 *
 * DNS resolution blocks, so callers must invoke this from Dispatchers.IO.
 */
object UrlValidator {

    private const val MAX_URL_LENGTH = 2048
    private val ALLOWED_SCHEMES = setOf("http", "https")

    /**
     * Parses and validates [rawUrl]. Returns the canonical [HttpUrl] or
     * throws [UrlValidationException].
     */
    fun parsePublicHttpUrl(rawUrl: String): HttpUrl {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) throw UrlValidationException("URL kosong")
        if (trimmed.length > MAX_URL_LENGTH) {
            throw UrlValidationException("URL terlalu panjang (maks $MAX_URL_LENGTH karakter)")
        }
        val url = trimmed.toHttpUrlOrNull()
            ?: throw UrlValidationException("Format URL tidak valid")
        if (url.scheme !in ALLOWED_SCHEMES) {
            throw UrlValidationException(
                "Hanya URL http/https yang diizinkan (ditemukan: ${url.scheme})"
            )
        }
        val host = url.host
        if (host.isEmpty()) throw UrlValidationException("URL tidak memiliki host")
        if (host.equals("localhost", ignoreCase = true) || host.endsWith(".localhost", true)) {
            throw UrlValidationException("Akses ke localhost diblokir")
        }
        assertPublicHost(host)
        return url
    }

    /** Resolves [host] and throws when any resolved address is not public. */
    fun assertPublicHost(host: String) {
        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (unknownHostException: UnknownHostException) {
            throw UrlValidationException("Host tidak dapat diselesaikan: $host")
        }
        for (address in addresses) {
            if (isBlockedAddress(address)) {
                throw UrlValidationException(
                    "Alamat privat atau lokal diblokir: ${address.hostAddress}"
                )
            }
        }
    }

    fun isBlockedAddress(address: InetAddress): Boolean {
        if (address.isLoopbackAddress || address.isSiteLocalAddress ||
            address.isLinkLocalAddress || address.isAnyLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        val bytes = address.address
        return when (bytes.size) {
            4 -> {
                val first = bytes[0].toInt() and 0xFF
                val second = bytes[1].toInt() and 0xFF
                first == 0 ||
                    (first == 169 && second == 254) ||
                    (first == 100 && second in 64..127)
            }
            16 -> {
                val first = bytes[0].toInt() and 0xFF
                val isUniqueLocal = first == 0xFC || first == 0xFD
                val isIpv4Mapped = bytes.sliceArray(0..9).all { it == 0.toByte() } &&
                    bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
                isUniqueLocal || isIpv4Mapped
            }
            else -> false
        }
    }
}
