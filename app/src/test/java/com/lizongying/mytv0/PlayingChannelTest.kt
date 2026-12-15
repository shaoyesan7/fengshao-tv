package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 静默刷新重建频道表后，正在播的频道必须被重新定位，
 * 否则位置重置到默认组，节目单显示别的台（风云足球 -> CCTV-4，
 * 重新选台才好）。
 */
class PlayingChannelTest {

    private fun id(group: String, name: String, title: String = name, tvgId: String = "") =
        PlayingChannel.Identity(group, name, title, tvgId)

    private val rebuilt = listOf(
        id("央视频道", "CCTV-1", tvgId = "CCTV1"),
        id("央视频道", "CCTV-4中文国际", tvgId = "CCTV4中文国际"),
        id("央视频道", "CCTV-风云足球", tvgId = "风云足球"),
        id("体育频道", "CCTV-风云足球", tvgId = "风云足球"),
        id("辽宁频道", "辽宁卫视", tvgId = "辽宁卫视"),
    )

    @Test
    fun findsPlayingChannelAfterRebuild() {
        // 刷新后顺序/索引变了，按身份找回风云足球那一条
        assertEquals(
            2,
            PlayingChannel.findIndex(
                id("央视频道", "CCTV-风云足球", tvgId = "风云足球"), rebuilt
            )
        )
        // 同名不同组：组别决定是哪一条，不串到体育组
        assertEquals(
            3,
            PlayingChannel.findIndex(
                id("体育频道", "CCTV-风云足球", tvgId = "风云足球"), rebuilt
            )
        )
    }

    @Test
    fun fallsBackToTvgIdAndUniqueName() {
        // 组名改了：tvg-id+名字仍能定位
        assertEquals(
            4,
            PlayingChannel.findIndex(
                id("地方台", "辽宁卫视", tvgId = "辽宁卫视"), rebuilt
            )
        )
        // 无 tvg-id、名字唯一
        assertEquals(
            0,
            PlayingChannel.findIndex(id("", "CCTV-1"), rebuilt)
        )
    }

    @Test
    fun ambiguousOrGoneReturnsMinusOne() {
        // 同名多组且无组别信息：宁可重置，不猜错台
        assertEquals(
            -1,
            PlayingChannel.findIndex(id("", "CCTV-风云足球"), rebuilt)
        )
        assertEquals(
            -1,
            PlayingChannel.findIndex(id("央视频道", "不存在的台"), rebuilt)
        )
        assertEquals(-1, PlayingChannel.findIndex(id("", ""), rebuilt))
    }
}
