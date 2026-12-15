import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.net.toFile
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonSyntaxException
import com.lizongying.mytv0.AutoRefresh
import com.lizongying.mytv0.ImageHelper
import com.lizongying.mytv0.EpgMatcher
import com.lizongying.mytv0.M3uParser
import com.lizongying.mytv0.PlayingChannel
import com.lizongying.mytv0.MyTVApplication
import com.lizongying.mytv0.R
import com.lizongying.mytv0.SP
import com.lizongying.mytv0.Utils.getDateFormat
import com.lizongying.mytv0.Utils.getUrls
import com.lizongying.mytv0.bodyAlias
import com.lizongying.mytv0.codeAlias
import com.lizongying.mytv0.data.EPG
import com.lizongying.mytv0.data.Global.gson
import com.lizongying.mytv0.data.Global.typeEPGMap
import com.lizongying.mytv0.data.Global.typeTvList
import com.lizongying.mytv0.data.Source
import com.lizongying.mytv0.data.SourceType
import com.lizongying.mytv0.data.TV
import com.lizongying.mytv0.models.EPGXmlParser
import com.lizongying.mytv0.models.Sources
import com.lizongying.mytv0.models.TVGroupModel
import com.lizongying.mytv0.models.TVListModel
import com.lizongying.mytv0.models.TVModel
import com.lizongying.mytv0.requests.HttpClient
import java.io.BufferedInputStream
import java.util.zip.GZIPInputStream
import com.lizongying.mytv0.showToast
import io.github.lizongying.Gua
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream


class MainViewModel : ViewModel() {
    private var timeFormat = if (SP.displaySeconds) "HH:mm:ss" else "HH:mm"

    private lateinit var appDirectory: File
    var listModel: List<TVModel> = emptyList()
    val groupModel = TVGroupModel()
    private var cacheFile: File? = null
    private var cacheChannels = ""
    private var initialized = false

    private lateinit var cacheEPG: File
    private var epgUrl = SP.epg

    private lateinit var imageHelper: ImageHelper

    val sources = Sources()

    private val _channelsOk = MutableLiveData<Boolean>()
    val channelsOk: LiveData<Boolean>
        get() = _channelsOk

    fun setDisplaySeconds(displaySeconds: Boolean) {
        timeFormat = if (displaySeconds) "HH:mm:ss" else "HH:mm"
        SP.displaySeconds = displaySeconds
    }

    fun getTime(): String {
        return getDateFormat(timeFormat)
    }

    private var epgJob: kotlinx.coroutines.Job? = null
    private var lastEpgSuccessMs = 0L

    private fun epgCandidates(): List<String> =
        AutoRefresh.epgCandidates(SP.epg, epgUrl, SP.DEFAULT_EPG)

    /**
     * Refresh the guide in the background. Cached guide is shown first
     * (init), a fresh download replaces it, failure keeps the old one
     * (readEPG never clears on empty match). Duplicate calls while a
     * fetch is running / just succeeded are throttled: they only
     * re-apply the cache, e.g. onto models rebuilt by a subscription
     * refresh. [force] bypasses the throttle (user just changed EPG).
     */
    fun updateEPG(force: Boolean = false) {
        if (epgJob?.isActive == true) return
        val candidates = epgCandidates()
        if (candidates.isEmpty()) return
        if (!force && !AutoRefresh.shouldFetchEpg(
                System.currentTimeMillis(), lastEpgSuccessMs, EPG_MIN_INTERVAL_MS
            )
        ) {
            viewModelScope.launch {
                if (::cacheEPG.isInitialized && cacheEPG.exists()) {
                    readEPG(withContext(Dispatchers.IO) { cacheEPG.readText() })
                }
            }
            return
        }
        epgJob = viewModelScope.launch {
            for (url in candidates) {
                if (updateEPG(url)) {
                    lastEpgSuccessMs = System.currentTimeMillis()
                    break
                }
            }
        }
    }

    /**
     * Startup auto-refresh: subscription (when the switch is on) and
     * guide (always) re-download in the background. Cached channels /
     * guide are already on screen; failures keep them untouched.
     */
    fun updateConfig() {
        val plan = AutoRefresh.plan(SP.configAutoLoad, SP.configUrl, epgCandidates())
        Log.i(TAG, "startup refresh plan: $plan")
        if (plan.refreshSubscription) {
            val url = SP.configUrl!!
            viewModelScope.launch {
                Log.i(TAG, "update config url: $url")
                importFromUrl(url, silent = true)
                // Re-apply / fetch guide onto the (possibly rebuilt) models.
                updateEPG()
            }
        } else if (plan.refreshEpg) {
            updateEPG()
        }
    }

