package dev.silas.arboosteroid.jellyfin

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class JfSession(val server: String, val userId: String, val token: String, val userName: String)

data class JfLibrary(val id: String, val name: String, val collectionType: String?)

data class JfItem(
    val id: String,
    val name: String,
    val type: String, // Movie, Series, Season, Episode
    val seriesId: String?,
    val seriesName: String?,
    val seasonId: String?,
    val indexNumber: Int?,
    val parentIndexNumber: Int?,
    val year: Int?,
    val runtimeTicks: Long,
    val positionTicks: Long,
    val played: Boolean,
    val container: String?,
    val sizeBytes: Long,
)

class JellyfinException(message: String, val status: Int = 0) : IOException(message)

/** Minimal Jellyfin REST client (10.8+). */
class JellyfinClient(private val deviceId: String) {

    fun authHeader(token: String?): String {
        val base = "MediaBrowser Client=\"AR Boosteroid\", Device=\"${Build.MODEL.replace("\"", "")}\", " +
            "DeviceId=\"$deviceId\", Version=\"0.1.0\""
        return if (token != null) "$base, Token=\"$token\"" else base
    }

    suspend fun login(server: String, user: String, password: String): JfSession {
        val base = server.trim().trimEnd('/')
        val body = JSONObject().put("Username", user).put("Pw", password)
        val json = JSONObject(request(base, "POST", "/Users/AuthenticateByName", null, body.toString()))
        val u = json.getJSONObject("User")
        return JfSession(base, u.getString("Id"), json.getString("AccessToken"), u.optString("Name", user))
    }

    suspend fun libraries(s: JfSession): List<JfLibrary> {
        val raw = try {
            get(s, "/UserViews?userId=${s.userId}")
        } catch (e: JellyfinException) {
            if (e.status != 404) throw e
            get(s, "/Users/${s.userId}/Views")
        }
        val items = JSONObject(raw).getJSONArray("Items")
        return (0 until items.length()).map { items.getJSONObject(it) }
            .map { JfLibrary(it.getString("Id"), it.optString("Name"), it.optStringOrNull("CollectionType")) }
            .filter { it.collectionType == null || it.collectionType in setOf("movies", "tvshows", "homevideos", "mixed") }
    }

    suspend fun libraryItems(s: JfSession, libraryId: String): List<JfItem> =
        parseItems(
            get(
                s,
                "/Items?userId=${s.userId}&parentId=$libraryId&recursive=true&includeItemTypes=Movie,Series" +
                    "&sortBy=SortName&sortOrder=Ascending&fields=$FIELDS&limit=2000",
            ),
        )

    suspend fun seasons(s: JfSession, seriesId: String): List<JfItem> =
        parseItems(get(s, "/Shows/$seriesId/Seasons?userId=${s.userId}&fields=$FIELDS"))

    suspend fun episodes(s: JfSession, seriesId: String, seasonId: String): List<JfItem> =
        parseItems(get(s, "/Shows/$seriesId/Episodes?userId=${s.userId}&seasonId=$seasonId&fields=$FIELDS"))

    suspend fun item(s: JfSession, id: String): JfItem {
        val raw = try {
            get(s, "/Items/$id?userId=${s.userId}&fields=$FIELDS")
        } catch (e: JellyfinException) {
            if (e.status != 404 && e.status != 405) throw e
            get(s, "/Users/${s.userId}/Items/$id?fields=$FIELDS")
        }
        return parseItem(JSONObject(raw))
    }

    fun downloadUrl(s: JfSession, id: String) = "${s.server}/Items/$id/Download"

    fun imageUrl(s: JfSession, id: String, maxHeight: Int = 300) =
        "${s.server}/Items/$id/Images/Primary?maxHeight=$maxHeight&quality=85"

    /** Stores the resume position on the server (what the Jellyfin apps use to "continue watching"). */
    suspend fun reportStopped(s: JfSession, id: String, positionTicks: Long) {
        val body = JSONObject().put("ItemId", id).put("PositionTicks", positionTicks).put("PlayMethod", "DirectPlay")
        request(s.server, "POST", "/Sessions/Playing/Stopped", s.token, body.toString())
    }

    suspend fun reportProgress(s: JfSession, id: String, positionTicks: Long, paused: Boolean) {
        val body = JSONObject().put("ItemId", id).put("PositionTicks", positionTicks)
            .put("IsPaused", paused).put("PlayMethod", "DirectPlay").put("CanSeek", true)
        request(s.server, "POST", "/Sessions/Playing/Progress", s.token, body.toString())
    }

    suspend fun reportStart(s: JfSession, id: String, positionTicks: Long) {
        val body = JSONObject().put("ItemId", id).put("PositionTicks", positionTicks).put("PlayMethod", "DirectPlay").put("CanSeek", true)
        request(s.server, "POST", "/Sessions/Playing", s.token, body.toString())
    }

    suspend fun markPlayed(s: JfSession, id: String) {
        try {
            request(s.server, "POST", "/UserPlayedItems/$id?userId=${s.userId}", s.token, null)
        } catch (e: JellyfinException) {
            if (e.status != 404) throw e
            request(s.server, "POST", "/Users/${s.userId}/PlayedItems/$id", s.token, null)
        }
    }

    // ------------------------------------------------------------- plumbing

    private suspend fun get(s: JfSession, path: String) = request(s.server, "GET", path, s.token, null)

    private suspend fun request(server: String, method: String, path: String, token: String?, body: String?): String =
        withContext(Dispatchers.IO) {
            val conn = URL(server + path).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = method
                conn.connectTimeout = 8_000
                conn.readTimeout = 20_000
                conn.setRequestProperty("Authorization", authHeader(token))
                conn.setRequestProperty("Accept", "application/json")
                if (body != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.outputStream.use { it.write(body.toByteArray()) }
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val msg = when (code) {
                        401 -> "Not authorized – check username/password or sign in again"
                        403 -> "Forbidden – the user may not be allowed to download"
                        404 -> "Not found"
                        else -> "Server answered $code"
                    }
                    throw JellyfinException(msg, code)
                }
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }

    private fun parseItems(raw: String): List<JfItem> {
        val items: JSONArray = JSONObject(raw).getJSONArray("Items")
        return (0 until items.length()).map { parseItem(items.getJSONObject(it)) }
    }

    private fun parseItem(o: JSONObject): JfItem {
        val userData = o.optJSONObject("UserData")
        val source = o.optJSONArray("MediaSources")?.optJSONObject(0)
        return JfItem(
            id = o.getString("Id"),
            name = o.optString("Name"),
            type = o.optString("Type"),
            seriesId = o.optStringOrNull("SeriesId"),
            seriesName = o.optStringOrNull("SeriesName"),
            seasonId = o.optStringOrNull("SeasonId"),
            indexNumber = o.optIntOrNull("IndexNumber"),
            parentIndexNumber = o.optIntOrNull("ParentIndexNumber"),
            year = o.optIntOrNull("ProductionYear"),
            runtimeTicks = o.optLong("RunTimeTicks"),
            positionTicks = userData?.optLong("PlaybackPositionTicks") ?: 0,
            played = userData?.optBoolean("Played") ?: false,
            container = source?.optStringOrNull("Container") ?: o.optStringOrNull("Container"),
            sizeBytes = source?.optLong("Size") ?: 0,
        )
    }

    companion object {
        private const val FIELDS = "MediaSources,ProductionYear,UserData"
        const val TICKS_PER_MS = 10_000L

        fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")
    }
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null
