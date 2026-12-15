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
    fun hdTelecomLineSortedFirst() {
        // 旧标清线先到、高清新线后到，合并后高清必须排最前首选。
        val oldSd = "http://10.255.128.136/PLTV/88888888/224/3221225682/" +
            "10000100000000060000000000000219_0.smil/index.m3u8?fmt=ts2hls"
        val newHd = "http://10.255.128.136/PLTV/88888888/224/3221226254/" +
            "10000100000000060000000000801421_0.smil/index.m3u8?fmt=ts2hls"
        val proxy = "http://example.com/live/liaoning-tiyu.m3u8"
        assertEquals(listOf(newHd, oldSd, proxy),
            LineOrder.sorted(listOf(proxy, oldSd, newHd)))
        // 解析层同断言：表里旧线在前，合并条目第一条仍是高清线。
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="辽宁体育" group-title="☘️辽宁频道",辽宁体育
            $oldSd
            #EXTINF:-1 tvg-id="辽宁体育休闲" group-title="辽宁地方",辽宁体育
            $newHd
        """.trimIndent()
        val channels = M3uParser.parse(m3u).channels
        assertEquals(1, channels.size)
        assertEquals(newHd, channels[0].uris.first())
        assertEquals(oldSd, channels[0].uris[1])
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
