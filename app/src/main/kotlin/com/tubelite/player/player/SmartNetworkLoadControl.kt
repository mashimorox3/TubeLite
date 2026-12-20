package com.tubelite.player.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultAllocator

/**
 * Dynamically adapts ExoPlayer's buffering behavior to the active network:
 * - Cellular / Metered (4G/5G): strict minimal buffer (4s-10s ahead, 2s back-buffer, no preloading)
 *   so TubeLite NEVER downloads the entire video ahead and saves mobile data when skipping!
 * - Unmetered Wi-Fi: generous smooth buffer (20s-50s ahead, 10s back-buffer) for instant scrubbing.
 */
@OptIn(UnstableApi::class)
class SmartNetworkLoadControl(
    private val isUnmeteredWifi: () -> Boolean
) : LoadControl {

    private val sharedAllocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)

    private val wifiControl: DefaultLoadControl = DefaultLoadControl.Builder()
        .setAllocator(sharedAllocator)
        .setBufferDurationsMs(
            WIFI_MIN_BUFFER_MS,
            WIFI_MAX_BUFFER_MS,
            1_000,
            2_000
        )
        .setBackBuffer(WIFI_BACK_BUFFER_MS, true)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    private val cellularControl: DefaultLoadControl = DefaultLoadControl.Builder()
        .setAllocator(sharedAllocator)
        .setBufferDurationsMs(
            CELLULAR_MIN_BUFFER_MS,
            CELLULAR_MAX_BUFFER_MS,
            1_000,
            1_500
        )
        .setBackBuffer(CELLULAR_BACK_BUFFER_MS, false)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    private fun activeControl(): DefaultLoadControl =
        if (isUnmeteredWifi()) wifiControl else cellularControl

    override fun onPrepared(playerId: PlayerId) {
        wifiControl.onPrepared(playerId)
        cellularControl.onPrepared(playerId)
    }

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) {
        wifiControl.onTracksSelected(parameters, trackGroups, trackSelections)
        cellularControl.onTracksSelected(parameters, trackGroups, trackSelections)
    }

    override fun onStopped(playerId: PlayerId) {
        wifiControl.onStopped(playerId)
        cellularControl.onStopped(playerId)
    }

    override fun onReleased(playerId: PlayerId) {
        wifiControl.onReleased(playerId)
        cellularControl.onReleased(playerId)
    }

    override fun getAllocator(playerId: PlayerId): Allocator = sharedAllocator

    override fun getBackBufferDurationUs(playerId: PlayerId): Long =
        activeControl().getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean =
        activeControl().retainBackBufferFromKeyframe(playerId)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean =
        activeControl().shouldContinueLoading(parameters)

    override fun shouldContinuePreloading(
        playerId: PlayerId,
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long
    ): Boolean {
        if (!isUnmeteredWifi()) return false
        return wifiControl.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)
    }

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean =
        activeControl().shouldStartPlayback(parameters)

    companion object {
        const val WIFI_MIN_BUFFER_MS = 20_000
        const val WIFI_MAX_BUFFER_MS = 50_000
        const val WIFI_BACK_BUFFER_MS = 10_000

        // Strict data-saver cap on cellular so TubeLite never over-downloads unwatched video
        const val CELLULAR_MIN_BUFFER_MS = 4_000
        const val CELLULAR_MAX_BUFFER_MS = 10_000
        const val CELLULAR_BACK_BUFFER_MS = 2_000
    }
}
