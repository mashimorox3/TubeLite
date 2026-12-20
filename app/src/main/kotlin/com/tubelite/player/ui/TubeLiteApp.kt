package com.tubelite.player.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tubelite.player.data.OfflineVideoItem
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtPlaybackDetails
import com.tubelite.player.data.YtQualityOption
import com.tubelite.player.data.YtVideoItem
import com.tubelite.player.download.SmartWifiCacheManager
import com.tubelite.player.ota.OtaUpdateManager
import com.tubelite.player.player.TubePlaybackService
import com.tubelite.player.ui.channels.FavoriteChannelsScreen
import com.tubelite.player.ui.components.MiniPlayerBar
import com.tubelite.player.ui.history.WatchHistoryScreen
import com.tubelite.player.ui.home.HomeFeedScreen
import com.tubelite.player.ui.offline.OfflineDownloadsScreen
import com.tubelite.player.ui.shorts.ShortsFeedScreen
import com.tubelite.player.ui.vault.PrivateVaultScreen
import com.tubelite.player.ui.watch.WatchVideoScreen
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.launch

private data class TubeNavTab(
    val label: String,
    val icon: ImageVector
)

@Composable
fun TubeLiteApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val tabs = listOf(
        TubeNavTab("Khám phá", Icons.Filled.Explore),
        TubeNavTab("Shorts", Icons.Filled.SmartDisplay),
        TubeNavTab("Kênh", Icons.Filled.Favorite),
        TubeNavTab("Offline", Icons.Filled.DownloadDone),
        TubeNavTab("Lịch sử", Icons.Filled.History)
    )

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var homeBarsVisible by remember { mutableStateOf(true) }

    // Shared Watch screen state (persists seamlessly when minimized to MiniPlayer!)
    var isWatchScreenOpen by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var isPrivateVaultOpen by remember { mutableStateOf(false) }
    var currentVideoUrl by remember { mutableStateOf<String?>(null) }
    var onlineDetails by remember { mutableStateOf<YtPlaybackDetails?>(null) }
    var offlineItem by remember { mutableStateOf<OfflineVideoItem?>(null) }
    var isLoadingWatch by remember { mutableStateOf(false) }
    var watchError by remember { mutableStateOf<String?>(null) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }

    val nowPlaying by TubePlaybackService.nowPlaying.collectAsState()
    val isPlaying by TubePlaybackService.isPlaying.collectAsState()
    val activeQualityIndex by TubePlaybackService.activeQualityIndex.collectAsState()
    val estimatedBandwidthMbps by TubePlaybackService.estimatedBandwidthMbps.collectAsState()
    val autoQualityEnabled by TubeStorageRepository.autoQualityEnabled.collectAsState()

    // Request notification permission once on Android 13+ for lockscreen media controls
    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* optional */ }

    LaunchedEffect(Unit) {
        SmartWifiCacheManager.init(context)
        TubePlaybackService.ensureSessionConnected(context)
        OtaUpdateManager.autoCheckIfDue(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Save watch progress & cut video decoding when backgrounded; auto-hide & wipe private mode on lock!
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (isPrivateVaultOpen) {
                        isPrivateVaultOpen = false
                    }
                    TubePlaybackService.onAppBackgrounded()
                }
                Lifecycle.Event.ON_START -> TubePlaybackService.onAppForegrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openPrivateVault() {
        TubePlaybackService.pauseIfShortMode()
        TubePlaybackService.activePlayer.value?.pause()
        isWatchScreenOpen = false
        isFullscreen = false
        isPrivateVaultOpen = true
    }

    fun openOfflineVideo(item: OfflineVideoItem) {
        isWatchScreenOpen = true
        currentVideoUrl = item.videoUrl
        onlineDetails = null
        offlineItem = item
        isLoadingWatch = false
        watchError = null
        TubePlaybackService.clearError()
        TubePlaybackService.playOffline(context, item, speed = playbackSpeed)
    }

    fun openOnlineVideo(video: YtVideoItem) {
        isWatchScreenOpen = true
        currentVideoUrl = video.url
        offlineItem = null
        watchError = null
        TubePlaybackService.clearError()

        // If this exact video is already playing in background, just reopen the watch screen instantly!
        if (onlineDetails?.url == video.url && nowPlaying?.videoUrl == video.url) {
            return
        }

        // If this video is already cached via Smart Wi-Fi Cache (within 7 days), play locally at 0 KB mobile data!
        val cachedWifi = SmartWifiCacheManager.findValidCache(video.url)
        if (cachedWifi != null) {
            openOfflineVideo(cachedWifi.toOfflineVideoItem())
            return
        }

        onlineDetails = null
        isLoadingWatch = true

        scope.launch {
            val res = YouTubeExtractorService.extractPlaybackDetails(video.url)
            res.onSuccess { details ->
                onlineDetails = details
                TubePlaybackService.playOnline(
                    context = context,
                    details = details,
                    manualQualityIndex = null,
                    speed = playbackSpeed
                )
            }.onFailure { err ->
                watchError = err.message ?: "Không thể tải luồng phát cho video này."
            }
            isLoadingWatch = false
        }
    }

    val showBottomBar = !isPrivateVaultOpen && !isWatchScreenOpen && !isFullscreen && (selectedTab != 0 || homeBarsVisible)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            Column {
                // Show persistent swipe-to-dismiss Mini-Player when playing in background (hidden on Shorts/Private mode)
                val activeMeta = nowPlaying
                if (!isPrivateVaultOpen && !isWatchScreenOpen && !isFullscreen && selectedTab != 1 && activeMeta != null) {
                    key(activeMeta.videoUrl) {
                        MiniPlayerBar(
                            meta = activeMeta,
                            isPlaying = isPlaying,
                            onTogglePlayPause = { TubePlaybackService.togglePlayPause() },
                            onOpenWatch = { isWatchScreenOpen = true },
                            onDismiss = {
                                TubePlaybackService.stopAndClear()
                                onlineDetails = null
                                offlineItem = null
                                currentVideoUrl = null
                            }
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showBottomBar,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    // Compact 48dp bottom bar (much slimmer than Material3's default 80dp NavigationBar)
                    Surface(
                        tonalElevation = 3.dp,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .height(48.dp)
                                    .padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                tabs.forEachIndexed { index, tab ->
                                    val isSelected = selectedTab == index
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                if (selectedTab == 1 && index != 1) {
                                                    TubePlaybackService.pauseIfShortMode()
                                                }
                                                selectedTab = index
                                                if (index != 0) homeBarsVisible = true
                                            }
                                            .padding(vertical = 3.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(1.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(42.dp)
                                                .height(22.dp)
                                                .clip(RoundedCornerShape(11.dp))
                                                .background(
                                                    if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                                                    else Color.Transparent
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = tab.icon,
                                                contentDescription = tab.label,
                                                tint = if (isSelected) {
                                                    MaterialTheme.colorScheme.onSecondaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        Text(
                                            text = tab.label,
                                            fontSize = 10.sp,
                                            lineHeight = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        val contentModifier = if (isFullscreen) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
        }

        if (isPrivateVaultOpen) {
            PrivateVaultScreen(
                onExitAndWipe = { isPrivateVaultOpen = false },
                modifier = contentModifier
            )
        } else if (isWatchScreenOpen) {
            WatchVideoScreen(
                onlineDetails = onlineDetails,
                offlineItem = offlineItem,
                isLoading = isLoadingWatch,
                loadError = watchError,
                selectedQualityIndex = activeQualityIndex,
                autoQualityEnabled = autoQualityEnabled,
                estimatedBandwidthMbps = estimatedBandwidthMbps,
                playbackSpeed = playbackSpeed,
                isFullscreen = isFullscreen,
                onFullscreenChange = { isFullscreen = it },
                onSelectAutoQuality = {
                    onlineDetails?.let { d ->
                        TubePlaybackService.enableAutoQualityAndRefresh(
                            context = context,
                            details = d,
                            speed = playbackSpeed
                        )
                    }
                },
                onSelectQuality = { idx, _: YtQualityOption ->
                    onlineDetails?.let { d ->
                        TubePlaybackService.selectManualQuality(
                            context = context,
                            details = d,
                            qualityIndex = idx,
                            speed = playbackSpeed
                        )
                    }
                },
                onSelectSpeed = { sp ->
                    playbackSpeed = sp
                    TubePlaybackService.setPlaybackSpeed(sp)
                },
                onOpenRelatedVideo = { openOnlineVideo(it) },
                onRetry = {
                    val url = currentVideoUrl ?: return@WatchVideoScreen
                    openOnlineVideo(YtVideoItem(url, "", "", null, "", 0, 0, "", false))
                },
                onMinimize = {
                    isWatchScreenOpen = false
                    isFullscreen = false
                },
                modifier = contentModifier
            )
        } else {
            when (selectedTab) {
                0 -> HomeFeedScreen(
                    barsVisible = homeBarsVisible,
                    onBarsVisibleChange = { homeBarsVisible = it },
                    onOpenVideo = { openOnlineVideo(it) },
                    onOpenSettingsTab = { selectedTab = 4 },
                    onOpenPrivateVault = { openPrivateVault() },
                    modifier = contentModifier
                )
                1 -> ShortsFeedScreen(
                    onOpenFullWatch = {
                        TubePlaybackService.pauseIfShortMode()
                        openOnlineVideo(it)
                    },
                    modifier = contentModifier
                )
                2 -> FavoriteChannelsScreen(
                    onOpenVideo = { openOnlineVideo(it) },
                    modifier = contentModifier
                )
                3 -> OfflineDownloadsScreen(
                    onPlayOffline = { openOfflineVideo(it) },
                    modifier = contentModifier
                )
                4 -> WatchHistoryScreen(
                    onOpenVideo = { openOnlineVideo(it) },
                    onOpenPrivateVault = { openPrivateVault() },
                    modifier = contentModifier
                )
            }
        }
    }
}
