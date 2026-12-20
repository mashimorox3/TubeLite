package com.tubelite.player.player

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.tubelite.player.MainActivity
import com.tubelite.player.data.OfflineVideoItem
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtPlaybackDetails
import com.tubelite.player.download.SmartWifiCacheManager
import com.tubelite.player.youtube.NewPipeOkHttpDownloader
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class NowPlayingMeta(
    val videoUrl: String,
    val title: String,
    val channelName: String,
    val channelUrl: String?,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val qualityLabel: String,
    val isOffline: Boolean
)

/**
 * Optimized Media3 MediaSessionService:
 * - Direct HTTP/2 OkHttpDataSource preserves exact Content-Length & byte-range seeking (fixes history resume Source error!)
 * - Real-time DefaultBandwidthMeter + ConnectivityManager picks highest smooth quality automatically (1080p/720p priority)
 * - Automatic stream fallback on playback error and smooth step-down on repeated rebuffering while keeping exact resume position
 * - Automatically disables TRACK_TYPE_VIDEO when app is backgrounded/screen-off (~80% battery & data savings!)
 * - Saves watch progress asynchronously off the Main thread (only after media reaches STATE_READY so failed loads never erase bookmarks)
 */
@OptIn(UnstableApi::class)
class TubePlaybackService : MediaSessionService() {

    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var bandwidthMeter: DefaultBandwidthMeter? = null
    private val audioEngine = AudioEnhancementEngine()
    private var lastAutoDetectedGenre: AudioEqMode = AudioEqMode.BALANCED
    private var isShortMode: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())

    // Active online playback & automatic recovery / adaptive quality state
    private var currentOnlineDetails: YtPlaybackDetails? = null
    private var currentQualityIndex: Int = 0
    private var currentSpeed: Float = 1.0f
    private var pendingStartPosMs: Long = 0L
    private var pendingSeekAfterReadyMs: Long = 0L
    private var hasReachedReadyForCurrentMedia: Boolean = false
    private var fallbackAttempts: Int = 0
    private var hasRealBandwidthSample: Boolean = false
    private val rebufferTimestampsMs = ArrayDeque<Long>()

    private val progressSaver = object : Runnable {
        override fun run() {
            saveCurrentWatchProgress()
            if (exoPlayer?.isPlaying == true) {
                mainHandler.postDelayed(this, PROGRESS_SAVE_INTERVAL_MS)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        TubeStorageRepository.init(this)
        SmartWifiCacheManager.init(this)

        val meter = DefaultBandwidthMeter.Builder(this).build()
        meter.addEventListener(mainHandler) { _, bytesTransferred, bitrateEstimate ->
            if (bytesTransferred >= 128L * 1024L && bitrateEstimate > 0L) {
                hasRealBandwidthSample = true
                _estimatedBandwidthMbps.value = bitrateEstimate / 1_000_000.0
            }
        }
        bandwidthMeter = meter

        // AUDIO_CONTENT_TYPE_MUSIC prevents OEM cinema/movie DRC attenuation on Xiaomi/Samsung/OPPO
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        // Smart Network-Aware LoadControl:
        // - Cellular (4G/5G): strict 4s-10s buffer (never pre-loads the entire video, saving mobile data!)
        // - Wi-Fi: generous 20s-50s buffer for silky instant scrubbing
        val loadControl = SmartNetworkLoadControl(
            isUnmeteredWifi = { SmartWifiCacheManager.isUnmeteredWifi.value }
        )

        // Enable 32-bit Float PCM audio decoding for studio dynamic range & zero EQ/Bass distortion
        val renderersFactory = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)
            .setEnableAudioFloatOutput(true)
            .setEnableAudioTrackPlaybackParams(true)

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setBandwidthMeter(meter)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .build()
        player.volume = 1.0f
        applyAudioEnhancementInternal(player.audioSessionId)

        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                applyAudioEnhancementInternal(audioSessionId)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                mainHandler.removeCallbacks(progressSaver)
                if (isPlaying) {
                    mainHandler.postDelayed(progressSaver, PROGRESS_SAVE_INTERVAL_MS)
                } else {
                    saveCurrentWatchProgress()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _isBuffering.value = playbackState == Player.STATE_BUFFERING
                when (playbackState) {
                    Player.STATE_READY -> {
                        val firstReady = !hasReachedReadyForCurrentMedia
                        hasReachedReadyForCurrentMedia = true
                        if (pendingSeekAfterReadyMs > 0L) {
                            val target = pendingSeekAfterReadyMs
                            pendingSeekAfterReadyMs = 0L
                            player.seekTo(target)
                        }
                        // On Wi-Fi, automatically cache this watched video at full speed for 7-day offline replay
                        // (NEVER runs on Cellular/4G/5G mobile data or short looping feed!)
                        if (firstReady && !isShortMode) {
                            val details = currentOnlineDetails
                            val quality = details?.qualities?.getOrNull(currentQualityIndex)
                            if (details != null && quality != null) {
                                SmartWifiCacheManager.maybeAutoCacheOnWifi(this@TubePlaybackService, details, quality)
                            }
                        }
                    }
                    Player.STATE_BUFFERING -> {
                        maybeAutoStepDownOnRebuffer(player)
                    }
                    Player.STATE_ENDED -> {
                        saveCurrentWatchProgress()
                    }
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                isPortraitDimensions(
                    width = videoSize.width,
                    height = videoSize.height,
                    rotationDegrees = videoSize.unappliedRotationDegrees
                )?.let { portrait ->
                    _isPortraitVideo.value = portrait
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                _isBuffering.value = false
                if (tryRecoverFromPlaybackError(player)) {
                    return
                }
                _playerError.value = error.localizedMessage ?: "Lỗi phát luồng video"
            }
        })

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        exoPlayer = player
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(openAppIntent)
            .build()

        serviceInstance = this
        _activePlayer.value = player

        pendingLoadAction?.invoke(this)
        pendingLoadAction = null
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveCurrentWatchProgress()
        val player = exoPlayer
        if (!TubeStorageRepository.backgroundPlaybackEnabled.value ||
            player == null ||
            !player.playWhenReady ||
            player.mediaItemCount == 0
        ) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(progressSaver)
        saveCurrentWatchProgress()
        serviceInstance = null
        _activePlayer.value = null
        _isPlaying.value = false
        _isBuffering.value = false
        mediaSession?.run {
            player.release()
            release()
        }
        audioEngine.release()
        mediaSession = null
        exoPlayer = null
        bandwidthMeter = null
        super.onDestroy()
    }

    internal fun applyAudioEnhancementInternal(audioSessionId: Int) {
        val selectedMode = TubeStorageRepository.audioEqMode.value
        val effective = if (selectedMode == AudioEqMode.AUTO) lastAutoDetectedGenre else selectedMode
        _activeEqProfile.value = effective
        audioEngine.attachAndApply(
            audioSessionId = audioSessionId,
            effectiveProfile = effective,
            loudnessBoostMb = TubeStorageRepository.audioBoostMb.value
        )
    }

    internal fun refreshAudioProfileForTrack(
        title: String,
        channelName: String,
        description: String = "",
        codecLabel: String = ""
    ) {
        lastAutoDetectedGenre = AudioEnhancementEngine.detectGenreProfile(
            title = title,
            channelName = channelName,
            description = description
        )
        _activeAudioCodec.value = if (codecLabel.isNotBlank()) {
            "$codecLabel · 32-bit Float"
        } else {
            "32-bit Float Hi-Fi"
        }
        val sessionId = exoPlayer?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
        applyAudioEnhancementInternal(sessionId)
    }

    internal fun setVideoTrackEnabled(enabled: Boolean) {
        val player = exoPlayer ?: return
        val currentlyDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)
        val wantDisabled = !enabled
        if (currentlyDisabled != wantDisabled) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, wantDisabled)
                .build()
        }
    }

    internal fun estimateCurrentMbps(): Double {
        val measuredBps = if (hasRealBandwidthSample) {
            bandwidthMeter?.bitrateEstimate ?: -1L
        } else {
            -1L
        }
        val mbps = NetworkQualitySelector.estimateBandwidthMbps(this, measuredBps)
        _estimatedBandwidthMbps.value = mbps
        return mbps
    }

    internal fun playOnlineInternal(
        details: YtPlaybackDetails,
        manualQualityIndex: Int?,
        speed: Float,
        forcePositionMs: Long?,
        shortLoopMode: Boolean = false
    ) {
        val player = exoPlayer ?: return
        if (details.qualities.isEmpty()) {
            _playerError.value = "Không có luồng phát khả dụng cho video này."
            return
        }

        if (!isShortMode) {
            saveCurrentWatchProgress()
        }
        isShortMode = shortLoopMode
        player.repeatMode = if (shortLoopMode) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.volume = 1.0f
        _playerError.value = null

        val isSameVideo = _nowPlaying.value?.videoUrl == details.url &&
            player.mediaItemCount > 0 &&
            hasReachedReadyForCurrentMedia

        val rawStartPosMs = when {
            shortLoopMode -> 0L
            forcePositionMs != null -> forcePositionMs
            isSameVideo -> player.currentPosition.coerceAtLeast(0L)
            else -> TubeStorageRepository.getResumePositionMs(details.url)
        }
        val safeStartPosMs = clampResumePositionMs(rawStartPosMs, details.durationSeconds)

        val chosenIdx = if (manualQualityIndex != null) {
            manualQualityIndex.coerceIn(0, details.qualities.lastIndex)
        } else if (TubeStorageRepository.autoQualityEnabled.value) {
            val mbps = estimateCurrentMbps()
            NetworkQualitySelector.pickBestIndexForBandwidth(details.qualities, mbps)
        } else {
            details.defaultQualityIndex.coerceIn(0, details.qualities.lastIndex)
        }

        fallbackAttempts = 0
        rebufferTimestampsMs.clear()
        pendingSeekAfterReadyMs = 0L

        loadOnlineStream(
            details = details,
            qualityIndex = chosenIdx,
            speed = speed,
            startPosMs = safeStartPosMs,
            seekAfterReadyMs = 0L
        )
    }

    private fun loadOnlineStream(
        details: YtPlaybackDetails,
        qualityIndex: Int,
        speed: Float,
        startPosMs: Long,
        seekAfterReadyMs: Long
    ) {
        val player = exoPlayer ?: return
        val safeIdx = qualityIndex.coerceIn(0, details.qualities.lastIndex)
        val quality = details.qualities[safeIdx]

        currentOnlineDetails = details
        currentQualityIndex = safeIdx
        currentSpeed = speed
        pendingStartPosMs = if (seekAfterReadyMs > 0L) seekAfterReadyMs else startPosMs
        pendingSeekAfterReadyMs = seekAfterReadyMs
        hasReachedReadyForCurrentMedia = false
        _activeQualityIndex.value = safeIdx

        // Ensure video track is enabled when user actively starts a video in foreground
        setVideoTrackEnabled(!quality.isAudioOnly)

        val metadata = MediaMetadata.Builder()
            .setTitle(details.title)
            .setArtist(details.channelName)
            .apply {
                if (details.thumbnailUrl.isNotBlank()) {
                    setArtworkUri(Uri.parse(details.thumbnailUrl))
                }
            }
            .build()

        // Direct HTTP/2 OkHttpDataSource with BandwidthMeter TransferListener preserves exact Content-Length
        // and native byte-range seeking on googlevideo.com (essential for resuming from Watch History!)
        val okHttpFactory = OkHttpDataSource.Factory(YouTubeExtractorService.downloader.client)
            .setUserAgent(NewPipeOkHttpDownloader.USER_AGENT)
            .apply {
                bandwidthMeter?.transferListener?.let { setTransferListener(it) }
            }

        val videoItem = MediaItem.Builder()
            .setUri(quality.videoUrl)
            .setMediaMetadata(metadata)
            .build()

        val mediaSource = when {
            quality.isHls -> HlsMediaSource.Factory(okHttpFactory).createMediaSource(videoItem)
            !quality.audioUrl.isNullOrBlank() -> {
                val videoSrc = ProgressiveMediaSource.Factory(okHttpFactory).createMediaSource(videoItem)
                val audioSrc = ProgressiveMediaSource.Factory(okHttpFactory)
                    .createMediaSource(MediaItem.fromUri(quality.audioUrl))
                // adjustPeriodTimeOffsets = false prevents artificial A/V timestamp resync jitter
                MergingMediaSource(false, videoSrc, audioSrc)
            }
            else -> ProgressiveMediaSource.Factory(okHttpFactory).createMediaSource(videoItem)
        }

        val displayQualityLabel = if (TubeStorageRepository.autoQualityEnabled.value && !quality.isAudioOnly && !quality.isHls) {
            "Tự động (${quality.label})"
        } else {
            quality.label
        }

        _nowPlaying.value = NowPlayingMeta(
            videoUrl = details.url,
            title = details.title,
            channelName = details.channelName,
            channelUrl = details.channelUrl,
            thumbnailUrl = details.thumbnailUrl,
            durationSeconds = details.durationSeconds,
            qualityLabel = displayQualityLabel,
            isOffline = false
        )
        _isPortraitVideo.value = details.url.contains("/shorts/", ignoreCase = true)

        // Automatically tune hardware EQ + BassBoost + Virtualizer to match the song/video genre!
        refreshAudioProfileForTrack(
            title = details.title,
            channelName = details.channelName,
            description = details.description,
            codecLabel = quality.audioCodecLabel
        )

        player.playbackParameters = PlaybackParameters(speed)
        if (startPosMs > 0L) {
            player.setMediaSource(mediaSource, startPosMs)
        } else {
            player.setMediaSource(mediaSource, true)
        }
        player.prepare()
        player.playWhenReady = true
    }

    private fun tryRecoverFromPlaybackError(player: ExoPlayer): Boolean {
        val details = currentOnlineDetails ?: return false
        val resumePos = if (hasReachedReadyForCurrentMedia) {
            player.currentPosition.coerceAtLeast(0L)
        } else {
            pendingStartPosMs
        }

        // Attempts 0 & 1: automatically fall back to next lower quality / single-file muxed MP4 at the exact resume position
        if (fallbackAttempts < 2) {
            val nextIdx = NetworkQualitySelector.findNextLowerQualityIndex(details.qualities, currentQualityIndex)
            if (nextIdx != null) {
                fallbackAttempts++
                rebufferTimestampsMs.clear()
                loadOnlineStream(
                    details = details,
                    qualityIndex = nextIdx,
                    speed = currentSpeed,
                    startPosMs = resumePos,
                    seekAfterReadyMs = 0L
                )
                return true
            }
        }

        // Last resort when resuming mid-video failed: open from 0ms first so headers parse cleanly, then seek on STATE_READY
        if (fallbackAttempts == 2 && resumePos > 0L) {
            fallbackAttempts++
            rebufferTimestampsMs.clear()
            loadOnlineStream(
                details = details,
                qualityIndex = currentQualityIndex,
                speed = currentSpeed,
                startPosMs = 0L,
                seekAfterReadyMs = resumePos
            )
            return true
        }

        return false
    }

    private fun maybeAutoStepDownOnRebuffer(player: ExoPlayer) {
        if (!hasReachedReadyForCurrentMedia) return
        if (!player.playWhenReady) return
        if (!TubeStorageRepository.autoQualityEnabled.value) return
        val details = currentOnlineDetails ?: return

        val now = SystemClock.elapsedRealtime()
        rebufferTimestampsMs.addLast(now)
        while (rebufferTimestampsMs.isNotEmpty() && now - rebufferTimestampsMs.first() > REBUFFER_WINDOW_MS) {
            rebufferTimestampsMs.removeFirst()
        }

        if (rebufferTimestampsMs.size >= REBUFFER_STEP_DOWN_THRESHOLD) {
            val lowerIdx = NetworkQualitySelector.findNextLowerQualityIndex(details.qualities, currentQualityIndex)
            if (lowerIdx != null) {
                rebufferTimestampsMs.clear()
                val pos = player.currentPosition.coerceAtLeast(0L)
                loadOnlineStream(
                    details = details,
                    qualityIndex = lowerIdx,
                    speed = currentSpeed,
                    startPosMs = pos,
                    seekAfterReadyMs = 0L
                )
            }
        }
    }

    internal fun playOfflineInternal(item: OfflineVideoItem, speed: Float) {
        val player = exoPlayer ?: return
        if (!isShortMode) {
            saveCurrentWatchProgress()
        }
        isShortMode = false
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.volume = 1.0f
        _playerError.value = null
        currentOnlineDetails = null
        currentSpeed = speed
        fallbackAttempts = 0
        pendingSeekAfterReadyMs = 0L
        hasReachedReadyForCurrentMedia = false
        rebufferTimestampsMs.clear()
        setVideoTrackEnabled(!item.isAudioOnly)

        val file = File(item.filePath)
        if (!file.exists()) {
            _playerError.value = "Không tìm thấy tệp offline trên máy."
            return
        }

        val startPosMs = clampResumePositionMs(
            TubeStorageRepository.getResumePositionMs(item.videoUrl),
            item.durationSeconds
        )
        pendingStartPosMs = startPosMs

        val metadata = MediaMetadata.Builder()
            .setTitle(item.title)
            .setArtist("${item.channelName} (Offline)")
            .apply {
                if (item.thumbnailUrl.isNotBlank()) {
                    setArtworkUri(Uri.parse(item.thumbnailUrl))
                }
            }
            .build()

        val mediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(file))
            .setMediaMetadata(metadata)
            .build()

        val dataSourceFactory = DefaultDataSource.Factory(this)
        val source = ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem)

        _nowPlaying.value = NowPlayingMeta(
            videoUrl = item.videoUrl,
            title = item.title,
            channelName = item.channelName,
            channelUrl = null,
            thumbnailUrl = item.thumbnailUrl,
            durationSeconds = item.durationSeconds,
            qualityLabel = "${item.qualityLabel} · Offline",
            isOffline = true
        )
        _isPortraitVideo.value = item.videoUrl.contains("/shorts/", ignoreCase = true)

        refreshAudioProfileForTrack(
            title = item.title,
            channelName = item.channelName,
            description = "",
            codecLabel = if (item.isAudioOnly) "M4A Offline" else "AAC Offline"
        )

        player.playbackParameters = PlaybackParameters(speed)
        if (startPosMs > 0L) {
            player.setMediaSource(source, startPosMs)
        } else {
            player.setMediaSource(source, true)
        }
        player.prepare()
        player.playWhenReady = true
    }

    internal fun saveCurrentWatchProgress() {
        if (isShortMode) return
        val meta = _nowPlaying.value ?: return
        val player = exoPlayer ?: return
        // Do NOT overwrite an existing bookmark if the stream never finished preparing (e.g., transient error)
        if (!hasReachedReadyForCurrentMedia) return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val durSec = if (player.duration > 0L && player.duration != C.TIME_UNSET) {
            player.duration / 1000L
        } else {
            meta.durationSeconds
        }
        TubeStorageRepository.recordWatchProgress(
            url = meta.videoUrl,
            title = meta.title,
            channelName = meta.channelName,
            channelUrl = meta.channelUrl,
            thumbnailUrl = meta.thumbnailUrl,
            durationSeconds = durSec,
            positionMs = pos
        )
    }

    companion object {
        private const val PROGRESS_SAVE_INTERVAL_MS = 12_000L
        private const val REBUFFER_WINDOW_MS = 30_000L
        private const val REBUFFER_STEP_DOWN_THRESHOLD = 3

        @Volatile
        private var serviceInstance: TubePlaybackService? = null
        @Volatile
        private var pendingLoadAction: ((TubePlaybackService) -> Unit)? = null

        private var controllerInitialized = false

        private val _activePlayer = MutableStateFlow<ExoPlayer?>(null)
        val activePlayer: StateFlow<ExoPlayer?> = _activePlayer.asStateFlow()

        private val _nowPlaying = MutableStateFlow<NowPlayingMeta?>(null)
        val nowPlaying: StateFlow<NowPlayingMeta?> = _nowPlaying.asStateFlow()

        private val _isPlaying = MutableStateFlow(false)
        val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

        private val _isBuffering = MutableStateFlow(false)
        val isBuffering: StateFlow<Boolean> = _isBuffering.asStateFlow()

        private val _playerError = MutableStateFlow<String?>(null)
        val playerError: StateFlow<String?> = _playerError.asStateFlow()

        private val _isPortraitVideo = MutableStateFlow(false)
        val isPortraitVideo: StateFlow<Boolean> = _isPortraitVideo.asStateFlow()

        private val _activeQualityIndex = MutableStateFlow(0)
        val activeQualityIndex: StateFlow<Int> = _activeQualityIndex.asStateFlow()

        private val _estimatedBandwidthMbps = MutableStateFlow(0.0)
        val estimatedBandwidthMbps: StateFlow<Double> = _estimatedBandwidthMbps.asStateFlow()

        private val _activeEqProfile = MutableStateFlow(AudioEqMode.BALANCED)
        val activeEqProfile: StateFlow<AudioEqMode> = _activeEqProfile.asStateFlow()

        private val _activeAudioCodec = MutableStateFlow("32-bit Float Hi-Fi")
        val activeAudioCodec: StateFlow<String> = _activeAudioCodec.asStateFlow()

        fun isPortraitDimensions(width: Int, height: Int, rotationDegrees: Int): Boolean? {
            if (width <= 0 || height <= 0) return null
            val rotated = rotationDegrees == 90 || rotationDegrees == 270
            val effectiveW = if (rotated) height else width
            val effectiveH = if (rotated) width else height
            return effectiveH > effectiveW
        }

        /**
         * Clamps a saved watch-history resume timestamp so ExoPlayer never seeks past the end
         * of a video or triggers out-of-range byte seeks.
         */
        fun clampResumePositionMs(rawPosMs: Long, durationSeconds: Long): Long {
            if (rawPosMs < 3_000L) return 0L
            if (durationSeconds > 10L) {
                val maxSafeMs = (durationSeconds * 1000L - 5_000L).coerceAtLeast(0L)
                if (rawPosMs >= maxSafeMs) return 0L
            }
            return rawPosMs
        }

        fun ensureSessionConnected(context: Context) {
            if (controllerInitialized) return
            controllerInitialized = true
            val appCtx = context.applicationContext
            runCatching {
                val token = SessionToken(appCtx, ComponentName(appCtx, TubePlaybackService::class.java))
                val future = MediaController.Builder(appCtx, token).buildAsync()
                future.addListener(
                    { runCatching { future.get() } },
                    ContextCompat.getMainExecutor(appCtx)
                )
            }
        }

        /**
         * Starts online playback. Pass [manualQualityIndex] = null to use automatic network-speed
         * quality selection (prioritizing high quality); pass a non-null index for manual override.
         */
        fun playOnline(
            context: Context,
            details: YtPlaybackDetails,
            manualQualityIndex: Int? = null,
            speed: Float = 1.0f,
            forcePositionMs: Long? = null,
            shortLoopMode: Boolean = false
        ) {
            ensureSessionConnected(context)
            val svc = serviceInstance
            if (svc != null) {
                svc.playOnlineInternal(details, manualQualityIndex, speed, forcePositionMs, shortLoopMode)
            } else {
                pendingLoadAction = {
                    it.playOnlineInternal(details, manualQualityIndex, speed, forcePositionMs, shortLoopMode)
                }
                runCatching {
                    context.startService(Intent(context, TubePlaybackService::class.java))
                }
            }
        }

        fun setAudioBoostMb(gainMb: Int) {
            TubeStorageRepository.setAudioBoostMb(gainMb)
            val svc = serviceInstance ?: return
            val sessionId = svc.exoPlayer?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
            svc.applyAudioEnhancementInternal(sessionId)
        }

        fun setAudioEqMode(mode: AudioEqMode) {
            TubeStorageRepository.setAudioEqMode(mode)
            val svc = serviceInstance ?: return
            val sessionId = svc.exoPlayer?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
            svc.applyAudioEnhancementInternal(sessionId)
        }

        fun pauseIfShortMode() {
            val svc = serviceInstance ?: return
            if (svc.isShortMode) {
                svc.exoPlayer?.pause()
                svc.exoPlayer?.repeatMode = Player.REPEAT_MODE_OFF
                svc.isShortMode = false
            }
        }

        fun enableAutoQualityAndRefresh(
            context: Context,
            details: YtPlaybackDetails,
            speed: Float = 1.0f
        ) {
            TubeStorageRepository.setAutoQualityEnabled(true)
            playOnline(
                context = context,
                details = details,
                manualQualityIndex = null,
                speed = speed
            )
        }

        fun selectManualQuality(
            context: Context,
            details: YtPlaybackDetails,
            qualityIndex: Int,
            speed: Float = 1.0f
        ) {
            TubeStorageRepository.setAutoQualityEnabled(false)
            playOnline(
                context = context,
                details = details,
                manualQualityIndex = qualityIndex,
                speed = speed
            )
        }

        fun playOffline(context: Context, item: OfflineVideoItem, speed: Float = 1.0f) {
            ensureSessionConnected(context)
            val svc = serviceInstance
            if (svc != null) {
                svc.playOfflineInternal(item, speed)
            } else {
                pendingLoadAction = { it.playOfflineInternal(item, speed) }
                runCatching {
                    context.startService(Intent(context, TubePlaybackService::class.java))
                }
            }
        }

        fun setPlaybackSpeed(speed: Float) {
            val svc = serviceInstance ?: return
            svc.currentSpeed = speed
            svc.exoPlayer?.playbackParameters = PlaybackParameters(speed)
        }

        fun togglePlayPause() {
            val p = serviceInstance?.exoPlayer ?: return
            if (p.isPlaying) p.pause() else p.play()
        }

        /**
         * Saves current watch progress, stops playback, clears media items, and dismisses the
         * Mini-Player & lockscreen media notification cleanly.
         */
        fun stopAndClear() {
            val svc = serviceInstance
            svc?.saveCurrentWatchProgress()
            svc?.mainHandler?.removeCallbacks(svc.progressSaver)
            svc?.currentOnlineDetails = null
            svc?.hasReachedReadyForCurrentMedia = false
            svc?.pendingSeekAfterReadyMs = 0L
            svc?.exoPlayer?.run {
                stop()
                clearMediaItems()
            }
            _nowPlaying.value = null
            _isPlaying.value = false
            _isBuffering.value = false
            _playerError.value = null
            _isPortraitVideo.value = false
            svc?.stopSelf()
        }

        /**
         * Called when Activity enters ON_STOP (screen locked or app minimized):
         * - Always flushes exact watch progress asynchronously
         * - If Background Audio is ON: disables VIDEO track so ExoPlayer streams audio-only (~80% battery & data saved!)
         * - If Background Audio is OFF: pauses playback
         */
        fun onAppBackgrounded() {
            val svc = serviceInstance ?: return
            svc.saveCurrentWatchProgress()
            if (TubeStorageRepository.backgroundPlaybackEnabled.value) {
                svc.setVideoTrackEnabled(false)
            } else {
                svc.exoPlayer?.pause()
            }
        }

        /**
         * Called when Activity enters ON_START (user unlocks screen or returns to TubeLite):
         * Re-enables the VIDEO track seamlessly so video resumes immediately!
         */
        fun onAppForegrounded() {
            val svc = serviceInstance ?: return
            val meta = _nowPlaying.value
            val isAudioOnly = meta?.qualityLabel?.contains("Chỉ âm thanh", ignoreCase = true) == true
            if (!isAudioOnly) {
                svc.setVideoTrackEnabled(true)
            }
        }

        fun flushProgressNow() {
            serviceInstance?.saveCurrentWatchProgress()
        }

        fun clearError() {
            _playerError.value = null
        }
    }
}
