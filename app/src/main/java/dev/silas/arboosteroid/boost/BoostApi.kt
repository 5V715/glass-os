package dev.silas.arboosteroid.boost

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * The user's own Boosteroid web session, captured from the web app's API calls in Glass OS
 * (see docs/boosteroid-native-protocol.md, section 1). Glass OS never logs in by itself.
 */
object BoostAuth {
    private const val PREFS = "boost_auth"

    @Volatile var authorization: String? = null
        private set
    @Volatile var authorizationData: String? = null
        private set
    @Volatile var capturedAt: Long = 0
        private set

    /** Raw token for the queue WebSocket (without a "Bearer " prefix). */
    val rawToken: String? get() = authorization?.removePrefix("Bearer ")?.removePrefix("bearer ")?.trim()

    val available: Boolean get() = !authorization.isNullOrBlank()

    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        authorization = p.getString("authorization", null)
        authorizationData = p.getString("authorizationData", null)
        capturedAt = p.getLong("capturedAt", 0)
    }

    /**
     * Looks at a request the web app makes. Returns true if new credentials were captured.
     * Only requests to cloud.boosteroid.com/api/ are considered.
     */
    fun capture(context: Context, url: String, headers: Map<String, String>): Boolean {
        val uri = android.net.Uri.parse(url)
        if (uri.scheme != "https") return false
        if (uri.host != "cloud.boosteroid.com" || uri.path?.startsWith("/api/") != true) return false
        val auth = headers.entries.firstOrNull { it.key.equals("Authorization", true) }?.value?.trim()
        if (auth.isNullOrBlank() || auth.length < 20) return false
        val data = headers.entries.firstOrNull { it.key.equals("Authorization-Data", true) }?.value?.trim()
        if (auth == authorization && (data == null || data == authorizationData)) return false
        authorization = auth
        if (data != null) authorizationData = data
        capturedAt = System.currentTimeMillis()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("authorization", auth)
            .putString("authorizationData", authorizationData)
            .putLong("capturedAt", capturedAt)
            .apply()
        return true
    }

    fun clear(context: Context) {
        authorization = null
        authorizationData = null
        capturedAt = 0
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

class BoostHttpException(val code: Int, val body: String) : Exception("HTTP $code: ${body.take(200)}")

data class BoostGame(val id: Int, val name: String, val icon: String?, val banner: String?, val maintenance: Boolean)

data class BoostGateway(val address: String, val priority: Boolean)

data class BoostStart(val sessionId: String, val status: String?, val gateways: List<BoostGateway>)

data class BoostDetails(val gateway: String?, val queryString: String, val vmTimeSeconds: Int)

/** REST calls of cloud.boosteroid.com used by the native client. Blocking; call off the main thread. */
class BoostApi(private val log: (String) -> Unit) {
    companion object {
        const val BASE = "https://cloud.boosteroid.com"
        val USER_AGENT = "BoosteroidAndroidClient v.1.7.9; Android ${Build.VERSION.RELEASE}; ${Build.MODEL}"
    }

    private fun request(method: String, path: String, query: Map<String, String> = emptyMap(), body: JSONObject? = null): String {
        val q = if (query.isEmpty()) "" else query.entries.joinToString("&", "?") {
            URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
        val conn = URL(BASE + path + q).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag())
            conn.setRequestProperty("Cookie", "boosteroid_entrypoint_source=1;boosteroid_entrypoint_page=1")
            conn.setRequestProperty("Device-Name", "${Build.DEVICE} ${Build.MODEL} ${Build.VERSION.SDK_INT}")
            BoostAuth.authorization?.let { conn.setRequestProperty("Authorization", it) }
            BoostAuth.authorizationData?.let { conn.setRequestProperty("Authorization-Data", it) }
            if (body != null || method == "POST") {
                conn.doOutput = true
                conn.outputStream.use { it.write((body?.toString() ?: "").toByteArray()) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            log("api: $method $path → $code")
            if (code !in 200..299) throw BoostHttpException(code, text)
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun data(text: String): Any? = if (text.isBlank()) null else JSONObject(text).opt("data")

    fun userId(): Int = (data(request("GET", "/api/v1/user")) as JSONObject).getInt("id")

    fun installedGames(page: Int = 1): List<BoostGame> {
        val arr = data(request("GET", "/api/v1/boostore/applications/installed", mapOf("page" to page.toString()))) as? JSONArray
            ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            BoostGame(
                id = o.getInt("id"),
                name = o.optString("name"),
                icon = o.optString("icon").takeIf { it.isNotBlank() && it != "null" },
                banner = o.optString("bannerImage").takeIf { it.isNotBlank() && it != "null" },
                maintenance = o.optBoolean("maintenance"),
            )
        }
    }

    /** 1 = may play now (other values: subscription/limit issues). */
    fun possibility(appId: Int): Int =
        (data(request("GET", "/api/v1/streaming/user/possibility", mapOf("appId" to appId.toString()))) as? JSONObject)
            ?.optInt("possibility", -1) ?: -1

    fun enqueue(appId: Int) {
        request("POST", "/api/v2/streaming/session/enqueue", body = JSONObject().put("appId", appId))
    }

    fun dequeue() {
        request("POST", "/api/v2/streaming/session/dequeue")
    }

    fun start(sessionToken: String): BoostStart {
        val d = data(request("POST", "/api/v2/streaming/session/start", body = JSONObject().put("sessionToken", sessionToken))) as JSONObject
        return BoostStart(d.getString("sessionId"), d.optString("status"), gateways(d.optJSONArray("gateways")))
    }

    fun details(sessionId: String): BoostDetails {
        val d = data(request("POST", "/api/v1/streaming/session/details", mapOf("session" to sessionId))) as JSONObject
        return BoostDetails(
            gateway = d.optString("gw").takeIf { it.isNotBlank() && it != "null" },
            queryString = d.getString("queryString"),
            vmTimeSeconds = d.optInt("vmTimeSeconds"),
        )
    }

    fun gateways(): List<BoostGateway> = gateways(data(request("GET", "/api/v1/streaming/gateways")) as? JSONArray)

    private fun gateways(arr: JSONArray?): List<BoostGateway> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            BoostGateway(o.getString("address"), o.optBoolean("priority"))
        }
    }
}
