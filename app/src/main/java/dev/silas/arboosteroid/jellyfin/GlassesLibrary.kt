package dev.silas.arboosteroid.jellyfin

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * Jellyfin catalog browsing and download management on the glasses. Served as local pages
 * (/library) with JSON endpoints (/api/...) answered from the WebView IO thread; the access
 * token stays in the app and never reaches the page. Actions go through the JS bridge.
 */
class GlassesLibrary(private val context: Context, private val repo: JellyfinRepo) {

    /** Answers /api/<name>; blocking calls are fine on the WebView IO thread. */
    fun api(name: String, param: (String) -> String?): String = runCatching {
        val s = repo.session ?: return """{"error":"signin"}"""
        runBlocking {
            when (name) {
                "libraries" -> JSONArray().apply {
                    repo.client.libraries(s).forEach {
                        put(JSONObject().put("id", it.id).put("name", it.name).put("type", it.collectionType ?: ""))
                    }
                }.toString()
                "items" -> items(repo.client.libraryItems(s, param("lib") ?: return@runBlocking "[]"))
                "seasons" -> items(repo.client.seasons(s, param("series") ?: return@runBlocking "[]"))
                "episodes" -> items(
                    repo.client.episodes(
                        s,
                        param("series") ?: return@runBlocking "[]",
                        param("season") ?: return@runBlocking "[]",
                    ),
                )
                "downloads" -> downloads()
                else -> """{"error":"unknown"}"""
            }
        }
    }.getOrElse { """{"error":${JSONObject.quote(it.message ?: "failed")}}""" }

    private fun items(list: List<JfItem>): String = JSONArray().apply {
        list.forEach { i ->
            val local = repo.items.firstOrNull { it.id == i.id }
            put(
                JSONObject().put("id", i.id).put("name", i.name).put("type", i.type)
                    .put("year", i.year ?: 0).put("index", i.indexNumber ?: 0)
                    .put("seriesId", i.seriesId ?: "").put("played", i.played)
                    .put("minutes", i.runtimeTicks / JellyfinClient.TICKS_PER_MS / 60_000)
                    .put("size", formatBytes(i.sizeBytes).takeIf { i.sizeBytes > 0 } ?: "")
                    .put("status", local?.status?.name ?: ""),
            )
        }
    }.toString()

    fun downloads(): String {
        repo.refreshDownloads()
        return JSONArray().apply {
            repo.items.toList().forEach { i ->
                val pct = if (i.totalBytes > 0) (i.bytes * 100 / i.totalBytes).toInt() else 0
                put(
                    JSONObject().put("id", i.id).put("title", if (i.type == "Episode") "${i.seriesName.orEmpty()} · ${i.label}" else i.name)
                        .put("status", i.status.name).put("percent", pct)
                        .put("size", formatBytes(if (i.status == OfflineItem.Status.DONE) java.io.File(i.filePath).length() else i.totalBytes))
                        .put("played", i.played).put("seriesId", i.seriesId ?: "").put("wide", i.type == "Episode"),
                )
            }
        }.toString()
    }

    /** Image bytes for /jfimg/<id>?fb=<fallback>, fetched with the app's credentials and cached. */
    fun image(id: String, fallback: String?): ByteArray? = runCatching {
        runBlocking { Covers.load(context, repo, id, fallback, persistent = false) }
        (Covers.storedFile(context, id) ?: fallback?.let { Covers.storedFile(context, it) })?.readBytes()
    }.getOrNull()

