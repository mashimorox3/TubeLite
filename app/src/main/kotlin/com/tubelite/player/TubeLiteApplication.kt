package com.tubelite.player

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.tubelite.player.data.TubeStorageRepository
import com.tubelite.player.ota.OtaUpdateManager
import com.tubelite.player.youtube.YouTubeExtractorService

class TubeLiteApplication : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        TubeStorageRepository.init(this)
        OtaUpdateManager.init(this)
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient { YouTubeExtractorService.downloader.client }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(80L * 1024L * 1024L)
                    .build()
            }
            .allowHardware(true)
            .crossfade(120)
            .respectCacheHeaders(false)
            .build()
    }
}
