package dev.silas.arboosteroid

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** How the glasses WebView identifies itself for a service. */
enum class UaMode(val label: String, val hint: String) {
    DEFAULT("Auto", "Uses the global desktop/mobile setting."),
    DESKTOP("Desktop", "Desktop Chrome on Linux: full web apps instead of \"get the app\" pages."),
    MOBILE("Mobile", "Plain mobile Chrome without the WebView marker."),
    TV("TV", "Smart-TV identity: YouTube shows its TV interface with code sign-in (youtube.com/activate)."),
}

data class Service(val id: String, val name: String, val url: String, val userAgent: UaMode = UaMode.DEFAULT)

object ServiceStore {
    private const val KEY = "services"

    val defaults = listOf(Service("boosteroid", "Boosteroid", DEFAULT_URL))

    /** Templates offered in the "Add service" dialog. */
    val presets = listOf(
        Service("p-boosteroid", "Boosteroid", DEFAULT_URL),
        Service("p-jellyfin", "Jellyfin", "https://"),
        Service("p-youtube-tv", "YouTube TV", "https://www.youtube.com/tv", UaMode.TV),
        Service("p-youtube", "YouTube", "https://www.youtube.com/"),
        Service("p-netflix", "Netflix", "https://www.netflix.com/", UaMode.DESKTOP),
        Service("p-prime", "Prime Video", "https://www.primevideo.com/", UaMode.DESKTOP),
        Service("p-disney", "Disney+", "https://www.disneyplus.com/", UaMode.DESKTOP),
        Service("p-hbo", "HBO Max", "https://play.hbomax.com/", UaMode.DESKTOP),
        Service("p-appletv", "Apple TV", "https://tv.apple.com/", UaMode.DESKTOP),
        Service("p-paramount", "Paramount+", "https://www.paramountplus.com/", UaMode.DESKTOP),
        Service("p-crunchyroll", "Crunchyroll", "https://www.crunchyroll.com/", UaMode.DESKTOP),
        Service("p-twitch", "Twitch", "https://www.twitch.tv/", UaMode.DESKTOP),
        Service("p-joyn", "Joyn", "https://www.joyn.de/", UaMode.DESKTOP),
        Service("p-rtl", "RTL+", "https://plus.rtl.de/", UaMode.DESKTOP),
        Service("p-wow", "WOW", "https://www.wowtv.de/", UaMode.DESKTOP),
        Service("p-ard", "ARD Mediathek", "https://www.ardmediathek.de/"),
        Service("p-zdf", "ZDF", "https://www.zdf.de/"),
    )