    fun html(): String = """
<!DOCTYPE html>
<html><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Library</title>
<style>
  @font-face { font-family: 'Sora'; src: url('/fonts/sora.ttf') format('truetype'); font-weight: 100 800; }
  html, body { margin: 0; min-height: 100%; background: #04121a; color: #eef8fb; font-family: 'Sora', system-ui, sans-serif; }
  body { background: radial-gradient(1100px 600px at 15% 0%, #0f4e5e 0%, transparent 70%), linear-gradient(160deg, #06202b 0%, #04121a 45%, #071a2e 100%) fixed; }
  header { position: sticky; top: 0; z-index: 2; display: flex; align-items: center; gap: 22px; padding: 30px 56px 22px;
    background: linear-gradient(180deg, rgba(4,18,26,.96) 70%, rgba(4,18,26,0)); }
  h1 { margin: 0; font-size: 66px; font-weight: 600; flex: 1; letter-spacing: -1px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .btn { font: inherit; font-size: 32px; font-weight: 600; color: #eef8fb; text-decoration: none; padding: 0 36px; height: 92px;
    display: inline-flex; align-items: center; gap: 10px; border-radius: 24px; cursor: pointer; white-space: nowrap;
    background: rgba(170,225,255,.10); border: 1px solid rgba(170,225,255,.22); outline: none; }
  .btn:hover, .btn:focus { border-color: #7fe7da; background: rgba(127,231,218,.18); box-shadow: 0 0 0 3px rgba(127,231,218,.35); }
  .btn.on, .btn.primary { background: #7fe7da; color: #04121a; border-color: #7fe7da; }
  .btn.small { height: 80px; font-size: 28px; padding: 0 30px; }
  main { padding: 0 56px 64px; }
  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(360px, 1fr)); gap: 36px; }
  .tile { text-decoration: none; color: inherit; outline: none; border-radius: 26px; padding: 12px; cursor: pointer;
    transition: transform .2s, background .2s; display: flex; flex-direction: column; gap: 10px; }
  .tile:hover, .tile:focus { transform: translateY(-6px) scale(1.03); background: rgba(170,225,255,.12); box-shadow: 0 0 0 3px #7fe7da; }
  .art { position: relative; width: 100%; aspect-ratio: 2 / 3; border-radius: 20px; overflow: hidden; display: flex; align-items: center; justify-content: center;
    background: linear-gradient(180deg, rgba(170,225,255,.14), rgba(170,225,255,.05)); border: 1px solid rgba(170,225,255,.14); }
  .art.wide { aspect-ratio: 16 / 9; }
  .art span { font-size: 110px; font-weight: 600; color: rgba(214,236,244,.5); }
  .art img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
  .badge { position: absolute; right: 14px; bottom: 14px; font-size: 26px; font-weight: 600; padding: 8px 18px; border-radius: 16px; background: rgba(0,0,0,.7); }
  .badge.ok { color: #7fe7da; }
  .t { font-size: 32px; font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .s { font-size: 24px; color: rgba(214,236,244,.7); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .bar { display: flex; flex-wrap: wrap; gap: 20px; align-items: center; margin: 10px 0 32px; }
  .row { display: flex; align-items: center; gap: 30px; padding: 22px 26px; border-radius: 28px; margin-bottom: 20px;
    background: rgba(170,225,255,.07); border: 1px solid rgba(170,225,255,.12); }
  .row .thumb { width: 320px; flex: none; }
  .row .info { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8px; }
  .prog { height: 16px; border-radius: 8px; background: rgba(170,225,255,.15); overflow: hidden; }
  .prog span { display: block; height: 100%; background: #7fe7da; }
  .msg { font-size: 38px; color: rgba(214,236,244,.75); padding: 30px 0; line-height: 1.5; }
</style>
</head><body>
<header>
  <a class="btn" href="/home" tabindex="0">‹  Home</a>
  <button class="btn" id="back" tabindex="0" style="display:none">‹  Back</button>
  <h1 id="title">Library</h1>
  <button class="btn on" id="tab-browse" tabindex="0">Browse</button>
  <button class="btn" id="tab-dl" tabindex="0">Downloads</button>
  <a class="btn" href="/offline" tabindex="0">▶  Offline</a>
</header>
<main id="main"><div class="msg">Loading…</div></main>
<script>
  var main = document.getElementById('main');
  var stack = [];
  var tab = 'browse';
  function esc(t) { var d = document.createElement('div'); d.textContent = t == null ? '' : String(t); return d.innerHTML; }
  function api(path) { return fetch('/api/' + path).then(function (r) { return r.json(); }); }
  function act(op, a, b) { try { window.ARB.jf(op, a || '', b || ''); } catch (e) {} }
  function img(id, fb) { return '<img src="/jfimg/' + encodeURIComponent(id) + (fb ? '?fb=' + encodeURIComponent(fb) : '') + '" alt="" onerror="this.remove()">'; }
  function setTitle(t) { document.getElementById('title').textContent = t; document.getElementById('back').style.display = stack.length > 1 && tab === 'browse' ? '' : 'none'; }
  function focusFirst() { var f = main.querySelector('[tabindex="0"]'); if (f) f.focus(); }
  function error(r) {
    if (r && r.error === 'signin') { main.innerHTML = '<div class="msg">Sign in to Jellyfin offline on the phone first.</div>'; return true; }
    if (r && r.error) { main.innerHTML = '<div class="msg">Could not load: ' + esc(r.error) + '</div>'; return true; }
    return false;
  }

  function show(view) { stack.push(view); render(); }
  function back() { if (stack.length > 1) { stack.pop(); render(); } }
  function render() {
    var v = stack[stack.length - 1];
    if (v.kind === 'libs') return renderLibs();
    if (v.kind === 'lib') return renderLib(v);
    if (v.kind === 'series') return renderSeries(v);
  }

  function renderLibs() {
    setTitle('Library');
    api('libraries').then(function (libs) {
      if (error(libs)) return;
      main.innerHTML = '<div class="grid">' + libs.map(function (l) {
        return '<a class="tile" tabindex="0" data-id="' + esc(l.id) + '" data-name="' + esc(l.name) + '"><div class="art wide">' +
          '<span>' + esc(l.name.charAt(0)) + '</span>' + img(l.id) + '</div><div class="t">' + esc(l.name) + '</div></a>';
      }).join('') + '</div>';
      main.querySelectorAll('.tile').forEach(function (t) {
        t.addEventListener('click', function () { show({ kind: 'lib', id: t.dataset.id, name: t.dataset.name }); });
      });
      focusFirst();
    });
  }

  function badge(i) {
    if (i.status === 'DONE') return '<div class="badge ok">✓ Saved</div>';
    if (i.status === 'DOWNLOADING') return '<div class="badge">↓ Loading</div>';
    return '';
  }

  function renderLib(v) {
    setTitle(v.name);
    main.innerHTML = '<div class="msg">Loading…</div>';
    api('items?lib=' + encodeURIComponent(v.id)).then(function (items) {
      if (error(items)) return;
      main.innerHTML = '<div class="grid">' + items.map(function (i) {
        var sub = i.type === 'Series' ? 'Series' : [i.year || '', i.minutes ? i.minutes + ' min' : '', i.size].filter(Boolean).join(' · ');
        return '<a class="tile" tabindex="0" data-id="' + esc(i.id) + '" data-type="' + esc(i.type) + '" data-name="' + esc(i.name) + '">' +
          '<div class="art"><span>' + esc(i.name.charAt(0)) + '</span>' + img(i.id) + badge(i) + '</div>' +
          '<div class="t">' + esc(i.name) + '</div><div class="s">' + esc(sub) + (i.type !== 'Series' && !i.status ? ' · click to download' : '') + '</div></a>';
      }).join('') + '</div>';
      main.querySelectorAll('.tile').forEach(function (t) {
        t.addEventListener('click', function () {
          if (t.dataset.type === 'Series') show({ kind: 'series', id: t.dataset.id, name: t.dataset.name, season: 0 });
          else { act('download', t.dataset.id); t.querySelector('.art').insertAdjacentHTML('beforeend', '<div class="badge">↓ Queued</div>'); }
        });
      });
      focusFirst();
    });
  }

  function renderSeries(v) {
    setTitle(v.name);
    main.innerHTML = '<div class="msg">Loading…</div>';
    api('seasons?series=' + encodeURIComponent(v.id)).then(function (seasons) {
      if (error(seasons)) return;
      if (!seasons.length) { main.innerHTML = '<div class="msg">No seasons.</div>'; return; }
      var season = seasons[Math.min(v.season, seasons.length - 1)];
      api('episodes?series=' + encodeURIComponent(v.id) + '&season=' + encodeURIComponent(season.id)).then(function (eps) {
        if (error(eps)) return;
        var missing = eps.filter(function (e) { return !e.status; });
        var unwatched = missing.filter(function (e) { return !e.played; });
        var html = '<div class="bar">' + seasons.map(function (s, i) {
          return '<button class="btn small' + (s.id === season.id ? ' on' : '') + '" tabindex="0" data-i="' + i + '">' + esc(s.name) + '</button>';
        }).join('') + '</div><div class="bar">' +
          '<button class="btn primary" id="dl-season" tabindex="0"' + (missing.length ? '' : ' disabled') + '>↓  Download season (' + missing.length + ')</button>' +
          '<button class="btn" id="dl-unwatched" tabindex="0"' + (unwatched.length ? '' : ' disabled') + '>↓  Unwatched only (' + unwatched.length + ')</button></div>';
        html += eps.map(function (e) {
          var st = e.status === 'DONE' ? '✓ Downloaded' : e.status === 'DOWNLOADING' ? '↓ Downloading' : '';
          return '<div class="row"><div class="art wide thumb">' + img(e.id, v.id) + '</div><div class="info">' +
            '<div class="t">E' + e.index + ' · ' + esc(e.name) + '</div><div class="s">' +
            esc([e.minutes ? e.minutes + ' min' : '', e.size, e.played ? 'watched' : '', st].filter(Boolean).join(' · ')) + '</div></div>' +
            (e.status ? '' : '<button class="btn small dl" tabindex="0" data-id="' + esc(e.id) + '">↓  Download</button>') + '</div>';
        }).join('');
        main.innerHTML = html;
        main.querySelectorAll('.bar .btn[data-i]').forEach(function (b) {
          b.addEventListener('click', function () { v.season = +b.dataset.i; renderSeries(v); });
        });
        var all = document.getElementById('dl-season');
        if (all) all.addEventListener('click', function () { act('season', v.id, season.id); setTimeout(function () { renderSeries(v); }, 800); });
        var un = document.getElementById('dl-unwatched');
        if (un) un.addEventListener('click', function () { act('seasonUnwatched', v.id, season.id); setTimeout(function () { renderSeries(v); }, 800); });
        main.querySelectorAll('.dl').forEach(function (b) {
          b.addEventListener('click', function () { act('download', b.dataset.id); b.textContent = '↓ Queued'; b.disabled = true; });
        });
        focusFirst();
      });
    });
  }

  function renderDownloads() {
    setTitle('Downloads');
    api('downloads').then(function (items) {
      if (error(items)) return;
      var watched = items.filter(function (i) { return i.played && i.status === 'DONE'; }).length;
      var failed = items.filter(function (i) { return i.status === 'FAILED'; }).length;
      var html = '<div class="bar"><button class="btn" id="rm-watched" tabindex="0"' + (watched ? '' : ' disabled') + '>Remove watched (' + watched + ')</button>' +
        '<button class="btn" id="rm-failed" tabindex="0"' + (failed ? '' : ' disabled') + '>Clear failed (' + failed + ')</button></div>';
      if (!items.length) html += '<div class="msg">No downloads yet. Open Browse to pick movies and episodes.</div>';
      html += items.map(function (i) {
        var status = i.status === 'DOWNLOADING' ? 'Downloading ' + i.percent + '%' : i.status === 'FAILED' ? 'Failed' : (i.played ? 'Watched · ' : '') + i.size;
        var actions = i.status === 'DOWNLOADING' ? '<button class="btn small" data-op="cancel" data-id="' + esc(i.id) + '" tabindex="0">Cancel</button>' :
          i.status === 'FAILED' ? '<button class="btn small" data-op="retry" data-id="' + esc(i.id) + '" tabindex="0">Retry</button>' +
            '<button class="btn small" data-op="delete" data-id="' + esc(i.id) + '" tabindex="0">Delete</button>' :
          '<button class="btn small" data-op="delete" data-id="' + esc(i.id) + '" tabindex="0">Delete</button>';
        return '<div class="row"><div class="art ' + (i.wide ? 'wide ' : '') + 'thumb" style="width:' + (i.wide ? 320 : 170) + 'px">' + img(i.id, i.seriesId) + '</div>' +
          '<div class="info"><div class="t">' + esc(i.title) + '</div><div class="s">' + esc(status) + '</div>' +
          (i.status === 'DOWNLOADING' ? '<div class="prog"><span style="width:' + i.percent + '%"></span></div>' : '') + '</div>' + actions + '</div>';
      }).join('');
      main.innerHTML = html;
      document.getElementById('rm-watched').addEventListener('click', function () { act('removeWatched'); setTimeout(renderDownloads, 500); });
      document.getElementById('rm-failed').addEventListener('click', function () { act('clearFailed'); setTimeout(renderDownloads, 500); });
      main.querySelectorAll('[data-op]').forEach(function (b) {
        b.addEventListener('click', function () { act(b.dataset.op, b.dataset.id); setTimeout(renderDownloads, 500); });
      });
      if (!document.activeElement || document.activeElement === document.body) focusFirst();
    });
  }

  function setTab(t) {
    tab = t;
    document.getElementById('tab-browse').classList.toggle('on', t === 'browse');
    document.getElementById('tab-dl').classList.toggle('on', t === 'dl');
    if (t === 'browse') render(); else renderDownloads();
  }
  document.getElementById('tab-browse').addEventListener('click', function () { setTab('browse'); });
  document.getElementById('tab-dl').addEventListener('click', function () { setTab('dl'); });
  document.getElementById('back').addEventListener('click', back);
  setInterval(function () { if (tab === 'dl') renderDownloads(); }, 2000);
  stack.push({ kind: 'libs' });
  render();

  // Arrow keys / D-pad: spatial navigation; Backspace/Escape goes back.
  document.addEventListener('keydown', function (e) {
    if (e.key === 'Escape' || e.key === 'Backspace') { if (tab === 'browse' && stack.length > 1) { e.preventDefault(); back(); } return; }
    if (['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].indexOf(e.key) < 0) return;
    var list = Array.prototype.slice.call(document.querySelectorAll('header [tabindex="0"], main [tabindex="0"]')).filter(function (el) { return el.offsetParent !== null && !el.disabled; });
    var cur = document.activeElement;
    var r = cur && cur !== document.body ? cur.getBoundingClientRect() : { left: 0, top: 0, right: 0, bottom: 0, width: 0, height: 0 };
    var cx = r.left + r.width / 2, cy = r.top + r.height / 2;
    var best = null, bestD = 1e9;
    list.forEach(function (el) {
      if (el === cur) return;
      var b = el.getBoundingClientRect(), x = b.left + b.width / 2, y = b.top + b.height / 2;
      var dx = x - cx, dy = y - cy, ok = false;
      if (e.key === 'ArrowRight') ok = dx > 4 && Math.abs(dy) < Math.max(r.height, b.height);
      if (e.key === 'ArrowLeft') ok = dx < -4 && Math.abs(dy) < Math.max(r.height, b.height);
      if (e.key === 'ArrowDown') ok = dy > 4;
      if (e.key === 'ArrowUp') ok = dy < -4;
      if (!ok) return;
      var d = (e.key === 'ArrowDown' || e.key === 'ArrowUp') ? Math.abs(dy) * 2 + Math.abs(dx) : Math.abs(dx) + Math.abs(dy) * 3;
      if (d < bestD) { bestD = d; best = el; }
    });
    e.preventDefault();
    if (best) { best.focus(); best.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' }); }
  });
</script>
</body></html>
""".trimIndent()
}
