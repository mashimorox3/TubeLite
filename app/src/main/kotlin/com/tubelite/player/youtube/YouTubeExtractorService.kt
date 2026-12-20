package com.tubelite.player.youtube

import com.tubelite.player.data.FavoriteChannel
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtCategory
import com.tubelite.player.data.YtChannelSearchResult
import com.tubelite.player.data.YtPlaybackDetails
import com.tubelite.player.data.YtQualityOption
import com.tubelite.player.data.YtVideoItem
import com.tubelite.player.player.DeviceCodecHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.util.Calendar
import java.util.Locale

object YouTubeExtractorService {

    val categories: List<YtCategory>
        get() = TubeStorageRepository.defaultCategories

    val downloader = NewPipeOkHttpDownloader()

    @Volatile
    private var initialized = false

    @Synchronized
    fun ensureInitialized() {
        if (initialized) return
        NewPipe.init(
            downloader,
            Localization("vi", "VN"),
            ContentCountry("VN")
        )
        initialized = true
    }

    suspend fun loadCategoryFeed(category: YtCategory): Result<List<YtVideoItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureInitialized()
                if (category.id == "trending") {
                    val kioskItems = runCatching {
                        val kioskExtractor = ServiceList.YouTube.kioskList.defaultKioskExtractor
                        kioskExtractor.fetchPage()
                        kioskExtractor.initialPage.items
                            .filterIsInstance<StreamInfoItem>()
                            .mapNotNull { it.toYtVideoItem() }
                    }.getOrDefault(emptyList())
                    if (kioskItems.isNotEmpty()) return@runCatching kioskItems
                }
                val freshQuery = buildTrendingTopicQuery(category)
                val items = performVideoSearch(freshQuery)
                sortByTrendingFreshness(items)
            }
        }

    suspend fun searchVideos(query: String): Result<List<YtVideoItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureInitialized()
                performVideoSearch(query.trim())
            }
        }

    suspend fun searchChannels(query: String): Result<List<YtChannelSearchResult>> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureInitialized()
                val q = query.trim()
                if (q.isEmpty()) return@runCatching emptyList()
                val extractor = ServiceList.YouTube.getSearchExtractor(q, listOf("channels"), "")
                extractor.fetchPage()
                extractor.initialPage.items
                    .filterIsInstance<ChannelInfoItem>()
                    .mapNotNull { ch ->
                        val chUrl = ch.url?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        YtChannelSearchResult(
                            channelUrl = chUrl,
                            channelName = ch.name ?: "Kênh YouTube",
                            avatarUrl = ch.thumbnails.bestUrl(),
                            subscriberText = formatSubscribers(ch.subscriberCount)
                        )
                    }
            }
        }

    suspend fun loadChannelVideos(channelUrl: String): Result<List<YtVideoItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureInitialized()
                val channelInfo = ChannelInfo.getInfo(ServiceList.YouTube, channelUrl)
                val videosTab: ListLinkHandler = channelInfo.tabs.firstOrNull { tab ->
                    tab.contentFilters.any { it.equals("videos", ignoreCase = true) }
                } ?: channelInfo.tabs.firstOrNull()
                    ?: return@runCatching emptyList()

                val tabInfo = ChannelTabInfo.getInfo(ServiceList.YouTube, videosTab)
                tabInfo.relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .mapNotNull {
                        it.toYtVideoItem(
                            fallbackChannelName = channelInfo.name,
                            fallbackChannelUrl = channelUrl
                        )
                    }
            }
        }

    suspend fun loadFavoritesCombinedFeed(channels: List<FavoriteChannel>): Result<List<YtVideoItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (channels.isEmpty()) return@runCatching emptyList()
                ensureInitialized()
                coroutineScope {
                    val lists = channels.take(10).map { ch ->
                        async {
                            loadChannelVideos(ch.channelUrl)
                                .getOrDefault(emptyList())
                                .take(6)
                        }
                    }.awaitAll()

                    // Interleave newest videos from each channel so every favorite channel appears near top
                    val merged = ArrayList<YtVideoItem>()
                    val seen = HashSet<String>()
                    val maxLen = lists.maxOfOrNull { it.size } ?: 0
                    for (idx in 0 until maxLen) {
                        for (chList in lists) {
                            val item = chList.getOrNull(idx) ?: continue
                            if (seen.add(item.url)) merged.add(item)
                        }
                    }
                    merged
                }
            }
        }

    suspend fun getSearchSuggestions(query: String): List<String> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.length < 2) return@withContext emptyList()
            runCatching {
                ensureInitialized()
                ServiceList.YouTube.suggestionExtractor.suggestionList(trimmed).take(6)
            }.getOrDefault(emptyList())
        }

    fun buildTrendingTopicQuery(category: YtCategory, year: Int = Calendar.getInstance().get(Calendar.YEAR)): String {
        val base = category.fallbackQuery.trim()
        val hasYear = Regex("\\b20\\d{2}\\b").containsMatchIn(base)
        return when (category.id) {
            "trending" -> "thịnh hành việt nam mới nhất $year"
            "music" -> "nhạc trẻ việt hot trending $year"
            "science" -> "khoa học khám phá kiến thức mới nhất $year"
            "tech" -> "đánh giá công nghệ ai mới nhất $year"
            "health" -> "y tế sức khỏe bác sĩ khuyên mới nhất $year"
            "education" -> "giáo dục kiến thức kỹ năng hay $year"
            "new_movies" -> "phim mới thuyết minh full $year"
            "xuyen_khong" -> "review phim xuyên không cổ trang mới nhất $year"
            "gaming" -> "gaming liên quân mới nhất $year"
            "news" -> "tin tức thời sự việt nam hôm nay"
            "podcast" -> "podcast tiếng việt mới nhất $year"
            else -> if (hasYear || base.contains("hôm nay", ignoreCase = true)) base else "$base việt nam mới nhất $year"
        }
    }

    /**
     * Fetches fresh vertical short Vietnamese videos for a specific topic (used by the vertical swipe tab).
     */
    suspend fun searchVerticalShortVideos(topicQuery: String): Result<List<YtVideoItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureInitialized()
                val year = Calendar.getInstance().get(Calendar.YEAR)
                val clean = topicQuery.trim()
                val primary = performVideoSearch("#shorts $clean việt nam $year")
                val filtered = primary.filter { item ->
                    !item.isLive && (item.url.contains("/shorts/", ignoreCase = true) || item.durationSeconds in 5L..150L)
                }
                val chosen = if (filtered.size >= 5) {
                    filtered
                } else {
                    val backup = runCatching { performVideoSearch("$clean shorts việt nam") }.getOrDefault(emptyList())
                    (filtered + backup.filter { !it.isLive && (it.url.contains("/shorts/", ignoreCase = true) || it.durationSeconds in 5L..180L) })
                        .distinctBy { it.url }
                        .ifEmpty { primary.filterNot { it.isLive } }
                }
                sortByTrendingFreshness(chosen)
            }
        }

    /**
     * Scores how recently a video was uploaded so fresh trending videos always rise to the top
     * instead of multi-year-old search results.
     */
    fun freshnessScore(uploadDateText: String, isLive: Boolean = false): Int {
        if (isLive) return 100
        val lower = uploadDateText.lowercase()
        if (lower.isBlank()) return 35
        val num = Regex("(\\d+)").find(lower)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        return when {
            lower.contains("phút") || lower.contains("minute") || lower.contains("giây") || lower.contains("second") -> 100
            lower.contains("giờ") || lower.contains("hour") -> 95
            lower.contains("ngày") || lower.contains("day") -> (90 - num.coerceAtMost(7) * 2).coerceAtLeast(74)
            lower.contains("tuần") || lower.contains("week") -> (70 - num.coerceAtMost(4) * 4).coerceAtLeast(52)
            lower.contains("tháng") || lower.contains("month") -> (45 - num.coerceAtMost(11) * 2).coerceAtLeast(22)
            lower.contains("năm") || lower.contains("year") -> (12 - num.coerceAtMost(5) * 2).coerceAtLeast(1)
            else -> 40
        }
    }

    fun sortByTrendingFreshness(items: List<YtVideoItem>): List<YtVideoItem> {
        return items.sortedWith(
            compareByDescending<YtVideoItem> { freshnessScore(it.uploadDateText, it.isLive) }
                .thenByDescending { it.viewCount }
        )
    }

    private fun performVideoSearch(query: String): List<YtVideoItem> {
        if (query.isBlank()) return emptyList()
        val extractor = ServiceList.YouTube.getSearchExtractor(query, listOf("videos"), "")
        extractor.fetchPage()
        return extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .mapNotNull { it.toYtVideoItem() }
    }

    suspend fun extractPlaybackDetails(videoUrl: String): Result<YtPlaybackDetails> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureInitialized()
                val info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
                val isLive = info.streamType == StreamType.LIVE_STREAM ||
                    info.streamType == StreamType.AUDIO_LIVE_STREAM

                val qualities = buildQualityOptions(info, isLive)
                if (qualities.isEmpty()) {
                    throw IllegalStateException("Không tìm thấy luồng phát khả dụng cho video này.")
                }

                // Default index prefers highest smooth quality (up to 1080p); Auto mode refines by network speed
                val defaultIdx = qualities.indexOfFirst { !it.isAudioOnly && it.height in 720..1080 }
                    .takeIf { it >= 0 }
                    ?: qualities.indexOfFirst { !it.isAudioOnly }.takeIf { it >= 0 }
                    ?: 0

                val related = info.relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .mapNotNull { it.toYtVideoItem() }
                    .take(20)

                val descText = info.description?.content
                    ?.replace(Regex("<[^>]*>"), " ")
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
                    .orEmpty()

                YtPlaybackDetails(
                    url = info.url,
                    title = info.name ?: "Video YouTube",
                    channelName = info.uploaderName ?: "",
                    channelUrl = info.uploaderUrl?.takeIf { it.isNotBlank() },
                    channelAvatarUrl = info.uploaderAvatars.bestUrl(),
                    thumbnailUrl = info.thumbnails.bestUrl().orEmpty(),
                    durationSeconds = info.duration,
                    viewCount = info.viewCount,
                    likeCount = info.likeCount,
                    uploadDateText = info.textualUploadDate ?: "",
                    description = descText,
                    isLive = isLive,
                    qualities = qualities,
                    defaultQualityIndex = defaultIdx,
                    relatedVideos = related
                )
            }
        }

    private fun buildQualityOptions(info: StreamInfo, isLive: Boolean): List<YtQualityOption> {
        val result = mutableListOf<YtQualityOption>()
        val hlsUrl = info.hlsUrl

        if (isLive && !hlsUrl.isNullOrBlank()) {
            result.add(
                YtQualityOption(
                    id = "hls_live",
                    label = "Trực tiếp (Tự động)",
                    height = 720,
                    videoUrl = hlsUrl,
                    isHls = true
                )
            )
            return result
        }

        val validAudioStreams = info.audioStreams
            .filter { it.isUrl && it.content.isNotBlank() && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }

        // 1) Highest-fidelity audio for LIVE STREAMING: prefers ORIGINAL 48kHz Opus (itag 251 ~160kbps) or highest bitrate
        val bestHiFiAudio: AudioStream? = validAudioStreams
            .sortedWith(
                compareByDescending<AudioStream> {
                    it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL
                }.thenByDescending {
                    val isOpus = it.codec?.contains("opus", ignoreCase = true) == true ||
                        it.format?.suffix?.equals("webm", ignoreCase = true) == true
                    if (isOpus && it.averageBitrate >= 110) 2 else if (it.averageBitrate >= 120) 1 else 0
                }.thenByDescending { it.averageBitrate }
            )
            .firstOrNull()

        // 2) Best M4A/AAC audio specifically for MediaMuxer offline MP4/M4A downloads
        val bestM4aAudio: AudioStream? = validAudioStreams
            .sortedWith(
                compareByDescending<AudioStream> {
                    it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL
                }.thenByDescending {
                    it.format?.mimeType?.contains("mp4", ignoreCase = true) == true ||
                        it.format?.suffix?.equals("m4a", ignoreCase = true) == true
                }.thenByDescending { it.averageBitrate }
            )
            .firstOrNull()

        val streamAudio = bestHiFiAudio ?: bestM4aAudio
        val muxAudio = bestM4aAudio ?: bestHiFiAudio
        val streamAudioCodecLabel = streamAudio?.let { formatAudioCodecLabel(it) }.orEmpty()

        val seenHeights = HashSet<Int>()

        // 1. Adaptive hardware-friendly HD/SD video (>=480p) + Hi-Fi Opus/AAC audio (prefers H.264 -> HW VP9; avoids software AV1!)
        val adaptiveSorted = if (streamAudio != null) {
            info.videoOnlyStreams
                .filter {
                    it.isUrl && it.content.isNotBlank() &&
                        it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                        it.height in 240..1080
                }
                .sortedWith(
                    compareByDescending<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }
                        .thenByDescending { DeviceCodecHelper.scoreVideoCodec(it.codec) }
                        // Prefer smooth, battery-friendly 30fps over 60fps for same resolution & codec
                        .thenBy { if (it.fps >= 50) 1 else 0 }
                )
        } else {
            emptyList()
        }

        if (streamAudio != null) {
            for (vs in adaptiveSorted) {
                if (vs.height < 480) continue
                val codecScore = DeviceCodecHelper.scoreVideoCodec(vs.codec)
                // Skip software AV1 if any better resolution/stream exists
                if (codecScore < 0 && seenHeights.isNotEmpty()) continue
                if (seenHeights.add(vs.height)) {
                    val fpsSuffix = if (vs.fps >= 50) "60" else ""
                    result.add(
                        YtQualityOption(
                            id = "adaptive_${vs.height}_${vs.fps}",
                            label = "${vs.height}p$fpsSuffix",
                            height = vs.height,
                            videoUrl = vs.content,
                            audioUrl = streamAudio.content,
                            downloadAudioUrl = muxAudio?.content,
                            audioCodecLabel = streamAudioCodecLabel,
                            isHls = false
                        )
                    )
                }
            }
        }

        // 2. Muxed progressive streams (e.g., single-file 360p MP4 — super reliable fallback for seeking & resuming!)
        val muxed = info.videoStreams
            .filter {
                it.isUrl && it.content.isNotBlank() &&
                    it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                    it.height >= 144
            }
            .sortedByDescending { it.height }

        for (vs in muxed) {
            if (seenHeights.add(vs.height)) {
                result.add(
                    YtQualityOption(
                        id = "muxed_${vs.height}",
                        label = "${vs.height}p",
                        height = vs.height,
                        videoUrl = vs.content,
                        audioUrl = null,
                        audioCodecLabel = "AAC",
                        isHls = false
                    )
                )
            }
        }

        // 2b. Any remaining lower adaptive streams (<480p) if not already covered by muxed
        if (streamAudio != null) {
            for (vs in adaptiveSorted) {
                if (vs.height >= 480) continue
                val codecScore = DeviceCodecHelper.scoreVideoCodec(vs.codec)
                if (codecScore < 0 && seenHeights.isNotEmpty()) continue
                if (seenHeights.add(vs.height)) {
                    val fpsSuffix = if (vs.fps >= 50) "60" else ""
                    result.add(
                        YtQualityOption(
                            id = "adaptive_${vs.height}_${vs.fps}",
                            label = "${vs.height}p$fpsSuffix",
                            height = vs.height,
                            videoUrl = vs.content,
                            audioUrl = streamAudio.content,
                            downloadAudioUrl = muxAudio?.content,
                            audioCodecLabel = streamAudioCodecLabel,
                            isHls = false
                        )
                    )
                }
            }
        }

        // 3. Hi-Fi Audio-Only option (streams Opus 48kHz Hi-Fi, downloads M4A for offline listening!)
        if (streamAudio != null) {
            result.add(
                YtQualityOption(
                    id = "audio_only",
                    label = "Chỉ âm thanh Hi-Fi ($streamAudioCodecLabel)",
                    height = 0,
                    videoUrl = streamAudio.content,
                    audioUrl = null,
                    downloadAudioUrl = muxAudio?.content,
                    audioCodecLabel = streamAudioCodecLabel,
                    isHls = false,
                    isAudioOnly = true
                )
            )
        }

        if (result.isEmpty() && !hlsUrl.isNullOrBlank()) {
            result.add(
                YtQualityOption(
                    id = "hls_vod",
                    label = "Tự động (HLS)",
                    height = 720,
                    videoUrl = hlsUrl,
                    isHls = true
                )
            )
        }

        return result.sortedWith(compareBy<YtQualityOption> { it.isAudioOnly }.thenByDescending { it.height })
    }

    private fun formatAudioCodecLabel(stream: AudioStream): String {
        val isOpus = stream.codec?.contains("opus", ignoreCase = true) == true ||
            stream.format?.suffix?.equals("webm", ignoreCase = true) == true
        val codecName = if (isOpus) "Opus 48kHz" else "AAC"
        val kbps = stream.averageBitrate
        return if (kbps > 0) "$codecName ${kbps}kbps" else codecName
    }

    private fun StreamInfoItem.toYtVideoItem(
        fallbackChannelName: String? = null,
        fallbackChannelUrl: String? = null
    ): YtVideoItem? {
        val videoUrl = url?.takeIf { it.isNotBlank() } ?: return null
        val thumb = thumbnails.bestUrl().orEmpty()
        val live = streamType == StreamType.LIVE_STREAM || streamType == StreamType.AUDIO_LIVE_STREAM
        return YtVideoItem(
            url = videoUrl,
            title = name ?: "Video",
            channelName = uploaderName?.takeIf { it.isNotBlank() } ?: fallbackChannelName.orEmpty(),
            channelUrl = uploaderUrl?.takeIf { it.isNotBlank() } ?: fallbackChannelUrl,
            thumbnailUrl = thumb,
            durationSeconds = duration,
            viewCount = viewCount,
            uploadDateText = textualUploadDate ?: "",
            isLive = live
        )
    }

    private fun List<Image>?.bestUrl(): String? {
        if (this.isNullOrEmpty()) return null
        return this.maxByOrNull { it.width * it.height }?.url ?: this.lastOrNull()?.url
    }

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0L) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun formatViews(views: Long): String {
        if (views < 0L) return ""
        return when {
            views >= 1_000_000_000L -> String.format(Locale.US, "%.1f tỷ lượt xem", views / 1_000_000_000.0)
            views >= 1_000_000L -> String.format(Locale.US, "%.1f Tr lượt xem", views / 1_000_000.0)
            views >= 1_000L -> String.format(Locale.US, "%.1f N lượt xem", views / 1_000.0)
            else -> "$views lượt xem"
        }
    }

    fun formatSubscribers(count: Long): String {
        if (count < 0L) return ""
        return when {
            count >= 1_000_000L -> String.format(Locale.US, "%.1f Tr người đăng ký", count / 1_000_000.0)
            count >= 1_000L -> String.format(Locale.US, "%.1f N người đăng ký", count / 1_000.0)
            else -> "$count người đăng ký"
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }
}
