package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoRefreshTest {

    private val defaultEpg = "https://live.fanmingming.cn/e.xml"

    @Test
    fun epgRefreshesEvenWhenAutoLoadOff() {
        // The reported bug: switch off -> guide never updated.
        val plan = AutoRefresh.plan(false, "http://192.168.123.2:8510/playlist.m3u",
            listOf("http://192.168.123.2:8510/epg.xml"))
        assertFalse(plan.refreshSubscription)
        assertTrue(plan.refreshEpg)
    }

    @Test
    fun subscriptionRefreshNeedsSwitchAndHttpUrl() {
        assertTrue(AutoRefresh.plan(true, "http://a/b.m3u", emptyList()).refreshSubscription)
        assertFalse(AutoRefresh.plan(true, "", emptyList()).refreshSubscription)
        assertFalse(AutoRefresh.plan(true, null, emptyList()).refreshSubscription)
        assertFalse(AutoRefresh.plan(true, "file:///sdcard/a.m3u", emptyList()).refreshSubscription)
        assertFalse(AutoRefresh.plan(true, "http://a/b.m3u", emptyList()).refreshEpg)
    }

    @Test
    fun migrationFlipsOldDefaultOnce() {
        assertEquals(true, AutoRefresh.migratedAutoLoad(alreadyMigrated = false))
        assertNull(AutoRefresh.migratedAutoLoad(alreadyMigrated = true))
    }

    @Test
    fun userEpgWinsOverPlaylistHeader() {
        assertEquals(
            listOf("http://192.168.123.2:8510/epg.xml", "https://other/e.xml"),
            AutoRefresh.epgCandidates(
                "http://192.168.123.2:8510/epg.xml", "https://other/e.xml", defaultEpg
            )
        )
    }

    @Test
    fun untouchedDefaultDoesNotShadowPlaylistEpg() {
        assertEquals(
            listOf("https://playlist/e.xml", defaultEpg),
            AutoRefresh.epgCandidates(defaultEpg, "https://playlist/e.xml", defaultEpg)
        )
        assertEquals(
            listOf(defaultEpg),
            AutoRefresh.epgCandidates(defaultEpg, null, defaultEpg)
        )
        assertEquals(
            emptyList<String>(),
            AutoRefresh.epgCandidates("", "  ", defaultEpg)
        )
    }

    @Test
    fun backgroundRefreshRejectsNonPlaylistBodies() {
        assertTrue(AutoRefresh.looksLikePlaylist("#EXTM3U\n#EXTINF:-1,CCTV1\nhttp://a/1"))
        assertTrue(AutoRefresh.looksLikePlaylist("央视,#genre#\nCCTV1,http://a/1"))
        assertTrue(AutoRefresh.looksLikePlaylist("[{\"name\":\"CCTV1\"}]"))
        assertFalse(AutoRefresh.looksLikePlaylist(""))
        assertFalse(AutoRefresh.looksLikePlaylist("<html><body>404 Not Found</body></html>"))
        assertFalse(AutoRefresh.looksLikePlaylist("{\"error\":\"bad token\"}"))
    }

    @Test
    fun duplicateGuideFetchIsThrottled() {
        val min = 30 * 60 * 1000L
        assertTrue(AutoRefresh.shouldFetchEpg(1_000_000, 0, min))
        assertFalse(AutoRefresh.shouldFetchEpg(1_000_000 + min - 1, 1_000_000, min))
        assertTrue(AutoRefresh.shouldFetchEpg(1_000_000 + min, 1_000_000, min))
    }
}
