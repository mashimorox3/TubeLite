package com.tubelite.player.ui.vault

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tubelite.player.ui.theme.TubeCrimson
import com.tubelite.player.ui.theme.TubeEmerald
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private tailrec fun Context.findSwipeActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findSwipeActivity()
    else -> null
}

/**
 * Full-screen native TikTok/Shorts-style vertical swipe player with:
 * - Isolated private ExoPlayer (ZERO MediaSession / lockscreen notification / history trace!)
 * - Vertical swipe (Up/Down) to switch videos rapidly with pre-extraction of next video
 * - Horizontal swipe (Left/Right) anywhere on screen to scrub-seek with real live thumbnail preview
 * - Quality selector, speed cycle, landscape rotation toggle, and 1-tap Hide & Wipe
 */
@OptIn(UnstableApi::class)
@Composable
fun PrivateSwipePlayerScreen(
    videos: List<VaultVideoItem>,
    initialIndex: Int,
    onRequestMore: () -> Unit,
    onBackToFeed: () -> Unit,
    onExitAndWipe: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findSwipeActivity() }
    val vaultImageLoader = remember(context) { VaultNetworkClient.getNoDiskImageLoader(context) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx().coerceAtLeast(320f) }

    val bookmarkedVideos by PrivateVaultBookmarks.bookmarkedVideos.collectAsState()
    val bookmarkedChannels by PrivateVaultBookmarks.bookmarkedChannels.collectAsState()

    val safeInitial = initialIndex.coerceIn(0, (videos.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { videos.size })

    val detailsCache = remember { mutableStateMapOf<String, VaultPlaybackDetails>() }
    var extractingKey by remember { mutableStateOf<String?>(null) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(false) }
    var currentPositionMs by remember { mutableLongStateOf(0L) }
    var currentDurationMs by remember { mutableLongStateOf(0L) }
    var selectedQualityIdx by remember { mutableIntStateOf(0) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var isLandscape by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showTapFeedback by remember { mutableStateOf(false) }

    // Horizontal scrub-to-seek live preview state
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubStartPosMs by remember { mutableLongStateOf(0L) }
    var scrubTargetMs by remember { mutableLongStateOf(0L) }
    var scrubAccumulatedDx by remember { mutableFloatStateOf(0f) }
    var scrubPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }

    // Dedicated private ExoPlayer (completely decoupled from TubePlaybackService so zero lockscreen leak!)
    val privatePlayer = remember(context) {
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(10_000, 30_000, 1_000, 1_500)
            .setBackBuffer(5_000, true)
            .build()
        val renderers = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setEnableAudioFloatOutput(true)
        ExoPlayer.Builder(context, renderers)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 1.0f
            }
    }

    fun loadStreamIntoPlayer(stream: VaultQualityStream, startPosMs: Long = 0L) {
        playerError = null
        // Stream directly over US DoH (1.1.1.1 / 8.8.8.8) with zero disk cache!
        val httpFactory = OkHttpDataSource.Factory(VaultNetworkClient.client)
            .setUserAgent(PrivateHubExtractor.USER_AGENT)
            .setDefaultRequestProperties(mapOf("Referer" to PrivateHubExtractor.REFERER))

        val mediaItem = MediaItem.fromUri(stream.url)
        val source = if (stream.isHls) {
            HlsMediaSource.Factory(httpFactory).createMediaSource(mediaItem)
        } else {
            ProgressiveMediaSource.Factory(httpFactory).createMediaSource(mediaItem)
        }

        privatePlayer.playbackParameters = PlaybackParameters(playbackSpeed)
        if (startPosMs > 0L) {
            privatePlayer.setMediaSource(source, startPosMs)
        } else {
            privatePlayer.setMediaSource(source, true)
        }
        privatePlayer.prepare()
        privatePlayer.playWhenReady = true
    }

    fun applyOrientation(landscape: Boolean) {
        val act = activity ?: return
        val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
        if (landscape) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    DisposableEffect(privatePlayer, activity) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY && privatePlayer.duration > 0L) {
                    currentDurationMs = privatePlayer.duration
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                // Try fallback to next lower quality automatically if available
                val activeItem = videos.getOrNull(pagerState.currentPage)
                val details = activeItem?.let { detailsCache[it.viewkey] }
                if (details != null && selectedQualityIdx + 1 < details.qualities.size) {
                    selectedQualityIdx++
                    loadStreamIntoPlayer(details.qualities[selectedQualityIdx], currentPositionMs)
                } else {
                    playerError = "Lỗi phát luồng — vuốt lên xem video khác hoặc thử đổi chất lượng."
                }
            }
        }
        privatePlayer.addListener(listener)
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        onDispose {
            privatePlayer.removeListener(listener)
            privatePlayer.stop()
            privatePlayer.release()
            StoryboardThumbLoader.clearMemory()
            VaultNetworkClient.clearEphemeralMemory()
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.let { act ->
                WindowCompat.getInsetsController(act.window, act.window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    BackHandler {
        if (isLandscape) {
            isLandscape = false
            applyOrientation(false)
        } else {
            onBackToFeed()
        }
    }

    // Load active video, pre-extract next video, and paginate seamlessly
    LaunchedEffect(pagerState.currentPage, videos.size) {
        val item = videos.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        playerError = null
        isScrubbing = false
        scrubPreviewBitmap = null
        currentPositionMs = 0L
        currentDurationMs = PrivateHubExtractor.parseDurationTextToSec(item.durationText) * 1000L
        selectedQualityIdx = 0

        val details = detailsCache[item.viewkey] ?: run {
            extractingKey = item.viewkey
            val res = PrivateHubExtractor.extractPlaybackDetails(item)
            extractingKey = null
            res.getOrElse { err ->
                playerError = err.message ?: "Không tải được luồng phát."
                null
            }?.also { detailsCache[item.viewkey] = it }
        }

        if (details != null && videos.getOrNull(pagerState.currentPage)?.viewkey == item.viewkey) {
            if (details.durationSeconds > 0L) {
                currentDurationMs = details.durationSeconds * 1000L
            }
            // Pick highest smooth quality (up to 720p/1080p)
            val bestIdx = details.qualities.indexOfFirst { it.height in 720..1080 }
                .takeIf { it >= 0 } ?: 0
            selectedQualityIdx = bestIdx
            loadStreamIntoPlayer(details.qualities[bestIdx], 0L)
        }

        // Pre-extract next item in background for instant vertical swipe!
        val nextItem = videos.getOrNull(pagerState.currentPage + 1)
        if (nextItem != null && !detailsCache.containsKey(nextItem.viewkey)) {
            scope.launch {
                PrivateHubExtractor.extractPlaybackDetails(nextItem)
                    .onSuccess { detailsCache[nextItem.viewkey] = it }
            }
        }

        if (pagerState.currentPage >= videos.size - 3) {
            onRequestMore()
        }
    }

    // Poll playback position smoothly
    LaunchedEffect(privatePlayer) {
        while (true) {
            if (!isScrubbing) {
                val pos = privatePlayer.currentPosition.coerceAtLeast(0L)
                val dur = privatePlayer.duration
                currentPositionMs = pos
                if (dur > 0L && dur != C.TIME_UNSET) {
                    currentDurationMs = dur
                }
            }
            delay(250)
        }
    }

    // Load exact storyboard frame bitmap while user drags horizontally (or drags bottom slider)
    val activeItemForScrub = videos.getOrNull(pagerState.currentPage)
    val activeDetailsForScrub = activeItemForScrub?.let { detailsCache[it.viewkey] }
    val scrubSecondBucket = (scrubTargetMs / 1000L) /
        (activeDetailsForScrub?.storyboard?.samplingFrequencySec?.coerceAtLeast(1) ?: 5)

    LaunchedEffect(isScrubbing, scrubSecondBucket, activeDetailsForScrub?.viewkey) {
        if (!isScrubbing) return@LaunchedEffect
        val spec = activeDetailsForScrub?.storyboard ?: return@LaunchedEffect
        val bmp = StoryboardThumbLoader.loadFrameAt(spec, scrubTargetMs / 1000L)
        if (bmp != null && isScrubbing) {
            scrubPreviewBitmap = bmp
        }
    }

    LaunchedEffect(showTapFeedback) {
        if (showTapFeedback) {
            delay(600)
            showTapFeedback = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        VerticalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            userScrollEnabled = !isScrubbing && !isLandscape,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val item = videos[page]
            val isCurrentPage = page == pagerState.currentPage
            val details = detailsCache[item.viewkey]
            val effectiveDurMs = if (isCurrentPage && currentDurationMs > 0L) {
                currentDurationMs
            } else {
                PrivateHubExtractor.parseDurationTextToSec(item.durationText) * 1000L
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(isCurrentPage, effectiveDurMs, screenWidthPx) {
                        if (!isCurrentPage) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = {
                                if (effectiveDurMs > 1_000L) {
                                    isScrubbing = true
                                    scrubStartPosMs = privatePlayer.currentPosition.coerceAtLeast(0L)
                                    scrubTargetMs = scrubStartPosMs
                                    scrubAccumulatedDx = 0f
                                }
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                if (isScrubbing && effectiveDurMs > 1_000L) {
                                    change.consume()
                                    scrubAccumulatedDx += dragAmount
                                    // Full screen horizontal drag covers ~45% of video (at least 90s, max 10 min) for smooth precision
                                    val seekSpanMs = minOf(
                                        effectiveDurMs.toFloat(),
                                        maxOf(effectiveDurMs * 0.45f, 90_000f)
                                    ).coerceAtMost(600_000f)
                                    val deltaMs = ((scrubAccumulatedDx / screenWidthPx) * seekSpanMs).toLong()
                                    scrubTargetMs = (scrubStartPosMs + deltaMs).coerceIn(0L, effectiveDurMs)
                                }
                            },
                            onDragEnd = {
                                if (isScrubbing) {
                                    privatePlayer.seekTo(scrubTargetMs)
                                    currentPositionMs = scrubTargetMs
                                    isScrubbing = false
                                }
                            },
                            onDragCancel = {
                                isScrubbing = false
                            }
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (isCurrentPage && !isScrubbing) {
                            if (privatePlayer.isPlaying) privatePlayer.pause() else privatePlayer.play()
                            showTapFeedback = true
                        }
                    }
            ) {
                // Background thumbnail loaded via US DoH with disk cache DISABLED
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(details?.thumbnailUrl ?: item.thumbnailUrl)
                        .size(720, 480)
                        .build(),
                    imageLoader = vaultImageLoader,
                    contentDescription = item.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )

                // Active native Media3 ExoPlayer surface
                if (isCurrentPage) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                                this.player = privatePlayer
                            }
                        },
                        update = { view ->
                            if (view.player !== privatePlayer) view.player = privatePlayer
                        }
                    )
                }

                // Top & bottom subtle gradient scrims
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(80.dp)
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
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))
                            )
                        )
                )

                // Top overlay bar: Back to feed, index badge, Hide & Wipe button
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            if (isLandscape) {
                                isLandscape = false
                                applyOrientation(false)
                            } else {
                                onBackToFeed()
                            }
                        }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Quay lại",
                                tint = Color.White
                            )
                        }
                        Text(
                            text = "${page + 1}/${videos.size} · Vuốt ngang để tua",
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 11.5.sp
                        )
                    }

                    Surface(
                        onClick = onExitAndWipe,
                        shape = RoundedCornerShape(14.dp),
                        color = TubeCrimson
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VisibilityOff,
                                contentDescription = "Ẩn ngay",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Ẩn & Xóa",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Center Loading / Error / Tap Play-Pause Feedback / Live Horizontal Seek Thumbnail Card
                if (isCurrentPage && isScrubbing) {
                    val deltaSec = (scrubTargetMs - scrubStartPosMs) / 1000L
                    val deltaLabel = when {
                        deltaSec > 0 -> "+${YouTubeExtractorService.formatDuration(deltaSec)}"
                        deltaSec < 0 -> "-${YouTubeExtractorService.formatDuration(-deltaSec)}"
                        else -> "0:00"
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.Black.copy(alpha = 0.86f),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(bottom = 48.dp)
                            .width(204.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF1E1E1E)),
                                contentAlignment = Alignment.Center
                            ) {
                                val bmp = scrubPreviewBitmap
                                if (bmp != null && !bmp.isRecycled) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Xem trước vị trí tua",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    AsyncImage(
                                        model = details?.thumbnailUrl ?: item.thumbnailUrl,
                                        imageLoader = vaultImageLoader,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (deltaSec >= 0) TubeEmerald.copy(alpha = 0.9f) else Color(0xFFFF9800).copy(alpha = 0.9f),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(5.dp)
                                ) {
                                    Text(
                                        text = deltaLabel,
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "${YouTubeExtractorService.formatDuration(scrubTargetMs / 1000L)} / ${YouTubeExtractorService.formatDuration(effectiveDurMs / 1000L)}",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                } else if (isCurrentPage && (extractingKey == item.viewkey || isBuffering)) {
                    CircularProgressIndicator(
                        color = Color.White,
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else if (isCurrentPage && showTapFeedback) {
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
                } else if (isCurrentPage && playerError != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.Black.copy(alpha = 0.8f),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 24.dp)
                    ) {
                        Text(
                            text = playerError ?: "",
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                // Right-side vertical TikTok/Shorts action rail (with online-only video & channel bookmarks!)
                if (isCurrentPage) {
                    val activeQualityLabel = details?.qualities?.getOrNull(selectedQualityIdx)?.label ?: "HD"
                    val isVideoSaved = bookmarkedVideos.any { it.viewkey == item.viewkey }
                    val chPath = (details?.uploaderProfilePath?.ifBlank { item.uploaderProfilePath } ?: item.uploaderProfilePath)
                    val chName = (details?.uploaderName?.ifBlank { item.uploaderName } ?: item.uploaderName)
                    val isChannelSaved = chPath.isNotBlank() && bookmarkedChannels.any { it.profilePath == chPath }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 10.dp, bottom = 78.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(11.dp)
                    ) {
                        VaultRailButton(
                            icon = if (isVideoSaved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                            label = if (isVideoSaved) "Đã lưu" else "Lưu",
                            tint = if (isVideoSaved) Color(0xFFFF9000) else Color.White,
                            onClick = {
                                PrivateVaultBookmarks.toggleVideoBookmark(
                                    item.copy(
                                        title = details?.title ?: item.title,
                                        thumbnailUrl = details?.thumbnailUrl ?: item.thumbnailUrl,
                                        uploaderName = chName,
                                        uploaderProfilePath = chPath
                                    )
                                )
                            }
                        )
                        if (chPath.isNotBlank()) {
                            VaultRailButton(
                                icon = if (isChannelSaved) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                label = if (isChannelSaved) "Đã thích" else "Kênh",
                                tint = if (isChannelSaved) TubeCrimson else Color.White,
                                onClick = {
                                    PrivateVaultBookmarks.toggleChannelBookmark(
                                        VaultChannelBookmark(
                                            profilePath = chPath,
                                            name = chName.ifBlank { chPath.substringAfterLast('/') },
                                            avatarUrl = details?.thumbnailUrl ?: item.thumbnailUrl
                                        )
                                    )
                                }
                            )
                        }
                        if (details != null && details.qualities.isNotEmpty()) {
                            VaultRailButton(
                                icon = Icons.Filled.HighQuality,
                                label = activeQualityLabel,
                                onClick = { showQualityDialog = true }
                            )
                        }
                        VaultRailButton(
                            icon = Icons.Filled.Speed,
                            label = "${playbackSpeed}x",
                            onClick = {
                                val nextSpeed = when (playbackSpeed) {
                                    1.0f -> 1.25f
                                    1.25f -> 1.5f
                                    1.5f -> 2.0f
                                    else -> 1.0f
                                }
                                playbackSpeed = nextSpeed
                                privatePlayer.playbackParameters = PlaybackParameters(nextSpeed)
                            }
                        )
                        VaultRailButton(
                            icon = Icons.Filled.ScreenRotation,
                            label = if (isLandscape) "Dọc" else "Xoay",
                            onClick = {
                                val next = !isLandscape
                                isLandscape = next
                                applyOrientation(next)
                            }
                        )
                    }
                }

                // Bottom info + interactive scrub Slider (also shows live storyboard thumbnail preview!)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = details?.title ?: item.title,
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(0.82f)
                    )
                    val sub = listOf(
                        details?.uploaderName?.ifBlank { item.uploaderName } ?: item.uploaderName,
                        item.viewsText
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    if (sub.isNotEmpty()) {
                        Text(
                            text = sub,
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (isCurrentPage && effectiveDurMs > 0L) {
                        val displayPosMs = if (isScrubbing) scrubTargetMs else currentPositionMs
                        val frac = (displayPosMs.toFloat() / effectiveDurMs.toFloat()).coerceIn(0f, 1f)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = YouTubeExtractorService.formatDuration(displayPosMs / 1000L),
                                color = Color.White,
                                fontSize = 11.sp
                            )
                            Slider(
                                value = frac,
                                onValueChange = { newFrac ->
                                    if (!isScrubbing) {
                                        scrubStartPosMs = privatePlayer.currentPosition.coerceAtLeast(0L)
                                        isScrubbing = true
                                    }
                                    scrubTargetMs = (newFrac * effectiveDurMs).toLong().coerceIn(0L, effectiveDurMs)
                                },
                                onValueChangeFinished = {
                                    privatePlayer.seekTo(scrubTargetMs)
                                    currentPositionMs = scrubTargetMs
                                    isScrubbing = false
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFFFF9000),
                                    activeTrackColor = Color(0xFFFF9000),
                                    inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(28.dp)
                            )
                            Text(
                                text = YouTubeExtractorService.formatDuration(effectiveDurMs / 1000L),
                                color = Color.White.copy(alpha = 0.8f),
                                fontSize = 11.sp
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }
            }
        }
    }

    if (showQualityDialog && activeDetailsForScrub != null) {
        AlertDialog(
            onDismissRequest = { showQualityDialog = false },
            title = { Text("Chọn chất lượng phát") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    activeDetailsForScrub.qualities.forEachIndexed { idx, q ->
                        val selected = idx == selectedQualityIdx
                        Surface(
                            onClick = {
                                selectedQualityIdx = idx
                                loadStreamIntoPlayer(q, privatePlayer.currentPosition.coerceAtLeast(0L))
                                showQualityDialog = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (selected) "${q.label} (Đang phát)" else q.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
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
}

@Composable
private fun VaultRailButton(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Surface(
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.5f),
            modifier = Modifier.size(38.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = tint,
                    modifier = Modifier.size(20.dp)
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
