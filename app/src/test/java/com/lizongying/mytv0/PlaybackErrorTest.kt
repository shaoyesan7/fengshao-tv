package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackErrorTest {

    @Test
    fun deadLineRetriesTwiceThenNextLine() {
        // 辽宁移动单线死线形态：重试上限 2，不再拖 10 次。
        assertEquals(
            PlaybackError.Action.RETRY_SAME_LINE,
            PlaybackError.decide(isCatchup = false, retriesOnLine = 0, hasUntriedLine = true),
        )
        assertEquals(
            PlaybackError.Action.RETRY_SAME_LINE,
            PlaybackError.decide(isCatchup = false, retriesOnLine = 1, hasUntriedLine = true),
        )
        assertEquals(
            PlaybackError.Action.NEXT_LINE,
            PlaybackError.decide(isCatchup = false, retriesOnLine = 2, hasUntriedLine = true),
        )
    }

    @Test
    fun allLinesDeadShowsError() {
        assertEquals(
            PlaybackError.Action.SHOW_ERROR,
            PlaybackError.decide(isCatchup = false, retriesOnLine = 2, hasUntriedLine = false),
        )
        // 单线频道（辽宁移动）同样走完重试后显示错误页。
        assertEquals(-1, PlaybackError.nextUntriedLine(0, 1, setOf(0)))
    }

    @Test
    fun catchupFailureReturnsToLive() {
        assertEquals(
            PlaybackError.Action.RETRY_SAME_LINE,
            PlaybackError.decide(isCatchup = true, retriesOnLine = 1, hasUntriedLine = true),
        )
        assertEquals(
            PlaybackError.Action.BACK_TO_LIVE,
            PlaybackError.decide(isCatchup = true, retriesOnLine = 2, hasUntriedLine = true),
        )
    }

    @Test
    fun nextUntriedLineWrapsAndSkipsTried() {
        assertEquals(1, PlaybackError.nextUntriedLine(0, 3, setOf(0)))
        assertEquals(2, PlaybackError.nextUntriedLine(0, 3, setOf(0, 1)))
        // 手动切到最后一条时，备用线往前绕回来也要试。
        assertEquals(0, PlaybackError.nextUntriedLine(2, 3, setOf(2)))
        assertEquals(-1, PlaybackError.nextUntriedLine(2, 3, setOf(0, 1, 2)))
        assertEquals(-1, PlaybackError.nextUntriedLine(0, 0, emptySet()))
    }

    @Test
    fun errorStateKeysNotLocked() {
        // 错误页下上下换台、OK 快捷条、左键频道列表全可用。
        assertEquals(KeyMap.Action.CHANNEL_UP, PlaybackError.keyAction(KeyMap.Key.UP))
        assertEquals(KeyMap.Action.CHANNEL_DOWN, PlaybackError.keyAction(KeyMap.Key.DOWN))
        assertEquals(KeyMap.Action.SHOW_QUICK_BAR, PlaybackError.keyAction(KeyMap.Key.OK))
        assertEquals(KeyMap.Action.SHOW_CHANNELS, PlaybackError.keyAction(KeyMap.Key.LEFT))
        assertEquals(KeyMap.Action.SHOW_PROGRAM, PlaybackError.keyAction(KeyMap.Key.RIGHT))
    }
}