    private fun getCache(): String {
        return if (cacheFile!!.exists()) {
            cacheFile!!.readText()
        } else {
            ""
        }
    }

    fun init(context: Context) {
        val application = context.applicationContext as MyTVApplication
        imageHelper = application.imageHelper

        groupModel.addTVListModel(TVListModel("我的收藏", 0))
        groupModel.addTVListModel(TVListModel("全部頻道", 1))

        appDirectory = context.filesDir
        cacheFile = File(appDirectory, CACHE_FILE_NAME)
        if (!cacheFile!!.exists()) {
            cacheFile!!.createNewFile()
        }

        cacheChannels = getCache()

        if (cacheChannels.isEmpty()) {
            Log.i(TAG, "cacheChannels isEmpty")
            cacheChannels =
                context.resources.openRawResource(DEFAULT_CHANNELS_FILE).bufferedReader()
                    .use { it.readText() }
        }

        Log.i(TAG, "cacheChannels $cacheFile $cacheChannels")

        try {
            str2Channels(cacheChannels)
        } catch (e: Exception) {
            Log.e(TAG, "init", e)
            cacheFile!!.deleteOnExit()
            R.string.channel_read_error.showToast()
        }

        // File handle up front: a network guide fetch finishing before
        // the cache coroutine ran used to die on the lateinit write.
        cacheEPG = File(appDirectory, CACHE_EPG)
        viewModelScope.launch {
            if (!cacheEPG.exists()) {
                withContext(Dispatchers.IO) { cacheEPG.createNewFile() }
            } else {
                Log.i(TAG, "cacheEPG exists")
                val cached = withContext(Dispatchers.IO) { cacheEPG.readText() }
                if (readEPG(cached)) {
                    Log.i(TAG, "cacheEPG success")
                } else {
                    Log.i(TAG, "cacheEPG failure")
                }
            }
            // Cached guide is on screen; now refresh it in the
            // background on every startup, whatever the subscription
            // auto-load switch says. Failure keeps the cache.
            updateEPG()
        }

        initialized = true

        _channelsOk.value = true
    }

    suspend fun preloadLogo() {
        if (!this::imageHelper.isInitialized) {
            Log.w(TAG, "imageHelper is not initialized")
            return
        }

        for (tvModel in listModel) {
            var name = tvModel.tv.name
            if (name.isEmpty()) {
                name = tvModel.tv.title
            }
            val url = tvModel.tv.logo
            var urls =
                listOf(
                    "https://live.fanmingming.cn/tv/$name.png"
                ) + getUrls("https://raw.githubusercontent.com/fanmingming/live/main/tv/$name.png")
            if (url.isNotEmpty()) {
                urls = (getUrls(url) + urls).distinct()
            }

            imageHelper.preloadImage(
                name,
                urls,
            )
        }
    }

