package dev.silas.arboosteroid.jellyfin

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class OfflineItem(
    val id: String,
    val name: String,
    val type: String,
    val seriesId: String?,
    val seriesName: String?,
    val seasonId: String?,
    val season: Int?,
    val episode: Int?,
    val runtimeTicks: Long,
    val positionTicks: Long,
    val played: Boolean,
    val filePath: String,
    val downloadId: Long,
    val status: Status,
    val bytes: Long,
    val totalBytes: Long,
    /** Local progress not yet sent to the server. */
    val pendingSync: Boolean,
) {
    enum class Status { DOWNLOADING, DONE, FAILED }

    val label: String
        get() = if (type == "Episode") {
            val s = season?.let { "S$it" }.orEmpty()
            val e = episode?.let { "E$it" }.orEmpty()
            "$s$e · $name".trimStart(' ', '·')
        } else name

    val progressFraction: Float
        get() = if (runtimeTicks > 0) (positionTicks.toFloat() / runtimeTicks).coerceIn(0f, 1f) else 0f
}

/** One storage volume the downloads can live on (internal storage, SD card…). */
data class StorageVolume(val index: Int, val dir: File, val label: String, val freeBytes: Long, val totalBytes: Long)

/**
 * Jellyfin offline library: session, downloads (Android DownloadManager, so they
 * continue in the background) and two-way resume-position sync.
 */
class JellyfinRepo(private val context: Context, private val log: (String) -> Unit) {
    private val prefs = context.getSharedPreferences("jellyfin", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val downloadManager = context.getSystemService(DownloadManager::class.java)

    val client = JellyfinClient(
        prefs.getString("deviceId", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("deviceId", it).apply()
        },
    )

    var session by mutableStateOf<JfSession?>(null)
        private set
    val items = mutableStateListOf<OfflineItem>()
    var storageIndex by mutableStateOf(prefs.getInt("storageIndex", 0))
        private set
    var lastError by mutableStateOf<String?>(null)

    init {
        val token = prefs.getString("token", null)
        if (token != null) {
            session = JfSession(
                prefs.getString("server", "")!!, prefs.getString("userId", "")!!, token, prefs.getString("userName", "")!!,
            )
        }
        loadItems()
        refreshDownloads()
        syncPending()
    }

    // -------------------------------------------------------------- account

    suspend fun login(server: String, user: String, password: String) {
        val s = client.login(normalize(server), user, password)
        session = s
        prefs.edit().putString("server", s.server).putString("userId", s.userId)
            .putString("token", s.token).putString("userName", s.userName).apply()
        log("jellyfin: signed in as ${s.userName} on ${s.server}")
        syncPending()
    }

    fun logout() {
        session = null
        prefs.edit().remove("token").apply()
    }

    private fun normalize(server: String): String {
        val t = server.trim().trimEnd('/')
        if (t.startsWith("http://")) throw JellyfinException("Only https:// servers are supported")
        return if (t.startsWith("https://")) t else "https://$t"
    }

    // -------------------------------------------------------------- storage

    fun volumes(): List<StorageVolume> =
        context.getExternalFilesDirs("jellyfin").mapIndexedNotNull { i, dir ->
            if (dir == null) return@mapIndexedNotNull null
            dir.mkdirs()
            val stat = runCatching { StatFs(dir.path) }.getOrNull() ?: return@mapIndexedNotNull null
            val removable = runCatching { Environment.isExternalStorageRemovable(dir) }.getOrDefault(i > 0)
            StorageVolume(i, dir, if (removable) "SD card / USB" else "Phone storage", stat.availableBytes, stat.totalBytes)
        }

    fun setStorage(index: Int) {
        storageIndex = index
        prefs.edit().putInt("storageIndex", index).apply()
    }

    val usedBytes: Long get() = items.sumOf { if (it.status == OfflineItem.Status.DONE) File(it.filePath).length() else it.bytes }

    // ------------------------------------------------------------ downloads

    fun isDownloaded(id: String) = items.any { it.id == id }

    fun download(item: JfItem) {
        val s = session ?: return
        if (isDownloaded(item.id)) return
        val volume = volumes().firstOrNull { it.index == storageIndex } ?: volumes().firstOrNull() ?: run {
            lastError = "No storage available"
            return
        }
        if (item.sizeBytes > 0 && item.sizeBytes > volume.freeBytes - 200L * 1024 * 1024) {
            lastError = "Not enough space on ${volume.label} for ${item.name}"
            return
        }
        val ext = item.container?.substringBefore(',')?.takeIf { it.length in 2..5 } ?: "mkv"
        val safeName = (listOfNotNull(item.seriesName, item.name).joinToString(" - ")).replace(Regex("[^\\w .-]"), "_").take(80)
        val file = File(volume.dir, "${safeName}_${item.id.take(8)}.$ext")
        val title = if (item.type == "Episode") "${item.seriesName.orEmpty()} S${item.parentIndexNumber ?: 0}E${item.indexNumber ?: 0}" else item.name
        val request = DownloadManager.Request(Uri.parse(client.downloadUrl(s, item.id)))
            .addRequestHeader("Authorization", client.authHeader(s.token))
            .setTitle(title)
            .setDescription("Jellyfin offline")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(file))
            .setAllowedOverMetered(prefs.getBoolean("allowMetered", false))
        val id = runCatching { downloadManager.enqueue(request) }.getOrElse {
            lastError = "Could not start download: ${it.message}"
            return
        }
        items.add(
            OfflineItem(
                id = item.id, name = item.name, type = item.type, seriesId = item.seriesId, seriesName = item.seriesName,
                seasonId = item.seasonId, season = item.parentIndexNumber, episode = item.indexNumber,
                runtimeTicks = item.runtimeTicks, positionTicks = item.positionTicks, played = item.played,
                filePath = file.path, downloadId = id, status = OfflineItem.Status.DOWNLOADING,
                bytes = 0, totalBytes = item.sizeBytes, pendingSync = false,
            ),
        )
        saveItems()
        log("jellyfin: downloading $title")
        scope.launch { Covers.keep(context, this@JellyfinRepo, item.id, item.seriesId) }
    }

