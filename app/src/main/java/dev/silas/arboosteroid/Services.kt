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
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        val looksLikeHost = !t.contains(' ') &&
            (t.contains('.') || t.startsWith("localhost") || t.contains(':'))
        return if (looksLikeHost) "https://$t" else SEARCH_URL + java.net.URLEncoder.encode(t, "UTF-8")
    }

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

    /** Set when the calendar is enabled; called on the WebView IO thread. */
    @Volatile
    var calendarProvider: (() -> List<CalEvent>)? = null

    fun isHome(url: String?): Boolean = url != null && url.startsWith(URL)

    private fun esc(s: String) = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    private val letterColors = listOf("#2FA7C9", "#3D7BD9", "#2FB38A", "#6B6FD6", "#1F8FA0", "#4AA8E8")

    private fun agendaHtml(): String {
        val events = calendarProvider?.let { runCatching { it() }.getOrNull() } ?: return ""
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
                val color = String.format(java.util.Locale.ROOT, "#%06X", 0xFFFFFF and e.color)
                head + "<div class=\"ev\"><span class=\"ev-bar\" style=\"background:" + color + "\"></span><div>" +
                    "<div class=\"ev-title\">" + esc(e.title) + "</div>" +
                    "<div class=\"ev-time\">" + esc(CalendarSource.timeLabel(e)) + "</div></div></div>"
            }
        }
        return "<aside id=\"agenda\" class=\"glass\">$items</aside>"
    }

    fun html(): String {
        val tiles = services.joinToString("\n") { s ->
            val host = android.net.Uri.parse(s.url).host.orEmpty()
            val color = letterColors[Math.floorMod(s.name.hashCode(), letterColors.size)]
            val letter = esc(s.name.trim().take(1).uppercase().ifEmpty { "?" })
            """<a class="tile" href="${esc(s.url)}" tabindex="0">
              <div class="icon" style="background:$color"><span>$letter</span>
                <img src="/favicon/${esc(host)}" alt="" onload="this.parentNode.classList.add('has-img')" onerror="this.remove()">
              </div>
              <div class="name">${esc(s.name)}</div>
            </a>"""
        }
        val empty = if (services.isEmpty()) "<p class=\"hint\">No services yet – add one on the phone.</p>" else ""
        val agenda = agendaHtml()
        return """
<!DOCTYPE html>
<html><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Home</title>
<style>
  @font-face { font-family: 'Sora'; src: url('/fonts/sora.ttf') format('truetype'); font-weight: 100 800; }
  html, body { margin: 0; height: 100%; overflow: hidden; background: #04121a; color: #eef8fb;
    font-family: 'Sora', system-ui, sans-serif; }
  /* Slowly drifting light pools behind the glass (60-80 s, alternating). */
  .bg { position: fixed; inset: 0; overflow: hidden; pointer-events: none;
    background: linear-gradient(160deg, #06202b 0%, #04121a 45%, #071a2e 100%); }
  .pool { position: absolute; border-radius: 50%; will-change: transform, opacity; }
  /* Display glasses show dark tones as see-through, so the pools need real brightness to be visible. */
  .bg { animation: hue 45s ease-in-out infinite alternate; }
  .p1 { left: -15%; top: -45%; width: 85%; height: 105%; background: radial-gradient(closest-side, rgba(36,170,190,.75), transparent); animation: d1 28s ease-in-out infinite alternate; }
  .p2 { left: 44%; top: 36%; width: 78%; height: 97%; background: radial-gradient(closest-side, rgba(60,110,220,.65), transparent); animation: d2 36s ease-in-out infinite alternate; }
  .p3 { left: -9%; top: 53%; width: 62%; height: 78%; background: radial-gradient(closest-side, rgba(30,170,135,.6), transparent); animation: d3 32s ease-in-out infinite alternate; }
  @keyframes d1 { from { transform: translate(0,0) scale(1); opacity: .7 } to { transform: translate(22%,14%) scale(1.3); opacity: 1 } }
  @keyframes d2 { from { transform: translate(0,0) scale(1.2); opacity: 1 } to { transform: translate(-24%,-12%) scale(.9); opacity: .6 } }
  @keyframes d3 { from { transform: translate(0,0) scale(.9); opacity: .5 } to { transform: translate(20%,-18%) scale(1.25); opacity: 1 } }
  @keyframes hue { from { filter: hue-rotate(-12deg) } to { filter: hue-rotate(18deg) } }
  @media (prefers-reduced-motion: reduce) { .pool, .bg { animation-duration: 120s; } }

  .glass { background: linear-gradient(180deg, rgba(170,225,255,.11), rgba(170,225,255,.05));
    border: 1px solid rgba(170,225,255,.16); box-shadow: inset 0 1px 0 rgba(170,225,255,.12), 0 20px 50px rgba(0,0,0,.35);
    backdrop-filter: blur(30px) saturate(140%); -webkit-backdrop-filter: blur(30px) saturate(140%); }
  .layout { position: relative; height: 100%; display: flex; align-items: center; justify-content: center; gap: 64px; padding: 48px; box-sizing: border-box; }
  #main { display: flex; flex-direction: column; align-items: center; gap: 36px; }
  .time { display: flex; flex-direction: column; align-items: center; gap: 6px; }
  #clock { font-size: 128px; font-weight: 200; line-height: 1; letter-spacing: -3px; }
  #date { font-size: 20px; color: rgba(214,236,244,.66); font-weight: 300; }
  #search { display: flex; align-items: center; gap: 14px; width: 620px; height: 64px; border-radius: 22px; padding: 0 24px; box-sizing: border-box; }
  #search svg { flex: none; }
  #q { flex: 1; background: none; border: none; outline: none; color: #eef8fb; font: inherit; font-size: 20px; }
  #q::placeholder { color: rgba(214,236,244,.5); }
  #search:focus-within { border-color: rgba(127,231,218,.6); }
  .grid { display: flex; flex-wrap: wrap; gap: 22px; justify-content: center; max-width: 900px; }
  .tile { width: 150px; height: 150px; box-sizing: border-box; border-radius: 28px; display: flex; flex-direction: column;
    align-items: center; justify-content: center; gap: 14px; text-decoration: none; color: inherit; outline: none;
    background: linear-gradient(180deg, rgba(170,225,255,.10), rgba(170,225,255,.04)); border: 1px solid rgba(170,225,255,.14);
    backdrop-filter: blur(26px); -webkit-backdrop-filter: blur(26px); transition: transform .2s, background .2s, border-color .2s; }
  .tile:hover, .tile:focus { transform: translateY(-4px) scale(1.04); background: rgba(170,225,255,.16); border-color: rgba(127,231,218,.55); }
  .icon { width: 64px; height: 64px; border-radius: 18px; position: relative; overflow: hidden; display: flex; align-items: center;
    justify-content: center; box-shadow: 0 6px 18px rgba(0,0,0,.35); }
  .icon span { font-size: 28px; font-weight: 700; color: #fff; }
  .icon img { position: absolute; inset: 10px; width: 44px; height: 44px; object-fit: contain; }
  .icon.has-img { background: #fff !important; }
  .icon.has-img span { visibility: hidden; }
  .name { font-size: 16px; font-weight: 600; max-width: 132px; text-align: center; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .hint { color: rgba(214,236,244,.6); font-size: 18px; }
  #agenda { width: 330px; max-height: 78vh; overflow: hidden; border-radius: 30px; padding: 28px; box-sizing: border-box; }
  .ev-day { font-size: 13px; color: rgba(214,236,244,.66); text-transform: uppercase; letter-spacing: 2px; margin: 18px 0 10px; }
  .ev-day:first-child { margin-top: 0; }
  .ev { display: flex; gap: 14px; margin-bottom: 16px; }
  .ev-bar { width: 4px; border-radius: 2px; flex: none; }
  .ev-title { font-size: 18px; font-weight: 600; }
  .ev-time { font-size: 14px; color: rgba(214,236,244,.66); margin-top: 3px; }
  .ev-empty { font-size: 17px; color: rgba(214,236,244,.6); }
</style>
</head><body>
<div class="bg"><div class="pool p1"></div><div class="pool p2"></div><div class="pool p3"></div></div>
<div class="layout">
  <div id="main">
    <div class="time"><div id="clock"></div><div id="date"></div></div>
    <form id="search" class="glass">
      <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="rgba(214,236,244,.66)" stroke-width="2" stroke-linecap="round"><circle cx="11" cy="11" r="7"></circle><path d="m20 20-3.5-3.5"></path></svg>
      <input id="q" type="text" placeholder="Search or enter address" autocomplete="off">
    </form>
    <div class="grid">
$tiles
    </div>
    $empty
  </div>
  $agenda
</div>
<script>
  function tick() {
    var d = new Date();
    document.getElementById('clock').textContent = d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
    document.getElementById('date').textContent = d.toLocaleDateString([], { weekday: 'long', day: 'numeric', month: 'long' });
  }
  tick(); setInterval(tick, 10000);
  try {
    if (window.ARB) ARB.log('home: reduced motion=' + matchMedia('(prefers-reduced-motion: reduce)').matches +
      ', animations=' + document.getAnimations().length);
  } catch (e) {}
  document.getElementById('search').addEventListener('submit', function (e) {
    e.preventDefault();
    var t = document.getElementById('q').value.trim();
    if (!t) return;
    var url;
    if (/^https?:\/\//.test(t)) url = t;
    else if (t.indexOf(' ') < 0 && (t.indexOf('.') >= 0 || t.indexOf(':') >= 0 || t.indexOf('localhost') === 0)) url = 'https://' + t;
    else url = '__SEARCH__' + encodeURIComponent(t);
    location.href = url;
  });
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
