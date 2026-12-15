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

    /** Per-cell decode budget. 1053: no quality drop in multi-view.
     * Field evidence: on the same N1, another player runs 4x1080p
     * smoothly, while our 1052 grid stuttered with distorted audio --
     * the cost was our TextureView GPU compositing (4x1080p YUV->RGB
     * sampling on the Mali-450) plus tiny buffers, not the streams.
     * Cells now render through SurfaceView (decoder -> display overlay
     * plane, no GPU sampling), start on the first (HD telecom) line,
     * and never degrade to an SD line. The size/bitrate caps stay only
     * as an ABR sanity bound at 1080p; single-rendition sources pass
     * through untouched. Buffer bytes are per cell and generous so
     * network jitter does not starve the audio renderer. */
    data class DecodeProfile(
        val maxWidth: Int, val maxHeight: Int, val maxBitrate: Int,
        val targetBufferBytes: Int, val forceLowestBitrate: Boolean,
    )

    fun decodeProfile(count: Int, lowEnd: Boolean): DecodeProfile = when {
        count == 4 && lowEnd -> DecodeProfile(1920, 1080, 20_000_000, 8 * 1024 * 1024, false)
        count == 4 -> DecodeProfile(1920, 1080, 20_000_000, 12 * 1024 * 1024, false)
        lowEnd -> DecodeProfile(1920, 1080, 20_000_000, 12 * 1024 * 1024, false)
        else -> DecodeProfile(1920, 1080, 20_000_000, 16 * 1024 * 1024, false)
    }

    /** No height triggers line degradation any more (1053): quality
     * first, error fallback below still rescues a dead line. */
    fun degradeHeightLimit(count: Int, lowEnd: Boolean): Int = Int.MAX_VALUE

    /** Start on the first line (HD telecom line is ordered first);
     * the old backup-SD start was a quality drop the user rejected. */
    fun startLine(count: Int, lowEnd: Boolean, lineCount: Int): Int = 0

    fun shouldDegradeLine(
        count: Int, lowEnd: Boolean, height: Int,
        lineIndex: Int, lineCount: Int, attempts: Int,
    ): Boolean = false

    /** Next line to try after a decode/playback error; -1 = give up.
     * Wraps to line 0 once when degradation started on a backup line. */
    fun nextLineAfterError(lineIndex: Int, lineCount: Int, attempts: Int): Int = when {
        lineCount <= 1 || attempts >= 2 -> -1
        lineIndex + 1 < lineCount -> lineIndex + 1
        lineIndex > 0 -> 0
        else -> -1
    }

    /** Stagger cell starts so decoders/network do not all init at once. */
    fun startDelayMs(cell: Int): Long = cell.coerceAtLeast(0) * 500L

    /** Delay before the automatic layout rebuild after picking a channel
     * into a cell (1052). Field evidence on the N1 (1049): a cell picked
     * into an already-built grid stayed black, but toggling 2->4 -- which
     * rebuilds the whole grid and restarts every cell staggered -- made
     * it appear; cells 3/4 picked afterwards stayed black the same way.
     * So after a pick we automatically redo exactly what the toggle did
     * (full rebuild, same count, channels preserved) instead of asking
     * the user to toggle by hand. 1050/1051 tried finer-grained surface
     * surgery and regressed to a single visible cell, hence back to the
     * proven 1049 rebuild path. The short delay lets the picker close
     * and the grid settle first, like the manual toggle did. */
    fun autoRebuildDelayMs(): Long = 300L

    /** Spatial remote navigation in the 2-column grid, clamped at edges. */
    fun moveSelection(selected: Int, count: Int, dx: Int, dy: Int): Int {
        val cols = 2
        val rows = if (count == 4) 2 else 1
        val col = (selected % cols + dx).coerceIn(0, cols - 1)
        val row = (selected / cols + dy).coerceIn(0, rows - 1)
        return (row * cols + col).coerceIn(0, count - 1)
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
