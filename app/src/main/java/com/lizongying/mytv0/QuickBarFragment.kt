package com.lizongying.mytv0

import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment

/**
 * 底部快捷功能条：频道/节目单/多画面/时移/快退/快进/线路/设置。
 * 遥控左右选、OK 确认，触摸点选；无操作自动隐藏，操作重置计时。
 * 动作执行交给 MainActivity.onQuickAction。
 */
class QuickBarFragment : Fragment() {

    val state = QuickBar.State()
    private val handler = Handler(Looper.getMainLooper())
    private var bar: LinearLayout? = null
    private var resolutionView: TextView? = null
    private var items: List<QuickBar.Item> = emptyList()

    private val autoHide = Runnable {
        if (state.tick(System.currentTimeMillis())) {
            (activity as? MainActivity)?.hideQuickBar()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.quick_bar, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bar = view.findViewById(R.id.quick_bar)
        resolutionView = view.findViewById(R.id.quick_resolution)
    }

    /** 用最新状态重建按钮并显示，焦点落在上次位置。 */
    fun showWith(newItems: List<QuickBar.Item>, resolution: String = "") {
        setResolution(resolution)
        items = newItems
        state.show(System.currentTimeMillis(), items.size)
        rebuild()
        scheduleHide()
    }

    /** 线路/时移状态变化后原地刷新标签，不丢焦点。 */
    fun refresh(newItems: List<QuickBar.Item>, resolution: String? = null) {
        if (resolution != null) setResolution(resolution)
        items = newItems
        state.touch(System.currentTimeMillis())
        rebuild()
        scheduleHide()
    }

    fun setResolution(label: String) {
        resolutionView?.text = if (label.isEmpty()) "" else "当前 $label"
        resolutionView?.visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
    }

    fun onHidden() {
        state.hide()
        handler.removeCallbacks(autoHide)
    }

    /** 遥控左右：移动焦点并重置计时。 */
    fun moveFocus(delta: Int) {
        val idx = state.move(delta, items.size, System.currentTimeMillis())
        bar?.getChildAt(idx)?.requestFocus()
        scheduleHide()
    }

    fun focusedAction(): QuickBar.Action? = items.getOrNull(state.focusIndex)?.action

    private fun scheduleHide() {
        handler.removeCallbacks(autoHide)
        handler.postDelayed(autoHide, QuickBar.HIDE_MS + 50)
    }

    private fun rebuild() {
        val layout = bar ?: return
        val ctx = context ?: return
        layout.removeAllViews()
        items.forEachIndexed { index, item ->
            val btn = Button(ctx).apply {
                text = item.label
                setTextColor(Color.WHITE)
                textSize = 15f
                isFocusable = true
                isFocusableInTouchMode = false
                background = ctx.getDrawable(R.drawable.quick_bar_btn)
                gravity = Gravity.CENTER
                setPadding(8, 10, 8, 10)
                setOnClickListener {
                    state.move(index - state.focusIndex, items.size, System.currentTimeMillis())
                    (activity as? MainActivity)?.onQuickAction(item.action)
                }
                setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) {
                        state.move(index - state.focusIndex, items.size, System.currentTimeMillis())
                        scheduleHide()
                    }
                }
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginStart = 4
            lp.marginEnd = 4
            layout.addView(btn, lp)
        }
        layout.post {
            layout.getChildAt(state.focusIndex)?.requestFocus()
        }
    }

    override fun onDestroyView() {
        handler.removeCallbacks(autoHide)
        bar = null
        resolutionView = null
        super.onDestroyView()
    }
}
