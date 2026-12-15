package com.lizongying.mytv0

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Builds a catch-up (回看) URL from an M3U catchup template.
 * Placeholders are replaced verbatim; nothing is re-encoded, because
 * PLTV/playseek servers reject re-shaped query strings (HTTP 400).
 *
 * NOTE: placeholder filling is hand-scanned, NOT regex-based. The same
 * template that fills fine on JVM unit tests threw inside fill() on a
 * real Android device (Toast 全址型, no residual fragment = the catch
 * path), while JVM tests all passed — Android's ICU regex engine
 * differs from the JVM's. Manual scanning removes that whole class.
 */
object Catchup {

    /** url == null 时 error 给出可展示的原因（不含完整地址）。 */
    data class Result(val url: String?, val error: String = "")

    /** 直播地址带 PLTV/TVOD 特征时，即使源没给模板也能按 playseek 拼。 */
    fun looksLikePltv(url: String): Boolean =
        (url.startsWith("http://") || url.startsWith("https://")) &&
            (url.contains("/PLTV/", ignoreCase = true) ||
                url.contains("/TVOD/", ignoreCase = true))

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
        val effective = template.ifEmpty {
            if (looksLikePltv(liveUrl)) {
                "?playseek=\${(b)yyyyMMddHHmmss}-\${(e)yyyyMMddHHmmss}"
            } else {
                return Result(null, "该频道不支持回看（源里无回看模板）")
            }
        }
        val filled = try {
            fill(effective, beginSec, endSec, timeZone)
        } catch (e: Exception) {
            // 能播优先于认模板：模板拼不出时 PLTV/TVOD 直播地址直接
            // 走 playseek 追加兜底（iptv-list 合并源模板形态未知）。
            pltvFallback(liveUrl, effective, beginSec, endSec, timeZone)?.let { return Result(it) }
            return Result(
                null,
                "回看模板格式不认识（${templateKind(effective)}：" +
                    "${e.javaClass.simpleName} ${placeholderSnippet(effective)}）"
            )
        }
        val residual = residualPlaceholder(filled)
        if (residual != null) {
            pltvFallback(liveUrl, effective, beginSec, endSec, timeZone)?.let { return Result(it) }
            return Result(null, "回看模板格式不认识（${templateKind(effective)}：$residual）")
        }
        val url = when (mode.lowercase(Locale.ROOT)) {
            "append" -> appendTo(liveUrl, filled)
            else -> if (filled.startsWith("?") || filled.startsWith("&")) {
                appendTo(liveUrl, filled)
            } else {
                filled
            }
        }
        val scheme = url.substringBefore("://", "").lowercase(Locale.ROOT)
        if (scheme !in listOf("http", "https", "rtsp", "rtmp")) {
            pltvFallback(liveUrl, effective, beginSec, endSec, timeZone)?.let { return Result(it) }
            return Result(null, "回看地址协议不支持（${scheme.ifEmpty { "无" }}）")
        }
        return Result(url)
    }

    /**
     * 模板认不出时的兜底：直播地址（或全址模板主体）含 PLTV/TVOD 就
     * 直接 playseek 追加/替换。云影空蒙在电信源上能播的就是这个格式。
     */
    private fun pltvFallback(
        liveUrl: String,
        template: String,
        beginSec: Long,
        endSec: Long,
        tz: TimeZone,
    ): String? {
        val seek = format(beginSec, "yyyyMMddHHmmss", tz) +
            "-" + format(endSec, "yyyyMMddHHmmss", tz)
        val candidates = listOf(liveUrl, template.substringBefore('?'))
        for (base in candidates) {
            if (!looksLikePltv(base)) continue
            val ps = base.lowercase(Locale.ROOT).indexOf("playseek=")
            return if (ps >= 0) {
                val valueStart = ps + "playseek=".length
                val valueEnd = base.indexOf('&', valueStart).let { if (it < 0) base.length else it }
                base.substring(0, valueStart) + seek + base.substring(valueEnd)
            } else {
                appendTo(base, "?playseek=$seek")
            }
        }
        return null
    }

    private fun templateKind(template: String): String = when {
        template.contains("\${(b)") || template.contains("{(b)") -> "playseek型"
        template.contains("\${start}") || template.contains("{start}") -> "start型"
        template.contains("{utc") || template.contains("\${utc") -> "utc型"
        template.contains("%Y") -> "strftime型"
        template.startsWith("?") || template.startsWith("&") -> "后缀型"
        template.contains("://") -> "全址型"
        else -> "未知型"
    }

    /** 第一个占位片段（截断），只用于报错定位，不含地址主体。 */
    private fun placeholderSnippet(template: String): String {
        val open = template.indexOf('{')
        if (open >= 0) {
            val close = template.indexOf('}', open)
            val end = if (close >= 0) minOf(close + 1, open + 42) else minOf(template.length, open + 42)
            return template.substring(maxOf(0, open - 1), end)
        }
        val ps = template.lowercase(Locale.ROOT).indexOf("playseek=")
        if (ps >= 0) return template.substring(ps, minOf(template.length, ps + 24))
        return "无占位符"
    }

    private val KNOWN_HEADS = listOf(
        "(b)", "(e)", "utcend", "utc", "starttime", "endtime",
        "start", "end", "begin", "timestamp", "duration", "b", "e",
    )

    private fun residualPlaceholder(s: String): String? {
        var i = 0
        while (i < s.length) {
            val open = s.indexOf('{', i)
            if (open < 0) return null
            val close = s.indexOf('}', open)
            if (close < 0) {
                val inner = s.substring(open + 1)
                if (KNOWN_HEADS.any { inner.startsWith(it) }) {
                    return s.substring(maxOf(0, open - 1), minOf(s.length, open + 42)) + "…截断"
                }
                return null
            }
            val inner = s.substring(open + 1, close)
            if (KNOWN_HEADS.any {
                    inner == it || inner.startsWith("$it:") ||
                        (it.startsWith("(") && inner.startsWith(it))
                }
            ) {
                return s.substring(maxOf(0, open - 1), close + 1)
            }
            i = close + 1
        }
        return null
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
        out = out.replace("%24%7B", "\${", ignoreCase = true)
            .replace("%24{", "\${")
            .replace("%7B", "{", ignoreCase = true)
            .replace("%7D", "}", ignoreCase = true)
        out = fillBraces(out, beginSec, endSec, timeZone)
        out = out.replace("[start]", beginSec.toString())
            .replace("[begin]", beginSec.toString())
            .replace("[end]", endSec.toString())
        if (out.contains("%Y")) {
            val strftime = mapOf(
                "%Y" to "yyyy", "%m" to "MM", "%d" to "dd",
                "%H" to "HH", "%M" to "mm", "%S" to "ss",
            )
            for ((token, pattern) in strftime) {
                if (out.contains(token)) out = out.replace(token, format(beginSec, pattern, timeZone))
            }
        }
        out = fillBareDollar(out, beginSec, timeZone)
        out = fillPlayseekZero(out, beginSec, endSec, timeZone)
        if (out.contains("%s")) out = out.replace("%s", beginSec.toString())
        return out
    }

    /** 手扫 {…} / ${…} 占位，逐个替换；不认识的原样保留。 */
    private fun fillBraces(s: String, beginSec: Long, endSec: Long, tz: TimeZone): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val dollar = s[i] == '$' && i + 1 < s.length && s[i + 1] == '{'
            if (dollar || s[i] == '{') {
                val open = if (dollar) i + 1 else i
                val close = s.indexOf('}', open)
                if (close > open) {
                    val inner = s.substring(open + 1, close)
                    val value = placeholderValue(inner, beginSec, endSec, tz)
                    if (value != null) {
                        sb.append(value)
                        i = close + 1
                        continue
                    }
                }
            }
            sb.append(s[i])
            i++
        }
        return sb.toString()
    }

    private fun placeholderValue(inner: String, beginSec: Long, endSec: Long, tz: TimeZone): String? {
        if (inner.startsWith("(b)") && inner.length > 3) return format(beginSec, inner.substring(3), tz)
        if (inner.startsWith("(e)") && inner.length > 3) return format(endSec, inner.substring(3), tz)
        val colon = inner.indexOf(':')
        if (colon > 0) {
            val head = inner.substring(0, colon)
            val fmt = inner.substring(colon + 1)
            if (fmt.isEmpty()) return null
            return when (head) {
                "b", "begin", "start", "starttime", "timestamp", "utc" ->
                    format(beginSec, strftimeToPattern(fmt), tz)
                "e", "end", "endtime", "utcend" ->
                    format(endSec, strftimeToPattern(fmt), tz)
                "duration" -> {
                    val div = fmt.toLongOrNull()
                    if (div == null || div <= 0L) (endSec - beginSec).toString()
                    else ((endSec - beginSec) / div).toString()
                }
                else -> null
            }
        }
        return when (inner) {
            "start", "begin", "starttime", "timestamp", "utc", "b" -> beginSec.toString()
            "end", "endtime", "utcend", "e" -> endSec.toString()
            "duration" -> (endSec - beginSec).toString()
            "Y" -> format(beginSec, "yyyy", tz)
            "m" -> format(beginSec, "MM", tz)
            "d" -> format(beginSec, "dd", tz)
            "H" -> format(beginSec, "HH", tz)
            "M" -> format(beginSec, "mm", tz)
            "S" -> format(beginSec, "ss", tz)
            else -> null
        }
    }

    /** 裸 $ 格式串：$yyyyMMddHHmmss（begin time），手扫不用正则。 */
    private fun fillBareDollar(s: String, beginSec: Long, tz: TimeZone): String {
        if (!s.contains('$')) return s
        val patternChars = "yMdHms:-/ "
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '$' && i + 1 < s.length && s[i + 1] in patternChars) {
                var j = i + 1
                while (j < s.length && s[j] in patternChars) j++
                val run = s.substring(i + 1, j)
                val core = run.trim()
                if (core.length >= 8) {
                    sb.append(format(beginSec, core, tz))
                    sb.append(run.substring(core.length))
                    i = j
                    continue
                }
            }
            sb.append(s[i])
            i++
        }
        return sb.toString()
    }

    /**
     * playseek 值已被预填/转义的形态：playseek=0、playseek=20261215092100-…、
     * playseek=$20261215092100-…，统一换成本节目时间。
     */
    private fun fillPlayseekZero(s: String, beginSec: Long, endSec: Long, tz: TimeZone): String {
        val lower = s.lowercase(Locale.ROOT)
        val idx = lower.indexOf("playseek=")
        if (idx < 0) return s
        val valueStart = idx + "playseek=".length
        val valueEnd = s.indexOf('&', valueStart).let { if (it < 0) s.length else it }
        val value = s.substring(valueStart, valueEnd)
        val prefilled = value == "0" ||
            (value.isNotEmpty() && value.all { it.isDigit() || it == '-' || it == '$' } &&
                value.any { it.isDigit() })
        if (!prefilled) return s
        val seek = format(beginSec, "yyyyMMddHHmmss", tz) +
            "-" + format(endSec, "yyyyMMddHHmmss", tz)
        return s.substring(0, valueStart) + seek + s.substring(valueEnd)
    }

    private fun strftimeToPattern(fmt: String): String {
        if (!fmt.contains("%")) return fmt
        return fmt.replace("%Y", "yyyy").replace("%m", "MM").replace("%d", "dd")
            .replace("%H", "HH").replace("%M", "mm").replace("%S", "ss")
    }

    private fun format(sec: Long, pattern: String, timeZone: TimeZone): String {
        val safe = buildString {
            var quoted = false
            for (c in pattern) {
                if (c == '\'') quoted = !quoted
                if (c == 'T' && !quoted) append("'T'") else append(c)
            }
        }
        return try {
            val sdf = SimpleDateFormat(safe, Locale.ROOT)
            sdf.timeZone = timeZone
            sdf.format(Date(sec * 1000))
        } catch (_: Exception) {
            try {
                val sdf = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT)
                sdf.timeZone = timeZone
                sdf.format(Date(sec * 1000))
            } catch (_: Exception) {
                sec.toString()
            }
        }
    }
}
