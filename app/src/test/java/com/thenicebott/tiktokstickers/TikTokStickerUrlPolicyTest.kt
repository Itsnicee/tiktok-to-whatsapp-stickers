package com.thenicebott.tiktokstickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TikTokStickerUrlPolicyTest {
    @Test fun allowsTheObservedStickerSigningHostAndExistingCdnRules() {
        assertTrue(TikTokStickerUrlPolicy.validate(
            "https://p16-tiktok-dm-sticker-sign-sg.ibyteimg.com/obj/sticker.webp?signature=redacted"
        ).allowed)
        assertTrue(TikTokStickerUrlPolicy.validate("https://p16.tiktokcdn.com/sticker.webp").allowed)
        assertTrue(TikTokStickerUrlPolicy.validate("https://subdomain.byteoversea.com/sticker.webp").allowed)
    }

    @Test fun addsOnlyTheObservedIbyteimgHostNotItsParentDomain() {
        assertTrue(TikTokStickerUrlPolicy.isAllowedHost("p16-tiktok-dm-sticker-sign-sg.ibyteimg.com"))
        assertFalse(TikTokStickerUrlPolicy.isAllowedHost("ibyteimg.com"))
        assertFalse(TikTokStickerUrlPolicy.isAllowedHost("other.ibyteimg.com"))
    }

    @Test fun reportsSanitizedSchemeUserInfoPortAndHostReasons() {
        assertEquals(TikTokStickerUrlPolicy.RejectionReason.SCHEME,
            TikTokStickerUrlPolicy.validate("http://p16.tiktokcdn.com/a.webp").reason)
        assertEquals(TikTokStickerUrlPolicy.RejectionReason.USER_INFO,
            TikTokStickerUrlPolicy.validate("https://secret@p16.tiktokcdn.com/a.webp?token=private").reason)
        assertEquals(TikTokStickerUrlPolicy.RejectionReason.PORT,
            TikTokStickerUrlPolicy.validate("https://p16.tiktokcdn.com:8443/a.webp").reason)
        assertEquals(TikTokStickerUrlPolicy.RejectionReason.HOST,
            TikTokStickerUrlPolicy.validate("https://untrusted.example/a.webp").reason)
    }

    @Test fun acceptsObservedRedirectButRejectsAnUnlistedRedirectHost() {
        val observedRedirect = TikTokStickerUrlPolicy.validate(
            "https://p16-tiktok-dm-sticker-sign-sg.ibyteimg.com/obj/asset.webp?sig=redacted"
        )
        assertTrue(observedRedirect.allowed)

        val externalRedirect = TikTokStickerUrlPolicy.validate("https://attacker.example/asset.webp")
        assertFalse(externalRedirect.allowed)
        assertEquals(TikTokStickerUrlPolicy.RejectionReason.HOST, externalRedirect.reason)
    }
}
