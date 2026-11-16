package dev.silas.arboosteroid

import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.WebView
import kotlin.math.abs

/**
 * Forwards a Bluetooth/USB controller connected to the phone to the glasses.
 *
 * 1. Native: the raw events are dispatched into the WebView so Chromium's own
 *    Gamepad API implementation can pick them up.
 * 2. Fallback: the controller state is mapped to the W3C "standard" layout and
 *    pushed to the JS shim, which exposes it as a virtual gamepad when the
 *    WebView reports no real one.
 */
class GamepadBridge(private val state: AppState) {
    private val main = Handler(Looper.getMainLooper())
    private var webView: WebView? = null

    private val buttons = FloatArray(17)
    private val axes = FloatArray(4)
    private var deviceName = "Gamepad"
    private var pushScheduled = false
    private val pushRunnable = Runnable { push() }

    fun attach(webView: WebView?) {
        this.webView = webView
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (!isGamepad(event.source) && !KeyEvent.isGamepadButton(event.keyCode)) return false
        val wv = webView ?: return false
        event.device?.name?.let { deviceName = it }
        wv.dispatchKeyEvent(event)
        val index = buttonIndex(event.keyCode)
        if (index != null && event.repeatCount == 0) {
            buttons[index] = if (event.action == KeyEvent.ACTION_DOWN) 1f else 0f
            schedulePush()
        }
        noteActive()
        return true
    }

    fun handleMotion(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.actionMasked != MotionEvent.ACTION_MOVE) return false
        val wv = webView ?: return false
        event.device?.name?.let { deviceName = it }
        wv.dispatchGenericMotionEvent(event)

        axes[0] = axis(event, MotionEvent.AXIS_X)
        axes[1] = axis(event, MotionEvent.AXIS_Y)
        // Right stick is Z/RZ on most controllers, RX/RY on some.
        val rx = axis(event, MotionEvent.AXIS_Z)
        val ry = axis(event, MotionEvent.AXIS_RZ)
        axes[2] = if (rx != 0f || ry != 0f) rx else axis(event, MotionEvent.AXIS_RX)
        axes[3] = if (rx != 0f || ry != 0f) ry else axis(event, MotionEvent.AXIS_RY)

        buttons[6] = maxOf(axis(event, MotionEvent.AXIS_LTRIGGER), axis(event, MotionEvent.AXIS_BRAKE))
        buttons[7] = maxOf(axis(event, MotionEvent.AXIS_RTRIGGER), axis(event, MotionEvent.AXIS_GAS))

        // D-pad reported as a hat on many controllers.
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        if (event.device?.getMotionRange(MotionEvent.AXIS_HAT_X) != null) {
            buttons[14] = if (hatX < -0.5f) 1f else 0f
            buttons[15] = if (hatX > 0.5f) 1f else 0f
            buttons[12] = if (hatY < -0.5f) 1f else 0f
            buttons[13] = if (hatY > 0.5f) 1f else 0f
        }
        schedulePush()
        noteActive()
        return true
    }

    private fun axis(event: MotionEvent, axis: Int): Float {
        val range = event.device?.getMotionRange(axis, event.source) ?: return 0f
        val value = event.getAxisValue(axis)
        return if (abs(value) > range.flat) value else 0f
    }

    private fun schedulePush() {
        if (pushScheduled) return
        pushScheduled = true
        main.post(pushRunnable)
    }

    private fun push() {
        pushScheduled = false
        val wv = webView ?: return
        val id = deviceName.replace("\\", "").replace("'", "") + " (STANDARD GAMEPAD)"
        val b = buttons.joinToString(",")
        val a = axes.joinToString(",")
        wv.evaluateJavascript("window.__arbPad&&__arbPad('$id',[$b],[$a])", null)
    }

    private fun noteActive() {
        if (!state.gamepadActive) {
            state.gamepadActive = true
            state.log("controller input: $deviceName")
        }
    }

    private fun isGamepad(source: Int): Boolean =
        (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    /** Android keycode → W3C standard gamepad button index. */
    private fun buttonIndex(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> 0
        KeyEvent.KEYCODE_BUTTON_B -> 1
        KeyEvent.KEYCODE_BUTTON_X -> 2
        KeyEvent.KEYCODE_BUTTON_Y -> 3
        KeyEvent.KEYCODE_BUTTON_L1 -> 4
        KeyEvent.KEYCODE_BUTTON_R1 -> 5
        KeyEvent.KEYCODE_BUTTON_L2 -> 6
        KeyEvent.KEYCODE_BUTTON_R2 -> 7
        KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BACK -> 8
        KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> 9
        KeyEvent.KEYCODE_BUTTON_THUMBL -> 10
        KeyEvent.KEYCODE_BUTTON_THUMBR -> 11
        KeyEvent.KEYCODE_DPAD_UP -> 12
        KeyEvent.KEYCODE_DPAD_DOWN -> 13
        KeyEvent.KEYCODE_DPAD_LEFT -> 14
        KeyEvent.KEYCODE_DPAD_RIGHT -> 15
        KeyEvent.KEYCODE_BUTTON_MODE -> 16
        else -> null
    }
}
