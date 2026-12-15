package com.lizongying.mytv0

/** 分辨率分档纯逻辑：给切台信息/快捷条/多画面小字用。 */
object VideoQuality {
    fun tier(width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return ""
        return when {
            height >= 2160 || width >= 3840 -> "4K"
            height >= 720 || width >= 1280 -> "高清"
            else -> "标清"
        }
    }

    /** 如 "1920×1080 高清"；无尺寸返回空串（不显示）。 */
    fun label(width: Int, height: Int): String {
        val t = tier(width, height)
        return if (t.isEmpty()) "" else "${width}×${height} $t"
    }
}
