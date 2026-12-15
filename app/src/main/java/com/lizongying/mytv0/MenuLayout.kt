package com.lizongying.mytv0

/** Pure layout math for the channel menu (group column + channel list).
 *  Widths are fractions of the usable screen width so phone landscape and
 *  the N1 TV box get the same proportions. The channel list is wide enough
 *  that a full channel name fits: at 42% of a 1920px screen the title area
 *  (list minus 48dp icon and 32dp heart, in design units) holds ~20 CJK
 *  characters on one line, and titles may wrap to a second line. */
object MenuLayout {
    data class Widths(val groupPx: Int, val listPx: Int)

    fun widths(screenWidthPx: Int, compact: Boolean): Widths {
        val w = screenWidthPx.coerceAtLeast(320)
        val groupFrac = if (compact) 0.15 else 0.19
        val listFrac = if (compact) 0.37 else 0.43
        return Widths(
            groupPx = (w * groupFrac).toInt(),
            listPx = (w * listFrac).toInt(),
        )
    }

    /** Title characters that fit on one line, design-unit estimate:
     *  list width in 960-wide design space minus icon+heart, / font size. */
    fun titleCharsPerLine(compact: Boolean): Int {
        val listDesign = 960 * (if (compact) 0.37 else 0.43)
        return ((listDesign - 48 - 32) / 16).toInt()
    }
}
