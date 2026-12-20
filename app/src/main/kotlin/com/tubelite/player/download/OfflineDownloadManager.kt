package com.tubelite.player.download

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.os.SystemClock
import com.tubelite.player.data.ActiveDownloadState
import com.tubelite.player.data.OfflineVideoItem
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtPlaybackDetails
import com.tubelite.player.data.YtQualityOption
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Maximum-speed offline downloader (MP4 / M4A):
 * - Uses ParallelDownloadEngine (6 concurrent 2MB Range connections over dedicated HTTP pool)
 * - Downloads adaptive video and audio streams SIMULTANEOUSLY to saturate full Wi-Fi / 5G speed
 * - Uses Android's native MediaExtractor + MediaMuxer on-device with zero external native binaries
 */
object OfflineDownloadManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    private val _activeDownload = MutableStateFlow<ActiveDownloadState?>(null)
    val activeDownload: StateFlow<ActiveDownloadState?> = _activeDownload.asStateFlow()

    private val _lastMessage = MutableStateFlow<String?>(null)
    val lastMessage: StateFlow<String?> = _lastMessage.asStateFlow()

    fun clearMessage() {
        _lastMessage.value = null
    }

    fun cancelActiveDownload() {
        activeJob?.cancel()
        activeJob = null
        _activeDownload.value = null
        _lastMessage.value = "Đã hủy tải xuống"
    }

    fun startDownload(
        context: Context,
        details: YtPlaybackDetails,
        quality: YtQualityOption
    ) {
        if (quality.isHls) {
            _lastMessage.value = "Không hỗ trợ tải luồng phát trực tiếp (Live HLS)."
            return
        }
        if (_activeDownload.value != null) {
            _lastMessage.value = "Đang có 1 video đang tải, vui lòng chờ xong hoặc hủy trước."
            return
        }

        val appCtx = context.applicationContext
        _lastMessage.value = null
        activeJob = scope.launch {
            val id = UUID.randomUUID().toString()
            val outDir = TubeStorageRepository.getOfflineDirectory(appCtx)
            val ext = if (quality.isAudioOnly) "m4a" else "mp4"
            val finalFile = File(outDir, "$id.$ext")
            val tempVideo = File(outDir, "$id.vtmp")
            val tempAudio = File(outDir, "$id.atmp")

            val client = YouTubeExtractorService.downloader.downloadClient
            val startTimeMs = SystemClock.elapsedRealtime()
            val downloadedBytes = AtomicLong(0L)
            val lastEmitTimeMs = AtomicLong(0L)

            try {
                updateProgress(details, quality, 0.02f, "Đang tăng tốc đa luồng (${quality.label})...")

                val effectiveAudioUrl = quality.downloadAudioUrl ?: quality.audioUrl
                if (effectiveAudioUrl.isNullOrBlank() || quality.isAudioOnly) {
                    val targetUrl = if (quality.isAudioOnly) {
                        quality.downloadAudioUrl ?: quality.videoUrl
                    } else {
                        quality.videoUrl
                    }
                    val probe = ParallelDownloadEngine.probeStream(client, targetUrl)
                    val totalBytes = probe.totalBytes.coerceAtLeast(1L)

                    ParallelDownloadEngine.downloadToFile(
                        client = client,
                        url = targetUrl,
                        target = finalFile,
                        concurrency = 6,
                        preProbed = probe
                    ) { delta ->
                        val done = downloadedBytes.addAndGet(delta).coerceAtLeast(0L)
                        emitThrottledSpeedProgress(
                            details = details,
                            quality = quality,
                            doneBytes = done,
                            totalBytes = if (probe.totalBytes > 0L) totalBytes else -1L,
                            maxFraction = 0.98f,
                            startTimeMs = startTimeMs,
                            lastEmitTimeMs = lastEmitTimeMs
                        )
                    }
                } else {
                    // Probe & download video + audio streams IN PARALLEL at full line rate!
                    coroutineScope {
                        val videoProbeDeferred = async(Dispatchers.IO) {
                            ParallelDownloadEngine.probeStream(client, quality.videoUrl)
                        }
                        val audioProbeDeferred = async(Dispatchers.IO) {
                            ParallelDownloadEngine.probeStream(client, effectiveAudioUrl)
                        }
                        val videoProbe = videoProbeDeferred.await()
                        val audioProbe = audioProbeDeferred.await()

                        val combinedTotal = if (videoProbe.totalBytes > 0L && audioProbe.totalBytes > 0L) {
                            videoProbe.totalBytes + audioProbe.totalBytes
                        } else {
                            -1L
                        }

                        val videoJob = async(Dispatchers.IO) {
                            ParallelDownloadEngine.downloadToFile(
                                client = client,
                                url = quality.videoUrl,
                                target = tempVideo,
                                concurrency = 6,
                                preProbed = videoProbe
                            ) { delta ->
                                val done = downloadedBytes.addAndGet(delta).coerceAtLeast(0L)
                                emitThrottledSpeedProgress(
                                    details = details,
                                    quality = quality,
                                    doneBytes = done,
                                    totalBytes = combinedTotal,
                                    maxFraction = 0.93f,
                                    startTimeMs = startTimeMs,
                                    lastEmitTimeMs = lastEmitTimeMs
                                )
                            }
                        }

                        val audioJob = async(Dispatchers.IO) {
                            ParallelDownloadEngine.downloadToFile(
                                client = client,
                                url = effectiveAudioUrl,
                                target = tempAudio,
                                concurrency = 3,
                                preProbed = audioProbe
                            ) { delta ->
                                val done = downloadedBytes.addAndGet(delta).coerceAtLeast(0L)
                                emitThrottledSpeedProgress(
                                    details = details,
                                    quality = quality,
                                    doneBytes = done,
                                    totalBytes = combinedTotal,
                                    maxFraction = 0.93f,
                                    startTimeMs = startTimeMs,
                                    lastEmitTimeMs = lastEmitTimeMs
                                )
                            }
                        }

                        awaitAll(videoJob, audioJob)
                    }

                    updateProgress(details, quality, 0.95f, "Đang ghép hình & tiếng (MP4)...")
                    muxVideoAndAudio(tempVideo, tempAudio, finalFile)
                }

                if (!finalFile.exists() || finalFile.length() <= 0L) {
                    throw IllegalStateException("Tệp tải về bị trống")
                }

                TubeStorageRepository.addOfflineVideo(
                    OfflineVideoItem(
                        id = id,
                        videoUrl = details.url,
                        title = details.title,
                        channelName = details.channelName,
                        thumbnailUrl = details.thumbnailUrl,
                        filePath = finalFile.absolutePath,
                        qualityLabel = quality.label,
                        isAudioOnly = quality.isAudioOnly,
                        durationSeconds = details.durationSeconds,
                        fileSizeBytes = finalFile.length(),
                        downloadedAtMillis = System.currentTimeMillis()
                    )
                )
                val elapsedSec = ((SystemClock.elapsedRealtime() - startTimeMs) / 1000.0).coerceAtLeast(0.5)
                val avgSpeed = ParallelDownloadEngine.formatSpeed(finalFile.length() / elapsedSec)
                _lastMessage.value = "Đã tải xong: ${details.title} (${quality.label} · TB $avgSpeed)"
            } catch (_: CancellationException) {
                finalFile.delete()
            } catch (e: Exception) {
                finalFile.delete()
                _lastMessage.value = "Lỗi tải xuống: ${e.message ?: "Thử chọn chất lượng khác (360p/Âm thanh)"}"
            } finally {
                tempVideo.delete()
                tempAudio.delete()
                _activeDownload.value = null
                activeJob = null
            }
        }
    }

    private fun emitThrottledSpeedProgress(
        details: YtPlaybackDetails,
        quality: YtQualityOption,
        doneBytes: Long,
        totalBytes: Long,
        maxFraction: Float,
        startTimeMs: Long,
        lastEmitTimeMs: AtomicLong
    ) {
        val now = SystemClock.elapsedRealtime()
        val prev = lastEmitTimeMs.get()
        if (now - prev < 180L) return
        if (!lastEmitTimeMs.compareAndSet(prev, now)) return

        val elapsedSec = ((now - startTimeMs) / 1000.0).coerceAtLeast(0.2)
        val speedStr = ParallelDownloadEngine.formatSpeed(doneBytes / elapsedSec)
        if (totalBytes > 0L) {
            val rawFrac = (doneBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            val pct = (rawFrac * 100).toInt()
            updateProgress(
                details = details,
                quality = quality,
                progress = rawFrac * maxFraction,
                status = "Đang tải $pct% · $speedStr"
            )
        } else {
            val loadedMb = YouTubeExtractorService.formatFileSize(doneBytes)
            updateProgress(
                details = details,
                quality = quality,
                progress = 0.5f,
                status = "Đã tải $loadedMb · $speedStr"
            )
        }
    }

    private fun updateProgress(
        details: YtPlaybackDetails,
        quality: YtQualityOption,
        progress: Float,
        status: String
    ) {
        _activeDownload.value = ActiveDownloadState(
            videoUrl = details.url,
            title = details.title,
            qualityLabel = quality.label,
            progress = progress.coerceIn(0f, 1f),
            statusText = status
        )
    }

    internal fun muxVideoAndAudio(videoFile: File, audioFile: File, outputFile: File) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            val videoTrackIdx = findTrackIndex(videoExtractor, "video/")
            val audioTrackIdx = findTrackIndex(audioExtractor, "audio/")
            if (videoTrackIdx < 0 || audioTrackIdx < 0) {
                throw IllegalStateException("Định dạng luồng không tương thích để ghép MP4")
            }

            videoExtractor.selectTrack(videoTrackIdx)
            audioExtractor.selectTrack(audioTrackIdx)

            val videoFormat = videoExtractor.getTrackFormat(videoTrackIdx)
            val audioFormat = audioExtractor.getTrackFormat(audioTrackIdx)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVideoTrack = muxer.addTrack(videoFormat)
            val outAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val buffer = ByteBuffer.allocate(1024 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()

            copyTrackSamples(videoExtractor, muxer, outVideoTrack, buffer, bufferInfo)
            copyTrackSamples(audioExtractor, muxer, outAudioTrack, buffer, bufferInfo)

            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    private fun findTrackIndex(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith(mimePrefix)) return i
        }
        return -1
    }

    private fun copyTrackSamples(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        outTrackIndex: Int,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo
    ) {
        while (true) {
            buffer.clear()
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) break
            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = extractor.sampleTime
            @Suppress("DEPRECATION")
            info.flags = extractor.sampleFlags
            muxer.writeSampleData(outTrackIndex, buffer, info)
            extractor.advance()
        }
    }
}
