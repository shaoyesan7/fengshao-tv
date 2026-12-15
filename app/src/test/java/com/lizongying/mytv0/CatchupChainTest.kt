package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * 回看全链自动化验证：真实样本源 EXTINF 行 + 头部，
 * 解析 -> 模板继承 -> 拼址 -> 校验，断言地址逐字正确。
 * 节目时间固定 2026-12-15 09:21-10:12 (Asia/Shanghai)。
 */
class CatchupChainTest {

    private val tz: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")
    private val begin: Long = epoch(2026, 12, 15, 9, 21)
    private val end: Long = epoch(2026, 12, 15, 10, 12)

    private fun epoch(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long {
        val c = Calendar.getInstance(tz)
        c.set(y, mo - 1, d, h, mi, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis / 1000
    }

    private fun buildFirst(m3u: String): Catchup.Result {
        val ch = M3uParser.parse(m3u).channels.first()
        // 与 TVModel 相同的候选顺序：PLTV/TVOD 特征优先
        val live = ch.uris.firstOrNull { Catchup.looksLikePltv(it) } ?: ch.uris.first()
        return Catchup.build(live, ch.catchup, ch.catchupSource, begin, end, tz)
    }

    // aptv：模板只在 #EXTM3U 头部，频道行不带 -> 继承
    @Test
    fun aptvHeaderTemplateInherited() {
        val m3u = """
            #EXTM3U x-tvg-url="https://epg.aptv.app/pp.xml.gz" catchup="append" catchup-source="?playseek=${'$'}{(b)yyyyMMddHHmmss}-${'$'}{(e)yyyyMMddHHmmss}"
            #EXTINF:-1 tvg-id="凤凰资讯" tvg-name="凤凰资讯" group-title="卫视IPV4" catchup="append" catchup-source="?playseek=${'$'}{(b)yyyyMMddHHmmss}-${'$'}{(e)yyyyMMddHHmmss}",凤凰资讯
            http://example.com/live/index.m3u8?fmt=ts2hls
        """.trimIndent()
        val r = buildFirst(m3u)
        assertEquals(
            "http://example.com/live/index.m3u8?fmt=ts2hls&playseek=20261215092100-20261215101200",
            r.url
        )
    }

    // fanmingming：头部模板 + 频道无模板
    @Test
    fun fanmingmingHeaderOnly() {
        val m3u = """
            #EXTM3U x-tvg-url="https://live.fanmingming.cn/e.xml" catchup="append" catchup-source="?playseek=${'$'}{(b)yyyyMMddHHmmss}-${'$'}{(e)yyyyMMddHHmmss}"
            #EXTINF:-1 tvg-name="CCTV1" group-title="央视",CCTV-1 综合
            http://example.com/cctv1/index.m3u8
        """.trimIndent()
        assertEquals(
            "http://example.com/cctv1/index.m3u8?playseek=20261215092100-20261215101200",
            buildFirst(m3u).url
        )
    }

    // ln_telecom：无 catchup 属性，PLTV 地址兜底 playseek
    @Test
    fun lnTelecomPltvFallback() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="1" tvg-name="CCTV1" group-title="央视",CCTV-1综合
            http://10.255.128.136/PLTV/88888888/224/3221225633/10000100000000060000000000000170_0.smil/index.m3u8?fmt=ts2hls
        """.trimIndent()
        assertEquals(
            "http://10.255.128.136/PLTV/88888888/224/3221225633/10000100000000060000000000000170_0.smil/index.m3u8?fmt=ts2hls&playseek=20261215092100-20261215101200",
            buildFirst(m3u).url
        )
    }

    // 全址型（真机「不认识」那类）：catchup=default + 完整 TVOD 地址模板
    @Test
    fun fullAddressDefaultTemplate() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="21" tvg-name="BRTV北京卫视高清" group-title="卫视" catchup="default" catchup-source="http://61.135.88.136/TVOD/88888892/224/3221225870/10000100000000060000000000025099_0.smil/index.m3u8?fmt=ts2hls&playseek=${'$'}{(b)yyyyMMddHHmmss}-${'$'}{(e)yyyyMMddHHmmss}",北京卫视
            rtp://239.3.1.245:2000
        """.trimIndent()
        assertEquals(
            "http://61.135.88.136/TVOD/88888892/224/3221225870/10000100000000060000000000025099_0.smil/index.m3u8?fmt=ts2hls&playseek=20261215092100-20261215101200",
            buildFirst(m3u).url
        )
    }

    // burningc4：PLTV 地址无模板
    @Test
    fun burningc4Pltv() {
        val m3u = """
            #EXTM3U url-logos="https://iptv.burningc4.com/tvg-logo/"
            #EXTINF:-1 tvg-id="cctv1" tvg-logo="cctv1.png",CCTV-1 综合
            http://ottrrs.hl.chinamobile.com/PLTV/88888888/224/3221226559/index.m3u8
        """.trimIndent()
        assertEquals(
            "http://ottrrs.hl.chinamobile.com/PLTV/88888888/224/3221226559/index.m3u8?playseek=20261215092100-20261215101200",
            buildFirst(m3u).url
        )
    }

    // yykm：webview 协议应明确报协议不支持，不崩、不误拼
    @Test
    fun yykmWebviewRejected() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="央视",需软件支持
            webview://https://tv.cctv.com/live/cctv1/
        """.trimIndent()
        val r = buildFirst(m3u)
        assertNull(r.url)
        assertTrue(r.error.isNotEmpty())
    }

    // 方言矩阵：每种占位形态拼址逐字断言
    @Test
    fun dialectMatrix() {
        val live = "http://example.com/PLTV/a/index.m3u8?fmt=ts2hls"
        val cases = mapOf(
            "?playseek=${'$'}{(b)yyyyMMddHHmmss}-${'$'}{(e)yyyyMMddHHmmss}" to
                "$live&playseek=20261215092100-20261215101200",
            "?stime=${'$'}{(b)yyyyMMddHHmmss}&etime=${'$'}{(e)yyyyMMddHHmmss}&type=lbacks" to
                "$live&stime=20261215092100&etime=20261215101200&type=lbacks",
            "http://example.com/TVOD/a.m3u8?st=${'$'}{begin:yyyyMMddHHmmss}&et=${'$'}{end:yyyyMMddHHmmss}" to
                "http://example.com/TVOD/a.m3u8?st=20261215092100&et=20261215101200",
            "http://example.com/a?st=${'$'}yyyyMMddHHmmss" to
                "http://example.com/a?st=20261215092100",
            "http://example.com/a?st={b}&et={e}" to
                "http://example.com/a?st=$begin&et=$end",
            "http://example.com/a?st=[start]&et=[end]" to
                "http://example.com/a?st=$begin&et=$end",
            "http://example.com/a?playseek=0&fmt=ts" to
                "http://example.com/a?playseek=20261215092100-20261215101200&fmt=ts",
            "http://example.com/a?st=%24%7B(b)yyyyMMddHHmmss%7D" to
                "http://example.com/a?st=20261215092100",
            "http://example.com/a?st=${'$'}{start}&et=${'$'}{end}" to
                "http://example.com/a?st=$begin&et=$end",
            "http://example.com/a?st={utc:yyyyMMddHHmmss}" to
                "http://example.com/a?st=20261215092100",
            "http://example.com/a?st=${'$'}{(b)yyyy-MM-dd'T'HH:mm:ss}" to
                "http://example.com/a?st=2026-12-15T09:21:00",
            // 未知花括号（token 类）不误杀
            "http://example.com/a?token=${'$'}{token}&st=${'$'}{start}" to
                "http://example.com/a?token=${'$'}{token}&st=$begin",
        )
        for ((template, expected) in cases) {
            val mode = if (template.startsWith("?")) "append" else "default"
            val r = Catchup.build(live, mode, template, begin, end, tz)
            assertEquals("template=$template error=${r.error}", expected, r.url)
        }
    }

    // 残留已知占位：报错且带残留片段，不带完整地址
    @Test
    fun residualPlaceholderReported() {
        val r = Catchup.build(
            "http://example.com/PLTV/a.m3u8", "default",
            "http://example.com/a?st=${'$'}{begin:yyyyQQ}", begin, end, tz
        )
        // yyyyQQ 是合法 pattern（季度）能拼出；换真正不认识的形态：
        val r2 = Catchup.build(
            "http://example.com/live/a.m3u8", "default",
            "http://example.com/a?st=${'$'}{timestamp:}", begin, end, tz
        )
        assertNotNull(r.url ?: r.error)
        assertNull(r2.url)
        assertTrue(r2.error.contains("timestamp"))
    }

    // live-m3u / iptv-list 真机形态：全址 PLTV 模板，占位无 $ 的 {(b)…}
    // 真机曾报「回看模板格式不认识（全址型）」无残留片段（fill 抛异常路径，
    // JVM 正则版能过、安卓 ICU 正则版抛）——fill 已改手扫，此形态必须拼出。
    @Test
    fun liveM3uNoDollarFullAddress() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="CCTV1" tvg-name="CCTV-1综合" catchup="default" catchup-source="http://10.255.128.136/PLTV/88888888/224/3221225633/10000100000000060000000000000170_0.smil/index.m3u8?fmt=ts2hls&playseek={(b)yyyyMMddHHmmss}-{(e)yyyyMMddHHmmss}" group-title="央视频道",CCTV-1综合
            http://10.255.128.136/PLTV/88888888/224/3221225633/10000100000000060000000000000170_0.smil/index.m3u8?fmt=ts2hls
        """.trimIndent()
        val r = buildFirst(m3u)
        assertEquals(
            "http://10.255.128.136/PLTV/88888888/224/3221225633/10000100000000060000000000000170_0.smil/index.m3u8?fmt=ts2hls&playseek=20261215092100-20261215101200",
            r.url
        )
    }

