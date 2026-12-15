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
"宜佳购物" to "辽宁宜佳购物",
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
