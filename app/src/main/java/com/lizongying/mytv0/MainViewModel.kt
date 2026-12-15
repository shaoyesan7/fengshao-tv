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
import com.lizongying.mytv0.Subscriptions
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
    // EPG urls carried by the enabled playlists' headers (x-tvg-url).
    private var playlistEpgUrls: List<String> = emptyList()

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
    private var initJob: kotlinx.coroutines.Job? = null
    private var refreshJob: kotlinx.coroutines.Job? = null
    private var refreshPending = false
    private var preloadJob: kotlinx.coroutines.Job? = null
    private var lastEpgSuccessMs = 0L
    private var lastEpgCandidates: List<String> = emptyList()

    /**
     * All EPG feeds to merge: user-set EPG (comma-separated allowed),
     * per-subscription EPG, playlist-header EPG. The untouched built-in
     * default is only a fallback when nothing else exists. Every feed
     * is fetched and merged into ONE stored guide (see Subscriptions),
     * so adding feeds does not multiply cache size.
     */
    private fun epgCandidates(): List<String> {
        val user = if (SP.epg.isNullOrBlank() || SP.epg == SP.DEFAULT_EPG) {
            emptyList()
        } else {
            Subscriptions.splitUrls(SP.epg)
        }
        val fromSubs = Subscriptions.subscriptionEpgUrls(sources.sourcesValue)
        val all = (user + fromSubs + playlistEpgUrls).distinct()
        return all.ifEmpty {
            listOf(Subscriptions.splitUrls(SP.DEFAULT_EPG).first())
        }
    }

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
        if (!force && candidates == lastEpgCandidates &&
            !AutoRefresh.shouldFetchEpg(
                System.currentTimeMillis(), lastEpgSuccessMs, EPG_MIN_INTERVAL_MS
            )
        ) {
            viewModelScope.launch(Dispatchers.IO) {
                initJob?.join()
                if (::cacheEPG.isInitialized && cacheEPG.exists()) {
                    readEPG(cacheEPG.readText())
                }
            }
            return
        }
        // IO: merging/trimming ~260k programmes on Main froze weak
        // TV boxes (N1) for seconds and got the app killed.
        epgJob = viewModelScope.launch(Dispatchers.IO) {
            initJob?.join()
            // Fetch every feed in parallel; one dead feed must not
            // block the rest. Results merge into a single guide.
            val parsed = coroutineScope {
                candidates.map { url ->
                    async(Dispatchers.IO) { fetchEpg(url) }
                }.awaitAll().filterNotNull()
            }
            if (parsed.isEmpty()) {
                Log.e(TAG, "all EPG feeds failed, keeping cached guide")
                return@launch
            }
            val nowSec = System.currentTimeMillis() / 1000
            val mergedProgrammes = Subscriptions.trimEpgToBudget(
                Subscriptions.mergeEpg(parsed.map { it.programmes }, nowSec),
                nowSec,
            )
            val channelNames = mutableMapOf<String, MutableList<String>>()
            for (data in parsed) {
                for (ch in data.channels) {
                    val names = channelNames.getOrPut(ch.id) { mutableListOf() }
                    for (n in ch.names) if (n !in names) names.add(n)
                }
            }
            val channels = (channelNames.keys + mergedProgrammes.keys).distinct()
                .map { id -> EpgMatcher.Channel(id, channelNames[id] ?: emptyList()) }
            if (applyEpg(channels, mergedProgrammes)) {
                lastEpgSuccessMs = System.currentTimeMillis()
                lastEpgCandidates = candidates
            }
        }
    }

    /**
     * Startup auto-refresh: subscription (when the switch is on) and
     * guide (always) re-download in the background. Cached channels /
     * guide are already on screen; failures keep them untouched.
     */
    fun updateConfig() {
        val enabled = Subscriptions.enabledUrls(sources.sourcesValue)
        Log.i(TAG, "startup refresh: ${enabled.size} subscriptions, autoLoad=${SP.configAutoLoad}")
        if (SP.configAutoLoad && enabled.isNotEmpty()) {
            refreshSubscriptions(silent = true)
        } else {
            updateEPG()
        }
    }

    /**
     * Download every enabled subscription in parallel, merge into one
     * channel table (same group+name collapses to one channel with
     * extra lines) and cache only the merged result. A subscription
     * that fails is skipped; if all fail the cached table stays.
     */
    fun refreshSubscriptions(silent: Boolean = false) {
        if (refreshJob?.isActive == true) {
            // Queue one follow-up so a source added mid-refresh
            // is not silently dropped.
            if (!refreshPending) {
                refreshPending = true
                viewModelScope.launch {
                    refreshJob?.join()
                    refreshPending = false
                    refreshSubscriptions(silent)
                }
            }
            return
        }
        val subs = sources.sourcesValue.filter { it.enabled && it.uri.startsWith("http") }
        if (subs.isEmpty()) {
            updateEPG()
            return
        }
        // IO end to end (fetch/parse/merge/serialise/write cache);
        // Main only swaps the finished models in. Doing merge +
        // gson + file write on Main froze/killed the app on N1
        // when the big 8510 table (~2000 channels) was imported.
        refreshJob = viewModelScope.launch(Dispatchers.IO) {
          try {
            initJob?.join()
            val results = coroutineScope {
                subs.map { sub ->
                    async(Dispatchers.IO) {
                        val body = fetchText(sub.uri)
                        if (body == null || !AutoRefresh.looksLikePlaylist(body)) {
                            Log.e(TAG, "subscription failed: ${sub.uri}")
                            null
                        } else {
                            parseChannels(body)
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            if (results.isEmpty()) {
                Log.e(TAG, "all subscriptions failed, keeping cached channels")
                if (!silent) withContext(Dispatchers.Main) {
                    R.string.channel_request_error.showToast()
                }
                updateEPG()
                return@launch
            }
            val merged = Subscriptions.mergeChannels(results.map { it.first })
            playlistEpgUrls = results.mapNotNull { it.second }
                .flatMap { Subscriptions.splitUrls(it) }.distinct()
            val cacheJson = gson.toJson(merged, typeTvList)
            val applied = withContext(Dispatchers.Main) { applyChannels(merged) }
            if (applied) {
                writeChannelsCache(cacheJson)
                if (!silent) withContext(Dispatchers.Main) {
                    _channelsOk.value = true
                    R.string.channel_import_success.showToast()
                }
            }
            updateEPG()
          } catch (e: Exception) {
            Log.e(TAG, "refreshSubscriptions", e)
            if (!silent) withContext(Dispatchers.Main) {
                R.string.channel_request_error.showToast()
            }
          }
        }
    }

    /** Add (or re-enable) a subscription and refresh the merged table. */
    fun addSubscription(uri: String, id: String = "", epg: String = "") {
        sources.addSource(Source(id = id.ifEmpty { null }, uri = uri, epg = epg))
        refreshSubscriptions()
    }

    fun removeSubscription(id: String) {
        if (sources.removeSource(id)) refreshSubscriptions()
    }

    fun toggleSubscription(position: Int) {
        if (sources.toggleEnabled(position) != null) {
            refreshSubscriptions(silent = true)
        }
    }

    private suspend fun fetchText(url: String): String? {
        for (a in getUrls(url)) {
            try {
                val request = okhttp3.Request.Builder().url(a).build()
                val response = HttpClient.okHttpClient.newCall(request).execute()
                if (response.isSuccessful) {
                    val body = response.bodyAlias()?.string()
                    if (!body.isNullOrEmpty()) return body
                } else {
                    Log.e(TAG, "fetch $a ${response.codeAlias()}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "fetch $a error")
            }
        }
        return null
    }

    // ---- cache budget ----

    /** Total on-disk cache: channel table + guide + logos + Glide. */
    fun cacheUsageBytes(): Long {
        var total = 0L
        if (::appDirectory.isInitialized) {
            total += File(appDirectory, CACHE_FILE_NAME).length()
            total += File(appDirectory, CACHE_EPG).length()
        }
        total += dirSize(File(imageHelper.cacheRoot(), ImageHelper.LOGO))
        total += dirSize(File(imageHelper.cacheRoot(), GLIDE_CACHE_DIR))
        return total
    }

    private fun dirSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** One-click clear: logos + guide + Glide cache. Subscriptions and
     *  the channel table stay, so TV keeps working; guide refetches. */
    fun clearCache() {
        viewModelScope.launch(Dispatchers.IO) {
            imageHelper.clearImage()
            File(imageHelper.cacheRoot(), GLIDE_CACHE_DIR).deleteRecursively()
            if (::cacheEPG.isInitialized) cacheEPG.writeText("")
            lastEpgSuccessMs = 0L
            withContext(Dispatchers.Main) { updateEPG(force = true) }
        }
    }

    /**
     * Hard cap enforcement (50MB total): logos LRU-evicted to their
     * 10MB/count budget, Glide cache trimmed to whatever room is left.
     * Channel table and guide are capped at write time.
     */
    fun enforceCacheBudget() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                evictDir(
                    File(imageHelper.cacheRoot(), ImageHelper.LOGO),
                    Subscriptions.LOGO_CAP, Subscriptions.LOGO_MAX_COUNT
                )
                val fixed = cacheUsageBytes() -
                    dirSize(File(imageHelper.cacheRoot(), GLIDE_CACHE_DIR))
                val glideCap = (Subscriptions.TOTAL_CACHE_CAP - fixed)
                    .coerceAtLeast(0)
                evictDir(File(imageHelper.cacheRoot(), GLIDE_CACHE_DIR), glideCap)
                Log.i(TAG, "cache usage ${cacheUsageBytes()} / ${Subscriptions.TOTAL_CACHE_CAP}")
            } catch (e: Exception) {
                Log.e(TAG, "enforceCacheBudget", e)
            }
        }
    }

    private fun evictDir(dir: File, capBytes: Long, maxCount: Int = Int.MAX_VALUE) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        val plan = Subscriptions.evictionPlan(
            files.map { Subscriptions.CacheFile(it.name, it.length(), it.lastModified()) },
            capBytes, maxCount
        )
        for (name in plan) File(dir, name).delete()
        if (plan.isNotEmpty()) Log.i(TAG, "evicted ${plan.size} files from ${dir.name}")
    }

    private fun writeChannelsCache(json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val stored = if (bytes.size <= Subscriptions.CHANNELS_CAP) {
            json
        } else {
            // Over budget: keep channels but drop extra lines until it fits.
            var list = Subscriptions.mergeChannels(listOf(listModel.map { it.tv }))
            var out = gson.toJson(list, typeTvList)
            while (out.toByteArray(Charsets.UTF_8).size > Subscriptions.CHANNELS_CAP
                && list.isNotEmpty()
            ) {
                list = list.dropLast(list.size / 10 + 1)
                out = gson.toJson(list, typeTvList)
            }
            out
        }
        cacheFile?.writeText(stored)
        cacheChannels = stored
    }

    private fun getCache(): String {
        return if (cacheFile!!.exists()) {
            cacheFile!!.readText()
        } else {
            ""
        }
    }

    fun init(context: Context) {
        if (initJob != null) return
        val application = context.applicationContext as MyTVApplication
        imageHelper = application.imageHelper

        groupModel.addTVListModel(TVListModel("我的收藏", 0))
        groupModel.addTVListModel(TVListModel("全部頻道", 1))

        appDirectory = context.filesDir
        cacheFile = File(appDirectory, CACHE_FILE_NAME)
        // File handle up front: a network guide fetch finishing before
        // the cache coroutine ran used to die on the lateinit write.
        cacheEPG = File(appDirectory, CACHE_EPG)
        initialized = true

        // Reading + parsing + merging the cached table (~2000
        // channels) on Main froze weak TV boxes at startup; do it
        // on IO and only swap models in on Main. Order/groups of
        // the table itself are untouched.
        initJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!cacheFile!!.exists()) cacheFile!!.createNewFile()
                cacheChannels = getCache()
                if (cacheChannels.isEmpty()) {
                    Log.i(TAG, "cacheChannels isEmpty")
                    cacheChannels =
                        context.resources.openRawResource(DEFAULT_CHANNELS_FILE)
                            .bufferedReader().use { it.readText() }
                }
                Log.i(TAG, "cacheChannels bytes=${cacheChannels.length}")
                val prepared = prepareChannels(cacheChannels)
                if (prepared != null) {
                    playlistEpgUrls = prepared.second
                    withContext(Dispatchers.Main) {
                        applyChannels(prepared.first, cacheChannels)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "init", e)
                withContext(Dispatchers.Main) {
                    R.string.channel_read_error.showToast()
                }
            }
            try {
                if (!cacheEPG.exists()) {
                    cacheEPG.createNewFile()
                } else {
                    Log.i(TAG, "cacheEPG exists")
                    if (readEPG(cacheEPG.readText())) {
                        Log.i(TAG, "cacheEPG success")
                    } else {
                        Log.i(TAG, "cacheEPG failure")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "init epg cache", e)
            }
            withContext(Dispatchers.Main) { _channelsOk.value = true }
            // Cached guide is on screen; now refresh it in the
            // background on every startup, whatever the subscription
            // auto-load switch says. Failure keeps the cache.
            updateEPG()
            enforceCacheBudget()
        }
    }

    suspend fun preloadLogo() {
        if (!this::imageHelper.isInitialized) {
            Log.w(TAG, "imageHelper is not initialized")
            return
        }

        var done = 0
        for (tvModel in listModel.take(Subscriptions.LOGO_MAX_COUNT)) {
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

            // evict=false: scanning/stat-ing the whole logo dir
            // after every single download is O(n^2) disk work.
            imageHelper.preloadImage(name, urls, evict = false)
            if (++done % 50 == 0) imageHelper.evictOverBudget()
        }
        imageHelper.evictOverBudget()
    }

    /** Download + parse one EPG feed (gzip aware). Null on any failure. */
    private suspend fun fetchEpg(url: String): EPGXmlParser.EpgData? {
        for (a in getUrls(url)) {
            try {
                val request = okhttp3.Request.Builder().url(a).build()
                val response = HttpClient.okHttpClient.newCall(request).execute()
                if (!response.isSuccessful) {
                    Log.e(TAG, "EPG $a ${response.codeAlias()}")
                    continue
                }
                val body = response.bodyAlias() ?: continue
                val parsed = withContext(Dispatchers.IO) {
                    val buffered = BufferedInputStream(body.byteStream())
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
                    EPGXmlParser().parse(stream)
                }
                if (parsed.programmes.isNotEmpty()) return parsed
            } catch (e: Exception) {
                Log.e(TAG, "EPG $a error")
            }
        }
        return null
    }

    /**
     * Match a merged guide onto channels (IO, prebuilt index; Main only
     * applies) and store ONE merged cache file within the EPG budget.
     * Empty match never poisons the cache / wipes a working guide.
     */
    private suspend fun applyEpg(
        channels: List<EpgMatcher.Channel>,
        programmes: Map<String, List<EPG>>,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val index = EpgMatcher.Index(channels)
            val kept = mutableMapOf<String, List<EPG>>()
            val keyMap = mutableMapOf<String, String>()
            val assignments = mutableListOf<Pair<TVModel, List<EPG>>>()
            for (m in listModel) {
                val channelId = index.match(m.tv.tvgId, m.tv.name, m.tv.title)
                    ?: continue
                val epg = programmes[channelId] ?: continue
                if (epg.isEmpty()) continue
                assignments.add(m to epg)
                kept[channelId] = epg
                if (m.tv.tvgId.isNotEmpty()) keyMap[m.tv.tvgId.lowercase()] = channelId
                val name = m.tv.name.ifEmpty { m.tv.title }.lowercase()
                if (name.isNotEmpty()) keyMap[name] = channelId
            }
            Log.i(TAG, "applyEpg matched ${assignments.size}/${listModel.size}")
            if (assignments.isEmpty()) {
                Log.e(TAG, "applyEpg matched nothing, keeping old guide/cache")
                return@withContext false
            }
            withContext(Dispatchers.Main) {
                for ((m, epg) in assignments) m.setEpg(epg)
            }
            // Only channels actually matched are stored, budget-trimmed.
            val nowSec = System.currentTimeMillis() / 1000
            val trimmed = Subscriptions.trimEpgToBudget(kept, nowSec)
            cacheEPG.writeText(
                gson.toJson(mapOf("v" to 2, "programmes" to trimmed, "map" to keyMap))
            )
            enforceCacheBudget()
            true
        } catch (e: Exception) {
            Log.e(TAG, "applyEpg", e)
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
            val nowSec = System.currentTimeMillis() / 1000
            val clipped = res.mapValues { (_, list) ->
                Subscriptions.clipWindow(list, nowSec)
            }.filterValues { it.isNotEmpty() }
            if (clipped.isEmpty()) return@withContext false

            // Same indexed matching on IO; Main only applies results.
            val index = EpgMatcher.Index(
                clipped.keys.map { EpgMatcher.Channel(it, listOf(it)) }
            )
            val assignments = mutableListOf<Pair<TVModel, List<EPG>>>()
            for (m in listModel) {
                val key = index.match(m.tv.tvgId, m.tv.name, m.tv.title)
                    ?: continue
                clipped[key]?.takeIf { it.isNotEmpty() }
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

    private suspend fun importFromUrl(url: String, id: String = "", silent: Boolean = false) {
        // A URL import is a new subscription now: it joins the merged
        // table instead of replacing the previous source.
        withContext(Dispatchers.Main) {
            sources.addSource(Source(id = id.ifEmpty { null }, uri = url))
        }
        refreshSubscriptions(silent = silent)
    }

    fun reset(context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val str = context.resources
                    .openRawResource(DEFAULT_CHANNELS_FILE).bufferedReader()
                    .use { it.readText() }
                val prepared = prepareChannels(str)
                if (prepared != null) {
                    playlistEpgUrls = prepared.second
                    withContext(Dispatchers.Main) {
                        applyChannels(prepared.first, str)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "reset", e)
                withContext(Dispatchers.Main) {
                    R.string.channel_read_error.showToast()
                }
            }
        }
    }

    fun importFromUri(uri: Uri, id: String = "") {
        if (uri.scheme == "file") {
            val file = uri.toFile()
            Log.i(TAG, "file $file")
            viewModelScope.launch(Dispatchers.IO) {
                val str = if (file.exists()) file.readText() else null
                if (str == null) {
                    withContext(Dispatchers.Main) {
                        R.string.file_not_exist.showToast()
                    }
                } else {
                    tryStr2Channels(str, file, uri.toString(), id)
                }
            }
        } else {
            viewModelScope.launch {
                importFromUrl(uri.toString(), id)
            }
        }
    }

    fun tryStr2Channels(
        str: String, file: File?, url: String, id: String = "", silent: Boolean = false
    ) {
        // Parse/merge/serialise/write on IO; Main only applies.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                initJob?.join()
                if (initialized && str == cacheChannels) {
                    Log.w(TAG, "same channels")
                    return@launch
                }
                val prepared = prepareChannels(str)
                if (prepared == null) {
                    if (!silent) withContext(Dispatchers.Main) {
                        R.string.channel_import_error.showToast()
                    }
                    Log.w(TAG, "channel import error")
                    return@launch
                }
                playlistEpgUrls = prepared.second
                val cacheJson = gson.toJson(prepared.first, typeTvList)
                val applied = withContext(Dispatchers.Main) {
                    applyChannels(prepared.first, str)
                }
                if (applied) {
                    writeChannelsCache(cacheJson)
                    if (url.isNotEmpty()) withContext(Dispatchers.Main) {
                        sources.addSource(Source(id = id.ifEmpty { null }, uri = url))
                    }
                    // Silent background refresh must not re-fire
                    // channelsOk: its observer re-readies playback.
                    if (!silent) withContext(Dispatchers.Main) {
                        _channelsOk.value = true
                        R.string.channel_import_success.showToast()
                    }
                    Log.i(TAG, "channel import success")
                } else if (!silent) withContext(Dispatchers.Main) {
                    R.string.channel_import_error.showToast()
                }
            } catch (e: Exception) {
                Log.e(TAG, "tryStr2Channels", e)
                file?.deleteOnExit()
                if (!silent) withContext(Dispatchers.Main) {
                    R.string.channel_read_error.showToast()
                }
            }
        }
    }

    /** Parse one playlist body (JSON / M3U / txt genre format). */
    private fun parseChannels(str: String): Pair<List<TV>, String?>? {
        var string = str
        val g = Gua()
        if (g.verify(str)) {
            string = g.decode(str)
        }
        if (string.isEmpty()) return null
        val list: List<TV>
        var epg: String? = null

        when (string[0]) {
            '[' -> {
                try {
                    list = gson.fromJson(string, typeTvList)
                    Log.i(TAG, "导入频道 ${list.size}")
                } catch (e: Exception) {
                    Log.e(TAG, "str2Channels", e)
                    return null
                }
            }
            '#' -> {
                val parsed = M3uParser.parse(string)
                epg = parsed.epgUrl
                list = parsed.channels
                Log.i(TAG, "导入频道 ${list.size}")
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
                Log.i(TAG, "导入频道 ${list.size}")
            }
        }

        if (list.isEmpty()) {
            // Never replace a working channel list with an empty parse.
            Log.e(TAG, "parsed channel list is empty, keeping current")
            return null
        }

        return if (list.isEmpty()) null else list to epg
    }

    /** Parse + merge only (IO-safe); caller applies on Main. */
    private fun prepareChannels(str: String): Pair<List<TV>, List<String>>? {
        val parsed = parseChannels(str) ?: return null
        val epgUrls = parsed.second?.takeIf { it.isNotEmpty() }
            ?.let { Subscriptions.splitUrls(it) } ?: playlistEpgUrls
        return Subscriptions.mergeChannels(listOf(parsed.first)) to epgUrls
    }

    /** Rebuild channel models from a (merged) channel list. */
    private fun applyChannels(list: List<TV>, cacheKey: String = ""): Boolean {
        if (list.isEmpty()) return false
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

        // One liked-set snapshot: SP.getLike copies the whole
        // string set per call, x2000 channels on Main.
        val likedIds = SP.likedIds()
        val listModelNew: MutableList<TVModel> = mutableListOf()
        var groupIndex = 2
        var id = 0
        for ((k, v) in map) {
            val listTVModel = TVListModel(k.ifEmpty { "未知" }, groupIndex)
            for ((listIndex, v1) in v.withIndex()) {
                v1.tv.id = id
                v1.setLike(id in likedIds)
                v1.setGroupIndex(groupIndex)
                v1.listIndex = listIndex
                listModelNew.add(v1)
                id++
            }
            // Bulk set: addTVModel copies the list every call.
            listTVModel.setTVListModel(v)
            groupModel.addTVListModel(listTVModel)
            groupIndex++
        }

        listModel = listModelNew

        // 全部频道
        groupModel.tvGroupValue[1].setTVListModel(listModel)
        // 收藏 bulk-built here; the like observer must not replay
        // the initial value of every channel (see MainActivity).
        groupModel.tvGroupValue[0].setTVListModel(
            listModelNew.filter { it.tv.id in likedIds }
        )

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
        if (!restored && cacheKey.isNotEmpty() && cacheKey != cacheChannels) {
            groupModel.initPosition()
        }

        groupModel.setChange()

        // Logo preload on IO, previous run cancelled: stacking a
        // fresh 800-download loop per refresh starved weak boxes.
        preloadJob?.cancel()
        preloadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                preloadLogo()
            } catch (e: Exception) {
                Log.e(TAG, "preloadLogo", e)
            }
        }

        return true
    }

    companion object {
        private const val TAG = "MainViewModel"
        const val CACHE_FILE_NAME = "channels.txt"
        const val CACHE_EPG = "epg.xml"
        private const val EPG_MIN_INTERVAL_MS = 30 * 60 * 1000L
        private const val GLIDE_CACHE_DIR = "image_manager_disk_cache"
        val DEFAULT_CHANNELS_FILE = R.raw.channels
    }
}