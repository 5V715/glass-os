package dev.silas.arboosteroid

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Service(val id: String, val name: String, val url: String)

object ServiceStore {
    private const val KEY = "services"

    val defaults = listOf(Service("boosteroid", "Boosteroid", DEFAULT_URL))

    fun load(context: Context): List<Service> {
        val raw = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString(KEY, null)
            ?: return defaults
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Service(o.getString("id"), o.getString("name"), o.getString("url"))
            }
        }.getOrDefault(defaults)
    }

    fun save(context: Context, services: List<Service>) {
        val array = JSONArray()
        services.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)) }
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }

    fun newId(): String = UUID.randomUUID().toString()

    /** Adds https:// when the user typed a bare host like "jellyfin.example.com:8096". */
    fun normalizeUrl(input: String): String {
        val trimmed = input.trim()
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
    }
}

/**
 * Launcher page shown on the glasses. Served from a fake https URL via
 * shouldInterceptRequest so it behaves like a normal page in the history
 * (Back from a service returns here).
 */
object HomePage {
    const val HOST = "appassets.androidplatform.net"
    const val URL = "https://$HOST/home"

    /** Snapshot read from the WebView's IO thread. */
    @Volatile
    var services: List<Service> = emptyList()

    fun isHome(url: String?): Boolean = url != null && url.startsWith(URL)

    private fun esc(s: String) = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    private val palette = listOf("#4f7cff", "#e0556b", "#2fb38a", "#e8a33d", "#9b6bf2", "#2fa7c9")

    fun html(): String {
        val tiles = services.joinToString("\n") { s ->
            val host = android.net.Uri.parse(s.url).host.orEmpty()
            val color = palette[Math.floorMod(s.name.hashCode(), palette.size)]
            val letter = esc(s.name.trim().take(1).uppercase().ifEmpty { "?" })
            """
            <a class="tile" href="${esc(s.url)}" tabindex="0">
              <div class="icon" style="background:$color">
                <span>$letter</span>
                <img src="https://${esc(host)}/favicon.ico" alt="" onerror="this.remove()">
              </div>
              <div class="name">${esc(s.name)}</div>
              <div class="host">${esc(host)}</div>
            </a>
            """.trimIndent()
        }
        val empty = if (services.isEmpty()) "<p class=\"hint\">No services yet – add one on the phone.</p>" else ""
        return """
<!DOCTYPE html>
<html><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Home</title>
<style>
  html, body { margin: 0; height: 100%; background: #000; color: #f2f2f2;
    font-family: system-ui, sans-serif; }
  body { display: flex; flex-direction: column; align-items: center; justify-content: center; }
  #clock { font-size: 64px; font-weight: 300; letter-spacing: 2px; margin-bottom: 8px; }
  #date { font-size: 20px; color: #9a9a9a; margin-bottom: 48px; }
  .grid { display: flex; flex-wrap: wrap; gap: 32px; justify-content: center; max-width: 1100px; }
  .tile { width: 200px; padding: 24px 12px; border-radius: 24px; background: #151515;
    text-decoration: none; color: inherit; display: flex; flex-direction: column; align-items: center;
    outline: none; transition: transform .12s, background .12s; }
  .tile:hover, .tile:focus { background: #262626; transform: scale(1.06); box-shadow: 0 0 0 3px #4f7cff; }
  .icon { width: 96px; height: 96px; border-radius: 22px; display: flex; align-items: center;
    justify-content: center; position: relative; overflow: hidden; margin-bottom: 16px; }
  .icon span { font-size: 48px; font-weight: 600; color: #fff; }
  .icon img { position: absolute; inset: 18px; width: 60px; height: 60px; object-fit: contain; }
  .name { font-size: 22px; font-weight: 600; }
  .host { font-size: 14px; color: #8a8a8a; margin-top: 4px; max-width: 180px;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .hint { color: #8a8a8a; font-size: 20px; }
</style>
</head><body>
<div id="clock"></div><div id="date"></div>
<div class="grid">
$tiles
</div>
$empty
<script>
  function tick() {
    var d = new Date();
    document.getElementById('clock').textContent =
      d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
    document.getElementById('date').textContent =
      d.toLocaleDateString([], { weekday: 'long', day: 'numeric', month: 'long' });
  }
  tick(); setInterval(tick, 10000);
  // Arrow-key navigation between tiles (phone key row / physical keyboard).
  var tiles = Array.prototype.slice.call(document.querySelectorAll('.tile'));
  if (tiles.length) tiles[0].focus();
  document.addEventListener('keydown', function (e) {
    var i = tiles.indexOf(document.activeElement);
    if (e.key === 'ArrowRight' || e.key === 'ArrowDown') i = Math.min(tiles.length - 1, i + 1);
    else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp') i = Math.max(0, i - 1);
    else return;
    e.preventDefault();
    if (tiles[i]) tiles[i].focus();
  });
</script>
</body></html>
""".trimIndent()
    }
}
