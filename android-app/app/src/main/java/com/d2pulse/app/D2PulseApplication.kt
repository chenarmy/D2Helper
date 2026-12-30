package com.d2pulse.app

import android.app.Application
import android.content.Context
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.annotation.ExperimentalCoilApi
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.network.ImageUrlMirrors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 应用入口：配置 Coil 的持久化磁盘缓存 + Steam 多镜像自动切换，并在启动后低并发预缓存全部英雄与物品图标。
 *
 * 1. 磁盘目录放在 noBackupFilesDir/image_cache（不被系统当作临时缓存清理，也不占云备份空间），并兼容迁移旧版 cacheDir/image_cache。
 * 2. respectCacheHeaders(false)：Steam CDN 响应里没有 Cache-Control，关闭按响应头校验后下载过一次即永久读本地。
 * 3. OkHttp 拦截器在四个 Steam 官方镜像与国服 dota2.com.cn 兜底间自动切换，并记住当前会话可用的首选镜像。
 */
class D2PulseApplication : Application(), ImageLoaderFactory {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var preferredSteamHost: String? = null

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            delay(2_000L)
            ImageCacheManager.prefetchStaticAssets(this@D2PulseApplication)
        }
    }

    override fun newImageLoader(): ImageLoader {
        val targetDir = ImageCacheManager.diskDir(this)
        val legacyDir = File(cacheDir, IMAGE_DISK_DIR)
        if (!targetDir.exists() && legacyDir.exists()) {
            try {
                targetDir.mkdirs()
                legacyDir.listFiles()?.forEach { f ->
                    val dest = File(targetDir, f.name)
                    if (!dest.exists()) f.renameTo(dest)
                }
            } catch (_: Exception) {
            }
        }

        val dispatcher = Dispatcher().apply {
            maxRequests = 24
            maxRequestsPerHost = 6
        }

        val mirrorInterceptor = Interceptor { chain ->
            val original = chain.request()
            val urlStr = original.url.toString()
            val candidates = ImageUrlMirrors.candidateUrls(urlStr, preferredSteamHost)
            if (candidates.size <= 1) {
                return@Interceptor chain.proceed(original)
            }
            var lastError: IOException? = null
            for (i in candidates.indices) {
                val candidate = candidates[i]
                val isLast = i == candidates.lastIndex
                val req = if (candidate == urlStr) original else original.newBuilder().url(candidate).build()
                try {
                    val resp: Response = chain.proceed(req)
                    if (resp.isSuccessful) {
                        val hitHost = req.url.host.lowercase()
                        if (ImageUrlMirrors.isSteamMirrorHost(hitHost)) {
                            preferredSteamHost = hitHost
                        }
                        return@Interceptor resp
                    }
                    if (isLast) return@Interceptor resp
                    resp.close()
                } catch (e: IOException) {
                    lastError = e
                    if (isLast) throw e
                }
            }
            throw lastError ?: IOException("All image mirrors failed for $urlStr")
        }

        val okHttp = OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .addInterceptor(mirrorInterceptor)
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(okHttp)
            .respectCacheHeaders(false)
            .memoryCache(MemoryCache.Builder(this).maxSizePercent(0.25).build())
            .diskCache(
                DiskCache.Builder()
                    .directory(targetDir)
                    .maxSizeBytes(IMAGE_DISK_BYTES)
                    .build()
            )
            .build()
    }

    companion object {
        const val IMAGE_DISK_DIR = "image_cache"
        const val IMAGE_DISK_BYTES = 128L * 1024 * 1024
    }
}

/** 图片缓存统计、清理与静态图标预缓存工具 */
object ImageCacheManager {
    private val prefetchMutex = Mutex()

    fun diskDir(context: Context): File = File(context.noBackupFilesDir, D2PulseApplication.IMAGE_DISK_DIR)

    /** 统计本地缓存文件数和占用字节数（排除 Coil 的 journal 文件） */
    suspend fun stats(context: Context): Pair<Int, Long> = withContext(Dispatchers.IO) {
        val dir = diskDir(context)
        if (!dir.exists()) return@withContext (0 to 0L)
        var count = 0
        var bytes = 0L
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name != "journal") {
                count += 1
                bytes += f.length()
            }
        }
        count to bytes
    }

    /** 清空内存与磁盘图片缓存 */
    @OptIn(ExperimentalCoilApi::class)
    suspend fun clearAll(context: Context) = withContext(Dispatchers.IO) {
        val loader = Coil.imageLoader(context)
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
    }

    /**
     * 低并发预缓存全部内置英雄与物品图标（已在磁盘缓存中的跳过，不消耗网络）。
     * [onProgress] 回调 (已完成数, 总缺失数)。
     */
    suspend fun prefetchStaticAssets(
        context: Context,
        onProgress: ((Int, Int) -> Unit)? = null
    ) = withContext(Dispatchers.IO) {
        if (!prefetchMutex.tryLock()) return@withContext
        try {
            val loader = Coil.imageLoader(context)
            val disk = loader.diskCache
            val missing = DotaMeta.allStaticIconUrls().filter { url ->
                val snap = disk?.openSnapshot(url)
                val exists = snap != null
                snap?.close()
                !exists
            }
            if (missing.isEmpty()) {
                onProgress?.invoke(0, 0)
                return@withContext
            }
            val total = missing.size
            val done = AtomicInteger(0)
            onProgress?.invoke(0, total)
            val sem = Semaphore(2)
            coroutineScope {
                for (url in missing) {
                    launch {
                        sem.withPermit {
                            try {
                                val req = ImageRequest.Builder(context)
                                    .data(url)
                                    .memoryCachePolicy(CachePolicy.DISABLED)
                                    .diskCachePolicy(CachePolicy.ENABLED)
                                    .build()
                                loader.execute(req)
                            } catch (_: Exception) {
                            } finally {
                                onProgress?.invoke(done.incrementAndGet(), total)
                            }
                        }
                    }
                }
            }
        } finally {
            prefetchMutex.unlock()
        }
    }
}
