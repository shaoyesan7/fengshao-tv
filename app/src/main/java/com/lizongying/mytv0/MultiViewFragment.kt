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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.annotation.OptIn
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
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
 * Each cell caps video at 720p with small buffers to survive the N1 (2GB).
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
    private var pickerGroupIndex = 0
    private var pendingPicker: Runnable? = null
    private var state: MultiView.State? = null
    private val players = mutableListOf<ExoPlayer?>()
    private val cellViews = mutableListOf<FrameLayout>()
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
     * Not focusable: remote focus stays on the cells, menu key still works.
     */
    private fun buildTouchBar(): LinearLayout {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun button(text: String, onTap: () -> Unit) = TextView(ctx).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            isFocusable = false
            isClickable = true
            background = GradientDrawable().apply {
                setColor(0x99000000.toInt())
                cornerRadius = 8 * density
                setStroke((1 * density).toInt(), 0xFF00BFA5.toInt())
            }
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
        val exitButton = button("退出") {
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
        cancelPendingPicker()
        state?.closePicker()
        pickerPanel?.visibility = View.GONE
        touchBar?.visibility = View.GONE
        releasePlayers()
        grid?.removeAllViews()
        cellViews.clear()
        titleViews.clear()
        cellResolutions.clear()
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
        val layout = grid ?: return
        releasePlayers()
        layout.removeAllViews()
        cellViews.clear()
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
                cellResolutions.add("")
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
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val label = VideoQuality.label(videoSize.width, videoSize.height)
                if (cell < cellResolutions.size) cellResolutions[cell] = label
                val title = channelTitle(cell)
                if (title.isNotEmpty() && title != "未选频道") {
                    titleViews.getOrNull(cell)?.text =
                        if (label.isEmpty()) title else "$title  $label"
                }
            }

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
        if (st.isEmpty(cell)) return "未选频道"
        return viewModel.listModel.getOrNull(st.channels[cell])?.tv?.title ?: ""
    }

    private fun playCell(cell: Int) {
        val st = state ?: return
        val player = players.getOrNull(cell) ?: return
        if (st.isEmpty(cell)) {
            runCatching { player.stop() }
            runCatching { player.clearMediaItems() }
            titleViews.getOrNull(cell)?.text = "点选频道"
            return
        }
        val source = viewModel.listModel.getOrNull(st.channels[cell]) ?: return
        if (cell < cellResolutions.size) cellResolutions[cell] = ""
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
                    playCell(s2.selected)
                    cellViews.getOrNull(s2.selected)?.requestFocus()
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
        super.onDestroyView()
    }

    companion object {
        private const val TAG = "MultiViewFragment"
    }
}
