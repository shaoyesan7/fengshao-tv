package com.lizongying.mytv0

import com.lizongying.mytv0.data.EPG
import java.util.Calendar
import java.util.TimeZone

/**
 * 节目单纯逻辑：去重、按日分组、当前节目定位。
 * 时区固定 Asia/Shanghai（EPG 与回看都按北京时间）。
 */
object ProgramGuide {

    enum class State { PAST, NOW, FUTURE }

    data class DayBucket(
        val dayStart: Long,      // 当天 00:00 epoch 秒
        val label: String,       // 周二
        val dateLabel: String,   // 12-15
        val firstIndex: Int,     // 该日在节目列表中的首条下标
    )

    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")
    private val weekLabels = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")

    fun state(epg: EPG, now: Long): State = when {
        epg.endTime <= now -> State.PAST
        epg.beginTime <= now -> State.NOW
        else -> State.FUTURE
    }

    /** 标题归一化核心：去掉日期后缀、集数写法差异，供去重比对。 */
    fun coreTitle(title: String): String {
        var t = title.trim()
        t = t.replace(Regex("-\\d{4}年.*$"), "")
        t = t.replace(Regex("-\\d{4}-.*$"), "")
        t = t.replace(Regex("\\(\\d+\\)$"), "")
        t = t.replace(Regex("\\d+/\\d+$"), "")
        return t.trim()
    }

    /**
     * 多源 EPG 重复去重：同开始时间且标题核心相同（或一方是另一方前缀）
     * 只留一条，优先留标题短的（干净的那条）。
     */
    fun dedupe(list: List<EPG>): List<EPG> {
        val sorted = list.sortedWith(compareBy({ it.beginTime }, { it.title.length }))
        val out = mutableListOf<EPG>()
        for (epg in sorted) {
            val dup = out.lastOrNull()?.let { prev ->
                prev.beginTime == epg.beginTime && run {
                    val a = coreTitle(prev.title)
                    val b = coreTitle(epg.title)
                    a == b || a.startsWith(b) || b.startsWith(a)
                }
            } == true
            if (!dup) out.add(epg)
        }
        return out
    }

    fun dayStart(epochSec: Long): Long {
        val cal = Calendar.getInstance(zone)
        cal.timeInMillis = epochSec * 1000
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis / 1000
    }

    /** 按节目开始日期分组，返回日期列（升序）。 */
    fun days(list: List<EPG>): List<DayBucket> {
        val buckets = mutableListOf<DayBucket>()
        var currentDay = Long.MIN_VALUE
        list.forEachIndexed { index, epg ->
            val d = dayStart(epg.beginTime.toLong())
            if (d != currentDay) {
                currentDay = d
                val cal = Calendar.getInstance(zone)
                cal.timeInMillis = d * 1000
                val label = weekLabels[cal.get(Calendar.DAY_OF_WEEK) - 1]
                val dateLabel = "%d-%02d".format(
                    cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)
                )
                buckets.add(DayBucket(d, label, dateLabel, index))
            }
        }
        return buckets
    }

    /** 当前节目下标；无正在播则取下一条；全播完取最后一条；空表 -1。 */
    fun currentIndex(list: List<EPG>, now: Long): Int {
        if (list.isEmpty()) return -1
        val idx = list.indexOfFirst { it.endTime > now }
        return if (idx >= 0) idx else list.lastIndex
    }

    fun currentProgram(list: List<EPG>, now: Long): EPG? =
        list.firstOrNull { it.beginTime <= now && it.endTime > now }

    /** 日期列中「今天」的位置；没有今天则取最接近的过去一天。 */
    fun todayBucketIndex(buckets: List<DayBucket>, now: Long): Int {
        if (buckets.isEmpty()) return -1
        val today = dayStart(now)
        val exact = buckets.indexOfFirst { it.dayStart == today }
        if (exact >= 0) return exact
        val past = buckets.indexOfLast { it.dayStart < today }
        return if (past >= 0) past else 0
    }
}
