package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuLayoutTest {
    @Test fun phoneLandscape() {
        // K60 landscape usable width ~2400px
        val w = MenuLayout.widths(2400, compact = false)
        assertEquals(456, w.groupPx)
        assertEquals(1032, w.listPx)
        assertTrue(w.groupPx + w.listPx < 2400 * 2 / 3)
    }

    @Test fun tvBox() {
        // N1 1080p
        val w = MenuLayout.widths(1920, compact = false)
        assertEquals(364, w.groupPx)
        assertEquals(825, w.listPx)
    }

    @Test fun compactIsNarrowerButStillReadable() {
        val normal = MenuLayout.widths(1920, compact = false)
        val compact = MenuLayout.widths(1920, compact = true)
        assertTrue(compact.listPx < normal.listPx)
        assertTrue(compact.groupPx < normal.groupPx)
    }

    @Test fun titleFitsFullChannelName() {
        // "CCTV-风云音乐" / "辽宁都市" etc. must fit on one line
        assertTrue(MenuLayout.titleCharsPerLine(false) >= 18)
        assertTrue(MenuLayout.titleCharsPerLine(true) >= 16)
    }

    @Test fun tinyScreenClamped() {
        val w = MenuLayout.widths(100, compact = false)
        assertTrue(w.listPx > 0 && w.groupPx > 0)
    }
}
