package com.d2pulse.app.network

import java.net.URI

/**
 * 图片镜像地址生成与体积格式化（纯 Kotlin，不依赖 Android 框架，方便单元测试）。
 *
 * Steam CDN 在部分网络环境下偶尔会限流或超时，因此对四大官方镜像域名按顺序兜底，
 * 并在英雄 / 物品图标全部失败时退回国服 dota2.com.cn 的镜像。
 */
object ImageUrlMirrors {
    val STEAM_MIRRORS: List<String> = listOf(
        "cdn.cloudflare.steamstatic.com",
        "cdn.akamai.steamstatic.com",
        "cdn.fastly.steamstatic.com",
        "cdn.steamstatic.com"
    )

    fun isSteamMirrorHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h in STEAM_MIRRORS
    }

    /**
     * 为图片 URL 生成按优先级排列的候选地址列表：
     * 1. 若有已验证可用的 [preferredHost]，优先尝试它
     * 2. 其余 Steam 官方镜像按顺序尝试
     * 3. 英雄 / 物品图标最后退回 dota2.com.cn 国服图床
     * 非 Steam 镜像地址直接返回原地址。
     */
    fun candidateUrls(url: String, preferredHost: String? = null): List<String> {
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return listOf(url)
        }
        val host = uri.host?.lowercase() ?: return listOf(url)
        if (host !in STEAM_MIRRORS) return listOf(url)

        val hosts = mutableListOf<String>()
        val pref = preferredHost?.lowercase()
        if (pref != null && pref in STEAM_MIRRORS) hosts.add(pref)
        if (host !in hosts) hosts.add(host)
        for (m in STEAM_MIRRORS) {
            if (m !in hosts) hosts.add(m)
        }

        val scheme = uri.scheme ?: "https"
        val path = uri.rawPath ?: ""
        val query = uri.rawQuery?.let { "?$it" } ?: ""
        val out = mutableListOf<String>()
        for (h in hosts) {
            out.add("$scheme://$h$path$query")
        }

        var cnFallback: String? = null
        if (path.startsWith("/apps/dota2/images/dota_react/heroes/") && path.endsWith(".png")) {
            val file = path.substringAfterLast('/')
            val name = file.removeSuffix(".png")
            cnFallback = "https://www.dota2.com.cn/images/heroes/${name}_hphover.png"
        } else if (path.startsWith("/apps/dota2/images/dota_react/items/") && path.endsWith(".png")) {
            val file = path.substringAfterLast('/')
            val name = file.removeSuffix(".png")
            cnFallback = "https://www.dota2.com.cn/images/items/${name}_lg.png"
        }
        if (cnFallback != null) {
            out.add(minOf(2, out.size), cnFallback)
        }
        return out
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        if (bytes < 1024L * 1024L) {
            return "${maxOf(1L, bytes / 1024L)} KB"
        }
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format("%.1f MB", mb)
    }
}
