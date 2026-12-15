package com.lizongying.mytv0

/**
 * 遥控按键定版（全路径冲突检查后）：
 *
 * 普通播放：
 * - OK            底部快捷条
 * - 左键          频道组/频道列表（左侧滑出）
 * - 右键          节目单/回看
 * - 菜单键        设置（再按关闭）
 * - 上/下键       换台
 * - 返回          关面板；无面板时连按两次退出
 * - 数字键        输频道号；快退/快进/播放暂停键照旧
 *
 * 快捷条打开：左右选、OK 确认、返回/上下关闭。
 * 频道列表打开：左右在分组列/频道列间切焦点（列表内部处理），
 *   不再触发节目单/设置；上下选台、OK 播放、返回关闭。
 * 节目单打开：左右在节目列/日期列间切焦点，上下选、OK 回看、返回关闭。
 * 设置打开：上下/OK 操作开关，菜单键或返回关闭。
 * 多画面：方向键选格（上/右到右上角按钮）、OK 开选台列表、长按 OK 全屏、
 *   频道+/-换选中格台、菜单键切 2/4、返回退出；选台列表内左右切分组/频道列。
 *
 * 触摸：单击快捷条、双击设置、长按节目单、上下滑换台（不变）。
 */
object KeyMap {

    enum class Context { NORMAL, QUICK_BAR, MENU, PROGRAM, SETTING, MULTI, MULTI_PICKER }

    enum class Key { OK, LEFT, RIGHT, UP, DOWN, MENU, BACK, OTHER }

    enum class Action {
        SHOW_QUICK_BAR, SHOW_CHANNELS, SHOW_PROGRAM, SHOW_SETTING, HIDE_SETTING,
        CHANNEL_UP, CHANNEL_DOWN, CLOSE_PANEL, EXIT_MULTI, CLOSE_PICKER,
        QUICK_MOVE_LEFT, QUICK_MOVE_RIGHT, QUICK_CONFIRM,
        MULTI_PICKER, MULTI_TOGGLE_COUNT, MULTI_CHANNEL_UP, MULTI_CHANNEL_DOWN,
        PASS_THROUGH, // 交给面板内部焦点/列表处理
    }

    fun decide(context: Context, key: Key): Action = when (context) {
        Context.NORMAL -> when (key) {
            Key.OK -> Action.SHOW_QUICK_BAR
            Key.LEFT -> Action.SHOW_CHANNELS
            Key.RIGHT -> Action.SHOW_PROGRAM
            Key.MENU -> Action.SHOW_SETTING
            Key.UP -> Action.CHANNEL_UP
            Key.DOWN -> Action.CHANNEL_DOWN
            Key.BACK -> Action.CLOSE_PANEL
            Key.OTHER -> Action.PASS_THROUGH
        }
        Context.QUICK_BAR -> when (key) {
            Key.LEFT -> Action.QUICK_MOVE_LEFT
            Key.RIGHT -> Action.QUICK_MOVE_RIGHT
            Key.OK -> Action.QUICK_CONFIRM
            Key.UP, Key.DOWN, Key.BACK -> Action.CLOSE_PANEL
            Key.MENU -> Action.SHOW_SETTING
            Key.OTHER -> Action.PASS_THROUGH
        }
        Context.MENU, Context.PROGRAM -> when (key) {
            Key.BACK -> Action.CLOSE_PANEL
            // 左右/上下/OK 都是面板内部焦点与选择，不触发其它面板。
            else -> Action.PASS_THROUGH
        }
        Context.SETTING -> when (key) {
            Key.BACK, Key.MENU -> Action.HIDE_SETTING
            else -> Action.PASS_THROUGH
        }
        Context.MULTI -> when (key) {
            Key.OK -> Action.MULTI_PICKER
            Key.MENU -> Action.MULTI_TOGGLE_COUNT
            Key.UP -> Action.MULTI_CHANNEL_UP
            Key.DOWN -> Action.MULTI_CHANNEL_DOWN
            Key.BACK -> Action.EXIT_MULTI
            Key.LEFT, Key.RIGHT, Key.OTHER -> Action.PASS_THROUGH
        }
        Context.MULTI_PICKER -> when (key) {
            Key.BACK -> Action.CLOSE_PICKER
            else -> Action.PASS_THROUGH
        }
    }

    /** 设置页按键说明图例。 */
    const val LEGEND: String =
        "遥控按键说明\n" +
            "OK键：底部快捷条（左右选、OK确认、返回关闭）\n" +
            "左键：频道组/频道列表\n" +
            "右键：节目单/回看\n" +
            "菜单键：设置（再按关闭）\n" +
            "上/下键：换台\n" +
            "返回键：关面板，连按两次退出\n" +
            "多画面内：方向键选格、OK选台、长按OK全屏、频道+/-换台、菜单键或右上角按钮切2/4画面\n" +
            "触摸：单击快捷条、双击设置、长按节目单"
}