    // rtsp 全址模板 + URL 编码占位 + duration:0 不许抛异常
    @Test
    fun hostileTemplatesNeverThrow() {
        val live = "http://example.com/PLTV/a/index.m3u8?fmt=ts2hls"
        val rtsp = Catchup.build(
            live, "default",
            "rtsp://61.135.88.136/TVOD/88888892/224/1/a_0.smil?playseek={(b)yyyyMMddHHmmss}-{(e)yyyyMMddHHmmss}",
            begin, end, tz
        )
        assertEquals(
            "rtsp://61.135.88.136/TVOD/88888892/224/1/a_0.smil?playseek=20261215092100-20261215101200",
            rtsp.url
        )
        val encoded = Catchup.build(
            live, "default",
            "http://example.com/TVOD/a.m3u8?playseek=%24%7B(b)yyyyMMddHHmmss%7D-%24%7B(e)yyyyMMddHHmmss%7D",
            begin, end, tz
        )
        assertEquals(
            "http://example.com/TVOD/a.m3u8?playseek=20261215092100-20261215101200",
            encoded.url
        )
        val div0 = Catchup.build(
            live, "default",
            "http://example.com/a?st={utc}&duration={duration:0}", begin, end, tz
        )
        assertEquals("http://example.com/a?st=$begin&duration=${end - begin}", div0.url)
        // 截断模板 + PLTV 直播：走 playseek 兜底能播；无 PLTV 时
        // 报错必须带片段，不许无声失败
        val truncated = Catchup.build(
            live, "default",
            "http://example.com/a?playseek={(b)yyyyMMddHHmmss", begin, end, tz
        )
        assertEquals("$live&playseek=20261215092100-20261215101200", truncated.url)
        val truncatedNoPltv = Catchup.build(
            "http://example.com/live/a.m3u8", "default",
            "http://example.com/a?playseek={(b)yyyyMMddHHmmss", begin, end, tz
        )
        assertNull(truncatedNoPltv.url)
        assertTrue(truncatedNoPltv.error.contains("(b)"))
    }

