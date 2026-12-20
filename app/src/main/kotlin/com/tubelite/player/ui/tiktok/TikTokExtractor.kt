package com.tubelite.player.ui.tiktok

import com.tubelite.player.account.AccountSessionManager
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

data class TikTokCategory(
    val id: String,
    val label: String,
    val region: String? = null,
    val searchKeyword: String? = null
)

data class TikTokVideoItem(
    val id: String,
    val title: String,
    val videoUrl: String,
    val hdVideoUrl: String?,
    val coverUrl: String,
    val durationSeconds: Long,
    val playCount: Long,
    val likeCount: Long,
    val commentCount: Long,
    val authorUniqueId: String,
    val authorNickname: String,
    val authorAvatarUrl: String
) {
    val bestPlayUrl: String
        get() = hdVideoUrl?.takeIf { it.isNotBlank() } ?: videoUrl
}

data class TikTokFeedPage(
    val items: List<TikTokVideoItem>,
    val nextCursor: Long
)

/**
 * Lightweight native TikTok feed & search extractor returning direct watermark-free MP4 URLs
 * without requiring a TikTok account or login.
 */
object TikTokExtractor {

    private const val API_BASE = "https://www.tikwm.com"
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

    val categories: List<TikTokCategory> = listOf(
        TikTokCategory("vn_fyp", "Dành cho bạn", region = "VN"),
        TikTokCategory("funny", "Hài hước", searchKeyword = "hài hước việt nam"),
        TikTokCategory("music", "Âm nhạc", searchKeyword = "nhạc remix hot tiktok"),
        TikTokCategory("movies", "Phim hay", searchKeyword = "review phim hay"),
        TikTokCategory("global", "Quốc tế", region = "US")
    )

    suspend fun loadCategoryFeed(
        category: TikTokCategory,
        cursor: Long = 0L
    ): Result<TikTokFeedPage> = withContext(Dispatchers.IO) {
        runCatching {
            val url = if (!category.searchKeyword.isNullOrBlank()) {
                val enc = URLEncoder.encode(category.searchKeyword, "UTF-8")
                "$API_BASE/api/feed/search?keywords=$enc&count=15&cursor=$cursor&hd=1"
            } else {
                val reg = category.region ?: "VN"
                "$API_BASE/api/feed/list?region=$reg&count=15&hd=1"
            }
            val json = fetchJson(url)
            parseFeedJson(json)
        }
    }

    suspend fun searchVideos(
        query: String,
        cursor: Long = 0L
    ): Result<TikTokFeedPage> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = query.trim()
            if (clean.isEmpty()) return@runCatching TikTokFeedPage(emptyList(), 0L)
            val enc = URLEncoder.encode(clean, "UTF-8")
            val url = "$API_BASE/api/feed/search?keywords=$enc&count=15&cursor=$cursor&hd=1"
            val json = fetchJson(url)
            parseFeedJson(json)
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
            val url = "$API_BASE/api/user/posts?unique_id=$enc&count=15&cursor=$cursor&hd=1"
            val json = fetchJson(url)
            parseFeedJson(json)
        }
    }

    private fun fetchJson(url: String): String {
        val req = Request.Builder()
            .url(url)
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
