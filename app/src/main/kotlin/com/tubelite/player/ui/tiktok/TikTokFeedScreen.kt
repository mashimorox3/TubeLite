package com.tubelite.player.ui.tiktok

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Matrix
import android.view.TextureView
import android.view.ViewGroup
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tubelite.player.account.AccountSessionManager
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtPlaybackDetails
import com.tubelite.player.data.YtQualityOption
import com.tubelite.player.download.OfflineDownloadManager
import com.tubelite.player.player.AudioEnhancementEngine
import com.tubelite.player.player.AudioEqMode
import com.tubelite.player.player.TubePlaybackService
import com.tubelite.player.player.shouldKeepScreenAwake
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.ui.theme.TubeEmerald
import com.tubelite.player.youtube.NewPipeOkHttpDownloader
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private tailrec fun Context.findTikTokActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findTikTokActivity()
    else -> null
}

/**
 * Native-app-grade smooth vertical Vietnam Trending player:
 * - Dedicated ExoPlayer + TextureView (zero SurfaceView black-hole tearing during vertical scroll!)
 * - 64 MB SimpleCache + background prefetch of next 1-2 videos for instant zero-stutter swiping
 * - Customizable Vietnam trending topics (Xu hướng VN, Âm nhạc, Khoa học, Công nghệ, Y tế, Giáo dục... + add/remove freely!)
 * - Holds crisp cover image seamlessly until onRenderedFirstFrame() fires (zero black flash!)
 */
