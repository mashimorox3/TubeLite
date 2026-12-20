package com.tubelite.player.player

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build

/**
 * Detects device hardware video decoders once so TubeLite never picks CPU-heavy
 * software AV1 decoding on phones without dedicated AV1 silicon.
 */
object DeviceCodecHelper {

    private const val MIME_VP9 = "video/x-vnd.on2.vp9"
    private const val MIME_AV1 = "video/av01"

    val hasHardwareVp9: Boolean by lazy { hasHardwareDecoder(MIME_VP9) }
    val hasHardwareAv1: Boolean by lazy { hasHardwareDecoder(MIME_AV1) }

    /**
     * Scores a YouTube video codec string for smooth hardware playback + low battery:
     * 3 = H.264/AVC (universal hardware decode, coolest battery, MP4 MediaMuxer compatible)
     * 2 = Hardware VP9
     * 1 = Hardware AV1 (only on devices with dedicated AV1 silicon)
     * 0 = Other
     * -1 = Software AV1 (stutters & drains battery — avoid unless nothing else exists)
     */
    fun scoreVideoCodec(codec: String?, hasHwVp9: Boolean = hasHardwareVp9, hasHwAv1: Boolean = hasHardwareAv1): Int {
        val c = codec?.lowercase().orEmpty()
        return when {
            c.startsWith("avc") || c.contains("h264") -> 3
            c.startsWith("vp9") || c.startsWith("vp09") -> if (hasHwVp9) 2 else 0
            c.startsWith("av01") || c.contains("av1") -> if (hasHwAv1) 1 else -1
            else -> 0
        }
    }

    private fun hasHardwareDecoder(mimeType: String): Boolean {
        return runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            list.codecInfos.any { info ->
                !info.isEncoder &&
                    info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) } &&
                    isHardwareAccelerated(info)
            }
        }.getOrDefault(false)
    }

    private fun isHardwareAccelerated(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return info.isHardwareAccelerated && !info.isSoftwareOnly
        }
        val name = info.name.lowercase()
        return !name.startsWith("omx.google.") &&
            !name.startsWith("c2.android.") &&
            !name.contains("sw")
    }
}
