package com.lizongying.mytv0

import MainViewModel
import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.annotation.OptIn
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import com.lizongying.mytv0.models.TVModel

/**
 * Multi-view overlay: 2 cells by default, menu key or the corner touch
 * button toggles 4 (phones have no menu key); corner button also exits.
 * Sound follows the selected cell. Tap an unselected cell to select it, tap the
 * selected cell (or remote OK) to open the channel picker for that cell,
 * double-tap / long-press OK goes fullscreen; up/down changes the selected
 * cell's channel; back closes the picker first, then exits to single view.
 * N1 (2GB) survival rules, learned the hard way (1048): the main player is
 * fully released before entering (a paused main player still holds a hardware
 * decoder, so cell 2 got none and stayed black while cell 0 froze); cell starts
 * are staggered; non-selected cells have their audio track disabled.
 * 1053 smoothness without quality drop: each cell is a SurfaceView so the
 * hardware decoder writes straight to a display overlay plane. 1049-1052
 * used TextureView, whose GPU compositing of 4x1080p on the N1's Mali-450
 * stuttered and distorted audio even though the same box plays 4x1080p
 * smoothly in other players; the old multi-SurfaceView black cells traced
 * to the paused main player holding a decoder, fixed by the full release
 * above (plus staggered starts and the 1052 auto-rebuild after a pick).
 * Cells start on the first (HD) line and never degrade to SD.
 */
class MultiViewFragment : Fragment() {

