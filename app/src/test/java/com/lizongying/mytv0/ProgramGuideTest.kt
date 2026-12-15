package com.lizongying.mytv0

import com.lizongying.mytv0.data.EPG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ProgramGuideTest {

    private fun ts(day: Int, hour: Int, min: Int = 0): Int {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"))
        cal.set(2026, Calendar.DECEMBER, day, hour, min, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return (cal.timeInMillis / 1000).toInt()
    }

    @Test
    fun dedupeSameTimeVariants() {
        // 真机截图形态：同时间同节目两种标题写法各一条
        val list = listOf(
            EPG("星推荐", ts(15, 12, 23), ts(15, 12, 39)),
            EPG("星推荐-2026年12月-14", ts(15, 12, 23), ts(15, 12, 39)),
            EPG("多喜一家人(17)", ts(15, 12, 39), ts(15, 13, 29)),
            EPG("多喜一家人17/34", ts(15, 12, 39), ts(15, 13, 29)),
            EPG("插花", ts(15, 13, 29), ts(15, 13, 34)),
        )
        val out = ProgramGuide.dedupe(list)
        assertEquals(3, out.size)
        assertEquals("星推荐", out[0].title)
        assertEquals("多喜一家人(17)", out[1].title)
    }

    @Test
    fun dedupeKeepsDifferentProgramsSameTime() {
        val list = listOf(
            EPG("新闻联播", ts(15, 19), ts(15, 19, 30)),
            EPG("天气预报", ts(15, 19), ts(15, 19, 5)),
        )
        assertEquals(2, ProgramGuide.dedupe(list).size)
    }

    @Test
    fun daysGroupingAndLabels() {
        // 2026-12-15 是周二（真机截图实证）
        val list = listOf(
            EPG("a", ts(14, 23), ts(15, 0, 30)),
            EPG("b", ts(15, 9), ts(15, 10)),
            EPG("c", ts(15, 20), ts(15, 21)),
            EPG("d", ts(16, 9), ts(16, 10)),
        )
        val buckets = ProgramGuide.days(list)
        assertEquals(3, buckets.size)
        assertEquals("周一", buckets[0].label)
        assertEquals("12-14", buckets[0].dateLabel)
        assertEquals(0, buckets[0].firstIndex)
        assertEquals("周二", buckets[1].label)
        assertEquals("12-15", buckets[1].dateLabel)
        assertEquals(1, buckets[1].firstIndex)
        assertEquals(3, buckets[2].firstIndex)
        assertEquals(1, ProgramGuide.todayBucketIndex(buckets, ts(15, 13).toLong()))
    }

    @Test
    fun currentIndexAndProgram() {
        val list = listOf(
            EPG("past", ts(15, 9), ts(15, 10)),
            EPG("now", ts(15, 10), ts(15, 11)),
            EPG("future", ts(15, 11), ts(15, 12)),
        )
        val now = ts(15, 10, 30).toLong()
        assertEquals(1, ProgramGuide.currentIndex(list, now))
        assertEquals("now", ProgramGuide.currentProgram(list, now)?.title)
        assertEquals(ProgramGuide.State.PAST, ProgramGuide.state(list[0], now))
        assertEquals(ProgramGuide.State.NOW, ProgramGuide.state(list[1], now))
        assertEquals(ProgramGuide.State.FUTURE, ProgramGuide.state(list[2], now))
        // 全播完定位最后一条，无正在播节目
        assertEquals(2, ProgramGuide.currentIndex(list, ts(15, 23).toLong()))
        assertNull(ProgramGuide.currentProgram(list, ts(15, 23).toLong()))
        assertEquals(-1, ProgramGuide.currentIndex(emptyList(), now))
    }
}
