package com.lizongying.mytv0

/**
 * Pure identity matching for the currently playing channel across a
 * channel-list rebuild (startup silent subscription refresh).
 *
 * Bug history (2026-12-15, 风云足球 guide showed CCTV-4 programmes):
 * the silent refresh rebuilt every TVModel and reset group/list
 * positions to defaults while the player kept streaming the old
 * channel, so the guide (which reads the "current" position) showed
 * a different channel's programmes. Re-selecting the channel
 * re-synced positions and the guide fixed itself. The rebuild must
 * therefore re-locate the playing channel in the new list and
 * restore positions to it.
 */
object PlayingChannel {

    data class Identity(
        val group: String,
        val name: String,
        val title: String,
        val tvgId: String,
    )

    /**
     * Index of [playing] in [channels], or -1. Exact group+name first
     * (same channel may exist in several groups with different
     * sources), then tvg-id+name, then a unique name/title match.
     * Ambiguous or absent -> -1 (caller resets positions as before).
     */
    fun findIndex(playing: Identity, channels: List<Identity>): Int {
        if (playing.name.isEmpty() && playing.title.isEmpty()) return -1
        channels.indexOfFirst {
            it.group == playing.group && it.name == playing.name &&
                playing.name.isNotEmpty()
        }.takeIf { it >= 0 }?.let { return it }
        if (playing.tvgId.isNotEmpty()) {
            channels.indexOfFirst {
                it.tvgId == playing.tvgId && it.name == playing.name
            }.takeIf { it >= 0 }?.let { return it }
        }
        val byName = channels.withIndex().filter {
            (playing.name.isNotEmpty() && it.value.name == playing.name) ||
                (playing.title.isNotEmpty() && it.value.title == playing.title)
        }
        return if (byName.size == 1) byName[0].index else -1
    }
}
