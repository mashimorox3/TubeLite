package com.tubelite.player.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tubelite.player.BuildConfig
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtVideoItem
import com.tubelite.player.ui.components.CompactVideoRow
import com.tubelite.player.ui.theme.TubeEmerald
import com.tubelite.player.youtube.YouTubeExtractorService

/**
 * Clean, uncluttered Watch History screen dedicated strictly to watched video statistics and
 * instant resume — all app settings are grouped inside the dedicated Settings screen.
 */
@Composable
fun WatchHistoryScreen(
    onOpenVideo: (YtVideoItem) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val history by TubeStorageRepository.watchHistory.collectAsState()
    val totalWatchedMin = history.sumOf { (it.lastPositionMs / 60_000L).coerceAtLeast(0L) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Compact header with History stats + Settings button (zero frozen cards blocking the list!)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Lịch sử xem",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = TubeEmerald
                    )
                }
                Text(
                    text = "${history.size} video đã xem · Tổng ~${totalWatchedMin} phút · Tự nhớ vị trí tua",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (history.isNotEmpty()) {
                    TextButton(onClick = { TubeStorageRepository.clearHistory() }) {
                        Text("Xóa hết")
                    }
                }
                Surface(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = "Cài đặt",
                            tint = TubeEmerald,
                            modifier = Modifier.size(17.dp)
                        )
                        Text(
                            text = "Cài đặt",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        HorizontalDivider()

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
                contentPadding = PaddingValues(bottom = 12.dp),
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