    suspend fun readEPG(input: InputStream): Boolean = withContext(Dispatchers.IO) {
        try {
            val buffered = BufferedInputStream(input)
            buffered.mark(2)
            val magic = ByteArray(2)
            val n = buffered.read(magic)
            buffered.reset()
            val stream =
                if (n == 2 && magic[0] == 0x1f.toByte() && magic[1] == 0x8b.toByte()) {
                    GZIPInputStream(buffered)
                } else {
                    buffered
                }
            val res = EPGXmlParser().parse(stream)

            // Match on IO with a prebuilt index. 1013 ran this loop on
            // Dispatchers.Main with per-channel re-normalization of all
            // EPG keys: guide never appeared + ANR. Only setEpg (LiveData)
            // touches Main, batched at the end.
            val index = EpgMatcher.Index(res.channels)
            // Cache v2: programmes stored once per EPG channel id plus a
            // tv-key -> channel-id map. The old format duplicated the full
            // programme list under both tvg-id and name keys (tens of MB
            // JSON written/read on the UI path).
            val programmes = mutableMapOf<String, List<EPG>>()
            val keyMap = mutableMapOf<String, String>()
            val assignments = mutableListOf<Pair<TVModel, List<EPG>>>()
            for (m in listModel) {
                val channelId = index.match(m.tv.tvgId, m.tv.name, m.tv.title)
                    ?: continue
                val epg = res.programmes[channelId] ?: continue
                if (epg.isEmpty()) continue
                assignments.add(m to epg)
                programmes[channelId] = epg
                if (m.tv.tvgId.isNotEmpty()) keyMap[m.tv.tvgId.lowercase()] = channelId
                val name = m.tv.name.ifEmpty { m.tv.title }.lowercase()
                if (name.isNotEmpty()) keyMap[name] = channelId
            }
            Log.i(TAG, "readEPG matched ${assignments.size}/${listModel.size}")
            if (assignments.isEmpty()) {
                // Never poison the cache / wipe a working guide with an
                // empty result (bad download, format change, ...).
                Log.e(TAG, "readEPG matched nothing, keeping old guide/cache")
                return@withContext false
            }
            withContext(Dispatchers.Main) {
                for ((m, epg) in assignments) m.setEpg(epg)
            }
            cacheEPG.writeText(gson.toJson(mapOf("v" to 2, "programmes" to programmes, "map" to keyMap)))
            Log.i(TAG, "readEPG success")
            true
        } catch (e: Exception) {
            Log.e(TAG, "readEPG", e)
            false
        }
    }

