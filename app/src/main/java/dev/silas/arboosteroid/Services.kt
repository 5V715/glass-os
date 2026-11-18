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

    /** Jellyfin catalog/downloads on the glasses (null until the activity sets it up). */
    @Volatile
    var library: dev.silas.arboosteroid.jellyfin.GlassesLibrary? = null

    /** True when a Jellyfin account is signed in (shows the Library tile). */
    @Volatile
    var libraryAvailable: () -> Boolean = { false }

    /** Snapshot provider for the offline library page; called on the WebView IO thread. */
    @Volatile
    var offlineProvider: (() -> List<OfflineEntry>)? = null

    fun offlineHtml(): String {
        val entries = offlineProvider?.let { runCatching { it() }.getOrNull() }.orEmpty()
        val sections = entries.groupBy { it.group }.entries.joinToString("\n") { (group, items) ->
            val wide = items.all { it.wide }
            val kind = items.first().kind
            val ids = items.filter { it.kind == kind }.joinToString("|") { it.id }
            val cards = items.joinToString("\n") { e ->
                val cover = if (e.kind == "jellyfin") {
                    "/cover/" + esc(e.coverId) + (e.fallbackCoverId?.let { "?fb=" + esc(it) } ?: "")
                } else ""
                val img = if (cover.isNotEmpty()) "<img src=\"$cover\" alt=\"\" onerror=\"this.remove()\">" else ""
                val bar = if (e.progress > 0.01f) "<div class=\"bar\"><span style=\"width:${(e.progress * 100).toInt()}%\"></span></div>" else ""
                """<div class="card${if (wide) " wide" else ""}">
                  <a class="play" href="#" data-kind="${e.kind}" data-id="${esc(e.id)}" tabindex="0">
                    <div class="art"><span>${esc(e.title.take(1).uppercase())}</span>$img$bar</div>
                    <div class="t">${esc(e.title)}</div><div class="s">${esc(e.subtitle)}</div>
                  </a>
                  <button class="q" data-kind="${e.kind}" data-id="${esc(e.id)}" tabindex="0" aria-label="Add to queue">+ Queue</button>
                </div>"""
            }
            """<section><div class="sh"><h2>${esc(group)}</h2>
              <button class="btn playall" data-kind="$kind" data-ids="${esc(ids)}" tabindex="0">▶  Play all</button></div>
              <div class="row">$cards</div></section>"""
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
  header { position: sticky; top: 0; z-index: 2; display: flex; align-items: center; gap: 22px; padding: 30px 56px 22px;
    background: linear-gradient(180deg, rgba(4,18,26,.96) 70%, rgba(4,18,26,0)); }
  h1 { margin: 0; font-size: 60px; font-weight: 600; flex: 1; letter-spacing: -1px; }
  .btn, .back { font: inherit; font-size: 26px; font-weight: 600; color: #eef8fb; text-decoration: none; padding: 0 30px; height: 76px;
    display: inline-flex; align-items: center; border-radius: 24px; cursor: pointer;
    background: rgba(170,225,255,.10); border: 1px solid rgba(170,225,255,.22); outline: none; }
  .btn:hover, .btn:focus, .back:hover, .back:focus { border-color: #7fe7da; background: rgba(127,231,218,.18); box-shadow: 0 0 0 3px rgba(127,231,218,.35); }
  .btn.primary { background: #7fe7da; color: #04121a; border-color: #7fe7da; }
  #queue { display: none; align-items: center; gap: 16px; }
  #queue.on { display: flex; }
  #qcount { font-size: 24px; color: rgba(214,236,244,.85); }
  main { padding: 0 56px 64px; }
  .sh { display: flex; align-items: center; gap: 24px; margin: 34px 0 16px; }
  h2 { font-size: 36px; font-weight: 600; margin: 0; flex: 1; }
  .row { display: flex; gap: 28px; overflow-x: auto; padding: 10px 6px 20px; scrollbar-width: none; }
  .row::-webkit-scrollbar { display: none; }
  .card { flex: none; width: 300px; display: flex; flex-direction: column; gap: 12px; }
  .card.wide { width: 460px; }
  .play { text-decoration: none; color: inherit; outline: none; border-radius: 26px; padding: 12px; transition: transform .2s, background .2s; }
  .play:hover, .play:focus { transform: translateY(-6px) scale(1.03); background: rgba(170,225,255,.12); box-shadow: 0 0 0 3px #7fe7da; }
  .art { position: relative; width: 100%; aspect-ratio: 2 / 3; border-radius: 20px; overflow: hidden; display: flex; align-items: center;
    justify-content: center; background: linear-gradient(180deg, rgba(170,225,255,.14), rgba(170,225,255,.05)); border: 1px solid rgba(170,225,255,.14); }
  .card.wide .art { aspect-ratio: 16 / 9; }
  .art span { font-size: 90px; font-weight: 600; color: rgba(214,236,244,.5); }
  .art img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
  .bar { position: absolute; left: 14px; right: 14px; bottom: 14px; height: 10px; border-radius: 5px; background: rgba(0,0,0,.6); }
  .bar span { display: block; height: 100%; border-radius: 5px; background: #7fe7da; }
  .t { font-size: 26px; font-weight: 600; margin-top: 14px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .s { font-size: 20px; color: rgba(214,236,244,.7); margin-top: 4px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .q { font: inherit; font-size: 22px; font-weight: 600; height: 62px; margin: 0 12px; border-radius: 20px; cursor: pointer; color: #eef8fb;
    background: rgba(170,225,255,.08); border: 1px solid rgba(170,225,255,.2); outline: none; }
  .q:hover, .q:focus { border-color: #7fe7da; box-shadow: 0 0 0 3px rgba(127,231,218,.35); }
  .q.in { background: rgba(127,231,218,.22); border-color: #7fe7da; color: #7fe7da; }
  .hint { font-size: 28px; color: rgba(214,236,244,.7); max-width: 1000px; line-height: 1.5; }
</style>
</head><body>
<header>
  <a class="back" href="/home" tabindex="0">‹  Home</a>
  <h1>Offline</h1>
  <a class="back" href="/library" tabindex="0">Library &amp; downloads</a>
  <div id="queue"><span id="qcount"></span>
    <button class="btn primary" id="qplay" tabindex="0">▶  Play queue</button>
    <button class="btn" id="qclear" tabindex="0">Clear</button>
  </div>
</header>
<main>
$sections
$empty
</main>
<script>
  function bridge() { return window.ARB || null; }
  function queue() { try { return JSON.parse(bridge().queueJson()); } catch (e) { return []; } }
  function refreshQueue() {
    var q = queue();
    var ids = {};
    q.forEach(function (i) { ids[i.id] = true; });
    document.getElementById('queue').classList.toggle('on', q.length > 0);
    document.getElementById('qcount').textContent = q.length === 1 ? '1 in queue' : q.length + ' in queue';
    document.querySelectorAll('.q').forEach(function (b) {
      var inQ = !!ids[b.getAttribute('data-id')];
      b.classList.toggle('in', inQ);
      b.textContent = inQ ? '✓ Queued' : '+ Queue';
    });
  }
  function op(name, kind, id) { try { bridge().queue(name, kind || '', id || ''); } catch (e) {} setTimeout(refreshQueue, 150); }
  document.querySelectorAll('.play').forEach(function (a) {
    a.addEventListener('click', function (e) { e.preventDefault(); try { bridge().playOffline(a.getAttribute('data-kind'), a.getAttribute('data-id')); } catch (x) {} });
  });
  document.querySelectorAll('.q').forEach(function (b) {
    b.addEventListener('click', function () { op(b.classList.contains('in') ? 'remove' : 'add', b.getAttribute('data-kind'), b.getAttribute('data-id')); });
  });
  document.querySelectorAll('.playall').forEach(function (b) {
    b.addEventListener('click', function () { op('playall', b.getAttribute('data-kind'), b.getAttribute('data-ids')); });
  });
  document.getElementById('qplay').addEventListener('click', function () { op('play'); });
  document.getElementById('qclear').addEventListener('click', function () { op('clear'); });
  refreshQueue();
  document.addEventListener('visibilitychange', refreshQueue);
  setInterval(refreshQueue, 3000);

  // Arrow keys / D-pad: left/right within a row, up/down between rows.
  function focusables() { return Array.prototype.slice.call(document.querySelectorAll('.back, #queue.on .btn, .playall, .play, .q')); }
  var first = document.querySelector('.play') || document.querySelector('.back');
  if (first) first.focus();
  document.addEventListener('keydown', function (e) {
    var list = focusables();
    var cur = document.activeElement;
    var i = list.indexOf(cur);
    var next = null;
    if (e.key === 'ArrowRight') next = list[Math.min(list.length - 1, i + 1)];
    else if (e.key === 'ArrowLeft') next = list[Math.max(0, i - 1)];
    else if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      var r = cur ? cur.getBoundingClientRect() : { left: 0, top: 0, bottom: 0 };
      var cands = list.filter(function (el) {
        var b = el.getBoundingClientRect();
        return e.key === 'ArrowDown' ? b.top > r.bottom - 4 : b.bottom < r.top + 4;
      });
      cands.sort(function (a, b) {
        var ra = a.getBoundingClientRect(), rb = b.getBoundingClientRect();
        var da = Math.abs(ra.top - r.top) * 3 + Math.abs(ra.left - r.left);
        var db = Math.abs(rb.top - r.top) * 3 + Math.abs(rb.left - r.left);
        return da - db;
      });
      next = cands[0] || null;
    } else return;
    e.preventDefault();
    if (next) { next.focus(); next.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' }); }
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
              <div class="icon" style="background:#1b5e6e"><svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#eef8fb" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3v12"></path><path d="m7 10 5 5 5-5"></path><path d="M5 21h14"></path></svg></div>
              <div class="name">Offline</div>
            </a>"""
        } else ""
        val libraryTile = if (library != null && libraryAvailable()) {
            """<a class="tile" href="/library" tabindex="0">
              <div class="icon" style="background:#3d4fb0"><svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#eef8fb" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="4" width="5" height="16" rx="1"></rect><rect x="10" y="4" width="5" height="16" rx="1"></rect><path d="m17 5 4 1-3 14-4-1z"></path></svg></div>
              <div class="name">Library</div>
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
  /* The home layout is designed for a 960x540 canvas and scaled up with CSS zoom to fill
     the glasses at any resolution (see fit() below): about 2x on a 1920x1080 viewport. */
  .layout { position: fixed; left: 0; top: 0; width: 960px; height: 540px; display: flex; align-items: center; justify-content: center; gap: 36px; padding: 24px; box-sizing: border-box; }
  #main { display: flex; flex-direction: column; align-items: center; gap: 22px; }
  .time { display: flex; flex-direction: column; align-items: center; gap: 6px; }
  #clock { font-size: 92px; font-weight: 200; line-height: 1; letter-spacing: -2px; }
  #date { font-size: 16px; color: rgba(214,236,244,.66); font-weight: 300; }
  #search { display: flex; align-items: center; gap: 10px; width: 470px; height: 52px; border-radius: 18px; padding: 0 18px; box-sizing: border-box; }
  #search svg { flex: none; }
  #search { cursor: text; transition: border-color .2s, background .2s, box-shadow .2s, transform .2s; }
  #search:hover { border-color: rgba(127,231,218,.55); background: linear-gradient(180deg, rgba(170,225,255,.16), rgba(170,225,255,.07)); transform: scale(1.015); }
  #q { flex: 1; background: none; border: none; outline: none; color: #eef8fb; font: inherit; font-size: 18px; caret-color: #7fe7da; }
  #q::placeholder { color: rgba(214,236,244,.5); }
  #search:focus-within { border-color: #7fe7da; box-shadow: 0 0 0 3px rgba(127,231,218,.35), 0 20px 50px rgba(0,0,0,.35); }
  /* Native caret only (the 2x zoom makes it thick enough on the glasses). */
  #mic { flex: none; width: 40px; height: 40px; border-radius: 12px; border: none; display: flex; align-items: center; justify-content: center;
    background: rgba(127,231,218,.14); color: #7fe7da; cursor: pointer; transition: background .2s, transform .2s; }
  #mic:hover { background: rgba(127,231,218,.3); transform: scale(1.08); }
  #mic.on { background: #7fe7da; color: #04121a; animation: pulse 1.2s ease-in-out infinite; }
  @keyframes pulse { 50% { box-shadow: 0 0 0 8px rgba(127,231,218,.25); } }
  .grid { display: flex; flex-wrap: wrap; gap: 14px; justify-content: center; max-width: 500px; }
  .tile { width: 112px; height: 112px; box-sizing: border-box; border-radius: 22px; display: flex; flex-direction: column;
    align-items: center; justify-content: center; gap: 10px; text-decoration: none; color: inherit; outline: none;
    background: linear-gradient(180deg, rgba(170,225,255,.10), rgba(170,225,255,.04)); border: 1px solid rgba(170,225,255,.14);
    backdrop-filter: blur(26px); -webkit-backdrop-filter: blur(26px); transition: transform .2s, background .2s, border-color .2s; }
  .tile:hover, .tile:focus { transform: translateY(-4px) scale(1.04); background: rgba(170,225,255,.16); border-color: rgba(127,231,218,.55); }
  .icon { width: 50px; height: 50px; border-radius: 14px; position: relative; overflow: hidden; display: flex; align-items: center;
    justify-content: center; box-shadow: 0 6px 18px rgba(0,0,0,.35); }
  .icon span { font-size: 22px; font-weight: 700; color: #fff; }
  .icon img { position: absolute; inset: 8px; width: 34px; height: 34px; object-fit: contain; }
  .icon.has-img { background: #fff !important; }
  .icon.has-img span { visibility: hidden; }
  .name { font-size: 14px; font-weight: 600; max-width: 100px; text-align: center; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .hint { color: rgba(214,236,244,.6); font-size: 15px; }
  #agenda { width: 270px; max-height: 46%; overflow: hidden; border-radius: 24px; padding: 20px; box-sizing: border-box;
    cursor: pointer; outline: none; transition: max-height .6s ease, width .4s ease, border-color .3s, background .3s; }
  #agenda .more { display: none; }
  #agenda:hover, #agenda:focus { max-height: 92%; width: 300px; border-color: rgba(127,231,218,.5); }
  #agenda:hover .more, #agenda:focus .more { display: flex; animation: fadein .4s ease; }
  #agenda:hover .ev-day.more, #agenda:focus .ev-day.more { display: block; }
  @keyframes fadein { from { opacity: 0; transform: translateY(-4px) } to { opacity: 1; transform: none } }
  .ev-hint { font-size: 11px; color: rgba(214,236,244,.45); margin-top: 6px; opacity: 0; transition: opacity .3s; }
  #agenda:hover .ev-hint, #agenda:focus .ev-hint { opacity: 1; }
  /* Month view */
  #month { position: fixed; inset: 24px 32px; border-radius: 34px; padding: 24px 28px; box-sizing: border-box; display: none;
    flex-direction: column; gap: 14px; z-index: 10; background: linear-gradient(180deg, rgba(8,36,48,.92), rgba(6,24,36,.92)); }
  #month.open { display: flex; animation: fadein .35s ease; }
  .m-head { display: flex; align-items: center; gap: 16px; }
  .m-title { flex: 1; font-size: 46px; font-weight: 600; }
  .m-btn { min-width: 64px; height: 64px; border-radius: 18px; border: 1px solid rgba(170,225,255,.2); background: rgba(170,225,255,.08);
    color: #eef8fb; font: inherit; font-size: 26px; cursor: pointer; padding: 0 20px; }
  .m-btn:hover, .m-btn:focus { border-color: rgba(127,231,218,.6); outline: none; }
  .m-grid { flex: 1; display: grid; grid-template-columns: repeat(7, minmax(0, 1fr)); grid-auto-rows: 1fr; gap: 8px; min-height: 0; }
  .m-dow { font-size: 21px; color: rgba(214,236,244,.75); text-transform: uppercase; letter-spacing: 2px; padding: 0 8px; align-self: end; }
  .m-day { border-radius: 16px; background: rgba(170,225,255,.06); border: 1px solid rgba(170,225,255,.1); padding: 8px 10px; overflow: hidden;
    display: flex; flex-direction: column; gap: 4px; min-height: 0; }
  .m-day.other { opacity: .35; }
  .m-day.today { border-color: rgba(127,231,218,.7); background: rgba(127,231,218,.10); }
  .m-day { cursor: pointer; transition: background .2s, border-color .2s, transform .2s; }
  .m-day:hover, .m-day:focus { outline: none; border-color: #7fe7da; background: rgba(127,231,218,.14); transform: scale(1.03); }
  .m-num { font-size: 30px; font-weight: 600; }
  .m-ev { font-size: 21px; line-height: 1.3; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; padding-left: 8px; border-left: 4px solid; }
  .m-more { font-size: 18px; color: rgba(214,236,244,.75); }
  #dayview { display: none; flex: 1; flex-direction: column; gap: 18px; overflow: auto; min-height: 0; }
  #month.day #dayview { display: flex; }
  #month.day .m-grid, #month.day #m-prev, #month.day #m-next { display: none; }
  .d-ev { display: flex; gap: 22px; padding: 20px 24px; border-radius: 22px; background: rgba(170,225,255,.07); border: 1px solid rgba(170,225,255,.12); }
  .d-bar { width: 8px; border-radius: 4px; flex: none; }
  .d-time { font-size: 26px; color: rgba(214,236,244,.8); min-width: 220px; }
  .d-title { font-size: 34px; font-weight: 600; line-height: 1.25; }
  .d-empty { font-size: 30px; color: rgba(214,236,244,.7); }
  .ev-day { font-size: 12px; color: rgba(214,236,244,.66); text-transform: uppercase; letter-spacing: 2px; margin: 18px 0 10px; }
  .ev-day:first-child { margin-top: 0; }
  .ev { display: flex; gap: 14px; margin-bottom: 16px; }
  .ev-bar { width: 4px; border-radius: 2px; flex: none; }
  .ev-title { font-size: 15px; font-weight: 600; }
  .ev-time { font-size: 12px; color: rgba(214,236,244,.66); margin-top: 3px; }
  .ev-empty { font-size: 14px; color: rgba(214,236,244,.6); }
</style>
</head><body>
<div class="bg"><div class="pool p1"></div><div class="pool p2"></div><div class="pool p3"></div></div>
<div class="layout">
  <div id="main">
    <div class="time"><div id="clock"></div><div id="date"></div></div>
    <form id="search" class="glass">
      <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="rgba(214,236,244,.66)" stroke-width="2" stroke-linecap="round"><circle cx="11" cy="11" r="7"></circle><path d="m20 20-3.5-3.5"></path></svg>
      <input id="q" type="text" placeholder="Search or enter address" autocomplete="off">
      <button type="button" id="mic" aria-label="Voice search"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="9" y="3" width="6" height="11" rx="3"></rect><path d="M5 11a7 7 0 0 0 14 0M12 18v3"></path></svg></button>
    </form>
    <div class="grid">
$tiles
$offlineTile
$libraryTile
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
  <div id="dayview"></div>
</section>
<script>
  function tick() {
    var d = new Date();
    document.getElementById('clock').textContent = d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
    document.getElementById('date').textContent = d.toLocaleDateString([], { weekday: 'long', day: 'numeric', month: 'long' });
  }
  tick(); setInterval(tick, 10000);
  // Scale the 960x540 home layout to fill the viewport (keeps proportions at any resolution).
  function fit() {
    var el = document.querySelector('.layout');
    // More tile rows than fit in 540 px: shrink a little so nothing is cut off.
    var need = Math.max(540, document.getElementById('main').scrollHeight + 48);
    var z = Math.min(innerWidth / 960, innerHeight / need);
    el.style.zoom = z;
    // Use the full viewport: stretch the design canvas along the longer side.
    el.style.width = (innerWidth / z) + 'px';
    el.style.height = (innerHeight / z) + 'px';
  }
  fit(); addEventListener('resize', fit);
  if (document.fonts) document.fonts.ready.then(fit);
  try {
    if (window.ARB) ARB.log('home: reduced motion=' + matchMedia('(prefers-reduced-motion: reduce)').matches +
      ', animations=' + document.getAnimations().length);
  } catch (e) {}
  var qEl = document.getElementById('q');
  var micEl = document.getElementById('mic');
  document.getElementById('search').addEventListener('click', function (e) { if (!micEl.contains(e.target)) qEl.focus(); });
  // Voice input: the phone listens; partial text appears here, the final text is submitted.
  micEl.addEventListener('click', function (e) {
    e.stopPropagation();
    if (window.ARB && ARB.voice) { micEl.classList.add('on'); ARB.voice('search'); }
  });
  window.__arbVoice = function (text, final) {
    if (text != null) qEl.value = text;
    if (final !== undefined) micEl.classList.remove('on');
    if (final && text) go(text);
  };
  function go(raw) {
    var t = raw.trim();
    if (!t) return;
    var url;
    if (/^https?:\/\//.test(t)) url = t;
    else if (t.indexOf(' ') < 0 && (t.indexOf('.') >= 0 || t.indexOf(':') >= 0 || t.indexOf('localhost') === 0)) url = 'https://' + t;
    else url = '__SEARCH__'.replace('%s', encodeURIComponent(t));
    location.href = url;
  }
  document.getElementById('search').addEventListener('submit', function (e) {
    e.preventDefault();
    go(qEl.value);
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
          html += '<div class="' + cls + '" tabindex="0" data-ts="' + day.getTime() + '"><div class="m-num">' + day.getDate() + '</div>';
          evs.slice(0, 2).forEach(function (e) {
            var time = e.a ? '' : new Date(e.b).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) + ' ';
            html += '<div class="m-ev" style="border-color:' + e.c + '">' + esc(time + e.t) + '</div>';
          });
          if (evs.length > 2) html += '<div class="m-more">+' + (evs.length - 2) + ' more</div>';
          html += '</div>';
        }
        grid.innerHTML = html;
        monthEvents = events;
        grid.querySelectorAll('.m-day').forEach(function (cell) {
          cell.addEventListener('click', function () { openDay(+cell.getAttribute('data-ts')); });
          cell.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); openDay(+cell.getAttribute('data-ts')); } });
        });
      });
  }
  var monthEvents = [];
  function openDay(ts) {
    var day = new Date(ts), next = new Date(ts); next.setDate(day.getDate() + 1);
    var evs = monthEvents.filter(function (e) { return e.b < next.getTime() && e.e > day.getTime(); });
    document.getElementById('m-title').textContent = day.toLocaleDateString([], { weekday: 'long', day: 'numeric', month: 'long' });
    var html = evs.length ? '' : '<div class="d-empty">No events</div>';
    evs.forEach(function (e) {
      var time = e.a ? 'All day' : new Date(e.b).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) + ' – ' +
        new Date(e.e).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
      html += '<div class="d-ev"><span class="d-bar" style="background:' + e.c + '"></span><div class="d-time">' + time +
        '</div><div class="d-title">' + esc(e.t) + '</div></div>';
    });
    document.getElementById('dayview').innerHTML = html;
    month.classList.add('day');
    document.getElementById('m-close').textContent = '‹ Month';
    document.getElementById('m-close').focus();
  }
  function closeDay() {
    month.classList.remove('day');
    document.getElementById('m-close').textContent = 'Close';
    document.getElementById('m-title').textContent = shown.toLocaleDateString([], { month: 'long', year: 'numeric' });
  }
  function openMonth() { month.classList.remove('day'); document.getElementById('m-close').textContent = 'Close'; shown = new Date(); shown.setDate(1); shown.setHours(0, 0, 0, 0); month.classList.add('open'); renderMonth(); document.getElementById('m-close').focus(); }
  function closeMonth() { month.classList.remove('open'); var a = document.getElementById('agenda'); if (a) a.focus(); }
  var agendaEl = document.getElementById('agenda');
  if (agendaEl) {
    agendaEl.addEventListener('click', openMonth);
    agendaEl.addEventListener('keydown', function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); openMonth(); } });
  }
  document.getElementById('m-prev').addEventListener('click', function () { shown.setMonth(shown.getMonth() - 1); renderMonth(); });
  document.getElementById('m-next').addEventListener('click', function () { shown.setMonth(shown.getMonth() + 1); renderMonth(); });
  document.getElementById('m-close').addEventListener('click', function () {
    if (month.classList.contains('day')) closeDay(); else closeMonth();
  });
  document.addEventListener('keydown', function (e) {
    if (!month.classList.contains('open')) return;
    if (e.key === 'Escape') { e.preventDefault(); if (month.classList.contains('day')) closeDay(); else closeMonth(); }
    else if (month.classList.contains('day')) return;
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
