package com.tubelite.player.ui.vault

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class VaultCategory(
    val id: String,
    val label: String,
    val pathOrQuery: String,
    val isSearch: Boolean = false
)

data class VaultVideoItem(
    val viewkey: String,
    val title: String,
    val thumbnailUrl: String,
    val durationText: String,
    val viewsText: String,
    val uploaderName: String = "",
    val uploaderProfilePath: String = ""
)

data class VaultPornstarItem(
    val profilePath: String,
    val name: String,
    val avatarUrl: String,
    val videoCountText: String,
    val rankText: String = ""
)

data class VaultQualityStream(
    val label: String,
    val height: Int,
    val url: String,
    val isHls: Boolean
)

data class VaultStoryboardSpec(
    val urlPattern: String,
    val samplingFrequencySec: Int,
    val thumbWidth: Int,
    val thumbHeight: Int,
    val tilesPerSheetFallback: Int = 25
)

data class VaultPlaybackDetails(
    val viewkey: String,
    val title: String,
    val uploaderName: String,
    val uploaderProfilePath: String,
    val durationSeconds: Long,
    val thumbnailUrl: String,
    val qualities: List<VaultQualityStream>,
    val storyboard: VaultStoryboardSpec?,
    val relatedVideos: List<VaultVideoItem>
)

/**
 * Native HTTP extractor for private video browsing:
 * - Parses video listings, search results, stream qualities (HLS / MP4), and storyboard seek thumbnail specs
 * - Never writes anything to disk or TubeLite watch history
 */
object PrivateHubExtractor {

    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    const val REFERER = "https://www.pornhub.com/"
    private const val COOKIE_HEADER = "accessAgeDisclaimerPH=1; platform=pc"

    val categories: List<VaultCategory> = listOf(
        VaultCategory("featured", "Nổi bật", "/video?o=ht"),
        VaultCategory("most_viewed", "Xem nhiều", "/video?o=mv&t=w"),
        VaultCategory("top_rated", "Đánh giá cao", "/video?o=tr&t=w"),
        VaultCategory("newest", "Mới nhất", "/video?o=cm"),
        VaultCategory("asian", "Châu Á", "asian", isSearch = true),
        VaultCategory("japanese", "Nhật Bản", "japanese", isSearch = true),
        VaultCategory("vietnamese", "Việt Nam", "vietnamese", isSearch = true)
    )

