package com.lizongying.mytv0

import MainViewModel
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.PopupWindow
import android.widget.RelativeLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.lizongying.mytv0.databinding.SettingsWebBinding
import com.lizongying.mytv0.models.TVModel
import java.util.Locale
import kotlin.math.abs


class MainActivity : AppCompatActivity() {

    private var ok = 0
    private var playerFragment = PlayerFragment()
    private val errorFragment = ErrorFragment()
    private val loadingFragment = LoadingFragment()
    private var infoFragment = InfoFragment()
    private var channelFragment = ChannelFragment()
    private var timeFragment = TimeFragment()
    private var menuFragment = MenuFragment()
    private var settingFragment = SettingFragment()
    private var programFragment = ProgramFragment()
    private var multiViewFragment = MultiViewFragment()
    private var quickBarFragment = QuickBarFragment()

    private val handler = Handler(Looper.myLooper()!!)
    private val delayHideMenu = UiTimeouts.MENU_HIDE_MS
    private val delayHideSetting = 3 * 60 * 1000L

    private var doubleBackToExitPressedOnce = false
    // Guards delayed multi-view enter/exit actions against rapid toggling.
    private var multiTransition = 0

    private lateinit var gestureDetector: GestureDetector

    private var server: SimpleServer? = null

    private lateinit var viewModel: MainViewModel

    private var isSafeToPerformFragmentTransactions = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

//        requestWindowFeature(FEATURE_NO_TITLE)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        )

        val windowInsetsController = WindowCompat.getInsetsController(window, window.decorView)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            windowInsetsController.let { controller ->
                controller.isAppearanceLightNavigationBars = true
                controller.isAppearanceLightStatusBars = true
                controller.hide(WindowInsetsCompat.Type.statusBars())
                controller.hide(WindowInsetsCompat.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }

        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.navigationBarDividerColor = Color.TRANSPARENT
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.setAttributes(lp)
        }

