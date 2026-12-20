package com.tubelite.player.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Splits long progressive HTTP reads on `googlevideo.com` into 4 MB HTTP Range chunks
 * over a persistent HTTP/2 OkHttp connection pool, eliminating YouTube's single-stream
 * bandwidth throttling and mid-video buffering stalls.
 */
@OptIn(UnstableApi::class)
class YouTubeChunkedDataSource(
    private val upstream: HttpDataSource,
    private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES
) : DataSource {

    private var baseSpec: DataSpec? = null
    private var chunkedMode = false
    private var currentPosition = 0L
    private var remainingRequested = C.LENGTH_UNSET.toLong()
    private var totalStreamSize = C.LENGTH_UNSET.toLong()
    private var isOpen = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        baseSpec = dataSpec
        val host = dataSpec.uri.host?.lowercase().orEmpty()
        val isGoogleVideo = host.contains("googlevideo.com")
        val needsChunking = isGoogleVideo &&
            (dataSpec.length == C.LENGTH_UNSET.toLong() || dataSpec.length > chunkSizeBytes)

        chunkedMode = needsChunking
        if (!needsChunking) {
            isOpen = true
            return upstream.open(dataSpec)
        }

        currentPosition = dataSpec.position
        remainingRequested = dataSpec.length
        totalStreamSize = C.LENGTH_UNSET.toLong()

        openNextChunk()
        isOpen = true

        return when {
            remainingRequested != C.LENGTH_UNSET.toLong() -> {
                if (totalStreamSize != C.LENGTH_UNSET.toLong()) {
                    minOf(remainingRequested, (totalStreamSize - currentPosition).coerceAtLeast(0L))
                } else {
                    remainingRequested
                }
            }
            totalStreamSize != C.LENGTH_UNSET.toLong() ->
                (totalStreamSize - currentPosition).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
    }

    private fun openNextChunk(): Boolean {
        val spec = baseSpec ?: return false
        if (totalStreamSize != C.LENGTH_UNSET.toLong() && currentPosition >= totalStreamSize) {
            return false
        }
        if (remainingRequested == 0L) return false

        var nextLen = chunkSizeBytes
        if (remainingRequested != C.LENGTH_UNSET.toLong()) {
            nextLen = minOf(nextLen, remainingRequested)
        }
        if (totalStreamSize != C.LENGTH_UNSET.toLong()) {
            val available = (totalStreamSize - currentPosition).coerceAtLeast(0L)
            if (available == 0L) return false
            nextLen = minOf(nextLen, available)
        }

        val chunkSpec = spec.buildUpon()
            .setPosition(currentPosition)
            .setLength(nextLen)
            .build()

        val openedLen = upstream.open(chunkSpec)
        if (totalStreamSize == C.LENGTH_UNSET.toLong()) {
            val contentRange = upstream.responseHeaders["Content-Range"]?.firstOrNull()
                ?: upstream.responseHeaders["content-range"]?.firstOrNull()
            totalStreamSize = parseTotalSizeFromContentRange(contentRange)
        }
        return openedLen != 0L
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!chunkedMode) {
            return upstream.read(buffer, offset, length)
        }

        while (true) {
            val bytesRead = upstream.read(buffer, offset, length)
            if (bytesRead != C.RESULT_END_OF_INPUT) {
                currentPosition += bytesRead
                if (remainingRequested != C.LENGTH_UNSET.toLong()) {
                    remainingRequested = (remainingRequested - bytesRead).coerceAtLeast(0L)
                }
                return bytesRead
            }

            // Current chunk finished — close and advance to next 4 MB range if more data remains
            runCatching { upstream.close() }
            if (remainingRequested == 0L) return C.RESULT_END_OF_INPUT
            if (totalStreamSize != C.LENGTH_UNSET.toLong() && currentPosition >= totalStreamSize) {
                return C.RESULT_END_OF_INPUT
            }

            try {
                if (!openNextChunk()) {
                    return C.RESULT_END_OF_INPUT
                }
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                // HTTP 416 Range Not Satisfiable means we cleanly reached EOF
                if (e.responseCode == 416) return C.RESULT_END_OF_INPUT
                throw e
            }
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: baseSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        if (isOpen) {
            isOpen = false
            runCatching { upstream.close() }
        }
        baseSpec = null
    }

    class Factory(
        private val upstreamFactory: HttpDataSource.Factory,
        private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            return YouTubeChunkedDataSource(upstreamFactory.createDataSource(), chunkSizeBytes)
        }
    }

    companion object {
        // 4 MB chunks keep YouTube CDN throughput at full speed without excessive request overhead
        const val DEFAULT_CHUNK_SIZE_BYTES = 4L * 1024L * 1024L

        fun parseTotalSizeFromContentRange(header: String?): Long {
            if (header.isNullOrBlank()) return C.LENGTH_UNSET.toLong()
            val slashIdx = header.lastIndexOf('/')
            if (slashIdx < 0 || slashIdx >= header.length - 1) return C.LENGTH_UNSET.toLong()
            val totalPart = header.substring(slashIdx + 1).trim()
            if (totalPart == "*") return C.LENGTH_UNSET.toLong()
            return totalPart.toLongOrNull() ?: C.LENGTH_UNSET.toLong()
        }
    }
}
