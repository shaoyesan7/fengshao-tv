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

    fun buildUrl(
        liveUrl: String,
        mode: String,
        template: String,
        beginSec: Long,
        endSec: Long,
        timeZone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai"),
    ): String? {
        if (template.isEmpty() || liveUrl.isEmpty()) return null
        val filled = try {
            fill(template, beginSec, endSec, timeZone)
        } catch (_: Exception) {
            return null
        }
        // Unfilled placeholders mean an unknown template dialect; playing
        // a URL with literal ${...} only earns a server error, so bail out.
        if (filled.contains("\${") || filled.contains("{utc")) return null
        return when (mode.lowercase(Locale.ROOT)) {
            "append" -> appendTo(liveUrl, filled)
            // default / shift / flussonic / xc / unknown: template is the full address,
            // unless it clearly is only a query suffix.
            else -> if (filled.startsWith("?") || filled.startsWith("&")) {
                appendTo(liveUrl, filled)
            } else {
                filled
            }
        }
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
        var out = template
        // ${(b)yyyyMMddHHmmss} / ${(e)yyyyMMddHHmmss} with arbitrary format
        out = Regex("""\$\{\(b\)([^}]+)}""").replace(out) { format(beginSec, it.groupValues[1], timeZone) }
        out = Regex("""\$\{\(e\)([^}]+)}""").replace(out) { format(endSec, it.groupValues[1], timeZone) }
        out = Regex("""\$\{start\}""").replace(out, beginSec.toString())
        out = Regex("""\$\{end\}""").replace(out, endSec.toString())
        out = Regex("""\{utc\}""").replace(out, beginSec.toString())
        out = Regex("""\{utcend\}""").replace(out, endSec.toString())
        out = Regex("""\$\{duration\}""").replace(out, (endSec - beginSec).toString())
        out = Regex("""\{duration(?::(\d+))?\}""").replace(out) {
            val div = it.groupValues[1].toLongOrNull() ?: 1L
            ((endSec - beginSec) / div).toString()
        }
        // {Y}-{m}-{d} {H}:{M}:{S} style (begin time)
        val parts = mapOf(
            "{Y}" to "yyyy", "{m}" to "MM", "{d}" to "dd",
            "{H}" to "HH", "{M}" to "mm", "{S}" to "ss",
        )
        for ((token, pattern) in parts) {
            if (out.contains(token)) out = out.replace(token, format(beginSec, pattern, timeZone))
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