        window.decorView.apply {
            systemUiVisibility =
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_IMMERSIVE
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContentView(R.layout.activity_main)

        viewModel = ViewModelProvider(this)[MainViewModel::class.java]
        viewModel.init(this)

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .add(R.id.main_browse_fragment, playerFragment)
                .add(R.id.main_browse_fragment, infoFragment)
                .add(R.id.main_browse_fragment, channelFragment)
                .commitNowAllowingStateLoss()
        }
    }

    fun updateMenuSize() {
        menuFragment.updateSize()
    }

    fun ready(tag: String) {
        Log.i(TAG, "ready $tag")
        ok++
        if (ok == 2) {
            Log.i(TAG, "all ready")

            gestureDetector = GestureDetector(this, GestureListener(this))

            viewModel.groupModel.change.observe(this) { _ ->
                Log.i(TAG, "group changed")
                if (viewModel.groupModel.tvGroup.value != null) {
                    watch()
                    menuFragment.update()
                }
            }

//            if (SP.defaultLike) {
//                TVList.groupModel.setPosition(0)
//                val tvModel = TVList.listModel.find { it.like.value as Boolean }
//                TVList.setPosition(tvModel?.tv?.id ?: 0)
//                "播放收藏频道".showToast()
//            }

            viewModel.channelsOk.observe(this) { it ->
                if (it) {
                    val prevGroup = viewModel.groupModel.positionValue
                    val tvModel = if (SP.channel > 0) {
                        val position = if (SP.channel < viewModel.listModel.size) {
                            // R.string.play_default_channel.showToast()
                            SP.channel - 1
                        } else {
                            // R.string.default_channel_out_of_range.showToast()
                            SP.channel = 0
                            0
                        }
                        Log.i(TAG, "播放默認頻道")
                        viewModel.groupModel.getPosition(position)
                    } else {
//                if (SP.position < 0 || SP.position >= TVList.groupModel.getAllList()!!
//                        .size()
//                ) {
//                    // R.string.last_channel_out_of_range.showToast()
//                    0
//                } else {
//                    // R.string.play_last_channel.showToast()
//                    SP.position
//                }
                        Log.i(TAG, "播放上次頻道")
                        viewModel.groupModel.getCurrent()
                    }
                    viewModel.groupModel.setPositionPlaying()
                    viewModel.groupModel.getCurrentList()
                        ?.let {
                            Log.i(TAG, "當前組 ${it.getName()}")
                            it.setPositionPlaying()
                        }
                    tvModel?.setReady()

                    val currentGroup = viewModel.groupModel.positionValue
                    if (currentGroup != prevGroup) {
                        Log.i(TAG, "group change")
                        menuFragment.updateList(currentGroup)
                    }

                    viewModel.groupModel.isInLikeMode =
                        SP.defaultLike && viewModel.groupModel.positionValue == 0
                    if (viewModel.groupModel.isInLikeMode) {
//                R.string.favorite_mode.showToast()
                    } else {
//                R.string.standard_mode.showToast()
                    }

                    // TODO group position
                    viewModel.updateEPG()
                }
            }

            Utils.isp.observe(this) {
                val id = when (it) {
//                    ISP.CHINA_MOBILE -> R.raw.mobile
//                    ISP.IPV6->R.raw.ipv6
                    else -> 0
                }

                if (id == 0) {
                    return@observe
                }

                resources.openRawResource(id).bufferedReader()
                    .use { i ->
                        val channels = i.readText()
                        if (channels.isNotEmpty()) {
                            viewModel.tryStr2Channels(channels, null, "")
                        } else {
                            Log.w(TAG, "$it is empty")
                        }
                    }
            }

            server = SimpleServer(this, viewModel)

            viewModel.updateConfig()
        }
    }

    // Models already observed. watch() runs on every group change;
    // re-observing all ~2000 channels each time stacked observers
    // and replayed every like value (2000 SP writes + favorites
    // churn on Main) -- a freeze/kill on weak TV boxes.
    private val watchedModels: MutableSet<TVModel> =
        java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    private fun watch() {
        viewModel.listModel.filter { watchedModels.add(it) }.forEach { tvModel ->
            tvModel.errInfo.observe(this) { _ ->

                if (tvModel.errInfo.value != null
//                    && tvModel.tv.id == TVList.positionValue
                ) {
                    hideFragment(loadingFragment)
                    if (tvModel.errInfo.value == "") {
                        Log.i(TAG, "${tvModel.tv.title} playing")
                        hideFragment(errorFragment)
                        showFragment(playerFragment)
                    } else {
                        Log.i(TAG, "${tvModel.tv.title} ${tvModel.errInfo.value.toString()}")
                        hideFragment(playerFragment)
                        errorFragment.setMsg(
                            tvModel.errInfo.value.toString() +
                                "\n上下换台 · OK快捷条 · 左键频道列表"
                        )
                        showFragment(errorFragment)
                    }
                }
            }

            tvModel.ready.observe(this) { _ ->

                // not first time && channel is not changed
                if (tvModel.ready.value != null
//                    && tvModel.tv.id == TVList.positionValue
                ) {
                    Log.i(TAG, "${tvModel.tv.title} 嘗試播放")
                    hideFragment(errorFragment)
                    showFragment(loadingFragment)
                    playerFragment.play(tvModel)
                    infoFragment.show(tvModel, playerFragment.videoLabel)
                    if (SP.channelNum) {
                        channelFragment.show(tvModel)
                    }
                }
            }

            var likeSeen = false
            tvModel.like.observe(this) { _ ->
                // First emission is the stored state, already
                // applied in bulk by applyChannels; only react
                // to real toggles after that.
                if (!likeSeen) {
                    likeSeen = true
                    return@observe
                }
                if (tvModel.like.value != null && tvModel.tv.id != -1) {
                    val liked = tvModel.like.value as Boolean
                    if (liked) {
                        viewModel.groupModel.getFavoritesList()?.replaceTVModel(tvModel)
                    } else {
                        viewModel.groupModel.getFavoritesList()
                            ?.removeTVModel(tvModel.tv.id)
                    }
                    SP.setLike(tvModel.tv.id, liked)
                }
            }
        }
    }

    private fun errorPageGestureActive(): Boolean =
        errorFragment.isAdded && !errorFragment.isHidden &&
            !panelVisible() && !quickBarVisible() && !multiViewFragment.active &&
            ::gestureDetector.isInitialized

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        // 错误页时手势已在 dispatchTouchEvent 喂过，避免重复触发
        // （单击快捷条会被开关两次）。
        if (event != null && !errorPageGestureActive()) {
            gestureDetector.onTouchEvent(event)
        }
        return super.onTouchEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent?): Boolean {
        // 播放错误页显示且无面板时，触摸手势（单击快捷条/上下滑换台/
        // 长按节目单）必须照常可用，不能被错误页子视图吞掉。
        if (event != null && errorPageGestureActive()) {
            gestureDetector.onTouchEvent(event)
        }
        return super.dispatchTouchEvent(event)
    }

    private inner class GestureListener(context: Context) :
        GestureDetector.SimpleOnGestureListener() {

        private var screenWidth = windowManager.defaultDisplay.width
        private var screenHeight = windowManager.defaultDisplay.height
        private val audioManager = context.getSystemService(AUDIO_SERVICE) as AudioManager

        private var maxVolume = 0

        init {
            maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        }

        override fun onDown(e: MotionEvent): Boolean {
            playerFragment.hideVolumeNow()
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            // 单击呼出底部快捷条（频道列表在条内第一项），再点空白收起。
            if (quickBarVisible()) hideQuickBar() else showQuickBar()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            showSetting()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            showProgram()
        }

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float
        ): Boolean {
            val oldX = e1?.rawX ?: 0f
            val oldY = e1?.rawY ?: 0f
            val newX = e2.rawX
            val newY = e2.rawY
            if (oldX > screenWidth / 3 && oldX < screenWidth * 2 / 3 && abs(newX - oldX) < abs(newY - oldY)) {
                if (velocityY > 0) {
                    if ((!menuFragment.isAdded || menuFragment.isHidden) && (!settingFragment.isAdded || settingFragment.isHidden)) {
                        prev()
                    }
                }
                if (velocityY < 0) {
                    if ((!menuFragment.isAdded || menuFragment.isHidden) && (!settingFragment.isAdded || settingFragment.isHidden)) {
                        next()
                    }
                }
            }

            return super.onFling(e1, e2, velocityX, velocityY)
        }

        private var lastScrollTime: Long = 0
        private var decayFactor: Float = 1.0f

        override fun onScroll(
            e1: MotionEvent?,
            e2: MotionEvent,
            distanceX: Float,
            distanceY: Float
        ): Boolean {
            val oldX = e1?.rawX ?: 0f
            val oldY = e1?.rawY ?: 0f
            val newX = e2.rawX
            val newY = e2.rawY

            if (oldX < screenWidth / 3) {
                val currentTime = System.currentTimeMillis()
                val deltaTime = currentTime - lastScrollTime
                lastScrollTime = currentTime

                decayFactor =
                    0.01f.coerceAtLeast(decayFactor - 0.03f * deltaTime)
                val delta =
                    ((oldY - newY) * decayFactor * 0.2 / screenHeight).toFloat()
                adjustBrightness(delta)
                decayFactor = 1.0f
                return super.onScroll(e1, e2, distanceX, distanceY)
            }

            if (oldX > screenWidth * 2 / 3 && abs(distanceY) > abs(distanceX)) {
                val currentTime = System.currentTimeMillis()
                val deltaTime = currentTime - lastScrollTime
                lastScrollTime = currentTime

                decayFactor =
                    0.01f.coerceAtLeast(decayFactor - 0.03f * deltaTime)
                val delta =
                    ((oldY - newY) * maxVolume * decayFactor * 0.2 / screenHeight).toInt()
                adjustVolume(delta)
                decayFactor = 1.0f
                return super.onScroll(e1, e2, distanceX, distanceY)
            }

            return super.onScroll(e1, e2, distanceX, distanceY)
        }

        private fun adjustVolume(deltaVolume: Int) {
            val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)

            var newVolume = currentVolume + deltaVolume

            if (newVolume < 0) {
                newVolume = 0
            } else if (newVolume > maxVolume) {
                newVolume = maxVolume
            }

            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVolume, 0)

            playerFragment.setVolumeMax(maxVolume * 100)
            playerFragment.setVolume(newVolume.toInt() * 100, true)
            playerFragment.showVolume(View.VISIBLE)
        }

        private fun adjustBrightness(deltaBrightness: Float) {
            var brightness = window.attributes.screenBrightness

            brightness += deltaBrightness
            brightness = 0.1f.coerceAtLeast(0.9f.coerceAtMost(brightness))

            val attributes = window.attributes.apply {
                screenBrightness = brightness
            }
            window.attributes = attributes

            playerFragment.setVolumeMax(100)
            playerFragment.setVolume((brightness * 100).toInt())
            playerFragment.showVolume(View.VISIBLE)
        }
    }

    fun enterMultiView() {
        if (multiViewFragment.active) return
        hideQuickBar()
        hideFragment(settingFragment)
        hideFragment(menuFragment)
        hideFragment(programFragment)
        // Release (not pause) the main player and hide its surface first:
        // on the N1 a paused main player holds a hardware decoder and its
        // SurfaceView, which blacked/froze the multi-view cells.
        playerFragment.releaseForMultiView()
        hideFragment(playerFragment)
        showFragment(multiViewFragment)
        val token = ++multiTransition
        // Give the decoder a moment to actually free before cells init.
        window.decorView.postDelayed({
            if (token != multiTransition) return@postDelayed
            multiViewFragment.start()
            "多画面：方向键选格，OK选台，长按OK全屏，频道+/-换台，菜单键或右上角按钮切2/4，返回退出".showToast()
        }, 300)
    }

    /** Exit multi-view; channelIndex >= 0 plays that channel fullscreen. */
    fun exitMultiView(channelIndex: Int = -1) {
        multiTransition++
        val token = multiTransition
        multiViewFragment.stop()
        hideFragment(multiViewFragment)
        showFragment(playerFragment)
        // Post so cell players finish releasing decoders before the main
        // player is recreated (it was fully released on entry).
        window.decorView.postDelayed({
            if (token != multiTransition) return@postDelayed
            if (channelIndex >= 0) {
                playerFragment.ensurePlayer()
                play(channelIndex)
            } else {
                playerFragment.resumePlayback()
            }
        }, 300)
    }

    private fun panelVisible(): Boolean =
        (menuFragment.isAdded && !menuFragment.isHidden) ||
            (programFragment.isAdded && !programFragment.isHidden) ||
            (settingFragment.isAdded && !settingFragment.isHidden)

    /** 播放器分辨率变化（切台/换线路）：同步切台信息与快捷条。 */
    fun onVideoSize(label: String) {
        infoFragment.setResolution(label)
        if (quickBarVisible()) quickBarFragment.setResolution(label)
    }

    fun quickBarVisible(): Boolean =
        quickBarFragment.isAdded && !quickBarFragment.isHidden && quickBarFragment.state.visible

    private fun quickItems(): List<QuickBar.Item> {
        val model = viewModel.groupModel.getPlaying()
        return QuickBar.items(
            isCatchup = model?.isCatchup == true,
            lineIndex = model?.videoIndexValue ?: 0,
            lineCount = model?.tv?.uris?.size ?: 0,
            liked = model?.like?.value == true,
            softDecode = SP.softDecode,
        )
    }

    /** 呼出底部快捷条；菜单/节目单/设置/多画面开着时不叠。 */
    fun showQuickBar() {
        if (multiViewFragment.active) return
        if (menuFragment.isAdded && !menuFragment.isHidden) return
        if (programFragment.isAdded && !programFragment.isHidden) return
        if (settingFragment.isAdded && !settingFragment.isHidden) return
        showFragment(quickBarFragment)
        // Fragment 事务异步，attach 后再建按钮拿焦点。
        window.decorView.post { quickBarFragment.showWith(quickItems(), playerFragment.videoLabel) }
    }

    fun hideQuickBar() {
        quickBarFragment.onHidden()
        hideFragment(quickBarFragment)
    }

    fun onQuickAction(action: QuickBar.Action) {
        if (QuickBar.closesAfter(action)) hideQuickBar()
        val model = viewModel.groupModel.getPlaying()
        when (action) {
            QuickBar.Action.CHANNELS -> showFragment(menuFragment)
            QuickBar.Action.PROGRAM -> showProgram()
            QuickBar.Action.MULTI_VIEW -> enterMultiView()
            QuickBar.Action.SETTING -> showSetting()
            QuickBar.Action.REWIND -> {
                if (!playerFragment.seekBy(-30_000)) "当前不能快退（直播未进时移）".showToast()
                quickBarFragment.refresh(quickItems(), playerFragment.videoLabel)
            }
            QuickBar.Action.FAST_FORWARD -> {
                if (!playerFragment.seekBy(30_000)) "当前不能快进（直播未进时移）".showToast()
                quickBarFragment.refresh(quickItems(), playerFragment.videoLabel)
            }
            QuickBar.Action.LINE -> {
                val next = model?.switchNextLine() ?: -1
                if (next < 0) "这个频道只有一条线路".showToast()
                else "已切到线路 ${next + 1}/${model!!.tv.uris.size}".showToast()
                quickBarFragment.refresh(quickItems(), playerFragment.videoLabel)
            }
            QuickBar.Action.FAVORITE -> {
                if (model == null) "还没有正在播的频道".showToast()
                else {
                    val liked = model.like.value != true
                    model.setLike(liked)
                    (if (liked) "已收藏 ${model.tv.title}" else "已取消收藏 ${model.tv.title}").showToast()
                }
                quickBarFragment.refresh(quickItems(), playerFragment.videoLabel)
            }
            QuickBar.Action.DECODE -> {
                SP.softDecode = !SP.softDecode
                switchSoftDecode()
                (if (SP.softDecode) "已切软解" else "已切硬解").showToast()
                quickBarFragment.refresh(quickItems(), playerFragment.videoLabel)
            }
            QuickBar.Action.EXIT -> finish()
            QuickBar.Action.TIMESHIFT -> {
                if (model == null) {
                    "还没有正在播的频道".showToast()
                    return
                }
                val now = System.currentTimeMillis() / 1000
                val current = ProgramGuide.currentProgram(model.epgValue, now)
                when (QuickBar.timeshiftPlan(model.isCatchup, current != null, model.hasCatchup)) {
                    QuickBar.TimeshiftPlan.BACK_TO_LIVE -> {
                        model.setReady()
                        "已回直播".showToast()
                    }
                    QuickBar.TimeshiftPlan.PLAY_CURRENT_FROM_START -> {
                        val error = model.playCatchup(current!!)
                        if (error != null) error.showToast()
                        else "时移：${current.title} 从头看".showToast()
                    }
                    QuickBar.TimeshiftPlan.NO_PROGRAM -> "这个频道没有节目单，不能时移".showToast()
                    QuickBar.TimeshiftPlan.NO_CATCHUP -> "这个频道不支持回看/时移".showToast()
                }
            }
        }
    }

    fun onPlayEnd() {
        val tvModel = viewModel.groupModel.getPlaying()!!
        if (SP.repeatInfo) {
            infoFragment.show(tvModel, playerFragment.videoLabel)
            if (SP.channelNum) {
                channelFragment.show(tvModel)
            }
        }
    }

    fun play(position: Int): Boolean {
        return if (position > -1 && position < viewModel.groupModel.getAllList()!!.size()) {
            val prevGroup = viewModel.groupModel.positionValue
            val tvModel = viewModel.groupModel.getPosition(position)

            tvModel?.setReady()
            viewModel.groupModel.setPositionPlaying()
            viewModel.groupModel.getCurrentList()?.setPositionPlaying()

            val currentGroup = viewModel.groupModel.positionValue
            if (currentGroup != prevGroup) {
                menuFragment.updateList(currentGroup)
            }
            true
        } else {
            R.string.channel_not_exist.showToast()
            false
        }
    }

    fun prev() {
        val prevGroup = viewModel.groupModel.positionValue
        val tvModel =
            if (SP.defaultLike && viewModel.groupModel.isInLikeMode && viewModel.groupModel.getFavoritesList() != null
            ) {
                viewModel.groupModel.getPrev(true)
            } else {
                viewModel.groupModel.getPrev()
            }

        tvModel?.setReady()
        viewModel.groupModel.setPositionPlaying()
        viewModel.groupModel.getCurrentList()?.setPositionPlaying()

        val currentGroup = viewModel.groupModel.positionValue
        if (currentGroup != prevGroup) {
            menuFragment.updateList(currentGroup)
        }
    }

    fun next() {
        val prevGroup = viewModel.groupModel.positionValue
        val tvModel =
            if (SP.defaultLike && viewModel.groupModel.isInLikeMode && viewModel.groupModel.getFavoritesList() != null
            ) {
                viewModel.groupModel.getNext(true)
            } else {
                viewModel.groupModel.getNext()
            }

        tvModel?.setReady()
        viewModel.groupModel.setPositionPlaying()
        viewModel.groupModel.getCurrentList()?.setPositionPlaying()

        val currentGroup = viewModel.groupModel.positionValue
        if (currentGroup != prevGroup) {
            menuFragment.updateList(currentGroup)
        }
    }

    private fun showFragment(fragment: Fragment) {
        if (!isSafeToPerformFragmentTransactions) {
            return
        }

        if (!fragment.isAdded) {
            supportFragmentManager.beginTransaction()
                .add(R.id.main_browse_fragment, fragment)
                .commitAllowingStateLoss()
        } else if (fragment.isHidden) {
            supportFragmentManager.beginTransaction()
                .show(fragment)
                .commitAllowingStateLoss()
        }
        // 所有 fragment 共用一个容器，显示顺序即层级：后显示的必须置顶，
        // 否则全屏错误页会盖住先打开的频道列表/快捷条，看起来像锁死
        // （2026-12-15 辽宁移动播放错误后切不了台真机 bug）。
        window.decorView.post { fragment.view?.bringToFront() }
    }

    private fun hideFragment(fragment: Fragment) {
        if (!isSafeToPerformFragmentTransactions) {
            return
        }

        if (!fragment.isAdded || fragment.isHidden) {
            return
        }

        supportFragmentManager.beginTransaction()
            .hide(fragment)
            .commitAllowingStateLoss()
    }

    fun menuActive() {
        handler.removeCallbacks(hideMenu)
        handler.postDelayed(hideMenu, delayHideMenu)
    }

    private val hideMenu = Runnable {
        if (!isFinishing && !supportFragmentManager.isStateSaved) {
            if (!menuFragment.isHidden) {
                supportFragmentManager.beginTransaction()
                    .hide(menuFragment)
                    .commitAllowingStateLoss()
            }
        }
    }

    fun switchSoftDecode() {
        if (!playerFragment.isAdded || playerFragment.isHidden) {
            return
        }

        playerFragment.updatePlayer()
    }

    fun settingActive() {
        handler.removeCallbacks(hideSetting)
        handler.postDelayed(hideSetting, delayHideSetting)
    }

    private val hideSetting = Runnable {
        hideFragment(settingFragment)
        showTimeFragment()
    }

    fun showTimeFragment() {
        if (SP.time) {
            showFragment(timeFragment)
        } else {
            hideFragment(timeFragment)
        }
    }

    private fun showChannel(channel: Int) {
        if (!menuFragment.isHidden) {
            return
        }

        if (settingFragment.isVisible) {
            return
        }

//        if (SP.channelNum) {
//            channelFragment.show(channel)
//        }
        channelFragment.show(channel)
    }


    private fun channelUp() {
        if (programFragment.isAdded && !programFragment.isHidden) {
            return
        }

        if ((!menuFragment.isAdded || menuFragment.isHidden) && (!settingFragment.isAdded || settingFragment.isHidden)) {
            if (SP.channelReversal) {
                next()
                return
            }
            prev()
        }
    }

    private fun channelDown() {
        if (programFragment.isAdded && !programFragment.isHidden) {
            return
        }

        if ((!menuFragment.isAdded || menuFragment.isHidden) && (!settingFragment.isAdded || settingFragment.isHidden)) {
            if (SP.channelReversal) {
                prev()
                return
            }
            next()
        }
    }

    private fun back() {
        if (quickBarVisible()) {
            hideQuickBar()
            return
        }

        if (multiViewFragment.active || multiTransition % 2 == 1) {
            if (multiViewFragment.pickerOpen) multiViewFragment.closePicker()
            else exitMultiView()
            return
        }

        if (menuFragment.isAdded && !menuFragment.isHidden) {
            hideFragment(menuFragment)
            return
        }

        if (programFragment.isAdded && !programFragment.isHidden) {
            hideFragment(programFragment)
            return
        }

        if (settingFragment.isAdded && !settingFragment.isHidden) {
            hideFragment(settingFragment)
            showTimeFragment()
            return
        }

        if (channelFragment.isAdded && channelFragment.isVisible) {
            channelFragment.hideSelf()
            return
        }

        if (doubleBackToExitPressedOnce) {
            super.onBackPressed()
            return
        }

        doubleBackToExitPressedOnce = true
        R.string.press_again_to_exit.showToast()

        Handler(Looper.getMainLooper()).postDelayed({
            doubleBackToExitPressedOnce = false
        }, 2000)
    }

    private fun showSetting() {
        if (programFragment.isAdded && !programFragment.isHidden) {
            return
        }

        if (menuFragment.isAdded && !menuFragment.isHidden) {
            return
        }

        showFragment(settingFragment)

        settingActive()
    }

    private fun showProgram() {
        if (menuFragment.isAdded && !menuFragment.isHidden) {
            return
        }

        if (settingFragment.isAdded && !settingFragment.isHidden) {
            return
        }

        viewModel.groupModel.getPlaying()?.let {
            if (it.epgValue.isEmpty()) {
                R.string.epg_is_empty.showToast()
                return
            }
        }

        showFragment(programFragment)
    }

    private fun hideProgram(): Boolean {
        if (!programFragment.isAdded || programFragment.isHidden) {
            return false
        }

        hideFragment(programFragment)
        return true
    }

    fun showWebViewPopup(url: String) {
        val binding = SettingsWebBinding.inflate(layoutInflater)

        val webView = binding.web
        webView.settings.javaScriptEnabled = true
        webView.isFocusableInTouchMode = true
        webView.isFocusable = true
        webView.loadUrl(url)

        val popupWindow = PopupWindow(
            binding.root,
            RelativeLayout.LayoutParams.MATCH_PARENT,
            RelativeLayout.LayoutParams.MATCH_PARENT
        )

        popupWindow.inputMethodMode = PopupWindow.INPUT_METHOD_NEEDED
        popupWindow.isFocusable = true
        popupWindow.isTouchable = true

        popupWindow.isClippingEnabled = false

        popupWindow.showAtLocation(window.decorView, Gravity.CENTER, 0, 0)

        webView.requestFocus()

        binding.close.setOnClickListener {
            popupWindow.dismiss()
        }
    }

    fun onKey(keyCode: Int): Boolean {
        Log.d(TAG, "keyCode $keyCode")
        if (multiViewFragment.active) {
            if (multiViewFragment.pickerOpen) {
                // Picker list handles up/down/OK via focus; back only closes it.
                if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                    multiViewFragment.closePicker()
                    return true
                }
                return false
            }
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    exitMultiView()
                    return true
                }
                KeyEvent.KEYCODE_MENU -> {
                    multiViewFragment.toggleCount()
                    return true
                }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                    // Short OK opens the picker (long OK = fullscreen, see onKeyDown).
                    multiViewFragment.openPicker()
                    return true
                }
                // DPAD moves between cells (and up/right to the corner
                // buttons); channel keys change the selected cell's channel.
                // Up/down used to change channel, which made the bottom row
                // and the buttons unreachable by remote in 4-view.
                KeyEvent.KEYCODE_DPAD_UP -> { multiViewFragment.moveFocus(0, -1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { multiViewFragment.moveFocus(0, 1); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { multiViewFragment.moveFocus(-1, 0); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { multiViewFragment.moveFocus(1, 0); return true }
                KeyEvent.KEYCODE_CHANNEL_UP -> {
                    multiViewFragment.changeChannel(-1)
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    multiViewFragment.changeChannel(1)
                    return true
                }
            }
        }
        if (quickBarVisible()) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { quickBarFragment.moveFocus(-1); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { quickBarFragment.moveFocus(1); return true }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                    quickBarFragment.focusedAction()?.let { onQuickAction(it) }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    hideQuickBar()
                    return true
                }
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_0,
            KeyEvent.KEYCODE_1,
            KeyEvent.KEYCODE_2,
            KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_5,
            KeyEvent.KEYCODE_6,
            KeyEvent.KEYCODE_7,
            KeyEvent.KEYCODE_8,
            KeyEvent.KEYCODE_9,
                -> {
                showChannel(keyCode - 7)
                return true
            }

            KeyEvent.KEYCODE_ESCAPE -> {
                back()
                return true
            }

            KeyEvent.KEYCODE_BACK -> {
                back()
                return true
            }

            KeyEvent.KEYCODE_BOOKMARK -> {
                showSetting()
                return true
            }

            KeyEvent.KEYCODE_UNKNOWN -> {
                showSetting()
                return true
            }

            KeyEvent.KEYCODE_HELP -> {
                showSetting()
                return true
            }

            KeyEvent.KEYCODE_SETTINGS -> {
                showSetting()
                return true
            }

            KeyEvent.KEYCODE_MENU -> {
                // 菜单键=设置，再按关闭（KeyMap 定版）。
                if (settingFragment.isAdded && !settingFragment.isHidden) {
                    hideFragment(settingFragment)
                    showTimeFragment()
                } else if (!panelVisible()) {
                    hideQuickBar()
                    showSetting()
                }
                return true
            }

            KeyEvent.KEYCODE_ENTER -> {
                if (channelFragment.isAdded && channelFragment.isVisible) {
                    channelFragment.playNow()
                    return true
                }

                showQuickBar()
            }

            KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (channelFragment.isAdded && channelFragment.isVisible) {
                    channelFragment.playNow()
                    return true
                }

                showQuickBar()
            }

            KeyEvent.KEYCODE_DPAD_UP -> {
                channelUp()
            }

            KeyEvent.KEYCODE_CHANNEL_UP -> {
                channelUp()
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> {
                channelDown()
            }

            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                channelDown()
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> {
                // 左键=频道组/频道列表；面板开着时左右是内部焦点，不触发。
                if (!panelVisible()) {
                    hideQuickBar()
                    showFragment(menuFragment)
                    return true
                }
                return false
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                // 右键=节目单/回看。
                if (!panelVisible()) {
                    hideQuickBar()
                    showProgram()
                    return true
                }
                return false
            }

            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                return playerFragment.seekBy(-30_000)
            }

            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                return playerFragment.seekBy(30_000)
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                return playerFragment.togglePause()
            }
        }
        return false
    }

    private var okLongPressed = false

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (multiViewFragment.active && !multiViewFragment.pickerOpen &&
            multiViewFragment.touchBarFocused &&
            (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER)
        ) {
            if (event?.repeatCount == 0) multiViewFragment.clickFocusedButton()
            return true
        }
        if (multiViewFragment.active && !multiViewFragment.pickerOpen &&
            (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER)
        ) {
            if (event?.repeatCount == 0) {
                okLongPressed = false
                event.startTracking()
            }
            return true
        }
        if (onKey(keyCode)) {
            return true
        }

        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent?): Boolean {
        if (multiViewFragment.active && !multiViewFragment.pickerOpen &&
            (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER)
        ) {
            okLongPressed = true
            multiViewFragment.fullscreen()
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (multiViewFragment.active && multiViewFragment.touchBarFocused &&
            (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER)
        ) {
            return true // already activated on key-down
        }
        if (multiViewFragment.active && !multiViewFragment.pickerOpen &&
            (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER)
        ) {
            if (!okLongPressed) multiViewFragment.openPicker()
            okLongPressed = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onResume() {
        super.onResume()

        isSafeToPerformFragmentTransactions = true

        showTimeFragment()
    }

    override fun onPause() {
        super.onPause()

        isSafeToPerformFragmentTransactions = false
    }

    override fun onDestroy() {
        super.onDestroy()
        server?.stop()
    }

    override fun attachBaseContext(base: Context) {
        try {
            val locale = Locale.TRADITIONAL_CHINESE
            val config = Configuration()
            config.setLocale(locale)
            super.attachBaseContext(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                    base.createConfigurationContext(config)
                } else {
                    val resources = base.resources
                    resources.updateConfiguration(config, resources.displayMetrics)
                    base
                }
            )
        } catch (_: Exception) {
            super.attachBaseContext(base)
        }
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}