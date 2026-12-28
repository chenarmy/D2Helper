package com.d2pulse.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache

/**
 * 应用入口：只做一件事——给 Coil 一份固定的图片缓存配置。
 *
 * 图床（Steam CDN）的图片响应里没有 Cache-Control，Coil 默认按响应头判断过期：每次冷启动磁盘缓存里的图都要先联网
 * 问一遍"有没有变"（304）才肯显示，所以图标每次都要重新走网络。这里关掉"按响应头判断"（respectCacheHeaders = false）：
 * 下载过一次就一直用磁盘缓存里的文件（图标地址固定，内容随游戏版本更新，重新安装或缓存被系统清理时会再下载）。
 * 磁盘缓存在 cacheDir/image_cache（Coil 的默认位置，原来的缓存继续可用），上限 128MB，超出后 Coil 淘汰最久没用的。
 * 小程序 / iOS 端也是各存一份本地图片。
 */
class D2PulseApplication : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .respectCacheHeaders(false)
        .memoryCache(MemoryCache.Builder(this).maxSizePercent(0.25).build())
        .diskCache(
            DiskCache.Builder()
                .directory(cacheDir.resolve(IMAGE_DISK_DIR))
                .maxSizeBytes(IMAGE_DISK_BYTES)
                .build()
        )
        .build()

    private companion object {
        const val IMAGE_DISK_DIR = "image_cache"
        const val IMAGE_DISK_BYTES = 128L * 1024 * 1024
    }
}
