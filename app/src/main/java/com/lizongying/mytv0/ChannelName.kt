package com.lizongying.mytv0

/**
* 频道名归一化（纯逻辑）：同台在不同源里分组/名字/tvg-id 写法
* 不一时仍合并成一条多线路，不出现两个条目。
*
* 真机实证（2026-12-15）：宜佳购物、辽宁教育青少、辽宁体育各
* 出现两个条目——辽宁地方组 vs ☘️辽宁频道组、辽宁青少 vs
* 辽宁教育青少、宜佳购物 vs 辽宁宜佳购物、tvg-id 辽宁体育休闲
* vs 辽宁体育。旧合并键「组+名」全漏。
*/
object ChannelName {

/** 已知同台异名 -> 规范名（显示也用规范名）。 */
private val ALIASES = mapOf(
"辽宁青少" to "辽宁教育青少",
"辽宁教育" to "辽宁教育青少",
"宜佳购物" to "辽宁宜佳购物",
"辽宁宜佳" to "辽宁宜佳购物",
"辽宁体育休闲" to "辽宁体育",
)

private val SUFFIXES = listOf("高清", "超清", "频道", "hd", "4k", "uhd")

/** 去空格/标点、去画质与「频道」后缀、小写。 */
fun normalize(raw: String): String {
var s = raw.trim().lowercase()
.replace(Regex("[\\s·・\\-—_()（）\\[\\]]"), "")
var changed = true
while (changed) {
changed = false
for (suffix in SUFFIXES) {
if (s.length > suffix.length && s.endsWith(suffix)) {
s = s.removeSuffix(suffix)
changed = true
}
}
}
return s
}

/** 归一化 + 别名映射后的合并键；空名返回空串。 */
fun key(raw: String): String {
val n = normalize(raw)
return ALIASES[n]?: n
}

/** 显示名：别名变体升级为规范名，其余原样（去首尾空格）。 */
fun displayName(raw: String): String {
val n = normalize(raw)
return ALIASES[n]?: raw.trim()
}
}

/**
 * 线路排序：合并后高清电信线排最前面、默认首选（用户定版）。
 * 电信 PLTV 线优先；同为电信线时新段 ID（高清线，如 801421）
 * 排在旧段 ID（标清线，如 000219）前面；组播/特殊协议垫底。
 * 同分保持原到达顺序（稳定排序）。
 */
object LineOrder {

    fun priority(url: String): Int {
        val u = url.lowercase()
        var score = 0
        if (u.contains("10.255.128.136")) score += 100
        if (u.contains("/pltv/")) score += 50
        // 电信 PLTV 地址里的频道数字 ID：新高清段远大于旧标清段。
        // 长数字串末 6 位即频道段号（801421 高清 / 000219 标清）。
        val id = Regex("""(\d{6,})_0\.smil""").find(u)?.groupValues?.get(1)
            ?.takeLast(6)?.toLongOrNull() ?: 0L
        score += when {
            id >= 400_000L -> 30
            id >= 100_000L -> 20
            id > 0L -> 10
            else -> 0
        }
        if (u.startsWith("rtp://") || u.startsWith("udp://")) score -= 50
        return score
    }

    fun sorted(uris: List<String>): List<String> =
        uris.distinct().sortedByDescending { priority(it) }
}
