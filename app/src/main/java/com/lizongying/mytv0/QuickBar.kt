package com.lizongying.mytv0

/**
 * 底部快捷功能条纯逻辑：条目生成、焦点移动、自动隐藏、动作决策。
 * 呼出方式定版（不与现有手势冲突）：
 * - 遥控 OK / 触摸单击屏幕：呼出底部条（原 OK/单击开频道菜单，
 *   改为先出快捷条，频道列表在条内第一项）。
 * - 上下键保留换台；左键节目单、右键/菜单键设置、双击设置、
 *   长按节目单，全部不变。
 * - 条打开时左右键选、OK 确认、返回/上键关闭；
 *   无操作 [HIDE_MS] 自动隐藏，任何操作重置计时。
 */
object QuickBar {

    const val HIDE_MS: Long = 8_000

    enum class Action {
        CHANNELS, PROGRAM, MULTI_VIEW, TIMESHIFT,
        REWIND, FAST_FORWARD, FAVORITE, LINE, DECODE, SETTING, EXIT
    }

    data class Item(val action: Action, val label: String)

    /**
     * 按当前播放状态生成条目：
     * - 时移：回看中显示「回直播」，否则「从头看」（当前节目时移回看）。
     * - 线路：多条源才标 x/y，单条也保留入口（点了提示只有一条）。
     */
    fun items(
        isCatchup: Boolean, lineIndex: Int, lineCount: Int,
        liked: Boolean = false, softDecode: Boolean = false,
    ): List<Item> {
        val lineLabel = if (lineCount > 1) "线路 ${lineIndex + 1}/$lineCount" else "线路"
        return listOf(
            Item(Action.CHANNELS, "频道"),
            Item(Action.PROGRAM, "节目单"),
            Item(Action.MULTI_VIEW, "多画面"),
            Item(Action.TIMESHIFT, if (isCatchup) "回直播" else "从头看"),
            Item(Action.REWIND, "快退"),
            Item(Action.FAST_FORWARD, "快进"),
            Item(Action.FAVORITE, if (liked) "已收藏" else "收藏"),
            Item(Action.LINE, lineLabel),
            Item(Action.DECODE, if (softDecode) "软解" else "硬解"),
            Item(Action.SETTING, "设置"),
            Item(Action.EXIT, "退出"),
        )
    }

    /** 焦点左右移动，环绕。count<=0 返回 0。 */
    fun moveFocus(current: Int, delta: Int, count: Int): Int {
        if (count <= 0) return 0
        return ((current + delta) % count + count) % count
    }

    /** 下一条线路下标；只有一条返回 -1（不切换，只提示）。 */
    fun nextLine(current: Int, count: Int): Int {
        if (count <= 1) return -1
        return (current + 1) % count
    }

    enum class TimeshiftPlan { PLAY_CURRENT_FROM_START, BACK_TO_LIVE, NO_PROGRAM, NO_CATCHUP }

    /**
     * 时移决策：回看中→回直播；直播且有当前节目且频道支持回看→
     * 当前节目从头看；无节目单/无当前节目→提示；不支持回看→提示。
     */
    fun timeshiftPlan(isCatchup: Boolean, hasCurrentProgram: Boolean, hasCatchup: Boolean): TimeshiftPlan = when {
        isCatchup -> TimeshiftPlan.BACK_TO_LIVE
        !hasCurrentProgram -> TimeshiftPlan.NO_PROGRAM
        !hasCatchup -> TimeshiftPlan.NO_CATCHUP
        else -> TimeshiftPlan.PLAY_CURRENT_FROM_START
    }

    /** 选中动作后快捷条是否关闭（快退/快进/线路留在条内可连点，其余关闭进对应界面）。 */
    fun closesAfter(action: Action): Boolean = when (action) {
        Action.REWIND, Action.FAST_FORWARD, Action.LINE,
            Action.FAVORITE, Action.DECODE -> false
        else -> true
    }

    /** 快捷条可见状态机：显示/隐藏/计时重置。 */
    class State {
        var visible: Boolean = false
            private set
        var focusIndex: Int = 0
            private set
        private var hideAt: Long = Long.MAX_VALUE

        fun show(now: Long, itemCount: Int) {
            visible = true
            // 焦点默认停常用项：频道（第一项）。
            focusIndex = 0
            touch(now)
        }

        fun hide() {
            visible = false
            hideAt = Long.MAX_VALUE
        }

        /** 任何操作重置自动隐藏计时。 */
        fun touch(now: Long) {
            if (visible) hideAt = now + HIDE_MS
        }

        fun move(delta: Int, itemCount: Int, now: Long): Int {
            focusIndex = moveFocus(focusIndex, delta, itemCount)
            touch(now)
            return focusIndex
        }

        /** 到期自动隐藏，返回是否刚隐藏。 */
        fun tick(now: Long): Boolean {
            if (visible && now >= hideAt) {
                hide()
                return true
            }
            return false
        }
    }
}
