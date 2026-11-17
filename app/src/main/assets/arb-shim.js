// Injected into every page at document start.
// - Optionally fakes the Pointer Lock API (WebView doesn't reliably support it).
// - Exposes window.__arb so the app can dispatch synthetic mouse/wheel events.
(function () {
  if (window.__arb) return;
  var bridge = window.ARB;
  var isTop = window === window.top;

  function log(m) {
    try { if (bridge && isTop) bridge.log(String(m)); } catch (e) {}
  }

  var fake = false;
  try { fake = !!(bridge && bridge.fakePointerLock()); } catch (e) {}

  var st = { lockEl: null, x: 0, y: 0, buttons: 0, lastInput: 0, blockUntil: 0 };

  // Track real user input: like a browser, pointer lock is only granted right after one.
  ['mousedown', 'pointerdown', 'keydown', 'touchstart'].forEach(function (type) {
    window.addEventListener(type, function (e) { if (e.isTrusted) st.lastInput = performance.now(); }, true);
  });

  document.addEventListener('pointerlockchange', function () {
    var locked = !!document.pointerLockElement;
    log('pointerlockchange locked=' + locked);
    try { if (bridge && isTop) bridge.onPointerLock(locked); } catch (e) {}
  }, true);
  document.addEventListener('pointerlockerror', function () {
    log('pointerlockerror (try enabling "Fake pointer lock")');
  }, true);

  // Keyboard Lock: browsers make Escape a hold-to-exit key while a page has it locked.
  var kbLocked = false;
  try {
    if (navigator.keyboard && navigator.keyboard.lock) {
      navigator.keyboard.lock = function (keys) {
        kbLocked = !keys || keys.length === 0 || keys.indexOf('Escape') >= 0;
        log('keyboard.lock (escape held: ' + kbLocked + ')');
        return Promise.resolve();
      };
      navigator.keyboard.unlock = function () { kbLocked = false; };
    }
  } catch (e) {}

  function releaseAll() {
    var did = false;
    // Browsers refuse to re-lock until the next user gesture after an exit.
    st.lastInput = 0;
    st.blockUntil = performance.now() + 1000;
    if (document.pointerLockElement && document.exitPointerLock) { document.exitPointerLock(); did = true; }
    var fs = document.fullscreenElement || document.webkitFullscreenElement;
    if (fs) {
      try { (document.exitFullscreen || document.webkitExitFullscreen).call(document); } catch (e) {}
      did = true;
    }
    log('escape: ' + (did ? 'released pointer/fullscreen' : 'nothing to release'));
  }

  // Emulate the browser's own Escape handling (real browsers do this outside the page).
  var escTimer = null;
  window.addEventListener('keydown', function (e) {
    if (e.key !== 'Escape' || e.repeat) return;
    if (!document.pointerLockElement && !document.fullscreenElement) return;
    if (kbLocked) {
      escTimer = setTimeout(function () { escTimer = null; releaseAll(); }, 1500);
    } else {
      releaseAll();
    }
  }, true);
  window.addEventListener('keyup', function (e) {
    if (e.key === 'Escape' && escTimer) { clearTimeout(escTimer); escTimer = null; }
  }, true);

  if (fake) {
    Object.defineProperty(Document.prototype, 'pointerLockElement', {
      configurable: true,
      enumerable: true,
      get: function () { return st.lockEl; }
    });
    Element.prototype.requestPointerLock = function () {
      var now = performance.now();
      if (now < st.blockUntil || now - st.lastInput > 1500) {
        log('pointer lock refused (no recent user gesture)');
        document.dispatchEvent(new Event('pointerlockerror'));
        var p = Promise.reject(new DOMException('Pointer lock requires a user gesture', 'NotAllowedError'));
        p.catch(function () {});
        return p;
      }
      st.lockEl = this;
      document.dispatchEvent(new Event('pointerlockchange'));
      return Promise.resolve();
    };
    Document.prototype.exitPointerLock = function () {
      if (!st.lockEl) return;
      st.lockEl = null;
      document.dispatchEvent(new Event('pointerlockchange'));
    };
  }

  function dpr() { return window.devicePixelRatio || 1; }

  function setPos(x, y) {
    st.x = x / dpr();
    st.y = y / dpr();
  }

  function target() {
    if (st.lockEl && st.lockEl.isConnected) return st.lockEl;
    return document.elementFromPoint(st.x, st.y) || document.body || document.documentElement;
  }

  function init(extra) {
    var o = {
      bubbles: true, cancelable: true, composed: true, view: window,
      clientX: st.x, clientY: st.y, screenX: st.x, screenY: st.y,
      buttons: st.buttons
    };
    for (var k in extra) o[k] = extra[k];
    return o;
  }

  function ptr(extra) {
    var o = init(extra);
    o.pointerId = 1;
    o.pointerType = 'mouse';
    o.isPrimary = true;
    return o;
  }

  // DOM button index (0 left, 1 middle, 2 right) -> `buttons` bitmask.
  var BIT = [1, 4, 2];

  // Sharp magnifier: real page zoom (text is re-rendered, not upscaled).
  function setZoom(z) {
    try { if (document.documentElement) document.documentElement.style.zoom = (z && z !== 1) ? String(z) : ''; } catch (e) {}
  }
  function applyStoredZoom() {
    try { if (bridge && bridge.pageZoom) setZoom(bridge.pageZoom()); } catch (e) {}
  }
  // Follow-cursor magnifier: scale the page around the cursor with a CSS transform.
  // The browser re-rasterises transformed content, so text stays sharp, and the
  // point under the cursor stays put, so moving the cursor pans the view.
  var lensZ = 1;
  function setLens(z, x, y) {
    var de = document.documentElement;
    if (!de) return;
    lensZ = z || 1;
    if (lensZ <= 1) {
      de.style.transform = '';
      de.style.transformOrigin = '';
      return;
    }
    var ox = (typeof x === 'number' ? x / dpr() : window.innerWidth / 2) + window.scrollX;
    var oy = (typeof y === 'number' ? y / dpr() : window.innerHeight / 2) + window.scrollY;
    de.style.transformOrigin = ox + 'px ' + oy + 'px';
    de.style.transform = 'scale(' + lensZ + ')';
  }
  function applyStoredLens() {
    try { if (bridge && bridge.lensZoom) setLens(bridge.lensZoom()); } catch (e) {}
  }

  applyStoredZoom();
  applyStoredLens();
  document.addEventListener('DOMContentLoaded', function () { applyStoredZoom(); applyStoredLens(); });

  // ---- Debug overlay: page frame rate, JS heap and WebRTC stream stats.
  // Peer connections are only tracked when the overlay was on at page load.
  var pcs = [];
  var dbgOn = false;
  try { dbgOn = !!(bridge && bridge.debugOverlay()); } catch (e) {}
  if (dbgOn && isTop && window.RTCPeerConnection) {
    try {
      var NativePC = window.RTCPeerConnection;
      var WrappedPC = function (a, b) {
        var pc = new NativePC(a, b);
        pcs.push(pc);
        return pc;
      };
      WrappedPC.prototype = NativePC.prototype;
      Object.setPrototypeOf(WrappedPC, NativePC);
      window.RTCPeerConnection = WrappedPC;
      if (window.webkitRTCPeerConnection) window.webkitRTCPeerConnection = WrappedPC;
    } catch (e) {}
  }
  var dbg = { on: false, frames: 0, fps: 0, last: 0, timer: null, rtc: null, prev: null };
  function dbgFrame(t) {
    if (!dbg.on) return;
    dbg.frames++;
    if (t - dbg.last >= 1000) {
      dbg.fps = Math.round(dbg.frames * 1000 / (t - dbg.last));
      dbg.frames = 0;
      dbg.last = t;
    }
    requestAnimationFrame(dbgFrame);
  }
  function dbgRtc() {
    pcs = pcs.filter(function (pc) { return pc.connectionState !== 'closed'; });
    var pc = pcs[pcs.length - 1];
    if (!pc) { dbg.rtc = null; dbg.prev = null; return; }
    pc.getStats().then(function (report) {
      var v = null, rtt = null, codecs = {};
      report.forEach(function (r) {
        if (r.type === 'inbound-rtp' && (r.kind || r.mediaType) === 'video') {
          if (!v || (r.bytesReceived || 0) > (v.bytesReceived || 0)) v = r;
        } else if (r.type === 'candidate-pair' && r.state === 'succeeded' && (r.nominated || r.selected)) {
          if (r.currentRoundTripTime != null) rtt = Math.round(r.currentRoundTripTime * 1000);
        } else if (r.type === 'codec') {
          codecs[r.id] = (r.mimeType || '').replace('video/', '');
        }
      });
      if (!v) { dbg.rtc = null; return; }
      var o = {
        w: v.frameWidth || 0, h: v.frameHeight || 0, fps: v.framesPerSecond || 0,
        codec: codecs[v.codecId] || '', decoder: v.decoderImplementation || '',
        dropped: v.framesDropped || 0, jitter: (v.jitter || 0) * 1000,
        rtt: rtt == null ? '–' : String(rtt)
      };
      if (v.jitterBufferEmittedCount) o.buffer = v.jitterBufferDelay / v.jitterBufferEmittedCount * 1000;
      if (v.framesDecoded) o.decode = (v.totalDecodeTime || 0) / v.framesDecoded * 1000;
      var prev = dbg.prev;
      if (prev && v.timestamp > prev.timestamp) {
        o.mbps = (v.bytesReceived - prev.bytes) * 8 / ((v.timestamp - prev.timestamp) / 1000) / 1e6;
        var lost = (v.packetsLost || 0) - prev.lost, got = (v.packetsReceived || 0) - prev.recv;
        o.loss = lost + got > 0 ? Math.max(0, lost) * 100 / (lost + got) : 0;
      }
      dbg.prev = { timestamp: v.timestamp, bytes: v.bytesReceived || 0, lost: v.packetsLost || 0, recv: v.packetsReceived || 0 };
      dbg.rtc = o;
    }).catch(function () {});
  }
  function dbgPoll(on) {
    if (on && !dbg.on) {
      dbg.on = true;
      dbg.last = performance.now();
      dbg.frames = 0;
      requestAnimationFrame(dbgFrame);
      dbg.timer = setInterval(dbgRtc, 1000);
    } else if (!on && dbg.on) {
      dbg.on = false;
      clearInterval(dbg.timer);
      dbg.rtc = null;
      dbg.prev = null;
    }
    if (!on) return null;
    var out = { fps: dbg.fps, host: location.host || location.href.slice(0, 40), rtc: dbg.rtc, pcs: pcs.length };
    if (performance.memory) out.heap = Math.round(performance.memory.usedJSHeapSize / 1048576);
    return JSON.stringify(out);
  }

  window.__arb = {
    dbg: dbgPoll,
    escape: releaseAll,
    zoom: setZoom,
    lens: setLens,
    move: function (dx, dy, x, y) {
      setPos(x, y);
      var t = target();
      var mx = dx / dpr(), my = dy / dpr();
      t.dispatchEvent(new PointerEvent('pointermove', ptr({ movementX: mx, movementY: my })));
      t.dispatchEvent(new MouseEvent('mousemove', init({ movementX: mx, movementY: my })));
    },
    button: function (b, down, x, y) {
      setPos(x, y);
      if (down) st.lastInput = performance.now();
      var t = target();
      if (down) st.buttons |= BIT[b]; else st.buttons &= ~BIT[b];
      t.dispatchEvent(new PointerEvent(down ? 'pointerdown' : 'pointerup', ptr({ button: b })));
      t.dispatchEvent(new MouseEvent(down ? 'mousedown' : 'mouseup', init({ button: b })));
      if (!down && b === 0) t.dispatchEvent(new MouseEvent('click', init({ button: 0, detail: 1 })));
      if (!down && b === 2) t.dispatchEvent(new MouseEvent('contextmenu', init({ button: 2 })));
      if (down && !st.lockEl && typeof t.focus === 'function') {
        try { t.focus(); } catch (e) {}
      }
    },
    wheel: function (dx, dy, x, y) {
      setPos(x, y);
      target().dispatchEvent(new WheelEvent('wheel', init({ deltaX: dx, deltaY: dy, deltaMode: 0 })));
    }
  };

  // ---- Gamepad: real gamepads if the WebView reports any, otherwise a virtual
  // standard-mapping pad fed from the app (window.__arb.pad).
  var vpad = null;
  var nativeGetGamepads = navigator.getGamepads ? navigator.getGamepads.bind(navigator) : null;
  function nativePads() {
    try { return nativeGetGamepads ? Array.prototype.slice.call(nativeGetGamepads() || []) : []; } catch (e) { return []; }
  }
  navigator.getGamepads = function () {
    var list = nativePads();
    var hasNative = list.some(function (g) { return g; });
    if (!hasNative && vpad) return [vpad, null, null, null];
    while (list.length < 4) list.push(null);
    return list;
  };
  function makeButton(v) { return { pressed: v > 0.5, touched: v > 0.05, value: v }; }
  window.__arbPad = function (id, buttons, axes) {
    var fresh = !vpad;
    vpad = {
      id: id, index: 0, connected: true, mapping: 'standard',
      timestamp: performance.now(),
      buttons: buttons.map(makeButton),
      axes: axes.slice(),
      vibrationActuator: null, hapticActuators: []
    };
    if (fresh && !nativePads().some(function (g) { return g; })) {
      var ev = new Event('gamepadconnected');
      Object.defineProperty(ev, 'gamepad', { value: vpad });
      window.dispatchEvent(ev);
      log('virtual gamepad connected: ' + id);
    }
  };

  if (isTop) log('shim ready on ' + location.host + ' (fake pointer lock: ' + fake + ')');
})();
