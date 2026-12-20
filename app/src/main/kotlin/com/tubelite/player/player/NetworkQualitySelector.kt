package com.tubelite.player.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.tubelite.player.data.YtQualityOption

/**
 * Picks the highest smooth video quality for the current network speed, prioritizing high
 * resolution (1080p on good Wi-Fi/5G, 720p on steady 4G, stepping down only on slow links).
 */
object NetworkQualitySelector {

    /**
     * Estimates available downstream bandwidth in Mbps by combining:
     * 1) Media3's measured real-time [measuredBitrateBps] (when available)
     * 2) Android ConnectivityManager's active network capabilities & transport type
     */
    fun estimateBandwidthMbps(context: Context, measuredBitrateBps: Long): Double {
        if (measuredBitrateBps > 0L) {
            return measuredBitrateBps / 1_000_000.0
        }

        return runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return 8.0
            val network = cm.activeNetwork ?: return 4.0
            val caps = cm.getNetworkCapabilities(network) ?: return 4.0

            val downKbps = caps.linkDownstreamBandwidthKbps
            val isWifiOrEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)

            when {
                downKbps > 0 -> {
                    val rawMbps = downKbps / 1000.0
                    // Link capacity is typically higher than usable YouTube CDN throughput; scale conservatively
                    if (isWifiOrEthernet) (rawMbps * 0.45).coerceAtLeast(8.0) else (rawMbps * 0.35).coerceAtLeast(2.0)
                }
                isWifiOrEthernet -> 10.0
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 5.0
                else -> 4.0
            }
        }.getOrDefault(6.0)
    }

    /**
     * Target max vertical resolution (prioritizing high quality):
     * >= 5.5 Mbps -> 1080p
     * >= 2.5 Mbps -> 720p
     * >= 1.2 Mbps -> 480p
     * < 1.2 Mbps  -> 360p
     */
    fun targetHeightForMbps(mbps: Double): Int = when {
        mbps >= 5.5 -> 1080
        mbps >= 2.5 -> 720
        mbps >= 1.2 -> 480
        else -> 360
    }

    /**
     * Selects the index in [qualities] closest to (and <=) the network's target height,
     * preferring the highest smooth quality available.
     */
    fun pickBestIndexForBandwidth(
        qualities: List<YtQualityOption>,
        estimatedMbps: Double
    ): Int {
        if (qualities.isEmpty()) return 0
        val videoIndices = qualities.indices.filter { !qualities[it].isAudioOnly }
        if (videoIndices.isEmpty()) return 0

        val targetHeight = targetHeightForMbps(estimatedMbps)

        // Pick highest video quality <= targetHeight
        val bestFit = videoIndices
            .filter { qualities[it].height <= targetHeight }
            .maxByOrNull { qualities[it].height }
        if (bestFit != null) return bestFit

        // If all available streams are higher than targetHeight, pick the lowest available video stream
        return videoIndices.minByOrNull { qualities[it].height } ?: videoIndices.first()
    }

    /**
     * Finds the next lower video quality index when stepping down due to slow buffering or stream error.
     */
    fun findNextLowerQualityIndex(
        qualities: List<YtQualityOption>,
        currentIndex: Int
    ): Int? {
        val currentHeight = qualities.getOrNull(currentIndex)?.height ?: return null
        val lowerCandidate = qualities.indices
            .filter { idx -> idx != currentIndex && !qualities[idx].isAudioOnly && qualities[idx].height < currentHeight }
            .maxByOrNull { qualities[it].height }
        if (lowerCandidate != null) return lowerCandidate

        // Or try an alternate muxed stream at same/any height (e.g. progressive MP4 fallback)
        return qualities.indices.firstOrNull { idx ->
            idx != currentIndex && !qualities[idx].isAudioOnly && qualities[idx].audioUrl == null
        }
    }
}
