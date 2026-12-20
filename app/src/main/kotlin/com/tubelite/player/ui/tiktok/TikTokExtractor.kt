package com.tubelite.player.ui.tiktok

import com.tubelite.player.account.AccountSessionManager
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

data class TikTokCategory(
    val id: String,
    val label: String,
    val region: String? = null,
    val searchKeywords: List<String> = emptyList()
)

data class TikTokVideoItem(
    val id: String,
    val title: String,
    val videoUrl: String,
    val hdVideoUrl: String?,
    val coverUrl: String,
    val durationSeconds: Long,
    val createdAtEpochSec: Long,
    val playCount: Long,
    val likeCount: Long,
    val commentCount: Long,
    val authorUniqueId: String,
    val authorNickname: String,
    val authorAvatarUrl: String
) {
    /**
     * Smooth mobile-optimized H.264 stream for instant zero-stutter vertical swiping.
     */
    val smoothStreamUrl: String
        get() = videoUrl.ifBlank { hdVideoUrl.orEmpty() }

    /**
     * Highest-bitrate MP4 for manual offline downloads.
     */
    val bestDownloadUrl: String
        get() = hdVideoUrl?.takeIf { it.isNotBlank() } ?: videoUrl
}

data class TikTokFeedPage(
    val items: List<TikTokVideoItem>,
    val nextCursor: Long
)

/**
 * Native TikTok feed & search extractor tuned for FRESH trending videos:
 * - Passes `publish_time=7` (last 7 days) + `Cache-Control: no-cache` + rotating trending queries
 *   so users always get fresh trends instead of recycled old videos
 * - Sorts newest & highest-engagement videos to the top
 */
object TikTokExtractor {

    private const val API_BASE = "https://www.tikwm.com"
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

    val categories: List<TikTokCategory> = listOf(
        TikTokCategory(
            id = "vn_fyp",
            label = "Xu hướng VN",
            region = "VN",
            searchKeywords = listOf("xuhuong việt nam", "fyp việt nam mới nhất", "viral tiktok việt nam")
        ),
        TikTokCategory(
            id = "funny",
            label = "Hài hước",
            searchKeywords = listOf("hài hước việt nam", "clip hài mới nhất")
        ),
        TikTokCategory(
            id = "music",
            label = "Âm nhạc",
            searchKeywords = listOf("nhạc remix hot tiktok", "nhạc trẻ trend mới nhất")
        ),
        TikTokCategory(
            id = "movies",
            label = "Phim hay",
            searchKeywords = listOf("review phim hay mới nhất", "phim xuyên không tiktok")
        ),
        TikTokCategory(
            id = "global",
            label = "Quốc tế",
            region = "US",
            searchKeywords = listOf("trending viral", "fyp funny")
        )
    )

    suspend fun loadCategoryFeed(
        category: TikTokCategory,
        cursor: Long = 0L,
        rotationSeed: Int = 0
    ): Result<TikTokFeedPage> = withContext(Dispatchers.IO) {
        runCatching {
            val nonce = System.currentTimeMillis()
            if (category.searchKeywords.isNotEmpty()) {
                val kw = category.searchKeywords[rotationSeed.mod(category.searchKeywords.size)]
                val fresh7 = fetchSearchWithPublishWindow(kw, cursor, publishTimeDays = 7, nonce = nonce)
                if (fresh7.items.size >= 6) {
                    return@runCatching fresh7.copy(items = sortFreshestFirst(fresh7.items))
                }
                val fresh30 = fetchSearchWithPublishWindow(kw, cursor, publishTimeDays = 30, nonce = nonce)
                val merged = (fresh7.items + fresh30.items).distinctBy { it.id }
                if (merged.isNotEmpty()) {
                    return@runCatching TikTokFeedPage(
                        items = sortFreshestFirst(merged),
                        nextCursor = fresh30.nextCursor
                    )
                }
            }

            // Fallback to regional feed/list
            val reg = category.region ?: "VN"
            val url = "$API_BASE/api/feed/list?region=$reg&count=15&_t=$nonce"
            val page = parseFeedJson(fetchJson(url))
            page.copy(items = sortFreshestFirst(page.items))
        }
    }

