package com.lizongying.mytv0

/**
 * 播放错误处理决策（纯逻辑，可单测）。
 *
 * 真机 bug（2026-12-15 辽宁移动）：死线重试 10 次耗时太久，
 * 且错误页全屏盖住频道列表/快捷条，看起来像锁死只能划掉重开。
 * 定版：每条线路最多重试 [MAX_RETRIES_PER_LINE] 次，之后自动切
 * 下一条未试过的备用线；全线失败才显示错误页，错误页状态下
 * 按键与普通播放完全一致（上下换台、OK 快捷条、左键频道列表），
 * 绝不锁死。
 */
object PlaybackError {

    const val MAX_RETRIES_PER_LINE = 2

    enum class Action { RETRY_SAME_LINE, NEXT_LINE, SHOW_ERROR, BACK_TO_LIVE }

    /**
     * @param isCatchup 是否回看播放
     * @param retriesOnLine 当前线路已重试次数
     * @param hasUntriedLine 是否还有没试过的备用线
     */
    fun decide(isCatchup: Boolean, retriesOnLine: Int, hasUntriedLine: Boolean): Action {
        if (isCatchup) {
            return if (retriesOnLine >= MAX_RETRIES_PER_LINE) Action.BACK_TO_LIVE
            else Action.RETRY_SAME_LINE
        }
        if (retriesOnLine < MAX_RETRIES_PER_LINE) return Action.RETRY_SAME_LINE
        return if (hasUntriedLine) Action.NEXT_LINE else Action.SHOW_ERROR
    }

    /** 下一条未试过的线路下标（从当前往后绕一圈找）；全试过返回 -1。 */
    fun nextUntriedLine(current: Int, lineCount: Int, tried: Set<Int>): Int {
        if (lineCount <= 0) return -1
        for (step in 1..lineCount) {
            val idx = (current + step) % lineCount
            if (idx !in tried) return idx
        }
        return -1
    }

    /** 错误页状态下的按键动作：与普通播放一致，不锁任何键。 */
    fun keyAction(key: KeyMap.Key): KeyMap.Action = KeyMap.decide(KeyMap.Context.NORMAL, key)
}
