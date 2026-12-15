package com.lizongying.mytv0

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoQualityTest {
    @Test fun tiers() {
        assertEquals("720×576 标清", VideoQuality.label(720, 576))
        assertEquals("1920×1080 高清", VideoQuality.label(1920, 1080))
        assertEquals("1280×720 高清", VideoQuality.label(1280, 720))
        assertEquals("3840×2160 4K", VideoQuality.label(3840, 2160))
        assertEquals("", VideoQuality.label(0, 0))
        assertEquals("", VideoQuality.label(-1, 1080))
    }
}
