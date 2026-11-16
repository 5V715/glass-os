package dev.silas.arboosteroid

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager

/** Invisible view that holds pointer capture for a physical mouse. */
class CaptureView(context: Context) : View(context) {
    var onCapturedEvent: ((MotionEvent) -> Boolean)? = null
    var onCaptureChanged: ((Boolean) -> Unit)? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun startCapture() {
        requestFocus()
        requestPointerCapture()
    }

    fun stopCapture() = releasePointerCapture()

    override fun onCapturedPointerEvent(event: MotionEvent): Boolean =
        onCapturedEvent?.invoke(event) ?: false

    override fun onPointerCaptureChange(hasCapture: Boolean) {
        onCaptureChanged?.invoke(hasCapture)
    }
}

/**
 * Invisible text-editor view: opens the soft keyboard and turns whatever the
 * IME produces into key events for the glasses. The input type disables
 * suggestions so most IMEs commit characters directly; composing text is
 * diffed as a fallback.
 */
class KeyboardSinkView(context: Context, private val bridge: InputBridge) : View(context) {
    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    private val imm get() = context.getSystemService(InputMethodManager::class.java)

    fun showKeyboard() {
        requestFocus()
        imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hideKeyboard() {
        imm.hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_ACTION_NONE
        return SinkConnection()
    }

    private inner class SinkConnection : BaseInputConnection(this@KeyboardSinkView, false) {
        private var composing = ""

        private fun replaceComposing(newText: String) {
            val common = composing.commonPrefixWith(newText).length
            repeat(composing.length - common) { bridge.pressKey(KeyEvent.KEYCODE_DEL) }
            bridge.typeText(newText.substring(common))
            composing = newText
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            replaceComposing(text.toString())
            composing = ""
            return true
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            replaceComposing(text.toString())
            return true
        }

        override fun finishComposingText(): Boolean {
            composing = ""
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            repeat(beforeLength) { bridge.pressKey(KeyEvent.KEYCODE_DEL) }
            repeat(afterLength) { bridge.pressKey(KeyEvent.KEYCODE_FORWARD_DEL) }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            bridge.key(event)
            return true
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            bridge.pressKey(KeyEvent.KEYCODE_ENTER)
            return true
        }
    }
}

/** Tracks whether a physical mouse and/or keyboard is connected. */
class PhysicalInputMonitor(context: Context, private val state: AppState) : InputManager.InputDeviceListener {
    private val inputManager = context.getSystemService(InputManager::class.java)

    fun start() {
        inputManager.registerInputDeviceListener(this, Handler(Looper.getMainLooper()))
        refresh()
    }

    fun stop() = inputManager.unregisterInputDeviceListener(this)

    override fun onInputDeviceAdded(deviceId: Int) = refresh()
    override fun onInputDeviceRemoved(deviceId: Int) = refresh()
    override fun onInputDeviceChanged(deviceId: Int) = refresh()

    private fun refresh() {
        val devices = inputManager.inputDeviceIds.toList().mapNotNull { inputManager.getInputDevice(it) }
            .filter { !it.isVirtual && it.isExternalCompat() }
        val mice = devices.filter { it.supportsSource(InputDevice.SOURCE_MOUSE) }
        val keyboards = devices.filter {
            it.supportsSource(InputDevice.SOURCE_KEYBOARD) &&
                it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
        }
        val mouse = mice.isNotEmpty()
        val keyboard = keyboards.isNotEmpty()
        val summary = (mice + keyboards).distinctBy { it.id }.joinToString { it.name }.ifEmpty { "none" }
        if (mouse != state.physicalMouse || keyboard != state.physicalKeyboard || summary != state.physicalDevicesSummary) {
            state.physicalMouse = mouse
            state.physicalKeyboard = keyboard
            state.physicalDevicesSummary = summary
            state.log("input devices: mouse=$mouse keyboard=$keyboard ($summary)")
        }
    }
}

/** InputDevice.isExternal is public only from API 29 – which is our minSdk. */
private fun InputDevice.isExternalCompat(): Boolean = isExternal
