package com.tubelite.player.data

import android.content.Context
import android.content.SharedPreferences
import com.tubelite.player.player.AudioEqMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Pure local persistence (no Google/YouTube account login required) for:
 * - Watch history & exact resume timestamps per video
 * - Favorite channels (subscriptions)
 * - Downloaded offline videos & audio files
 * - Background playback preference
 */
object TubeStorageRepository {

    private const val PREFS_NAME = "tubelite_prefs"
    private const val KEY_BG_PLAYBACK = "background_playback_enabled"
    private const val KEY_AUTO_QUALITY = "auto_quality_enabled"
    private const val KEY_AUDIO_BOOST_MB = "audio_boost_mb"
    private const val KEY_AUDIO_EQ_MODE = "audio_eq_mode"
    private const val HISTORY_FILE = "watch_history.json"
    private const val FAVORITES_FILE = "favorite_channels.json"
    private const val OFFLINE_FILE = "offline_videos.json"
    private const val CATEGORIES_FILE = "custom_categories.json"
    private const val SHORT_TOPICS_FILE = "custom_short_topics.json"
    private const val MAX_HISTORY_ITEMS = 300
    const val DEFAULT_AUDIO_BOOST_MB = 450 // +4.5 dB matches official YouTube loudness cleanly

    val defaultCategories: List<YtCategory> = listOf(
        YtCategory("trending", "Thịnh hành", "thịnh hành việt nam mới nhất"),
        YtCategory("music", "Âm nhạc", "nhạc việt hot nhất hiện nay"),
        YtCategory("science", "Khoa học", "khoa học khám phá kiến thức"),
        YtCategory("tech", "Công nghệ", "đánh giá công nghệ mới nhất"),
        YtCategory("health", "Y tế", "y tế sức khỏe bác sĩ tư vấn"),
        YtCategory("education", "Giáo dục", "giáo dục học tập kỹ năng"),
        YtCategory("new_movies", "Phim mới", "phim mới hay nhất thuyết minh full"),
        YtCategory("xuyen_khong", "Xuyên không", "review phim xuyên không cổ trang hay nhất"),
        YtCategory("news", "Tin tức", "tin tức thời sự việt nam hôm nay")
    )

    val defaultShortTopics: List<YtCategory> = listOf(
        YtCategory("vn_trend", "Xu hướng VN", "xu hướng việt nam"),
        YtCategory("music", "Âm nhạc", "âm nhạc nhạc trẻ việt nam"),
        YtCategory("science", "Khoa học", "khoa học khám phá thú vị"),
        YtCategory("tech", "Công nghệ", "công nghệ điện thoại ai mới"),
        YtCategory("health", "Y tế", "y tế sức khỏe mẹo sống khỏe"),
        YtCategory("education", "Giáo dục", "giáo dục kiến thức bổ ích")
    )

    private var appContext: Context? = null
    private lateinit var prefs: SharedPreferences

    // Dedicated single background thread for JSON persistence (ZERO Main-thread disk blocking!)
    private val diskExecutor = Executors.newSingleThreadExecutor()
    private val progressLookup = ConcurrentHashMap<String, Float>()

    private val _backgroundPlaybackEnabled = MutableStateFlow(true)
    val backgroundPlaybackEnabled: StateFlow<Boolean> = _backgroundPlaybackEnabled.asStateFlow()

    private val _autoQualityEnabled = MutableStateFlow(true)
    val autoQualityEnabled: StateFlow<Boolean> = _autoQualityEnabled.asStateFlow()

    private val _audioBoostMb = MutableStateFlow(DEFAULT_AUDIO_BOOST_MB)
    val audioBoostMb: StateFlow<Int> = _audioBoostMb.asStateFlow()

    private val _audioEqMode = MutableStateFlow(AudioEqMode.AUTO)
    val audioEqMode: StateFlow<AudioEqMode> = _audioEqMode.asStateFlow()

    private val _customCategories = MutableStateFlow<List<YtCategory>>(defaultCategories)
    val customCategories: StateFlow<List<YtCategory>> = _customCategories.asStateFlow()

    private val _customShortTopics = MutableStateFlow<List<YtCategory>>(defaultShortTopics)
    val customShortTopics: StateFlow<List<YtCategory>> = _customShortTopics.asStateFlow()

    private val _watchHistory = MutableStateFlow<List<WatchHistoryEntry>>(emptyList())
    val watchHistory: StateFlow<List<WatchHistoryEntry>> = _watchHistory.asStateFlow()

