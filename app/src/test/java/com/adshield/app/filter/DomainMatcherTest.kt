package com.adshield.app.filter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DomainMatcherTest {
    private val matcher = DomainMatcher(
        blocked = setOf("applovin.com", "unityads.unity3d.com", "doubleclick.net"),
        allowed = setOf("safe.doubleclick.net"),
    )

    @Test
    fun blocksExactAndSubdomains() {
        assertTrue(matcher.isBlocked("applovin.com"))
        assertTrue(matcher.isBlocked("ms.applovin.com"))
        assertTrue(matcher.isBlocked("auction.unityads.unity3d.com"))
        assertTrue(matcher.isBlocked("GoogleAds.G.DoubleClick.net."))
    }

    @Test
    fun doesNotBlockLookalikesOrParents() {
        assertFalse(matcher.isBlocked("notapplovin.com"))
        assertFalse(matcher.isBlocked("unity3d.com"))
        assertFalse(matcher.isBlocked("cdn.unity3d.com"))
        assertFalse(matcher.isBlocked("com"))
        assertFalse(matcher.isBlocked(""))
    }

    @Test
    fun allowlistWins() {
        assertFalse(matcher.isBlocked("safe.doubleclick.net"))
        assertFalse(matcher.isBlocked("x.safe.doubleclick.net"))
        assertTrue(matcher.isBlocked("other.doubleclick.net"))
    }

    @Test
    fun parsesHostsAndPlainFormats() {
        assertEquals("ads.example.com", HostsParser.parseLine("0.0.0.0 ads.example.com"))
        assertEquals("ads.example.com", HostsParser.parseLine("127.0.0.1\tAds.Example.com  # comment"))
        assertEquals("ads.example.com", HostsParser.parseLine("ads.example.com"))
        assertEquals("ads.example.com", HostsParser.parseLine("||ads.example.com^"))
        assertNull(HostsParser.parseLine("# comment"))
        assertNull(HostsParser.parseLine("127.0.0.1 localhost"))
        assertNull(HostsParser.parseLine("0.0.0.0 0.0.0.0"))
        assertNull(HostsParser.parseLine("192.168.1.1 router.lan"))
        assertNull(HostsParser.parseLine("not a domain"))
    }

    @Test
    fun builtInListParsesAndCoversMajorGameAdNetworks() {
        val file = listOf("src/main/assets/blocklist.txt", "app/src/main/assets/blocklist.txt")
            .map(::File).first { it.exists() }
        val rules = file.bufferedReader().useLines { HostsParser.parse(it) }
        val m = DomainMatcher(rules)
        val mustBlock = listOf(
            "googleads.g.doubleclick.net", "auction.unityads.unity3d.com", "ms.applovin.com",
            "outcome-ssp.supersonicads.com", "ads.api.vungle.com", "live.chartboost.com",
            "api16-access-sg.pangle.io", "imasdk.googleapis.com", "mssl.fwmrm.net",
        )
        mustBlock.forEach { assertTrue(it, m.isBlocked(it)) }
        val mustAllow = listOf(
            "www.google.com", "www.youtube.com", "googlevideo.com", "graph.facebook.com",
            "play.googleapis.com", "api.spotify.com", "netflix.com", "unity3d.com",
        )
        mustAllow.forEach { assertFalse(it, m.isBlocked(it)) }
    }
}
