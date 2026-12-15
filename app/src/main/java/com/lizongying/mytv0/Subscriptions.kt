package com.lizongying.mytv0

import com.lizongying.mytv0.data.EPG
import com.lizongying.mytv0.data.Source
import com.lizongying.mytv0.data.TV

/**
 * Pure logic for multi-subscription merging + hard cache budget.
 *
 * User requirement: however many subscriptions / EPG feeds get added,
 * on-disk cache must NOT balloon like 云影空蒙 (10 subs -> 272MB).
 * So: channels merge into ONE list (same group+name = one channel,
 * extra urls become extra lines), EPG feeds merge into ONE guide
 * (dedupe by channel id + start + title core, window-clipped), and
 * total cache has a hard cap enforced by trimming/evicting oldest.
 */
object Subscriptions {

    // ---- hard cache budget (bytes) ----
    const val TOTAL_CACHE_CAP = 50L * 1024 * 1024
    const val CHANNELS_CAP = 8L * 1024 * 1024
    const val EPG_CAP = 32L * 1024 * 1024
    const val LOGO_CAP = 10L * 1024 * 1024
    const val LOGO_MAX_COUNT = 800
    const val LOGO_MAX_BYTES = 256L * 1024

    /** Lines kept per merged channel; more subs must not mean unbounded urls. */
    const val MAX_LINES_PER_CHANNEL = 10
    const val MAX_CHANNELS = 8000

    const val EPG_PAST_DAYS = 7
    const val EPG_FUTURE_DAYS = 7

    /**
     * Migration / normalisation of the subscription list: dedupe by uri,
     * and make sure the legacy single configUrl survives as the first
     * enabled subscription (existing installs lose nothing).
     */
    fun migrate(existing: List<Source>, legacyConfigUrl: String?): List<Source> {
        val out = mutableListOf<Source>()
        val seen = mutableSetOf<String>()
        val legacy = legacyConfigUrl?.trim().orEmpty()
        if (legacy.isNotEmpty()) {
            val found = existing.firstOrNull { it.uri.trim() == legacy }
            out.add(
                found?.copy(enabled = true)
                    ?: Source(uri = legacy, enabled = true)
            )
            seen.add(legacy)
        }
        for (s in existing) {
            val uri = s.uri.trim()
            if (uri.isEmpty() || uri in seen) continue
            seen.add(uri)
            out.add(s.copy(uri = uri, name = s.name ?: "", epg = s.epg ?: ""))
        }
        return out
    }

    fun enabledUrls(subs: List<Source>): List<String> =
        subs.filter { it.enabled }.map { it.uri.trim() }
            .filter { it.startsWith("http") }.distinct()

    /** Per-subscription EPG urls (each may be comma-separated). */
    fun subscriptionEpgUrls(subs: List<Source>): List<String> =
        subs.filter { it.enabled }.flatMap { splitUrls(it.epg) }.distinct()

