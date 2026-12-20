package dev.silas.arboosteroid

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import java.lang.reflect.Method

/**
 * Routes mouse/keyboard input from the phone to the WebView on the glasses.
 *
 * Mouse: keeps a virtual cursor in WebView pixel coordinates. Depending on
 * [MouseMode] it injects native Android MotionEvents (trusted in the page) or
 * dispatches synthetic DOM events through the JS shim (needed for relative
 * movement while the page holds pointer lock).
 *
 * Keyboard: always native KeyEvents, which Chromium turns into trusted DOM
 * key events with correct `code` values.
 */
class InputBridge(private val state: AppState) {
    private val main = Handler(Looper.getMainLooper())

    private var webView: GlassesWebView? = null
    private var cursor: CursorView? = null

    private var cx = 0f
    private var cy = 0f
    private var androidButtons = 0
    private var downTime = 0L

    private var pendingDx = 0f
    private var pendingDy = 0f
    private var flushScheduled = false
    private val flushRunnable = Runnable { flushMove() }

    private var warnedSource = false

    /** MotionEvent.setActionButton is hidden API; Chromium needs it for native button presses. */
    private val setActionButton: Method? = runCatching {
        MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType)
    }.getOrNull()

    val nativeButtonsAvailable: Boolean get() = setActionButton != null

    val hasTarget: Boolean get() = webView != null

    fun attach(webView: GlassesWebView, cursor: CursorView) {
        this.webView = webView
        this.cursor = cursor
        webView.requestFocus()
        webView.dispatchWindowFocusChanged(true)
        webView.post { center() }
        state.log(
            if (nativeButtonsAvailable) "native mouse buttons: available"
            else "native mouse buttons: unavailable (hidden API blocked), using script buttons",
        )
    }

    fun detach() {
        main.removeCallbacks(hideCursor)
        appliedPageZoom = 1f
        appliedLens = 1f
        main.removeCallbacks(flushRunnable)
        flushScheduled = false
        webView = null
        cursor = null
        androidButtons = 0
    }

    fun onPointerLockChanged(locked: Boolean) {
        state.pointerLocked = locked
        state.log("pointer lock: $locked")
        if (locked) center()
        updateCursor()
    }

    fun onModeChanged() = updateCursor()

    // ---------------------------------------------------------------- mouse

    private fun useScript(): Boolean = when (state.mouseMode) {
        MouseMode.SCRIPT -> true
        MouseMode.NATIVE -> false
        MouseMode.AUTO -> state.pointerLocked
    }

    private fun center() {
        val wv = webView ?: return
        cx = wv.width / 2f
        cy = wv.height / 2f
        updateCursor()
    }

    private val hideCursor = Runnable {
        cursor?.animate()?.alpha(0f)?.setDuration(400)?.start()
    }

    private fun updateCursor() {
        val c = cursor ?: return
        c.visibility = if (state.pointerLocked) android.view.View.INVISIBLE else android.view.View.VISIBLE
        c.moveTo(cx, cy)
        // Show on movement, fade out after 3 s of no movement.
        if (c.alpha < 1f) {
            c.animate().cancel()
            c.alpha = 1f
        }
        main.removeCallbacks(hideCursor)
        main.postDelayed(hideCursor, 3000)
        applyMagnifier()
    }

    /**
     * Scales the page around the cursor. The point under the cursor stays put, so
     * the cursor overlay needs no correction and moving it pans the zoomed view.
     * Injected events are dispatched straight to the WebView in its own (unscaled)
     * coordinates, so input mapping is unaffected.
     */
    fun applyMagnifier() {
        val wv = webView ?: return
        // The old image-scaling lens is gone; make sure no view scale is left over.
        if (wv.scaleX != 1f) {
            wv.scaleX = 1f
            wv.scaleY = 1f
        }
        val m = state.magnification
        val pageZoom = if (state.magnifierFollow) 1f else m
        if (pageZoom != appliedPageZoom) {
            appliedPageZoom = pageZoom
            js("window.__arb&&__arb.zoom($pageZoom)")
        }
        val lens = if (state.magnifierFollow) m else 1f
        if (lens > 1f || appliedLens > 1f) {
            appliedLens = lens
            // Coalesce: at most one lens update per looper pass while the cursor moves.
            if (!lensScheduled) {
                lensScheduled = true
                main.post {
                    lensScheduled = false
                    js("window.__arb&&__arb.lens(${appliedLens},$cx,$cy)")
                }
            }
        }
    }

    private var appliedLens = 1f
    private var lensScheduled = false

    private var appliedPageZoom = 1f

    /** Count of forwarded input events for the debug overlay; only counted while it runs. */
    @Volatile
    var inputEvents = 0L

    @Volatile
    var countInput = false

    /** Relative movement from a captured mouse or the touchpad. */
    fun moveRelative(dx: Float, dy: Float, fromTouch: Boolean = false) {
        if (countInput) inputEvents++
        val gain = if (fromTouch) state.touchSensitivity else state.sensitivity
        nativeTarget()?.let { it.mouseMove(dx * gain, dy * gain); return }
        val wv = webView ?: return
        val mx = dx * gain
        val my = dy * gain
        cx = (cx + mx).coerceIn(0f, (wv.width - 1).coerceAtLeast(0).toFloat())
        cy = (cy + my).coerceIn(0f, (wv.height - 1).coerceAtLeast(0).toFloat())
        updateCursor()
        modal?.invoke()?.let { view ->
            if (modalHeld) dispatchModal(view, MotionEvent.ACTION_MOVE)
            (view as? ModalOverlay)?.onCursor(cx, cy)
            return
        }
        if (state.videoTitle != null) {
            videoControls?.invoke()?.poke()
            return
        }

        if (useScript()) {
            // Coalesce bursts (high polling-rate mice) into one JS call per looper pass.
            pendingDx += mx
            pendingDy += my
            if (!flushScheduled) {
                flushScheduled = true
                main.post(flushRunnable)
            }
        } else {
            val action = if (androidButtons != 0) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_HOVER_MOVE
            dispatchNative(action)
        }
    }

    private fun flushMove() {
        flushScheduled = false
        val dx = pendingDx
        val dy = pendingDy
        pendingDx = 0f
        pendingDy = 0f
        if (dx == 0f && dy == 0f) return
        js("window.__arb&&__arb.move($dx,$dy,$cx,$cy)")
    }

    /** Set while the native Boosteroid stream runs: input goes to it instead of the WebView. */
    @Volatile
    var native: dev.silas.arboosteroid.boost.NativeBoosteroid? = null

    private fun nativeTarget(): dev.silas.arboosteroid.boost.NativeBoosteroid? =
        native?.takeIf { it.streaming && modal?.invoke() == null }

    /** Topmost glasses overlay (menu, region select, ask card) that takes clicks instead of the page. */
    var modal: (() -> android.view.View?)? = null
    private var modalDownTime = 0L
    private var modalHeld = false

    fun cursorPosition(): Pair<Float, Float> = cx to cy

    private fun dispatchModal(view: android.view.View, action: Int) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) modalDownTime = now
        val ev = MotionEvent.obtain(modalDownTime, now, action, cx, cy, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        view.dispatchTouchEvent(ev)
        ev.recycle()
    }

    /** Clicks while a modal overlay is shown: left = touch on it, right = cancel. */
    private fun routeToModal(domButton: Int, down: Boolean): Boolean {
        val view = modal?.invoke() ?: return false
        if (domButton == 2) {
            if (down) (view as? ModalOverlay)?.cancel()
            return true
        }
        if (domButton != 0) return true
        if (down) {
            modalHeld = true
            dispatchModal(view, MotionEvent.ACTION_DOWN)
        } else if (modalHeld) {
            modalHeld = false
            dispatchModal(view, MotionEvent.ACTION_UP)
        }
        return true
    }

    /** Set while a video plays on the glasses: clicks go to its controls instead of the page. */
    var videoControls: (() -> VideoOverlay?)? = null
    private var videoDownTime = 0L

    private fun routeToVideo(down: Boolean): Boolean {
        val overlay = videoControls?.invoke() ?: return false
        if (state.videoTitle == null) return false
        if (down && overlay.visibility != android.view.View.VISIBLE) {
            overlay.poke() // first click only reveals the controls
            videoDownTime = -1
            return true
        }
        if (!down && videoDownTime == -1L) {
            videoDownTime = 0
            return true
        }
        overlay.poke()
        val now = SystemClock.uptimeMillis()
        if (down) videoDownTime = now
        val ev = MotionEvent.obtain(videoDownTime, now, if (down) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP, cx, cy, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        overlay.dispatchTouchEvent(ev)
        ev.recycle()
        return true
    }

    /** [domButton]: 0 = left, 1 = middle, 2 = right. */
    fun button(domButton: Int, down: Boolean) {
        if (countInput) inputEvents++
        if (routeToModal(domButton, down)) return
        nativeTarget()?.let { it.mouseButton(domButton, down); return }
        if (routeToVideo(down)) return
        val wv = webView ?: return
        if (flushScheduled) {
            main.removeCallbacks(flushRunnable)
            flushMove()
        }
        if (useScript() || !nativeButtonsAvailable) {
            js("window.__arb&&__arb.button($domButton,$down,$cx,$cy)")
            return
        }
        val bit = when (domButton) {
            0 -> MotionEvent.BUTTON_PRIMARY
            1 -> MotionEvent.BUTTON_TERTIARY
            else -> MotionEvent.BUTTON_SECONDARY
        }
        if (down) {
            val wasUp = androidButtons == 0
            androidButtons = androidButtons or bit
            if (wasUp) {
                downTime = SystemClock.uptimeMillis()
                dispatchNative(MotionEvent.ACTION_DOWN)
            }
            dispatchNative(MotionEvent.ACTION_BUTTON_PRESS, actionButton = bit)
        } else {
            androidButtons = androidButtons and bit.inv()
            dispatchNative(MotionEvent.ACTION_BUTTON_RELEASE, actionButton = bit)
            if (androidButtons == 0) dispatchNative(MotionEvent.ACTION_UP)
        }
        if (!wv.hasFocus()) wv.requestFocus()
    }

    fun click(domButton: Int) {
        button(domButton, true)
        button(domButton, false)
    }

    /** Android convention: positive [vertical] = scroll up. */
    fun scroll(vertical: Float, horizontal: Float) {
        nativeTarget()?.let { it.wheel(vertical); return }
        if (webView == null) return
        if (useScript()) {
            js("window.__arb&&__arb.wheel(${-horizontal * 100f},${-vertical * 100f},$cx,$cy)")
        } else {
            dispatchNative(MotionEvent.ACTION_SCROLL, vScroll = vertical, hScroll = horizontal)
        }
    }

    private fun dispatchNative(action: Int, actionButton: Int = 0, vScroll: Float = 0f, hScroll: Float = 0f) {
        val wv = webView ?: return
        val now = SystemClock.uptimeMillis()
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            },
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = cx
                y = cy
                pressure = if (androidButtons != 0) 1f else 0f
                size = 1f
                if (vScroll != 0f) setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)
                if (hScroll != 0f) setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll)
            },
        )
        val event = MotionEvent.obtain(
            if (androidButtons != 0 || action == MotionEvent.ACTION_UP) downTime else now,
            now, action, 1, props, coords,
            0, androidButtons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        if (actionButton != 0) runCatching { setActionButton?.invoke(event, actionButton) }
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_MOVE -> wv.dispatchTouchEvent(event)
            else -> wv.dispatchGenericMotionEvent(event)
        }
        event.recycle()
    }

    private fun js(code: String) {
        webView?.evaluateJavascript(code, null)
    }

    /** Events from a physical mouse while the phone holds pointer capture. */
    fun handleCapturedEvent(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) {
            if (!warnedSource) {
                warnedSource = true
                state.log("captured event from unsupported source 0x${Integer.toHexString(event.source)}")
            }
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE,
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP,
            -> {
                var dx = event.x
                var dy = event.y
                for (i in 0 until event.historySize) {
                    dx += event.getHistoricalX(i)
                    dy += event.getHistoricalY(i)
                }
                if (dx != 0f || dy != 0f) moveRelative(dx, dy)
            }

            MotionEvent.ACTION_BUTTON_PRESS -> domButton(event.actionButton)?.let { button(it, true) }
            MotionEvent.ACTION_BUTTON_RELEASE -> domButton(event.actionButton)?.let { button(it, false) }
            MotionEvent.ACTION_SCROLL -> scroll(
                event.getAxisValue(MotionEvent.AXIS_VSCROLL),
                event.getAxisValue(MotionEvent.AXIS_HSCROLL),
            )
        }
        return true
    }

    private fun domButton(androidButton: Int): Int? = when (androidButton) {
        MotionEvent.BUTTON_PRIMARY -> 0
        MotionEvent.BUTTON_TERTIARY -> 1
        MotionEvent.BUTTON_SECONDARY -> 2
        else -> null
    }

    // ------------------------------------------------------------- keyboard

    fun key(event: KeyEvent) {
        if (countInput) inputEvents++
        modal?.invoke()?.let { view ->
            if (event.action == KeyEvent.ACTION_UP) when (event.keyCode) {
                KeyEvent.KEYCODE_ESCAPE -> (view as? ModalOverlay)?.cancel()
                KeyEvent.KEYCODE_ENTER -> (view as? ModalOverlay)?.confirm()
            }
            return
        }
        nativeTarget()?.let { it.key(event); return }
        val wv = webView ?: return
        if (!wv.hasFocus()) wv.requestFocus()
        wv.dispatchKeyEvent(KeyEvent(event))
    }

    private var holding = false

    /**
     * Holds a key like a physical keyboard would: ACTION_DOWN, auto-repeats every 50 ms
     * after 400 ms, then ACTION_UP after [durationMs]. Events are native, so the page
     * sees trusted key events.
     */
    fun holdKey(keyCode: Int, durationMs: Long = 2000) {
        if (holding || webView == null) return
        holding = true
        val downTime = SystemClock.uptimeMillis()
        key(KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, keyCode, 0))
        var repeat = 0
        val repeater = object : Runnable {
            override fun run() {
                val now = SystemClock.uptimeMillis()
                if (now - downTime >= durationMs) {
                    key(KeyEvent(downTime, now, KeyEvent.ACTION_UP, keyCode, 0))
                    holding = false
                    return
                }
                repeat++
                key(KeyEvent(downTime, now, KeyEvent.ACTION_DOWN, keyCode, repeat))
                main.postDelayed(this, 50)
            }
        }
        main.postDelayed(repeater, 400)
    }

    fun pressKey(keyCode: Int, metaState: Int = 0) {
        val now = SystemClock.uptimeMillis()
        key(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, metaState))
        key(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, metaState))
    }

    /** Types text as key events (works for login fields and in-game chat). */
    fun typeText(text: String) {
        if (text.isEmpty()) return
        nativeTarget()?.let { it.typeText(text); return }
        val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray())
        if (events != null) {
            events.forEach { key(it) }
        } else {
            // Characters without a key mapping (e.g. emoji): send as a single character event.
            @Suppress("DEPRECATION")
            key(KeyEvent(SystemClock.uptimeMillis(), text, KeyCharacterMap.VIRTUAL_KEYBOARD, 0))
        }
    }
}
