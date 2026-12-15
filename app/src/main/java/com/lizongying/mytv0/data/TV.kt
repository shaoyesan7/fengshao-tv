package com.lizongying.mytv0.data

import java.io.Serializable

data class TV(
    var id: Int = -1,
    var name: String = "",
    var title: String = "",
    var description: String? = null,
    var logo: String = "",
    var image: String? = null,
    var uris: List<String> = emptyList(),
    var videoIndex: Int = 0,
    var headers: Map<String, String>? = null,
    var group: String = "",
    var sourceType: SourceType = SourceType.UNKNOWN,
    var number: Int = -1,
    var child: List<TV> = emptyList(),
    var catchup: String = "",
    var catchupSource: String = "",
    var tvgId: String = "",
    // 与 uris 一一对齐：每条线路的 ClearKey license_key（kid:key），无则 ""
    var licenses: List<String> = emptyList(),
    // 与 uris 一一对齐：KODIPROP manifest_type=mpd 强制 DASH
    var dashFlags: List<Boolean> = emptyList(),
) : Serializable {

    override fun toString(): String {
        return "TV{" +
                "id=" + id +
                ", name='" + name + '\'' +
                ", title='" + title + '\'' +
                ", description='" + description + '\'' +
                ", logo='" + logo + '\'' +
                ", image='" + image + '\'' +
                ", uris=" + uris +
                ", headers=" + headers +
                ", group='" + group + '\'' +
                ", sourceType='" + sourceType + '\'' +
                ", number=" + number +
                '}'
    }
}