    fun load(context: Context): List<Service> {
        val raw = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString(KEY, null)
            ?: return defaults
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Service(
                    o.getString("id"), o.getString("name"), o.getString("url"),
                    runCatching { UaMode.valueOf(o.optString("ua")) }.getOrDefault(UaMode.DEFAULT),
                )
            }
        }.getOrDefault(defaults)
    }

    fun save(context: Context, services: List<Service>) {
        val array = JSONArray()
        services.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("ua", it.userAgent.name)) }
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }

    fun newId(): String = UUID.randomUUID().toString()

    const val SEARCH_URL = "https://duckduckgo.com/?q="

    /** Address-bar logic: URL as-is, bare host gets https://, everything else is a search. */
    fun resolveInput(input: String): String? {
        val t = input.trim()
        if (t.isEmpty()) return null
        if (t.startsWith("https://")) return t
        if (t.startsWith("http://")) return "https://" + t.removePrefix("http://")
        val looksLikeHost = !t.contains(' ') &&
            (t.contains('.') || t.startsWith("localhost") || t.contains(':'))
        return if (looksLikeHost) "https://$t" else SEARCH_URL + java.net.URLEncoder.encode(t, "UTF-8")
    }

    /** Adds https:// when the user typed a bare host like "jellyfin.example.com:8096". */
    fun normalizeUrl(input: String): String {
        val trimmed = input.trim()
        // HTTPS only: plain http:// addresses are upgraded.
        return when {
            trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("http://") -> "https://" + trimmed.removePrefix("http://")
            else -> "https://$trimmed"
        }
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

    /** Set when the calendar is enabled; called on the WebView IO thread. */
    @Volatile
    var calendarProvider: (() -> List<CalEvent>)? = null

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
        val events = calendarProvider?.let { runCatching { it() }.getOrNull() }
        val agenda = if (events == null) "" else {
            val startOfToday = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis
            val items = if (events.isEmpty()) {
                "<div class=\"ev-empty\">Nothing planned today or tomorrow</div>"
            } else {
                var lastDay = -1
                events.joinToString("") { e ->
                    val day = CalendarSource.dayIndex(e.begin, startOfToday)
                    val head = if (day != lastDay) {
                        lastDay = day
                        "<div class=\"ev-day\">" + (if (day == 0) "Today" else if (day == 1) "Tomorrow" else "Later") + "</div>"
                    } else ""
                    val color = String.format("#%06X", 0xFFFFFF and e.color)
                    head + "<div class=\"ev\"><span class=\"ev-dot\" style=\"background:" + color + "\"></span>" +
                        "<div><div class=\"ev-title\">" + esc(e.title) + "</div>" +
                        "<div class=\"ev-time\">" + esc(CalendarSource.timeLabel(e)) + "</div></div></div>"
                }
            }
            "<aside id=\"agenda\">$items</aside>"
        }
        return """
<!DOCTYPE html>
<html><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Home</title>
<style>
  html, body { margin: 0; height: 100%; background: #000; color: #f2f2f2;
    font-family: system-ui, sans-serif; }
  body { display: flex; align-items: center; justify-content: center; gap: 72px; }
  #main { display: flex; flex-direction: column; align-items: center; }
  #agenda { width: 360px; max-height: 80vh; overflow: hidden; background: #111; border-radius: 24px; padding: 24px 28px; }
  .ev-day { font-size: 14px; color: #8a8a8a; text-transform: uppercase; letter-spacing: 1px; margin: 14px 0 8px; }
  .ev-day:first-child { margin-top: 0; }
  .ev { display: flex; gap: 14px; align-items: flex-start; margin-bottom: 14px; }
  .ev-dot { width: 10px; height: 10px; border-radius: 5px; margin-top: 8px; flex: none; }
  .ev-title { font-size: 20px; font-weight: 600; }
  .ev-time { font-size: 15px; color: #9a9a9a; margin-top: 2px; }
  .ev-empty { font-size: 18px; color: #8a8a8a; }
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
  #search { margin-bottom: 40px; }
  #q { width: 560px; font-size: 22px; padding: 14px 22px; border-radius: 999px; border: none;
    background: #1c1c1c; color: #f2f2f2; outline: none; }
  #q:focus { box-shadow: 0 0 0 3px #4f7cff; }
</style>
</head><body>
<div id="main">
<div id="clock"></div><div id="date"></div>
<form id="search"><input id="q" type="text" placeholder="Search or enter address" autocomplete="off"></form>
<div class="grid">
$tiles
</div>
$empty
</div>
$agenda
<script>
  function tick() {
    var d = new Date();
    document.getElementById('clock').textContent =
      d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
    document.getElementById('date').textContent =
      d.toLocaleDateString([], { weekday: 'long', day: 'numeric', month: 'long' });
  }
  tick(); setInterval(tick, 10000);
  document.getElementById('search').addEventListener('submit', function (e) {
    e.preventDefault();
    var t = document.getElementById('q').value.trim();
    if (!t) return;
    var url;
    if (/^https:\/\//.test(t)) url = t;
    else if (/^http:\/\//.test(t)) url = 'https://' + t.substring(7);
    else if (t.indexOf(' ') < 0 && (t.indexOf('.') >= 0 || t.indexOf(':') >= 0 || t.indexOf('localhost') === 0)) url = 'https://' + t;
    else url = '__SEARCH__' + encodeURIComponent(t);
    location.href = url;
  });
  // Arrow-key navigation between tiles (phone key row / physical keyboard).
  var tiles = Array.prototype.slice.call(document.querySelectorAll('.tile'));
  if (tiles.length) tiles[0].focus();
  document.addEventListener('keydown', function (e) {
    if (document.activeElement && document.activeElement.id === 'q') return;
    var i = tiles.indexOf(document.activeElement);
    if (e.key === 'ArrowRight' || e.key === 'ArrowDown') i = Math.min(tiles.length - 1, i + 1);
    else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp') i = Math.max(0, i - 1);
    else return;
    e.preventDefault();
    if (tiles[i]) tiles[i].focus();
  });
</script>
</body></html>
""".trimIndent().replace("__SEARCH__", ServiceStore.SEARCH_URL)
    }
}