    fun splitUrls(raw: String?): List<String> =
        raw.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Merge channel lists from many subscriptions into one table.
     * Same group + same name = same channel: urls merge as extra lines
     * (deduped, capped), catchup/logo/tvg-id/headers take the first
     * non-empty (a line with catchup wins for catchup fields).
     * First-appearance order is preserved, so earlier subscriptions
     * (the user's main one first) keep their ordering.
     */
    fun mergeChannels(lists: List<List<TV>>): List<TV> {
        val byKey = LinkedHashMap<String, TV>()
        for (list in lists) {
            for (tv in list) {
                val name = tv.name.ifEmpty { tv.title }.trim()
                if (name.isEmpty() || tv.uris.isEmpty()) continue
                val key = tv.group.trim() + "|" + name.lowercase()
                val cur = byKey[key]
                if (cur == null) {
                    if (byKey.size >= MAX_CHANNELS) continue
                    val idx = tv.uris.indices.distinctBy { tv.uris[it] }
                        .take(MAX_LINES_PER_CHANNEL)
                    byKey[key] = tv.copy(
                        name = name,
                        uris = idx.map { tv.uris[it] },
                        licenses = idx.map { tv.licenses.getOrElse(it) { "" } },
                        dashFlags = idx.map { tv.dashFlags.getOrElse(it) { false } },
                    )
                } else {
                    val allUris = cur.uris + tv.uris
                    val allLic = cur.uris.indices.map { cur.licenses.getOrElse(it) { "" } } +
                        tv.uris.indices.map { tv.licenses.getOrElse(it) { "" } }
                    val allDash = cur.uris.indices.map { cur.dashFlags.getOrElse(it) { false } } +
                        tv.uris.indices.map { tv.dashFlags.getOrElse(it) { false } }
                    val idx = allUris.indices.distinctBy { allUris[it] }
                        .take(MAX_LINES_PER_CHANNEL)
                    byKey[key] = cur.copy(
                        uris = idx.map { allUris[it] },
                        licenses = idx.map { allLic[it] },
                        dashFlags = idx.map { allDash[it] },
                        logo = cur.logo.ifEmpty { tv.logo },
                        tvgId = cur.tvgId.ifEmpty { tv.tvgId },
                        headers = cur.headers ?: tv.headers,
                        catchup = if (cur.catchupSource.isNotEmpty()) cur.catchup
                        else tv.catchup.ifEmpty { cur.catchup },
                        catchupSource = cur.catchupSource.ifEmpty { tv.catchupSource },
                        number = if (cur.number >= 0) cur.number else tv.number,
                    )
                }
            }
        }
        return byKey.values.toList()
    }

    /** Clip programmes to [now-7d, now+7d]; sorted + deduped. */
    fun clipWindow(list: List<EPG>, nowSec: Long): List<EPG> {
        val start = nowSec - EPG_PAST_DAYS * 24 * 3600L
        val end = nowSec + EPG_FUTURE_DAYS * 24 * 3600L
        return ProgramGuide.dedupe(
            list.filter { it.endTime > start && it.beginTime < end }
        )
    }

    /**
     * Merge EPG feeds: same channel id pools its programmes, dedupe by
     * start+title core (ProgramGuide.dedupe), window-clipped. Only the
     * merged result is ever stored, however many feeds were fetched.
     */
    fun mergeEpg(
        feeds: List<Map<String, List<EPG>>>,
        nowSec: Long,
    ): Map<String, List<EPG>> {
        val pooled = mutableMapOf<String, MutableList<EPG>>()
        for (feed in feeds) {
            for ((id, list) in feed) {
                if (list.isEmpty()) continue
                pooled.getOrPut(id) { mutableListOf() }.addAll(list)
            }
        }
        val out = mutableMapOf<String, List<EPG>>()
        for ((id, list) in pooled) {
            val clipped = clipWindow(list, nowSec)
            if (clipped.isNotEmpty()) out[id] = clipped
        }
        return out
    }

    /** Rough JSON size of a programmes map, for budget trimming. */
    fun estimateEpgBytes(programmes: Map<String, List<EPG>>): Long {
        var total = 0L
        for ((id, list) in programmes) {
            total += id.length * 2L + 16
            for (e in list) total += e.title.length * 3L + 48
        }
        return total
    }

    /**
     * Trim a merged guide to the EPG budget: drop programmes farthest
     * from "now" first (oldest past, then farthest future), keeping
     * today intact as long as possible. Deterministic, pure.
     */
    fun trimEpgToBudget(
        programmes: Map<String, List<EPG>>,
        nowSec: Long,
        capBytes: Long = EPG_CAP,
    ): Map<String, List<EPG>> {
        if (estimateEpgBytes(programmes) <= capBytes) return programmes
        // Rank every programme by distance from now; keep the closest
        // ones until the budget is full.
        data class Item(val id: String, val epg: EPG, val dist: Long, val bytes: Long)
        val items = mutableListOf<Item>()
        for ((id, list) in programmes) {
            for (e in list) {
                val dist = when {
                    e.endTime <= nowSec -> nowSec - e.endTime
                    e.beginTime >= nowSec -> e.beginTime - nowSec
                    else -> 0L
                }
                items.add(Item(id, e, dist, e.title.length * 3L + 48))
            }
        }
        items.sortBy { it.dist }
        var used = programmes.keys.sumOf { it.length * 2L + 16 }
        val keep = mutableMapOf<String, MutableList<EPG>>()
        for (item in items) {
            if (used + item.bytes > capBytes) break
            used += item.bytes
            keep.getOrPut(item.id) { mutableListOf() }.add(item.epg)
        }
        return keep.mapValues { (_, list) ->
            list.sortedBy { it.beginTime }
        }.filterValues { it.isNotEmpty() }
    }

    data class CacheFile(val name: String, val size: Long, val lastModified: Long)

    /**
     * LRU eviction plan: which files to delete so the remainder fits
     * [capBytes] and [maxCount]. Oldest-modified goes first.
     */
    fun evictionPlan(
        files: List<CacheFile>,
        capBytes: Long,
        maxCount: Int = Int.MAX_VALUE,
    ): List<String> {
        val sorted = files.sortedBy { it.lastModified }
        var total = files.sumOf { it.size }
        var count = files.size
        val delete = mutableListOf<String>()
        for (f in sorted) {
            if (total <= capBytes && count <= maxCount) break
            delete.add(f.name)
            total -= f.size
            count--
        }
        return delete
    }

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    }
}
