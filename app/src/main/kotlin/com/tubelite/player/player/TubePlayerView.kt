package com.tubelite.player.player

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Displays the shared [TubePlaybackService.activePlayer] inside Compose so switching between
 * portrait, landscape fullscreen, and screen-off background audio never reloads or stutters.
 */
@OptIn(UnstableApi::class)
@Composable
fun TubePlayerSurface(
    isFullscreen: Boolean,
    onToggleFullscreen: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val player by TubePlaybackService.activePlayer.collectAsState()
    val isPlaying by TubePlaybackService.isPlaying.collectAsState()
    val isBuffering by TubePlaybackService.isBuffering.collectAsState()
    val nowPlaying by TubePlaybackService.nowPlaying.collectAsState()
    val latestFullscreen by rememberUpdatedState(isFullscreen)
    val latestOnToggle by rememberUpdatedState(onToggleFullscreen)

    val isAudioOnly = nowPlaying?.qualityLabel?.contains("Chỉ âm thanh", ignoreCase = true) == true
    val keepAwake = shouldKeepScreenAwake(
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isFullscreen = isFullscreen,
        isAudioOnly = isAudioOnly
    )

    val boxModifier = if (isFullscreen) {
        modifier
            .fillMaxSize()
            .background(Color.Black)
    } else {
        modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .background(Color.Black)
    }

    Box(
        modifier = boxModifier,
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    useController = true
                    controllerShowTimeoutMs = 3000
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    setFullscreenButtonClickListener {
                        latestOnToggle(!latestFullscreen)
                    }
                    this.player = player
                }
            },
            update = { view ->
                if (view.player !== player) {
                    view.player = player
                }
                view.keepScreenOn = keepAwake
            }
        )

        if (isBuffering) {
            CircularProgressIndicator(color = Color.White)
        }
    }
}

fun shouldKeepScreenAwake(
    isPlaying: Boolean,
    isBuffering: Boolean,
    isFullscreen: Boolean,
    isAudioOnly: Boolean
): Boolean {
    if (isAudioOnly) return false
    return isPlaying || isBuffering || isFullscreen
}

/**
 * Clean controller-free vertical player surface used inside the swipeable Shorts feed.
 */
@OptIn(UnstableApi::class)
@Composable
fun ShortsPlayerSurface(
    modifier: Modifier = Modifier
) {
    val player by TubePlaybackService.activePlayer.collectAsState()
    val isPlaying by TubePlaybackService.isPlaying.collectAsState()
    val isBuffering by TubePlaybackService.isBuffering.collectAsState()
    val keepAwake = shouldKeepScreenAwake(
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isFullscreen = false,
        isAudioOnly = false
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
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
                    keepScreenOn = keepAwake
                    this.player = player
                }
            },
            update = { view ->
                if (view.player !== player) {
                    view.player = player
                }
                view.keepScreenOn = keepAwake
            }
        )

        if (isBuffering) {
            CircularProgressIndicator(color = Color.White)
        }
    }
}
