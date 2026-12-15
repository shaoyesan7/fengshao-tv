package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickBarTest {

    @Test
    fun itemsCoverMainActions() {
        val items = QuickBar.items(isCatchup = false, lineIndex = 0, lineCount = 3, liked = false, softDecode = false)
        assertEquals(
            listOf(
                QuickBar.Action.CHANNELS, QuickBar.Action.PROGRAM,
                QuickBar.Action.MULTI_VIEW, QuickBar.Action.TIMESHIFT,
                QuickBar.Action.REWIND, QuickBar.Action.FAST_FORWARD,
                QuickBar.Action.FAVORITE, QuickBar.Action.LINE,
                QuickBar.Action.DECODE, QuickBar.Action.SETTING, QuickBar.Action.EXIT,
            ),
            items.map { it.action },
        )
        assertEquals("从头看", items[3].label)
        assertEquals("线路 1/3", items[7].label)
        assertEquals("收藏", items[6].label)
        assertEquals("硬解", items[8].label)
    }

    @Test
    fun itemsReflectCatchupAndSingleLine() {
        val items = QuickBar.items(isCatchup = true, lineIndex = 0, lineCount = 1, liked = true, softDecode = true)
        assertEquals("回直播", items[3].label)
        assertEquals("线路", items[7].label)
        assertEquals("已收藏", items[6].label)
        assertEquals("软解", items[8].label)
    }

    @Test
    fun focusMovesAndWraps() {
        assertEquals(1, QuickBar.moveFocus(0, 1, 8))
        assertEquals(0, QuickBar.moveFocus(7, 1, 8))
        assertEquals(7, QuickBar.moveFocus(0, -1, 8))
        assertEquals(0, QuickBar.moveFocus(3, 1, 0))
    }

    @Test
    fun nextLineCyclesOrRejects() {
        assertEquals(1, QuickBar.nextLine(0, 3))
        assertEquals(0, QuickBar.nextLine(2, 3))
        assertEquals(-1, QuickBar.nextLine(0, 1))
        assertEquals(-1, QuickBar.nextLine(0, 0))
    }

    @Test
    fun timeshiftPlans() {
        assertEquals(
            QuickBar.TimeshiftPlan.BACK_TO_LIVE,
            QuickBar.timeshiftPlan(isCatchup = true, hasCurrentProgram = true, hasCatchup = true),
        )
        assertEquals(
            QuickBar.TimeshiftPlan.PLAY_CURRENT_FROM_START,
            QuickBar.timeshiftPlan(isCatchup = false, hasCurrentProgram = true, hasCatchup = true),
        )
        assertEquals(
            QuickBar.TimeshiftPlan.NO_PROGRAM,
            QuickBar.timeshiftPlan(isCatchup = false, hasCurrentProgram = false, hasCatchup = true),
        )
        assertEquals(
            QuickBar.TimeshiftPlan.NO_CATCHUP,
            QuickBar.timeshiftPlan(isCatchup = false, hasCurrentProgram = true, hasCatchup = false),
        )
    }

    @Test
    fun seekAndLineStayOpenOthersClose() {
        assertFalse(QuickBar.closesAfter(QuickBar.Action.REWIND))
        assertFalse(QuickBar.closesAfter(QuickBar.Action.FAST_FORWARD))
        assertFalse(QuickBar.closesAfter(QuickBar.Action.LINE))
        assertTrue(QuickBar.closesAfter(QuickBar.Action.CHANNELS))
        assertTrue(QuickBar.closesAfter(QuickBar.Action.MULTI_VIEW))
        assertTrue(QuickBar.closesAfter(QuickBar.Action.SETTING))
    }

    @Test
    fun stateAutoHideAndTouchResets() {
        val s = QuickBar.State()
        s.show(now = 0, itemCount = 11)
        assertTrue(s.visible)
        assertFalse(s.tick(QuickBar.HIDE_MS - 1))
        // 操作重置计时
        s.move(1, 11, now = QuickBar.HIDE_MS - 1)
        assertEquals(1, s.focusIndex)
        assertFalse(s.tick(QuickBar.HIDE_MS + 100))
        assertTrue(s.tick(QuickBar.HIDE_MS - 1 + QuickBar.HIDE_MS))
        assertFalse(s.visible)
    }
}
