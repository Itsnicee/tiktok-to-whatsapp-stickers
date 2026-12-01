package com.thenicebott.tiktokstickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TikTokNavigationPolicyTest {
    @Test fun allowsTikTokMessagesAndAuthenticationHttpsInTheSameWebView() {
        assertEquals(
            TikTokNavigationPolicy.Action.ALLOW_IN_WEBVIEW,
            TikTokNavigationPolicy.decide("https://www.tiktok.com/messages")
        )
        assertEquals(
            TikTokNavigationPolicy.Action.ALLOW_IN_WEBVIEW,
            TikTokNavigationPolicy.decide("https://accounts.google.com/signin")
        )
        assertTrue(TikTokNavigationPolicy.isMessagesUrl("https://www.tiktok.com/messages?lang=en"))
    }

    @Test fun blocksAppStoresAndTikTokInstallLandingPagesWithoutFollowingFallbacks() {
        assertEquals(
            TikTokNavigationPolicy.Action.BLOCK_INSTALL_FLOW,
            TikTokNavigationPolicy.decide("https://play.google.com/store/apps/details?id=example")
        )
        assertEquals(
            TikTokNavigationPolicy.Action.BLOCK_INSTALL_FLOW,
            TikTokNavigationPolicy.decide("https://www.tiktok.com/download?next=market%3A%2F%2Fdetails")
        )
        assertTrue(TikTokNavigationPolicy.shouldRecoverRestoredUrl("market://details?id=example"))
    }

    @Test fun blocksNonHttpsMainFrameSchemesButLeavesSubresourcesAlone() {
        assertEquals(
            TikTokNavigationPolicy.Action.BLOCK_EXTERNAL_SCHEME,
            TikTokNavigationPolicy.decide("intent://open#Intent;scheme=tiktok;S.browser_fallback_url=https%3A%2F%2Fplay.google.com%2Fstore;end")
        )
        assertEquals(
            TikTokNavigationPolicy.Action.BLOCK_EXTERNAL_SCHEME,
            TikTokNavigationPolicy.decide("javascript:location='https://play.google.com/store'")
        )
        assertEquals(
            TikTokNavigationPolicy.Action.ALLOW_IN_WEBVIEW,
            TikTokNavigationPolicy.decide("https://p16.tiktokcdn.com/sticker.webp", isMainFrame = false)
        )
        assertFalse(TikTokNavigationPolicy.shouldRecoverRestoredUrl("https://www.tiktok.com/messages"))
    }
}
