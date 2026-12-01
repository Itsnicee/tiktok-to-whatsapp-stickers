package com.thenicebott.tiktokstickers

import java.net.URI
import java.util.Locale

/** Main-frame navigation policy. CDN/subresource requests are intentionally outside this policy. */
object TikTokNavigationPolicy {
    const val MESSAGES_URL = "https://www.tiktok.com/messages"

    enum class Action { ALLOW_IN_WEBVIEW, BLOCK_EXTERNAL_SCHEME, BLOCK_INSTALL_FLOW }

    fun decide(rawUrl: String?, isMainFrame: Boolean = true): Action {
        if (!isMainFrame) return Action.ALLOW_IN_WEBVIEW
        val uri = try {
            URI(rawUrl ?: return Action.BLOCK_EXTERNAL_SCHEME)
        } catch (_: Exception) {
            return Action.BLOCK_EXTERNAL_SCHEME
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return Action.BLOCK_EXTERNAL_SCHEME

        val host = uri.host?.lowercase(Locale.ROOT) ?: return Action.BLOCK_EXTERNAL_SCHEME
        if (host in INSTALL_HOSTS || INSTALL_HOSTS.any { host.endsWith(".$it") }) {
            return Action.BLOCK_INSTALL_FLOW
        }
        if (isTikTokHost(host) && isInstallPath(uri.path.orEmpty())) {
            return Action.BLOCK_INSTALL_FLOW
        }
        return Action.ALLOW_IN_WEBVIEW
    }

    fun shouldRecoverRestoredUrl(rawUrl: String?): Boolean = when (decide(rawUrl)) {
        Action.BLOCK_EXTERNAL_SCHEME, Action.BLOCK_INSTALL_FLOW -> true
        Action.ALLOW_IN_WEBVIEW -> false
    }

    fun isMessagesUrl(rawUrl: String?): Boolean {
        val uri = try { URI(rawUrl ?: return false) } catch (_: Exception) { return false }
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host?.lowercase(Locale.ROOT)?.let(::isTikTokHost) == true &&
            uri.path.orEmpty().trimEnd('/').equals("/messages", ignoreCase = true)
    }

    private fun isTikTokHost(host: String): Boolean =
        host == "tiktok.com" || host.endsWith(".tiktok.com")

    private fun isInstallPath(path: String): Boolean {
        val normalized = path.lowercase(Locale.ROOT).trimEnd('/')
        return normalized == "/download" || normalized == "/app" || normalized == "/download-app"
    }

    private val INSTALL_HOSTS = setOf(
        "play.google.com",
        "market.android.com",
        "apps.apple.com",
        "itunes.apple.com"
    )
}
