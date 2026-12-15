package com.lizongying.mytv0

/**
 * Auto-hide delays for overlay panels. 5s/10s was too short to browse
 * the programme guide for catch-up (panel vanished mid-selection);
 * any touch/scroll/focus resets the timer, selection/back closes.
 */
object UiTimeouts {
    const val PROGRAM_HIDE_MS: Long = 30_000
    const val MENU_HIDE_MS: Long = 30_000
}
