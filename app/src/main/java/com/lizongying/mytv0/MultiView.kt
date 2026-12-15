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

    /** Per-cell decode budget. Single-rendition sources (telecom PLTV is
     * 1080p only) ignore the size cap, so line degradation below is what
     * actually saves a low-end box; the cap still helps ABR sources. */
    data class DecodeProfile(
        val maxWidth: Int, val maxHeight: Int, val maxBitrate: Int,
        val targetBufferBytes: Int, val forceLowestBitrate: Boolean,
    )

    fun decodeProfile(count: Int, lowEnd: Boolean): DecodeProfile = when {
        count == 4 && lowEnd -> DecodeProfile(854, 480, 1_200_000, 3 * 1024 * 1024, true)
        count == 4 -> DecodeProfile(1280, 720, 2_000_000, 4 * 1024 * 1024, true)
        lowEnd -> DecodeProfile(1280, 720, 2_500_000, 6 * 1024 * 1024, false)
        else -> DecodeProfile(1920, 1080, 6_000_000, 8 * 1024 * 1024, false)
    }

    /** Height above which a cell must try a lower line on this device. */
    fun degradeHeightLimit(count: Int, lowEnd: Boolean): Int = when {
        count == 4 && lowEnd -> 576
        count == 4 -> 720
        lowEnd -> 720
        else -> 1080
    }

    /** Low-end boxes start on the backup (usually SD) line when one exists:
     * starting on the 1080p line first is what froze cell 0 on the N1. */
    fun startLine(count: Int, lowEnd: Boolean, lineCount: Int): Int =
        if (lowEnd && lineCount > 1) 1 else 0

    fun shouldDegradeLine(
        count: Int, lowEnd: Boolean, height: Int,
        lineIndex: Int, lineCount: Int, attempts: Int,
    ): Boolean = height > degradeHeightLimit(count, lowEnd) &&
        lineIndex + 1 < lineCount && attempts < 2

    /** Lines in try order starting at [start]: start, start+1, ..., wrap. */
    fun lineOrder(start: Int, lineCount: Int): List<Int> =
        if (lineCount <= 0) emptyList()
        else (0 until lineCount).map { (start.coerceIn(0, lineCount - 1) + it) % lineCount }

    /** Next line to try after an error / no-first-frame timeout; -1 = all
     * lines tried. [attempts] = switches already made, so every line gets
     * exactly one try: starting on backup line 1 of 3 goes 1 -> 2 -> 0.
     * (1049 capped switches at 2, so with 3 lines the HD line 0 was never
     * reached when both backups were dead.) */
    fun nextLineAfterError(lineIndex: Int, lineCount: Int, attempts: Int): Int = when {
        lineCount <= 1 || attempts + 1 >= lineCount -> -1
        else -> (lineIndex + 1) % lineCount
    }

    /** No rendered first frame within this long = line is dead/hung or the
     * decoder produced no picture (black cell, no error callback). */
    fun firstFrameTimeoutMs(): Long = 8_000L

    // In-cell status text: a black cell must always say what it is doing.
    fun loadingText(title: String, line: Int, lineCount: Int): String =
        "正在加载\n$title\n线路 ${line + 1}/$lineCount"

    fun switchingText(reason: String, nextLine: Int, lineCount: Int): String =
        "$reason\n换线路 ${nextLine + 1}/$lineCount 重试…"

    fun failedText(title: String): String =
        "$title 播放失败\n所有线路都试过了\nOK 选台，频道+/- 换台"

    /** Stagger cell starts so decoders/network do not all init at once.
     * 4-view staggers wider: N1 decoder init is slow and simultaneous
     * starts left later cells black. */
    fun startDelayMs(cell: Int, count: Int = 2): Long =
        cell.coerceAtLeast(0) * if (count == 4) 800L else 700L

    /** First no-frame timeout: rebind the surface once before switching
     * lines. Field evidence: toggling 2->4 (which rebuilt surfaces) made
     * cell 2 appear, so the stream/decoder were fine, the surface was
     * stale. Rebinding mimics that without a layout switch. */
    fun shouldRebindSurface(firstFrameRendered: Boolean, rebindUsed: Boolean): Boolean =
        !firstFrameRendered && !rebindUsed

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
