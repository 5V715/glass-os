package dev.silas.arboosteroid

import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Modifier
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.layout.fillMaxSize

class MainActivity : ComponentActivity(), GlassesControls {
    private val state = AppState()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var displayManager: DisplayManager
    private lateinit var bridge: InputBridge
    private lateinit var jsBridge: JsBridge
    private lateinit var captureView: CaptureView
    private lateinit var keyboardSink: KeyboardSinkView
    private lateinit var inputMonitor: PhysicalInputMonitor

    private var presentation: GlassesPresentation? = null
    private lateinit var video: VideoController

    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) video.open(uri)
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshDisplay()
        override fun onDisplayRemoved(displayId: Int) = refreshDisplay()
        override fun onDisplayChanged(displayId: Int) = refreshDisplay()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        state.load(this)
        state.services.addAll(ServiceStore.load(this))
        HomePage.services = state.services.toList()

        displayManager = getSystemService(DisplayManager::class.java)
        bridge = InputBridge(state)
        video = VideoController(this, state)
        video.loadRecents()
        jsBridge = JsBridge(state) { locked -> bridge.onPointerLockChanged(locked) }

        captureView = CaptureView(this).apply {
            onCapturedEvent = bridge::handleCapturedEvent
            onCaptureChanged = { has ->
                state.captureActive = has
                state.log("mouse capture: $has")
            }
        }
        keyboardSink = KeyboardSinkView(this, bridge)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    ControlScreen(state, bridge, this@MainActivity)
                }
            }
        }
        // Tiny invisible helper views outside the Compose tree.
        addContentView(captureView, ViewGroup.LayoutParams(1, 1))
        addContentView(keyboardSink, ViewGroup.LayoutParams(1, 1))

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = presentation?.webView
                if (wv != null && wv.canGoBack()) wv.goBack() else moveTaskToBack(true)
            }
        })

        inputMonitor = PhysicalInputMonitor(this, state)
        inputMonitor.start()
        displayManager.registerDisplayListener(displayListener, mainHandler)
        refreshDisplay()
    }

    override fun onPause() {
        super.onPause()
        state.save(this)
    }

    override fun onDestroy() {
        displayManager.unregisterDisplayListener(displayListener)
        inputMonitor.stop()
        closePresentation()
        video.release()
        super.onDestroy()
    }

    // ------------------------------------------------------------- display

    private fun refreshDisplay() {
        val display = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
        val current = presentation
        if (current != null && display != null && current.display.displayId == display.displayId) {
            state.displayInfo = describe(display)
            return
        }
        closePresentation()
        if (display == null) {
            state.displayInfo = null
            state.log("no external display")
            return
        }
        val p = GlassesPresentation(this, display)
        try {
            p.show()
        } catch (e: WindowManager.InvalidDisplayException) {
            state.log("cannot show on display ${display.displayId}: ${e.message}")
            return
        }
        presentation = p
        state.displayInfo = describe(display)
        state.log("glasses connected: ${state.displayInfo}")

        jsBridge.fakePointerLockEnabled = state.fakePointerLock
        WebViewSetup.configure(p.webView, state, jsBridge)
        bridge.attach(p.webView, p.cursor)
        video.attach(p)
        p.webView.loadUrl(HomePage.URL)
    }

    private fun describe(display: android.view.Display): String {
        val mode = display.mode
        return "${display.name} ${mode.physicalWidth}×${mode.physicalHeight} @${mode.refreshRate.toInt()} Hz"
    }

    private fun closePresentation() {
        val p = presentation ?: return
        presentation = null
        video.attach(null)
        bridge.detach()
        state.pointerLocked = false
        runCatching { p.webView.destroy() }
        runCatching { p.dismiss() }
    }

    // ------------------------------------------------------------ keyboard

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (bridge.hasTarget && isPhysicalKeyboard(event)) {
            // Right Ctrl releases mouse capture (like a VM host key).
            if (event.keyCode == KeyEvent.KEYCODE_CTRL_RIGHT && state.captureActive) {
                if (event.action == KeyEvent.ACTION_UP) stopCapture()
                return true
            }
            // While the URL field has focus and the mouse isn't captured, let the phone UI have the keys.
            if (state.captureActive || !state.phoneNeedsKeyboard) {
                bridge.key(event)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isPhysicalKeyboard(event: KeyEvent): Boolean {
        val device = event.device ?: return false
        return !device.isVirtual && device.isExternal &&
            device.supportsSource(InputDevice.SOURCE_KEYBOARD) &&
            device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
    }

    // ------------------------------------------------------ GlassesControls

    override fun loadUrl(url: String) {
        presentation?.webView?.loadUrl(url)
    }

    override fun showHome() = loadUrl(HomePage.URL)

    override fun navigate(input: String) {
        val url = ServiceStore.resolveInput(input) ?: return
        state.log("go to $url")
        loadUrl(url)
    }

    override fun saveCurrentAsService() {
        val wv = presentation?.webView ?: return
        val url = wv.url ?: return
        if (HomePage.isHome(url)) return
        val name = wv.title?.takeIf { it.isNotBlank() && !it.startsWith("http") }
            ?: Uri.parse(url).host.orEmpty()
        // Opens the dialog prefilled so the name can be tidied before saving.
        state.editingService = Service(ServiceStore.newId(), name.take(40), url)
    }

    override fun openService(service: Service) {
        state.log("open ${service.name} on glasses")
        loadUrl(service.url)
    }

    override fun signIn(service: Service) {
        if (state.captureActive) stopCapture()
        state.signInService = service
    }

    override fun finishSignIn(openOnGlasses: Boolean) {
        val service = state.signInService ?: return
        state.signInService = null
        CookieManager.getInstance().flush()
        if (openOnGlasses) openService(service)
    }

    override fun saveService(service: Service) {
        val index = state.services.indexOfFirst { it.id == service.id }
        if (index >= 0) state.services[index] = service else state.services.add(service)
        servicesChanged()
    }

    override fun deleteService(service: Service) {
        state.services.removeAll { it.id == service.id }
        servicesChanged()
    }

    private fun servicesChanged() {
        ServiceStore.save(this, state.services)
        HomePage.services = state.services.toList()
        // Refresh the launcher if it's currently on the glasses.
        val wv = presentation?.webView
        if (wv != null && HomePage.isHome(wv.url)) wv.reload()
    }

    override fun reload() {
        presentation?.webView?.reload()
    }

    override fun goBack() {
        presentation?.webView?.let { if (it.canGoBack()) it.goBack() }
    }

    override fun startCapture() {
        captureView.startCapture()
    }

    override fun stopCapture() {
        captureView.stopCapture()
    }

    override fun toggleSoftKeyboard() {
        val imeVisible = ViewCompat.getRootWindowInsets(window.decorView)
            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        if (imeVisible) keyboardSink.hideKeyboard() else keyboardSink.post { keyboardSink.showKeyboard() }
    }

    override fun pickVideo() = videoPicker.launch(arrayOf("video/*"))
    override fun playRecent(recent: RecentVideo) = video.playRecent(recent)
    override fun videoTogglePlay() = video.togglePlay()
    override fun videoSeekBy(deltaMs: Long) = video.seekBy(deltaMs)
    override fun videoSeekTo(positionMs: Long) = video.seekTo(positionMs)
    override fun videoCycleAudio() = video.cycleAudio()
    override fun videoCycleSubtitles() = video.cycleSubtitles()
    override fun videoStop() = video.stop()
    override fun videoPositionMs(): Long = video.positionMs
    override fun videoDurationMs(): Long = video.durationMs

    override fun webSettingsChanged() {
        val wv = presentation?.webView ?: return
        jsBridge.fakePointerLockEnabled = state.fakePointerLock
        WebViewSetup.applyUserAgent(wv, state)
        state.save(this)
        wv.reload()
    }
}
