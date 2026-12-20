package com.tubelite.player.data

data class YtCategory(
    val id: String,
    val label: String,
    val fallbackQuery: String
)

data class YtVideoItem(
    val url: String,
    val title: String,
    val channelName: String,
    val channelUrl: String? = null,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val viewCount: Long,
    val uploadDateText: String,
    val isLive: Boolean
)

data class YtChannelSearchResult(
    val channelUrl: String,
    val channelName: String,
    val avatarUrl: String?,
    val subscriberText: String
)

data class YtQualityOption(
    val id: String,
    val label: String,
    val height: Int,
    val videoUrl: String,
    val audioUrl: String? = null,
    val downloadAudioUrl: String? = null,
    val audioCodecLabel: String = "",
    val isHls: Boolean = false,
    val isAudioOnly: Boolean = false,
    val isLocalFile: Boolean = false
)

data class YtPlaybackDetails(
    val url: String,
    val title: String,
    val channelName: String,
    val channelUrl: String?,
    val channelAvatarUrl: String?,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val viewCount: Long,
    val likeCount: Long,
    val uploadDateText: String,
    val description: String,
    val isLive: Boolean,
    val qualities: List<YtQualityOption>,
    val defaultQualityIndex: Int,
    val relatedVideos: List<YtVideoItem>
)

data class WatchHistoryEntry(
    val url: String,
    val title: String,
    val channelName: String,
    val channelUrl: String?,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val lastPositionMs: Long,
    val watchedAtMillis: Long
) {
    val progressFraction: Float
        get() {
            if (durationSeconds <= 0L) return 0f
            return (lastPositionMs.toFloat() / (durationSeconds * 1000f)).coerceIn(0f, 1f)
        }
}

data class FavoriteChannel(
    val channelUrl: String,
    val channelName: String,
    val avatarUrl: String?,
    val subscriberText: String,
    val addedAtMillis: Long
)

data class OfflineVideoItem(
    val id: String,
    val videoUrl: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String,
    val filePath: String,
    val qualityLabel: String,
    val isAudioOnly: Boolean,
    val durationSeconds: Long,
    val fileSizeBytes: Long,
    val downloadedAtMillis: Long
)

data class CachedWifiVideoItem(
    val videoId: String,
    val videoUrl: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String,
    val filePath: String,
    val qualityLabel: String,
    val durationSeconds: Long,
    val fileSizeBytes: Long,
    val cachedAtMillis: Long,
    val expiresAtMillis: Long
) {
    fun toOfflineVideoItem(): OfflineVideoItem = OfflineVideoItem(
        id = "cache_$videoId",
        videoUrl = videoUrl,
        title = title,
        channelName = channelName,
        thumbnailUrl = thumbnailUrl,
        filePath = filePath,
        qualityLabel = "$qualityLabel · Cache Wi-Fi",
        isAudioOnly = false,
        durationSeconds = durationSeconds,
        fileSizeBytes = fileSizeBytes,
        downloadedAtMillis = cachedAtMillis
    )
}

data class ActiveDownloadState(
    val videoUrl: String,
    val title: String,
    val qualityLabel: String,
    val progress: Float,
    val statusText: String
)
