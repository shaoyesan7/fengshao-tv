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
        // Empty cell has no sound even when selected.
        assertEquals(listOf(0f, 0f, 0f, 0f), s.volumes())
        assertFalse(s.select(4))
        assertEquals(2, s.selected)
    }

    @Test
    fun toggleCountKeepsSelectionValid() {
        val s = MultiView.State(4, 0, 100)
        s.select(3)
        assertEquals(2, s.toggleCount())
        assertEquals(1, s.selected)
        assertEquals(listOf(0f, 0f), s.volumes()) // cell1 still empty
        assertEquals(4, s.toggleCount())
    }

    @Test
    fun emptyCellsWaitForPick() {
        val s = MultiView.State(2, 5, 100)
        assertEquals(5, s.channels[0])
        assertTrue(s.isEmpty(1))
        // Expanding to 4: new cells empty, not auto-filled.
        assertEquals(4, s.toggleCount())
        assertTrue(s.isEmpty(2)); assertTrue(s.isEmpty(3))
        // Tap on empty cell opens picker even if unselected / double-tapped.
        assertEquals(MultiView.TapAction.OPEN_PICKER,
            MultiView.tapAction(false, false, 10_000, cellEmpty = true))
        assertEquals(MultiView.TapAction.OPEN_PICKER,
            MultiView.tapAction(true, true, 100, cellEmpty = true))
        // Pick into empty cell, shrink and re-expand: new cells reset empty.
        s.select(2); s.openPicker(); assertTrue(s.pickChannel(7, 100))
        assertEquals(7, s.channels[2])
        s.toggleCount(); s.toggleCount()
        assertTrue(s.isEmpty(2)); assertTrue(s.isEmpty(3))
        assertEquals(emptyList<Int>(), s.cellsPlaying(MultiView.EMPTY))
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
        // Only cell0 auto-plays the current channel; cell1 waits empty.
        assertEquals(listOf(0, MultiView.EMPTY), s.channels.take(2))
        assertEquals(9, s.changeChannel(-1, 10))
        assertEquals(0, s.changeChannel(1, 10))
        // Empty cell: up/down does not auto-fill.
        s.select(1)
        assertEquals(MultiView.EMPTY, s.changeChannel(1, 10))
        assertEquals(MultiView.EMPTY, s.fullscreenChannel())
        // Picking fills it; then wrap works.
        s.openPicker(); assertTrue(s.pickChannel(1, 10))
        assertEquals(2, s.changeChannel(1, 10))
        assertEquals(2, s.fullscreenChannel())
    }

    @Test
    fun startChannelWraps() {
        val s = MultiView.State(4, 9, 10)
        assertEquals(listOf(9, MultiView.EMPTY, MultiView.EMPTY, MultiView.EMPTY), s.channels)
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

    @Test
    fun n1DecodeDegrade() {
        // N1 (lowEnd): 2-view caps 720p, 4-view caps 480p/lowest bitrate.
        assertEquals(720, MultiView.decodeProfile(2, lowEnd = true).maxHeight)
        val four = MultiView.decodeProfile(4, lowEnd = true)
        assertEquals(480, four.maxHeight)
        assertTrue(four.forceLowestBitrate)
        assertTrue(four.targetBufferBytes < MultiView.decodeProfile(2, true).targetBufferBytes)
        // Phone: 2-view may stay 1080p.
        assertEquals(1080, MultiView.decodeProfile(2, lowEnd = false).maxHeight)
        // Low-end starts on backup SD line; single-line channels stay on 0.
        assertEquals(1, MultiView.startLine(2, lowEnd = true, lineCount = 3))
        assertEquals(0, MultiView.startLine(2, lowEnd = true, lineCount = 1))
        assertEquals(0, MultiView.startLine(4, lowEnd = false, lineCount = 3))
        // 1080p single-rendition line on N1 must degrade to next line...
        assertTrue(MultiView.shouldDegradeLine(2, true, 1080, lineIndex = 0, lineCount = 2, attempts = 0))
        assertTrue(MultiView.shouldDegradeLine(4, true, 720, lineIndex = 1, lineCount = 3, attempts = 1))
        // ...but SD line, last line, exhausted attempts, and phone 2-view do not.
        assertFalse(MultiView.shouldDegradeLine(2, true, 576, 1, 2, 0))
        assertFalse(MultiView.shouldDegradeLine(4, true, 1080, 2, 3, 0))
        assertFalse(MultiView.shouldDegradeLine(4, true, 1080, 0, 3, 2))
        assertFalse(MultiView.shouldDegradeLine(2, false, 1080, 0, 2, 0))
        // Error/no-frame fallback tries EVERY line once: backup start
        // 1 -> 2 -> 0 (1049 capped at 2 switches, HD line never reached).
        assertEquals(listOf(1, 2, 0), MultiView.lineOrder(1, 3))
        assertEquals(2, MultiView.nextLineAfterError(1, 3, 0))
        assertEquals(0, MultiView.nextLineAfterError(2, 3, 1))
        assertEquals(-1, MultiView.nextLineAfterError(0, 3, 2))
        assertEquals(1, MultiView.nextLineAfterError(0, 3, 0))
        assertEquals(-1, MultiView.nextLineAfterError(0, 1, 0))
        assertEquals(8_000L, MultiView.firstFrameTimeoutMs())
        // Black cell always explains itself.
        assertTrue(MultiView.loadingText("CCTV6", 1, 3).contains("线路 2/3"))
        assertTrue(MultiView.switchingText("线路 2 8 秒无画面", 2, 3).contains("换线路 3/3"))
        assertTrue(MultiView.failedText("CCTV6").contains("OK 选台"))
        // Staggered starts.
        assertEquals(0L, MultiView.startDelayMs(0))
        assertEquals(700L, MultiView.startDelayMs(1, 2))
        assertEquals(2400L, MultiView.startDelayMs(3, 4))
        // No first frame: rebind surface once, then line failover.
        assertTrue(MultiView.shouldRebindSurface(false, rebindUsed = false))
        assertFalse(MultiView.shouldRebindSurface(false, rebindUsed = true))
        assertFalse(MultiView.shouldRebindSurface(true, rebindUsed = false))
    }

    @Test
    fun spatialSelectionReachesEveryCell() {
        // 4-view: every cell reachable by DPAD from cell 0, clamped at edges.
        assertEquals(1, MultiView.moveSelection(0, 4, 1, 0))
        assertEquals(2, MultiView.moveSelection(0, 4, 0, 1))
        assertEquals(3, MultiView.moveSelection(1, 4, 0, 1))
        assertEquals(3, MultiView.moveSelection(2, 4, 1, 0))
        assertEquals(0, MultiView.moveSelection(0, 4, -1, -1))
        assertEquals(3, MultiView.moveSelection(3, 4, 1, 1))
        // 2-view: down stays (no bottom row), right/left switch cells.
        assertEquals(0, MultiView.moveSelection(0, 2, 0, 1))
        assertEquals(1, MultiView.moveSelection(0, 2, 1, 0))
        assertEquals(0, MultiView.moveSelection(1, 2, -1, 0))
    }
}
