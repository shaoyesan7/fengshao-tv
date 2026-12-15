package com.lizongying.mytv0

/**
 * Pure-JVM EPG channel matching (unit-testable in CI).
 *
 * Old logic was `channelName.contains(epgDisplayName)` first-hit in map
 * order, which mis-matched ~12% on real data (CCTV4欧洲 -> CCTV4,
 * CCTV-风云足球 -> 足球, ...). Rules here, in order:
 *  1. tvg-id == EPG channel id (exact, then normalized)
 *  2. tvg-name / title == display-name (exact, then normalized)
 *  3. normalized containment, only when the best candidate is unique
 *     (longest contained key wins; ties or ambiguity -> no EPG).
 * Better no programme guide than the wrong one.
 */
object EpgMatcher {

    data class Channel(val id: String, val names: List<String>)

    private val qualitySuffixes = listOf(
        // No 4k/8k here: CCTV4K/CCTV8K are channel names, not quality tags.
        "超高清", "高清", "标清", "uhd", "fhd", "hd", "sd",
    )

    /** Lowercase, full-width -> half-width, drop separators, strip quality suffix. */
    fun normalize(raw: String): String {
        var s = raw.trim().lowercase()
        val sb = StringBuilder(s.length)
        for (c in s) {
            val ch = when {
                c in '！'..'～' -> (c.code - 0xFEE0).toChar()
                c == '　' -> ' '
                else -> c
            }
            if (ch.isLetterOrDigit() || ch == '+') sb.append(ch)
        }
        s = sb.toString()
        // CCTV5PLUS (EPG display-name) vs CCTV5+ (source)
        if (s.endsWith("plus")) s = s.dropLast(4) + "+"
        var changed = true
        while (changed) {
            changed = false
            for (suffix in qualitySuffixes) {
                // Never strip the whole name (e.g. a channel literally "4K电影"
                // keeps its prefix; only trailing quality tags go).
                if (s.length > suffix.length && s.endsWith(suffix)) {
                    s = s.dropLast(suffix.length)
                    changed = true
                }
            }
        }
        return s
    }

    /**
     * Returns the matched EPG channel id, or null.
     * [tvgId] from the M3U, [name] = tvg-name, [title] = display title.
     */
    fun match(tvgId: String, name: String, title: String, channels: List<Channel>): String? {
        if (channels.isEmpty()) return null

        // 1. tvg-id exact / normalized against channel id.
        val id = tvgId.trim()
        if (id.isNotEmpty()) {
            channels.firstOrNull { it.id.equals(id, ignoreCase = true) }
                ?.let { return it.id }
            val nid = normalize(id)
            if (nid.isNotEmpty()) {
                val hits = channels.filter { normalize(it.id) == nid }
                if (hits.size == 1) return hits[0].id
            }
        }

        val candidates = listOf(name, title).map { it.trim() }.filter { it.isNotEmpty() }
            .distinct()
        if (candidates.isEmpty()) return null

        // 2. Exact display-name (or id) match.
        for (cand in candidates) {
            val hits = channels.filter { ch ->
                ch.id.equals(cand, ignoreCase = true) ||
                    ch.names.any { it.equals(cand, ignoreCase = true) }
            }
            if (hits.size == 1) return hits[0].id
            if (hits.size > 1) return null
        }

        // 3. Normalized equality.
        for (cand in candidates) {
            val n = normalize(cand)
            if (n.isEmpty()) continue
            val hits = channels.filter { ch ->
                normalize(ch.id) == n || ch.names.any { normalize(it) == n }
            }
            if (hits.size == 1) return hits[0].id
            if (hits.size > 1) return null
        }

        // 4. Containment fallback, unique best only.
        //    Forward: channel name contains the EPG key (CCTV-1综合 ⊃ CCTV1
        //    after normalization is false, but 湖南卫视高清 ⊃ 湖南卫视 true);
        //    longest key wins so CCTV-10 beats CCTV-1.
        //    Reverse: EPG key contains channel name (CCTV1综合 ⊃ CCTV1);
        //    only when exactly one such channel exists.
        for (cand in candidates) {
            val n = normalize(cand)
            if (n.length < 2) continue
            val forward = channels.mapNotNull { ch ->
                val keys = (listOf(ch.id) + ch.names).map { normalize(it) }
                    .filter { it.length >= 2 && n.contains(it) }
                keys.maxByOrNull { it.length }?.let { ch to it.length }
            }
            if (forward.isNotEmpty()) {
                val best = forward.maxOf { it.second }
                val winners = forward.filter { it.second == best }
                if (winners.size == 1) return winners[0].first.id
                continue
            }
            val reverse = channels.filter { ch ->
                (listOf(ch.id) + ch.names).any { normalize(it).contains(n) }
            }
            if (reverse.size == 1) return reverse[0].id
        }
        return null
    }
}
