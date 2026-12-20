package com.tubelite.player.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tubelite.player.BuildConfig
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtVideoItem
import com.tubelite.player.download.SmartWifiCacheManager
import com.tubelite.player.ui.components.CompactVideoRow
import com.tubelite.player.ui.ota.TubeOtaUpdateCard
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.ui.theme.TubeEmerald
import com.tubelite.player.youtube.YouTubeExtractorService

@Composable
fun WatchHistoryScreen(
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenPrivateVault: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val history by TubeStorageRepository.watchHistory.collectAsState()
    val bgPlayback by TubeStorageRepository.backgroundPlaybackEnabled.collectAsState()
    val cachedVideos by SmartWifiCacheManager.cachedVideos.collectAsState()
    val cacheBytes = cachedVideos.sumOf { it.fileSizeBytes }

    var secretTapCount by remember { mutableIntStateOf(0) }
    var lastSecretTapMs by remember { mutableLongStateOf(0L) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Lịch sử & Cài đặt",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = TubeEmerald,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            val now = System.currentTimeMillis()
                            if (now - lastSecretTapMs > 2_500L) {
                                secretTapCount = 1
                            } else {
                                secretTapCount++
                            }
                            lastSecretTapMs = now
                            if (secretTapCount >= 5) {
                                secretTapCount = 0
                                onOpenPrivateVault()
                            }
                        }
                    )
                }
                Text(
                    text = "TubeLite v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) · Không cần tài khoản",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (history.isNotEmpty()) {
                TextButton(onClick = { TubeStorageRepository.clearHistory() }) {
                    Text("Xóa hết")
                }
            }
        }

        // Background audio playback toggle card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Headphones,
                    contentDescription = null,
                    tint = if (bgPlayback) TubeEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Phát nhạc nền khi tắt màn hình",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Giữ âm thanh chạy mượt khi khóa máy hoặc mở app khác + nút điều khiển màn hình khóa",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = bgPlayback,
                    onCheckedChange = { TubeStorageRepository.setBackgroundPlaybackEnabled(it) }
                )
            }
        }

        // Quick Smart Wi-Fi Cache storage clear card
        if (cachedVideos.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteSweep,
                        contentDescription = null,
                        tint = TubeCrimson
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Bộ nhớ đệm Wi-Fi (${cachedVideos.size} video)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Đang dùng ${YouTubeExtractorService.formatFileSize(cacheBytes)} · Tự xóa sau 7 ngày",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { SmartWifiCacheManager.clearAllCachedVideos() }) {
                        Text("Dọn cache", color = TubeCrimson)
                    }
                }
            }
        }

        // Self-Updating OTA Card
        TubeOtaUpdateCard()

        if (history.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Chưa có lịch sử xem video.\nMọi video bạn xem đều được lưu vị trí chính xác để thoát app vào lại xem tiếp ngay!",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(history, key = { it.url }) { entry ->
                    val resumeStr = YouTubeExtractorService.formatDuration(entry.lastPositionMs / 1000L)
                    val totalStr = YouTubeExtractorService.formatDuration(entry.durationSeconds)
                    val progressHint = when {
                        entry.lastPositionMs >= 3_000L && totalStr.isNotEmpty() ->
                            "Xem tiếp tại $resumeStr / $totalStr"
                        entry.lastPositionMs >= 3_000L ->
                            "Xem tiếp tại $resumeStr"
                        else -> "Đã xem gần đây"
                    }
                    CompactVideoRow(
                        thumbnailUrl = entry.thumbnailUrl,
                        title = entry.title,
                        subtitle = "${entry.channelName} · $progressHint",
                        badgeText = totalStr,
                        progressFraction = entry.progressFraction,
                        onClick = {
                            onOpenVideo(
                                YtVideoItem(
                                    url = entry.url,
                                    title = entry.title,
                                    channelName = entry.channelName,
                                    channelUrl = entry.channelUrl,
                                    thumbnailUrl = entry.thumbnailUrl,
                                    durationSeconds = entry.durationSeconds,
                                    viewCount = -1L,
                                    uploadDateText = "",
                                    isLive = false
                                )
                            )
                        },
                        trailingContent = {
                            IconButton(
                                onClick = { TubeStorageRepository.removeHistoryItem(entry.url) }
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "Xóa khỏi lịch sử",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}
