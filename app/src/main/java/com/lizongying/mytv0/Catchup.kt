package com.lizongying.mytv0

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Builds a catch-up (回看) URL from an M3U catchup template.
 * Placeholders are replaced verbatim; nothing is re-encoded, because
 * PLTV/playseek servers reject re-shaped query strings (HTTP 400).
 */
object Catchup {

    /** url == null 时 error 给出可展示的原因（不含完整地址）。 */
    data class Result(val url: String?, val error: String = "")

    private val PLTV_HINT = Regex("""(?i)/(PLTV|TVOD)/""")

    /** 直播地址带 PLTV/TVOD 特征时，即使源没给模板也能按 playseek 拼。 */
    fun looksLikePltv(url: String): Boolean =
        (url.startsWith("http://") || url.startsWith("https://")) && PLTV_HINT.containsMatchIn(url)

    fun buildUrl(
        liveUrl: String,
        mode: String,
        template: String,
        beginSec: Long,
        endSec: Long,
        timeZone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai"),
    ): String? = build(liveUrl, mode, template, beginSec, endSec, timeZone).url

    fun build(
        liveUrl: String,
        mode: String,
        template: String,
        beginSec: Long,
        endSec: Long,
        timeZone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai"),
    ): Result {
        if (liveUrl.isEmpty()) return Result(null, "频道没有播放地址")
        // 无模板兜底：辽宁电信 PLTV 地址本身就认 playseek 追加
        // （云影空蒙能播的格式），源里没写 catchup 属性时走这条。
        val effective = template.ifEmpty {
            if (looksLikePltv(liveUrl)) {
                "?playseek=\${(b)yyyyMMddHHmmss}-\${(e)yyyyMMddHHmmss}"
            } else {
                return Result(null, "该频道不支持回看（源里无回看模板）")
            }
        }
        val filled = try {
            fill(effective, beginSec, endSec, timeZone)
        } catch (_: Exception) {
            return Result(null, "回看模板格式不认识（${templateKind(effective)}）")
        }
        // Unfilled placeholders mean an unknown template dialect; playing
        // a URL with literal ${...} only earns a server error, so bail out.
        if (filled.contains("\${") || filled.contains("{utc") ||
            filled.contains("{start") || filled.contains("{end")
        ) {
            return Result(null, "回看模板格式不认识（${templateKind(effective)}）")
        }
        val url = when (mode.lowercase(Locale.ROOT)) {
            "append" -> appendTo(liveUrl, filled)
            // default / shift / flussonic / xc / unknown: template is the full address,
            // unless it clearly is only a query suffix.
            else -> if (filled.startsWith("?") || filled.startsWith("&")) {
                appendTo(liveUrl, filled)
            } else {
                filled
            }
        }
        val scheme = url.substringBefore("://", "").lowercase(Locale.ROOT)
        if (scheme !in listOf("http", "https", "rtsp", "rtmp")) {
            return Result(null, "回看地址协议不支持（${scheme.ifEmpty { "无" }}）")
        }
        return Result(url)
    }

    /** 模板类型线索，只报占位符形态，不报地址本身。 */
    private fun templateKind(template: String): String = when {
        template.contains("\${(b)") -> "playseek型"
        template.contains("\${start}") || template.contains("{start}") -> "start型"
        template.contains("{utc") || template.contains("\${utc") -> "utc型"
        template.contains("%Y") -> "strftime型"
        template.startsWith("?") || template.startsWith("&") -> "后缀型"
        template.contains("://") -> "全址型"
        else -> "未知型"
    }

    private fun appendTo(liveUrl: String, suffix: String): String {
        val hasQuery = liveUrl.contains('?')
        return when {
            suffix.startsWith("?") -> if (hasQuery) liveUrl + "&" + suffix.drop(1) else liveUrl + suffix
            suffix.startsWith("&") -> if (hasQuery) liveUrl + suffix else liveUrl + "?" + suffix.drop(1)
            else -> liveUrl + (if (hasQuery) "&" else "?") + suffix
        }
    }

    fun fill(template: String, beginSec: Long, endSec: Long, timeZone: TimeZone): String {
        var out = template.replace("&amp;", "&")
        // ${(b)yyyyMMddHHmmss} / ${(e)yyyyMMddHHmmss}，也兼容不带 $ 的 {(b)...}
        out = Regex("""\$?\{\(b\)([^}]+)}""").replace(out) { format(beginSec, it.groupValues[1], timeZone) }
        out = Regex("""\$?\{\(e\)([^}]+)}""").replace(out) { format(endSec, it.groupValues[1], timeZone) }
        out = Regex("""\$?\{start\}""").replace(out, beginSec.toString())
        out = Regex("""\$?\{end\}""").replace(out, endSec.toString())
        out = Regex("""\$?\{utc\}""").replace(out, beginSec.toString())
        out = Regex("""\$?\{utcend\}""").replace(out, endSec.toString())
        // {utc:yyyyMMddHHmmss} / {utcend:...} 带格式的 utc
        out = Regex("""\$?\{utc:([^}]+)}""").replace(out) { format(beginSec, it.groupValues[1], timeZone) }
        out = Regex("""\$?\{utcend:([^}]+)}""").replace(out) { format(endSec, it.groupValues[1], timeZone) }
        out = Regex("""\$?\{duration\}""").replace(out, (endSec - beginSec).toString())
        out = Regex("""\{duration:(\d+)\}""").replace(out) {
            ((endSec - beginSec) / it.groupValues[1].toLong()).toString()
        }
        // {Y}-{m}-{d} {H}:{M}:{S} style (begin time)
        val parts = mapOf(
            "{Y}" to "yyyy", "{m}" to "MM", "{d}" to "dd",
            "{H}" to "HH", "{M}" to "mm", "{S}" to "ss",
        )
        for ((token, pattern) in parts) {
            if (out.contains(token)) out = out.replace(token, format(beginSec, pattern, timeZone))
        }
        // strftime 风格 %Y%m%d%H%M%S（begin time）
        if (out.contains("%Y")) {
            val strftime = mapOf(
                "%Y" to "yyyy", "%m" to "MM", "%d" to "dd",
                "%H" to "HH", "%M" to "mm", "%S" to "ss",
            )
            for ((token, pattern) in strftime) {
                if (out.contains(token)) out = out.replace(token, format(beginSec, pattern, timeZone))
            }
        }
        return out
    }

    private fun format(sec: Long, pattern: String, timeZone: TimeZone): String {
        // Some templates carry an unquoted 'T' (ISO style) which
        // SimpleDateFormat rejects with IllegalArgumentException.
        val safe = pattern.replace("T", "'T'")
        val sdf = try {
            SimpleDateFormat(safe, Locale.ROOT)
        } catch (_: Exception) {
            SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT)
        }
        sdf.timeZone = timeZone
        return sdf.format(Date(sec * 1000))
    }
}
