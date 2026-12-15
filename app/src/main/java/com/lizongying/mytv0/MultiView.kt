package com.lizongying.mytv0

/** Pure multi-view state: layout, sound-follow selection, per-cell channel switching. */
object MultiView {
    /** Empty cell marker: no channel picked yet. */
    const val EMPTY = -1

    data class Rect(val left: Float, val top: Float, val width: Float, val height: Float)

    fun layout(count: Int): List<Rect> = when (count) {
        4 -> listOf(
            Rect(0f, 0f, 0.5f, 0.5f), Rect(0.5f, 0f, 0.5f, 0.5f),
            Rect(0f, 0.5f, 0.5f, 0.5f), Rect(0.5f, 0.5f, 0.5f, 0.5f),
        )
        else -> listOf(Rect(0f, 0f, 0.5f, 1f), Rect(0.5f, 0f, 0.5f, 1f))
    }

    class State(count: Int, startChannel: Int, channelCount: Int) {
        var count: Int = if (count == 4) 4 else 2
            private set
        var selected: Int = 0
            private set
        // Only cell 0 starts on the current channel; other cells stay empty
        // (-1) until the user picks a channel for them. No auto-fill.
        val channels: MutableList<Int> = MutableList(4) { i ->
            if (i == 0 && channelCount > 0) Math.floorMod(startChannel, channelCount) else EMPTY
        }

        fun isEmpty(cell: Int): Boolean = channels.getOrElse(cell) { EMPTY } == EMPTY

        fun select(cell: Int): Boolean {
            if (cell !in 0 until count) return false
            selected = cell
            return true
        }

        /** Volume per visible cell: only the selected cell has sound. */
        fun volumes(): List<Float> = (0 until count).map { if (it == selected && !isEmpty(it)) 1f else 0f }

        fun toggleCount(): Int {
            count = if (count == 2) 4 else 2
            // Newly shown cells start empty, waiting for the user to pick.
            if (count == 4) { channels[2] = EMPTY; channels[3] = EMPTY }
            if (selected >= count) selected = count - 1
            return count
        }

        /** Change channel of the selected cell by delta, wrapping around. Returns new index. */
        fun changeChannel(delta: Int, channelCount: Int): Int {
            if (channelCount <= 0 || isEmpty(selected)) return channels[selected]
            channels[selected] = Math.floorMod(channels[selected] + delta, channelCount)
            return channels[selected]
        }

        fun fullscreenChannel(): Int = channels[selected]

        var pickerOpen: Boolean = false
            private set

        fun openPicker() { pickerOpen = true }
        fun closePicker() { pickerOpen = false }

        /** Pick a channel from the list into the selected cell; closes the picker. */
        fun pickChannel(index: Int, channelCount: Int): Boolean {
            if (!pickerOpen || index !in 0 until channelCount) return false
            channels[selected] = index
            pickerOpen = false
            return true
        }

        /** Visible cells currently playing [index] (for marking in the picker list). */
        fun cellsPlaying(index: Int): List<Int> =
            if (index == EMPTY) emptyList()
            else (0 until count).filter { channels[it] == index }
    }

    /** Group name shown for channels whose source has no group. */
    const val UNGROUPED = "全部频道"

    fun groupName(raw: String): String = raw.ifBlank { UNGROUPED }

    /** Distinct groups in first-appearance order (source order preserved). */
    fun groups(channelGroups: List<String>): List<String> =
        channelGroups.map { groupName(it) }.distinct()

    /** Channel indices belonging to [group], in source order. */
    fun indicesInGroup(channelGroups: List<String>, group: String): List<Int> =
        channelGroups.indices.filter { groupName(channelGroups[it]) == group }

    /** Index into [groups] of the group containing [channelIndex]; 0 if unknown. */
    fun groupIndexOf(channelGroups: List<String>, channelIndex: Int): Int {
        if (channelIndex !in channelGroups.indices) return 0
        val g = groupName(channelGroups[channelIndex])
        return groups(channelGroups).indexOf(g).coerceAtLeast(0)
    }

    /** Touch button label: shows the count you switch TO (phones have no menu key). */
    fun toggleLabel(count: Int): String = if (count == 4) "2画面" else "4画面"

    enum class TapAction { SELECT, OPEN_PICKER, FULLSCREEN }

    /**
     * Cell tap gestures: tap an unselected cell selects it, tap the selected
     * cell opens the channel picker, double-tap goes fullscreen.
     */
    fun tapAction(
        wasSelected: Boolean, sameCellAsLastTap: Boolean, msSinceLastTap: Long,
        cellEmpty: Boolean = false,
    ): TapAction =
        when {
            cellEmpty -> TapAction.OPEN_PICKER
            sameCellAsLastTap && msSinceLastTap < 400 -> TapAction.FULLSCREEN
            wasSelected -> TapAction.OPEN_PICKER
            else -> TapAction.SELECT
        }

    enum class ResumeAction { REPLAY_CURRENT, PLAY_ONLY, PREPARE_AND_PLAY }

    /**
     * How the main player must recover when multi-view exits.
     * playbackState uses ExoPlayer values: IDLE=1, BUFFERING=2, READY=3, ENDED=4.
     * Live always replays fresh (live edge, clears stale paused buffer);
     * catchup keeps its position unless the player went idle/ended.
     */
    fun resumeAction(playbackState: Int, hasModel: Boolean, isCatchup: Boolean): ResumeAction =
        when {
            !hasModel -> ResumeAction.PREPARE_AND_PLAY
            isCatchup && (playbackState == 2 || playbackState == 3) -> ResumeAction.PLAY_ONLY
            else -> ResumeAction.REPLAY_CURRENT
        }
}
