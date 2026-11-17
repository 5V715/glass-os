package dev.silas.arboosteroid

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.TypedValue
import android.view.FrameMetrics
import android.view.Gravity
import android.view.Window
import android.widget.FrameLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Stats panel centred in the lower half of the glasses, in two columns.
 * Text size follows the display height so it reads the same at any resolution.
 */
class DebugOverlayView(context: Context, displayHeightPx: Int) : android.widget.LinearLayout(context) {
    val colLeft = column(displayHeightPx)
    val colRight = column(displayHeightPx)

    init {
        orientation = HORIZONTAL
        val pad = displayHeightPx / 45
        setPadding(pad, pad * 3 / 4, pad, pad * 3 / 4)
        background = GradientDrawable().apply {
            cornerRadius = displayHeightPx / 40f
            setColor(Color.argb(215, 6, 22, 30))
            setStroke(2, Color.argb(80, 160, 230, 240))
        }
        addView(colLeft)
        addView(colRight, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = pad * 2 })
        isClickable = false
        isFocusable = false
    }

    private fun column(h: Int) = TextView(context).apply {
        typeface = Typeface.MONOSPACE
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, h / 38f)
        setLineSpacing(0f, 1.12f)
    }

    companion object {
        fun layoutParams(displayHeightPx: Int) = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply { bottomMargin = displayHeightPx / 14 }
    }
}

/**
 * Collects stats once a second while the debug overlay is on: glasses frame
 * timing, page and WebRTC stream stats from the shim, video decoder stats,
 * input rate, CPU, memory, network, battery and thermal state.
 */
class DebugMonitor(private val context: Context, private val state: AppState) {
    var inputCounter: () -> Long = { 0L }
    /** Turns input counting on only while the overlay runs. */
    var onRunning: (Boolean) -> Unit = {}
    var videoStats: () -> List<String> = { emptyList() }

    private val main = Handler(Looper.getMainLooper())
    private var presentation: GlassesPresentation? = null
    private var view: DebugOverlayView? = null
    private var running = false