    private suspend fun readEPG(str: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (str.isBlank()) return@withContext false
            val root = com.google.gson.JsonParser.parseString(str)
            val res: Map<String, List<EPG>> = if (
                root.isJsonObject && root.asJsonObject.has("v")
            ) {
                // v2: resolve tv-key -> channel-id -> programmes (deduped).
                val obj = root.asJsonObject
                val programmes: Map<String, List<EPG>> =
                    gson.fromJson(obj.get("programmes"), typeEPGMap)
                val keyMap: Map<String, String> = gson.fromJson(
                    obj.get("map"),
                    object : com.google.gson.reflect.TypeToken<Map<String, String>>() {}.type
                )
                keyMap.mapNotNull { (k, id) -> programmes[id]?.let { k to it } }.toMap()
            } else {
                // Legacy cache (<=1013): keys are tvg-id / name directly.
                gson.fromJson(str, typeEPGMap)
            }
            if (res.isEmpty()) return@withContext false

            // Same indexed matching on IO; Main only applies results.
            val index = EpgMatcher.Index(
                res.keys.map { EpgMatcher.Channel(it, listOf(it)) }
            )
            val assignments = mutableListOf<Pair<TVModel, List<EPG>>>()
            for (m in listModel) {
                val key = index.match(m.tv.tvgId, m.tv.name, m.tv.title)
                    ?: continue
                res[key]?.takeIf { it.isNotEmpty() }
                    ?.let { assignments.add(m to it) }
            }
            Log.i(TAG, "readEPG cache matched ${assignments.size}/${listModel.size}")
            withContext(Dispatchers.Main) {
                for ((m, epg) in assignments) m.setEpg(epg)
            }
            Log.i(TAG, "readEPG success")
            true
        } catch (e: Exception) {
            Log.e(TAG, "readEPG", e)
            false
        }
    }

    private suspend fun updateEPG(url: String): Boolean {
        val urls = url.split(",").flatMap { u -> getUrls(u) }

        var success = false
        for (a in urls) {
            Log.i(TAG, "request $a")
            withContext(Dispatchers.IO) {
                try {
                    val request = okhttp3.Request.Builder().url(a).build()
                    val response = HttpClient.okHttpClient.newCall(request).execute()

                    if (response.isSuccessful) {
                        if (readEPG(response.bodyAlias()!!.byteStream())) {
                            Log.i(TAG, "EPG $a success")
                            success = true
                        }
                    } else {
                        Log.e(TAG, "EPG $a ${response.codeAlias()}")
                    }
                } catch (e: Exception) {
//                    Log.e(TAG, "EPG $a error", e)
                    Log.e(TAG, "EPG $a error")
                }
            }

            if (success) {
                break
            }
        }

        return success
    }

    private suspend fun importFromUrl(url: String, id: String = "", silent: Boolean = false) {
        val urls = getUrls(url).map { Pair(it, url) }

        var err = 0
        var shouldBreak = false
        for ((a, b) in urls) {
            Log.i(TAG, "request $a")
            withContext(Dispatchers.IO) {
                try {
                    val request = okhttp3.Request.Builder().url(a).build()
                    val response = HttpClient.okHttpClient.newCall(request).execute()

                    if (response.isSuccessful) {
                        val str = response.bodyAlias()?.string() ?: ""
                        if (silent && !AutoRefresh.looksLikePlaylist(str)) {
                            // Background refresh got an error page / empty
                            // body: keep the cached channel list as-is.
                            Log.e(TAG, "background refresh rejected non-playlist body")
                            err = R.string.channel_format_error
                        } else {
                            withContext(Dispatchers.Main) {
                                tryStr2Channels(str, null, b, id, silent)
                            }
                            err = 0
                        }
                        shouldBreak = true
                    } else {
                        Log.e(TAG, "Request status ${response.codeAlias()}")
                        err = R.string.channel_status_error
                    }
                } catch (e: JsonSyntaxException) {
                    e.printStackTrace()
                    Log.e(TAG, "JSON Parse Error", e)
                    err = R.string.channel_format_error
                    shouldBreak = true
                } catch (e: NullPointerException) {
                    e.printStackTrace()
                    Log.e(TAG, "Null Pointer Error", e)
                    err = R.string.channel_read_error
                } catch (e: Exception) {
                    e.printStackTrace()
                    Log.e(TAG, "Request error $e")
                    err = R.string.channel_request_error
                }
            }
            if (shouldBreak) break
        }

        if (err != 0 && !silent) {
            err.showToast()
        }
    }

    fun reset(context: Context) {
        val str = context.resources.openRawResource(DEFAULT_CHANNELS_FILE).bufferedReader()
            .use { it.readText() }

        try {
            str2Channels(str)
        } catch (e: Exception) {
            e.printStackTrace()
            R.string.channel_read_error.showToast()
        }
    }

    fun importFromUri(uri: Uri, id: String = "") {
        if (uri.scheme == "file") {
            val file = uri.toFile()
            Log.i(TAG, "file $file")
            val str = if (file.exists()) {
                file.readText()
            } else {
                R.string.file_not_exist.showToast()
                return
            }

            tryStr2Channels(str, file, uri.toString(), id)
        } else {
            viewModelScope.launch {
                importFromUrl(uri.toString(), id)
            }
        }
    }

    fun tryStr2Channels(
        str: String, file: File?, url: String, id: String = "", silent: Boolean = false
    ) {
        try {
            if (str2Channels(str)) {
                Log.i(TAG, "write to cacheFile $cacheFile $str")
                cacheFile!!.writeText(str)
                Log.i(TAG, "cacheFile ${getCache()}")
                cacheChannels = str
                if (url.isNotEmpty()) {
                    SP.configUrl = url
                    val source = Source(
                        id = id,
                        uri = url
                    )
                    sources.addSource(
                        source
                    )
                }
                // Silent background refresh must not re-fire channelsOk:
                // its observer re-readies the playing channel.
                if (!silent) {
                    _channelsOk.value = true
                    R.string.channel_import_success.showToast()
                }
                Log.i(TAG, "channel import success")
            } else {
                if (!silent) R.string.channel_import_error.showToast()
                Log.w(TAG, "channel import error")
            }
        } catch (e: Exception) {
            Log.e(TAG, "tryStr2Channels", e)
            file?.deleteOnExit()
            if (!silent) R.string.channel_read_error.showToast()
        }
    }

    private fun str2Channels(str: String): Boolean {
        var string = str
        if (initialized && string == cacheChannels) {
            Log.w(TAG, "same channels")
            return true
        }

        val g = Gua()
        if (g.verify(str)) {
            string = g.decode(str)
        }

        if (string.isEmpty()) {
            Log.w(TAG, "channels is empty")
            return false
        }

        if (initialized && string == cacheChannels) {
            Log.w(TAG, "same channels")
            return true
        }

        val list: List<TV>

        when (string[0]) {
            '[' -> {
                try {
                    list = gson.fromJson(string, typeTvList)
                    Log.i(TAG, "导入频道 ${list.size} $list")
                } catch (e: Exception) {
                    Log.e(TAG, "str2Channels", e)
                    return false
                }
            }
            '#' -> {
                val parsed = M3uParser.parse(string)
                parsed.epgUrl?.takeIf { it.isNotEmpty() }?.let { epgUrl = it }
                list = parsed.channels
                Log.i(TAG, "导入频道 ${list.size} $list")
            }
            else -> {
                val lines = string.lines()
                var group = ""
                val l = mutableListOf<TV>()
                val tvMap = mutableMapOf<String, List<String>>()
                for (line in lines) {
                    val trimmedLine = line.trim()
                    if (trimmedLine.isNotEmpty()) {
                        if (trimmedLine.contains("#genre#")) {
                            group = trimmedLine.split(',', limit = 2)[0].trim()
                        } else {
                            if (!trimmedLine.contains(",")) {
                                continue
                            }
                            val arr = trimmedLine.split(',').map { it.trim() }
                            val title = arr.first().trim()
                            val uris = arr.drop(1)

                            val key = group + title
                            if (!tvMap.containsKey(key)) {
                                tvMap[key] = listOf(group)
                            }
                            tvMap[key] = tvMap[key]!! + uris
                        }
                    }
                }
                for ((title, uris) in tvMap) {
                    val channelGroup = uris.first();
                    uris.drop(1);
                    val tv = TV(
                        -1,
                        "",
                        title.removePrefix(channelGroup),
                        "",
                        "",
                        "",
                        uris,
                        0,
                        emptyMap(),
                        channelGroup,
                        SourceType.UNKNOWN,
                        -1,
                        emptyList(),
                    )

                    l.add(tv)
                }
                list = l
                Log.d(TAG, "导入频道 $list")
                Log.i(TAG, "导入频道 ${list.size}")
            }
        }

        if (list.isEmpty()) {
            // Never replace a working channel list with an empty parse.
            Log.e(TAG, "parsed channel list is empty, keeping current")
            return false
        }

        // Remember what is playing before the rebuild replaces every
        // TVModel: a silent refresh must not reset positions away from
        // the channel still streaming (guide then shows another
        // channel's programmes until the user re-selects).
        val playingBefore = if (initialized) {
            groupModel.getPlaying()?.tv?.let {
                PlayingChannel.Identity(it.group, it.name, it.title, it.tvgId)
            }
        } else {
            null
        }

        groupModel.initTVGroup()

        val map: MutableMap<String, MutableList<TVModel>> = mutableMapOf()
        for (v in list) {
            if (v.group !in map) {
                map[v.group] = mutableListOf()
            }
            map[v.group]?.add(TVModel(v))
        }

        val listModelNew: MutableList<TVModel> = mutableListOf()
        var groupIndex = 2
        var id = 0
        for ((k, v) in map) {
            val listTVModel = TVListModel(k.ifEmpty { "未知" }, groupIndex)
            for ((listIndex, v1) in v.withIndex()) {
                v1.tv.id = id
                v1.setLike(SP.getLike(id))
                v1.setGroupIndex(groupIndex)
                v1.listIndex = listIndex
                listTVModel.addTVModel(v1)
                listModelNew.add(v1)
                id++
            }
            groupModel.addTVListModel(listTVModel)
            groupIndex++
        }

        listModel = listModelNew

        // 全部频道
        groupModel.tvGroupValue[1].setTVListModel(listModel)

        val restored = playingBefore?.let { playing ->
            val idx = PlayingChannel.findIndex(
                playing,
                listModelNew.map {
                    PlayingChannel.Identity(
                        it.tv.group, it.tv.name, it.tv.title, it.tv.tvgId
                    )
                }
            )
            if (idx >= 0) {
                val m = listModelNew[idx]
                groupModel.setPosition(m.getGroupIndexInAll())
                groupModel.setPositionPlaying()
                groupModel.getCurrentList()?.let {
                    it.setPosition(m.listIndex)
                    it.setPositionPlaying()
                }
                Log.i(TAG, "playing channel restored after rebuild: ${m.tv.name}")
                true
            } else {
                false
            }
        } ?: false
        if (!restored && string != cacheChannels && g.encode(string) != cacheChannels) {
            groupModel.initPosition()
        }

        groupModel.setChange()

        viewModelScope.launch {
            preloadLogo()
        }

        return true
    }

    companion object {
        private const val TAG = "MainViewModel"
        const val CACHE_FILE_NAME = "channels.txt"
        const val CACHE_EPG = "epg.xml"
        private const val EPG_MIN_INTERVAL_MS = 30 * 60 * 1000L
        val DEFAULT_CHANNELS_FILE = R.raw.channels
    }
}