    var allowMetered: Boolean
        get() = prefs.getBoolean("allowMetered", false)
        set(value) = prefs.edit().putBoolean("allowMetered", value).apply()

    /** Polls DownloadManager for progress; cheap enough to call every second while the screen is open. */
    fun refreshDownloads() {
        var changed = false
        items.toList().forEachIndexed { i, item ->
            if (item.status != OfflineItem.Status.DOWNLOADING) return@forEachIndexed
            val cursor = downloadManager.query(DownloadManager.Query().setFilterById(item.downloadId)) ?: return@forEachIndexed
            cursor.use { c ->
                val updated = if (!c.moveToFirst()) {
                    item.copy(status = if (File(item.filePath).exists()) OfflineItem.Status.DONE else OfflineItem.Status.FAILED)
                } else {
                    val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    item.copy(
                        bytes = done,
                        totalBytes = if (total > 0) total else item.totalBytes,
                        status = when (status) {
                            DownloadManager.STATUS_SUCCESSFUL -> OfflineItem.Status.DONE
                            DownloadManager.STATUS_FAILED -> OfflineItem.Status.FAILED
                            else -> OfflineItem.Status.DOWNLOADING
                        },
                    )
                }
                if (updated != item) {
                    if (updated.status != item.status) log("jellyfin: ${item.label} → ${updated.status}")
                    items[i] = updated
                    changed = true
                }
            }
        }
        if (changed) saveItems()
    }

    fun delete(item: OfflineItem) {
        if (item.status == OfflineItem.Status.DOWNLOADING) runCatching { downloadManager.remove(item.downloadId) }
        File(item.filePath).delete()
        items.removeAll { it.id == item.id }
        Covers.forget(context, item.id)
        val seriesId = item.seriesId
        if (seriesId != null && items.none { it.seriesId == seriesId }) Covers.forget(context, seriesId)
        saveItems()
    }

    fun deleteAll(predicate: (OfflineItem) -> Boolean) {
        items.filter(predicate).forEach { delete(it) }
    }

    fun retry(item: OfflineItem) {
        val s = session ?: return
        delete(item)
        scope.launch {
            runCatching { client.item(s, item.id) }
                .onSuccess { download(it) }
                .onFailure { lastError = "Retry failed: ${it.message}" }
        }
    }

    // ------------------------------------------------------------- progress

    /**
     * Resume position for local playback: the server's if it's reachable and we
     * have nothing newer, otherwise the local one.
     */
    suspend fun resumePositionMs(item: OfflineItem): Long {
        val s = session
        val local = item.positionTicks / JellyfinClient.TICKS_PER_MS
        if (s == null || item.pendingSync) return local
        return runCatching { client.item(s, item.id) }.map { remote ->
            update(item.id) { it.copy(positionTicks = remote.positionTicks, played = remote.played) }
            remote.positionTicks / JellyfinClient.TICKS_PER_MS
        }.getOrDefault(local)
    }

