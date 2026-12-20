package com.tubelite.player.ui.watch

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import com.tubelite.player.data.OfflineVideoItem
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtPlaybackDetails
import com.tubelite.player.data.YtQualityOption
import com.tubelite.player.data.YtVideoItem
import com.tubelite.player.download.OfflineDownloadManager
import com.tubelite.player.player.AudioEqMode
import com.tubelite.player.player.TubePlaybackService
import com.tubelite.player.player.TubePlayerSurface
import com.tubelite.player.player.shouldKeepScreenAwake
import com.tubelite.player.ui.components.CompactVideoRow
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.ui.theme.TubeEmerald
import com.tubelite.player.youtube.YouTubeExtractorService
import java.util.Locale

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun WatchVideoScreen(
    onlineDetails: YtPlaybackDetails?,
    offlineItem: OfflineVideoItem?,
    isLoading: Boolean,
    loadError: String?,
    selectedQualityIndex: Int,
    autoQualityEnabled: Boolean,
    estimatedBandwidthMbps: Double,
    playbackSpeed: Float,
    isFullscreen: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    onSelectAutoQuality: () -> Unit,
    onSelectQuality: (Int, YtQualityOption) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onOpenRelatedVideo: (YtVideoItem) -> Unit,
    onRetry: () -> Unit,
    onMinimize: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }

    val nowPlaying by TubePlaybackService.nowPlaying.collectAsState()
    val isPlaying by TubePlaybackService.isPlaying.collectAsState()
    val isBuffering by TubePlaybackService.isBuffering.collectAsState()
    val playerError by TubePlaybackService.playerError.collectAsState()
    val isPortraitVideo by TubePlaybackService.isPortraitVideo.collectAsState()
    val favorites by TubeStorageRepository.favoriteChannels.collectAsState()
    val bgPlayback by TubeStorageRepository.backgroundPlaybackEnabled.collectAsState()
    val audioBoostMb by TubeStorageRepository.audioBoostMb.collectAsState()
    val audioEqMode by TubeStorageRepository.audioEqMode.collectAsState()
    val activeEqProfile by TubePlaybackService.activeEqProfile.collectAsState()
    val activeAudioCodec by TubePlaybackService.activeAudioCodec.collectAsState()
    val activeDownload by OfflineDownloadManager.activeDownload.collectAsState()
    val downloadMsg by OfflineDownloadManager.lastMessage.collectAsState()

    var showQualityDialog by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showAudioBoostDialog by remember { mutableStateOf(false) }
    var showDownloadDialog by remember { mutableStateOf(false) }
    var descriptionExpanded by remember { mutableStateOf(false) }

    fun applyFullscreenSystemUi(enter: Boolean, portraitVideo: Boolean) {
        val act = activity ?: return
        val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
        if (enter) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val attrs = act.window.attributes
                attrs.layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                act.window.attributes = attrs
            }
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            act.requestedOrientation = if (portraitVideo) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val attrs = act.window.attributes
                attrs.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                act.window.attributes = attrs
            }
            controller.show(WindowInsetsCompat.Type.systemBars())
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    val activeQuality = onlineDetails?.qualities?.getOrNull(selectedQualityIndex)
    val isAudioOnly = activeQuality?.isAudioOnly == true || offlineItem?.isAudioOnly == true
    val keepScreenAwake = shouldKeepScreenAwake(
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isFullscreen = isFullscreen,
        isAudioOnly = isAudioOnly
    )

    // Keep screen awake whenever video is playing (normal mode OR fullscreen), release when paused/audio-only/exited
    DisposableEffect(activity, keepScreenAwake) {
        val win = activity?.window
        if (keepScreenAwake) {
            win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    fun setFullscreen(enter: Boolean) {
        onFullscreenChange(enter)
        applyFullscreenSystemUi(enter, isPortraitVideo)
    }

    // Automatically adjust fullscreen orientation if video dimensions finish decoding after entering fullscreen
    LaunchedEffect(isFullscreen, isPortraitVideo) {
        if (isFullscreen) {
            applyFullscreenSystemUi(enter = true, portraitVideo = isPortraitVideo)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (isFullscreen) setFullscreen(false)
            TubePlaybackService.flushProgressNow()
        }
    }

    BackHandler {
        if (isFullscreen) {
            setFullscreen(false)
        } else {
            onMinimize()
        }
    }

    if (isFullscreen) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            TubePlayerSurface(
                isFullscreen = true,
                onToggleFullscreen = { setFullscreen(it) },
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }

    val title = onlineDetails?.title ?: offlineItem?.title ?: nowPlaying?.title ?: "Đang tải..."
    val channelName = onlineDetails?.channelName ?: offlineItem?.channelName ?: nowPlaying?.channelName ?: ""
    val channelUrl = onlineDetails?.channelUrl ?: nowPlaying?.channelUrl
    val isFavChannel = channelUrl != null && favorites.any { it.channelUrl == channelUrl }

    Column(modifier = modifier.fillMaxSize()) {
        // 16:9 Native Media3 ExoPlayer surface
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            when {
                isLoading -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(color = Color.White)
                        Text(
                            text = "Đang tải luồng video không quảng cáo...",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }
                loadError != null && onlineDetails == null && offlineItem == null -> {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = loadError,
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center
                        )
                        Button(onClick = onRetry) { Text("Thử lại") }
                    }
                }
                else -> {
                    TubePlayerSurface(
                        isFullscreen = false,
                        onToggleFullscreen = { setFullscreen(it) },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        // Compact Player Action Strip (Minimize, Background Audio, Quality, Speed, Download, Fullscreen)
        Surface(
            tonalElevation = 2.dp,
            color = MaterialTheme.colorScheme.surface
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onMinimize) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Thu gọn trình phát"
                    )
                }

                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        AssistChip(
                            onClick = { TubeStorageRepository.setBackgroundPlaybackEnabled(!bgPlayback) },
                            label = { Text(if (bgPlayback) "Nghe nền: BẬT" else "Nghe nền: TẮT") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Headphones,
                                    contentDescription = null,
                                    tint = if (bgPlayback) TubeEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                    if (activeQuality != null) {
                        val chipLabel = if (autoQualityEnabled && !activeQuality.isAudioOnly && !activeQuality.isHls) {
                            "Tự động (${activeQuality.label})"
                        } else {
                            activeQuality.label
                        }
                        item {
                            AssistChip(
                                onClick = { showQualityDialog = true },
                                label = { Text(chipLabel) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.HighQuality,
                                        contentDescription = null,
                                        tint = if (autoQualityEnabled) TubeEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                    item {
                        AssistChip(
                            onClick = { showSpeedDialog = true },
                            label = { Text("${playbackSpeed}x") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Speed,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                    item {
                        val eqLabel = if (audioEqMode == AudioEqMode.AUTO) {
                            "EQ: ${activeEqProfile.shortLabel}"
                        } else {
                            "EQ: ${audioEqMode.shortLabel}"
                        }
                        AssistChip(
                            onClick = { showAudioBoostDialog = true },
                            label = { Text(eqLabel) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = null,
                                    tint = if (audioEqMode != AudioEqMode.FLAT) TubeEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                    if (onlineDetails != null && !onlineDetails.isLive) {
                        item {
                            AssistChip(
                                onClick = { showDownloadDialog = true },
                                label = { Text("Tải Offline") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                }

                IconButton(onClick = { setFullscreen(true) }) {
                    Icon(Icons.Filled.Fullscreen, contentDescription = "Toàn màn hình")
                }
            }
        }

        // Scrollable Info + Active Download + Related Videos
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Active download progress banner
            activeDownload?.let { dl ->
                item {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Đang tải Offline (${dl.qualityLabel}): ${dl.statusText}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            LinearProgressIndicator(
                                progress = { dl.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                            )
                        }
                    }
                }
            }

            if (downloadMsg != null) {
                item {
                    Text(
                        text = downloadMsg ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = TubeEmerald,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (playerError != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = TubeCrimson.copy(alpha = 0.12f)
                        )
                    ) {
                        Text(
                            text = "Lỗi phát: $playerError — bạn hãy thử chọn chất lượng khác (vd 360p/720p).",
                            style = MaterialTheme.typography.bodySmall,
                            color = TubeCrimson,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }

            // Title & Channel & Follow button
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    val metaLine = if (onlineDetails != null) {
                        listOf(
                            YouTubeExtractorService.formatViews(onlineDetails.viewCount),
                            onlineDetails.uploadDateText
                        ).filter { it.isNotBlank() }.joinToString(" · ")
                    } else if (offlineItem != null) {
                        "Đang phát Offline · ${offlineItem.qualityLabel} · ${YouTubeExtractorService.formatFileSize(offlineItem.fileSizeBytes)}"
                    } else ""

                    if (metaLine.isNotEmpty()) {
                        Text(
                            text = metaLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (!onlineDetails?.channelAvatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = onlineDetails.channelAvatarUrl,
                                    contentDescription = channelName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                )
                            }
                            Text(
                                text = channelName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (channelUrl != null) {
                            if (isFavChannel) {
                                OutlinedButton(
                                    onClick = { TubeStorageRepository.removeFavoriteChannel(channelUrl) }
                                ) {
                                    Icon(
                                        Icons.Filled.Favorite,
                                        contentDescription = null,
                                        tint = TubeCrimson,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Đã theo dõi")
                                }
                            } else {
                                Button(
                                    onClick = {
                                        TubeStorageRepository.toggleFavoriteChannel(
                                            channelUrl = channelUrl,
                                            channelName = channelName,
                                            avatarUrl = onlineDetails?.channelAvatarUrl
                                        )
                                    }
                                ) {
                                    Icon(
                                        Icons.Filled.FavoriteBorder,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Theo dõi")
                                }
                            }
                        }
                    }

                    if (!onlineDetails?.description.isNullOrBlank()) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { descriptionExpanded = !descriptionExpanded },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            )
                        ) {
                            Text(
                                text = onlineDetails.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (descriptionExpanded) 24 else 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }

            if (onlineDetails != null && onlineDetails.relatedVideos.isNotEmpty()) {
                item {
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Video đề xuất",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                items(onlineDetails.relatedVideos, key = { it.url }) { rel ->
                    CompactVideoRow(
                        thumbnailUrl = rel.thumbnailUrl,
                        title = rel.title,
                        subtitle = listOf(
                            rel.channelName,
                            YouTubeExtractorService.formatViews(rel.viewCount)
                        ).filter { it.isNotBlank() }.joinToString(" · "),
                        badgeText = if (rel.isLive) "LIVE" else YouTubeExtractorService.formatDuration(rel.durationSeconds),
                        isLive = rel.isLive,
                        progressFraction = TubeStorageRepository.getProgressFraction(rel.url),
                        onClick = { onOpenRelatedVideo(rel) }
                    )
                }
            }
        }
    }

    if (showQualityDialog && onlineDetails != null) {
        val hasVideoStreams = onlineDetails.qualities.any { !it.isAudioOnly && !it.isHls }
        AlertDialog(
            onDismissRequest = { showQualityDialog = false },
            title = { Text("Chọn chất lượng phát") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (hasVideoStreams) {
                        val speedHint = if (estimatedBandwidthMbps > 0.1) {
                            String.format(Locale.US, " · Mạng ~%.1f Mbps", estimatedBandwidthMbps)
                        } else ""
                        val autoSubtitle = if (autoQualityEnabled && activeQuality != null) {
                            "Đang phát ${activeQuality.label}$speedHint"
                        } else {
                            "Ưu tiên độ phân giải cao theo tốc độ mạng$speedHint"
                        }
                        Surface(
                            onClick = {
                                onSelectAutoQuality()
                                showQualityDialog = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (autoQualityEnabled) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Text(
                                    text = if (autoQualityEnabled) "Tự động · Ưu tiên nét cao (Đang bật)" else "Tự động · Ưu tiên nét cao",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (autoQualityEnabled) FontWeight.Bold else FontWeight.SemiBold
                                )
                                Text(
                                    text = autoSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    }

                    onlineDetails.qualities.forEachIndexed { idx, q ->
                        val isCurrentStream = idx == selectedQualityIndex
                        val isManualSelected = !autoQualityEnabled && isCurrentStream
                        val suffix = when {
                            isManualSelected -> " (Đang chọn)"
                            autoQualityEnabled && isCurrentStream -> " (Tự động)"
                            else -> ""
                        }
                        Surface(
                            onClick = {
                                onSelectQuality(idx, q)
                                showQualityDialog = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isManualSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${q.label}$suffix",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isManualSelected || (autoQualityEnabled && isCurrentStream)) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQualityDialog = false }) { Text("Đóng") }
            }
        )
    }

    if (showSpeedDialog) {
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            title = { Text("Tốc độ phát") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    speeds.forEach { sp ->
                        val selected = sp == playbackSpeed
                        Surface(
                            onClick = {
                                onSelectSpeed(sp)
                                showSpeedDialog = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (sp == 1.0f) "1.0x (Chuẩn)" else "${sp}x",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSpeedDialog = false }) { Text("Đóng") }
            }
        )
    }

    if (showAudioBoostDialog) {
        val boostOptions = listOf(
            0 to "0 dB",
            450 to "+4.5 dB",
            800 to "+8 dB",
            1200 to "+12 dB"
        )
        AlertDialog(
            onDismissRequest = { showAudioBoostDialog = false },
            title = { Text("Âm thanh Hi-Fi & EQ thông minh") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = TubeEmerald.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Giải mã: $activeAudioCodec",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = TubeEmerald
                            )
                            Text(
                                text = if (audioEqMode == AudioEqMode.AUTO) {
                                    "Tự nhận diện đang áp dụng: ${activeEqProfile.displayName}"
                                } else {
                                    "Đang chọn thủ công: ${audioEqMode.displayName}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Text(
                        text = "Tăng cường âm lượng (Loudness):",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        boostOptions.forEach { (gainMb, label) ->
                            val selected = audioBoostMb == gainMb
                            Surface(
                                onClick = { TubePlaybackService.setAudioBoostMb(gainMb) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider()

                    Text(
                        text = "Cấu hình EQ & BassBoost:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(AudioEqMode.entries, key = { it.id }) { mode ->
                            val selected = audioEqMode == mode
                            Surface(
                                onClick = { TubePlaybackService.setAudioEqMode(mode) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                    Text(
                                        text = if (selected) "${mode.displayName} ✓" else mode.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    Text(
                                        text = mode.description,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAudioBoostDialog = false }) { Text("Đóng") }
            }
        )
    }

    if (showDownloadDialog && onlineDetails != null) {
        val downloadable = onlineDetails.qualities.filterNot { it.isHls }
        AlertDialog(
            onDismissRequest = { showDownloadDialog = false },
            title = { Text("Tải xuống xem Offline") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Chọn định dạng lưu vào điện thoại:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    downloadable.forEach { q ->
                        Surface(
                            onClick = {
                                OfflineDownloadManager.startDownload(context, onlineDetails, q)
                                showDownloadDialog = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (q.isAudioOnly) "🎵 ${q.label} (M4A)" else "🎬 Video ${q.label} (MP4)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDownloadDialog = false }) { Text("Hủy") }
            }
        )
    }
}
