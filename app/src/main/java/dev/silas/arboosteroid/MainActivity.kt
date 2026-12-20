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
import androidx.lifecycle.lifecycleScope
import dev.silas.arboosteroid.jellyfin.JellyfinRepo
import dev.silas.arboosteroid.jellyfin.OfflineItem
import kotlinx.coroutines.launch
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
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
    private lateinit var gamepad: GamepadBridge
    private lateinit var debugMonitor: DebugMonitor
    private lateinit var assist: GlassAssist
    private lateinit var native: dev.silas.arboosteroid.boost.NativeBoosteroid
    private val nativeSurfaceCallback = object : android.view.SurfaceHolder.Callback {
        override fun surfaceCreated(holder: android.view.SurfaceHolder) = native.setSurface(holder.surface)
        override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) {}
        override fun surfaceDestroyed(holder: android.view.SurfaceHolder) = native.setSurface(null)
    }
    private var afterMicPermission: (() -> Unit)? = null

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        state.log("microphone permission: $granted")
        val next = afterMicPermission
        afterMicPermission = null
        if (granted) next?.invoke()
    }
    override lateinit var jellyfin: JellyfinRepo
    private var currentUaMode = UaMode.DEFAULT

    private val calendarPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        state.log("calendar permission: $granted")
        applyCalendarSetting(granted)
    }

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
        dev.silas.arboosteroid.boost.BoostAuth.load(this)
        state.boostSignedIn = dev.silas.arboosteroid.boost.BoostAuth.available
        native = dev.silas.arboosteroid.boost.NativeBoosteroid(object : dev.silas.arboosteroid.boost.NativeListener {
            override fun onPhase(phase: dev.silas.arboosteroid.boost.NativeBoosteroid.Phase, message: String) {
                state.boostPhase = phase.name
                state.boostMessage = message
                updateNativeView(phase, message)
                if (phase != dev.silas.arboosteroid.boost.NativeBoosteroid.Phase.QUEUED) {
                    state.boostQueuePosition = null
                    state.boostQueueEta = null
                }
            }

            override fun onQueue(position: Int, etaSeconds: Int) {
                state.boostQueuePosition = position
                state.boostQueueEta = etaSeconds
            }

            override fun onStreamingChanged(streaming: Boolean) = showNativeStream(streaming)

            override fun log(message: String) = state.log(message)
        })
        state.services.addAll(ServiceStore.load(this))
        HomePage.services = state.services.toList()

        displayManager = getSystemService(DisplayManager::class.java)
        bridge = InputBridge(state)
        video = VideoController(this, state)
        video.loadRecents()
        gamepad = GamepadBridge(state)
        debugMonitor = DebugMonitor(applicationContext, state).also { m ->
            m.inputCounter = { bridge.inputEvents }
            m.onRunning = { bridge.countInput = it }
            m.videoStats = { video.debugStats() }
        }
        jellyfin = JellyfinRepo(this) { state.log(it) }
        HomePage.offlineProvider = { offlineEntries() }
        NotificationBus.listener = { n ->
            if (state.glassNotifications) presentation?.notifications?.show(n, state.notificationText)
        }
        HomePage.library = dev.silas.arboosteroid.jellyfin.GlassesLibrary(applicationContext, jellyfin)
        HomePage.libraryAvailable = { jellyfin.session != null }
        bridge.videoControls = { video.overlay }
        video.upNextProvider = { state.playQueue.firstOrNull()?.title }
        video.onNext = { playNextInQueue() }
        video.onEnded = { playNextInQueue() }
        applySearchEngine()
        if (state.showCalendar) applyCalendarSetting(CalendarSource.hasPermission(this))
        jsBridge = JsBridge(state) { locked -> bridge.onPointerLockChanged(locked) }
        assist = GlassAssist(applicationContext, state, bridge).also { a ->
            a.requestMicPermission = { onGranted ->
                if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    onGranted()
                } else {
                    afterMicPermission = onGranted
                    micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                }
            }
        }
        bridge.modal = { assist.modal() }
        WebViewSetup.pageFinishedListener = { url -> assist.onPageFinished(url) }
        jsBridge.onContextMenu = { prevented, href -> assist.onPageContextMenu(prevented, href) }
        jsBridge.onVoice = { target ->
            // Voice search from the glasses Home page.
            if (target == "search" && HomePage.isLocalPage(presentation?.webView?.url)) {
                val wv = presentation?.webView
                assist.listen(
                    "Voice search",
                    onPartial = { text -> wv?.evaluateJavascript("window.__arbVoice&&__arbVoice(${org.json.JSONObject.quote(text)})", null) },
                    onFinal = { text ->
                        val arg = if (text != null) org.json.JSONObject.quote(text) else "null"
                        wv?.evaluateJavascript("window.__arbVoice&&__arbVoice($arg, ${text != null})", null)
                    },
                )
            }
        }
        jsBridge.onJellyfin = { op, a, b ->
            if (HomePage.isLocalPage(presentation?.webView?.url)) jellyfinOp(op, a, b)
        }
        jsBridge.onQueue = { op, kind, id ->
            if (HomePage.isLocalPage(presentation?.webView?.url)) queueOp(op, kind, id)
        }
        jsBridge.onPlayOffline = { kind, id ->
            // Only the app's own pages (Home / Offline) may start playback.
            if (HomePage.isLocalPage(presentation?.webView?.url)) playFromGlasses(kind, id)
        }

        captureView = CaptureView(this).apply {
            onCapturedEvent = bridge::handleCapturedEvent
            onCaptureChanged = { has ->
                state.captureActive = has
                state.log("mouse capture: $has")
            }
        }
        keyboardSink = KeyboardSinkView(this, bridge)

        setContent {
            MaterialTheme(colorScheme = appColorScheme(), typography = appTypography()) {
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
        native.release()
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
            updateModes(display)
            return
        }
        closePresentation()
        if (display == null) {
            if (state.phoneDimmed) setPhoneDimmed(false, false)
            state.displayInfo = null
            state.displayModes.clear()
            state.log("no external display")
            return
        }
        updateModes(display)
        val p = GlassesPresentation(this, display, state.preferredModeId)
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
        gamepad.attach(p.webView)
        video.attach(p)
        debugMonitor.attach(p)
        assist.presentation = p
        p.nativeSurface.holder.addCallback(nativeSurfaceCallback)
        updateNativeView(native.phase, state.boostMessage)
        currentUaMode = UaMode.DEFAULT
        p.webView.loadUrl(HomePage.URL)
    }

    private fun updateModes(display: android.view.Display) {
        val active = display.mode.modeId
        val modes = display.supportedModes
            .map { ModeInfo(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate, it.modeId == active) }
            .sortedWith(compareByDescending<ModeInfo> { it.width * it.height }.thenByDescending { it.refreshRate })
        if (modes != state.displayModes.toList()) {
            state.displayModes.clear()
            state.displayModes.addAll(modes)
            state.log("display modes: " + modes.joinToString { it.label })
        }
        // Mode ids are per connection, so the preference is stored as "WxH@Hz".
        state.preferredModeId = modes.firstOrNull { modeKey(it) == state.preferredModeKey }?.id ?: 0
    }

    private fun modeKey(m: ModeInfo) = "${m.width}x${m.height}@${Math.round(m.refreshRate)}"

    override fun setDisplayMode(modeId: Int) {
        state.preferredModeId = modeId
        state.preferredModeKey = state.displayModes.firstOrNull { it.id == modeId }?.let(::modeKey) ?: ""
        state.save(this)
        presentation?.applyMode(modeId)
        state.log("display mode → ${state.displayModes.firstOrNull { it.id == modeId }?.label ?: "automatic"}")
    }

    /**
     * Android can't power off only the built-in panel (sleep turns off external displays too),
     * so "screen off" = black UI at minimum backlight with hidden system bars. On OLED phones
     * black pixels are unlit, so this is close to off.
     */
    override fun requestPhoneDimmed(pocket: Boolean) {
        if (state.skipDimIntro) setPhoneDimmed(true, pocket) else state.dimIntro = pocket
    }

    override fun finishDimIntro(start: Boolean, dontShowAgain: Boolean) {
        val pocket = state.dimIntro ?: return
        state.dimIntro = null
        if (dontShowAgain) {
            state.skipDimIntro = true
            state.save(this)
        }
        if (start) setPhoneDimmed(true, pocket)
    }

    override fun setPhoneDimmed(dimmed: Boolean, pocket: Boolean) {
        val changed = state.phoneDimmed != dimmed || (dimmed && state.pocketMode != pocket)
        state.phoneDimmed = dimmed
        state.pocketMode = dimmed && pocket
        if (changed) window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        if (!dimmed) {
            volumeDown.clear()
            mainHandler.removeCallbacks(exitDimmed)
        }
        val lp = window.attributes
        lp.screenBrightness = if (dimmed) 0f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        if (dimmed) {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            insets.show(WindowInsetsCompat.Type.systemBars())
        }
        state.log(
            when {
                !dimmed -> "phone screen on"
                pocket -> "pocket mode (touch disabled)"
                else -> "phone screen off (touchpad active)"
            },
        )
    }

    /** Volume keys currently held while the screen is off; both held for 1 s exits. */
    private val volumeDown = mutableSetOf<Int>()
    private val exitDimmed = Runnable { setPhoneDimmed(false, false) }

    private fun handleDimmedVolume(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                volumeDown += code
                if (volumeDown.size == 2) {
                    mainHandler.postDelayed(exitDimmed, 1000)
                } else {
                    val audio = getSystemService(android.media.AudioManager::class.java)
                    audio.adjustStreamVolume(
                        android.media.AudioManager.STREAM_MUSIC,
                        if (code == KeyEvent.KEYCODE_VOLUME_UP) android.media.AudioManager.ADJUST_RAISE else android.media.AudioManager.ADJUST_LOWER,
                        0, // no on-screen volume panel
                    )
                }
            }
            KeyEvent.ACTION_UP -> {
                volumeDown -= code
                mainHandler.removeCallbacks(exitDimmed)
            }
        }
        return true
    }

    override fun setDebugOverlay(enabled: Boolean) {
        state.debugOverlay = enabled
        state.save(this)
        debugMonitor.setEnabled(enabled)
        state.log("debug overlay: $enabled")
    }

    override fun setGlassNotifications(enabled: Boolean) {
        state.notificationAccess = NotificationBus.hasAccess(this)
        if (enabled && !state.notificationAccess) {
            // Notification access is a special permission granted in system settings.
            startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        state.glassNotifications = enabled
        state.save(this)
    }

    override fun setShowCalendar(enabled: Boolean) {
        if (enabled && !CalendarSource.hasPermission(this)) {
            calendarPermission.launch(android.Manifest.permission.READ_CALENDAR)
            return
        }
        applyCalendarSetting(enabled)
    }

    private fun applyCalendarSetting(enabled: Boolean) {
        state.showCalendar = enabled
        state.save(this)
        val appContext = applicationContext
        HomePage.calendarProvider = if (enabled) ({ CalendarSource.upcoming(appContext, days = 7, limit = 14) }) else null
        HomePage.calendarRange = if (enabled) ({ from, to -> CalendarSource.range(appContext, from, to) }) else null
        val wv = presentation?.webView
        if (wv != null && HomePage.isHome(wv.url)) wv.reload()
    }

    private fun describe(display: android.view.Display): String {
        val mode = display.mode
        return "${display.name} ${mode.physicalWidth}×${mode.physicalHeight} @${mode.refreshRate.toInt()} Hz"
    }

    private fun closePresentation() {
        val p = presentation ?: return
        presentation = null
        debugMonitor.attach(null)
        assist.presentation = null
        p.nativeSurface.holder.removeCallback(nativeSurfaceCallback)
        native.setSurface(null)
        video.attach(null)
        gamepad.attach(null)
        bridge.detach()
        state.pointerLocked = false
        runCatching { p.webView.destroy() }
        runCatching { p.dismiss() }
    }

    // ------------------------------------------------------------ keyboard

    override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        if (native.streaming && isControllerSource(event.source) && native.controllerMotion(event)) return true
        if (state.videoTitle == null && gamepad.handleMotion(event)) return true
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Screen off: volume keys still change the volume (without the bright on-screen panel);
        // holding both for 1 s turns the screen back on.
        if (state.phoneDimmed && handleDimmedVolume(event)) return true
        if (native.streaming && (isControllerSource(event.source) || KeyEvent.isGamepadButton(event.keyCode)) &&
            native.controllerKey(event)
        ) return true
        if (state.signInService == null && state.videoTitle == null && gamepad.handleKey(event)) return true
        if (state.videoTitle != null && handleVideoKey(event)) return true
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

    /** Keyboard and controller shortcuts while a video plays on the glasses. */
    private fun handleVideoKey(event: KeyEvent): Boolean {
        if (state.phoneNeedsKeyboard) return false
        val handled = when (event.keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B,
            -> true
            else -> false
        }
        if (event.action == KeyEvent.ACTION_DOWN) video.showOsd()
        if (!handled) return false
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> video.togglePlay()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_MEDIA_REWIND -> video.seekBy(-10_000)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> video.seekBy(30_000)
            KeyEvent.KEYCODE_BUTTON_Y -> video.cycleSubtitles()
            KeyEvent.KEYCODE_BUTTON_X -> video.cycleAudio()
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> video.stop()
        }
        return true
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

    override fun showHome() {
        useUa(UaMode.DEFAULT)
        loadUrl(HomePage.URL)
    }

    private fun useUa(mode: UaMode) {
        val wv = presentation?.webView ?: return
        if (mode == currentUaMode) return
        currentUaMode = mode
        WebViewSetup.applyUserAgent(wv, state, mode)
    }

    /** Exit game focus: release pointer lock and hold a real Esc key for 2 s (like Chrome's "hold Esc to exit"). */
    override fun escapeGame() {
        state.log("exit: release pointer lock + hold Esc for 2 s")
        presentation?.webView?.evaluateJavascript("window.__arb&&__arb.escape()", null)
        bridge.holdKey(KeyEvent.KEYCODE_ESCAPE, 2000)
    }

    private fun isControllerSource(source: Int): Boolean =
        (source and android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD ||
            (source and android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK

    /** Shows the native video surface on the glasses (instead of the web page) while streaming. */
    private fun showNativeStream(streaming: Boolean) {
        state.boostStreaming = streaming
        bridge.native = if (streaming) native else null
        updateNativeView(native.phase, state.boostMessage)
    }

    /**
     * The glasses show the web page until the stream connects; from then on the video
     * surface (black, with a status line until the first frames) and no cursor.
     */
    private fun updateNativeView(phase: dev.silas.arboosteroid.boost.NativeBoosteroid.Phase, message: String) {
        val p = presentation ?: return
        val onSurface = phase == dev.silas.arboosteroid.boost.NativeBoosteroid.Phase.CONNECTING ||
            phase == dev.silas.arboosteroid.boost.NativeBoosteroid.Phase.STREAMING
        val gone = android.view.View.GONE
        val visible = android.view.View.VISIBLE
        p.nativeSurface.visibility = if (onSurface) visible else gone
        p.webView.visibility = if (onSurface) android.view.View.INVISIBLE else visible
        p.cursor.visibility = if (onSurface) android.view.View.INVISIBLE else visible
        p.nativeStatus.visibility =
            if (phase == dev.silas.arboosteroid.boost.NativeBoosteroid.Phase.CONNECTING) visible else gone
        p.nativeStatus.text = message
        if (onSurface) {
            p.nativeStatus.bringToFront()
            p.cursor.bringToFront()
        }
    }

    override fun boostLoadGames() {
        state.boostGamesError = null
        native.loadGames { games, error ->
            if (games != null) state.boostGames = games
            state.boostGamesError = error ?: if (games.isNullOrEmpty()) "No installed games found in your Boosteroid library." else null
        }
    }

    override fun boostPlay(game: dev.silas.arboosteroid.boost.BoostGame) {
        val p = presentation
        if (p == null) {
            state.boostMessage = "Connect the glasses first."
            return
        }
        val mode = p.display.mode
        native.play(game, mode.physicalWidth, mode.physicalHeight)
    }

    override fun boostStop() {
        native.stop()
    }

    override fun boostForgetSession() {
        native.stop(silent = true)
        dev.silas.arboosteroid.boost.BoostAuth.clear(this)
        state.boostSignedIn = false
        state.boostGames = emptyList()
    }

    override fun voiceSearch() {
        if (presentation == null) return
        assist.listen("Search or address") { text -> if (text != null) navigate(text) }
    }

    override fun askAboutScreen() = assist.startAsk()

    override fun navigate(input: String) {
        val url = ServiceStore.resolveInput(input) ?: return
        state.log("go to $url")
        useUa(UaMode.DEFAULT)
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
        if (state.videoTitle != null) video.stop()
        useUa(service.userAgent)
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
        if (index >= 0 && Favicons.hostOf(state.services[index].url) != Favicons.hostOf(service.url)) {
            Favicons.forget(this, state.services[index].url)
        }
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

    /** Snapshot of downloaded/recent videos for the glasses offline library (IO thread). */
    private fun offlineEntries(): List<HomePage.OfflineEntry> {
        val done = jellyfin.items.toList().filter { it.status == OfflineItem.Status.DONE }
        fun entry(i: OfflineItem, group: String) = HomePage.OfflineEntry(
            id = i.id,
            title = if (i.type == "Episode") i.label else i.name,
            subtitle = if (i.type == "Episode") i.seriesName.orEmpty() else if (i.played) "Watched" else "Movie",
            group = group,
            coverId = i.id,
            fallbackCoverId = i.seriesId,
            progress = i.progressFraction,
            wide = i.type == "Episode",
            kind = "jellyfin",
        )
        val continueWatching = done.filter { it.positionTicks > 0 }.map { entry(it, "Continue watching") }
        val movies = done.filter { it.type != "Episode" && it.positionTicks == 0L }.sortedBy { it.name }.map { entry(it, "Movies") }
        val series = done.filter { it.type == "Episode" && it.positionTicks == 0L }
            .sortedWith(compareBy({ it.seriesName }, { it.season ?: 0 }, { it.episode ?: 0 }))
            .map { entry(it, it.seriesName ?: "Series") }
        val local = state.recentVideos.toList().map {
            HomePage.OfflineEntry(
                id = it.uri, title = it.name,
                subtitle = if (it.positionMs > 5_000) "Resume at ${VideoController.formatTime(it.positionMs)}" else "Local video",
                group = "Local videos", coverId = "", fallbackCoverId = null,
                progress = if (it.durationMs > 0) it.positionMs.toFloat() / it.durationMs else 0f,
                wide = true, kind = "local",
            )
        }
        return continueWatching + movies + series + local
    }

    private fun titleOf(kind: String, id: String): String? = when (kind) {
        "jellyfin" -> jellyfin.items.firstOrNull { it.id == id }?.let {
            if (it.type == "Episode") "${it.seriesName.orEmpty()} · ${it.label}" else it.name
        }
        "local" -> state.recentVideos.firstOrNull { it.uri == id }?.name
        else -> null
    }

    /** add / remove / clear / play (start the queue) / playall (id = '|'-separated ids, replaces the queue). */
    private fun queueOp(op: String, kind: String, id: String) {
        when (op) {
            "add" -> titleOf(kind, id)?.let { t ->
                if (state.playQueue.none { it.id == id }) state.playQueue.add(QueueItem(kind, id, t))
            }
            "remove" -> state.playQueue.removeAll { it.id == id }
            "clear" -> state.playQueue.clear()
            "play" -> playNextInQueue()
            "playall" -> {
                state.playQueue.clear()
                id.split('|').filter { it.isNotBlank() }.forEach { one ->
                    titleOf(kind, one)?.let { state.playQueue.add(QueueItem(kind, one, it)) }
                }
                playNextInQueue()
            }
        }
        state.log("queue $op → ${state.playQueue.size} item(s)")
    }

    /** Download management from the glasses Library page. */
    private fun jellyfinOp(op: String, a: String, b: String) {
        val repo = jellyfin
        val s = repo.session
        when (op) {
            "download" -> if (s != null) lifecycleScope.launch {
                runCatching { repo.client.item(s, a) }.onSuccess { repo.download(it) }
                    .onFailure { state.log("download failed: ${it.message}") }
            }
            "season", "seasonUnwatched" -> if (s != null) lifecycleScope.launch {
                runCatching { repo.client.episodes(s, a, b) }.onSuccess { eps ->
                    eps.filter { !repo.isDownloaded(it.id) && (op == "season" || !it.played) }.forEach { repo.download(it) }
                }.onFailure { state.log("season download failed: ${it.message}") }
            }
            "delete", "cancel" -> repo.items.firstOrNull { it.id == a }?.let { repo.delete(it) }
            "retry" -> repo.items.firstOrNull { it.id == a }?.let { repo.retry(it) }
            "removeWatched" -> repo.deleteAll { it.played && it.status == OfflineItem.Status.DONE }
            "clearFailed" -> repo.deleteAll { it.status == OfflineItem.Status.FAILED }
        }
        state.log("library: $op ${a.take(8)}")
    }

    private fun playNextInQueue() {
        val next = state.playQueue.removeFirstOrNull() ?: return
        playFromGlasses(next.kind, next.id)
    }

    private fun playFromGlasses(kind: String, id: String) {
        when (kind) {
            "jellyfin" -> jellyfin.items.firstOrNull { it.id == id }?.let { playOffline(it) }
            "local" -> state.recentVideos.firstOrNull { it.uri == id }?.let { video.playRecent(it) }
        }
    }

    override fun setSearchEngine(name: String, custom: String) {
        state.searchEngine = name
        state.customSearch = custom
        state.save(this)
        applySearchEngine()
        val wv = presentation?.webView
        if (wv != null && HomePage.isHome(wv.url)) wv.reload()
    }

    private fun applySearchEngine() {
        ServiceStore.searchTemplate = if (state.searchEngine == "Custom" && "%s" in state.customSearch) {
            state.customSearch.trim()
        } else {
            ServiceStore.searchEngines.firstOrNull { it.first == state.searchEngine }?.second ?: ServiceStore.searchEngines.first().second
        }
    }

    override fun playOffline(item: OfflineItem) {
        val file = java.io.File(item.filePath)
        if (!file.exists()) {
            jellyfin.lastError = "File missing – delete and download again"
            return
        }
        lifecycleScope.launch {
            val start = jellyfin.resumePositionMs(item)
            val title = if (item.type == "Episode") "${item.seriesName.orEmpty()} · ${item.label}" else item.name
            video.openOffline(file, title, start) { pos, dur, event -> jellyfin.onPlayback(item.id, pos, dur, event) }
        }
    }

    override fun onResume() {
        super.onResume()
        state.notificationAccess = NotificationBus.hasAccess(this)
        jellyfin.refreshDownloads()
        jellyfin.syncPending()
    }

    override fun pickVideo() = videoPicker.launch(arrayOf("video/*"))
    override fun playRecent(recent: RecentVideo) = video.playRecent(recent)
    override fun videoTogglePlay() = video.togglePlay()
    override fun videoSeekBy(deltaMs: Long) = video.seekBy(deltaMs)
    override fun videoSeekTo(positionMs: Long) = video.seekTo(positionMs)
    override fun videoTracks(type: Int) = video.trackOptions(type)
    override fun videoSelectTrack(type: Int, index: Int) = video.selectTrack(type, index)
    override fun videoStop() = video.stop()
    override fun videoPositionMs(): Long = video.positionMs
    override fun videoDurationMs(): Long = video.durationMs

    override fun webSettingsChanged() {
        val wv = presentation?.webView ?: return
        jsBridge.fakePointerLockEnabled = state.fakePointerLock
        WebViewSetup.applyUserAgent(wv, state, currentUaMode)
        state.save(this)
        wv.reload()
    }
}
