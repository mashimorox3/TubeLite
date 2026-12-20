package com.tubelite.player.player

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import androidx.media3.common.C
import kotlin.math.ln
import kotlin.math.roundToInt

enum class AudioEqMode(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val description: String
) {
    AUTO(
        id = "auto",
        displayName = "Tự động theo thể loại nhạc",
        shortLabel = "Tự động",
        description = "Tự nhận diện nhạc EDM, Trữ tình/Bolero, Nhạc trẻ, Live/Rock hay Podcast để chỉnh EQ chuẩn nhất"
    ),
    BASS_EDM(
        id = "bass_edm",
        displayName = "Sôi động · EDM / Remix / Bass",
        shortLabel = "Bass mạnh",
        description = "Tăng dải trầm sâu & treble sắc nét cho Remix, Vinahouse, EDM, Hip-Hop"
    ),
    ACOUSTIC_BALLAD(
        id = "acoustic_ballad",
        displayName = "Trữ tình · Bolero / Acoustic / Lo-fi",
        shortLabel = "Trữ tình",
        description = "Giọng hát ấm, chi tiết nhạc cụ mộc và tiếng vang nhẹ dễ chịu"
    ),
    POP_HIFI(
        id = "pop_hifi",
        displayName = "Nhạc trẻ · V-Pop / K-Pop / US-UK",
        shortLabel = "Nhạc trẻ",
        description = "Cân bằng Hi-Fi sôi nổi, giữ giọng ca nổi bật cùng âm trầm gọn"
    ),
    LIVE_ROCK(
        id = "live_rock",
        displayName = "Live / Rock · Sân khấu rộng",
        shortLabel = "Live / Rock",
        description = "Mở rộng không gian âm trường (Virtualizer) và độ động nhạc cụ"
    ),
    VOICE_PODCAST(
        id = "voice_podcast",
        displayName = "Giọng nói · Review / Podcast",
        shortLabel = "Giọng nói",
        description = "Lọc bớt ù nền, làm nổi bật giọng nói trong rõ không vang"
    ),
    BALANCED(
        id = "balanced",
        displayName = "Cân bằng · Hi-Fi Tự nhiên",
        shortLabel = "Cân bằng",
        description = "Tinh chỉnh nhẹ nhàng phù hợp nghe đa thể loại hàng ngày"
    ),
    FLAT(
        id = "flat",
        displayName = "Nguyên bản (Tắt EQ)",
        shortLabel = "Nguyên bản",
        description = "Giữ âm thanh gốc hoàn toàn không can thiệp EQ hay BassBoost"
    );

    companion object {
        fun fromId(id: String?): AudioEqMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

data class EqAcousticProfile(
    val subBassMb: Int,     // ~60 Hz
    val lowMidMb: Int,      // ~230 Hz
    val midMb: Int,         // ~910 Hz
    val presenceMb: Int,    // ~3600 Hz
    val brillianceMb: Int,  // ~14000 Hz
    val bassBoostStrength: Int,   // 0..1000
    val virtualizerStrength: Int  // 0..1000
)

/**
 * Studio-grade Android AudioFX DSP engine:
 * - Multi-band hardware Equalizer mapped dynamically to each device's actual band center frequencies
 * - Punchy non-muddy BassBoost + subtle spatial Virtualizer soundstage
 * - Distortion-safe LoudnessEnhancer integrated with 32-bit Float PCM decoding
 * - Automatic genre classifier that tunes EQ live per song/video (Vietnamese + international genres)
 */
class AudioEnhancementEngine {

    private var boundSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private var currentEffectiveProfile: AudioEqMode = AudioEqMode.BALANCED
    private var currentLoudnessMb: Int = 450

    fun attachAndApply(
        audioSessionId: Int,
        effectiveProfile: AudioEqMode,
        loudnessBoostMb: Int
    ) {
        currentEffectiveProfile = effectiveProfile
        currentLoudnessMb = loudnessBoostMb.coerceIn(0, 1200)

        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) return

        if (boundSessionId != audioSessionId) {
            release()
            boundSessionId = audioSessionId
            equalizer = runCatching { Equalizer(0, audioSessionId) }.getOrNull()
            bassBoost = runCatching { BassBoost(0, audioSessionId) }.getOrNull()
            virtualizer = runCatching { Virtualizer(0, audioSessionId) }.getOrNull()
            loudnessEnhancer = runCatching { LoudnessEnhancer(audioSessionId) }.getOrNull()
        }

        applyCurrentEffects()
    }

    fun updateSettings(effectiveProfile: AudioEqMode, loudnessBoostMb: Int) {
        currentEffectiveProfile = effectiveProfile
        currentLoudnessMb = loudnessBoostMb.coerceIn(0, 1200)
        if (boundSessionId != C.AUDIO_SESSION_ID_UNSET && boundSessionId != 0) {
            applyCurrentEffects()
        }
    }

    private fun applyCurrentEffects() {
        val profile = acousticProfileFor(currentEffectiveProfile)
        val isFlat = currentEffectiveProfile == AudioEqMode.FLAT

        // 1. Hardware multi-band Equalizer mapped by exact center frequency (Hz)
        equalizer?.let { eq ->
            runCatching {
                if (isFlat) {
                    eq.enabled = false
                } else {
                    val bands = eq.numberOfBands.toInt()
                    val range = eq.bandLevelRange
                    val minLv = range[0].toInt()
                    val maxLv = range[1].toInt()
                    for (b in 0 until bands) {
                        val bandShort = b.toShort()
                        val centerHz = (eq.getCenterFreq(bandShort) / 1000).coerceAtLeast(20)
                        val targetMb = interpolateGainForFrequencyHz(centerHz, profile)
                            .coerceIn(minLv, maxLv)
                        eq.setBandLevel(bandShort, targetMb.toShort())
                    }
                    eq.enabled = true
                }
            }
        }

        // 2. Clean sub-bass enhancement
        bassBoost?.let { bb ->
            runCatching {
                if (isFlat || profile.bassBoostStrength <= 0) {
                    bb.enabled = false
                } else {
                    if (bb.strengthSupported) {
                        bb.setStrength(profile.bassBoostStrength.coerceIn(0, 1000).toShort())
                    }
                    bb.enabled = true
                }
            }
        }

        // 3. Spatial stereo soundstage widening (off for voice/podcast so speech stays crisp)
        virtualizer?.let { virt ->
            runCatching {
                if (isFlat || profile.virtualizerStrength <= 0) {
                    virt.enabled = false
                } else {
                    if (virt.strengthSupported) {
                        virt.setStrength(profile.virtualizerStrength.coerceIn(0, 1000).toShort())
                    }
                    virt.enabled = true
                }
            }
        }

        // 4. Distortion-safe LoudnessEnhancer (gently preserves headroom when heavy bass EQ is active)
        loudnessEnhancer?.let { le ->
            runCatching {
                val headroomPenalty = if (currentEffectiveProfile == AudioEqMode.BASS_EDM) 100 else 0
                val safeGain = if (currentLoudnessMb > 0) {
                    (currentLoudnessMb - headroomPenalty).coerceAtLeast(0)
                } else {
                    0
                }
                le.setTargetGain(safeGain)
                le.enabled = safeGain > 0
            }
        }
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        runCatching { loudnessEnhancer?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        loudnessEnhancer = null
        boundSessionId = C.AUDIO_SESSION_ID_UNSET
    }

    companion object {
        private val ANCHOR_FREQS_HZ = doubleArrayOf(60.0, 230.0, 910.0, 3600.0, 14000.0)

        fun acousticProfileFor(mode: AudioEqMode): EqAcousticProfile = when (mode) {
            AudioEqMode.BASS_EDM -> EqAcousticProfile(
                subBassMb = 450,
                lowMidMb = 250,
                midMb = -50,
                presenceMb = 250,
                brillianceMb = 350,
                bassBoostStrength = 450,
                virtualizerStrength = 300
            )
            AudioEqMode.ACOUSTIC_BALLAD -> EqAcousticProfile(
                subBassMb = 150,
                lowMidMb = 250,
                midMb = 200,
                presenceMb = 300,
                brillianceMb = 200,
                bassBoostStrength = 180,
                virtualizerStrength = 250
            )
            AudioEqMode.POP_HIFI -> EqAcousticProfile(
                subBassMb = 250,
                lowMidMb = 150,
                midMb = 50,
                presenceMb = 250,
                brillianceMb = 300,
                bassBoostStrength = 280,
                virtualizerStrength = 320
            )
            AudioEqMode.LIVE_ROCK -> EqAcousticProfile(
                subBassMb = 300,
                lowMidMb = 100,
                midMb = 150,
                presenceMb = 300,
                brillianceMb = 350,
                bassBoostStrength = 250,
                virtualizerStrength = 500
            )
            AudioEqMode.VOICE_PODCAST -> EqAcousticProfile(
                subBassMb = -200,
                lowMidMb = 0,
                midMb = 250,
                presenceMb = 350,
                brillianceMb = 100,
                bassBoostStrength = 0,
                virtualizerStrength = 0
            )
            AudioEqMode.FLAT -> EqAcousticProfile(
                subBassMb = 0,
                lowMidMb = 0,
                midMb = 0,
                presenceMb = 0,
                brillianceMb = 0,
                bassBoostStrength = 0,
                virtualizerStrength = 0
            )
            AudioEqMode.AUTO, AudioEqMode.BALANCED -> EqAcousticProfile(
                subBassMb = 150,
                lowMidMb = 100,
                midMb = 50,
                presenceMb = 150,
                brillianceMb = 200,
                bassBoostStrength = 150,
                virtualizerStrength = 180
            )
        }

        /**
         * Log-frequency interpolation so any Android phone's hardware EQ (5-band, 7-band, 10-band)
         * gets an accurate smooth acoustic curve regardless of its band center frequencies.
         */
        fun interpolateGainForFrequencyHz(freqHz: Int, profile: EqAcousticProfile): Int {
            val gains = intArrayOf(
                profile.subBassMb,
                profile.lowMidMb,
                profile.midMb,
                profile.presenceMb,
                profile.brillianceMb
            )
            val f = freqHz.toDouble().coerceAtLeast(20.0)
            if (f <= ANCHOR_FREQS_HZ.first()) return gains.first()
            if (f >= ANCHOR_FREQS_HZ.last()) return gains.last()

            for (i in 0 until ANCHOR_FREQS_HZ.size - 1) {
                val f0 = ANCHOR_FREQS_HZ[i]
                val f1 = ANCHOR_FREQS_HZ[i + 1]
                if (f in f0..f1) {
                    val ratio = (ln(f) - ln(f0)) / (ln(f1) - ln(f0))
                    return (gains[i] + (gains[i + 1] - gains[i]) * ratio).roundToInt()
                }
            }
            return gains.last()
        }

        /**
         * Automatically classifies video/music metadata (Vietnamese & international) into the
         * best matching acoustic EQ profile.
         */
        fun detectGenreProfile(
            title: String,
            channelName: String = "",
            description: String = ""
        ): AudioEqMode {
            val primaryText = "$title $channelName".lowercase()
            val fullText = "$primaryText ${description.take(400)}".lowercase()

            // 1. EDM / Remix / Vinahouse / Hip-Hop / Bass-heavy music
            val edmKeywords = listOf(
                "remix", "vinahouse", "edm", "nonstop", "dj ", " dj", "bass boosted", "deep bass",
                "hip hop", "hip-hop", "rap ", " rap", "trap", "phonk", "dubstep", "house mix",
                "techno", "electro", "club mix", "nhạc sàn", "nhạc bay", "bass cực mạnh"
            )
            if (edmKeywords.any { primaryText.contains(it) }) return AudioEqMode.BASS_EDM

            // 2. Bolero / Trữ tình / Ballad / Acoustic / Lo-fi / Instrumental
            val acousticKeywords = listOf(
                "bolero", "trữ tình", "ballad", "acoustic", "guitar", "piano", "lofi", "lo-fi",
                "chill", "nhạc vàng", "nhạc xưa", "nhạc nhẹ", "không lời", "nhạc thiền", "jazz",
                "bossa", "tình khúc", "hoa lời việt", "cover", "unplugged", "mộc"
            )
            if (acousticKeywords.any { primaryText.contains(it) }) return AudioEqMode.ACOUSTIC_BALLAD

            // 3. Rock / Metal / Live Concert / Classical Symphony
            val liveRockKeywords = listOf(
                "rock", "metal", "concert", "live session", "live stage", "live performance",
                "symphony", "orchestra", "giao hưởng", "classical", "cổ điển", "violin", "cello",
                "hòa nhạc", "live band", "liveshow"
            )
            if (liveRockKeywords.any { primaryText.contains(it) }) return AudioEqMode.LIVE_ROCK

            // 4. Speech / Review phim / Podcast / Audiobook / News (keep dialogue ultra clear, zero reverb)
            val voiceKeywords = listOf(
                "podcast", "review phim", "tóm tắt phim", "xuyên không", "truyện audio", "sách nói",
                "tin tức", "thời sự", "talkshow", "phỏng vấn", "thuyết minh", "vietsub", "tập ",
                "hướng dẫn", "đánh giá", "giảng pháp", "radio tâm sự", "kể chuyện"
            )
            if (voiceKeywords.any { primaryText.contains(it) }) return AudioEqMode.VOICE_PODCAST

            // 5. Pop / V-Pop / K-Pop / US-UK / Official MV / Music playlists
            val popMusicKeywords = listOf(
                "official mv", "music video", "official video", "official audio", "lyrics", "lyric",
                "v-pop", "vpop", "k-pop", "kpop", "us-uk", "nhạc trẻ", "nhạc việt", "nhạc hoa",
                "top hits", "ca khúc", "bài hát", "ost", "soundtrack", "playlist", "album",
                "mv ", " mv", "music", "nhạc ", "ft.", "feat."
            )
            if (popMusicKeywords.any { fullText.contains(it) }) return AudioEqMode.POP_HIFI

            // 6. Check description for EDM / Acoustic if title was cryptic
            if (edmKeywords.any { fullText.contains(it) }) return AudioEqMode.BASS_EDM
            if (acousticKeywords.any { fullText.contains(it) }) return AudioEqMode.ACOUSTIC_BALLAD
            if (voiceKeywords.any { fullText.contains(it) }) return AudioEqMode.VOICE_PODCAST

            return AudioEqMode.BALANCED
        }
    }
}