    suspend fun searchVideos(
        query: String,
        cursor: Long = 0L
    ): Result<TikTokFeedPage> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = query.trim()
            if (clean.isEmpty()) return@runCatching TikTokFeedPage(emptyList(), 0L)
            val nonce = System.currentTimeMillis()
            val fresh = fetchSearchWithPublishWindow(clean, cursor, publishTimeDays = 30, nonce = nonce)
            if (fresh.items.isNotEmpty()) {
                return@runCatching fresh.copy(items = sortFreshestFirst(fresh.items))
            }
            val allTime = fetchSearchWithPublishWindow(clean, cursor, publishTimeDays = 0, nonce = nonce)
            allTime.copy(items = sortFreshestFirst(allTime.items))
        }
    }

    suspend fun loadUserPosts(
        uniqueId: String,
        cursor: Long = 0L
    ): Result<TikTokFeedPage> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = AccountSessionManager.normalizeTikTokUsername(uniqueId)
            if (clean.isEmpty()) return@runCatching TikTokFeedPage(emptyList(), 0L)
            val enc = URLEncoder.encode(clean, "UTF-8")
            val url = "$API_BASE/api/user/posts?unique_id=$enc&count=15&cursor=$cursor&_t=${System.currentTimeMillis()}"
            parseFeedJson(fetchJson(url))
        }
    }

    private fun fetchSearchWithPublishWindow(
        keyword: String,
        cursor: Long,
        publishTimeDays: Int,
        nonce: Long
    ): TikTokFeedPage {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val pubParam = if (publishTimeDays > 0) "&publish_time=$publishTimeDays" else ""
        val url = "$API_BASE/api/feed/search?keywords=$enc&count=15&cursor=$cursor&sort_type=0$pubParam&_t=$nonce"
        return parseFeedJson(fetchJson(url))
    }

    private fun fetchJson(url: String): String {
        val req = Request.Builder()
            .url(url)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        YouTubeExtractorService.downloader.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            return resp.body?.string().orEmpty()
        }
    }

    fun sortFreshestFirst(items: List<TikTokVideoItem>): List<TikTokVideoItem> {
        return items.sortedWith(
            compareByDescending<TikTokVideoItem> { it.createdAtEpochSec }
                .thenByDescending { it.playCount }
        )
    }

    fun parseFeedJson(jsonText: String): TikTokFeedPage {
        if (jsonText.isBlank()) return TikTokFeedPage(emptyList(), 0L)
        val root = JSONObject(jsonText)
        val dataAny = root.opt("data")
        val videosArr: JSONArray
        var nextCursor = 0L

        when (dataAny) {
            is JSONArray -> videosArr = dataAny
            is JSONObject -> {
                videosArr = dataAny.optJSONArray("videos") ?: JSONArray()
                nextCursor = dataAny.optLong("cursor", 0L)
            }
            else -> return TikTokFeedPage(emptyList(), 0L)
        }

        val items = ArrayList<TikTokVideoItem>(videosArr.length())
        val seen = HashSet<String>()
        for (i in 0 until videosArr.length()) {
            val o = videosArr.optJSONObject(i) ?: continue
            val id = o.optString("video_id", o.optString("aweme_id", "")).trim()
            val playRaw = normalizeUrl(o.optString("play", ""))
            val hdRaw = normalizeUrl(o.optString("hdplay", "")).takeIf { it.isNotBlank() }
            if (id.isBlank() || (playRaw.isBlank() && hdRaw.isNullOrBlank()) || !seen.add(id)) {
                continue
            }

            val author = o.optJSONObject("author")
            items.add(
                TikTokVideoItem(
                    id = id,
                    title = o.optString("title", "").trim(),
                    videoUrl = playRaw.ifBlank { hdRaw.orEmpty() },
                    hdVideoUrl = hdRaw,
                    coverUrl = normalizeUrl(o.optString("cover", o.optString("origin_cover", ""))),
                    durationSeconds = o.optLong("duration", 0L),
                    createdAtEpochSec = o.optLong("create_time", 0L),
                    playCount = o.optLong("play_count", 0L),
                    likeCount = o.optLong("digg_count", 0L),
                    commentCount = o.optLong("comment_count", 0L),
                    authorUniqueId = author?.optString("unique_id", "").orEmpty(),
                    authorNickname = author?.optString("nickname", "").orEmpty(),
                    authorAvatarUrl = normalizeUrl(author?.optString("avatar", "").orEmpty())
                )
            )
        }
        return TikTokFeedPage(items = items, nextCursor = nextCursor)
    }

    private fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        if (t.isBlank()) return ""
        return if (t.startsWith("/")) "$API_BASE$t" else t
    }

    fun formatCompactCount(count: Long): String {
        if (count <= 0L) return "0"
        return when {
            count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
            count >= 1_000L -> String.format(Locale.US, "%.1fK", count / 1_000.0)
            else -> count.toString()
        }
    }
}
