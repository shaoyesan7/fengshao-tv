package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiViewTest {

    @Test
    fun layout2And4() {
        val two = MultiView.layout(2)
        assertEquals(2, two.size)
        assertEquals(0.5f, two[0].width, 0.001f)
        assertEquals(1f, two[0].height, 0.001f)
        assertEquals(0.5f, two[1].left, 0.001f)
        val four = MultiView.layout(4)
        assertEquals(4, four.size)
        assertEquals(0.5f, four[3].left, 0.001f)
        assertEquals(0.5f, four[3].top, 0.001f)
        // Unknown counts fall back to 2.
        assertEquals(2, MultiView.layout(3).size)
    }

    @Test
    fun soundFollowsSelected() {
        val s = MultiView.State(4, 10, 100)
        assertEquals(listOf(1f, 0f, 0f, 0f), s.volumes())
        assertTrue(s.select(2))
        assertEquals(listOf(0f, 0f, 1f, 0f), s.volumes())
        assertFalse(s.select(4))
        assertEquals(2, s.selected)
    }

    @Test
    fun toggleCountKeepsSelectionValid() {
        val s = MultiView.State(4, 0, 100)
        s.select(3)
        assertEquals(2, s.toggleCount())
        assertEquals(1, s.selected)
        assertEquals(listOf(0f, 1f), s.volumes())
        assertEquals(4, s.toggleCount())
    }

    @Test
    fun toggleLabelShowsTargetCount() {
        // Touch button (phones have no menu key) labels the count it switches to.
        assertEquals("4画面", MultiView.toggleLabel(2))
        assertEquals("2画面", MultiView.toggleLabel(4))
    }

    @Test
    fun perCellChannelWrap() {
        val s = MultiView.State(2, 0, 10)
        // Cells start at consecutive channels.
        assertEquals(listOf(0, 1), s.channels.take(2))
        assertEquals(9, s.changeChannel(-1, 10))
        assertEquals(0, s.changeChannel(1, 10))
        // Other cell untouched.
        assertEquals(1, s.channels[1])
        s.select(1)
        assertEquals(2, s.changeChannel(1, 10))
        assertEquals(2, s.fullscreenChannel())
    }

    @Test
    fun startChannelWraps() {
        val s = MultiView.State(4, 9, 10)
        assertEquals(listOf(9, 0, 1, 2), s.channels)
    }

    @Test
    fun resumeAfterMultiView() {
        // Live paused in multi-view (READY) must replay fresh to live edge,
        // not prepare()-only (frozen frame, no sound regression).
        assertEquals(MultiView.ResumeAction.REPLAY_CURRENT,
            MultiView.resumeAction(3, hasModel = true, isCatchup = false))
        assertEquals(MultiView.ResumeAction.REPLAY_CURRENT,
            MultiView.resumeAction(1, hasModel = true, isCatchup = false))
        // Catchup keeps position while ready/buffering.
        assertEquals(MultiView.ResumeAction.PLAY_ONLY,
            MultiView.resumeAction(3, hasModel = true, isCatchup = true))
        assertEquals(MultiView.ResumeAction.PLAY_ONLY,
            MultiView.resumeAction(2, hasModel = true, isCatchup = true))
        // Catchup idle/ended must replay.
        assertEquals(MultiView.ResumeAction.REPLAY_CURRENT,
            MultiView.resumeAction(4, hasModel = true, isCatchup = true))
        // No model: plain prepare+play.
        assertEquals(MultiView.ResumeAction.PREPARE_AND_PLAY,
            MultiView.resumeAction(1, hasModel = false, isCatchup = false))
    }

    @Test
    fun pickerPickIntoSelectedCell() {
        val s = MultiView.State(4, 0, 100)
        // Picking without the picker open does nothing.
        assertFalse(s.pickChannel(50, 100))
        s.select(2)
        s.openPicker()
        assertTrue(s.pickerOpen)
        assertFalse(s.pickChannel(100, 100))
        assertTrue(s.pickerOpen)
        assertTrue(s.pickChannel(50, 100))
        assertFalse(s.pickerOpen)
        assertEquals(50, s.channels[2])
        // Other cells untouched; marking finds the playing cell.
        assertEquals(listOf(2), s.cellsPlaying(50))
        assertEquals(listOf(0), s.cellsPlaying(0))
        // Same channel in two cells marks both; hidden cells not marked.
        s.openPicker(); s.select(0); assertTrue(s.pickChannel(50, 100))
        assertEquals(listOf(0, 2), s.cellsPlaying(50))
        s.toggleCount()
        assertEquals(listOf(0), s.cellsPlaying(50))
        s.openPicker(); s.closePicker(); assertFalse(s.pickerOpen)
    }

    @Test
    fun pickerGroupFilter() {
        // iptv-list shape: groups repeat non-contiguously, some channels ungrouped.
        val channelGroups = listOf("央视频道", "央视频道", "卫视", "", "辽宁", "卫视", "体育")
        assertEquals(
            listOf("央视频道", "卫视", "全部频道", "辽宁", "体育"),
            MultiView.groups(channelGroups)
        )
        assertEquals(listOf(2, 5), MultiView.indicesInGroup(channelGroups, "卫视"))
        assertEquals(listOf(3), MultiView.indicesInGroup(channelGroups, "全部频道"))
        assertEquals(emptyList<Int>(), MultiView.indicesInGroup(channelGroups, "不存在"))
        // Default group = group of the cell's current channel.
        assertEquals(0, MultiView.groupIndexOf(channelGroups, 1))
        assertEquals(3, MultiView.groupIndexOf(channelGroups, 4))
        assertEquals(2, MultiView.groupIndexOf(channelGroups, 3))
        assertEquals(0, MultiView.groupIndexOf(channelGroups, 99))
        assertEquals(0, MultiView.groupIndexOf(emptyList(), 0))
        // Every channel appears in exactly one group filter.
        val all = MultiView.groups(channelGroups)
            .flatMap { MultiView.indicesInGroup(channelGroups, it) }
        assertEquals(channelGroups.indices.toSet(), all.toSet())
        assertEquals(channelGroups.size, all.size)
    }

    @Test
    fun tapGestures() {
        assertEquals(MultiView.TapAction.SELECT, MultiView.tapAction(false, false, 10_000))
        assertEquals(MultiView.TapAction.OPEN_PICKER, MultiView.tapAction(true, false, 10_000))
        assertEquals(MultiView.TapAction.FULLSCREEN, MultiView.tapAction(true, true, 200))
        assertEquals(MultiView.TapAction.FULLSCREEN, MultiView.tapAction(false, true, 399))
        assertEquals(MultiView.TapAction.OPEN_PICKER, MultiView.tapAction(true, true, 400))
    }
}
