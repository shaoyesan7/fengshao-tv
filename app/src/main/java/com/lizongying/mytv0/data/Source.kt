package com.lizongying.mytv0.data

import java.util.UUID

data class Source(
    var id: String? = null,
    var uri: String,
    var checked: Boolean = false,
    // Multi-subscription fields (defaults keep old stored JSON valid):
    var name: String = "",
    var enabled: Boolean = true,
    var epg: String = "",
) {
    init {
        if (id.isNullOrEmpty()) {
            id = UUID.randomUUID().toString()
        }
    }
}
