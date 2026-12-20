package com.tubelite.player.ui.shorts

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtPlaybackDetails
import com.tubelite.player.data.YtVideoItem
import com.tubelite.player.download.OfflineDownloadManager
import com.tubelite.player.player.ShortsPlayerSurface
import com.tubelite.player.player.TubePlaybackService
import com.tubelite.player.player.shouldKeepScreenAwake
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.ui.theme.TubeEmerald
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private tailrec fun Context.findShortsActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findShortsActivity()
    else -> null
}

@Composable
fun ShortsFeedScreen(
    onOpenFullWatch: (YtVideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findShortsActivity() }
    val scope = rememberCoroutineScope()

    val favorites by TubeStorageRepository.favoriteChannels.collectAsState()
    val audioBoostMb by TubeStorageRepository.audioBoostMb.collectAsState()
    val isPlaying by TubePlaybackService.isPlaying.collectAsState()
    val isBuffering by TubePlaybackService.isBuffering.collectAsState()
    val activePlayer by TubePlaybackService.activePlayer.collectAsState()
    val downloadMsg by OfflineDownloadManager.lastMessage.collectAsState()

    val keepScreenAwake = shouldKeepScreenAwake(
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isFullscreen = false,
        isAudioOnly = false
    )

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

    var shorts by remember { mutableStateOf<List<YtVideoItem>>(emptyList()) }
    var batchIndex by remember { mutableIntStateOf(0) }
    var isLoadingFeed by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var feedError by remember { mutableStateOf<String?>(null) }

    val detailsCache = remember { mutableStateMapOf<String, YtPlaybackDetails>() }
    var extractingUrl by remember { mutableStateOf<String?>(null) }
    var extractError by remember { mutableStateOf<String?>(null) }
    var playbackProgress by remember { mutableFloatStateOf(0f) }
    var showTapFeedbackIcon by remember { mutableStateOf(false) }

    fun loadInitialFeed(resetBatch: Int = 0) {
        scope.launch {
            isLoadingFeed = true
            feedError = null
            val res = YouTubeExtractorService.loadShortsFeed(resetBatch)
            res.onSuccess { list ->
                shorts = list
                batchIndex = resetBatch
                if (list.isEmpty()) feedError = "Không tải được danh sách Shorts."
            }.onFailure { err ->
                feedError = err.message ?: "Lỗi kết nối khi tải Shorts."
            }
            isLoadingFeed = false
        }
    }

    LaunchedEffect(Unit) {
        loadInitialFeed(0)
    }

    DisposableEffect(Unit) {
        onDispose {
            TubePlaybackService.pauseIfShortMode()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        when {
            isLoadingFeed -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(color = Color.White)
                    Text(
                        text = "Đang tải Shorts không quảng cáo...",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                }
            }
            feedError != null && shorts.isEmpty() -> {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = feedError ?: "Lỗi kết nối",
                        color = Color.White.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center
                    )
                    OutlinedButton(onClick = { loadInitialFeed(batchIndex + 1) }) {
                        Text("Thử lại", color = Color.White)
                    }
                }
            }
            else -> {
                val pagerState = rememberPagerState(pageCount = { shorts.size })
                val currentShort = shorts.getOrNull(pagerState.currentPage)

                // Extract and play active Short, pre-extract next Short for instant swiping, and load more near end
                LaunchedEffect(pagerState.currentPage, shorts.size) {
                    val active = shorts.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
                    extractError = null
                    playbackProgress = 0f

                    val cached = detailsCache[active.url]
                    val details = if (cached != null) {
                        cached
                    } else {
                        extractingUrl = active.url
                        val res = YouTubeExtractorService.extractPlaybackDetails(active.url)
                        extractingUrl = null
                        res.getOrElse { err ->
                            extractError = err.message ?: "Không phát được video ngắn này — vuốt tiếp nhé!"
                            null
                        }?.also { detailsCache[active.url] = it }
                    }

                    if (details != null && shorts.getOrNull(pagerState.currentPage)?.url == active.url) {
                        TubePlaybackService.playOnline(
                            context = context,
                            details = details,
                            manualQualityIndex = null,
                            speed = 1.0f,
                            forcePositionMs = 0L,
                            shortLoopMode = true
                        )
                    }

                    // Pre-extract the very next Short silently so next swipe starts immediately!
                    val nextShort = shorts.getOrNull(pagerState.currentPage + 1)
                    if (nextShort != null && !detailsCache.containsKey(nextShort.url)) {
                        scope.launch {
                            YouTubeExtractorService.extractPlaybackDetails(nextShort.url)
                                .onSuccess { detailsCache[nextShort.url] = it }
                        }
                    }

                    // Endless pagination: append next batch when within 3 items of the end
                    if (!isLoadingMore && pagerState.currentPage >= shorts.size - 3) {
                        isLoadingMore = true
                        val nextBatch = batchIndex + 1
                        YouTubeExtractorService.loadShortsFeed(nextBatch).onSuccess { more ->
                            val existingUrls = shorts.map { it.url }.toHashSet()
                            val fresh = more.filter { existingUrls.add(it.url) }
                            if (fresh.isNotEmpty()) {
                                shorts = shorts + fresh
                                batchIndex = nextBatch
                            }
                        }
                        isLoadingMore = false
                    }
                }

                // Poll thin crimson progress bar along bottom edge
                LaunchedEffect(activePlayer, pagerState.currentPage) {
                    while (true) {
                        val p = activePlayer
                        if (p != null && p.duration > 0L) {
                            playbackProgress = (p.currentPosition.toFloat() / p.duration.toFloat()).coerceIn(0f, 1f)
                        }
                        delay(250)
                    }
                }

                // Briefly show Play/Pause center badge on tap
                LaunchedEffect(showTapFeedbackIcon) {
                    if (showTapFeedbackIcon) {
                        delay(650)
                        showTapFeedbackIcon = false
                    }
                }

                VerticalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    val item = shorts[page]
                    val isCurrentPage = page == pagerState.currentPage
                    val details = detailsCache[item.url]
                    val channelUrl = details?.channelUrl ?: item.channelUrl
                    val channelName = details?.channelName?.ifBlank { item.channelName } ?: item.channelName
                    val isFavChannel = channelUrl != null && favorites.any { it.channelUrl == channelUrl }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (isCurrentPage) {
                                    TubePlaybackService.togglePlayPause()
                                    showTapFeedbackIcon = true
                                }
                            }
                    ) {
                        // Crisp vertical thumbnail underneath while loading / on adjacent pages
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(item.thumbnailUrl)
                                .size(720, 1280)
                                .build(),
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )

                        // Active Media3 vertical player surface
                        if (isCurrentPage) {
                            ShortsPlayerSurface(modifier = Modifier.fillMaxSize())
                        }

                        // Subtle top & bottom gradient scrims for crisp readability
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(84.dp)
                                .align(Alignment.TopCenter)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)
                                    )
                                )
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .align(Alignment.BottomCenter)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                                    )
                                )
                        )

                        // Top header badge ("Shorts · Vuốt lên để xem tiếp")
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = TubeCrimson.copy(alpha = 0.9f)
                            ) {
                                Text(
                                    text = "Shorts",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                )
                            }
                            Text(
                                text = "${page + 1}/${shorts.size}",
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 11.sp
                            )
                        }

                        // Center loading or play/pause tap indicator
                        if (isCurrentPage && extractingUrl == item.url) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        } else if (isCurrentPage && showTapFeedbackIcon) {
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.55f),
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(60.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(34.dp)
                                    )
                                }
                            }
                        } else if (isCurrentPage && extractError != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.Black.copy(alpha = 0.75f),
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(horizontal = 24.dp)
                            ) {
                                Text(
                                    text = extractError ?: "",
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        // Right-side vertical YouTube Shorts action rail
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 10.dp, bottom = 26.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            if (channelUrl != null) {
                                ShortRailButton(
                                    icon = if (isFavChannel) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    label = if (isFavChannel) "Đã thích" else "Theo dõi",
                                    tint = if (isFavChannel) TubeCrimson else Color.White,
                                    onClick = {
                                        TubeStorageRepository.toggleFavoriteChannel(
                                            channelUrl = channelUrl,
                                            channelName = channelName,
                                            avatarUrl = details?.channelAvatarUrl
                                        )
                                    }
                                )
                            }

                            val boostText = when {
                                audioBoostMb <= 0 -> "0 dB"
                                audioBoostMb == 450 -> "+4.5dB"
                                else -> "+${audioBoostMb / 100}dB"
                            }
                            ShortRailButton(
                                icon = Icons.AutoMirrored.Filled.VolumeUp,
                                label = boostText,
                                tint = if (audioBoostMb > 0) TubeEmerald else Color.White,
                                onClick = {
                                    val nextBoost = when (audioBoostMb) {
                                        0 -> 450
                                        450 -> 800
                                        800 -> 1200
                                        else -> 0
                                    }
                                    TubePlaybackService.setAudioBoostMb(nextBoost)
                                }
                            )

                            if (details != null) {
                                ShortRailButton(
                                    icon = Icons.Filled.Download,
                                    label = "Tải về",
                                    tint = Color.White,
                                    onClick = {
                                        val bestQ = details.qualities.firstOrNull { !it.isAudioOnly && !it.isHls }
                                        if (bestQ != null) {
                                            OfflineDownloadManager.startDownload(context, details, bestQ)
                                        }
                                    }
                                )
                            }

                            ShortRailButton(
                                icon = Icons.Filled.OpenInFull,
                                label = "Mở rộng",
                                tint = Color.White,
                                onClick = { onOpenFullWatch(item) }
                            )

                            ShortRailButton(
                                icon = Icons.Filled.Refresh,
                                label = "Mới",
                                tint = Color.White,
                                onClick = { loadInitialFeed(batchIndex + 1) }
                            )
                        }

                        // Bottom-left channel + title + views overlay (matching YouTube Shorts layout)
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth(0.78f)
                                .padding(start = 12.dp, bottom = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (downloadMsg != null && isCurrentPage) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = TubeEmerald.copy(alpha = 0.85f)
                                ) {
                                    Text(
                                        text = downloadMsg ?: "",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (!details?.channelAvatarUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = details.channelAvatarUrl,
                                        contentDescription = channelName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(Color.DarkGray)
                                    )
                                }
                                Text(
                                    text = channelName.ifBlank { "Kênh YouTube" },
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (channelUrl != null) {
                                    Surface(
                                        onClick = {
                                            TubeStorageRepository.toggleFavoriteChannel(
                                                channelUrl = channelUrl,
                                                channelName = channelName,
                                                avatarUrl = details?.channelAvatarUrl
                                            )
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (isFavChannel) Color.White.copy(alpha = 0.22f) else Color.White
                                    ) {
                                        Text(
                                            text = if (isFavChannel) "Đã theo dõi" else "Theo dõi",
                                            color = if (isFavChannel) Color.White else Color.Black,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }

                            Text(
                                text = details?.title ?: item.title,
                                color = Color.White,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            val metaLine = listOf(
                                YouTubeExtractorService.formatViews(details?.viewCount ?: item.viewCount),
                                YouTubeExtractorService.formatDuration(details?.durationSeconds ?: item.durationSeconds)
                            ).filter { it.isNotBlank() }.joinToString(" · ")
                            if (metaLine.isNotEmpty()) {
                                Text(
                                    text = metaLine,
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 11.5.sp
                                )
                            }
                        }

                        // Thin crimson progress bar along bottom edge (like YouTube Shorts)
                        if (isCurrentPage) {
                            LinearProgressIndicator(
                                progress = { playbackProgress },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(2.5.dp),
                                color = TubeCrimson,
                                trackColor = Color.White.copy(alpha = 0.25f)
                            )
                        }
                    }
                }

                // Keep reference to currentShort clean for lint
                if (currentShort == null) Spacer(modifier = Modifier.size(0.dp))
            }
        }
    }
}

@Composable
private fun ShortRailButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Surface(
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.45f),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = tint,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        Text(
            text = label,
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
