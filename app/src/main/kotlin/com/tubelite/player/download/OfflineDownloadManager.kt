package com.tubelite.player.download

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import com.tubelite.player.data.ActiveDownloadState
import com.tubelite.player.data.OfflineVideoItem
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.data.YtPlaybackDetails
import com.tubelite.player.data.YtQualityOption
import com.tubelite.player.youtube.NewPipeOkHttpDownloader
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Downloads YouTube videos (MP4) or audio-only tracks (M4A) for 100% offline playback.
 * Uses Android's native MediaExtractor + MediaMuxer to combine separate 720p/1080p adaptive
 * video and audio tracks cleanly on-device with zero external native binaries.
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

            try {
                if (quality.audioUrl.isNullOrBlank()) {
                    // Single progressive MP4 or M4A audio file
                    updateProgress(details, quality, 0.02f, "Đang tải ${quality.label}...")
                    downloadUrlToFile(quality.videoUrl, finalFile) { frac ->
                        updateProgress(details, quality, frac, "Đang tải ${(frac * 100).toInt()}%...")
                    }
                } else {
                    // Adaptive high-res video + audio -> download both then mux with MediaMuxer
                    updateProgress(details, quality, 0.02f, "Đang tải hình ảnh (${quality.label})...")
                    downloadUrlToFile(quality.videoUrl, tempVideo) { frac ->
                        val total = frac * 0.72f
                        updateProgress(details, quality, total, "Đang tải hình ảnh ${(total * 100).toInt()}%...")
                    }

                    updateProgress(details, quality, 0.74f, "Đang tải âm thanh...")
                    downloadUrlToFile(quality.audioUrl, tempAudio) { frac ->
                        val total = 0.72f + frac * 0.20f
                        updateProgress(details, quality, total, "Đang tải âm thanh ${(total * 100).toInt()}%...")
                    }

                    updateProgress(details, quality, 0.94f, "Đang ghép hình & tiếng (MP4)...")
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
                _lastMessage.value = "Đã tải xong: ${details.title} (${quality.label})"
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

    private suspend fun downloadUrlToFile(
        url: String,
        target: File,
        onProgress: (Float) -> Unit
    ) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", NewPipeOkHttpDownloader.USER_AGENT)
            .build()

        YouTubeExtractorService.downloader.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}")
            }
            val body = response.body ?: throw IllegalStateException("Phản hồi rỗng")
            val contentLength = body.contentLength()
            var copied = 0L
            var lastReported = 0L
            val buffer = ByteArray(32 * 1024)

            body.byteStream().use { input ->
                FileOutputStream(target).use { output ->
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (contentLength > 0L && copied - lastReported >= 128 * 1024L) {
                            lastReported = copied
                            onProgress((copied.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    output.flush()
                }
            }
            onProgress(1f)
        }
    }

    private fun muxVideoAndAudio(videoFile: File, audioFile: File, outputFile: File) {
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
