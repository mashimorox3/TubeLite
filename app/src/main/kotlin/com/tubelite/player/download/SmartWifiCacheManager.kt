package com.tubelite.player.download

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.tubelite.player.data.ActiveDownloadState
import com.tubelite.player.data.CachedWifiVideoItem
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtPlaybackDetails
import com.tubelite.player.data.YtQualityOption
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

/**
 * Smart network-aware Wi-Fi 7-day offline cache manager:
 * - On Wi-Fi (unmetered): automatically caches watched non-live videos at full parallel speed
 *   into a clean MP4 kept for 7 days so users can replay offline (even in Airplane Mode or on 4G!)
 * - On Cellular / Metered (4G/5G): NEVER auto-caches and immediately cancels any running cache job
 *   if the device leaves Wi-Fi, saving mobile data.
 * - Auto-deletes expired caches (> 7 days) and provides 1-tap clear-all / per-video delete anytime.
 */
object SmartWifiCacheManager {

    const val CACHE_RETENTION_DAYS = 7L
    const val CACHE_TTL_MS = CACHE_RETENTION_DAYS * 24L * 60L * 60L * 1000L
    const val MAX_TOTAL_CACHE_BYTES = 2L * 1024L * 1024L * 1024L // 2 GB safety cap
    const val MAX_SINGLE_VIDEO_BYTES = 1200L * 1024L * 1024L // 1.2 GB max per auto-cached video

    private const val PREFS_NAME = "tubelite_smart_cache_prefs"
    private const val KEY_ENABLED = "smart_wifi_cache_enabled"
    private const val CACHE_DIR_NAME = "smart_wifi_cache"
    private const val INDEX_FILE_NAME = "smart_wifi_cache_index.json"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val diskExecutor = Executors.newSingleThreadExecutor()

    private var appContext: Context? = null
    private lateinit var prefs: SharedPreferences
    private var activeCacheJob: Job? = null
    private var activeCachingVideoId: String? = null
    private var callbackRegistered = false

    private val _smartWifiCacheEnabled = MutableStateFlow(true)
    val smartWifiCacheEnabled: StateFlow<Boolean> = _smartWifiCacheEnabled.asStateFlow()

    private val _isUnmeteredWifi = MutableStateFlow(true)
    val isUnmeteredWifi: StateFlow<Boolean> = _isUnmeteredWifi.asStateFlow()

    private val _cachedVideos = MutableStateFlow<List<CachedWifiVideoItem>>(emptyList())
    val cachedVideos: StateFlow<List<CachedWifiVideoItem>> = _cachedVideos.asStateFlow()

    private val _activeCaching = MutableStateFlow<ActiveDownloadState?>(null)
    val activeCaching: StateFlow<ActiveDownloadState?> = _activeCaching.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _smartWifiCacheEnabled.value = prefs.getBoolean(KEY_ENABLED, true)
        _isUnmeteredWifi.value = checkUnmeteredWifi(app)

