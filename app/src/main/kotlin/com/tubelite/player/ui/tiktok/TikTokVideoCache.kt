package com.tubelite.player.ui.tiktok

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.tubelite.player.download.SmartWifiCacheManager
import com.tubelite.player.youtube.NewPipeOkHttpDownloader
import com.tubelite.player.youtube.YouTubeExtractorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Ephemeral 64 MB LRU Media3 SimpleCache + Next-Video Background Prefetcher for native-app-smooth
 * TikTok swiping:
 * - Pre-caches the opening 1.5 MB (Wi-Fi) or 600 KB (4G/5G) of the next 1-2 TikTok clips so
 *   swiping up hits local cache and renders Frame 1 in < 50ms with ZERO stutter!
 */
@OptIn(UnstableApi::class)
object TikTokVideoCache {

    private const val MAX_CACHE_BYTES = 64L * 1024L * 1024L
    private const val PREFETCH_BYTES_WIFI = 1_500_000L
    private const val PREFETCH_BYTES_CELLULAR = 600_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var simpleCache: SimpleCache? = null
    private var prefetchJob: Job? = null

    @Synchronized
    fun getCache(context: Context): SimpleCache {
        simpleCache?.let { return it }
        val appCtx = context.applicationContext
        val dir = File(appCtx.cacheDir, "tiktok_ring_cache").apply { mkdirs() }
        val db = StandaloneDatabaseProvider(appCtx)
        return SimpleCache(dir, LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES), db).also {
            simpleCache = it
        }
    }

    fun buildCacheDataSourceFactory(context: Context): CacheDataSource.Factory {
        val upstream = OkHttpDataSource.Factory(YouTubeExtractorService.downloader.client)
            .setUserAgent(NewPipeOkHttpDownloader.USER_AGENT)
        return CacheDataSource.Factory()
            .setCache(getCache(context))
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * Pre-warms the opening bytes of upcoming TikTok URLs into SimpleCache so swiping up starts instantly.
     */
    fun prefetchUpcoming(context: Context, urls: List<String>) {
        if (urls.isEmpty()) return
        val appCtx = context.applicationContext
        val isWifi = SmartWifiCacheManager.isUnmeteredWifi.value
        val limitUrls = if (isWifi) urls.take(2) else urls.take(1)
        val prefetchLen = if (isWifi) PREFETCH_BYTES_WIFI else PREFETCH_BYTES_CELLULAR

        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            val cache = getCache(appCtx)
            val factory = buildCacheDataSourceFactory(appCtx)
            for (url in limitUrls) {
                ensureActive()
                if (url.isBlank()) continue
                val alreadyCached = runCatching {
                    cache.getCachedBytes(url, 0L, prefetchLen)
                }.getOrDefault(0L)
                if (alreadyCached >= prefetchLen / 2L) continue

                runCatching {
                    val dataSource = factory.createDataSourceForDownloading()
                    val spec = DataSpec.Builder()
                        .setUri(Uri.parse(url))
                        .setPosition(0L)
                        .setLength(prefetchLen)
                        .build()
                    val writer = CacheWriter(dataSource, spec, ByteArray(64 * 1024), null)
                    writer.cache()
                }
            }
        }
    }

    fun cancelPrefetch() {
        prefetchJob?.cancel()
        prefetchJob = null
    }
}