    // iptv-list 合并源：全址模板形态未知/认不出时，PLTV 直播地址
    // 直接 playseek 兜底，能播优先于认模板，不许报「不认识」。
    @Test
    fun unrecognizedTemplateFallsBackToPltv() {
        val live =
            "http://10.255.128.136/PLTV/88888888/224/3221225633/a_0.smil/index.m3u8?fmt=ts2hls"
        val weird = Catchup.build(
            live, "default",
            "http://10.255.128.136/PLTV/88888888/224/3221225633/a_0.smil/index.m3u8?fmt=ts2hls&playseek={timestamp:}",
            begin, end, tz
        )
        assertEquals("$live&playseek=20261215092100-20261215101200", weird.url)
        // 占位已被预填成具体日期 / $日期方言：换成本节目时间
        val prefilled = Catchup.build(
            live, "default",
            "http://10.255.128.136/PLTV/88888888/224/3221225633/a_0.smil/index.m3u8?fmt=ts2hls&playseek=20200101000000-20200101010000",
            begin, end, tz
        )
        assertEquals("$live&playseek=20261215092100-20261215101200", prefilled.url)
        val dollarDate = Catchup.build(
            live, "default",
            "http://10.255.128.136/PLTV/88888888/224/3221225633/a_0.smil/index.m3u8?fmt=ts2hls&playseek=${'$'}20200101000000-${'$'}20200101010000",
            begin, end, tz
        )
        assertEquals("$live&playseek=20261215092100-20261215101200", dollarDate.url)
        // 无引号 catchup-source 属性（空格/逗号为界）也要抓到
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-name="CCTV1" catchup=default catchup-source=http://10.255.128.136/PLTV/88888888/224/1/a_0.smil/index.m3u8?fmt=ts2hls&playseek={(b)yyyyMMddHHmmss}-{(e)yyyyMMddHHmmss} group-title="央视",CCTV-1综合
            http://10.255.128.136/PLTV/88888888/224/1/a_0.smil/index.m3u8?fmt=ts2hls
        """.trimIndent()
        assertEquals(
            "http://10.255.128.136/PLTV/88888888/224/1/a_0.smil/index.m3u8?fmt=ts2hls&playseek=20261215092100-20261215101200",
            buildFirst(m3u).url
        )
    }

    // 多源合并：带模板那条不能被无模板条冲掉
    @Test
    fun mergeKeepsCatchupEntry() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-name="CCTV6" group-title="央视",CCTV-6 电影频道
            udp://239.1.1.1:1234
            #EXTINF:-1 tvg-name="CCTV6" group-title="央视" catchup="default" catchup-source="http://61.135.88.136/TVOD/88888892/224/1/a_0.smil/index.m3u8?playseek=${'$'}{(b)yyyyMMddHHmmss}-${'$'}{(e)yyyyMMddHHmmss}",CCTV-6 电影频道
            http://example.com/PLTV/cctv6/index.m3u8
        """.trimIndent()
        val ch = M3uParser.parse(m3u).channels.first()
        assertTrue(ch.catchupSource.contains("TVOD"))
        assertEquals(2, ch.uris.size)
        assertEquals(
            "http://61.135.88.136/TVOD/88888892/224/1/a_0.smil/index.m3u8?playseek=20261215092100-20261215101200",
            buildFirst(m3u).url
        )
    }

