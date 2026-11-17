package dev.silas.arboosteroid

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches and caches a site's icon directly from the site (no third-party favicon
 * service). Prefers the large icons a page declares (apple-touch-icon, sized PNG
 * icons) and falls back to /apple-touch-icon.png and /favicon.ico.
 */
object Favicons {
    private const val MIN_SIZE = 32
    private val memory = LruCache<String, ImageBitmap>(64)
    private val locks = HashMap<String, Mutex>()
    private val failed = HashSet<String>()

    fun hostOf(url: String): String = Uri.parse(url).host.orEmpty().lowercase()

    fun cacheFile(context: Context, host: String) =
        File(File(context.filesDir, "favicons").apply { mkdirs() }, host.replace(Regex("[^a-z0-9.-]"), "_") + ".img")

    /** Cached icon bytes for the glasses Home page, or null. */
    fun cachedBytes(context: Context, host: String): ByteArray? =
        cacheFile(context, host).takeIf { it.exists() && it.length() > 0 }?.readBytes()

    suspend fun load(context: Context, url: String): ImageBitmap? {
        val host = hostOf(url)
        if (host.isEmpty()) return null
        memory.get(host)?.let { return it }
        val lock = synchronized(locks) { locks.getOrPut(host) { Mutex() } }
        return lock.withLock {
            memory.get(host)?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                val file = cacheFile(context, host)
                if (!file.exists() && host !in failed) {
                    val bytes = fetch(url)
                    if (bytes != null) file.writeBytes(bytes) else synchronized(failed) { failed += host }
                }
                val bitmap = file.takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
                bitmap?.asImageBitmap()?.also { memory.put(host, it) }
            }
        }
    }

    /** Drops the cached icon so the next load fetches it again (e.g. after a service URL changed). */
    fun forget(context: Context, url: String) {
        val host = hostOf(url)
        memory.remove(host)
        synchronized(failed) { failed -= host }
        cacheFile(context, host).delete()
    }

    private fun fetch(pageUrl: String): ByteArray? {
        val origin = Uri.parse(pageUrl).let { "${it.scheme ?: "https"}://${it.authority}" }
        val candidates = LinkedHashSet<String>()
        // 1. Icons declared in the page's <head>, largest first.
        get(pageUrl, 256 * 1024)?.let { html -> candidates += declaredIcons(String(html), origin) }
        // 2. Conventional locations.
        candidates += "$origin/apple-touch-icon.png"
        candidates += "$origin/favicon.ico"
        for (candidate in candidates) {
            val bytes = get(candidate, 2 * 1024 * 1024) ?: continue
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth >= MIN_SIZE && opts.outHeight >= MIN_SIZE) return bytes
            if (opts.outWidth > 0 && candidate == candidates.last()) return bytes // tiny .ico is still better than nothing
        }
        return null
    }

    private val linkTag = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val attr = { name: String -> Regex("$name\\s*=\\s*([\"'])(.*?)\\1", RegexOption.IGNORE_CASE) }

    private fun declaredIcons(html: String, origin: String): List<String> {
        val head = html.substringBefore("</head>", html)
        return linkTag.findAll(head).mapNotNull { m ->
            val tag = m.value
            val rel = attr("rel").find(tag)?.groupValues?.get(2)?.lowercase() ?: return@mapNotNull null
            if ("icon" !in rel) return@mapNotNull null
            val href = attr("href").find(tag)?.groupValues?.get(2) ?: return@mapNotNull null
            if (href.endsWith(".svg", ignoreCase = true) || href.startsWith("data:")) return@mapNotNull null // not decodable
            val size = attr("sizes").find(tag)?.groupValues?.get(2)?.substringBefore('x')?.toIntOrNull() ?: 0
            val score = size + if ("apple-touch-icon" in rel) 1000 else 0
            score to resolve(href.replace("&amp;", "&"), origin)
        }.sortedByDescending { it.first }.map { it.second }.toList()
    }

    private fun resolve(href: String, origin: String): String = when {
        href.startsWith("http://") || href.startsWith("https://") -> href
        href.startsWith("//") -> "https:$href"
        href.startsWith("/") -> origin + href
        else -> "$origin/$href"
    }

    private fun get(url: String, limit: Int): ByteArray? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 6_000
            conn.readTimeout = 10_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36")
            if (conn.responseCode != 200) return@runCatching null
            conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (out.size() < limit) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
