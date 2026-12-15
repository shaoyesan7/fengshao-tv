package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearKeyTest {
    // jackTV 形态脱敏样本：KODIPROP 三行 + 无后缀 php 地址
    private val sample = """
        #EXTM3U
        #EXTINF:-1 group-title="myTVSuper",翡翠台
        #KODIPROP:inputstream.adaptive.manifest_type=mpd
        #KODIPROP:inputstream.adaptive.license_type=clearkey
        #KODIPROP:inputstream.adaptive.license_key=00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100
        https://example.invalid/play.php?id=1
        #EXTINF:-1 group-title="myTVSuper",翡翠台
        https://example.invalid/backup.m3u8
        #EXTINF:-1 group-title="Juli-God",Juli台
        https://example.invalid/juli.php?id=2
    """.trimIndent()

    @Test fun kodipropAlignedPerLine() {
        val list = M3uParser.parse(sample).channels
        val tv = list.first { it.name == "翡翠台" }
        assertEquals(2, tv.uris.size)
        assertTrue(tv.dashFlags[0]); assertEquals(false, tv.dashFlags[1])
        assertTrue(tv.licenses[0].startsWith("00112233"))
        assertEquals("", tv.licenses[1])
        val juli = list.first { it.name == "Juli台" }
        assertEquals(false, juli.dashFlags[0])
    }
    @Test fun keysetJsonBuilt() {
        val json = String(ClearKey.keysetJson(
            "00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100")!!)
        assertTrue(json.contains("\"kty\":\"oct\""))
        assertTrue(json.contains("\"type\":\"temporary\""))
    }
    @Test fun badLicenseRejected() {
        assertNull(ClearKey.keysetJson(""))
        assertNull(ClearKey.keysetJson("xyz"))
        assertNull(ClearKey.keysetJson("zz:00"))
    }
    @Test fun mergeKeepsLicenseAlignment() {
        val a = M3uParser.parse(sample).channels
        val merged = Subscriptions.mergeChannels(listOf(a, a))
        val tv = merged.first { it.name == "翡翠台" }
        assertEquals(2, tv.uris.size)
        assertEquals(tv.uris.size, tv.licenses.size)
        assertTrue(tv.licenses[0].isNotEmpty())
    }
}
