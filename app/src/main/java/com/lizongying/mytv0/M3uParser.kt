package com.lizongying.mytv0

import com.lizongying.mytv0.data.SourceType
import com.lizongying.mytv0.data.TV

/**
 * Pure-JVM M3U parser (no Android deps) so the catchup chain
 * parse -> template inheritance -> URL build is unit-testable in CI.
 */
object M3uParser {

    data class Result(val channels: List<TV>, val epgUrl: String?)

    fun parse(string: String): Result {
        val lines = string.lines()
        val nameRegex = Regex("""tvg-name="([^"]+)"""")
        val logRegex = Regex("""tvg-logo="([^"]+)"""")
        val numRegex = Regex("""tvg-chno="([^"]+)"""")
        val epgRegex = Regex("""x-tvg-url="([^"]+)"""")
        val groupRegex = Regex("""group-title="([^"]+)"""")
        // 属性值兼容双引号/单引号/无引号、等号两侧空格；catchup 的
        // 正则要求值紧跟等号，不会误抓 catchup-source/catchup-days。
        // 无引号值以空格或逗号（标题分隔）为界，iptv-list 类合并源
        // 可能输出这种形态。
        val catchupRegex = Regex("""catchup\s*=\s*(?:"([^"]+)"|'([^']+)'|([^\s,]+))""")
        val catchupSourceRegex =
            Regex("""catchup-source\s*=\s*(?:"([^"]+)"|'([^']+)'|([^\s,]+))""")
        // tvg-id is the EPG channel id (iptv-list: CCTV1/辽宁卫视 exactly
        // matches our EPG); without it matching fell back to fuzzy names.
        val tvgIdRegex = Regex("""tvg-id\s*=\s*(?:"([^"]+)"|'([^']+)'|([^\s,]+))""")
        fun attr(regex: Regex, line: String): String =
            regex.find(line)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
                ?.trim() ?: ""
        // #EXTM3U 头部全局 catchup 模板（fanmingming/aptv 等源只有
        // 头部一份，频道行不带），频道没写时继承。
        var headerCatchup = ""
        var headerCatchupSource = ""
        var epgUrl: String? = null

        val l = mutableListOf<TV>()
        // 同台合并：归一化名字或 tvg-id 相同即一条（分组不同也合，
        // 见 ChannelName），保首现顺序。
        val groups = mutableListOf<MutableList<TV>>()
        val byNameKey = mutableMapOf<String, Int>()
        val byIdKey = mutableMapOf<String, Int>()
        // 每组代表条目的 name/id 键，tvg-id 撞号时防吞台。
        val repNameKeys = mutableListOf<String>()
        val repIdKeys = mutableListOf<String>()
        fun addChannel(ch: TV) {
            if (ch.name.isEmpty() && ch.title.isEmpty()) return
            val nameKey = ChannelName.key(ch.name.ifEmpty { ch.title })
            val idKey = ChannelName.key(ch.tvgId)
            var idx = byNameKey[nameKey]
            if (idx == null && idKey.isNotEmpty()) {
                val cand = byIdKey[idKey]
                if (cand != null && ChannelName.idMatchesChannel(
                        nameKey, idKey, repNameKeys[cand], repIdKeys[cand])) {
                    idx = cand
                }
            }
            val found = idx
            if (found == null) {
                byNameKey[nameKey] = groups.size
                if (idKey.isNotEmpty()) byIdKey.putIfAbsent(idKey, groups.size)
                repNameKeys.add(nameKey)
                repIdKeys.add(idKey)
                groups.add(mutableListOf(ch))
            } else {
                byNameKey.putIfAbsent(nameKey, found)
                if (idKey.isNotEmpty()) byIdKey.putIfAbsent(idKey, found)
                groups[found].add(ch)
            }
        }

        var tv = TV()
        for (line in lines) {
            val trimmedLine = line.trim()
            if (trimmedLine.isEmpty()) {
                continue
            }
            if (trimmedLine.startsWith("#EXTM3U")) {
                epgUrl = epgRegex.find(trimmedLine)?.groupValues?.get(1)?.trim()
                headerCatchup = attr(catchupRegex, trimmedLine)
                headerCatchupSource = attr(catchupSourceRegex, trimmedLine)
            } else if (trimmedLine.startsWith("#EXTINF")) {
                addChannel(tv)
                tv = TV()
                val info = trimmedLine.split(",")
                tv.title = info.last().trim()
                val name = nameRegex.find(info.first())?.groupValues?.get(1)?.trim()
                tv.name = if (name.isNullOrEmpty()) tv.title else name
                tv.logo = logRegex.find(info.first())?.groupValues?.get(1)?.trim() ?: ""
                tv.number =
                    numRegex.find(info.first())?.groupValues?.get(1)?.trim()?.toIntOrNull() ?: -1
                tv.group = groupRegex.find(trimmedLine)?.groupValues?.get(1)?.trim() ?: ""
                tv.catchup = attr(catchupRegex, trimmedLine).ifEmpty { headerCatchup }
                tv.catchupSource =
                    attr(catchupSourceRegex, trimmedLine).ifEmpty { headerCatchupSource }
                tv.tvgId = attr(tvgIdRegex, trimmedLine)
            } else if (trimmedLine.startsWith("#EXTVLCOPT:http-")) {
                val keyValue =
                    trimmedLine.substringAfter("#EXTVLCOPT:http-").split("=", limit = 2)
                if (keyValue.size == 2) {
                    tv.headers = if (tv.headers == null) {
                        mapOf(keyValue[0] to keyValue[1])
                    } else {
                        tv.headers!!.toMutableMap().apply {
                            this[keyValue[0]] = keyValue[1]
                        }
                    }
                }
            } else if (!trimmedLine.startsWith("#")) {
                tv.uris = if (tv.uris.isEmpty()) {
                    listOf(trimmedLine)
                } else {
                    tv.uris.toMutableList().apply { add(trimmedLine) }
                }
            }
        }
        addChannel(tv)
        for (tvs in groups) {
            // 同组同名多条不同 URL 全保留为多线路（新线在前）；
            // 只去掉完全重复的 URL，保序。
            val uris = LineOrder.sorted(tvs.map { t -> t.uris }.flatten())
            val t0 = tvs[0]
            val withCatchup = tvs.firstOrNull { it.catchupSource.isNotEmpty() }
            val display = ChannelName.displayName(t0.name.ifEmpty { t0.title })
            l.add(
                TV(
                    -1, display, display, "",
                    tvs.firstOrNull { it.logo.isNotEmpty() }?.logo ?: "",
                    "", uris, 0,
                    tvs.firstOrNull { it.headers != null }?.headers,
                    // 分组保原样：用规范名那条的原分组（异名条目先到
                    // 不能把频道搬去别的组），顺序保首现。
                    tvs.firstOrNull {
                        it.group.isNotEmpty() &&
                            ChannelName.key(it.tvgId) == ChannelName.key(display) &&
                            it.name.ifEmpty { it.title }.trim() == display
                    }?.group
                        ?: tvs.firstOrNull {
                            it.group.isNotEmpty() &&
                                it.name.ifEmpty { it.title }.trim() == display
                        }?.group
                        ?: tvs.firstOrNull { it.group.isNotEmpty() }?.group ?: "",
                    SourceType.UNKNOWN,
                    tvs.firstOrNull { it.number >= 0 }?.number ?: -1,
                    emptyList(),
                    withCatchup?.catchup ?: t0.catchup,
                    withCatchup?.catchupSource ?: "",
                    tvs.firstOrNull { it.tvgId.isNotEmpty() }?.tvgId ?: "",
                )
            )
        }
        return Result(l, epgUrl)
    }
}
