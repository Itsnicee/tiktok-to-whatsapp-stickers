package com.thenicebott.tiktokstickers

import java.net.URI
import java.util.Locale

/** Shared URL gate for candidates and their HTTP redirects. Never returns or logs the full URL. */
object TikTokStickerUrlPolicy {
    enum class RejectionReason(val id: String) {
        INVALID_URL("invalid_url"),
        SCHEME("scheme"),
        USER_INFO("userinfo"),
        PORT("port"),
        HOST("host")
    }

    data class Validation(
        val allowed: Boolean,
        val reason: RejectionReason? = null,
        /** Sanitized DNS host only. Never contains path, query, fragment or credentials. */
        val host: String? = null
    )

    fun validate(rawUrl: String?): Validation {
        val uri = try {
            URI(rawUrl ?: return Validation(false, RejectionReason.INVALID_URL))
        } catch (_: Exception) {
            return Validation(false, RejectionReason.INVALID_URL)
        }
        val host = sanitizeHost(uri.host)
        if (!uri.scheme.equals("https", ignoreCase = true)) return Validation(false, RejectionReason.SCHEME, host)
        if (uri.rawUserInfo != null) return Validation(false, RejectionReason.USER_INFO, host)
        if (uri.port != -1 && uri.port != 443) return Validation(false, RejectionReason.PORT, host)
        if (host == null || !isAllowedHost(host)) return Validation(false, RejectionReason.HOST, host)
        return Validation(true, host = host)
    }

    private fun sanitizeHost(value: String?): String? = value
        ?.lowercase(Locale.ROOT)
        ?.takeIf { it.length <= 253 && it.matches(Regex("[a-z0-9.-]+")) && !it.endsWith('.') }

    fun isAllowedHost(hostValue: String?): Boolean {
        val host = hostValue?.lowercase(Locale.ROOT) ?: return false
        if (host.isBlank() || host.endsWith('.') || host.contains('@') || host.contains(':')) return false
        return EXISTING_CDN_SUFFIXES.any { host == it || host.endsWith(".$it") } ||
            host == OBSERVED_SIGN_HOST
    }

    private const val OBSERVED_SIGN_HOST = "p16-tiktok-dm-sticker-sign-sg.ibyteimg.com"
    private val EXISTING_CDN_SUFFIXES = setOf(
        "tiktokcdn.com",
        "tiktokcdn-us.com",
        "tiktokv.com",
        "byteoversea.com",
        "ibytedtos.com"
    )
}
