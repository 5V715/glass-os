// Debug overlay script. Injected ONLY while "Debug overlay" is on; with the
// setting off this file is never added to any page.
(function () {
  if (window.__arbDbg) return;
  var isTop = window === window.top;
  // ---- Debug overlay: page frame rate, JS heap and WebRTC stream stats.
  // Peer connections are only tracked when the overlay was on at page load.
  var pcs = [];
  var dbgOn = true; // this script is only injected while the overlay is on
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
    var out = { fps: dbg.fps, host: location.host || location.href.slice(0, 40), rtc: dbg.rtc, pcs: pcs.length,
      vw: innerWidth, vh: innerHeight, dpr: devicePixelRatio };
    if (performance.memory) out.heap = Math.round(performance.memory.usedJSHeapSize / 1048576);
    return JSON.stringify(out);
  }

  window.__arbDbg = dbgPoll;
})();
