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

  var st = { lockEl: null, x: 0, y: 0, buttons: 0 };

  document.addEventListener('pointerlockchange', function () {
    var locked = !!document.pointerLockElement;
    log('pointerlockchange locked=' + locked);
    try { if (bridge && isTop) bridge.onPointerLock(locked); } catch (e) {}
  }, true);
  document.addEventListener('pointerlockerror', function () {
    log('pointerlockerror (try enabling "Fake pointer lock")');
  }, true);

  if (fake) {
    Object.defineProperty(Document.prototype, 'pointerLockElement', {
      configurable: true,
      enumerable: true,
      get: function () { return st.lockEl; }
    });
    Element.prototype.requestPointerLock = function () {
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

  window.__arb = {
    move: function (dx, dy, x, y) {
      setPos(x, y);
      var t = target();
      var mx = dx / dpr(), my = dy / dpr();
      t.dispatchEvent(new PointerEvent('pointermove', ptr({ movementX: mx, movementY: my })));
      t.dispatchEvent(new MouseEvent('mousemove', init({ movementX: mx, movementY: my })));
    },
    button: function (b, down, x, y) {
      setPos(x, y);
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

  if (isTop) log('shim ready on ' + location.host + ' (fake pointer lock: ' + fake + ')');
})();
