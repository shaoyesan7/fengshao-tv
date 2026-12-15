package com.lizongying.mytv0

/** Pure multi-view state: layout, sound-follow selection, per-cell channel switching. */
object MultiView {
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
        val channels: MutableList<Int> = MutableList(4) { i ->
            if (channelCount <= 0) 0 else Math.floorMod(startChannel + i, channelCount)
        }

        fun select(cell: Int): Boolean {
            if (cell !in 0 until count) return false
            selected = cell
            return true
        }

        /** Volume per visible cell: only the selected cell has sound. */
        fun volumes(): List<Float> = (0 until count).map { if (it == selected) 1f else 0f }

        fun toggleCount(): Int {
            count = if (count == 2) 4 else 2
            if (selected >= count) selected = count - 1
            return count
        }

        /** Change channel of the selected cell by delta, wrapping around. Returns new index. */
        fun changeChannel(delta: Int, channelCount: Int): Int {
            if (channelCount <= 0) return channels[selected]
            channels[selected] = Math.floorMod(channels[selected] + delta, channelCount)
            return channels[selected]
        }

        fun fullscreenChannel(): Int = channels[selected]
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
