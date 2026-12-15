package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelNameTest {

    @Test
    fun normalizeStripsPunctuationAndSuffixes() {
        assertEquals("辽宁教育青少", ChannelName.key("辽宁教育·青少"))
        assertEquals("辽宁体育", ChannelName.key("辽宁体育频道"))
        assertEquals("cctv1", ChannelName.key("CCTV-1 高清"))
        assertEquals("辽宁卫视", ChannelName.key(" 辽宁卫视HD "))
    }

    @Test
    fun aliasesMergeKnownVariants() {
        assertEquals(ChannelName.key("辽宁教育青少"), ChannelName.key("辽宁青少"))
        assertEquals(ChannelName.key("辽宁宜佳购物"), ChannelName.key("宜佳购物"))
        assertEquals(ChannelName.key("辽宁体育"), ChannelName.key("辽宁体育休闲"))
        assertEquals("辽宁教育青少", ChannelName.displayName("辽宁青少"))
        assertEquals("辽宁都市", ChannelName.displayName("辽宁都市"))
    }

    @Test
    fun parserMergesDuplicatesAcrossGroups() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="辽宁体育休闲" group-title="辽宁地方",辽宁体育
            http://a/tiyu-hd
            #EXTINF:-1 tvg-id="辽宁体育" group-title="☘️辽宁频道",辽宁体育
            http://b/tiyu
            #EXTINF:-1 tvg-id="辽宁教育青少" group-title="☘️辽宁频道",辽宁青少
            http://b/qingshao
            #EXTINF:-1 tvg-id="辽宁教育青少" group-title="辽宁地方",辽宁教育青少
            http://a/qingshao
            #EXTINF:-1 group-title="辽宁地方",辽宁都市
            http://a/dushi
        """.trimIndent()
        val channels = M3uParser.parse(m3u).channels
        assertEquals(3, channels.size)
        assertEquals(listOf("http://a/tiyu-hd", "http://b/tiyu"),
            channels.first { it.name == "辽宁体育" }.uris)
        assertEquals(listOf("http://b/qingshao", "http://a/qingshao"),
            channels.first { it.name == "辽宁教育青少" }.uris)
    }
}
