package com.tubelite.player.ui.offline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tubelite.player.data.OfflineVideoItem
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.download.OfflineDownloadManager
import com.tubelite.player.download.SmartWifiCacheManager
import com.tubelite.player.ui.components.CompactVideoRow
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.ui.theme.TubeEmerald
import com.tubelite.player.youtube.YouTubeExtractorService

@Composable
fun OfflineDownloadsScreen(
    onPlayOffline: (OfflineVideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val offlineVideos by TubeStorageRepository.offlineVideos.collectAsState()
    val cachedVideos by SmartWifiCacheManager.cachedVideos.collectAsState()
    val smartWifiCacheEnabled by SmartWifiCacheManager.smartWifiCacheEnabled.collectAsState()
    val isWifi by SmartWifiCacheManager.isUnmeteredWifi.collectAsState()
    val activeCaching by SmartWifiCacheManager.activeCaching.collectAsState()
    val activeDownload by OfflineDownloadManager.activeDownload.collectAsState()
    val lastMessage by OfflineDownloadManager.lastMessage.collectAsState()

    var selectedSection by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        SmartWifiCacheManager.purgeExpiredNow()
    }

    val manualBytes = offlineVideos.sumOf { it.fileSizeBytes }
    val cacheBytes = cachedVideos.sumOf { it.fileSizeBytes }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column {
            Text(
                text = "Offline & Cache Thông minh",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Đã tải: ${YouTubeExtractorService.formatFileSize(manualBytes)} · Cache Wi-Fi: ${YouTubeExtractorService.formatFileSize(cacheBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Smart Network & 7-Day Wi-Fi Cache Control Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Live Network Mode Pill
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isWifi) TubeEmerald.copy(alpha = 0.14f) else Color(0xFFFFA000).copy(alpha = 0.15f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (isWifi) Icons.Filled.Wifi else Icons.Filled.SignalCellularAlt,
                            contentDescription = null,
                            tint = if (isWifi) TubeEmerald else Color(0xFFFFB300),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (isWifi) {
                                "Đang dùng Wi-Fi · Tải tối đa & tự lưu 7 ngày xem offline"
                            } else {
                                "Mạng di động · Tiết kiệm 4G/5G (chỉ đệm ngắn, không tải trước cả video)"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = if (isWifi) TubeEmerald else Color(0xFFFFB300)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tự động lưu video đã xem qua Wi-Fi",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Lưu tối đa 7 ngày để xem lại offline hoặc 0 KB 4G, tự động xóa khi hết hạn",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = smartWifiCacheEnabled,
                        onCheckedChange = { SmartWifiCacheManager.setSmartWifiCacheEnabled(it) }
                    )
                }

                if (cachedVideos.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { SmartWifiCacheManager.clearAllCachedVideos() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = null,
                            tint = TubeCrimson,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Xóa tất cả Cache Wi-Fi (${cachedVideos.size} video · ${YouTubeExtractorService.formatFileSize(cacheBytes)})",
                            color = TubeCrimson
                        )
                    }
                }
            }
        }

        // Active manual download progress card (multi-threaded max speed!)
        activeDownload?.let { dl ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = dl.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${dl.qualityLabel} · ${dl.statusText}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        IconButton(onClick = { OfflineDownloadManager.cancelActiveDownload() }) {
                            Icon(Icons.Filled.Close, contentDescription = "Hủy tải")
                        }
                    }
                    LinearProgressIndicator(
                        progress = { dl.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                    )
                }
            }
        }

        // Active background Wi-Fi cache progress card
        activeCaching?.let { cacheDl ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = TubeEmerald.copy(alpha = 0.14f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = cacheDl.title,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = cacheDl.statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = TubeEmerald
                            )
                        }
                        IconButton(onClick = { SmartWifiCacheManager.cancelActiveCaching() }) {
                            Icon(Icons.Filled.Close, contentDescription = "Dừng lưu cache")
                        }
                    }
                    LinearProgressIndicator(
                        progress = { cacheDl.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp),
                        color = TubeEmerald
                    )
                }
            }
        }

        lastMessage?.let { msg ->
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { OfflineDownloadManager.clearMessage() }) {
                        Icon(Icons.Filled.Close, contentDescription = "Đóng")
                    }
                }
            }
        }

        // Sub-tabs: Manual Offline Downloads vs 7-Day Wi-Fi Cache
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedSection == 0,
                onClick = { selectedSection = 0 },
                label = { Text("Đã tải (${offlineVideos.size})") }
            )
            FilterChip(
                selected = selectedSection == 1,
                onClick = { selectedSection = 1 },
                label = { Text("Cache Wi-Fi 7 ngày (${cachedVideos.size})") }
            )
        }

        if (selectedSection == 0) {
            if (offlineVideos.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Chưa có video nào được tải thủ công.\nMở video bất kỳ rồi bấm \"Tải Offline\" để tải tốc độ tối đa đa luồng.",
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
                    items(offlineVideos, key = { it.id }) { item ->
                        CompactVideoRow(
                            thumbnailUrl = item.thumbnailUrl,
                            title = item.title,
                            subtitle = "${item.channelName} · ${item.qualityLabel} · ${YouTubeExtractorService.formatFileSize(item.fileSizeBytes)}",
                            badgeText = if (item.isAudioOnly) "M4A" else YouTubeExtractorService.formatDuration(item.durationSeconds),
                            isAudioOnly = item.isAudioOnly,
                            progressFraction = TubeStorageRepository.getProgressFraction(item.videoUrl),
                            onClick = { onPlayOffline(item) },
                            trailingContent = {
                                IconButton(
                                    onClick = { TubeStorageRepository.deleteOfflineVideo(item.id) }
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Delete,
                                        contentDescription = "Xóa tệp offline",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        )
                        HorizontalDivider()
                    }
                }
            }
        } else {
            if (cachedVideos.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Chưa có video nào trong Cache Wi-Fi.\nKhi bạn xem video bằng Wi-Fi, TubeLite sẽ tự lưu lại tại đây trong 7 ngày để xem offline không tốn 4G.",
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
                    items(cachedVideos, key = { it.videoId }) { item ->
                        val daysLeft = SmartWifiCacheManager.remainingDays(item.expiresAtMillis)
                        CompactVideoRow(
                            thumbnailUrl = item.thumbnailUrl,
                            title = item.title,
                            subtitle = "${item.channelName} · ${item.qualityLabel} · ${YouTubeExtractorService.formatFileSize(item.fileSizeBytes)} · Còn $daysLeft ngày",
                            badgeText = YouTubeExtractorService.formatDuration(item.durationSeconds),
                            progressFraction = TubeStorageRepository.getProgressFraction(item.videoUrl),
                            onClick = { onPlayOffline(item.toOfflineVideoItem()) },
                            trailingContent = {
                                IconButton(
                                    onClick = { SmartWifiCacheManager.deleteCachedVideo(item.videoId) }
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Delete,
                                        contentDescription = "Xóa khỏi cache",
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
}
