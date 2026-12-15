package com.lizongying.mytv0

import MainViewModel
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import com.lizongying.mytv0.models.TVModel

/**
 * Multi-view overlay: 2 cells by default, menu key toggles 4.
 * Sound follows the selected cell; tap selects, double-tap / OK goes fullscreen;
 * up/down changes the selected cell's channel; back exits to single view.
 * Each cell caps video at 720p with small buffers to survive the N1 (2GB).
 */
class MultiViewFragment : Fragment() {

    private lateinit var viewModel: MainViewModel
    private var root: LinearLayout? = null
    private var state: MultiView.State? = null
    private val players = mutableListOf<ExoPlayer?>()
    private val cellViews = mutableListOf<FrameLayout>()
    private val titleViews = mutableListOf<TextView>()
    private var lastTapCell = -1
    private var lastTapTime = 0L
    var active = false
        private set

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        viewModel = ViewModelProvider(requireActivity())[MainViewModel::class.java]
        val layout = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root = layout
        return layout
    }

    fun start() {
        if (viewModel.listModel.isEmpty()) {
            "频道列表为空".showToast()
            return
        }
        val currentId = viewModel.groupModel.getCurrent()?.tv?.id
        val startIndex = viewModel.listModel.indexOfFirst { it.tv.id == currentId }
            .coerceAtLeast(0)
        state = MultiView.State(SP.multiCount, startIndex, viewModel.listModel.size)
        active = true
        rebuild()
    }

    fun stop() {
        active = false
        releasePlayers()
        root?.removeAllViews()
        cellViews.clear()
        titleViews.clear()
    }

    private fun releasePlayers() {
        // Stop and clear before release so decoders/audio are handed back
        // to the main player before it resumes.
        players.forEach {
            runCatching { it?.stop() }
            runCatching { it?.clearMediaItems() }
            runCatching { it?.release() }
        }
        players.clear()
    }

    @OptIn(UnstableApi::class)
    private fun rebuild() {
        val st = state ?: return
        val layout = root ?: return
        releasePlayers()
        layout.removeAllViews()
        cellViews.clear()
        titleViews.clear()

        val rows = if (st.count == 4) 2 else 1
        val cols = 2
        var cell = 0
        for (r in 0 until rows) {
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                )
            }
            for (c in 0 until cols) {
                val index = cell++
                val frame = FrameLayout(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    setBackgroundColor(Color.BLACK)
                }
                val playerView = PlayerView(requireContext()).apply {
                    useController = false
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                val title = TextView(requireContext()).apply {
                    setTextColor(Color.WHITE)
                    setBackgroundColor(0x88000000.toInt())
                    textSize = 14f
                    setPadding(16, 6, 16, 6)
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM or Gravity.START
                    )
                }
                frame.addView(playerView)
                frame.addView(title)
                frame.setOnClickListener { onCellTap(index) }
                frame.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) select(index)
                }
                row.addView(frame)
                cellViews.add(frame)
                titleViews.add(title)
                players.add(createPlayer(playerView, index))
            }
            layout.addView(row)
        }
        for (i in 0 until st.count) playCell(i)
        applySelection()
        cellViews.getOrNull(st.selected)?.requestFocus()
    }

    @OptIn(UnstableApi::class)
    private fun createPlayer(playerView: PlayerView, cell: Int): ExoPlayer {
        val ctx = requireContext()
        val trackSelector = DefaultTrackSelector(ctx).apply {
            setParameters(
                buildUponParameters()
                    .setMaxVideoSize(1280, 720)
                    .setMaxVideoBitrate(4_000_000)
            )
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(5_000, 15_000, 1_000, 2_000)
            .build()
        val renderersFactory = DefaultRenderersFactory(ctx).apply {
            setExtensionRendererMode(
                if (SP.softDecode) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            )
        }
        val player = ExoPlayer.Builder(ctx)
            .setRenderersFactory(renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .build()
        player.playWhenReady = true
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "cell $cell error ${error.errorCodeName}")
                titleViews.getOrNull(cell)?.text =
                    "${channelTitle(cell)}（播放失败，上下键换台）"
            }
        })
        playerView.player = player
        return player
    }

    private fun channelTitle(cell: Int): String {
        val st = state ?: return ""
        return viewModel.listModel.getOrNull(st.channels[cell])?.tv?.title ?: ""
    }

    private fun playCell(cell: Int) {
        val st = state ?: return
        val player = players.getOrNull(cell) ?: return
        val source = viewModel.listModel.getOrNull(st.channels[cell]) ?: return
        titleViews.getOrNull(cell)?.text = source.tv.title
        // Clone the model so multi-view playback never disturbs the main
        // player's ready/errInfo observers or catchup state.
        val model = TVModel(source.tv.copy())
        try {
            val mediaItem = model.getMediaItem()
            if (mediaItem == null) {
                titleViews.getOrNull(cell)?.text = "${source.tv.title}（无播放地址）"
                return
            }
            val mediaSource = model.getMediaSource()
            if (mediaSource != null) player.setMediaSource(mediaSource)
            else player.setMediaItem(mediaItem)
            player.prepare()
            player.play()
        } catch (e: Exception) {
            Log.e(TAG, "cell $cell play failed", e)
            titleViews.getOrNull(cell)?.text = "${source.tv.title}（播放失败）"
        }
    }

    private fun applySelection() {
        val st = state ?: return
        val volumes = st.volumes()
        players.forEachIndexed { i, p -> p?.volume = volumes.getOrElse(i) { 0f } }
        cellViews.forEachIndexed { i, frame ->
            frame.background = GradientDrawable().apply {
                setColor(Color.BLACK)
                setStroke(if (i == st.selected) 6 else 2,
                    if (i == st.selected) 0xFF00BFA5.toInt() else 0xFF444444.toInt())
            }
        }
    }

    fun select(cell: Int) {
        if (state?.select(cell) == true) applySelection()
    }

    private fun onCellTap(cell: Int) {
        val now = System.currentTimeMillis()
        if (cell == lastTapCell && now - lastTapTime < 400) {
            select(cell)
            fullscreen()
            return
        }
        lastTapCell = cell
        lastTapTime = now
        select(cell)
        cellViews.getOrNull(cell)?.requestFocus()
    }

    /** Up/down from remote: change the selected cell's channel. */
    fun changeChannel(delta: Int) {
        val st = state ?: return
        st.changeChannel(delta, viewModel.listModel.size)
        playCell(st.selected)
    }

    fun toggleCount() {
        val st = state ?: return
        SP.multiCount = st.toggleCount()
        rebuild()
        "${st.count}画面".showToast()
    }

    fun fullscreen() {
        val st = state ?: return
        (activity as? MainActivity)?.exitMultiView(st.fullscreenChannel())
    }

    override fun onPause() {
        super.onPause()
        players.forEach { runCatching { it?.pause() } }
    }

    override fun onResume() {
        super.onResume()
        if (active) players.forEach { runCatching { it?.play() } }
    }

    override fun onDestroyView() {
        stop()
        root = null
        super.onDestroyView()
    }

    companion object {
        private const val TAG = "MultiViewFragment"
    }
}
