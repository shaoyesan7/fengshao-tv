package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun mergeKeepsEveryDistinctLineHdFirstSdSecond() {
        // 真机回归（1041）：教育青少标清线合并后不见了。样本按
        // 8510 真实形态：高清电信新线 + 标清线 + bfgd 线，异名
        // （辽宁青少/辽宁宜佳）+ 不同分组，合并后线路一条不能少，
        // 高清第一、标清第二。解析层与多订阅合并层双断言。
        val qsHd = "http://10.255.128.136/PLTV/88888888/224/3221226254/" +
            "10000100000000060000000000801409_0.smil/index.m3u8?fmt=ts2hls"
        val qsSd = "http://10.255.128.136/PLTV/88888888/224/3221226254/" +
            "10000100000000060000000000000330_0.smil/index.m3u8?fmt=ts2hls"
        val qsBfgd = "http://120.76.248.139/live/bfgd/4200000075.m3u8"
        val yjHd = "http://10.255.128.136/PLTV/88888888/224/3221226291/" +
            "10000100000000060000000000801425_0.smil/index.m3u8?fmt=ts2hls"
        val yjSd = "http://example.com/yijia-sd.m3u8"
        val tyHd = "http://10.255.128.136/PLTV/88888888/224/3221226287/" +
            "10000100000000060000000000801421_0.smil/index.m3u8?fmt=ts2hls"
        val tySd = "http://10.255.128.136/PLTV/88888888/224/3221225682/" +
            "10000100000000060000000000000219_0.smil/index.m3u8?fmt=ts2hls"
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="辽宁教育青少" group-title="☘️辽宁频道",辽宁教育青少
            $qsSd
            #EXTINF:-1 tvg-id="辽宁青少" group-title="辽宁地方",辽宁青少
            $qsHd
            #EXTINF:-1 tvg-id="辽宁教育青少" group-title="辽宁地方",辽宁教育青少
            $qsBfgd
            #EXTINF:-1 tvg-id="辽宁宜佳购物" group-title="☘️辽宁频道",宜佳购物
            $yjSd
            #EXTINF:-1 tvg-id="辽宁宜佳" group-title="辽宁地方",辽宁宜佳
            $yjHd
            #EXTINF:-1 tvg-id="辽宁体育休闲" group-title="☘️辽宁频道",辽宁体育
            $tySd
            #EXTINF:-1 tvg-id="辽宁体育" group-title="辽宁地方",辽宁体育
            $tyHd
        """.trimIndent()
        val parsed = M3uParser.parse(m3u).channels
        assertEquals(3, parsed.size)
        assertEquals(listOf(qsHd, qsSd, qsBfgd),
            parsed.first { it.name == "辽宁教育青少" }.uris)
        assertEquals(listOf(yjHd, yjSd),
            parsed.first { it.name == "辽宁宜佳购物" }.uris)
        assertEquals(listOf(tyHd, tySd),
            parsed.first { it.name == "辽宁体育" }.uris)
        // 多订阅合并层：线路条数不减、顺序不变。
        val merged = Subscriptions.mergeChannels(listOf(parsed))
        assertEquals(3, merged.size)
        for (ch in parsed) {
            assertEquals(ch.uris,
                merged.first { it.name == ch.name }.uris)
        }
        // 两订阅各一条（高清在一个、标清在另一个）同样全保留。
        val subA = M3uParser.parse(
            "#EXTM3U\n#EXTINF:-1 tvg-id=\"辽宁青少\" " +
                "group-title=\"辽宁地方\",辽宁青少\n$qsHd").channels
        val subB = M3uParser.parse(
            "#EXTM3U\n#EXTINF:-1 tvg-id=\"辽宁教育青少\" " +
                "group-title=\"☘️辽宁频道\",辽宁教育青少\n$qsSd").channels
        val merged2 = Subscriptions.mergeChannels(listOf(subA, subB))
        assertEquals(1, merged2.size)
        assertEquals(listOf(qsHd, qsSd), merged2[0].uris)
    }

    @Test
    fun liaoningElevenChannelsSurviveMergeWithGroups() {
        // 1042 真机回归：只订 8510，辽宁卫视没了、分组乱了。
        // 8510 形态：卫视在卫视组、卫视4K 独立条目、其余在辽宁
        // 地方组、异名条目在 ☘️辽宁频道组。合并后 11 台+4K 全在，
        // 分组与顺序保原样，异名只合线路不搬组。
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="辽宁卫视" group-title="卫视",辽宁卫视
            http://a/lnws
            #EXTINF:-1 tvg-id="辽宁卫视4K" group-title="卫视",辽宁卫视4K
            http://a/lnws4k
            #EXTINF:-1 tvg-id="辽宁都市" group-title="辽宁地方",辽宁都市
            http://a/dushi
            #EXTINF:-1 tvg-id="辽宁影视剧" group-title="辽宁地方",辽宁影视剧
            http://a/ysj
            #EXTINF:-1 tvg-id="辽宁体育休闲" group-title="☘️辽宁频道",辽宁体育
            http://b/tiyu-sd
            #EXTINF:-1 tvg-id="辽宁体育" group-title="辽宁地方",辽宁体育
            http://a/tiyu-hd
            #EXTINF:-1 tvg-id="辽宁生活" group-title="辽宁地方",辽宁生活
            http://a/shenghuo
            #EXTINF:-1 tvg-id="辽宁公共" group-title="辽宁地方",辽宁公共
            http://a/gonggong
            #EXTINF:-1 tvg-id="辽宁北方" group-title="辽宁地方",辽宁北方
            http://a/beifang
            #EXTINF:-1 tvg-id="辽宁经济" group-title="辽宁地方",辽宁经济
            http://a/jingji
            #EXTINF:-1 tvg-id="辽宁青少" group-title="☘️辽宁频道",辽宁青少
            http://b/qingshao-sd
            #EXTINF:-1 tvg-id="辽宁教育青少" group-title="辽宁地方",辽宁教育青少
            http://a/qingshao-hd
            #EXTINF:-1 tvg-id="辽宁宜佳" group-title="☘️辽宁频道",辽宁宜佳
            http://b/yijia-sd
            #EXTINF:-1 tvg-id="辽宁宜佳购物" group-title="辽宁地方",辽宁宜佳购物
            http://a/yijia-hd
            #EXTINF:-1 tvg-id="☘️辽宁教育青少" group-title="☘️辽宁频道",☘️辽宁教育青少
            http://b/qingshao-emoji
            #EXTINF:-1 tvg-id="教育青少" group-title="☘️辽宁频道",📺教育青少
            http://b/qingshao-short
            #EXTINF:-1 tvg-id="辽宁教育" group-title="☘️辽宁频道",辽宁教育
            http://b/qingshao-jiaoyu
            #EXTINF:-1 tvg-id="辽宁移动" group-title="辽宁地方",辽宁移动
            http://a/yidong
        """.trimIndent()
        val parsed = M3uParser.parse(m3u).channels
        val names = parsed.map { it.name }
        val eleven = listOf("辽宁卫视", "辽宁都市", "辽宁影视剧", "辽宁体育",
            "辽宁生活", "辽宁公共", "辽宁北方", "辽宁经济",
            "辽宁教育青少", "辽宁宜佳购物", "辽宁移动")
        for (n in eleven) assertTrue("missing $n in $names", n in names)
        assertTrue("辽宁卫视4K" in names)
        assertEquals(12, parsed.size)
        // 教育青少变体（带表情/短名/辽宁教育）全合进一条，线路不丢。
        assertEquals(5, parsed.first { it.name == "辽宁教育青少" }.uris.size)
        // 分组保原样：卫视回卫视组，其余辽宁地方组。
        assertEquals("卫视", parsed.first { it.name == "辽宁卫视" }.group)
        assertEquals("卫视", parsed.first { it.name == "辽宁卫视4K" }.group)
        for (n in eleven.drop(1)) {
            assertEquals("$n group", "辽宁地方",
                parsed.first { it.name == n }.group)
        }
        // 顺序保首现（异名合并条目位置不变）。
        assertEquals(listOf("辽宁卫视", "辽宁卫视4K", "辽宁都市", "辽宁影视剧",
            "辽宁体育", "辽宁生活", "辽宁公共", "辽宁北方", "辽宁经济",
            "辽宁教育青少", "辽宁宜佳购物", "辽宁移动"), names)
        // 多订阅合并层同断言。
        val merged = Subscriptions.mergeChannels(listOf(parsed))
        assertEquals(names, merged.map { it.name })
        assertEquals(parsed.map { it.group }, merged.map { it.group })
    }

    @Test
    fun tvgIdCollisionDoesNotSwallowChannel() {
        // 不同台撞同一 tvg-id：后到的台不能被吞。
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="辽宁卫视" group-title="卫视",辽宁卫视
            http://a/lnws
            #EXTINF:-1 tvg-id="辽宁卫视" group-title="辽宁地方",辽宁都市
            http://a/dushi
        """.trimIndent()
        val parsed = M3uParser.parse(m3u).channels
        assertEquals(listOf("辽宁卫视", "辽宁都市"), parsed.map { it.name })
        val merged = Subscriptions.mergeChannels(listOf(parsed))
        assertEquals(listOf("辽宁卫视", "辽宁都市"), merged.map { it.name })
    }
}