    private val _favoriteChannels = MutableStateFlow<List<FavoriteChannel>>(emptyList())
    val favoriteChannels: StateFlow<List<FavoriteChannel>> = _favoriteChannels.asStateFlow()

    private val _offlineVideos = MutableStateFlow<List<OfflineVideoItem>>(emptyList())
    val offlineVideos: StateFlow<List<OfflineVideoItem>> = _offlineVideos.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _backgroundPlaybackEnabled.value = prefs.getBoolean(KEY_BG_PLAYBACK, true)
        _autoQualityEnabled.value = prefs.getBoolean(KEY_AUTO_QUALITY, true)
        _audioBoostMb.value = prefs.getInt(KEY_AUDIO_BOOST_MB, DEFAULT_AUDIO_BOOST_MB).coerceIn(0, 1200)
        _audioEqMode.value = AudioEqMode.fromId(prefs.getString(KEY_AUDIO_EQ_MODE, AudioEqMode.AUTO.id))

        loadHistoryFromDisk()
        loadFavoritesFromDisk()
        loadOfflineFromDisk()
        loadCategoriesFromDisk()
        loadShortTopicsFromDisk()
    }

    fun setBackgroundPlaybackEnabled(enabled: Boolean) {
        _backgroundPlaybackEnabled.value = enabled
        if (::prefs.isInitialized) {
            prefs.edit().putBoolean(KEY_BG_PLAYBACK, enabled).apply()
        }
    }

    fun setAutoQualityEnabled(enabled: Boolean) {
        _autoQualityEnabled.value = enabled
        if (::prefs.isInitialized) {
            prefs.edit().putBoolean(KEY_AUTO_QUALITY, enabled).apply()
        }
    }

    fun setAudioBoostMb(gainMb: Int) {
        val clamped = gainMb.coerceIn(0, 1200)
        _audioBoostMb.value = clamped
        if (::prefs.isInitialized) {
            prefs.edit().putInt(KEY_AUDIO_BOOST_MB, clamped).apply()
        }
    }

    fun setAudioEqMode(mode: AudioEqMode) {
        _audioEqMode.value = mode
        if (::prefs.isInitialized) {
            prefs.edit().putString(KEY_AUDIO_EQ_MODE, mode.id).apply()
        }
    }

    // --- Customizable Home Categories ---

    fun addCustomCategory(label: String, query: String = label): YtCategory? {
        val cleanLabel = label.trim()
        val cleanQuery = query.trim().ifBlank { cleanLabel }
        if (cleanLabel.isEmpty()) return null

        val slug = cleanLabel.lowercase()
            .replace(Regex("[^a-z0-9\\p{L}]+"), "_")
            .trim('_')
            .ifBlank { "topic" }
        val newCat = YtCategory(
            id = "custom_${slug}_${System.currentTimeMillis() % 100000}",
            label = cleanLabel,
            fallbackQuery = cleanQuery
        )

        val updated = _customCategories.updateAndGet { list ->
            if (list.any { it.label.equals(cleanLabel, ignoreCase = true) }) {
                list
            } else {
                list + newCat
            }
        }
        saveCategoriesToDiskAsync(updated)
        return newCat
    }

    fun removeCustomCategory(categoryId: String) {
        val updated = _customCategories.updateAndGet { list ->
            val filtered = list.filterNot { it.id == categoryId }
            // Keep at least 1 category so the Home feed always has an active tab
            filtered.ifEmpty { listOf(defaultCategories.first()) }
        }
        saveCategoriesToDiskAsync(updated)
    }

    fun resetCategoriesToDefault() {
        _customCategories.value = defaultCategories
        saveCategoriesToDiskAsync(defaultCategories)
    }

    // --- Customizable Vietnam Trending Short Topics (TikTok / Video ngắn tab) ---

    fun addCustomShortTopic(label: String, query: String = label): YtCategory? {
        val cleanLabel = label.trim()
        val cleanQuery = query.trim().ifBlank { cleanLabel }
        if (cleanLabel.isEmpty()) return null

        val slug = cleanLabel.lowercase()
            .replace(Regex("[^a-z0-9\\p{L}]+"), "_")
            .trim('_')
            .ifBlank { "topic" }
        val newTopic = YtCategory(
            id = "short_${slug}_${System.currentTimeMillis() % 100000}",
            label = cleanLabel,
            fallbackQuery = cleanQuery
        )

        val updated = _customShortTopics.updateAndGet { list ->
            if (list.any { it.label.equals(cleanLabel, ignoreCase = true) }) {
                list
            } else {
                list + newTopic
            }
        }
        saveShortTopicsToDiskAsync(updated)
        return newTopic
    }

    fun removeCustomShortTopic(topicId: String) {
        val updated = _customShortTopics.updateAndGet { list ->
            val filtered = list.filterNot { it.id == topicId }
            filtered.ifEmpty { listOf(defaultShortTopics.first()) }
        }
        saveShortTopicsToDiskAsync(updated)
    }

    fun resetShortTopicsToDefault() {
        _customShortTopics.value = defaultShortTopics
        saveShortTopicsToDiskAsync(defaultShortTopics)
    }

    fun getOfflineDirectory(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "offline")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    // --- Watch History & Resume Position ---

    fun recordWatchProgress(
        url: String,
        title: String,
        channelName: String,
        channelUrl: String?,
        thumbnailUrl: String,
        durationSeconds: Long,
        positionMs: Long
    ) {
        if (url.isBlank()) return
        val now = System.currentTimeMillis()
        val cleanPos = positionMs.coerceAtLeast(0L)

        val updated = _watchHistory.updateAndGet { current ->
            val prev = current.firstOrNull { it.url == url }
            val entry = WatchHistoryEntry(
                url = url,
                title = title.ifBlank { prev?.title ?: "Video" },
                channelName = channelName.ifBlank { prev?.channelName ?: "" },
                channelUrl = channelUrl ?: prev?.channelUrl,
                thumbnailUrl = thumbnailUrl.ifBlank { prev?.thumbnailUrl ?: "" },
                durationSeconds = if (durationSeconds > 0L) durationSeconds else (prev?.durationSeconds ?: 0L),
                lastPositionMs = cleanPos,
                watchedAtMillis = now
            )
            val filtered = current.filterNot { it.url == url }
            (listOf(entry) + filtered).take(MAX_HISTORY_ITEMS)
        }
        updated.firstOrNull()?.let { progressLookup[it.url] = it.progressFraction }
        saveHistoryToDiskAsync(updated)
    }

    fun getResumePositionMs(url: String): Long {
        val targetId = extractYouTubeVideoId(url)
        val entry = _watchHistory.value.firstOrNull {
            it.url == url || (targetId != null && extractYouTubeVideoId(it.url) == targetId)
        } ?: return 0L
        if (entry.lastPositionMs < 3_000L) return 0L
        // If user already finished within last 10 seconds of the video, restart from 0
        val totalMs = entry.durationSeconds * 1000L
        if (totalMs > 20_000L && entry.lastPositionMs >= totalMs - 10_000L) {
            return 0L
        }
        return entry.lastPositionMs
    }

    internal fun extractYouTubeVideoId(url: String): String? {
        if (url.isBlank()) return null
        val watchMatch = Regex("[?&]v=([A-Za-z0-9_-]{11})").find(url)
        if (watchMatch != null) return watchMatch.groupValues[1]
        val shortMatch = Regex("(?:youtu\\.be/|/shorts/|/embed/|/live/)([A-Za-z0-9_-]{11})").find(url)
        return shortMatch?.groupValues?.get(1)
    }

    fun getProgressFraction(url: String): Float {
        return progressLookup[url] ?: 0f
    }

    fun removeHistoryItem(url: String) {
        progressLookup.remove(url)
        val updated = _watchHistory.updateAndGet { list -> list.filterNot { it.url == url } }
        saveHistoryToDiskAsync(updated)
    }

    fun clearHistory() {
        progressLookup.clear()
        _watchHistory.value = emptyList()
        saveHistoryToDiskAsync(emptyList())
    }

    // --- Favorite Channels ---

    fun isFavoriteChannel(channelUrl: String?): Boolean {
        if (channelUrl.isNullOrBlank()) return false
        return _favoriteChannels.value.any { it.channelUrl == channelUrl }
    }

    fun toggleFavoriteChannel(
        channelUrl: String,
        channelName: String,
        avatarUrl: String?,
        subscriberText: String = ""
    ): Boolean {
        if (channelUrl.isBlank()) return false
        var added = false
        val updated = _favoriteChannels.updateAndGet { list ->
            if (list.any { it.channelUrl == channelUrl }) {
                added = false
                list.filterNot { it.channelUrl == channelUrl }
            } else {
                added = true
                listOf(
                    FavoriteChannel(
                        channelUrl = channelUrl,
                        channelName = channelName.ifBlank { "Kênh YouTube" },
                        avatarUrl = avatarUrl,
                        subscriberText = subscriberText,
                        addedAtMillis = System.currentTimeMillis()
                    )
                ) + list
            }
        }
        saveFavoritesToDisk(updated)
        return added
    }

    fun removeFavoriteChannel(channelUrl: String) {
        val updated = _favoriteChannels.updateAndGet { list -> list.filterNot { it.channelUrl == channelUrl } }
        saveFavoritesToDisk(updated)
    }

    // --- Offline Videos ---

    fun addOfflineVideo(item: OfflineVideoItem) {
        val updated = _offlineVideos.updateAndGet { list ->
            listOf(item) + list.filterNot { it.id == item.id }
        }
        saveOfflineToDisk(updated)
    }

    fun deleteOfflineVideo(id: String) {
        val target = _offlineVideos.value.firstOrNull { it.id == id }
        if (target != null) {
            runCatching { File(target.filePath).delete() }
        }
        val updated = _offlineVideos.updateAndGet { list -> list.filterNot { it.id == id } }
        saveOfflineToDisk(updated)
    }

    // --- Disk JSON Serialization ---

    private fun loadHistoryFromDisk() {
        val ctx = appContext ?: return
        val file = File(ctx.filesDir, HISTORY_FILE)
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText())
            val list = ArrayList<WatchHistoryEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    WatchHistoryEntry(
                        url = o.getString("url"),
                        title = o.optString("title", "Video"),
                        channelName = o.optString("channelName", ""),
                        channelUrl = o.optString("channelUrl").ifBlank { null },
                        thumbnailUrl = o.optString("thumbnailUrl", ""),
                        durationSeconds = o.optLong("durationSeconds", 0L),
                        lastPositionMs = o.optLong("lastPositionMs", 0L),
                        watchedAtMillis = o.optLong("watchedAtMillis", 0L)
                    )
                )
            }
            _watchHistory.value = list
            progressLookup.clear()
            for (h in list) {
                progressLookup[h.url] = h.progressFraction
            }
        }
    }

    private fun saveHistoryToDiskAsync(list: List<WatchHistoryEntry>) {
        val ctx = appContext ?: return
        diskExecutor.execute {
            runCatching {
                val arr = JSONArray()
                for (h in list) {
                    arr.put(
                        JSONObject().apply {
                            put("url", h.url)
                            put("title", h.title)
                            put("channelName", h.channelName)
                            put("channelUrl", h.channelUrl ?: "")
                            put("thumbnailUrl", h.thumbnailUrl)
                            put("durationSeconds", h.durationSeconds)
                            put("lastPositionMs", h.lastPositionMs)
                            put("watchedAtMillis", h.watchedAtMillis)
                        }
                    )
                }
                File(ctx.filesDir, HISTORY_FILE).writeText(arr.toString())
            }
        }
    }

    private fun loadFavoritesFromDisk() {
        val ctx = appContext ?: return
        val file = File(ctx.filesDir, FAVORITES_FILE)
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText())
            val list = ArrayList<FavoriteChannel>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    FavoriteChannel(
                        channelUrl = o.getString("channelUrl"),
                        channelName = o.optString("channelName", "Kênh YouTube"),
                        avatarUrl = o.optString("avatarUrl").ifBlank { null },
                        subscriberText = o.optString("subscriberText", ""),
                        addedAtMillis = o.optLong("addedAtMillis", 0L)
                    )
                )
            }
            _favoriteChannels.value = list
        }
    }

    private fun saveFavoritesToDisk(list: List<FavoriteChannel>) {
        val ctx = appContext ?: return
        diskExecutor.execute {
            runCatching {
                val arr = JSONArray()
                for (c in list) {
                    arr.put(
                        JSONObject().apply {
                            put("channelUrl", c.channelUrl)
                            put("channelName", c.channelName)
                            put("avatarUrl", c.avatarUrl ?: "")
                            put("subscriberText", c.subscriberText)
                            put("addedAtMillis", c.addedAtMillis)
                        }
                    )
                }
                File(ctx.filesDir, FAVORITES_FILE).writeText(arr.toString())
            }
        }
    }

    private fun loadOfflineFromDisk() {
        val ctx = appContext ?: return
        val file = File(ctx.filesDir, OFFLINE_FILE)
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText())
            val list = ArrayList<OfflineVideoItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val path = o.getString("filePath")
                val f = File(path)
                if (!f.exists() || f.length() <= 0L) continue
                list.add(
                    OfflineVideoItem(
                        id = o.getString("id"),
                        videoUrl = o.optString("videoUrl", path),
                        title = o.optString("title", "Video Offline"),
                        channelName = o.optString("channelName", ""),
                        thumbnailUrl = o.optString("thumbnailUrl", ""),
                        filePath = path,
                        qualityLabel = o.optString("qualityLabel", "MP4"),
                        isAudioOnly = o.optBoolean("isAudioOnly", false),
                        durationSeconds = o.optLong("durationSeconds", 0L),
                        fileSizeBytes = f.length(),
                        downloadedAtMillis = o.optLong("downloadedAtMillis", 0L)
                    )
                )
            }
            _offlineVideos.value = list
        }
    }

    private fun saveOfflineToDisk(list: List<OfflineVideoItem>) {
        val ctx = appContext ?: return
        diskExecutor.execute {
            runCatching {
                val arr = JSONArray()
                for (v in list) {
                    arr.put(
                        JSONObject().apply {
                            put("id", v.id)
                            put("videoUrl", v.videoUrl)
                            put("title", v.title)
                            put("channelName", v.channelName)
                            put("thumbnailUrl", v.thumbnailUrl)
                            put("filePath", v.filePath)
                            put("qualityLabel", v.qualityLabel)
                            put("isAudioOnly", v.isAudioOnly)
                            put("durationSeconds", v.durationSeconds)
                            put("fileSizeBytes", v.fileSizeBytes)
                            put("downloadedAtMillis", v.downloadedAtMillis)
                        }
                    )
                }
                File(ctx.filesDir, OFFLINE_FILE).writeText(arr.toString())
            }
        }
    }

    private fun loadCategoriesFromDisk() {
        val ctx = appContext ?: return
        val file = File(ctx.filesDir, CATEGORIES_FILE)
        if (!file.exists()) {
            _customCategories.value = defaultCategories
            return
        }
        runCatching {
            val arr = JSONArray(file.readText())
            val list = ArrayList<YtCategory>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id", "").trim()
                val label = o.optString("label", "").trim()
                val query = o.optString("fallbackQuery", label).trim()
                if (id.isNotEmpty() && label.isNotEmpty()) {
                    list.add(YtCategory(id = id, label = label, fallbackQuery = query))
                }
            }
            if (list.isNotEmpty()) {
                _customCategories.value = list
            }
        }
    }

    private fun saveCategoriesToDiskAsync(list: List<YtCategory>) {
        val ctx = appContext ?: return
        diskExecutor.execute {
            runCatching {
                val arr = JSONArray()
                for (c in list) {
                    arr.put(
                        JSONObject().apply {
                            put("id", c.id)
                            put("label", c.label)
                            put("fallbackQuery", c.fallbackQuery)
                        }
                    )
                }
                File(ctx.filesDir, CATEGORIES_FILE).writeText(arr.toString())
            }
        }
    }

    private fun loadShortTopicsFromDisk() {
        val ctx = appContext ?: return
        val file = File(ctx.filesDir, SHORT_TOPICS_FILE)
        if (!file.exists()) {
            _customShortTopics.value = defaultShortTopics
            return
        }
        runCatching {
            val arr = JSONArray(file.readText())
            val list = ArrayList<YtCategory>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id", "").trim()
                val label = o.optString("label", "").trim()
                val query = o.optString("fallbackQuery", label).trim()
                if (id.isNotEmpty() && label.isNotEmpty()) {
                    list.add(YtCategory(id = id, label = label, fallbackQuery = query))
                }
            }
            if (list.isNotEmpty()) {
                _customShortTopics.value = list
            }
        }
    }

    private fun saveShortTopicsToDiskAsync(list: List<YtCategory>) {
        val ctx = appContext ?: return
        diskExecutor.execute {
            runCatching {
                val arr = JSONArray()
                for (c in list) {
                    arr.put(
                        JSONObject().apply {
                            put("id", c.id)
                            put("label", c.label)
                            put("fallbackQuery", c.fallbackQuery)
                        }
                    )
                }
                File(ctx.filesDir, SHORT_TOPICS_FILE).writeText(arr.toString())
            }
        }
    }
}