@OptIn(UnstableApi::class)
@Composable
fun TikTokFeedScreen(
    refreshSignal: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findTikTokActivity() }
    val scope = rememberCoroutineScope()

    val topics by TubeStorageRepository.customShortTopics.collectAsState()
    val audioBoostMb by TubeStorageRepository.audioBoostMb.collectAsState()
    val audioEqMode by TubeStorageRepository.audioEqMode.collectAsState()
    val linkedTikTokUser by AccountSessionManager.tikTokUsername.collectAsState()
    val downloadMsg by OfflineDownloadManager.lastMessage.collectAsState()

    var selectedTopicId by remember { mutableStateOf(topics.firstOrNull()?.id ?: "vn_trend") }
    val selectedTopic = topics.firstOrNull { it.id == selectedTopicId }
        ?: topics.firstOrNull()
        ?: TubeStorageRepository.defaultShortTopics.first()

    var viewingMyProfile by remember { mutableStateOf(false) }
    var activeSearchTerm by remember { mutableStateOf<String?>(null) }
    var manualRefreshCounter by remember { mutableIntStateOf(0) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showManageTopicsDialog by remember { mutableStateOf(false) }
    var draftSearch by remember { mutableStateOf("") }
    var newTopicInput by remember { mutableStateOf("") }

    var videos by remember { mutableStateOf<List<TikTokVideoItem>>(emptyList()) }
    val ytDetailsCache = remember { mutableStateMapOf<String, YtPlaybackDetails>() }
    var nextCursor by remember { mutableLongStateOf(0L) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(false) }
    var firstFrameRendered by remember { mutableStateOf(false) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var playbackProgress by remember { mutableFloatStateOf(0f) }
    var showTapFeedback by remember { mutableStateOf(false) }

    val audioEngine = remember { AudioEnhancementEngine() }
    val cacheDataSourceFactory = remember(context) {
        TikTokVideoCache.buildCacheDataSourceFactory(context)
    }
    val okHttpFactory = remember {
        OkHttpDataSource.Factory(YouTubeExtractorService.downloader.client)
            .setUserAgent(NewPipeOkHttpDownloader.USER_AGENT)
    }

    val tikTokPlayer = remember(context) {
        TubePlaybackService.activePlayer.value?.pause()

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(4_000, 15_000, 400, 800)
            .setBackBuffer(2_000, false)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val renderers = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setEnableAudioFloatOutput(true)

        ExoPlayer.Builder(context, renderers)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 1.0f
            }
    }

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

    DisposableEffect(tikTokPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
            }

            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    videoWidth = size.width
                    videoHeight = size.height
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                val eff = if (audioEqMode == AudioEqMode.AUTO) AudioEqMode.POP_HIFI else audioEqMode
                audioEngine.attachAndApply(audioSessionId, eff, audioBoostMb)
            }
        }
        tikTokPlayer.addListener(listener)
        onDispose {
            TikTokVideoCache.cancelPrefetch()
            tikTokPlayer.removeListener(listener)
            tikTokPlayer.clearVideoSurface()
            tikTokPlayer.stop()
            tikTokPlayer.release()
            audioEngine.release()
        }
    }

    LaunchedEffect(audioBoostMb, audioEqMode) {
        val eff = if (audioEqMode == AudioEqMode.AUTO) AudioEqMode.POP_HIFI else audioEqMode
        audioEngine.attachAndApply(tikTokPlayer.audioSessionId, eff, audioBoostMb)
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
                else -> TikTokExtractor.loadVietnamTopicFeed(selectedTopic, cursorToUse)
            }
            res.onSuccess { page ->
                nextCursor = page.nextCursor
                if (append) {
                    val existing = videos.map { it.id }.toHashSet()
                    val fresh = page.items.filter { existing.add(it.id) }
                    videos = videos + fresh
                } else {
                    videos = page.items
                    if (page.items.isEmpty()) errorMsg = "Không tải được video xu hướng cho chủ đề này."
                }
            }.onFailure { err ->
                if (!append) errorMsg = err.message ?: "Lỗi kết nối mạng."
            }
            isLoading = false
            isLoadingMore = false
        }
    }

    LaunchedEffect(selectedTopic.id, activeSearchTerm, viewingMyProfile, linkedTikTokUser, refreshSignal, manualRefreshCounter) {
        loadFeed(append = false)
    }

    suspend fun playVerticalItem(item: TikTokVideoItem) {
        firstFrameRendered = false
        playbackProgress = 0f

        val detected = if (audioEqMode == AudioEqMode.AUTO) {
            AudioEnhancementEngine.detectGenreProfile(item.title, item.authorNickname)
        } else {
            audioEqMode
        }
        audioEngine.attachAndApply(tikTokPlayer.audioSessionId, detected, audioBoostMb)

        if (item.isDirectStream) {
            val mediaSource = ProgressiveMediaSource.Factory(cacheDataSourceFactory)
                .createMediaSource(MediaItem.fromUri(item.smoothStreamUrl))
            tikTokPlayer.setMediaSource(mediaSource, true)
            tikTokPlayer.prepare()
            tikTokPlayer.playWhenReady = true
            return
        }

        val ytUrl = item.sourceYouTubeUrl ?: return
        val details = ytDetailsCache[item.id] ?: run {
            YouTubeExtractorService.extractPlaybackDetails(ytUrl).getOrNull()?.also {
                ytDetailsCache[item.id] = it
            }
        } ?: return

        val q = details.qualities.firstOrNull { !it.isAudioOnly && it.height in 480..1080 }
            ?: details.qualities.firstOrNull { !it.isAudioOnly }
            ?: return

        val mediaSource = when {
            q.isHls -> HlsMediaSource.Factory(okHttpFactory).createMediaSource(MediaItem.fromUri(q.videoUrl))
            !q.audioUrl.isNullOrBlank() -> {
                val vSrc = ProgressiveMediaSource.Factory(okHttpFactory).createMediaSource(MediaItem.fromUri(q.videoUrl))
                val aSrc = ProgressiveMediaSource.Factory(okHttpFactory).createMediaSource(MediaItem.fromUri(q.audioUrl))
                MergingMediaSource(false, vSrc, aSrc)
            }
            else -> ProgressiveMediaSource.Factory(okHttpFactory).createMediaSource(MediaItem.fromUri(q.videoUrl))
        }
        tikTokPlayer.setMediaSource(mediaSource, true)
        tikTokPlayer.prepare()
        tikTokPlayer.playWhenReady = true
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
                        text = "Đang tải xu hướng VN · ${selectedTopic.label}...",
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
                    OutlinedButton(onClick = { manualRefreshCounter++ }) {
                        Text("Thử lại", color = Color.White)
                    }
                }
            }
            else -> {
                val pagerState = rememberPagerState(pageCount = { videos.size })

                LaunchedEffect(pagerState.settledPage, videos.size) {
                    val idx = pagerState.settledPage
                    val active = videos.getOrNull(idx) ?: return@LaunchedEffect
                    playVerticalItem(active)

                    // Pre-cache or pre-extract the next 2 clips silently for instant swiping!
                    val nextItems = listOfNotNull(videos.getOrNull(idx + 1), videos.getOrNull(idx + 2))
                    val directUrls = nextItems.filter { it.isDirectStream }.map { it.smoothStreamUrl }
                    if (directUrls.isNotEmpty()) {
                        TikTokVideoCache.prefetchUpcoming(context, directUrls)
                    }
                    nextItems.filter { !it.isDirectStream && !it.sourceYouTubeUrl.isNullOrBlank() }.forEach { nextYt ->
                        if (!ytDetailsCache.containsKey(nextYt.id)) {
                            scope.launch {
                                YouTubeExtractorService.extractPlaybackDetails(nextYt.sourceYouTubeUrl!!)
                                    .onSuccess { ytDetailsCache[nextYt.id] = it }
                            }
                        }
                    }

                    if (!isLoadingMore && idx >= videos.size - 3 && selectedTopic.id == "vn_trend") {
                        loadFeed(append = true)
                    }
                }

                LaunchedEffect(tikTokPlayer, pagerState.settledPage) {
                    while (true) {
                        val dur = tikTokPlayer.duration
                        if (dur > 0L && dur != C.TIME_UNSET) {
                            playbackProgress = (tikTokPlayer.currentPosition.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                        }
                        delay(200)
                    }
                }

                LaunchedEffect(showTapFeedback) {
                    if (showTapFeedback) {
                        delay(550)
                        showTapFeedback = false
                    }
                }

                VerticalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    val item = videos[page]
                    val isSettledPage = page == pagerState.settledPage

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (isSettledPage) {
                                    if (tikTokPlayer.isPlaying) tikTokPlayer.pause() else tikTokPlayer.play()
                                    showTapFeedback = true
                                }
                            }
                    ) {
                        if (isSettledPage) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    TextureView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        tikTokPlayer.setVideoTextureView(this)
                                    }
                                },
                                update = { tv ->
                                    applyAspectTransform(tv, videoWidth, videoHeight)
                                },
                                onRelease = { tv ->
                                    tikTokPlayer.clearVideoTextureView(tv)
                                }
                            )
                        }

                        val showCover = !isSettledPage || !firstFrameRendered
                        if (showCover) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(item.coverUrl)
                                    .size(720, 1280)
                                    .build(),
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(92.dp)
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
                                .height(200.dp)
                                .align(Alignment.BottomCenter)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                                    )
                                )
                        )

                        if (isSettledPage && isBuffering && !firstFrameRendered) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(38.dp)
                            )
                        } else if (isSettledPage && showTapFeedback) {
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.55f),
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(58.dp)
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

                        // Right-side vertical action rail
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 10.dp, bottom = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(13.dp)
                        ) {
                            if (item.likeCount > 0L) {
                                TikTokRailButton(
                                    icon = Icons.Filled.Favorite,
                                    label = TikTokExtractor.formatCompactCount(item.likeCount),
                                    tint = TubeCrimson,
                                    onClick = {}
                                )
                            }
                            if (item.commentCount > 0L) {
                                TikTokRailButton(
                                    icon = Icons.AutoMirrored.Filled.Comment,
                                    label = TikTokExtractor.formatCompactCount(item.commentCount),
                                    tint = Color.White,
                                    onClick = {}
                                )
                            }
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
                                    if (item.isDirectStream) {
                                        val q = YtQualityOption(
                                            id = "tiktok_dl_${item.id}",
                                            label = "TikTok HD",
                                            height = 1080,
                                            videoUrl = item.bestDownloadUrl,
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
                                    } else {
                                        val cachedDetails = ytDetailsCache[item.id]
                                        val bestQ = cachedDetails?.qualities?.firstOrNull { !it.isAudioOnly && !it.isHls }
                                        if (cachedDetails != null && bestQ != null) {
                                            OfflineDownloadManager.startDownload(context, cachedDetails, bestQ)
                                        }
                                    }
                                }
                            )
                            TikTokRailButton(
                                icon = Icons.Filled.Refresh,
                                label = "Mới",
                                tint = Color.White,
                                onClick = { manualRefreshCounter++ }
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
                            if (downloadMsg != null && isSettledPage) {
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

                            val sourceBadge = if (item.isDirectStream) "TikTok VN" else selectedTopic.label
                            Text(
                                text = "$sourceBadge · ${TikTokExtractor.formatCompactCount(item.playCount)} lượt xem",
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 11.sp
                            )
                        }

                        if (isSettledPage) {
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

        // Top floating customizable VN topic chips + "+ Chủ đề" + Search icon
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
                            color = if (selected) Color(0xFFFE2C55) else Color.Black.copy(alpha = 0.48f)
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
                items(topics, key = { it.id }) { topic ->
                    val selected = activeSearchTerm == null && !viewingMyProfile && selectedTopic.id == topic.id
                    Surface(
                        onClick = {
                            activeSearchTerm = null
                            viewingMyProfile = false
                            selectedTopicId = topic.id
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) Color(0xFFFE2C55) else Color.Black.copy(alpha = 0.48f)
                    ) {
                        Text(
                            text = topic.label,
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                item(key = "manage_short_topics_chip") {
                    Surface(
                        onClick = { showManageTopicsDialog = true },
                        shape = RoundedCornerShape(14.dp),
                        color = Color.Black.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, TubeEmerald.copy(alpha = 0.85f))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "Tùy chỉnh chủ đề",
                                tint = TubeEmerald,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Chủ đề",
                                color = TubeEmerald,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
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
                    contentDescription = "Tìm video ngắn",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

    if (showManageTopicsDialog) {
        AlertDialog(
            onDismissRequest = { showManageTopicsDialog = false },
            title = { Text("Tùy chỉnh chủ đề Xu hướng VN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = newTopicInput,
                            onValueChange = { newTopicInput = it },
                            placeholder = { Text("vd: Tài chính, Lịch sử, Thể thao...") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    val added = TubeStorageRepository.addCustomShortTopic(newTopicInput)
                                    if (added != null) {
                                        selectedTopicId = added.id
                                        activeSearchTerm = null
                                        viewingMyProfile = false
                                        newTopicInput = ""
                                    }
                                }
                            )
                        )
                        Button(
                            onClick = {
                                val added = TubeStorageRepository.addCustomShortTopic(newTopicInput)
                                if (added != null) {
                                    selectedTopicId = added.id
                                    activeSearchTerm = null
                                    viewingMyProfile = false
                                    newTopicInput = ""
                                }
                            },
                            enabled = newTopicInput.isNotBlank()
                        ) {
                            Text("Thêm")
                        }
                    }

                    Text(
                        text = "Chủ đề hiện tại (${topics.size}):",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(topics, key = { it.id }) { t ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = t.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (topics.size > 1) {
                                    IconButton(
                                        onClick = { TubeStorageRepository.removeCustomShortTopic(t.id) }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Delete,
                                            contentDescription = "Xóa chủ đề",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showManageTopicsDialog = false }) { Text("Xong") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        TubeStorageRepository.resetShortTopicsToDefault()
                        selectedTopicId = TubeStorageRepository.defaultShortTopics.first().id
                    }
                ) {
                    Text("Khôi phục mặc định")
                }
            }
        )
    }

    if (showSearchDialog) {
        AlertDialog(
            onDismissRequest = { showSearchDialog = false },
            title = { Text("Tìm video ngắn xu hướng VN") },
            text = {
                OutlinedTextField(
                    value = draftSearch,
                    onValueChange = { draftSearch = it },
                    placeholder = { Text("vd: khoa học, công nghệ, y tế, giáo dục...") },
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

private fun applyAspectTransform(view: TextureView, videoW: Int, videoH: Int) {
    val viewW = view.width.toFloat()
    val viewH = view.height.toFloat()
    if (viewW <= 0f || viewH <= 0f || videoW <= 0 || videoH <= 0) return

    val videoRatio = videoW.toFloat() / videoH.toFloat()
    val viewRatio = viewW / viewH
    val isPortraitVideo = videoH >= videoW

    var scaleX = 1f
    var scaleY = 1f
    if (isPortraitVideo) {
        if (videoRatio > viewRatio) {
            scaleX = videoRatio / viewRatio
        } else {
            scaleY = viewRatio / videoRatio
        }
    } else {
        if (videoRatio > viewRatio) {
            scaleY = viewRatio / videoRatio
        } else {
            scaleX = videoRatio / viewRatio
        }
    }

    val matrix = Matrix()
    matrix.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
    view.setTransform(matrix)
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