    suspend fun loadCategoryFeed(category: VaultCategory, page: Int = 1): Result<List<VaultVideoItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = if (category.isSearch) {
                    val encoded = URLEncoder.encode(category.pathOrQuery, "UTF-8")
                    "https://www.pornhub.com/video/search?search=$encoded&page=$page"
                } else {
                    val sep = if (category.pathOrQuery.contains("?")) "&" else "?"
                    "https://www.pornhub.com${category.pathOrQuery}${sep}page=$page"
                }
                val html = fetchText(url)
                parseListingHtml(html)
            }
        }

    suspend fun searchVideos(query: String, page: Int = 1): Result<List<VaultVideoItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val clean = query.trim()
                if (clean.isEmpty()) return@runCatching emptyList()
                val encoded = URLEncoder.encode(clean, "UTF-8")
                val url = "https://www.pornhub.com/video/search?search=$encoded&page=$page"
                val html = fetchText(url)
                parseListingHtml(html)
            }
        }

    suspend fun loadPornstars(page: Int = 1): Result<List<VaultPornstarItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "https://www.pornhub.com/pornstars?o=t&page=$page"
                val html = fetchText(url)
                parsePornstarsHtml(html)
            }
        }

    suspend fun loadChannelVideos(profilePath: String, page: Int = 1): Result<List<VaultVideoItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanPath = profilePath.trim().trimEnd('/')
                val normalized = if (cleanPath.startsWith("http")) {
                    cleanPath
                } else {
                    val base = if (cleanPath.startsWith("/")) cleanPath else "/$cleanPath"
                    val withVideos = if (base.endsWith("/videos")) base else "$base/videos"
                    "https://www.pornhub.com$withVideos"
                }
                val sep = if (normalized.contains("?")) "&" else "?"
                val html = fetchText("$normalized${sep}page=$page")
                val primary = parseListingHtml(html)
                if (primary.isNotEmpty() || cleanPath.startsWith("http")) return@runCatching primary

                // Fallback to profile root if `/videos` tab isn't present on that profile type
                val rootPath = if (cleanPath.startsWith("/")) cleanPath else "/$cleanPath"
                parseListingHtml(fetchText("https://www.pornhub.com$rootPath?page=$page"))
            }
        }

    suspend fun extractPlaybackDetails(item: VaultVideoItem): Result<VaultPlaybackDetails> =
        withContext(Dispatchers.IO) {
            runCatching {
                val watchUrl = "https://www.pornhub.com/view_video.php?viewkey=${item.viewkey}"
                val html = fetchText(watchUrl)

                val flashvarsJson = extractFlashvarsJson(html)
                    ?: throw IllegalStateException("Không thể trích xuất luồng phát (trang có thể bị nhà mạng chặn DNS hoặc cần bật VPN).")

                val root = JSONObject(flashvarsJson)
                val title = decodeHtmlEntities(root.optString("video_title", item.title)).ifBlank { item.title }
                val durationSec = root.optLong("video_duration", parseDurationTextToSec(item.durationText))
                val imageUrl = root.optString("image_url", item.thumbnailUrl).ifBlank { item.thumbnailUrl }

                val rawDefs = root.optJSONArray("mediaDefinitions") ?: JSONArray()
                val qualities = resolveMediaDefinitions(rawDefs)
                if (qualities.isEmpty()) {
                    throw IllegalStateException("Không tìm thấy luồng video khả dụng cho mục này.")
                }

                val storyboard = parseStoryboardSpec(root.optJSONObject("thumbs"))
                val related = parseListingHtml(html)
                    .filterNot { it.viewkey == item.viewkey }
                    .take(15)

                val (uploader, uploaderPath) = extractUploaderInfoFromWatchHtml(html)

                VaultPlaybackDetails(
                    viewkey = item.viewkey,
                    title = title,
                    uploaderName = uploader.ifBlank { item.uploaderName },
                    uploaderProfilePath = uploaderPath.ifBlank { item.uploaderProfilePath },
                    durationSeconds = durationSec,
                    thumbnailUrl = imageUrl,
                    qualities = qualities,
                    storyboard = storyboard,
                    relatedVideos = related
                )
            }
        }

    private fun resolveMediaDefinitions(defs: JSONArray): List<VaultQualityStream> {
        val streams = ArrayList<VaultQualityStream>()
        val seenUrls = HashSet<String>()

        for (i in 0 until defs.length()) {
            val obj = defs.optJSONObject(i) ?: continue
            val format = obj.optString("format", "").lowercase()
            val videoUrl = obj.optString("videoUrl", "").trim()
            val remote = obj.optBoolean("remote", false)
            if (videoUrl.isBlank()) continue

            val qualityField = obj.opt("quality")
            // Some definitions return a JSON manifest URL containing an array of per-resolution streams
            if ((qualityField is JSONArray || videoUrl.contains("/video/get_media")) && !videoUrl.contains(".m3u8")) {
                runCatching {
                    val jsonBody = fetchText(videoUrl)
                    val trimmed = jsonBody.trim()
                    if (trimmed.startsWith("[")) {
                        val subArr = JSONArray(trimmed)
                        for (j in 0 until subArr.length()) {
                            val sub = subArr.optJSONObject(j) ?: continue
                            val subUrl = sub.optString("videoUrl", "").trim()
                            val subQ = sub.optString("quality", "").toIntOrNull() ?: 0
                            val subFmt = sub.optString("format", format).lowercase()
                            if (subUrl.isNotBlank() && seenUrls.add(subUrl)) {
                                val isHls = subFmt == "hls" || subUrl.contains(".m3u8", ignoreCase = true)
                                val h = if (subQ > 0) subQ else 720
                                streams.add(
                                    VaultQualityStream(
                                        label = if (isHls && subQ == 0) "Tự động (HLS)" else "${h}p",
                                        height = h,
                                        url = subUrl,
                                        isHls = isHls
                                    )
                                )
                            }
                        }
                    }
                }
                continue
            }

            if (!remote && seenUrls.add(videoUrl)) {
                val qHeight = when (qualityField) {
                    is Int -> qualityField
                    is Number -> qualityField.toInt()
                    is String -> qualityField.toIntOrNull() ?: 0
                    else -> 0
                }
                val isHls = format == "hls" || videoUrl.contains(".m3u8", ignoreCase = true)
                val h = if (qHeight > 0) qHeight else 720
                streams.add(
                    VaultQualityStream(
                        label = if (isHls && qHeight == 0) "Tự động (HLS)" else "${h}p",
                        height = h,
                        url = videoUrl,
                        isHls = isHls
                    )
                )
            }
        }

        // Prefer highest resolution first (MP4 or HLS), deduplicating by height+format cleanly
        return streams
            .sortedWith(
                compareByDescending<VaultQualityStream> { it.height }
                    .thenByDescending { if (it.isHls) 1 else 0 }
            )
            .distinctBy { "${it.height}_${it.isHls}" }
    }

    private fun fetchText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", REFERER)
            .header("Accept-Language", "en-US,en;q=0.9,vi;q=0.8")
            .header("Cookie", COOKIE_HEADER)
            .build()

        VaultNetworkClient.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            return resp.body?.string().orEmpty()
        }
    }

    /**
     * Parses video cards from Pornhub HTML listing/search/related pages.
     */
    fun parseListingHtml(html: String): List<VaultVideoItem> {
        if (html.isBlank()) return emptyList()
        val result = ArrayList<VaultVideoItem>()
        val seenKeys = HashSet<String>()

        // Split around `<li` blocks that contain `data-video-vkey`
        val vkeyRegex = Regex("""data-video-vkey=["']([a-zA-Z0-9_-]{6,32})["']""")
        val matches = vkeyRegex.findAll(html).toList()

        for (idx in matches.indices) {
            val match = matches[idx]
            val vkey = match.groupValues[1]
            if (!seenKeys.add(vkey)) continue

            val start = match.range.first
            val end = if (idx + 1 < matches.size) {
                minOf(matches[idx + 1].range.first, start + 5000)
            } else {
                minOf(html.length, start + 5000)
            }
            val block = html.substring(start, end)

            val title = extractFirstMatch(
                block,
                Regex("""class=["'][^"']*title[^"']*["'][^>]*>.*?<a[^>]*title=["']([^"']+)["']""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
                Regex("""<a[^>]*href=["'][^"']*viewkey=$vkey[^"']*["'][^>]*title=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""title=["']([^"']{4,180})["']""", RegexOption.IGNORE_CASE)
            )?.let { decodeHtmlEntities(it) }?.trim().orEmpty()

            if (title.isBlank()) continue

            val thumb = extractFirstMatch(
                block,
                Regex("""data-thumb_url=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""data-mediumthumb=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""data-src=["'](https?://[^"']+\.(?:jpg|jpeg|webp)[^"']*)["']""", RegexOption.IGNORE_CASE),
                Regex("""<img[^>]*src=["'](https?://[^"']+\.(?:jpg|jpeg|webp)[^"']*)["']""", RegexOption.IGNORE_CASE)
            )?.let { decodeHtmlEntities(it) }.orEmpty()

            val duration = extractFirstMatch(
                block,
                Regex("""<var[^>]*class=["'][^"']*duration[^"']*["'][^>]*>([^<]+)</var>""", RegexOption.IGNORE_CASE)
            )?.trim().orEmpty()

            val views = extractFirstMatch(
                block,
                Regex("""class=["'][^"']*views[^"']*["'][^>]*>.*?<var[^>]*>([^<]+)</var>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            )?.trim().orEmpty()

            val uploaderMatch = Regex(
                """class=["'][^"']*usernameWrap[^"']*["'][^>]*>.*?<a[^>]*href=["']([^"']+)["'][^>]*>([^<]+)</a>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            ).find(block)
            val uploaderPath = uploaderMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val uploader = uploaderMatch?.groupValues?.getOrNull(2)?.let { decodeHtmlEntities(it) }?.trim().orEmpty()

            result.add(
                VaultVideoItem(
                    viewkey = vkey,
                    title = title,
                    thumbnailUrl = thumb,
                    durationText = duration,
                    viewsText = if (views.isNotEmpty()) "$views lượt xem" else "",
                    uploaderName = uploader,
                    uploaderProfilePath = uploaderPath
                )
            )
        }

        return result
    }

    /**
     * Extracts the balanced JSON object assigned to `var flashvars_<digits> = { ... };`.
     */
    fun extractFlashvarsJson(html: String): String? {
        val marker = Regex("""var\s+flashvars_\d+\s*=\s*\{""").find(html) ?: return null
        val startBrace = html.indexOf('{', marker.range.first)
        if (startBrace < 0) return null

        var depth = 0
        var inString = false
        var escape = false
        for (i in startBrace until html.length) {
            val ch = html[i]
            if (escape) {
                escape = false
                continue
            }
            if (ch == '\\' && inString) {
                escape = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) {
                        return html.substring(startBrace, i + 1)
                    }
                }
            }
        }
        return null
    }

    fun parseStoryboardSpec(thumbsObj: JSONObject?): VaultStoryboardSpec? {
        if (thumbsObj == null) return null
        val pattern = thumbsObj.optString("urlPattern", "").trim()
        if (pattern.isBlank()) return null
        val freq = thumbsObj.optInt("samplingFrequency", 10).coerceAtLeast(1)
        val w = thumbsObj.optInt("thumbWidth", 160).coerceAtLeast(40)
        val h = thumbsObj.optInt("thumbHeight", 90).coerceAtLeast(30)
        return VaultStoryboardSpec(
            urlPattern = pattern,
            samplingFrequencySec = freq,
            thumbWidth = w,
            thumbHeight = h
        )
    }

    /**
     * Resolves the sprite sheet URL and tile index for a given seek timestamp [targetSeconds].
     */
    fun resolveStoryboardCoordinates(
        spec: VaultStoryboardSpec,
        targetSeconds: Long,
        tilesPerSheet: Int = spec.tilesPerSheetFallback
    ): Pair<String, Int> {
        val safeSec = targetSeconds.coerceAtLeast(0L)
        val frameIndex = (safeSec / spec.samplingFrequencySec).toInt()
        val safeTiles = tilesPerSheet.coerceAtLeast(1)
        val sheetIndex = frameIndex / safeTiles
        val tileIndex = frameIndex % safeTiles
        val sheetUrl = spec.urlPattern
            .replace("{0}", sheetIndex.toString())
            .replace("{index}", sheetIndex.toString())
        return sheetUrl to tileIndex
    }

    /**
     * Parses Pornstar cards from `/pornstars` HTML listing pages.
     */
    fun parsePornstarsHtml(html: String): List<VaultPornstarItem> {
        if (html.isBlank()) return emptyList()
        val result = ArrayList<VaultPornstarItem>()
        val seenPaths = HashSet<String>()

        val linkRegex = Regex("""href=["'](/(?:pornstar|model)/[a-zA-Z0-9_-]+)["']""")
        val matches = linkRegex.findAll(html).toList()

        for (idx in matches.indices) {
            val m = matches[idx]
            val path = m.groupValues[1]
            if (!seenPaths.add(path)) continue

            val start = (m.range.first - 600).coerceAtLeast(0)
            val end = minOf(html.length, m.range.last + 1800)
            val block = html.substring(start, end)

            val name = extractFirstMatch(
                block,
                Regex("""class=["'][^"']*pornStarName[^"']*["'][^>]*>([^<]+)<""", RegexOption.IGNORE_CASE),
                Regex("""class=["'][^"']*title[^"']*["'][^>]*>.*?<a[^>]*href=["']$path["'][^>]*>([^<]+)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
                Regex("""<a[^>]*href=["']$path["'][^>]*title=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""<img[^>]*alt=["']([^"']{2,60})["']""", RegexOption.IGNORE_CASE)
            )?.let { decodeHtmlEntities(it) }?.trim()
                ?: path.substringAfterLast('/').replace('-', ' ').replaceFirstChar { it.uppercase() }

            val avatar = extractFirstMatch(
                block,
                Regex("""data-thumb_url=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""data-src=["'](https?://[^"']+\.(?:jpg|jpeg|webp)[^"']*)["']""", RegexOption.IGNORE_CASE),
                Regex("""<img[^>]*src=["'](https?://[^"']+\.(?:jpg|jpeg|webp)[^"']*)["']""", RegexOption.IGNORE_CASE)
            )?.let { decodeHtmlEntities(it) }.orEmpty()

            if (avatar.isBlank()) continue

            val videosCount = extractFirstMatch(
                block,
                Regex("""class=["'][^"']*videosNumber[^"']*["'][^>]*>([^<]+)<""", RegexOption.IGNORE_CASE),
                Regex("""(\d+\s+Videos)""", RegexOption.IGNORE_CASE)
            )?.trim().orEmpty()

            val rank = extractFirstMatch(
                block,
                Regex("""class=["'][^"']*rank_number[^"']*["'][^>]*>([^<]+)<""", RegexOption.IGNORE_CASE)
            )?.trim().orEmpty()

            result.add(
                VaultPornstarItem(
                    profilePath = path,
                    name = name,
                    avatarUrl = avatar,
                    videoCountText = videosCount,
                    rankText = if (rank.isNotEmpty()) "#$rank" else ""
                )
            )
        }
        return result
    }

    private fun extractUploaderInfoFromWatchHtml(html: String): Pair<String, String> {
        val m = Regex(
            """class=["'][^"']*usernameBadgesWrapper[^"']*["'][^>]*>.*?<a[^>]*href=["']([^"']+)["'][^>]*>([^<]+)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).find(html)
        val path = m?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val name = m?.groupValues?.getOrNull(2)?.let { decodeHtmlEntities(it) }?.trim().orEmpty()
        return name to path
    }

    private fun extractFirstMatch(text: String, vararg regexes: Regex): String? {
        for (r in regexes) {
            val m = r.find(text)
            if (m != null && m.groupValues.size > 1 && m.groupValues[1].isNotBlank()) {
                return m.groupValues[1]
            }
        }
        return null
    }

    fun parseDurationTextToSec(text: String): Long {
        val parts = text.trim().split(':').mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60L + parts[1]
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            else -> 0L
        }
    }

    private fun decodeHtmlEntities(raw: String): String {
        return raw
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }
}

/**
 * In-memory ephemeral sprite-sheet bitmap loader & cropper for instant horizontal scrub-to-seek thumbnails.
 * Everything stays strictly in RAM and is evicted/cleared on exit!
 */
object StoryboardThumbLoader {

    private val sheetCache = LruCache<String, Bitmap>(12)

    suspend fun loadFrameAt(spec: VaultStoryboardSpec, targetSeconds: Long): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                // First figure out sheet using default 5x5=25 tiles, then measure real sheet grid dynamically
                val (initialUrl, _) = PrivateHubExtractor.resolveStoryboardCoordinates(spec, targetSeconds, 25)
                val firstSheet = fetchOrCachedSheet(initialUrl) ?: return@runCatching null

                val cols = (firstSheet.width / spec.thumbWidth).coerceAtLeast(1)
                val rows = (firstSheet.height / spec.thumbHeight).coerceAtLeast(1)
                val actualTilesPerSheet = (cols * rows).coerceAtLeast(1)

                val (realUrl, tileIndex) = PrivateHubExtractor.resolveStoryboardCoordinates(
                    spec,
                    targetSeconds,
                    actualTilesPerSheet
                )
                val sheet = if (realUrl == initialUrl) firstSheet else (fetchOrCachedSheet(realUrl) ?: firstSheet)

                val sheetCols = (sheet.width / spec.thumbWidth).coerceAtLeast(1)
                val sheetRows = (sheet.height / spec.thumbHeight).coerceAtLeast(1)
                val clampedTile = tileIndex.coerceIn(0, (sheetCols * sheetRows) - 1)

                val col = clampedTile % sheetCols
                val row = clampedTile / sheetCols
                val x = (col * spec.thumbWidth).coerceIn(0, (sheet.width - 1).coerceAtLeast(0))
                val y = (row * spec.thumbHeight).coerceIn(0, (sheet.height - 1).coerceAtLeast(0))
                val w = minOf(spec.thumbWidth, sheet.width - x).coerceAtLeast(1)
                val h = minOf(spec.thumbHeight, sheet.height - y).coerceAtLeast(1)

                Bitmap.createBitmap(sheet, x, y, w, h)
            }.getOrNull()
        }

    private fun fetchOrCachedSheet(url: String): Bitmap? {
        sheetCache.get(url)?.let { if (!it.isRecycled) return it }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", PrivateHubExtractor.USER_AGENT)
            .header("Referer", PrivateHubExtractor.REFERER)
            .build()

        VaultNetworkClient.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val bytes = resp.body?.bytes() ?: return null
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            sheetCache.put(url, bmp)
            return bmp
        }
    }

    fun clearMemory() {
        sheetCache.evictAll()
    }
}
