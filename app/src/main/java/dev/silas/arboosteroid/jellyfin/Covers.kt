package dev.silas.arboosteroid.jellyfin

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import dev.silas.arboosteroid.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cover art for the Jellyfin offline library. Covers of downloaded items are kept
 * in app storage so they show offline; browse covers live in the cache directory.
 */
object Covers {
    private val memory = object : LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    private fun dir(context: Context, persistent: Boolean) =
        File(if (persistent) context.filesDir else context.cacheDir, "jellyfin-covers").apply { mkdirs() }

    private fun file(context: Context, id: String, persistent: Boolean) = File(dir(context, persistent), "$id.jpg")

    /** Loads [id]'s primary image, falling back to [fallbackId] (e.g. the series poster for an episode). */
    suspend fun load(context: Context, repo: JellyfinRepo, id: String, fallbackId: String?, persistent: Boolean): ImageBitmap? {
        memory.get(id)?.let { return it }
        return withContext(Dispatchers.IO) {
            val candidates = listOfNotNull(id, fallbackId)
            for (candidate in candidates) {
                val f = sequenceOf(file(context, candidate, true), file(context, candidate, false)).firstOrNull { it.exists() }
                    ?: fetch(context, repo, candidate, persistent)
                    ?: continue
                val bitmap = runCatching { BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull() ?: continue
                memory.put(id, bitmap)
                return@withContext bitmap
            }
            null
        }
    }

    /** Stores covers for a downloaded item so they're available offline. */
    suspend fun keep(context: Context, repo: JellyfinRepo, vararg ids: String?) = withContext(Dispatchers.IO) {
        ids.filterNotNull().forEach { id ->
            val target = file(context, id, true)
            if (target.exists()) return@forEach
            val cached = file(context, id, false)
            if (cached.exists()) cached.copyTo(target, overwrite = true) else fetch(context, repo, id, true)
        }
    }

    /** Stored cover file (downloaded items first, then browse cache), or null. */
    fun storedFile(context: Context, id: String): File? =
        sequenceOf(file(context, id, true), file(context, id, false)).firstOrNull { it.exists() && it.length() > 0 }

    fun forget(context: Context, id: String) {
        file(context, id, true).delete()
        memory.remove(id)
    }

    private fun fetch(context: Context, repo: JellyfinRepo, id: String, persistent: Boolean): File? {
        val s = repo.session ?: return null
        return runCatching {
            val conn = URL(repo.client.imageUrl(s, id, 480)).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 6_000
                conn.readTimeout = 15_000
                conn.setRequestProperty("Authorization", repo.client.authHeader(s.token))
                if (conn.responseCode != 200) return@runCatching null
                val target = file(context, id, persistent)
                val tmp = File(target.path + ".part")
                conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                tmp.renameTo(target)
                target
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}

/** Cover image with a lettered placeholder while loading or when there is no artwork. */
@Composable
fun Cover(
    repo: JellyfinRepo,
    id: String,
    fallbackId: String?,
    title: String,
    width: Dp,
    height: Dp,
    persistent: Boolean = false,
) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, id, fallbackId) {
        value = Covers.load(context.applicationContext, repo, id, fallbackId, persistent)
    }
    Box(
        Modifier
            .size(width, height)
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.Surface2),
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        if (img != null) {
            Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(width, height))
        } else {
            Text(title.trim().take(1).uppercase(), color = Palette.Muted, fontSize = 22.sp)
        }
    }
}