    /** Called by the player on start, pause, periodically and on stop. */
    fun onPlayback(id: String, positionMs: Long, durationMs: Long, event: PlaybackEvent) {
        val ticks = positionMs * JellyfinClient.TICKS_PER_MS
        val finished = durationMs > 0 && positionMs >= durationMs * 0.92
        update(id) {
            it.copy(
                positionTicks = if (finished) 0 else ticks,
                played = it.played || finished,
                runtimeTicks = if (durationMs > 0) durationMs * JellyfinClient.TICKS_PER_MS else it.runtimeTicks,
                pendingSync = true,
            )
        }
        val s = session ?: return
        scope.launch {
            runCatching {
                when (event) {
                    PlaybackEvent.START -> client.reportStart(s, id, ticks)
                    PlaybackEvent.PROGRESS, PlaybackEvent.PAUSE -> client.reportProgress(s, id, ticks, event == PlaybackEvent.PAUSE)
                    PlaybackEvent.STOP -> {
                        client.reportStopped(s, id, if (finished) 0 else ticks)
                        if (finished) client.markPlayed(s, id)
                    }
                }
            }.onSuccess {
                if (event == PlaybackEvent.STOP || event == PlaybackEvent.PAUSE) update(id) { it.copy(pendingSync = false) }
            }.onFailure {
                // Offline: stays pendingSync and is sent by syncPending() later.
            }
        }
    }

    /** Sends locally recorded positions to the server (e.g. after watching offline). */
    fun syncPending() {
        val s = session ?: return
        val pending = items.filter { it.pendingSync }
        if (pending.isEmpty()) return
        scope.launch {
            pending.forEach { item ->
                runCatching {
                    client.reportStopped(s, item.id, item.positionTicks)
                    if (item.played && item.positionTicks == 0L) client.markPlayed(s, item.id)
                }.onSuccess {
                    update(item.id) { it.copy(pendingSync = false) }
                    log("jellyfin: synced position of ${item.label}")
                }
            }
        }
    }

    private fun update(id: String, change: (OfflineItem) -> OfflineItem) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        items[i] = change(items[i])
        saveItems()
    }

    // ---------------------------------------------------------- persistence

    private fun saveItems() {
        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject().put("id", it.id).put("name", it.name).put("type", it.type)
                    .put("seriesId", it.seriesId).put("seriesName", it.seriesName).put("seasonId", it.seasonId)
                    .put("season", it.season).put("episode", it.episode)
                    .put("runtimeTicks", it.runtimeTicks).put("positionTicks", it.positionTicks).put("played", it.played)
                    .put("filePath", it.filePath).put("downloadId", it.downloadId).put("status", it.status.name)
                    .put("bytes", it.bytes).put("totalBytes", it.totalBytes).put("pendingSync", it.pendingSync),
            )
        }
        prefs.edit().putString("items", array.toString()).apply()
    }

    private fun loadItems() {
        val raw = prefs.getString("items", null) ?: return
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                items.add(
                    OfflineItem(
                        id = o.getString("id"), name = o.optString("name"), type = o.optString("type"),
                        seriesId = o.optString("seriesId").takeIf { it.isNotEmpty() && it != "null" },
                        seriesName = o.optString("seriesName").takeIf { it.isNotEmpty() && it != "null" },
                        seasonId = o.optString("seasonId").takeIf { it.isNotEmpty() && it != "null" },
                        season = if (o.has("season") && !o.isNull("season")) o.optInt("season") else null,
                        episode = if (o.has("episode") && !o.isNull("episode")) o.optInt("episode") else null,
                        runtimeTicks = o.optLong("runtimeTicks"), positionTicks = o.optLong("positionTicks"),
                        played = o.optBoolean("played"), filePath = o.getString("filePath"),
                        downloadId = o.optLong("downloadId"),
                        status = runCatching { OfflineItem.Status.valueOf(o.optString("status")) }.getOrDefault(OfflineItem.Status.FAILED),
                        bytes = o.optLong("bytes"), totalBytes = o.optLong("totalBytes"), pendingSync = o.optBoolean("pendingSync"),
                    ),
                )
            }
        }
    }
}

enum class PlaybackEvent { START, PROGRESS, PAUSE, STOP }