    // Frame metrics of the glasses window (counted on a background thread).
    private var metricsThread: HandlerThread? = null
    private var metricsWindow: Window? = null
    private val frames = AtomicInteger()
    private val janky = AtomicInteger()
    private val frameNanos = AtomicLong()
    private val worstNanos = AtomicLong()
    @Volatile private var frameBudgetNanos = 16_666_667L
    private val metricsListener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
        val total = m.getMetric(FrameMetrics.TOTAL_DURATION)
        frames.incrementAndGet()
        frameNanos.addAndGet(total)
        if (total > frameBudgetNanos) janky.incrementAndGet()
        worstNanos.accumulateAndGet(total) { a, b -> maxOf(a, b) }
    }

    private var lastTick = 0L
    private var lastInput = 0L
    private var lastCpu = 0L
    private var lastRx = 0L
    private var lastTx = 0L
    private var page: JSONObject? = null

    fun attach(p: GlassesPresentation?) {
        stop()
        presentation = p
        if (p != null && state.debugOverlay) start()
    }

    fun setEnabled(on: Boolean) {
        if (on) start() else stop()
    }

    private fun start() {
        val p = presentation ?: return
        if (running) return
        running = true
        val h = p.display.mode.physicalHeight
        val v = DebugOverlayView(p.context, h)
        v.colLeft.text = "Debug overlay…"
        p.root.addView(v, p.root.indexOfChild(p.cursor), DebugOverlayView.layoutParams(h)) // above video, below cursor
        view = v
        onRunning(true)
        WebViewSetup.setDebugScript(p.webView, true)
        val window = p.window
        if (window != null) {
            val t = HandlerThread("frame-metrics").also { it.start() }
            metricsThread = t
            metricsWindow = window
            window.addOnFrameMetricsAvailableListener(metricsListener, Handler(t.looper))
        }
        lastTick = SystemClock.elapsedRealtime()
        lastInput = inputCounter()
        lastCpu = processCpuTicks()
        lastRx = TrafficStats.getUidRxBytes(Process.myUid())
        lastTx = TrafficStats.getUidTxBytes(Process.myUid())
        resetFrames()
        main.postDelayed(tick, 1000)
    }

    fun stop() {
        if (!running) return
        running = false
        main.removeCallbacks(tick)
        runCatching { metricsWindow?.removeOnFrameMetricsAvailableListener(metricsListener) }
        metricsWindow = null
        metricsThread?.quitSafely()
        metricsThread = null
        onRunning(false)
        view?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        view = null
        presentation?.let {
            it.webView.evaluateJavascript("window.__arbDbg&&__arbDbg(false)", null)
            WebViewSetup.setDebugScript(it.webView, false)
        }
        page = null
    }

    private fun resetFrames() {
        frames.set(0); janky.set(0); frameNanos.set(0); worstNanos.set(0)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val p = presentation ?: return
            // Ask the shim for page stats; the answer is shown on the next tick.
            p.webView.evaluateJavascript("window.__arbDbg?__arbDbg(true):null") { json ->
                page = runCatching {
                    val s = JSONObject("{\"v\":$json}").opt("v")
                    if (s is String) JSONObject(s) else null
                }.getOrNull()
            }
            val (l, r) = render(p)
            view?.colLeft?.text = l
            view?.colRight?.text = r
            main.postDelayed(this, 1000)
        }
    }

    private fun render(p: GlassesPresentation): Pair<String, String> {
        val now = SystemClock.elapsedRealtime()
        val secs = ((now - lastTick).coerceAtLeast(1)) / 1000.0
        lastTick = now
        var lines = mutableListOf<String>()
        val leftLines = lines

        // Display + frames of the glasses window
        val mode = p.display.mode
        val hz = mode.refreshRate
        frameBudgetNanos = (1_000_000_000.0 / hz).toLong()
        val n = frames.getAndSet(0)
        val jank = janky.getAndSet(0)
        val avgMs = if (n > 0) frameNanos.getAndSet(0) / n / 1e6 else 0.0
        val worstMs = worstNanos.getAndSet(0) / 1e6
        lines += "GLASSES ${mode.physicalWidth}×${mode.physicalHeight} @${fmt0(hz)} Hz"
        lines += "  UI    ${fmt0(n / secs)} fps  avg ${fmt1(avgMs)} ms  max ${fmt1(worstMs)} ms  jank $jank"

        // Page (requestAnimationFrame rate and JS heap)
        page?.let { pg ->
            val pageLine = StringBuilder("  PAGE  ${pg.optInt("fps")} fps")
            if (pg.has("heap")) pageLine.append("  js heap ${pg.optInt("heap")} MB")
            lines += pageLine.toString()
            lines += "  ${pg.optString("host").ifEmpty { "–" }}"
            if (pg.has("vw")) lines += "  viewport ${pg.optInt("vw")}×${pg.optInt("vh")} css px · dpr ${fmt1(pg.optDouble("dpr", 1.0))}"
            pg.optJSONObject("rtc")?.let { r ->
                lines += ""
                lines += "STREAM (WebRTC)"
                lines += "  ${r.optInt("w")}×${r.optInt("h")}  ${fmt0(r.optDouble("fps", 0.0))} fps  ${r.optString("codec")}"
                lines += "  ${fmt1(r.optDouble("mbps", 0.0))} Mbit/s  rtt ${r.optString("rtt", "–")} ms  jitter ${fmt0(r.optDouble("jitter", 0.0))} ms"
                lines += "  loss ${fmt1(r.optDouble("loss", 0.0))} %  dropped ${r.optInt("dropped")}  buffer ${fmt0(r.optDouble("buffer", 0.0))} ms"
                lines += "  decode ${fmt1(r.optDouble("decode", 0.0))} ms  ${r.optString("decoder")}"
            }
        }

        // Right column
        lines = mutableListOf()
        val v = videoStats()
        if (v.isNotEmpty()) {
            lines += "VIDEO"
            v.forEach { lines += "  $it" }
            lines += ""
        }

        // Input
        val inputs = inputCounter()
        val perSec = (inputs - lastInput) / secs
        lastInput = inputs
        lines += "INPUT ${fmt0(perSec)} ev/s  pad ${if (state.gamepadActive) "yes" else "no"}  lock ${if (state.pointerLocked) "yes" else "no"}"

        // CPU / memory
        val cpu = processCpuTicks()
        val cores = Runtime.getRuntime().availableProcessors()
        val cpuPct = if (lastCpu > 0) (cpu - lastCpu) / 100.0 / secs / cores * 100 else 0.0
        lastCpu = cpu
        val mem = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        lines += "APP   cpu ${fmt0(cpuPct)} %  mem ${mem.totalPss / 1024} MB"

        // Network
        val rx = TrafficStats.getUidRxBytes(Process.myUid())
        val tx = TrafficStats.getUidTxBytes(Process.myUid())
        val down = (rx - lastRx) * 8 / 1e6 / secs
        val up = (tx - lastTx) * 8 / 1e6 / secs
        lastRx = rx; lastTx = tx
        lines += "NET   ${networkType()}  ↓ ${fmt1(down)}  ↑ ${fmt1(up)} Mbit/s"

        // Battery + thermal
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val temp = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        lines += "PHONE bat $level %${if (charging) " ⚡" else ""}  ${fmt1(temp)} °C  thermal ${thermal()}"

        return leftLines.joinToString("\n") to lines.joinToString("\n")
    }

    /** utime + stime of this process in clock ticks (normally 100 per second). */
    private fun processCpuTicks(): Long = runCatching {
        val stat = File("/proc/self/stat").readText()
        val fields = stat.substring(stat.lastIndexOf(')') + 2).split(' ')
        fields[11].toLong() + fields[12].toLong()
    }.getOrDefault(0L)

    private fun networkType(): String {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "?"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
    }

    private fun thermal(): String {
        val pm = context.getSystemService(PowerManager::class.java) ?: return "?"
        return when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "ok"
            PowerManager.THERMAL_STATUS_LIGHT -> "light"
            PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
            PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
            PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
            else -> "SHUTDOWN"
        }
    }

    private fun fmt0(v: Double) = String.format(Locale.ROOT, "%.0f", v)
    private fun fmt0(v: Float) = String.format(Locale.ROOT, "%.0f", v)
    private fun fmt1(v: Double) = String.format(Locale.ROOT, "%.1f", v)
}