    private lateinit var viewModel: MainViewModel
    private var root: FrameLayout? = null
    private var grid: LinearLayout? = null
    private var pickerPanel: LinearLayout? = null
    private var pickerList: RecyclerView? = null
    private var pickerGroupList: RecyclerView? = null
    private var pickerHeader: TextView? = null
    private var touchBar: LinearLayout? = null
    private var toggleButton: TextView? = null
    private var exitButton: TextView? = null
    private var pickerGroupIndex = 0
    private var pendingPicker: Runnable? = null
    private var state: MultiView.State? = null
    private val players = mutableListOf<ExoPlayer?>()
    private val playerViews = mutableListOf<PlayerView>()
    private val trackSelectors = mutableListOf<DefaultTrackSelector?>()
    private val cellLines = mutableListOf<Int>()
    private val cellAttempts = mutableListOf<Int>()
    private val cellAudioOn = mutableListOf<Boolean>()
    private var generation = 0
    private val cellViews = mutableListOf<FrameLayout>()
    private val borderViews = mutableListOf<View>()
    private val titleViews = mutableListOf<TextView>()
    private val cellResolutions = mutableListOf<String>()
    private var lastTapCell = -1
    private var lastTapTime = 0L
    var active = false
        private set

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        viewModel = ViewModelProvider(requireActivity())[MainViewModel::class.java]
        val frame = FrameLayout(requireContext()).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        grid = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        frame.addView(grid)
        frame.addView(buildTouchBar())
        root = frame
        return frame
    }

    /**
     * Corner touch buttons (top-end, semi-transparent): toggle 2/4 and exit.
     * Phones have no menu/back keys in landscape, so these must be tappable.
     * Focusable so a TV remote can reach them (right/up from the top row);
     * MainActivity routes DPAD/OK here while a button holds focus.
     */
    private fun buildTouchBar(): LinearLayout {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun button(text: String, onTap: () -> Unit) = TextView(ctx).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            fun bg(focused: Boolean) = GradientDrawable().apply {
                setColor(if (focused) 0xFF00897B.toInt() else 0x99000000.toInt())
                cornerRadius = 8 * density
                setStroke(((if (focused) 3 else 1) * density).toInt(), 0xFF00BFA5.toInt())
            }
            background = bg(false)
            setOnFocusChangeListener { v, hasFocus -> v.background = bg(hasFocus) }
            val h = (14 * density).toInt()
            val v = (8 * density).toInt()
            setPadding(h, v, h, v)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (8 * density).toInt() }
            setOnClickListener { onTap() }
        }
        toggleButton = button(MultiView.toggleLabel(SP.multiCount)) {
            if (!pickerOpen) toggleCount()
        }
        exitButton = button("退出") {
            if (!pickerOpen) (activity as? MainActivity)?.exitMultiView()
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = (8 * density).toInt()
                marginEnd = (8 * density).toInt()
            }
            addView(toggleButton)
            addView(exitButton)
            elevation = 8 * density
            visibility = View.GONE
        }.also { touchBar = it }
    }

    private fun refreshTouchBar() {
        val st = state
        touchBar?.visibility = if (active && st != null && !st.pickerOpen) View.VISIBLE else View.GONE
        if (st != null) toggleButton?.text = MultiView.toggleLabel(st.count)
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
        refreshTouchBar()
    }

    val pickerOpen: Boolean get() = state?.pickerOpen == true

    fun stop() {
        active = false
        generation++
        cancelPendingPicker()
        state?.closePicker()
        pickerPanel?.visibility = View.GONE
        touchBar?.visibility = View.GONE
        releasePlayers()
        grid?.removeAllViews()
        playerViews.clear()
        cellViews.clear()
        borderViews.clear()
        titleViews.clear()
        cellResolutions.clear()
    }

    private fun releasePlayers() {
        // Detach surfaces first, then stop/clear/release so decoders are
        // handed back before the main player is recreated on exit.
        playerViews.forEach { runCatching { it.player = null } }
        players.forEach {
            runCatching { it?.stop() }
            runCatching { it?.clearMediaItems() }
            runCatching { it?.release() }
        }
        players.clear()
        trackSelectors.clear()
        cellLines.clear()
        cellAttempts.clear()
        cellAudioOn.clear()
    }

    private fun isLowEnd(): Boolean {
        val am = requireContext().getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        if (am.isLowRamDevice) return true
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem in 1..(2_684_354_560L) // <= 2.5 GiB (N1 = 2GB)
    }

    @OptIn(UnstableApi::class)
    private fun rebuild() {
        val st = state ?: return
        val layout = grid ?: return
        generation++
        val gen = generation
        releasePlayers()
        layout.removeAllViews()
        playerViews.clear()
        cellViews.clear()
        borderViews.clear()
        titleViews.clear()
        cellResolutions.clear()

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
                    isClickable = true
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    setBackgroundColor(Color.BLACK)
                }
                // Inflated from XML: surface_type=surface_view has no runtime
                // setter in Media3. SurfaceView per cell for decoder ->
                // overlay-plane direct output (1053, see class doc).
                val playerView = (LayoutInflater.from(requireContext())
                    .inflate(R.layout.multi_cell_player, frame, false) as PlayerView).apply {
                    isFocusable = false
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                // Media-overlay z-order: cell surfaces sit above the window
                // background but below window content, so the title, picker
                // panel and corner buttons still draw over the video.
                (playerView.videoSurfaceView as? SurfaceView)
                    ?.setZOrderMediaOverlay(true)
                // Selection border as an overlay: a SurfaceView punches a
                // hole through the cell frame's own background, so the
                // stroke must live in a view above the surface.
                val border = View(requireContext()).apply {
                    isClickable = false
                    isFocusable = false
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
                frame.addView(border)
                frame.addView(title)
                frame.setOnClickListener { onCellTap(index) }
                frame.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) select(index)
                }
                row.addView(frame)
                cellViews.add(frame)
                borderViews.add(border)
                playerViews.add(playerView)
                titleViews.add(title)
                cellResolutions.add("")
                // Players are created lazily in playCell: empty cells must
                // not hold decoder/memory budget on a 2GB box.
                players.add(null)
                trackSelectors.add(null)
                cellLines.add(0)
                cellAttempts.add(0)
                cellAudioOn.add(false)
            }
            layout.addView(row)
        }
        applySelection()
        // Stagger starts: simultaneous decoder init + network burst is what
        // froze cell 0 / blacked cell 1 on the N1.
        for (i in 0 until st.count) {
            val cell = i
            layout.postDelayed({
                if (active && gen == generation) playCell(cell)
            }, MultiView.startDelayMs(cell))
        }
        layout.post {
            if (active && gen == generation) {
                cellViews.getOrNull(st.selected)?.requestFocus()
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun createPlayer(cell: Int): ExoPlayer {
        val ctx = requireContext()
        val st = state
        val profile = MultiView.decodeProfile(st?.count ?: 2, isLowEnd())
        val trackSelector = DefaultTrackSelector(ctx).apply {
            setParameters(
                buildUponParameters()
                    .setMaxVideoSize(profile.maxWidth, profile.maxHeight)
                    .setMaxVideoBitrate(profile.maxBitrate)
                    .setMaxVideoFrameRate(30)
                    .setForceLowestBitrate(profile.forceLowestBitrate)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    // Only the selected cell decodes audio.
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, cell != st?.selected)
            )
        }
        trackSelectors[cell] = trackSelector
        cellAudioOn[cell] = cell == st?.selected
        // Generous buffers (1053): the old 3-8s / 3MB budget rebuffered
        // under 4-stream jitter and the audio renderer underran
        // (distorted sound). Playback still starts after ~1.5s buffered.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                if (st?.count == 4) 12_000 else 15_000,
                if (st?.count == 4) 24_000 else 30_000,
                1_500, 3_000
            )
            .setTargetBufferBytes(profile.targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val renderersFactory = DefaultRenderersFactory(ctx).apply {
            // Hardware only for video in multi-view, even if single view
            // prefers soft: one software 1080p decode would bury the N1
            // CPU and stutter every cell + distort the selected audio.
            // Decoder fallback OFF so a failed hardware instance errors
            // into the line-switch path instead of silently falling back
            // to the FFmpeg software decoder. MODE_ON still allows the
            // FFmpeg audio renderer when the platform has none (e.g. AC3).
            setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            setEnableDecoderFallback(false)
        }
        val player = ExoPlayer.Builder(ctx)
            .setRenderersFactory(renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .build()
        player.playWhenReady = true
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val label = VideoQuality.label(videoSize.width, videoSize.height)
                if (cell < cellResolutions.size) cellResolutions[cell] = label
                val title = channelTitle(cell)
                if (title.isNotEmpty() && title != "未选频道") {
                    titleViews.getOrNull(cell)?.text =
                        if (label.isEmpty()) title else "$title  $label"
                }
                // 1053: shouldDegradeLine is always false (no quality
                // drop); kept as the single decision point if a future
                // device ever needs degradation again.
                val s2 = state ?: return
                val lineCount = viewModel.listModel
                    .getOrNull(s2.channels.getOrElse(cell) { -1 })?.tv?.uris?.size ?: 0
                if (MultiView.shouldDegradeLine(
                        s2.count, isLowEnd(), videoSize.height,
                        cellLines.getOrElse(cell) { 0 }, lineCount,
                        cellAttempts.getOrElse(cell) { 0 }
                    )
                ) {
                    cellAttempts[cell] = cellAttempts[cell] + 1
                    val next = cellLines[cell] + 1
                    val channelAtPost = s2.channels.getOrElse(cell) { -1 }
                    titleViews.getOrNull(cell)?.post {
                        if (active && state?.channels?.getOrElse(cell) { -1 } == channelAtPost) {
                            playCellLine(cell, next)
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "cell $cell error ${error.errorCodeName}")
                val s2 = state
                val lineCount = s2?.let {
                    viewModel.listModel.getOrNull(it.channels.getOrElse(cell) { -1 })
                        ?.tv?.uris?.size
                } ?: 0
                val next = MultiView.nextLineAfterError(
                    cellLines.getOrElse(cell) { 0 }, lineCount,
                    cellAttempts.getOrElse(cell) { 0 }
                )
                if (next >= 0 && active) {
                    cellAttempts[cell] = cellAttempts[cell] + 1
                    val channelAtPost = s2?.channels?.getOrElse(cell) { -1 } ?: -1
                    titleViews.getOrNull(cell)?.post {
                        if (active && state?.channels?.getOrElse(cell) { -1 } == channelAtPost) {
                            playCellLine(cell, next)
                        }
                    }
                } else {
                    titleViews.getOrNull(cell)?.text =
                        "${channelTitle(cell)}（播放失败，OK选台）"
                }
            }
        })
        playerViews.getOrNull(cell)?.player = player
        players[cell] = player
        return player
    }

    private fun channelTitle(cell: Int): String {
        val st = state ?: return ""
        if (st.isEmpty(cell)) return "未选频道"
        return viewModel.listModel.getOrNull(st.channels[cell])?.tv?.title ?: ""
    }

    private fun playCell(cell: Int) {
        val st = state ?: return
        if (st.isEmpty(cell)) {
            players.getOrNull(cell)?.let {
                runCatching { it.stop() }
                runCatching { it.clearMediaItems() }
            }
            titleViews.getOrNull(cell)?.text = "点选频道"
            return
        }
        val lineCount = viewModel.listModel.getOrNull(st.channels[cell])?.tv?.uris?.size ?: 0
        cellAttempts[cell] = 0
        playCellLine(cell, MultiView.startLine(st.count, isLowEnd(), lineCount))
    }

    private fun playCellLine(cell: Int, line: Int) {
        val st = state ?: return
        if (st.isEmpty(cell)) return
        val source = viewModel.listModel.getOrNull(st.channels[cell]) ?: return
        cellLines[cell] = line
        val player = players.getOrNull(cell) ?: createPlayer(cell)
        if (cell < cellResolutions.size) cellResolutions[cell] = ""
        titleViews.getOrNull(cell)?.text = source.tv.title
        // Clone the model so multi-view playback never disturbs the main
        // player's ready/errInfo observers or catchup state. setReady()
        // on the clone applies tv.videoIndex (the chosen line); it has no
        // observers, so nothing leaks into the main player.
        val model = TVModel(source.tv.copy(videoIndex = line))
        model.setReady()
        try {
            val mediaItem = model.getMediaItem()
            if (mediaItem == null) {
                titleViews.getOrNull(cell)?.text = "${source.tv.title}（无播放地址）"
                return
            }
            val mediaSource = model.getMediaSource()
            if (mediaSource != null) player.setMediaSource(mediaSource)
            else player.setMediaItem(mediaItem)
            player.volume = if (cell == st.selected) 1f else 0f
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
        players.forEachIndexed { i, p ->
            p?.volume = volumes.getOrElse(i) { 0f }
            // Enable audio decoding only on the selected cell.
            val wantAudio = i == st.selected && !st.isEmpty(i)
            if (p != null && cellAudioOn.getOrElse(i) { false } != wantAudio) {
                cellAudioOn[i] = wantAudio
                trackSelectors.getOrNull(i)?.let { selector ->
                    selector.setParameters(
                        selector.buildUponParameters()
                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !wantAudio)
                    )
                }
            }
        }
        borderViews.forEachIndexed { i, border ->
            border.background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(if (i == st.selected) 6 else 2,
                    if (i == st.selected) 0xFF00BFA5.toInt() else 0xFF444444.toInt())
            }
        }
    }

    fun select(cell: Int) {
        if (state?.select(cell) == true) applySelection()
    }

    val touchBarFocused: Boolean
        get() = toggleButton?.hasFocus() == true || exitButton?.hasFocus() == true

    /** Activate the focused corner button (remote OK while it has focus). */
    fun clickFocusedButton(): Boolean {
        val focused = when {
            toggleButton?.hasFocus() == true -> toggleButton
            exitButton?.hasFocus() == true -> exitButton
            else -> null
        } ?: return false
        focused.performClick()
        return true
    }

    /**
     * DPAD spatial navigation: move between cells; right/up from the top row
     * reaches the corner buttons, left/down from the buttons returns to cells.
     */
    fun moveFocus(dx: Int, dy: Int) {
        val st = state ?: return
        if (touchBarFocused) {
            when {
                dx > 0 && toggleButton?.hasFocus() == true -> exitButton?.requestFocus()
                dx < 0 && exitButton?.hasFocus() == true -> toggleButton?.requestFocus()
                dx < 0 || dy > 0 -> cellViews.getOrNull(st.selected)?.requestFocus()
            }
            return
        }
        val col = st.selected % 2
        val row = st.selected / 2
        if ((dx > 0 && col == 1 && row == 0) || (dy < 0 && row == 0)) {
            toggleButton?.requestFocus()
            return
        }
        val target = MultiView.moveSelection(st.selected, st.count, dx, dy)
        select(target)
        cellViews.getOrNull(target)?.requestFocus()
    }

    private fun onCellTap(cell: Int) {
        val st = state ?: return
        if (st.pickerOpen) return
        val now = System.currentTimeMillis()
        val action = MultiView.tapAction(
            wasSelected = st.selected == cell,
            sameCellAsLastTap = cell == lastTapCell,
            msSinceLastTap = now - lastTapTime,
            cellEmpty = st.isEmpty(cell),
        )
        lastTapCell = cell
        lastTapTime = now
        when (action) {
            MultiView.TapAction.FULLSCREEN -> {
                cancelPendingPicker()
                select(cell)
                fullscreen()
            }
            MultiView.TapAction.OPEN_PICKER -> {
                select(cell)
                // Wait out the double-tap window before opening the picker.
                cancelPendingPicker()
                val r = Runnable { openPicker() }
                pendingPicker = r
                cellViews.getOrNull(cell)?.postDelayed(r, 400)
            }
            MultiView.TapAction.SELECT -> select(cell)
        }
    }

    private fun cancelPendingPicker() {
        pendingPicker?.let { cellViews.firstOrNull()?.removeCallbacks(it) }
        pendingPicker = null
    }

    private fun channelGroups(): List<String> = viewModel.listModel.map { it.tv.group }

    /** Channel picker overlay for the selected cell: group column + channels. */
    fun openPicker() {
        val st = state ?: return
        if (!active) return
        cancelPendingPicker()
        st.openPicker()
        val panel = pickerPanel ?: buildPicker().also { root?.addView(it) }
        pickerHeader?.text = "给格${st.selected + 1}选台（当前：${channelTitle(st.selected)}）"
        // Default to the group of the cell's current channel.
        pickerGroupIndex = MultiView.groupIndexOf(channelGroups(), st.channels[st.selected])
        pickerGroupList?.adapter = PickerGroupAdapter()
        pickerList?.adapter = PickerAdapter()
        panel.visibility = View.VISIBLE
        refreshTouchBar()
        (pickerGroupList?.layoutManager as? LinearLayoutManager)
            ?.scrollToPositionWithOffset(pickerGroupIndex, 0)
        val current = st.channels[st.selected]
        val pos = currentGroupIndices().indexOf(current)
        if (pos < 0) focusFirstChannel()
        if (pos >= 0) {
            (pickerList?.layoutManager as? LinearLayoutManager)
                ?.scrollToPositionWithOffset(pos, 0)
            pickerList?.post {
                pickerList?.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus()
            }
        }
    }

    fun closePicker() {
        state?.closePicker()
        pickerPanel?.visibility = View.GONE
        refreshTouchBar()
        state?.let { cellViews.getOrNull(it.selected)?.requestFocus() }
    }

    private fun currentGroupIndices(): List<Int> {
        val groups = MultiView.groups(channelGroups())
        val group = groups.getOrNull(pickerGroupIndex) ?: return emptyList()
        return MultiView.indicesInGroup(channelGroups(), group)
    }

    /** Switch the picker's group; optionally move focus into the channel column. */
    private fun selectPickerGroup(index: Int, focusChannels: Boolean) {
        if (index == pickerGroupIndex && pickerList?.adapter != null) {
            if (focusChannels) focusFirstChannel()
            return
        }
        val previous = pickerGroupIndex
        pickerGroupIndex = index
        // Item-level notify only: a full refresh would drop remote focus.
        pickerGroupList?.adapter?.notifyItemChanged(previous)
        pickerGroupList?.adapter?.notifyItemChanged(index)
        pickerList?.adapter = PickerAdapter()
        (pickerList?.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
        if (focusChannels) focusFirstChannel()
    }

    private fun focusFirstChannel() {
        pickerList?.post {
            pickerList?.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
        }
    }

    private fun buildPicker(): LinearLayout {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xE61A1A1A.toInt())
            layoutParams = FrameLayout.LayoutParams(
                (resources.displayMetrics.widthPixels * 0.56).toInt(),
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END
            )
            visibility = View.GONE
        }
        pickerHeader = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding((16 * density).toInt(), (12 * density).toInt(),
                (16 * density).toInt(), (12 * density).toInt())
        }
        // Left: group column. Right: channels of the selected group.
        // DPAD left/right moves focus between the two columns.
        val columns = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        pickerGroupList = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            setBackgroundColor(0x66000000)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.38f)
        }
        pickerList = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.62f)
        }
        columns.addView(pickerGroupList)
        columns.addView(pickerList)
        panel.addView(pickerHeader)
        panel.addView(columns)
        pickerPanel = panel
        return panel
    }

    private fun pickerRow(parent: ViewGroup, textSizeSp: Float): TextView =
        TextView(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            val d = resources.displayMetrics.density
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            textSize = textSizeSp
            setTextColor(Color.WHITE)
            isFocusable = true
            isClickable = true
        }

    private inner class PickerGroupAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val groups = MultiView.groups(channelGroups())
        override fun getItemCount() = groups.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object : RecyclerView.ViewHolder(pickerRow(parent, 15f)) {}

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val tv = holder.itemView as TextView
            tv.text = groups[position]
            fun bg(hasFocus: Boolean) = when {
                hasFocus -> 0xFF00897B.toInt()
                position == pickerGroupIndex -> 0xFF00695C.toInt()
                else -> Color.TRANSPARENT
            }
            tv.setBackgroundColor(bg(tv.hasFocus()))
            tv.setOnFocusChangeListener { v, hasFocus ->
                v.setBackgroundColor(bg(hasFocus))
                // Focusing a group (remote up/down) previews its channels.
                if (hasFocus) selectPickerGroup(position, focusChannels = false)
            }
            tv.setOnClickListener { selectPickerGroup(position, focusChannels = true) }
        }
    }

    private inner class PickerAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val items = currentGroupIndices()
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object : RecyclerView.ViewHolder(pickerRow(parent, 16f)) {}

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val channelIndex = items[position]
            val tv = holder.itemView as TextView
            val st = state
            val marks = st?.cellsPlaying(channelIndex)
                ?.joinToString("") { " ▶格${it + 1}" } ?: ""
            tv.text = (viewModel.listModel.getOrNull(channelIndex)?.tv?.title ?: "") + marks
            fun bg(hasFocus: Boolean) = when {
                hasFocus -> 0xFF00897B.toInt()
                st != null && st.channels[st.selected] == channelIndex -> 0xFF00695C.toInt()
                else -> Color.TRANSPARENT
            }
            tv.setBackgroundColor(bg(tv.hasFocus()))
            tv.setOnFocusChangeListener { v, hasFocus -> v.setBackgroundColor(bg(hasFocus)) }
            tv.setOnClickListener {
                val s2 = state ?: return@setOnClickListener
                if (s2.pickChannel(channelIndex, viewModel.listModel.size)) {
                    pickerPanel?.visibility = View.GONE
                    refreshTouchBar()
                    // 1052: do NOT just playCell into the existing grid --
                    // on the N1 that left the picked cell black until the
                    // user manually toggled 2->4. Automatically redo the
                    // toggle's full layout rebuild (same count, channels
                    // preserved, staggered restart) so the picked cell
                    // comes up the same proven way.
                    scheduleAutoRebuild()
                }
            }
        }
    }

    /** Up/down from remote: change the selected cell's channel. */
    fun changeChannel(delta: Int) {
        val st = state ?: return
        if (st.isEmpty(st.selected)) { openPicker(); return }
        st.changeChannel(delta, viewModel.listModel.size)
        playCell(st.selected)
    }

    /**
     * Automatic layout rebuild after a picker pick, simulating the manual
     * 2<->4 toggle that was the only thing making a newly picked cell
     * appear on the N1 (1049 field evidence). Same count and channels,
     * just rebuild() again. Cancelled implicitly if anything else rebuilds
     * or exits first (generation moves on), or if the picker reopened.
     */
    private fun scheduleAutoRebuild() {
        val gen = generation
        grid?.postDelayed({
            if (active && gen == generation && !pickerOpen) {
                rebuild()
                refreshTouchBar()
            }
        }, MultiView.autoRebuildDelayMs())
    }

    fun toggleCount() {
        val st = state ?: return
        SP.multiCount = st.toggleCount()
        rebuild()
        refreshTouchBar()
        "${st.count}画面".showToast()
    }

    fun fullscreen() {
        val st = state ?: return
        if (st.isEmpty(st.selected)) { openPicker(); return }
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
        grid = null
        pickerPanel = null
        pickerList = null
        pickerGroupList = null
        pickerHeader = null
        touchBar = null
        toggleButton = null
        exitButton = null
        super.onDestroyView()
    }

    companion object {
        private const val TAG = "MultiViewFragment"
    }
}
