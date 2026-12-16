package com.d2pulse.app.network

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.model.AppReleaseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

class UpdateChecker {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    companion object {
        const val VERSION_JSON_URL = "https://github.com/chenarmy/D2Helper/releases/latest/download/version.json"
        const val GITHUB_API_URL = "https://api.github.com/repos/chenarmy/D2Helper/releases/latest"
        const val RELEASES_PAGE_URL = "https://github.com/chenarmy/D2Helper/releases"
    }

    suspend fun checkLatest(currentVersion: String): AppReleaseInfo? = withContext(Dispatchers.IO) {
        val fromStatic = runCatching { fetchVersionJson() }.getOrNull()
        val info = fromStatic ?: runCatching { fetchGitHubApi() }.getOrNull() ?: return@withContext null
        val hasNew = DotaMeta.compareSemVer(info.version, currentVersion) > 0
        info.copy(hasUpdate = hasNew)
    }

    private fun fetchVersionJson(): AppReleaseInfo? {
        val req = Request.Builder().url(VERSION_JSON_URL).header("User-Agent", "D2Pulse-Android").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val o = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val ver = o["version"]?.jsonPrimitive?.contentOrNull ?: return null
            return AppReleaseInfo(
                version = ver.removePrefix("v"),
                tag = o["tag"]?.jsonPrimitive?.contentOrNull ?: "v$ver",
                releaseNotes = o["releaseNotes"]?.jsonPrimitive?.contentOrNull ?: "优化功能与稳定性",
                apkUrl = o["apkUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                ipaUrl = o["ipaUrl"]?.jsonPrimitive?.contentOrNull ?: "",
                releaseUrl = o["releaseUrl"]?.jsonPrimitive?.contentOrNull ?: RELEASES_PAGE_URL,
                hasUpdate = false
            )
        }
    }

    private fun fetchGitHubApi(): AppReleaseInfo? {
        val req = Request.Builder().url(GITHUB_API_URL).header("User-Agent", "D2Pulse-Android").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val o = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
            val assets = o["assets"]?.jsonArray ?: JsonArray(emptyList())
            var apkUrl = ""
            var ipaUrl = ""
            for (el in assets) {
                val a = el.jsonObject
                val name = a["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val dl = a["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (name.endsWith(".apk")) apkUrl = dl
                if (name.endsWith(".ipa")) ipaUrl = dl
            }
            return AppReleaseInfo(
                version = tag.removePrefix("v"),
                tag = tag,
                releaseNotes = o["body"]?.jsonPrimitive?.contentOrNull ?: "新版本已发布",
                apkUrl = apkUrl,
                ipaUrl = ipaUrl,
                releaseUrl = o["html_url"]?.jsonPrimitive?.contentOrNull ?: RELEASES_PAGE_URL,
                hasUpdate = false
            )
        }
    }

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        tag: String,
        onProgress: (Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        if (apkUrl.isBlank()) throw IllegalArgumentException("未找到 APK 下载地址")
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "D2Pulse-$tag.apk")
        val req = Request.Builder().url(apkUrl).header("User-Agent", "D2Pulse-Android").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("下载失败 (${resp.code})")
            val body = resp.body ?: throw RuntimeException("下载内容为空")
            val total = body.contentLength()
            body.byteStream().use { input ->
                target.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    var read: Int
                    var downloaded = 0L
                    var lastPct = -1
                    while (input.read(buf).also { read = it } != -1) {
                        output.write(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
        }
        onProgress(100)
        target
    }

    fun launchInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }
}
