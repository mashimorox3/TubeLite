package com.tubelite.player.ui.tiktok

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tubelite.player.account.AccountSessionManager
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtPlaybackDetails
import com.tubelite.player.data.YtQualityOption
import com.tubelite.player.download.OfflineDownloadManager
import com.tubelite.player.player.ShortsPlayerSurface
import com.tubelite.player.player.TubePlaybackService
import com.tubelite.player.player.shouldKeepScreenAwake
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.ui.theme.TubeEmerald
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private tailrec fun Context.findTikTokActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findTikTokActivity()
    else -> null
}

/**
 * Full-screen ad-free vertical TikTok swipe feed powered by TubePlaybackService
 * (with 32-bit Float Hi-Fi audio, auto genre EQ, watermark-free MP4 download, and smart keep-screen-on).
 */
@Composable
fun TikTokFeedScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findTikTokActivity() }
    val scope = rememberCoroutineScope()

    val isPlaying by TubePlaybackService.isPlaying.collectAsState()
    val isBuffering by TubePlaybackService.isBuffering.collectAsState()
    val activePlayer by TubePlaybackService.activePlayer.collectAsState()
    val audioBoostMb by TubeStorageRepository.audioBoostMb.collectAsState()
    val linkedTikTokUser by AccountSessionManager.tikTokUsername.collectAsState()
    val downloadMsg by OfflineDownloadManager.lastMessage.collectAsState()

    var selectedCategory by remember { mutableStateOf(TikTokExtractor.categories.first()) }
    var viewingMyProfile by remember { mutableStateOf(false) }
    var activeSearchTerm by remember { mutableStateOf<String?>(null) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var draftSearch by remember { mutableStateOf("") }

    var videos by remember { mutableStateOf<List<TikTokVideoItem>>(emptyList()) }
    var nextCursor by remember { mutableLongStateOf(0L) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var playbackProgress by remember { mutableFloatStateOf(0f) }
    var showTapFeedback by remember { mutableStateOf(false) }

    val keepAwake = shouldKeepScreenAwake(
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isFullscreen = false,
        isAudioOnly = false
    )

    DisposableEffect(activity, keepAwake) {
        val win = activity?.window
        if (keepAwake) {
            win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            TubePlaybackService.pauseIfShortMode()
        }
    }

    fun loadFeed(append: Boolean) {
        scope.launch {
            if (append) isLoadingMore = true else {
                isLoading = true
                errorMsg = null
            }
            val term = activeSearchTerm
            val cursorToUse = if (append) nextCursor else 0L
            val res = when {
                !term.isNullOrBlank() -> TikTokExtractor.searchVideos(term, cursorToUse)
                viewingMyProfile && linkedTikTokUser.isNotBlank() ->
                    TikTokExtractor.loadUserPosts(linkedTikTokUser, cursorToUse)
                else -> TikTokExtractor.loadCategoryFeed(selectedCategory, cursorToUse)
            }
            res.onSuccess { page ->
                nextCursor = page.nextCursor
                if (append) {
                    val existing = videos.map { it.id }.toHashSet()
                    val fresh = page.items.filter { existing.add(it.id) }
                    videos = videos + fresh
                } else {
                    videos = page.items
                    if (page.items.isEmpty()) errorMsg = "Không tải được danh sách TikTok."
                }
            }.onFailure { err ->
                if (!append) errorMsg = err.message ?: "Lỗi kết nối máy chủ TikTok."
            }
            isLoading = false
            isLoadingMore = false
        }
    }

    LaunchedEffect(selectedCategory, activeSearchTerm, viewingMyProfile, linkedTikTokUser) {
        loadFeed(append = false)
    }

    fun playTikTokItem(item: TikTokVideoItem) {
        val q = YtQualityOption(
            id = "tiktok_${item.id}",
            label = if (!item.hdVideoUrl.isNullOrBlank()) "HD" else "Chuẩn",
            height = if (!item.hdVideoUrl.isNullOrBlank()) 1080 else 720,
            videoUrl = item.bestPlayUrl,
            audioUrl = null,
            audioCodecLabel = "TikTok Audio",
            isHls = false
        )
        val details = YtPlaybackDetails(
            url = "https://www.tiktok.com/@${item.authorUniqueId}/video/${item.id}",
            title = item.title.ifBlank { "TikTok @${item.authorUniqueId}" },
            channelName = item.authorNickname.ifBlank { "@${item.authorUniqueId}" },
            channelUrl = null,
            channelAvatarUrl = item.authorAvatarUrl,
            thumbnailUrl = item.coverUrl,
            durationSeconds = item.durationSeconds,
            viewCount = item.playCount,
            likeCount = item.likeCount,
            uploadDateText = "",
            description = item.title,
            isLive = false,
            qualities = listOf(q),
            defaultQualityIndex = 0,
            relatedVideos = emptyList()
        )
        TubePlaybackService.playOnline(
            context = context,
            details = details,
            manualQualityIndex = 0,
            speed = 1.0f,
            forcePositionMs = 0L,
            shortLoopMode = true
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        when {
            isLoading -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(color = Color.White)
                    Text(
                        text = "Đang tải TikTok không quảng cáo...",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                }
            }
            errorMsg != null && videos.isEmpty() -> {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = errorMsg ?: "Lỗi kết nối",
                        color = Color.White.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center
                    )
                    OutlinedButton(onClick = { loadFeed(append = false) }) {
                        Text("Thử lại", color = Color.White)
                    }
                }
            }
            else -> {
                val pagerState = rememberPagerState(pageCount = { videos.size })

                LaunchedEffect(pagerState.currentPage, videos.size) {
                    val active = videos.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
                    playbackProgress = 0f
                    playTikTokItem(active)

                    if (!isLoadingMore && pagerState.currentPage >= videos.size - 3) {
                        loadFeed(append = true)
                    }
                }

                LaunchedEffect(activePlayer, pagerState.currentPage) {
                    while (true) {
                        val p = activePlayer
                        if (p != null && p.duration > 0L) {
                            playbackProgress = (p.currentPosition.toFloat() / p.duration.toFloat()).coerceIn(0f, 1f)
                        }
                        delay(250)
                    }
                }

                LaunchedEffect(showTapFeedback) {
                    if (showTapFeedback) {
                        delay(600)
                        showTapFeedback = false
                    }
                }

                VerticalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    val item = videos[page]
                    val isCurrentPage = page == pagerState.currentPage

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
                                    showTapFeedback = true
                                }
                            }
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(item.coverUrl)
                                .size(720, 1280)
                                .build(),
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )

                        if (isCurrentPage) {
                            ShortsPlayerSurface(modifier = Modifier.fillMaxSize())
                        }

                        // Subtle top & bottom dark scrims
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(96.dp)
                                .align(Alignment.TopCenter)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)
                                    )
                                )
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(210.dp)
                                .align(Alignment.BottomCenter)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                                    )
                                )
                        )

                        if (isCurrentPage && showTapFeedback) {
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
                        }

                        // Right-side TikTok action rail
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 10.dp, bottom = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(13.dp)
                        ) {
                            TikTokRailButton(
                                icon = Icons.Filled.Favorite,
                                label = TikTokExtractor.formatCompactCount(item.likeCount),
                                tint = TubeCrimson,
                                onClick = {}
                            )
                            TikTokRailButton(
                                icon = Icons.AutoMirrored.Filled.Comment,
                                label = TikTokExtractor.formatCompactCount(item.commentCount),
                                tint = Color.White,
                                onClick = {}
                            )
                            val boostText = when {
                                audioBoostMb <= 0 -> "0 dB"
                                audioBoostMb == 450 -> "+4.5dB"
                                else -> "+${audioBoostMb / 100}dB"
                            }
                            TikTokRailButton(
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
                            TikTokRailButton(
                                icon = Icons.Filled.Download,
                                label = "Tải MP4",
                                tint = Color.White,
                                onClick = {
                                    val q = YtQualityOption(
                                        id = "tiktok_dl_${item.id}",
                                        label = "TikTok HD",
                                        height = 1080,
                                        videoUrl = item.bestPlayUrl,
                                        audioUrl = null,
                                        isHls = false
                                    )
                                    val d = YtPlaybackDetails(
                                        url = "https://www.tiktok.com/@${item.authorUniqueId}/video/${item.id}",
                                        title = item.title.ifBlank { "TikTok @${item.authorUniqueId}" },
                                        channelName = "@${item.authorUniqueId}",
                                        channelUrl = null,
                                        channelAvatarUrl = item.authorAvatarUrl,
                                        thumbnailUrl = item.coverUrl,
                                        durationSeconds = item.durationSeconds,
                                        viewCount = item.playCount,
                                        likeCount = item.likeCount,
                                        uploadDateText = "",
                                        description = "",
                                        isLive = false,
                                        qualities = listOf(q),
                                        defaultQualityIndex = 0,
                                        relatedVideos = emptyList()
                                    )
                                    OfflineDownloadManager.startDownload(context, d, q)
                                }
                            )
                            TikTokRailButton(
                                icon = Icons.Filled.Refresh,
                                label = "Mới",
                                tint = Color.White,
                                onClick = { loadFeed(append = false) }
                            )
                        }

                        // Bottom-left author + caption + views overlay
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth(0.78f)
                                .padding(start = 12.dp, bottom = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (downloadMsg != null && isCurrentPage) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = TubeEmerald.copy(alpha = 0.88f)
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
                                if (item.authorAvatarUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = item.authorAvatarUrl,
                                        contentDescription = item.authorNickname,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(Color.DarkGray)
                                    )
                                }
                                Text(
                                    text = if (item.authorUniqueId.isNotBlank()) "@${item.authorUniqueId}" else item.authorNickname,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (item.title.isNotBlank()) {
                                Text(
                                    text = item.title,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Text(
                                text = "TikTok · ${TikTokExtractor.formatCompactCount(item.playCount)} lượt xem",
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 11.sp
                            )
                        }

                        if (isCurrentPage) {
                            LinearProgressIndicator(
                                progress = { playbackProgress },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(2.5.dp),
                                color = Color(0xFFFE2C55),
                                trackColor = Color.White.copy(alpha = 0.25f)
                            )
                        }
                    }
                }
            }
        }

        // Top floating TikTok category pills + Search button
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (linkedTikTokUser.isNotBlank()) {
                    item(key = "my_tiktok_profile") {
                        val selected = activeSearchTerm == null && viewingMyProfile
                        Surface(
                            onClick = {
                                activeSearchTerm = null
                                viewingMyProfile = true
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) Color(0xFFFE2C55) else Color.Black.copy(alpha = 0.45f)
                        ) {
                            Text(
                                text = "@$linkedTikTokUser",
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                items(TikTokExtractor.categories, key = { it.id }) { cat ->
                    val selected = activeSearchTerm == null && !viewingMyProfile && selectedCategory.id == cat.id
                    Surface(
                        onClick = {
                            activeSearchTerm = null
                            viewingMyProfile = false
                            selectedCategory = cat
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) Color(0xFFFE2C55) else Color.Black.copy(alpha = 0.45f)
                    ) {
                        Text(
                            text = cat.label,
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            IconButton(
                onClick = {
                    draftSearch = activeSearchTerm.orEmpty()
                    showSearchDialog = true
                },
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.5f))
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = "Tìm TikTok",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

    if (showSearchDialog) {
        AlertDialog(
            onDismissRequest = { showSearchDialog = false },
            title = { Text("Tìm video TikTok") },
            text = {
                OutlinedTextField(
                    value = draftSearch,
                    onValueChange = { draftSearch = it },
                    placeholder = { Text("vd: hài hước, nhạc remix, review phim...") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            activeSearchTerm = draftSearch.trim().ifBlank { null }
                            showSearchDialog = false
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        activeSearchTerm = draftSearch.trim().ifBlank { null }
                        showSearchDialog = false
                    }
                ) {
                    Text("Tìm")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSearchDialog = false }) { Text("Hủy") }
            }
        )
    }
}

@Composable
private fun TikTokRailButton(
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
                    modifier = Modifier.size(21.dp)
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
