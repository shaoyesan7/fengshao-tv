package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * EPG 频道匹配验证。频道表形态取自真实自有 EPG（id 多与 display-name
 * 相同，CCTV5+ 的 display-name 是 CCTV5PLUS），源形态取自 iptv-list /
 * live-m3u（tvg-id=CCTV1、tvg-name=CCTV-1）。
 * 旧逻辑 name.contains(displayName) 首命中在此表上会错配：
 * CCTV4欧洲->CCTV4、CCTV-风云足球->足球、CCTV5+体育->CCTV5。
 */
class EpgMatcherTest {

    private fun ch(id: String, vararg names: String) =
        EpgMatcher.Channel(id, if (names.isEmpty()) listOf(id) else names.toList())

    private val channels = listOf(
        ch("CCTV1"), ch("CCTV2"), ch("CCTV2财经"), ch("CCTV4"), ch("CCTV4K"),
        ch("CCTV4欧洲"), ch("CCTV4美洲"), ch("CCTV4中文国际"),
        ch("CCTV5"), ch("CCTV5+", "CCTV5PLUS"), ch("CCTV6"), ch("CCTV10"),
        ch("CCTV10科教"), ch("CCTV13"), ch("CCTV13新闻"),
        ch("CCTV风云足球"), ch("风云足球"), ch("足球"), ch("怀旧剧场"), ch("CCTV怀旧剧场"),
        ch("辽宁卫视"), ch("辽宁都市"), ch("辽宁影视剧"), ch("辽宁体育休闲"),
        ch("湖南卫视"), ch("湖南电影"), ch("电影频道"), ch("CHC动作电影"),
        ch("山东教育"), ch("山东教育卫视"), ch("农林卫视"), ch("陕西农林卫视"),
        ch("CGTN"), ch("CGTN英语"), ch("CGTN纪录"),
    )

    private fun match(tvgId: String = "", name: String = "", title: String = name) =
        EpgMatcher.match(tvgId, name, title, channels)

    @Test
    fun tvgIdExactWins() {
        // iptv-list 形态：tvg-id 与 EPG id 逐字相同
        assertEquals("CCTV1", match("CCTV1", "CCTV-1"))
        assertEquals("辽宁卫视", match("辽宁卫视", "辽宁卫视"))
        assertEquals("CCTV4欧洲", match("CCTV4欧洲", "CCTV4欧洲"))
        assertEquals("CCTV5+", match("CCTV5+", "CCTV-5+"))
        // 真机形态：源 tvg-id="风云足球" tvg-name="CCTV-风云足球"，
        // EPG id="风云足球"。必须配对风云足球自己的单，
        // 不能落到足球/CCTV风云足球/CCTV4中文国际。
        assertEquals("风云足球", match("风云足球", "CCTV-风云足球"))
    }

    @Test
    fun oldSubstringMisMatchesFixed() {
        assertEquals("CCTV4欧洲", match("", "CCTV4欧洲"))
        assertEquals("CCTV4美洲", match("", "CCTV4美洲"))
        assertEquals("CCTV风云足球", match("", "CCTV-风云足球"))
        assertEquals("CCTV怀旧剧场", match("", "CCTV-怀旧剧场"))
        assertEquals("山东教育卫视", match("", "山东教育卫视"))
        assertEquals("陕西农林卫视", match("", "陕西农林卫视"))
        assertEquals("CGTN英语", match("", "CGTN-英语新闻"))
    }

    @Test
    fun cctvVariants() {
        assertEquals("CCTV1", match("", "CCTV-1综合"))
        assertEquals("CCTV1", match("", "CCTV1综合"))
        assertEquals("CCTV2财经", match("", "CCTV-2财经"))
        assertEquals("CCTV5", match("", "CCTV-5体育"))
        assertEquals("CCTV5+", match("", "CCTV5+体育"))
        assertEquals("CCTV5+", match("", "CCTV5PLUS"))
        assertEquals("CCTV10", match("", "CCTV-10"))
        assertEquals("CCTV10科教", match("", "CCTV-10科教"))
        assertEquals("CCTV6", match("", "CCTV-6电影"))
        assertEquals("CCTV4K", match("", "CCTV4K"))
    }

    @Test
    fun qualitySuffixAndSpacing() {
        assertEquals("辽宁卫视", match("", "辽宁卫视高清"))
        assertEquals("湖南卫视", match("", "湖南卫视 HD"))
        assertEquals("辽宁卫视", match("", "辽宁卫视4K"))
        assertEquals("电影频道", match("", "电影频道"))
        assertEquals("CHC动作电影", match("", "CHC动作电影高清"))
    }

    @Test
    fun ambiguousGetsNoGuide() {
        // 宁可无节目单，不可错配
        assertNull(match("", "辽宁"))
        assertNull(match("", "不存在的频道xyz"))
        assertNull(match("", ""))
    }

    @Test
    fun overlayAutoHideAtLeast30s() {
        // 节目单/频道菜单滑着滑着消失：自动隐藏不得短于 30 秒
        assertTrue(UiTimeouts.PROGRAM_HIDE_MS >= 30_000)
        assertTrue(UiTimeouts.MENU_HIDE_MS >= 30_000)
    }

    @Test
    fun m3uParserKeepsTvgId() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="CCTV1" tvg-name="CCTV-1" group-title="央视",CCTV-1
            http://example.com/cctv1.m3u8
            #EXTINF:-1 tvg-name="辽宁卫视" group-title="辽宁",辽宁卫视
            http://example.com/ln.m3u8
            #EXTINF:-1 tvg-id="辽宁卫视" tvg-name="辽宁卫视" group-title="辽宁",辽宁卫视
            http://example.com/ln2.m3u8
        """.trimIndent()
        val parsed = M3uParser.parse(m3u).channels
        assertEquals("CCTV1", parsed.first { it.name == "CCTV-1" }.tvgId)
        // 同名合并后保留带 tvg-id 的那条
        assertEquals("辽宁卫视", parsed.first { it.name == "辽宁卫视" }.tvgId)
    }

    @Test
    fun indexMatchesManyChannelsFast() {
        // 1013 regression: matching ~1900 source channels against ~928
        // EPG channels re-normalized every EPG key per channel on the
        // main thread -> guide never showed + ANR. Indexed matching must
        // resolve the real channels and stay fast.
        val epgChannels = channels + (1..900).map { ch("频道$it") }
        val index = EpgMatcher.Index(epgChannels)
        val start = System.nanoTime()
        var matched = 0
        repeat(1900) { i ->
            val id = when (i % 4) {
                0 -> index.match("CCTV1", "CCTV-1", "CCTV-1")
                1 -> index.match("辽宁卫视", "辽宁卫视", "辽宁卫视")
                2 -> index.match("", "湖南卫视高清", "湖南卫视高清")
                else -> index.match("", "频道${(i % 900) + 1}", "频道${(i % 900) + 1}")
            }
            if (id != null) matched++
        }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertEquals(1900, matched)
        assertEquals("CCTV1", index.match("CCTV1", "CCTV-1", "CCTV-1"))
        assertEquals("辽宁卫视", index.match("辽宁卫视", "辽宁卫视", "辽宁卫视"))
        assertTrue("indexed matching too slow: ${elapsedMs}ms", elapsedMs < 2000)
    }
}
