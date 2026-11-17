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

    /** Search engines offered in Settings; %s is replaced by the encoded query. */
    val searchEngines = listOf(
        "DuckDuckGo" to "https://duckduckgo.com/?q=%s",
        "Google" to "https://www.google.com/search?q=%s",
        "Startpage" to "https://www.startpage.com/do/search?q=%s",
        "Brave Search" to "https://search.brave.com/search?q=%s",
        "Ecosia" to "https://www.ecosia.org/search?q=%s",
        "Bing" to "https://www.bing.com/search?q=%s",
        "Qwant" to "https://www.qwant.com/?q=%s",
        "Kagi" to "https://kagi.com/search?q=%s",
    )

    /** Active template, set from the settings (read on the WebView IO thread too). */
    @Volatile
    var searchTemplate: String = searchEngines.first().second

    fun searchUrl(query: String): String {
        val template = searchTemplate.takeIf { "%s" in it } ?: searchEngines.first().second
        return template.replace("%s", java.net.URLEncoder.encode(query, "UTF-8"))
    }

    /** Address-bar logic: URL as-is, bare host gets https://, everything else is a search. */
    fun resolveInput(input: String): String? {
        val t = input.trim()
        if (t.isEmpty()) return null
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        val looksLikeHost = !t.contains(' ') &&
            (t.contains('.') || t.startsWith("localhost") || t.contains(':'))
        return if (looksLikeHost) "https://$t" else searchUrl(t)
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

    /** Events in [from, to) for the month view; set together with [calendarProvider]. */
    @Volatile
    var calendarRange: ((Long, Long) -> List<CalEvent>)? = null

    /** JSON for /calendar.json?from=&to= (month view). */
    fun calendarJson(from: Long, to: Long): String {
        val events = calendarRange?.let { runCatching { it(from, to) }.getOrNull() }.orEmpty()
        val array = org.json.JSONArray()
        events.forEach { e ->
            array.put(
                org.json.JSONObject().put("t", e.title).put("b", e.begin).put("e", e.end).put("a", e.allDay)
                    .put("c", String.format(java.util.Locale.ROOT, "#%06X", 0xFFFFFF and e.color)),
            )
        }
        return array.toString()
    }

    fun isHome(url: String?): Boolean = url != null && url.startsWith(URL)

    const val OFFLINE_URL = "https://$HOST/offline"

    /** True for the app's own local pages (allowed to call playback bridge methods). */
    fun isLocalPage(url: String?): Boolean = url != null && url.startsWith("https://$HOST/")

    /** One playable item for the glasses offline library. */
    data class OfflineEntry(
        val id: String,
        val title: String,
        val subtitle: String,
        val group: String,
        val coverId: String,
        val fallbackCoverId: String?,
        val progress: Float,
        val wide: Boolean,
        val kind: String, // "jellyfin" or "local"
    )

    /** Snapshot provider for the offline library page; called on the WebView IO thread. */
    @Volatile
    var offlineProvider: (() -> List<OfflineEntry>)? = null

    fun offlineHtml(): String {
        val entries = offlineProvider?.let { runCatching { it() }.getOrNull() }.orEmpty()
        val sections = entries.groupBy { it.group }.entries.joinToString("\n") { (group, items) ->
            val wide = items.all { it.wide }
            val cards = items.joinToString("\n") { e ->
                val cover = if (e.kind == "jellyfin") {
                    "/cover/" + esc(e.coverId) + (e.fallbackCoverId?.let { "?fb=" + esc(it) } ?: "")
                } else ""
                val img = if (cover.isNotEmpty()) "<img src=\"$cover\" alt=\"\" onerror=\"this.remove()\">" else ""
                val bar = if (e.progress > 0.01f) "<div class=\"bar\"><span style=\"width:${(e.progress * 100).toInt()}%\"></span></div>" else ""
                """<a class="card${if (wide) " wide" else ""}" href="#" data-kind="${e.kind}" data-id="${esc(e.id)}" tabindex="0">
                  <div class="art"><span>${esc(e.title.take(1).uppercase())}</span>$img$bar</div>
                  <div class="t">${esc(e.title)}</div><div class="s">${esc(e.subtitle)}</div></a>"""
            }
            "<section><h2>${esc(group)}</h2><div class=\"row\">$cards</div></section>"
        }
        val empty = if (entries.isEmpty()) "<p class=\"hint\">Nothing downloaded yet. Download movies or episodes in Jellyfin offline on the phone, or open a local video once.</p>" else ""
        return """
<!DOCTYPE html>
<html><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Offline</title>
<style>
  @font-face { font-family: 'Sora'; src: url('/fonts/sora.ttf') format('truetype'); font-weight: 100 800; }
  html, body { margin: 0; min-height: 100%; background: #04121a; color: #eef8fb; font-family: 'Sora', system-ui, sans-serif; }
  body { background: radial-gradient(1100px 600px at 15% 0%, #0f4e5e 0%, transparent 70%), linear-gradient(160deg, #06202b 0%, #04121a 45%, #071a2e 100%) fixed; }
  header { display: flex; align-items: center; gap: 20px; padding: 36px 56px 8px; }
  h1 { margin: 0; font-size: 44px; font-weight: 600; flex: 1; }
  .back { font-size: 20px; color: #eef8fb; text-decoration: none; padding: 14px 22px; border-radius: 18px;
    background: rgba(170,225,255,.08); border: 1px solid rgba(170,225,255,.18); outline: none; }
  .back:focus, .back:hover { border-color: rgba(127,231,218,.6); }
  main { padding: 8px 56px 56px; }
  h2 { font-size: 22px; font-weight: 600; color: rgba(214,236,244,.85); margin: 28px 0 14px; }
  .row { display: flex; gap: 22px; overflow-x: auto; padding: 8px 4px 16px; scrollbar-width: none; }
  .row::-webkit-scrollbar { display: none; }
  .card { flex: none; width: 190px; text-decoration: none; color: inherit; outline: none; border-radius: 22px; padding: 10px;
    transition: transform .2s, background .2s; }
  .card.wide { width: 300px; }
  .card:hover, .card:focus { transform: translateY(-4px) scale(1.03); background: rgba(170,225,255,.10); box-shadow: 0 0 0 2px rgba(127,231,218,.6); }
  .art { position: relative; width: 100%; aspect-ratio: 2 / 3; border-radius: 16px; overflow: hidden; display: flex; align-items: center;
    justify-content: center; background: linear-gradient(180deg, rgba(170,225,255,.14), rgba(170,225,255,.05)); border: 1px solid rgba(170,225,255,.14); }
  .card.wide .art { aspect-ratio: 16 / 9; }
  .art span { font-size: 54px; font-weight: 600; color: rgba(214,236,244,.5); }
  .art img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
  .bar { position: absolute; left: 10px; right: 10px; bottom: 10px; height: 6px; border-radius: 3px; background: rgba(0,0,0,.55); }
  .bar span { display: block; height: 100%; border-radius: 3px; background: #7fe7da; }
  .t { font-size: 18px; font-weight: 600; margin-top: 10px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .s { font-size: 14px; color: rgba(214,236,244,.66); margin-top: 3px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .hint { font-size: 20px; color: rgba(214,236,244,.66); max-width: 760px; }
</style>
</head><body>
<header><a class="back" href="/home" tabindex="0">‹ Home</a><h1>Offline</h1></header>
<main>
$sections
$empty
</main>
<script>
  var cards = Array.prototype.slice.call(document.querySelectorAll('.card, .back'));
  function play(el) {
    try { if (window.ARB && ARB.playOffline) ARB.playOffline(el.getAttribute('data-kind'), el.getAttribute('data-id')); } catch (e) {}
  }
  document.querySelectorAll('.card').forEach(function (c) {
    c.addEventListener('click', function (e) { e.preventDefault(); play(c); });
  });
  var first = document.querySelector('.card') || document.querySelector('.back');
  if (first) first.focus();
  document.addEventListener('keydown', function (e) {
    var i = cards.indexOf(document.activeElement);
    if (e.key === 'ArrowRight' || e.key === 'ArrowDown') i = Math.min(cards.length - 1, i + 1);
    else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp') i = Math.max(0, i - 1);
    else if (e.key === 'Enter' && document.activeElement && document.activeElement.classList.contains('card')) { e.preventDefault(); play(document.activeElement); return; }
    else return;
    e.preventDefault();
    if (cards[i]) { cards[i].focus(); cards[i].scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' }); }
  });
</script>
</body></html>
""".trimIndent()
    }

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
                val more = if (day >= 2) " more" else ""
                val head = if (day != lastDay) {
                    lastDay = day
                    val label = when (day) {
                        0 -> "Today"
                        1 -> "Tomorrow"
                        else -> java.text.SimpleDateFormat("EEEE, d MMM", java.util.Locale.getDefault()).format(java.util.Date(e.begin))
                    }
                    "<div class=\"ev-day$more\">$label</div>"
                } else ""
                val color = String.format(java.util.Locale.ROOT, "#%06X", 0xFFFFFF and e.color)
                head + "<div class=\"ev$more\"><span class=\"ev-bar\" style=\"background:" + color + "\"></span><div>" +
                    "<div class=\"ev-title\">" + esc(e.title) + "</div>" +
                    "<div class=\"ev-time\">" + esc(CalendarSource.timeLabel(e)) + "</div></div></div>"
            }
        }
        val hint = "<div class=\"ev-hint\">Click for the month view</div>"
        return "<aside id=\"agenda\" class=\"glass\" tabindex=\"0\" role=\"button\" aria-label=\"Calendar\">$items$hint</aside>"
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
        val offlineTile = if (offlineProvider != null) {
            """<a class="tile" href="/offline" tabindex="0">
              <div class="icon" style="background:#1b5e6e"><svg width="34" height="34" viewBox="0 0 24 24" fill="none" stroke="#eef8fb" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3v12"></path><path d="m7 10 5 5 5-5"></path><path d="M5 21h14"></path></svg></div>
              <div class="name">Offline</div>
            </a>"""
        } else ""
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
  #agenda { width: 330px; max-height: 46vh; overflow: hidden; border-radius: 30px; padding: 28px; box-sizing: border-box;
    cursor: pointer; outline: none; transition: max-height .6s ease, width .4s ease, border-color .3s, background .3s; }
  #agenda .more { display: none; }
  #agenda:hover, #agenda:focus { max-height: 86vh; width: 370px; border-color: rgba(127,231,218,.5); }
  #agenda:hover .more, #agenda:focus .more { display: flex; animation: fadein .4s ease; }
  #agenda:hover .ev-day.more, #agenda:focus .ev-day.more { display: block; }
  @keyframes fadein { from { opacity: 0; transform: translateY(-4px) } to { opacity: 1; transform: none } }
  .ev-hint { font-size: 13px; color: rgba(214,236,244,.45); margin-top: 6px; opacity: 0; transition: opacity .3s; }
  #agenda:hover .ev-hint, #agenda:focus .ev-hint { opacity: 1; }
  /* Month view */
  #month { position: fixed; inset: 24px 32px; border-radius: 34px; padding: 24px 28px; box-sizing: border-box; display: none;
    flex-direction: column; gap: 14px; z-index: 10; background: linear-gradient(180deg, rgba(8,36,48,.92), rgba(6,24,36,.92)); }
  #month.open { display: flex; animation: fadein .35s ease; }
  .m-head { display: flex; align-items: center; gap: 16px; }
  .m-title { flex: 1; font-size: 40px; font-weight: 600; }
  .m-btn { min-width: 64px; height: 64px; border-radius: 18px; border: 1px solid rgba(170,225,255,.2); background: rgba(170,225,255,.08);
    color: #eef8fb; font: inherit; font-size: 26px; cursor: pointer; padding: 0 20px; }
  .m-btn:hover, .m-btn:focus { border-color: rgba(127,231,218,.6); outline: none; }
  .m-grid { flex: 1; display: grid; grid-template-columns: repeat(7, minmax(0, 1fr)); grid-auto-rows: 1fr; gap: 8px; min-height: 0; }
  .m-dow { font-size: 18px; color: rgba(214,236,244,.75); text-transform: uppercase; letter-spacing: 2px; padding: 0 8px; align-self: end; }
  .m-day { border-radius: 16px; background: rgba(170,225,255,.06); border: 1px solid rgba(170,225,255,.1); padding: 8px 10px; overflow: hidden;
    display: flex; flex-direction: column; gap: 4px; min-height: 0; }
  .m-day.other { opacity: .35; }
  .m-day.today { border-color: rgba(127,231,218,.7); background: rgba(127,231,218,.10); }
  .m-num { font-size: 24px; font-weight: 600; }
  .m-ev { font-size: 17px; line-height: 1.25; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; padding-left: 8px; border-left: 4px solid; }
  .m-more { font-size: 15px; color: rgba(214,236,244,.7); }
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
$offlineTile
    </div>
    $empty
  </div>
  $agenda
</div>
<section id="month" class="glass" aria-label="Month view">
  <div class="m-head">
    <button class="m-btn" id="m-prev" aria-label="Previous month">‹</button>
    <div class="m-title" id="m-title"></div>
    <button class="m-btn" id="m-next" aria-label="Next month">›</button>
    <button class="m-btn" id="m-close" aria-label="Close">Close</button>
  </div>
  <div class="m-grid" id="m-grid"></div>
</section>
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
    else url = '__SEARCH__'.replace('%s', encodeURIComponent(t));
    location.href = url;
  });
  // ---- Month view (opened by clicking the agenda)
  var month = document.getElementById('month');
  var shown = new Date(); shown.setDate(1); shown.setHours(0, 0, 0, 0);
  function esc(t) { var d = document.createElement('div'); d.textContent = t; return d.innerHTML; }
  function renderMonth() {
    var first = new Date(shown);
    var start = new Date(first); start.setDate(1 - ((first.getDay() + 6) % 7)); // Monday-first grid
    var end = new Date(start); end.setDate(start.getDate() + 42);
    document.getElementById('m-title').textContent = first.toLocaleDateString([], { month: 'long', year: 'numeric' });
    fetch('/calendar.json?from=' + start.getTime() + '&to=' + end.getTime()).then(function (r) { return r.json(); }).catch(function () { return []; })
      .then(function (events) {
        var grid = document.getElementById('m-grid');
        var html = '';
        for (var i = 0; i < 7; i++) {
          var dow = new Date(start); dow.setDate(start.getDate() + i);
          html += '<div class="m-dow">' + dow.toLocaleDateString([], { weekday: 'short' }) + '</div>';
        }
        var today = new Date(); today.setHours(0, 0, 0, 0);
        for (var d = 0; d < 42; d++) {
          var day = new Date(start); day.setDate(start.getDate() + d);
          var next = new Date(day); next.setDate(day.getDate() + 1);
          var evs = events.filter(function (e) { return e.b < next.getTime() && e.e > day.getTime(); });
          var cls = 'm-day' + (day.getMonth() !== first.getMonth() ? ' other' : '') + (day.getTime() === today.getTime() ? ' today' : '');
          html += '<div class="' + cls + '"><div class="m-num">' + day.getDate() + '</div>';
          evs.slice(0, 2).forEach(function (e) {
            var time = e.a ? '' : new Date(e.b).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) + ' ';
            html += '<div class="m-ev" style="border-color:' + e.c + '">' + esc(time + e.t) + '</div>';
          });
          if (evs.length > 2) html += '<div class="m-more">+' + (evs.length - 2) + ' more</div>';
          html += '</div>';
        }
        grid.innerHTML = html;
      });
  }
  function openMonth() { shown = new Date(); shown.setDate(1); shown.setHours(0, 0, 0, 0); month.classList.add('open'); renderMonth(); document.getElementById('m-close').focus(); }
  function closeMonth() { month.classList.remove('open'); var a = document.getElementById('agenda'); if (a) a.focus(); }
  var agendaEl = document.getElementById('agenda');
  if (agendaEl) {
    agendaEl.addEventListener('click', openMonth);
    agendaEl.addEventListener('keydown', function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); openMonth(); } });
  }
  document.getElementById('m-prev').addEventListener('click', function () { shown.setMonth(shown.getMonth() - 1); renderMonth(); });
  document.getElementById('m-next').addEventListener('click', function () { shown.setMonth(shown.getMonth() + 1); renderMonth(); });
  document.getElementById('m-close').addEventListener('click', closeMonth);
  document.addEventListener('keydown', function (e) {
    if (!month.classList.contains('open')) return;
    if (e.key === 'Escape') { e.preventDefault(); closeMonth(); }
    else if (e.key === 'ArrowLeft' || e.key === 'PageUp') { e.preventDefault(); shown.setMonth(shown.getMonth() - 1); renderMonth(); }
    else if (e.key === 'ArrowRight' || e.key === 'PageDown') { e.preventDefault(); shown.setMonth(shown.getMonth() + 1); renderMonth(); }
  }, true);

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
""".trimIndent().replace("__SEARCH__", ServiceStore.searchTemplate.replace("'", "%27").replace("\\", ""))
    }
}
