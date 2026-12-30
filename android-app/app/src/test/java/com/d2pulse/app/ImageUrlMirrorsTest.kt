package com.d2pulse.app

import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.network.ImageUrlMirrors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageUrlMirrorsTest {

    @Test
    fun candidateUrls_heroIncludesAllMirrorsAndDota2CnFallback() {
        val src = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/heroes/silencer.png"
        val out = ImageUrlMirrors.candidateUrls(src)
        assertEquals(5, out.size)
        assertEquals(src, out[0])
        assertEquals("https://cdn.akamai.steamstatic.com/apps/dota2/images/dota_react/heroes/silencer.png", out[1])
        assertEquals("https://cdn.fastly.steamstatic.com/apps/dota2/images/dota_react/heroes/silencer.png", out[2])
        assertEquals("https://cdn.steamstatic.com/apps/dota2/images/dota_react/heroes/silencer.png", out[3])
        assertEquals("https://www.dota2.com.cn/images/heroes/silencer_hphover.png", out[4])
    }

    @Test
    fun candidateUrls_itemIncludesAllMirrorsAndDota2CnFallback() {
        val src = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/items/blink.png"
        val out = ImageUrlMirrors.candidateUrls(src)
        assertEquals(5, out.size)
        assertEquals("https://www.dota2.com.cn/images/items/blink_lg.png", out.last())
    }

    @Test
    fun candidateUrls_preferredHostMovesToFront() {
        val src = "https://cdn.cloudflare.steamstatic.com/apps/dota2/images/dota_react/items/blink.png"
        val out = ImageUrlMirrors.candidateUrls(src, preferredHost = "cdn.fastly.steamstatic.com")
        assertEquals("https://cdn.fastly.steamstatic.com/apps/dota2/images/dota_react/items/blink.png", out[0])
        assertEquals(src, out[1])
        assertEquals(out.size, out.toSet().size)
    }

    @Test
    fun candidateUrls_nonSteamHostReturnsOriginalOnly() {
        val src = "https://avatars.steamstatic.com/abcdef_full.jpg"
        assertEquals(listOf(src), ImageUrlMirrors.candidateUrls(src, preferredHost = "cdn.fastly.steamstatic.com"))
    }

    @Test
    fun formatBytes_formatsKbAndMb() {
        assertEquals("0 KB", ImageUrlMirrors.formatBytes(0))
        assertEquals("1 KB", ImageUrlMirrors.formatBytes(512))
        assertEquals("200 KB", ImageUrlMirrors.formatBytes(200L * 1024L))
        assertEquals("1.5 MB", ImageUrlMirrors.formatBytes((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun allStaticIconUrls_nonEmptyAndUnique() {
        val urls = DotaMeta.allStaticIconUrls()
        assertTrue(urls.size > 200)
        assertEquals(urls.size, urls.toSet().size)
        assertTrue(urls.all { it.startsWith("https://cdn.cloudflare.steamstatic.com/") })
    }
}
