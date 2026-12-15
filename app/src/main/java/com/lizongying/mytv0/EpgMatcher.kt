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
     * Prebuilt lookup index. Building it normalizes every EPG key once;
     * matching a source channel is then a handful of map lookups.
     *
     * The 1013 regression: match() re-normalized all ~928 EPG channels
     * (ids + names, several passes) for every one of ~1900 source
     * channels, and the caller ran that loop on Dispatchers.Main --
     * tens of millions of normalize() calls on the UI thread, so the
     * guide never appeared and Android reported the app unresponsive.
     */
    class Index(channels: List<Channel>) {
        private val byIdLower = HashMap<String, MutableList<Channel>>()
        private val byIdNorm = HashMap<String, MutableList<Channel>>()
        private val byKeyLower = HashMap<String, MutableList<Channel>>()
        private val byKeyNorm = HashMap<String, MutableList<Channel>>()
        // Normalized keys per channel, precomputed for containment fallback.
        private val normKeys: List<Pair<Channel, List<String>>>

        init {
            fun put(map: HashMap<String, MutableList<Channel>>, key: String, ch: Channel) {
                if (key.isEmpty()) return
                val list = map.getOrPut(key) { mutableListOf() }
                if (ch !in list) list.add(ch)
            }
            normKeys = channels.map { ch ->
                put(byIdLower, ch.id.lowercase(), ch)
                put(byIdNorm, normalize(ch.id), ch)
                val keys = (listOf(ch.id) + ch.names).distinct()
                for (k in keys) {
                    put(byKeyLower, k.lowercase(), ch)
                    put(byKeyNorm, normalize(k), ch)
                }
                ch to keys.map { normalize(it) }.filter { it.length >= 2 }.distinct()
            }
        }

        fun match(tvgId: String, name: String, title: String): String? {
            // 1. tvg-id exact / normalized against channel id.
            val id = tvgId.trim()
            if (id.isNotEmpty()) {
                byIdLower[id.lowercase()]?.firstOrNull()?.let { return it.id }
                val nid = normalize(id)
                if (nid.isNotEmpty()) {
                    val hits = byIdNorm[nid].orEmpty()
                    if (hits.size == 1) return hits[0].id
                }
            }

            val candidates = listOf(name, title).map { it.trim() }
                .filter { it.isNotEmpty() }.distinct()
            if (candidates.isEmpty()) return null

            // 2. Exact display-name (or id) match.
            for (cand in candidates) {
                val hits = byKeyLower[cand.lowercase()].orEmpty()
                if (hits.size == 1) return hits[0].id
                if (hits.size > 1) return null
            }

            // 3. Normalized equality.
            for (cand in candidates) {
                val n = normalize(cand)
                if (n.isEmpty()) continue
                val hits = byKeyNorm[n].orEmpty()
                if (hits.size == 1) return hits[0].id
                if (hits.size > 1) return null
            }

            // 4. Containment fallback, unique best only, over precomputed
            //    normalized keys (no re-normalizing per channel).
            for (cand in candidates) {
                val n = normalize(cand)
                if (n.length < 2) continue
                var bestLen = -1
                var best: Channel? = null
                var tie = false
                for ((ch, keys) in normKeys) {
                    val len = keys.filter { n.contains(it) }.maxOfOrNull { it.length }
                        ?: continue
                    if (len > bestLen) {
                        bestLen = len; best = ch; tie = false
                    } else if (len == bestLen) {
                        tie = true
                    }
                }
                if (best != null) {
                    if (!tie) return best.id
                    continue
                }
                val reverse = normKeys.filter { (_, keys) -> keys.any { it.contains(n) } }
                if (reverse.size == 1) return reverse[0].first.id
            }
            return null
        }
    }

    /**
     * Returns the matched EPG channel id, or null.
     * [tvgId] from the M3U, [name] = tvg-name, [title] = display title.
     * For matching many channels build one [Index] and reuse it.
     */
    fun match(tvgId: String, name: String, title: String, channels: List<Channel>): String? {
        if (channels.isEmpty()) return null
        return Index(channels).match(tvgId, name, title)
    }
}