    // 辽宁地方台同组同名新旧两线（不同频道ID）：全保留为多线路，
    // 新线第一；真机曾只剩一条旧标清线。
    @Test
    fun liaoningSameNameKeepsNewAndOldLines() {
        fun entry(name: String, id: String) =
            "#EXTINF:-1 tvg-id=\"$name\" tvg-name=\"$name\" catchup=\"default\" " +
            "catchup-source=\"http://10.255.128.136/PLTV/88888888/224/1/$id/index.m3u8?fmt=ts2hls&playseek={(b)yyyyMMddHHmmss}-{(e)yyyyMMddHHmmss}\" " +
            "group-title=\"辽宁地方\",$name\n" +
            "http://10.255.128.136/PLTV/88888888/224/1/$id/index.m3u8?fmt=ts2hls"
        val pairs = listOf(
            "辽宁都市" to ("801420" to "00000217"),
            "辽宁体育" to ("801421" to "00000219"),
            "辽宁生活" to ("447161" to "00000220"),
            "辽宁北方" to ("713343" to "00000222"),
        )
        val m3u = "#EXTM3U\n" + pairs.joinToString("\n") { (name, ids) ->
            entry(name, ids.first) + "\n" + entry(name, ids.second)
        }
        val channels = M3uParser.parse(m3u).channels
        assertEquals(4, channels.size)
        for ((name, ids) in pairs) {
            val ch = channels.first { it.name == name }
            assertEquals("$name 应保留2线", 2, ch.uris.size)
            assertTrue(ch.uris[0].contains(ids.first))
            assertTrue(ch.uris[1].contains(ids.second))
        }
        // 合并层同样不丢线
        val merged = Subscriptions.mergeChannels(listOf(channels))
        assertEquals(2, merged.first { it.name == "辽宁都市" }.uris.size)
    }
}
