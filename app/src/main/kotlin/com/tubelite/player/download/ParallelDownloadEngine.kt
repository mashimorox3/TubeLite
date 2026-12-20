package com.tubelite.player.download

import com.tubelite.player.youtube.NewPipeOkHttpDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class StreamProbeResult(
    val totalBytes: Long,
    val supportsRange: Boolean
)

/**
 * High-speed multi-threaded HTTP Range downloader designed to saturate maximum Wi-Fi / 5G
 * bandwidth by splitting files into 2 MB concurrent ranges (bypassing YouTube single-stream
 * throttling) and writing directly via positional FileChannel with zero temp chunk merge.
 */
object ParallelDownloadEngine {

    const val DEFAULT_CHUNK_SIZE_BYTES = 2L * 1024L * 1024L
    const val MIN_PARALLEL_SIZE_BYTES = 1L * 1024L * 1024L
    private const val IO_BUFFER_BYTES = 128 * 1024

    fun probeStream(client: OkHttpClient, url: String): StreamProbeResult {
        val probeReq = Request.Builder()
            .url(url)
            .header("User-Agent", NewPipeOkHttpDownloader.USER_AGENT)
            .header("Range", "bytes=0-0")
            .build()

        client.newCall(probeReq).execute().use { resp ->
            if (resp.code == 206) {
                val total = parseTotalSizeFromContentRange(resp.header("Content-Range"))
                if (total > 0L) {
                    return StreamProbeResult(totalBytes = total, supportsRange = true)
                }
            }
            if (resp.isSuccessful) {
                val len = resp.body?.contentLength() ?: -1L
                return StreamProbeResult(totalBytes = len.coerceAtLeast(-1L), supportsRange = false)
            }
            throw IllegalStateException("HTTP ${resp.code}")
        }
    }

    suspend fun downloadToFile(
        client: OkHttpClient,
        url: String,
        target: File,
        concurrency: Int = 6,
        chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES,
        preProbed: StreamProbeResult? = null,
        onBytesRead: (Long) -> Unit = {}
    ): Long {
        val probe = preProbed ?: probeStream(client, url)
        if (probe.supportsRange && probe.totalBytes >= MIN_PARALLEL_SIZE_BYTES && concurrency > 1) {
            downloadParallelRange(
                client = client,
                url = url,
                target = target,
                totalBytes = probe.totalBytes,
                concurrency = concurrency,
                chunkSizeBytes = chunkSizeBytes,
                onBytesRead = onBytesRead
            )
            return probe.totalBytes
        }

        return downloadSingleStream(
            client = client,
            url = url,
            target = target,
            onBytesRead = onBytesRead
        )
    }

    private suspend fun downloadParallelRange(
        client: OkHttpClient,
        url: String,
        target: File,
        totalBytes: Long,
        concurrency: Int,
        chunkSizeBytes: Long,
        onBytesRead: (Long) -> Unit
    ) {
        val ranges = buildChunkRanges(totalBytes, chunkSizeBytes)
        val workerCount = concurrency.coerceIn(1, ranges.size)
        val nextChunkIndex = AtomicInteger(0)
        val writtenTotal = AtomicLong(0L)

        RandomAccessFile(target, "rw").use { raf ->
            raf.setLength(totalBytes)
            val channel = raf.channel

            coroutineScope {
                val jobs = List(workerCount) {
                    async(Dispatchers.IO) {
                        val buffer = ByteArray(IO_BUFFER_BYTES)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val idx = nextChunkIndex.getAndIncrement()
                            if (idx >= ranges.size) break
                            val range = ranges[idx]
                            downloadSingleRangeWithRetry(
                                client = client,
                                url = url,
                                range = range,
                                buffer = buffer,
                                channel = channel,
                                writtenTotal = writtenTotal,
                                onBytesRead = onBytesRead
                            )
                        }
                    }
                }
                jobs.awaitAll()
            }
        }
    }

    private suspend fun downloadSingleRangeWithRetry(
        client: OkHttpClient,
        url: String,
        range: LongRange,
        buffer: ByteArray,
        channel: java.nio.channels.FileChannel,
        writtenTotal: AtomicLong,
        onBytesRead: (Long) -> Unit
    ) {
        var attempt = 0
        var lastError: Exception? = null
        while (attempt < 3) {
            currentCoroutineContext().ensureActive()
            var chunkWritten = 0L
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", NewPipeOkHttpDownloader.USER_AGENT)
                    .header("Range", "bytes=${range.first}-${range.last}")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Phản hồi rỗng")
                    var filePos = range.first
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n == -1) break
                            val bb = ByteBuffer.wrap(buffer, 0, n)
                            while (bb.hasRemaining()) {
                                val w = channel.write(bb, filePos)
                                filePos += w
                            }
                            chunkWritten += n
                            writtenTotal.addAndGet(n.toLong())
                            onBytesRead(n.toLong())
                        }
                    }
                }
                val expectedLen = (range.last - range.first) + 1L
                if (chunkWritten < expectedLen) {
                    throw IllegalStateException("Đoạn tải thiếu dữ liệu ($chunkWritten/$expectedLen)")
                }
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (chunkWritten > 0L) {
                    writtenTotal.addAndGet(-chunkWritten)
                    onBytesRead(-chunkWritten)
                }
                lastError = e
                attempt++
            }
        }
        throw lastError ?: IllegalStateException("Lỗi tải phân đoạn")
    }

    private suspend fun downloadSingleStream(
        client: OkHttpClient,
        url: String,
        target: File,
        onBytesRead: (Long) -> Unit
    ): Long {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", NewPipeOkHttpDownloader.USER_AGENT)
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IllegalStateException("Phản hồi rỗng")
            var total = 0L
            val buf = ByteArray(IO_BUFFER_BYTES)
            body.byteStream().use { input ->
                FileOutputStream(target).use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                        total += n
                        onBytesRead(n.toLong())
                    }
                    out.flush()
                }
            }
            return total
        }
    }

    fun buildChunkRanges(totalLength: Long, chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES): List<LongRange> {
        if (totalLength <= 0L || chunkSizeBytes <= 0L) return emptyList()
        val result = ArrayList<LongRange>()
        var start = 0L
        while (start < totalLength) {
            val end = minOf(start + chunkSizeBytes - 1L, totalLength - 1L)
            result.add(start..end)
            start = end + 1L
        }
        return result
    }

    fun parseTotalSizeFromContentRange(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash >= header.length - 1) return -1L
        val tail = header.substring(slash + 1).trim()
        if (tail == "*") return -1L
        return tail.toLongOrNull() ?: -1L
    }

    fun formatSpeed(bytesPerSecond: Double): String {
        if (bytesPerSecond <= 0.0) return ""
        val mbPerSec = bytesPerSecond / (1024.0 * 1024.0)
        return if (mbPerSec >= 1.0) {
            String.format(Locale.US, "%.1f MB/s", mbPerSec)
        } else {
            String.format(Locale.US, "%.0f KB/s", bytesPerSecond / 1024.0)
        }
    }
}
