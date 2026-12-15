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
        assertEquals(4, merged.size)
        val cctv1 = merged.first { it.name == "CCTV1" && it.group == "央视" }
        assertEquals(listOf("http://a/1", "http://b/1"), cctv1.uris)
        assertEquals("CCTV1", cctv1.tvgId)
        assertEquals("http://b/catchup", cctv1.catchupSource)
        // order: first subscription first
        assertEquals("辽宁卫视", merged[1].name)
        assertEquals("湖南卫视", merged[3].name)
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
                EPG("太远", (now + 4 * 24 * 3600).toInt(), (now + 4 * 24 * 3600 + 60).toInt()),
            ),
            "辽宁卫视" to listOf(EPG("辽宁新闻", now.toInt(), (now + 600).toInt())),
        )
        val merged = Subscriptions.mergeEpg(listOf(feed1, feed2), now)
        assertEquals(listOf("新闻联播", "晚间新闻"), merged["CCTV1"]!!.map { it.title })
        assertEquals(1, merged["辽宁卫视"]!!.size)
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
}