        registerNetworkObserver(app)
        loadAndPurgeFromDisk()
    }

    fun setSmartWifiCacheEnabled(enabled: Boolean) {
        _smartWifiCacheEnabled.value = enabled
        if (::prefs.isInitialized) {
            prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        }
        if (!enabled) {
            cancelActiveCaching()
        }
    }

    fun checkUnmeteredWifi(context: Context): Boolean {
        return runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            val isWifiOrEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            val isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            isWifiOrEth && !isCellular && !cm.isActiveNetworkMetered
        }.getOrDefault(false)
    }

    private fun registerNetworkObserver(context: Context) {
        if (callbackRegistered) return
        callbackRegistered = true
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    refreshNetworkState(context)
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    refreshNetworkState(context)
                }

                override fun onLost(network: Network) {
                    refreshNetworkState(context)
                }
            })
        }
    }

    private fun refreshNetworkState(context: Context) {
        val wifi = checkUnmeteredWifi(context)
        _isUnmeteredWifi.value = wifi
        // Immediately stop background caching if user switches from Wi-Fi to 4G/5G mobile data!
        if (!wifi) {
            cancelActiveCaching()
        }
    }

    fun getCacheDirectory(context: Context): File {
        val dir = File(context.applicationContext.filesDir, CACHE_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * Looks up a valid, non-expired 7-day Wi-Fi cached video matching [videoUrl] (or its YouTube ID).
     */
    fun findValidCache(videoUrl: String, nowMillis: Long = System.currentTimeMillis()): CachedWifiVideoItem? {
        val targetId = canonicalKeyForUrl(videoUrl)
        val match = _cachedVideos.value.firstOrNull { item ->
            item.videoId == targetId || item.videoUrl == videoUrl
        } ?: return null

        val f = File(match.filePath)
        if (nowMillis > match.expiresAtMillis || !f.exists() || f.length() <= 0L) {
            deleteCachedVideo(match.videoId)
            return null
        }
        return match
    }

    /**
     * Triggers full-speed background caching ONLY when:
     * 1) Smart Wi-Fi Cache is enabled
     * 2) Device is currently on unmetered Wi-Fi (NEVER cellular)
     * 3) Video is non-live and not already cached or downloaded offline
     */
    fun maybeAutoCacheOnWifi(
        context: Context,
        details: YtPlaybackDetails,
        activeQuality: YtQualityOption
    ) {
        init(context)
        val appCtx = context.applicationContext
        if (!_smartWifiCacheEnabled.value) return
        if (!checkUnmeteredWifi(appCtx)) {
            _isUnmeteredWifi.value = false
            return
        }
        _isUnmeteredWifi.value = true

        if (details.isLive || activeQuality.isHls || activeQuality.isAudioOnly) return

        val videoId = canonicalKeyForUrl(details.url)
        if (findValidCache(details.url) != null) return
        // Skip if user already manually downloaded this video permanently
        if (TubeStorageRepository.offlineVideos.value.any { canonicalKeyForUrl(it.videoUrl) == videoId }) {
            return
        }
        if (activeCacheJob?.isActive == true && activeCachingVideoId == videoId) {
            return
        }

        // Focus background Wi-Fi cache on the video currently being watched
        activeCacheJob?.cancel()
        activeCachingVideoId = videoId

        activeCacheJob = scope.launch {
            val cacheDir = getCacheDirectory(appCtx)
            val finalFile = File(cacheDir, "$videoId.mp4")
            val tempVideo = File(cacheDir, "$videoId.vtmp")
            val tempAudio = File(cacheDir, "$videoId.atmp")

            val client = YouTubeExtractorService.downloader.downloadClient
            val startTimeMs = SystemClock.elapsedRealtime()
            val downloadedBytes = AtomicLong(0L)
            val lastEmitTimeMs = AtomicLong(0L)

            try {
                // Verify still on Wi-Fi before probing
                if (!checkUnmeteredWifi(appCtx)) return@launch

                _activeCaching.value = ActiveDownloadState(
                    videoUrl = details.url,
                    title = details.title,
                    qualityLabel = activeQuality.label,
                    progress = 0.02f,
                    statusText = "Đang lưu đệm Wi-Fi (${activeQuality.label})..."
                )

                val muxAudioUrl = activeQuality.downloadAudioUrl ?: activeQuality.audioUrl
                if (muxAudioUrl.isNullOrBlank()) {
                    val probe = ParallelDownloadEngine.probeStream(client, activeQuality.videoUrl)
                    if (probe.totalBytes > MAX_SINGLE_VIDEO_BYTES) return@launch
                    val total = probe.totalBytes

                    ParallelDownloadEngine.downloadToFile(
                        client = client,
                        url = activeQuality.videoUrl,
                        target = finalFile,
                        concurrency = 4,
                        preProbed = probe
                    ) { delta ->
                        if (!checkUnmeteredWifi(appCtx)) {
                            throw CancellationException("Left Wi-Fi network")
                        }
                        val done = downloadedBytes.addAndGet(delta).coerceAtLeast(0L)
                        emitCacheProgress(details, activeQuality, done, total, 0.98f, startTimeMs, lastEmitTimeMs)
                    }
                } else {
                    coroutineScope {
                        val vProbeDef = async(Dispatchers.IO) {
                            ParallelDownloadEngine.probeStream(client, activeQuality.videoUrl)
                        }
                        val aProbeDef = async(Dispatchers.IO) {
                            ParallelDownloadEngine.probeStream(client, muxAudioUrl)
                        }
                        val vProbe = vProbeDef.await()
                        val aProbe = aProbeDef.await()

                        val combined = if (vProbe.totalBytes > 0L && aProbe.totalBytes > 0L) {
                            vProbe.totalBytes + aProbe.totalBytes
                        } else {
                            -1L
                        }
                        if (combined > MAX_SINGLE_VIDEO_BYTES) {
                            throw CancellationException("Video exceeds auto-cache single-file limit")
                        }

                        val vJob = async(Dispatchers.IO) {
                            ParallelDownloadEngine.downloadToFile(
                                client = client,
                                url = activeQuality.videoUrl,
                                target = tempVideo,
                                concurrency = 4,
                                preProbed = vProbe
                            ) { delta ->
                                if (!checkUnmeteredWifi(appCtx)) {
                                    throw CancellationException("Left Wi-Fi network")
                                }
                                val done = downloadedBytes.addAndGet(delta).coerceAtLeast(0L)
                                emitCacheProgress(details, activeQuality, done, combined, 0.93f, startTimeMs, lastEmitTimeMs)
                            }
                        }

                        val aJob = async(Dispatchers.IO) {
                            ParallelDownloadEngine.downloadToFile(
                                client = client,
                                url = muxAudioUrl,
                                target = tempAudio,
                                concurrency = 2,
                                preProbed = aProbe
                            ) { delta ->
                                if (!checkUnmeteredWifi(appCtx)) {
                                    throw CancellationException("Left Wi-Fi network")
                                }
                                val done = downloadedBytes.addAndGet(delta).coerceAtLeast(0L)
                                emitCacheProgress(details, activeQuality, done, combined, 0.93f, startTimeMs, lastEmitTimeMs)
                            }
                        }

                        awaitAll(vJob, aJob)
                    }

                    _activeCaching.value = ActiveDownloadState(
                        videoUrl = details.url,
                        title = details.title,
                        qualityLabel = activeQuality.label,
                        progress = 0.96f,
                        statusText = "Đang hoàn tất cache Wi-Fi..."
                    )
                    OfflineDownloadManager.muxVideoAndAudio(tempVideo, tempAudio, finalFile)
                }

                if (!finalFile.exists() || finalFile.length() <= 0L) return@launch

                val now = System.currentTimeMillis()
                val newItem = CachedWifiVideoItem(
                    videoId = videoId,
                    videoUrl = details.url,
                    title = details.title,
                    channelName = details.channelName,
                    thumbnailUrl = details.thumbnailUrl,
                    filePath = finalFile.absolutePath,
                    qualityLabel = activeQuality.label,
                    durationSeconds = details.durationSeconds,
                    fileSizeBytes = finalFile.length(),
                    cachedAtMillis = now,
                    expiresAtMillis = now + CACHE_TTL_MS
                )
                addAndEnforceStorageCap(newItem)
            } catch (_: CancellationException) {
                finalFile.delete()
            } catch (_: Exception) {
                finalFile.delete()
            } finally {
                tempVideo.delete()
                tempAudio.delete()
                if (activeCachingVideoId == videoId) {
                    activeCachingVideoId = null
                    _activeCaching.value = null
                }
            }
        }
    }

    fun cancelActiveCaching() {
        activeCacheJob?.cancel()
        activeCacheJob = null
        activeCachingVideoId = null
        _activeCaching.value = null
    }

    fun purgeExpiredNow(nowMillis: Long = System.currentTimeMillis()) {
        val current = _cachedVideos.value
        val (valid, expired) = partitionExpiredEntries(current, nowMillis)
        val existingValid = valid.filter { File(it.filePath).exists() && File(it.filePath).length() > 0L }
        expired.forEach { runCatching { File(it.filePath).delete() } }
        if (existingValid.size != current.size) {
            _cachedVideos.value = existingValid
            saveIndexToDiskAsync(existingValid)
        }
    }

    fun deleteCachedVideo(videoId: String) {
        if (activeCachingVideoId == videoId) {
            cancelActiveCaching()
        }
        val target = _cachedVideos.value.firstOrNull { it.videoId == videoId }
        if (target != null) {
            runCatching { File(target.filePath).delete() }
        }
        val updated = _cachedVideos.updateAndGet { list -> list.filterNot { it.videoId == videoId } }
        saveIndexToDiskAsync(updated)
    }

    fun clearAllCachedVideos() {
        cancelActiveCaching()
        val ctx = appContext
        if (ctx != null) {
            val dir = getCacheDirectory(ctx)
            dir.listFiles()?.forEach { runCatching { it.delete() } }
        }
        _cachedVideos.value = emptyList()
        saveIndexToDiskAsync(emptyList())
    }

    private fun addAndEnforceStorageCap(item: CachedWifiVideoItem) {
        val now = System.currentTimeMillis()
        val updated = _cachedVideos.updateAndGet { list ->
            val (notExpired, expired) = partitionExpiredEntries(list.filterNot { it.videoId == item.videoId }, now)
            expired.forEach { runCatching { File(it.filePath).delete() } }

            val combined = (listOf(item) + notExpired).toMutableList()
            var totalSize = combined.sumOf { it.fileSizeBytes }
            // Evict oldest auto-cached items first if total exceeds 2 GB safety cap
            while (totalSize > MAX_TOTAL_CACHE_BYTES && combined.size > 1) {
                val oldest = combined.removeAt(combined.lastIndex)
                runCatching { File(oldest.filePath).delete() }
                totalSize -= oldest.fileSizeBytes
            }
            combined
        }
        saveIndexToDiskAsync(updated)
    }

    private fun emitCacheProgress(
        details: YtPlaybackDetails,
        quality: YtQualityOption,
        doneBytes: Long,
        totalBytes: Long,
        maxFraction: Float,
        startTimeMs: Long,
        lastEmitTimeMs: AtomicLong
    ) {
        val now = SystemClock.elapsedRealtime()
        val prev = lastEmitTimeMs.get()
        if (now - prev < 250L) return
        if (!lastEmitTimeMs.compareAndSet(prev, now)) return

        val elapsedSec = ((now - startTimeMs) / 1000.0).coerceAtLeast(0.2)
        val speed = ParallelDownloadEngine.formatSpeed(doneBytes / elapsedSec)
        val frac = if (totalBytes > 0L) (doneBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0.5f
        val pct = (frac * 100).toInt()
        _activeCaching.value = ActiveDownloadState(
            videoUrl = details.url,
            title = details.title,
            qualityLabel = quality.label,
            progress = frac * maxFraction,
            statusText = if (totalBytes > 0L) "Cache Wi-Fi $pct% · $speed" else "Cache Wi-Fi · $speed"
        )
    }

    private fun loadAndPurgeFromDisk() {
        val ctx = appContext ?: return
        val file = File(ctx.filesDir, INDEX_FILE_NAME)
        val now = System.currentTimeMillis()
        if (!file.exists()) {
            // Clean any stray files in cache directory
            getCacheDirectory(ctx).listFiles()?.forEach { runCatching { it.delete() } }
            return
        }
        runCatching {
            val arr = JSONArray(file.readText())
            val loaded = ArrayList<CachedWifiVideoItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val path = o.getString("filePath")
                val f = File(path)
                val expires = o.optLong("expiresAtMillis", 0L)
                if (!f.exists() || f.length() <= 0L || now > expires) {
                    runCatching { f.delete() }
                    continue
                }
                loaded.add(
                    CachedWifiVideoItem(
                        videoId = o.getString("videoId"),
                        videoUrl = o.getString("videoUrl"),
                        title = o.optString("title", "Video"),
                        channelName = o.optString("channelName", ""),
                        thumbnailUrl = o.optString("thumbnailUrl", ""),
                        filePath = path,
                        qualityLabel = o.optString("qualityLabel", "HD"),
                        durationSeconds = o.optLong("durationSeconds", 0L),
                        fileSizeBytes = f.length(),
                        cachedAtMillis = o.optLong("cachedAtMillis", now),
                        expiresAtMillis = expires
                    )
                )
            }
            _cachedVideos.value = loaded
            saveIndexToDiskAsync(loaded)
        }
    }

    private fun saveIndexToDiskAsync(list: List<CachedWifiVideoItem>) {
        val ctx = appContext ?: return
        diskExecutor.execute {
            runCatching {
                val arr = JSONArray()
                for (item in list) {
                    arr.put(
                        JSONObject().apply {
                            put("videoId", item.videoId)
                            put("videoUrl", item.videoUrl)
                            put("title", item.title)
                            put("channelName", item.channelName)
                            put("thumbnailUrl", item.thumbnailUrl)
                            put("filePath", item.filePath)
                            put("qualityLabel", item.qualityLabel)
                            put("durationSeconds", item.durationSeconds)
                            put("fileSizeBytes", item.fileSizeBytes)
                            put("cachedAtMillis", item.cachedAtMillis)
                            put("expiresAtMillis", item.expiresAtMillis)
                        }
                    )
                }
                File(ctx.filesDir, INDEX_FILE_NAME).writeText(arr.toString())
            }
        }
    }

    fun canonicalKeyForUrl(url: String): String {
        return TubeStorageRepository.extractYouTubeVideoId(url)
            ?: "v_${url.hashCode().toUInt().toString(16)}"
    }

    fun remainingDays(expiresAtMillis: Long, nowMillis: Long = System.currentTimeMillis()): Int {
        val diff = expiresAtMillis - nowMillis
        if (diff <= 0L) return 0
        return ceil(diff / (24.0 * 60.0 * 60.0 * 1000.0)).toInt().coerceAtLeast(1)
    }

    fun partitionExpiredEntries(
        items: List<CachedWifiVideoItem>,
        nowMillis: Long
    ): Pair<List<CachedWifiVideoItem>, List<CachedWifiVideoItem>> {
        val valid = ArrayList<CachedWifiVideoItem>()
        val expired = ArrayList<CachedWifiVideoItem>()
        for (item in items) {
            if (nowMillis > item.expiresAtMillis) expired.add(item) else valid.add(item)
        }
        return valid to expired
    }
}
