package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyMapTest {

    @Test
    fun normalPlaybackKeys() {
        val c = KeyMap.Context.NORMAL
        assertEquals(KeyMap.Action.SHOW_QUICK_BAR, KeyMap.decide(c, KeyMap.Key.OK))
        assertEquals(KeyMap.Action.SHOW_CHANNELS, KeyMap.decide(c, KeyMap.Key.LEFT))
        assertEquals(KeyMap.Action.SHOW_PROGRAM, KeyMap.decide(c, KeyMap.Key.RIGHT))
        assertEquals(KeyMap.Action.SHOW_SETTING, KeyMap.decide(c, KeyMap.Key.MENU))
        assertEquals(KeyMap.Action.CHANNEL_UP, KeyMap.decide(c, KeyMap.Key.UP))
        assertEquals(KeyMap.Action.CHANNEL_DOWN, KeyMap.decide(c, KeyMap.Key.DOWN))
        assertEquals(KeyMap.Action.CLOSE_PANEL, KeyMap.decide(c, KeyMap.Key.BACK))
    }

    @Test
    fun panelsDoNotTriggerEachOther() {
        // 频道列表/节目单内左右是内部焦点，不开节目单/设置。
        for (c in listOf(KeyMap.Context.MENU, KeyMap.Context.PROGRAM)) {
            assertEquals(KeyMap.Action.PASS_THROUGH, KeyMap.decide(c, KeyMap.Key.LEFT))
            assertEquals(KeyMap.Action.PASS_THROUGH, KeyMap.decide(c, KeyMap.Key.RIGHT))
            assertEquals(KeyMap.Action.PASS_THROUGH, KeyMap.decide(c, KeyMap.Key.OK))
            assertEquals(KeyMap.Action.CLOSE_PANEL, KeyMap.decide(c, KeyMap.Key.BACK))
        }
        assertEquals(
            KeyMap.Action.HIDE_SETTING,
            KeyMap.decide(KeyMap.Context.SETTING, KeyMap.Key.MENU),
        )
    }

    @Test
    fun quickBarKeys() {
        val c = KeyMap.Context.QUICK_BAR
        assertEquals(KeyMap.Action.QUICK_MOVE_LEFT, KeyMap.decide(c, KeyMap.Key.LEFT))
        assertEquals(KeyMap.Action.QUICK_MOVE_RIGHT, KeyMap.decide(c, KeyMap.Key.RIGHT))
        assertEquals(KeyMap.Action.QUICK_CONFIRM, KeyMap.decide(c, KeyMap.Key.OK))
        assertEquals(KeyMap.Action.CLOSE_PANEL, KeyMap.decide(c, KeyMap.Key.BACK))
    }

    @Test
    fun multiViewKeysUnchanged() {
        val c = KeyMap.Context.MULTI
        assertEquals(KeyMap.Action.MULTI_PICKER, KeyMap.decide(c, KeyMap.Key.OK))
        assertEquals(KeyMap.Action.MULTI_TOGGLE_COUNT, KeyMap.decide(c, KeyMap.Key.MENU))
        assertEquals(KeyMap.Action.MULTI_CHANNEL_UP, KeyMap.decide(c, KeyMap.Key.UP))
        assertEquals(KeyMap.Action.EXIT_MULTI, KeyMap.decide(c, KeyMap.Key.BACK))
        assertEquals(
            KeyMap.Action.CLOSE_PICKER,
            KeyMap.decide(KeyMap.Context.MULTI_PICKER, KeyMap.Key.BACK),
        )
        assertEquals(
            KeyMap.Action.PASS_THROUGH,
            KeyMap.decide(KeyMap.Context.MULTI_PICKER, KeyMap.Key.LEFT),
        )
    }

    @Test
    fun legendCoversMainKeys() {
        for (word in listOf("OK键", "左键", "右键", "菜单键", "上/下键", "返回键", "多画面")) {
            assertTrue(word, KeyMap.LEGEND.contains(word))
        }
    }
}
