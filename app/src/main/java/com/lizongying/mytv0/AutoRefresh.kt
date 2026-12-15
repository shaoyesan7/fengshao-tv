package com.lizongying.mytv0

/**
 * Pure decision logic for startup auto-refresh (subscription + EPG).
 *
 * History: configAutoLoad defaulted to false, so on startup neither the
 * subscription nor the guide was fetched and the app kept showing the
 * cache forever ("节目单不更新"). The guide must refresh on every
 * startup regardless of the subscription switch; the switch only
 * controls whether the channel list itself is re-downloaded.
 */
object AutoRefresh {

    data class Plan(
        val refreshSubscription: Boolean,
        val refreshEpg: Boolean,
    )

    /** EPG refreshes whenever a guide URL exists; subscription needs the switch + http URL. */
    fun plan(configAutoLoad: Boolean, configUrl: String?, epgCandidates: List<String>): Plan =
        Plan(
            refreshSubscription = configAutoLoad &&
                !configUrl.isNullOrBlank() && configUrl.startsWith("http"),
            refreshEpg = epgCandidates.isNotEmpty(),
        )

    /**
     * One-time migration for installs that stored the old default (false).
     * Returns the value to write, or null when nothing should change.
     * After migration the user's own toggle choice is respected.
     */
    fun migratedAutoLoad(alreadyMigrated: Boolean): Boolean? =
        if (alreadyMigrated) null else true

    /**
     * Guide URL precedence: a user-set EPG (web config / settings) wins
     * over the playlist header; the untouched built-in default does not,
     * so a playlist carrying its own x-tvg-url still gets its guide.
     */
    fun epgCandidates(userEpg: String?, playlistEpg: String?, defaultEpg: String): List<String> {
        val user = userEpg?.trim().orEmpty()
        val playlist = playlistEpg?.trim().orEmpty()
        val ordered = if (user.isNotEmpty() && user != defaultEpg) {
            listOf(user, playlist)
        } else {
            listOf(playlist, user)
        }
        return ordered.filter { it.isNotEmpty() }.distinct()
    }

    /**
     * A background subscription refresh must never replace a working
     * channel list with an error page / empty body. Only apply bodies
     * that actually look like a playlist.
     */
    fun looksLikePlaylist(body: String): Boolean {
        val s = body.trimStart()
        if (s.isEmpty()) return false
        return s.contains("#EXTINF") || s.contains("#genre#") ||
            (s.startsWith("[") && s.contains("\"name\""))
    }

    /** Skip a duplicate network guide fetch when one just succeeded. */
    fun shouldFetchEpg(nowMs: Long, lastSuccessMs: Long, minIntervalMs: Long): Boolean =
        lastSuccessMs <= 0 || nowMs - lastSuccessMs >= minIntervalMs
}
