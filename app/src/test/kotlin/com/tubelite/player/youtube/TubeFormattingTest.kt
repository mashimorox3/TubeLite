package com.tubelite.player.youtube

import com.tubelite.player.data.CachedWifiVideoItem
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.WatchHistoryEntry
import com.tubelite.player.data.YtQualityOption
import com.tubelite.player.download.ParallelDownloadEngine
import com.tubelite.player.download.SmartWifiCacheManager
import com.tubelite.player.ota.OtaUpdateManager
import com.tubelite.player.player.AudioEnhancementEngine
import com.tubelite.player.player.AudioEqMode
import com.tubelite.player.player.DeviceCodecHelper
import com.tubelite.player.player.NetworkQualitySelector
import com.tubelite.player.player.SmartNetworkLoadControl
import com.tubelite.player.player.TubePlaybackService
import com.tubelite.player.player.shouldKeepScreenAwake
import com.tubelite.player.ui.tiktok.TikTokExtractor
import com.tubelite.player.ui.vault.AntiDpiSocketFactory
import com.tubelite.player.ui.vault.PrivateHubExtractor
import com.tubelite.player.ui.vault.PrivateVaultFilter
import com.tubelite.player.ui.vault.VaultNetworkClient
import com.tubelite.player.ui.vault.VaultPasscodeManager
import com.tubelite.player.ui.vault.VaultStoryboardSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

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
    fun detectsPortraitAndLandscapeVideoDimensionsIncludingRotation() {
        assertFalse(TubePlaybackService.isPortraitDimensions(1920, 1080, 0)!!)
        assertTrue(TubePlaybackService.isPortraitDimensions(1080, 1920, 0)!!)
        // 1920x1080 video with 90-degree rotation metadata displays as vertical portrait!
        assertTrue(TubePlaybackService.isPortraitDimensions(1920, 1080, 90)!!)
        assertNull(TubePlaybackService.isPortraitDimensions(0, 0, 0))
    }

    @Test
    fun clampsHistoryResumeTimestampSafely() {
        // Too close to start (< 3s) -> start from 0
        assertEquals(0L, TubePlaybackService.clampResumePositionMs(2_000L, 600L))
        // Normal mid-video resume (08:39 on a 4-hour video) -> preserved accurately
        assertEquals(519_000L, TubePlaybackService.clampResumePositionMs(519_000L, 14_400L))
        // Past near-end -> restart cleanly from 0 instead of out-of-range seek error
        assertEquals(0L, TubePlaybackService.clampResumePositionMs(597_000L, 600L))
        // Unknown duration -> keep saved position
        assertEquals(519_000L, TubePlaybackService.clampResumePositionMs(519_000L, 0L))
    }

    @Test
    fun extractsCanonicalYouTubeVideoIdAcrossUrlFormats() {
        assertEquals("dQw4w9WgXcQ", TubeStorageRepository.extractYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", TubeStorageRepository.extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ?t=42"))
        assertEquals("dQw4w9WgXcQ", TubeStorageRepository.extractYouTubeVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertNull(TubeStorageRepository.extractYouTubeVideoId("https://example.com/video"))
    }

    @Test
    fun selectsHighestSmoothQualityForNetworkSpeedAndStepsDownCleanly() {
        val qualities = listOf(
            YtQualityOption("a1080", "1080p", 1080, "v1080", "a"),
            YtQualityOption("a720", "720p", 720, "v720", "a"),
            YtQualityOption("a480", "480p", 480, "v480", "a"),
            YtQualityOption("m360", "360p", 360, "v360", null),
            YtQualityOption("audio", "Chỉ âm thanh", 0, "a", null, isAudioOnly = true)
        )

        // Prioritizes 1080p on good Wi-Fi/5G (>= 5.5 Mbps)
        assertEquals(0, NetworkQualitySelector.pickBestIndexForBandwidth(qualities, 12.0))
        assertEquals(0, NetworkQualitySelector.pickBestIndexForBandwidth(qualities, 5.5))
        // 720p on steady 4G (>= 2.5 Mbps)
        assertEquals(1, NetworkQualitySelector.pickBestIndexForBandwidth(qualities, 3.2))
        // 480p on moderate link (>= 1.2 Mbps)
        assertEquals(2, NetworkQualitySelector.pickBestIndexForBandwidth(qualities, 1.5))
        // 360p on slow link (< 1.2 Mbps)
        assertEquals(3, NetworkQualitySelector.pickBestIndexForBandwidth(qualities, 0.7))

        // Step-down chain: 1080p -> 720p -> 480p -> 360p (muxed) -> null
        assertEquals(1, NetworkQualitySelector.findNextLowerQualityIndex(qualities, 0))
        assertEquals(2, NetworkQualitySelector.findNextLowerQualityIndex(qualities, 1))
        assertEquals(3, NetworkQualitySelector.findNextLowerQualityIndex(qualities, 2))
        assertNull(NetworkQualitySelector.findNextLowerQualityIndex(qualities, 3))
    }

    @Test
    fun hasDefaultOtaSourceNewCategoriesAndCleansUpApkCache() {
        assertEquals("mashimorox3/TubeLite", OtaUpdateManager.DEFAULT_OTA_SOURCE)

        val ids = YouTubeExtractorService.categories.map { it.id }
        assertTrue(ids.contains("new_movies"))
        assertTrue(ids.contains("xuyen_khong"))

        // Verify custom category add/remove/reset + default loudness boost
        val added = TubeStorageRepository.addCustomCategory("Phim Kiếm Hiệp")
        assertTrue(added != null)
        assertTrue(TubeStorageRepository.customCategories.value.any { it.label == "Phim Kiếm Hiệp" })
        TubeStorageRepository.removeCustomCategory(added!!.id)
        assertFalse(TubeStorageRepository.customCategories.value.any { it.label == "Phim Kiếm Hiệp" })
        TubeStorageRepository.resetCategoriesToDefault()
        assertEquals(450, TubeStorageRepository.DEFAULT_AUDIO_BOOST_MB)

        val tempDir = Files.createTempDirectory("tubelite_ota_test").toFile()
        try {
            val apk = File(tempDir, "TubeLite-v1.2.1.apk").apply { writeText("fake") }
            val other = File(tempDir, "keep.json").apply { writeText("{}") }

            val removed = OtaUpdateManager.cleanupDownloadedApks(tempDir)
            assertEquals(1, removed)
            assertFalse(apk.exists())
            assertTrue(other.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun buildsExactParallelChunkRangesAndFormatsSpeed() {
        val ranges = ParallelDownloadEngine.buildChunkRanges(totalLength = 5_000_000L, chunkSizeBytes = 2_000_000L)
        assertEquals(3, ranges.size)
        assertEquals(0L..1_999_999L, ranges[0])
        assertEquals(2_000_000L..3_999_999L, ranges[1])
        assertEquals(4_000_000L..4_999_999L, ranges[2])
        assertEquals(52_428_800L, ParallelDownloadEngine.parseTotalSizeFromContentRange("bytes 0-0/52428800"))
        assertEquals("12.5 MB/s", ParallelDownloadEngine.formatSpeed(12.5 * 1024.0 * 1024.0))
    }

    @Test
    fun partitionsExpiredWifiCacheEntriesAfter7DaysAndEnforcesCellularDataSaverBuffer() {
        val now = 1_000_000_000_000L
        val validItem = CachedWifiVideoItem(
            videoId = "abc12345678",
            videoUrl = "https://youtube.com/watch?v=abc12345678",
            title = "Valid",
            channelName = "Ch",
            thumbnailUrl = "",
            filePath = "/tmp/valid.mp4",
            qualityLabel = "720p",
            durationSeconds = 300L,
            fileSizeBytes = 20_000_000L,
            cachedAtMillis = now - 2L * 86_400_000L,
            expiresAtMillis = now + 5L * 86_400_000L
        )
        val expiredItem = validItem.copy(
            videoId = "old12345678",
            expiresAtMillis = now - 1_000L
        )

        val (valid, expired) = SmartWifiCacheManager.partitionExpiredEntries(listOf(validItem, expiredItem), now)
        assertEquals(1, valid.size)
        assertEquals("abc12345678", valid[0].videoId)
        assertEquals(1, expired.size)
        assertEquals("old12345678", expired[0].videoId)
        assertEquals(5, SmartWifiCacheManager.remainingDays(validItem.expiresAtMillis, now))
        assertEquals(0, SmartWifiCacheManager.remainingDays(expiredItem.expiresAtMillis, now))

        // Cellular buffer must stay strictly smaller than Wi-Fi buffer to save mobile data
        assertTrue(SmartNetworkLoadControl.CELLULAR_MAX_BUFFER_MS < SmartNetworkLoadControl.WIFI_MAX_BUFFER_MS)
        assertTrue(SmartNetworkLoadControl.CELLULAR_MAX_BUFFER_MS <= 10_000)
    }

    @Test
    fun keepsScreenAwakeDuringNormalVideoPlaybackButAllowsSleepWhenPausedOrAudioOnly() {
        // Normal (non-fullscreen) active video playback MUST keep screen awake!
        assertTrue(shouldKeepScreenAwake(isPlaying = true, isBuffering = false, isFullscreen = false, isAudioOnly = false))
        assertTrue(shouldKeepScreenAwake(isPlaying = false, isBuffering = true, isFullscreen = false, isAudioOnly = false))
        // Paused in normal mode -> allow screen to sleep to save battery
        assertFalse(shouldKeepScreenAwake(isPlaying = false, isBuffering = false, isFullscreen = false, isAudioOnly = false))
        // Audio-only mode -> never force screen awake
        assertFalse(shouldKeepScreenAwake(isPlaying = true, isBuffering = false, isFullscreen = false, isAudioOnly = true))
    }

    @Test
    fun detectsMusicGenresAndInterpolatesEqCurveSmoothly() {
        assertEquals(
            AudioEqMode.BASS_EDM,
            AudioEnhancementEngine.detectGenreProfile("Nonstop Vinahouse 2026 Remix Bass Cực Mạnh", "DJ Channel")
        )
        assertEquals(
            AudioEqMode.ACOUSTIC_BALLAD,
            AudioEnhancementEngine.detectGenreProfile("Liên Khúc Nhạc Vàng Bolero Trữ Tình Hay Nhất", "Bolero Music")
        )
        assertEquals(
            AudioEqMode.POP_HIFI,
            AudioEnhancementEngine.detectGenreProfile("Sơn Tùng M-TP | Official MV", "Music Channel")
        )
        assertEquals(
            AudioEqMode.LIVE_ROCK,
            AudioEnhancementEngine.detectGenreProfile("Live Concert Symphony Orchestra Performance")
        )
        assertEquals(
            AudioEqMode.VOICE_PODCAST,
            AudioEnhancementEngine.detectGenreProfile("P1 Review Phim Xuyên Không Cổ Trang", "Review Phim")
        )

        // Verify log-frequency interpolation works cleanly for arbitrary band center frequencies
        val bassProfile = AudioEnhancementEngine.acousticProfileFor(AudioEqMode.BASS_EDM)
        val voiceProfile = AudioEnhancementEngine.acousticProfileFor(AudioEqMode.VOICE_PODCAST)
        assertTrue(AudioEnhancementEngine.interpolateGainForFrequencyHz(60, bassProfile) >= 400)
        assertTrue(AudioEnhancementEngine.interpolateGainForFrequencyHz(60, voiceProfile) < 0)
        assertTrue(AudioEnhancementEngine.interpolateGainForFrequencyHz(3000, voiceProfile) > 250)
    }

    @Test
    fun filtersPrivateVaultAdsAndMatchesSecretTriggers() {
        assertTrue(PrivateVaultFilter.isSecretTrigger("#ph"))
        assertTrue(PrivateVaultFilter.isSecretTrigger("  #PH "))
        assertFalse(PrivateVaultFilter.isSecretTrigger("nhạc trẻ"))

        assertTrue(PrivateVaultFilter.isAllowedNavigationHost("www.pornhub.com"))
        assertTrue(PrivateVaultFilter.isAllowedNavigationHost("rt.pornhub.com"))
        assertFalse(PrivateVaultFilter.isAllowedNavigationHost("ads.trafficjunky.net"))

        assertTrue(PrivateVaultFilter.isBlockedAdUrl("https://ads.trafficjunky.net/banner.js"))
        assertTrue(PrivateVaultFilter.isBlockedAdUrl("https://syndication.exoclick.com/pop"))
        assertFalse(PrivateVaultFilter.isBlockedAdUrl("https://www.pornhub.com/view_video.php?viewkey=123"))
    }

    @Test
    fun parsesPrivateHubListingFlashvarsAndStoryboardCoordinates() {
        val sampleHtml = """
            <li data-video-vkey="ph65abc12345">
              <img data-thumb_url="https://ei.phncdn.com/videos/demo/thumb.jpg" />
              <var class="duration">12:34</var>
              <span class="title"><a href="/view_video.php?viewkey=ph65abc12345" title="Sample Native Video">Sample Native Video</a></span>
              <span class="views"><var>1.2M</var></span>
            </li>
        """.trimIndent()
        val parsed = PrivateHubExtractor.parseListingHtml(sampleHtml)
        assertEquals(1, parsed.size)
        assertEquals("ph65abc12345", parsed[0].viewkey)
        assertEquals("Sample Native Video", parsed[0].title)
        assertEquals("12:34", parsed[0].durationText)

        val scriptHtml = """<script>var flashvars_998877 = {"video_title":"Demo","video_duration":600,"nested":{"a":1}}; var next = 2;</script>"""
        val extracted = PrivateHubExtractor.extractFlashvarsJson(scriptHtml)
        assertTrue(extracted != null && extracted.contains("\"video_duration\":600"))

        val spec = VaultStoryboardSpec(
            urlPattern = "https://ei.phncdn.com/v/S{0}.jpg",
            samplingFrequencySec = 10,
            thumbWidth = 160,
            thumbHeight = 90
        )
        // At 265s with 10s sampling -> frame 26 -> sheet 1 (25 tiles/sheet), tile 1
        val (sheetUrl, tileIdx) = PrivateHubExtractor.resolveStoryboardCoordinates(spec, 265L, 25)
        assertEquals("https://ei.phncdn.com/v/S1.jpg", sheetUrl)
        assertEquals(1, tileIdx)
    }

    @Test
    fun parsesTikTokFeedUsDohJsonPornstarsAndValidatesPasscodeHash() {
        // 1. TikTok feed JSON parsing
        val ttJson = """
            {
              "code": 0,
              "data": {
                "cursor": 15,
                "videos": [
                  {
                    "video_id": "73829101",
                    "title": "Demo TikTok VN",
                    "play": "https://cdn.example/play.mp4",
                    "hdplay": "https://cdn.example/hd.mp4",
                    "cover": "https://cdn.example/cover.jpg",
                    "duration": 24,
                    "play_count": 150000,
                    "digg_count": 12400,
                    "comment_count": 320,
                    "author": { "unique_id": "creator_vn", "nickname": "Creator VN", "avatar": "https://cdn.example/av.jpg" }
                  }
                ]
              }
            }
        """.trimIndent()
        val page = TikTokExtractor.parseFeedJson(ttJson)
        assertEquals(1, page.items.size)
        assertEquals(15L, page.nextCursor)
        assertEquals("https://cdn.example/hd.mp4", page.items[0].bestPlayUrl)
        assertEquals("12.4K", TikTokExtractor.formatCompactCount(page.items[0].likeCount))

        // 2. US DoH JSON Answer parsing (1.1.1.1 / 8.8.8.8)
        val dohJson = """{"Status":0,"Answer":[{"name":"www.pornhub.com","type":1,"TTL":300,"data":"66.254.114.41"}]}"""
        val ips = VaultNetworkClient.parseDohAnswerIps(dohJson)
        assertEquals(listOf("66.254.114.41"), ips)

        // 3. Pornstars HTML parsing
        val starsHtml = """
            <li class="pornstar">
              <span class="rank_number">1</span>
              <a href="/pornstar/sample-star" title="Sample Star">
                <img data-thumb_url="https://ei.phncdn.com/stars/sample.jpg" alt="Sample Star" />
              </a>
              <span class="pornStarName">Sample Star</span>
              <span class="videosNumber">142 Videos</span>
            </li>
        """.trimIndent()
        val stars = PrivateHubExtractor.parsePornstarsHtml(starsHtml)
        assertEquals(1, stars.size)
        assertEquals("/pornstar/sample-star", stars[0].profilePath)
        assertEquals("Sample Star", stars[0].name)
        assertEquals("#1", stars[0].rankText)

        // 4. Passcode validation & SHA-256 hashing
        assertTrue(VaultPasscodeManager.isValidPin("1234"))
        assertFalse(VaultPasscodeManager.isValidPin("12"))
        assertFalse(VaultPasscodeManager.isValidPin("abcd"))
        assertEquals(VaultPasscodeManager.hashPin("2468"), VaultPasscodeManager.hashPin("2468"))
        assertFalse(VaultPasscodeManager.hashPin("2468") == VaultPasscodeManager.hashPin("1357"))

        // 5. Anti-DPI TLS ClientHello detection & slicing + US ECS DoH query builder
        val fakeClientHello = ByteArray(256).apply {
            this[0] = 0x16.toByte()
            this[1] = 0x03.toByte()
            this[2] = 0x01.toByte()
            this[5] = 0x01.toByte()
        }
        assertTrue(AntiDpiSocketFactory.isTlsClientHello(fakeClientHello, 0, fakeClientHello.size))
        val slices = AntiDpiSocketFactory.computeClientHelloSlices(256)
        assertEquals(2, slices.first())
        assertEquals(256, slices.sum())
        assertTrue(
            VaultNetworkClient.buildDohQueryUrl("https://dns.google/resolve", "www.pornhub.com", true)
                .contains("edns_client_subnet=")
        )
    }
}
