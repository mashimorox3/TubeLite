package com.tubelite.player.youtube

import com.tubelite.player.data.WatchHistoryEntry
import com.tubelite.player.player.DeviceCodecHelper
import com.tubelite.player.player.TubePlaybackService
import com.tubelite.player.player.YouTubeChunkedDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TubeFormattingTest {

    @Test
    fun formatsDurationsViewsAndSizes() {
        assertEquals("4:05", YouTubeExtractorService.formatDuration(245))
        assertEquals("1:02:03", YouTubeExtractorService.formatDuration(3723))
        assertEquals("1.5 Tr lượt xem", YouTubeExtractorService.formatViews(1_500_000))
        assertEquals("24.0 MB", YouTubeExtractorService.formatFileSize(24L * 1024L * 1024L))
    }

    @Test
    fun computesWatchProgressFractionSafely() {
        val entry = WatchHistoryEntry(
            url = "https://youtube.com/watch?v=abc",
            title = "Demo",
            channelName = "Channel",
            channelUrl = null,
            thumbnailUrl = "",
            durationSeconds = 200L,
            lastPositionMs = 50_000L,
            watchedAtMillis = 1L
        )
        assertEquals(0.25f, entry.progressFraction, 0.001f)
    }

    @Test
    fun prioritizesHardwareH264OverVp9AndDemotesSoftwareAv1() {
        val h264 = DeviceCodecHelper.scoreVideoCodec("avc1.640028", hasHwVp9 = true, hasHwAv1 = false)
        val vp9 = DeviceCodecHelper.scoreVideoCodec("vp09.00.41.08", hasHwVp9 = true, hasHwAv1 = false)
        val swAv1 = DeviceCodecHelper.scoreVideoCodec("av01.0.05M.08", hasHwVp9 = true, hasHwAv1 = false)
        val hwAv1 = DeviceCodecHelper.scoreVideoCodec("av01.0.05M.08", hasHwVp9 = true, hasHwAv1 = true)

        assertTrue(h264 > vp9)
        assertTrue(vp9 > hwAv1)
        assertEquals(-1, swAv1)
    }

    @Test
    fun parsesTotalSizeFromContentRangeHeader() {
        assertEquals(
            52428800L,
            YouTubeChunkedDataSource.parseTotalSizeFromContentRange("bytes 0-4194303/52428800")
        )
        assertEquals(
            -1L,
            YouTubeChunkedDataSource.parseTotalSizeFromContentRange("bytes 0-100/*")
        )
    }

    @Test
    fun detectsPortraitAndLandscapeVideoDimensionsIncludingRotation() {
        assertFalse(TubePlaybackService.isPortraitDimensions(1920, 1080, 0)!!)
        assertTrue(TubePlaybackService.isPortraitDimensions(1080, 1920, 0)!!)
        // 1920x1080 video with 90-degree rotation metadata displays as vertical portrait!
        assertTrue(TubePlaybackService.isPortraitDimensions(1920, 1080, 90)!!)
        assertNull(TubePlaybackService.isPortraitDimensions(0, 0, 0))
    }
}
