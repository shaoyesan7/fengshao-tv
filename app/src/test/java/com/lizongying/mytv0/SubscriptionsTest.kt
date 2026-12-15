package com.lizongying.mytv0

import com.lizongying.mytv0.data.EPG
import com.lizongying.mytv0.data.Source
import com.lizongying.mytv0.data.TV
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionsTest {

    private fun tv(name: String, group: String, vararg uris: String, tvgId: String = "",
                   catchupSource: String = "", logo: String = "") = TV(
        name = name, title = name, group = group, uris = uris.toList(),
        tvgId = tvgId, catchupSource = catchupSource,
        catchup = if (catchupSource.isEmpty()) "" else "append", logo = logo,
    )

    @Test
    fun migrateLegacyConfigUrlFirst() {
        val out = Subscriptions.migrate(
            listOf(Source(uri = "http://b.example/list.m3u")),
            "http://a.example/list.m3u",
        )
        assertEquals(2, out.size)
        assertEquals("http://a.example/list.m3u", out[0].uri)
        assertTrue(out[0].enabled)
        // already present but disabled -> forced enabled, no duplicate
        val out2 = Subscriptions.migrate(
            listOf(Source(uri = "http://a.example/list.m3u", enabled = false)),
            "http://a.example/list.m3u",
        )
        assertEquals(1, out2.size)
        assertTrue(out2[0].enabled)
        // dedupe by uri
        val out3 = Subscriptions.migrate(
            listOf(
                Source(uri = "http://x/1"), Source(uri = "http://x/1"),
                Source(uri = " http://x/2 "),
            ), null,
        )
        assertEquals(listOf("http://x/1", "http://x/2"), out3.map { it.uri })
    }

    @Test
    fun mergeChannelsSameNameBecomesLines() {
        val merged = Subscriptions.mergeChannels(
            listOf(
                listOf(
                    tv("CCTV1", "央视", "http://a/1", tvgId = "CCTV1"),
                    tv("辽宁卫视", "卫视", "http://a/ln"),
                ),
                listOf(
                    tv("CCTV1", "央视", "http://b/1", "http://a/1",
                        catchupSource = "http://b/catchup"),
                    tv("CCTV1", "其他", "http://b/other"),
                    tv("湖南卫视", "卫视", "http://b/hn", logo = "http://b/hn.png"),
                ),
            )
        )
        // 同名不同分组也合一条（2026-12-15 三台重复条目修复）
        assertEquals(3, merged.size)
        val cctv1 = merged.first { it.name == "CCTV1" }
        assertEquals("央视", cctv1.group)
        assertEquals(listOf("http://a/1", "http://b/1", "http://b/other"), cctv1.uris)
        assertEquals("CCTV1", cctv1.tvgId)
        assertEquals("http://b/catchup", cctv1.catchupSource)
        // order: first subscription first
        assertEquals("辽宁卫视", merged[1].name)
        assertEquals("湖南卫视", merged[2].name)
    }

    @Test
    fun mergeChannelsLiaoningDuplicatesBecomeOne() {
        // 真机形态：分组不同 + 异名 + tvg-id 变体，三台各合一条多线。
        val merged = Subscriptions.mergeChannels(
            listOf(
                listOf(
                    tv("辽宁宜佳购物", "辽宁地方", "http://a/yijia", tvgId = "辽宁宜佳购物"),
                    tv("辽宁教育青少", "辽宁地方", "http://a/qingshao", tvgId = "辽宁教育青少"),
                    tv("辽宁体育", "辽宁地方", "http://a/tiyu-hd", tvgId = "辽宁体育休闲"),
                ),
                listOf(
                    tv("宜佳购物", "☘️辽宁频道", "http://b/yijia"),
                    tv("辽宁青少", "☘️辽宁频道", "http://b/qingshao", tvgId = "辽宁教育青少"),
                    tv("辽宁体育", "☘️辽宁频道", "http://b/tiyu", tvgId = "辽宁体育"),
                    tv("辽宁都市", "辽宁地方", "http://a/dushi"),
                ),
            )
        )
        assertEquals(4, merged.size)
        assertEquals(listOf("http://a/yijia", "http://b/yijia"),
            merged.first { it.name == "辽宁宜佳购物" }.uris)
        assertEquals(listOf("http://a/qingshao", "http://b/qingshao"),
            merged.first { it.name == "辽宁教育青少" }.uris)
        assertEquals(listOf("http://a/tiyu-hd", "http://b/tiyu"),
            merged.first { it.name == "辽宁体育" }.uris)
    }

    @Test
    fun mergeChannelsCapsLines() {
        val many = (1..30).map { tv("CCTV1", "央视", "http://x/$it") }
        val merged = Subscriptions.mergeChannels(listOf(many))
        assertEquals(1, merged.size)
        assertEquals(Subscriptions.MAX_LINES_PER_CHANNEL, merged[0].uris.size)
    }

    @Test
    fun mergeEpgDedupesAndClipsWindow() {
        val now = 1_700_000_000L
        val feed1 = mapOf(
            "CCTV1" to listOf(
                EPG("新闻联播", (now - 3600).toInt(), (now - 1800).toInt()),
                EPG("太旧", (now - 8 * 24 * 3600).toInt(), (now - 8 * 24 * 3600 + 60).toInt()),
            )
        )
        val feed2 = mapOf(
            "CCTV1" to listOf(
                EPG("新闻联播-2023年", (now - 3600).toInt(), (now - 1800).toInt()),
                EPG("晚间新闻", now.toInt(), (now + 1800).toInt()),
                EPG("太远", (now + 8 * 24 * 3600).toInt(), (now + 8 * 24 * 3600 + 60).toInt()),
            ),
            "辽宁卫视" to listOf(EPG("辽宁新闻", now.toInt(), (now + 600).toInt())),
        )
        val merged = Subscriptions.mergeEpg(listOf(feed1, feed2), now)
        assertEquals(listOf("新闻联播", "晚间新闻"), merged["CCTV1"]!!.map { it.title })
        assertEquals(1, merged["辽宁卫视"]!!.size)
    }

    @Test
    fun futurePreviewWindowSevenDays() {
        // 过去7天回看保留，未来预告扩到7天（原3天）
        assertEquals(7, Subscriptions.EPG_PAST_DAYS)
        assertEquals(7, Subscriptions.EPG_FUTURE_DAYS)
        val day = 24 * 3600L
        // 北京时间 2026-12-15 20:00
        val now = 1797336000L
        fun at(offsetDays: Long, title: String) = EPG(
            title,
            (now + offsetDays * day).toInt(),
            (now + offsetDays * day + 1800).toInt(),
        )
        val list = listOf(
            at(-8, "过去第8天"),
            at(-6, "过去第6天"),
            at(0, "今天"),
            at(3, "未来第3天"),
            at(4, "未来第4天"),
            at(6, "未来第6天"),
            at(7, "未来第7天整点外"),
            at(8, "未来第8天"),
        )
        val clipped = Subscriptions.clipWindow(list, now)
        assertEquals(
            listOf("过去第6天", "今天", "未来第3天", "未来第4天", "未来第6天"),
            clipped.map { it.title },
        )
        // 节目单日期列随数据走：未来第6天必须有自己的日期格
        val buckets = ProgramGuide.days(clipped)
        assertEquals(5, buckets.size)
        assertEquals(
            ProgramGuide.dayStart(now + 6 * day),
            buckets.last().dayStart,
        )
        // 合并层同窗口（多源池化后仍保留未来第6天）
        val merged = Subscriptions.mergeEpg(
            listOf(mapOf("CCTV1" to list)), now,
        )
        assertEquals(clipped.map { it.title }, merged["CCTV1"]!!.map { it.title })
    }

    @Test
    fun trimEpgToBudgetKeepsClosestToNow() {
        val now = 1_700_000_000L
        val programmes = mapOf(
            "A" to (0 until 100).map {
                EPG("节目$it", (now - it * 3600).toInt(), (now - it * 3600 + 1800).toInt())
            }
        )
        val cap = 2000L
        val trimmed = Subscriptions.trimEpgToBudget(programmes, now, cap)
        assertTrue(Subscriptions.estimateEpgBytes(trimmed) <= cap + 200)
        // the programme on now survives, the oldest is gone
        val titles = trimmed["A"]!!.map { it.title }
        assertTrue("节目0" in titles)
        assertTrue("节目99" !in titles)
        // under budget -> untouched
        assertEquals(programmes, Subscriptions.trimEpgToBudget(programmes, now, Long.MAX_VALUE))
    }

    @Test
    fun evictionPlanOldestFirst() {
        val files = listOf(
            Subscriptions.CacheFile("new", 100, 300),
            Subscriptions.CacheFile("old", 100, 100),
            Subscriptions.CacheFile("mid", 100, 200),
        )
        assertEquals(listOf("old"), Subscriptions.evictionPlan(files, 200))
        assertEquals(listOf("old", "mid"), Subscriptions.evictionPlan(files, 100))
        assertEquals(emptyList<String>(), Subscriptions.evictionPlan(files, 300))
        // count cap alone
        assertEquals(listOf("old", "mid"), Subscriptions.evictionPlan(files, Long.MAX_VALUE, 1))
    }

    @Test
    fun budgetNumbers() {
        assertEquals(50L * 1024 * 1024, Subscriptions.TOTAL_CACHE_CAP)
        assertTrue(
            Subscriptions.CHANNELS_CAP + Subscriptions.EPG_CAP +
                Subscriptions.LOGO_CAP <= Subscriptions.TOTAL_CACHE_CAP
        )
        assertEquals("50.0 MB", Subscriptions.formatBytes(Subscriptions.TOTAL_CACHE_CAP))
    }

    @Test
    fun enabledAndEpgUrls() {
        val subs = listOf(
            Source(uri = "http://a/list", enabled = true, epg = "http://a/e.xml, http://a/e2.xml"),
            Source(uri = "http://b/list", enabled = false, epg = "http://b/e.xml"),
            Source(uri = "http://a/list", enabled = true),
        )
        assertEquals(listOf("http://a/list"), Subscriptions.enabledUrls(subs))
        assertEquals(
            listOf("http://a/e.xml", "http://a/e2.xml"),
            Subscriptions.subscriptionEpgUrls(subs)
        )
    }

    @Test
    fun largeTableMergeAndEpgTrim() {
        // 8510-scale table (~2000 channels, backup line each) plus a
        // full guide: merge/trim must stay correct at this size --
        // this work now runs on IO, never on Main (N1 freeze fix).
        val main = (1..2000).map { i ->
            tv("频道$i", "分组${i % 30}", "http://a/$i", tvgId = "频道$i")
        }
        val backup = (1..2000).map { i ->
            tv("频道$i", "分组${i % 30}", "http://b/$i", tvgId = "频道$i")
        }
        val merged = Subscriptions.mergeChannels(listOf(main, backup))
        assertEquals(2000, merged.size)
        assertTrue(merged.all { it.uris.size == 2 })
        assertEquals("频道1", merged.first().name)
        assertEquals("频道2000", merged.last().name)

        val now = 1_700_000_000L
        val feed = (1..1000).associate { c ->
            "频道$c" to (0 until 200).map { k ->
                val begin = (now - 6 * 86400 + k * 3600).toInt()
                EPG("节目$k", begin, begin + 3600)
            }
        }
        val guide = Subscriptions.trimEpgToBudget(
            Subscriptions.mergeEpg(listOf(feed), now), now
        )
        assertEquals(1000, guide.size)
        assertTrue(guide.values.all { it.isNotEmpty() })
        assertTrue(
            Subscriptions.estimateEpgBytes(guide) <=
                Subscriptions.EPG_CAP + 1000 * 64
        )
    }
}
