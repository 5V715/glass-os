package dev.silas.arboosteroid

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream

/** Called from page JavaScript as `window.ARB`. Runs on a binder thread. */
class JsBridge(
    private val state: AppState,
    private val onPointerLockChanged: (Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    /** Set by the activity; only honoured while the glasses show one of the app's own pages. */
    @Volatile
    var onPlayOffline: ((kind: String, id: String) -> Unit)? = null

    /** Jellyfin actions from the glasses Library page (download, delete, …); origin checked by the activity. */
    @Volatile
    var onJellyfin: ((op: String, a: String, b: String) -> Unit)? = null

    @JavascriptInterface
    fun jf(op: String, a: String, b: String) {
        main.post { onJellyfin?.invoke(op, a, b) }
    }

    @JavascriptInterface
    fun playOffline(kind: String, id: String) {
        main.post { onPlayOffline?.invoke(kind, id) }
    }

    /** Queue operations from the glasses Offline page; the activity checks the page origin. */
    @Volatile
    var onQueue: ((op: String, kind: String, id: String) -> Unit)? = null

    @JavascriptInterface
    fun queue(op: String, kind: String, id: String) {
        main.post { onQueue?.invoke(op, kind, id) }
    }

    /** Current queue as JSON for the Offline page: [{"kind","id","title"}]. */
    @JavascriptInterface
    fun queueJson(): String {
        val array = org.json.JSONArray()
        state.playQueue.toList().forEach {
            array.put(org.json.JSONObject().put("kind", it.kind).put("id", it.id).put("title", it.title))
        }
        return array.toString()
    }

    /** Right click on a page (from the shim): prevented = the page handled it. */
    @Volatile
    var onContextMenu: ((prevented: Boolean, href: String) -> Unit)? = null

    @JavascriptInterface
    fun ctx(prevented: Boolean, href: String) {
        main.post { onContextMenu?.invoke(prevented, href) }
    }

    /** Voice input from the app's own pages (origin checked by the activity). */
    @Volatile
    var onVoice: ((target: String) -> Unit)? = null

    @JavascriptInterface
    fun voice(target: String) {
        main.post { onVoice?.invoke(target) }
    }

    @JavascriptInterface
    fun onPointerLock(locked: Boolean) {
        main.post { onPointerLockChanged(locked) }
    }

    @JavascriptInterface
    fun log(message: String) {
        main.post { state.log("js: $message") }
    }

    /** Read synchronously by the shim at document start. */
    @Volatile
    var fakePointerLockEnabled: Boolean = state.fakePointerLock

    @JavascriptInterface
    fun fakePointerLock(): Boolean = fakePointerLockEnabled

    /** Page zoom for the sharp magnifier, read by the shim on every page load. */
    @JavascriptInterface
    fun pageZoom(): Float = if (!state.magnifierFollow) state.magnification else 1f

    /** Follow-cursor magnification, read by the shim on every page load. */
    @JavascriptInterface
    fun lensZoom(): Float = if (state.magnifierFollow) state.magnification else 1f
}

object WebViewSetup {
    private var defaultUserAgent: String? = null

    /** Every finished main-frame load on the glasses (used by "Ask about this"). */
    var pageFinishedListener: ((url: String) -> Unit)? = null

    /** Document-start registration of the debug script; null while the overlay is off. */
    private var debugHandler: androidx.webkit.ScriptHandler? = null
    private var debugJs: String? = null

    private fun debugScript(context: android.content.Context): String =
        debugJs ?: context.assets.open("arb-debug.js").bufferedReader().use { it.readText() }.also { debugJs = it }

    /**
     * Hard switch for the debug overlay's page script: registered for new pages
     * (and run once in the current one) only while on, unregistered when off.
     */
    fun setDebugScript(webView: WebView, enabled: Boolean) {
        val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (enabled) {
            if (documentStart && debugHandler == null) {
                debugHandler = WebViewCompat.addDocumentStartJavaScript(webView, debugScript(webView.context), setOf("*"))
            }
            webView.evaluateJavascript(debugScript(webView.context), null)
        } else {
            debugHandler?.remove()
            debugHandler = null
        }
    }

    /** Picks up the user's Boosteroid web session for the native client (see BoostAuth). */
    fun captureBoostSession(context: android.content.Context, state: AppState, request: WebResourceRequest) {
        val url = request.url ?: return
        if (url.host != "cloud.boosteroid.com") return
        if (dev.silas.arboosteroid.boost.BoostAuth.capture(context, url.toString(), request.requestHeaders ?: emptyMap())) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                val first = !state.boostSignedIn
                state.boostSignedIn = true
                if (first) state.log("Boosteroid session picked up for the native client")
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView, state: AppState, jsBridge: JsBridge) {
        WebView.setWebContentsDebuggingEnabled(true) // chrome://inspect from a desktop
        val shim = webView.context.assets.open("arb-shim.js").bufferedReader().use { it.readText() }

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false) // popups (e.g. OAuth logins) open in place
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        if (defaultUserAgent == null) defaultUserAgent = webView.settings.userAgentString
        applyUserAgent(webView, state)

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.addJavascriptInterface(jsBridge, "ARB")

        val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        debugHandler = null
        if (state.debugOverlay) setDebugScript(webView, true)
        if (documentStart) {
            WebViewCompat.addDocumentStartJavaScript(webView, shim, setOf("*"))
            state.log("shim: injected at document start")
        } else {
            state.log("shim: DOCUMENT_START_SCRIPT unsupported, injecting on page start (less reliable)")
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                captureBoostSession(view.context.applicationContext, state, request)
                return homeResponse(view.context.applicationContext, request)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                state.glassesUrl = url
                state.log("loading $url")
                if (!documentStart) {
                    view.evaluateJavascript(shim, null)
                    if (state.debugOverlay) view.evaluateJavascript(debugScript(view.context), null)
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                state.log("loaded $url")
                pageFinishedListener?.invoke(url)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) state.log("error ${error.errorCode}: ${error.description}")
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val host = request.origin.host.orEmpty()
                val granted = if (host == "boosteroid.com" || host.endsWith(".boosteroid.com")) {
                    request.resources.toList()
                } else {
                    // DRM (Widevine) for streaming services; camera/mic stay blocked.
                    request.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
                }
                if (granted.isEmpty()) {
                    state.log("denying ${request.resources.joinToString()} to $host")
                    request.deny()
                } else {
                    state.log("granting ${granted.joinToString()} to $host")
                    request.grant(granted.toTypedArray())
                }
            }

            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    state.log("console: ${consoleMessage.message()}")
                }
                return true
            }
        }
    }

    /** Local resources for the glasses Home page: the page itself, its font and cached favicons. */
    private fun homeResponse(context: android.content.Context, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        if (url.host != HomePage.HOST) return null
        val path = url.path.orEmpty()
        return when {
            path == "/home" -> WebResourceResponse(
                "text/html", "utf-8",
                ByteArrayInputStream(HomePage.html().toByteArray(Charsets.UTF_8)),
            )
            path == "/library" -> HomePage.library?.let {
                WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(it.html().toByteArray(Charsets.UTF_8)))
            }
            path.startsWith("/api/") -> HomePage.library?.let { lib ->
                val json = lib.api(path.removePrefix("/api/")) { url.getQueryParameter(it) }
                WebResourceResponse("application/json", "utf-8", ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)))
            }
            path.startsWith("/jfimg/") -> {
                val bytes = HomePage.library?.image(path.removePrefix("/jfimg/"), url.getQueryParameter("fb"))
                if (bytes != null) WebResourceResponse("image/jpeg", null, ByteArrayInputStream(bytes))
                else WebResourceResponse("image/jpeg", null, 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }
            path == "/offline" -> WebResourceResponse(
                "text/html", "utf-8",
                ByteArrayInputStream(HomePage.offlineHtml().toByteArray(Charsets.UTF_8)),
            )
            path.startsWith("/cover/") -> {
                val id = path.removePrefix("/cover/")
                val file = dev.silas.arboosteroid.jellyfin.Covers.storedFile(context, id)
                    ?: url.getQueryParameter("fb")?.let { dev.silas.arboosteroid.jellyfin.Covers.storedFile(context, it) }
                if (file != null) WebResourceResponse("image/jpeg", null, file.inputStream())
                else WebResourceResponse("image/jpeg", null, 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }
            path == "/calendar.json" -> {
                val from = url.getQueryParameter("from")?.toLongOrNull() ?: 0L
                val to = url.getQueryParameter("to")?.toLongOrNull() ?: 0L
                WebResourceResponse("application/json", "utf-8", ByteArrayInputStream(HomePage.calendarJson(from, to).toByteArray()))
            }
            path == "/fonts/sora.ttf" -> WebResourceResponse("font/ttf", null, context.assets.open("fonts/sora.ttf"))
            path.startsWith("/favicon/") -> {
                val host = path.removePrefix("/favicon/")
                // Runs on the WebView's IO thread, so a blocking fetch is fine here.
                val bytes = Favicons.cachedBytes(context, host)
                    ?: kotlinx.coroutines.runBlocking { Favicons.load(context, "https://$host/") }
                        ?.let { Favicons.cachedBytes(context, host) }
                if (bytes != null) WebResourceResponse("image/png", null, ByteArrayInputStream(bytes))
                else WebResourceResponse("image/png", null, 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }
            else -> null
        }
    }

    /**
     * Sign-in WebView on the phone screen. It shares cookies, localStorage and
     * IndexedDB with the glasses WebView (same app profile), so a login done
     * here is picked up by the glasses.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun configurePhone(webView: WebView, state: AppState) {
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
        }
        if (defaultUserAgent == null) defaultUserAgent = webView.settings.userAgentString
        // Keep the real WebView user agent here: captchas such as Cloudflare Turnstile
        // (used by Boosteroid's login) fail with error 600010 when the UA claims desktop
        // Chrome but client hints and other signals say Android.
        state.log("phone: using unmodified user agent for sign-in")
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                captureBoostSession(view.context.applicationContext, state, request)
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                state.log("phone: loading $url")
            }
        }
        webView.webChromeClient = WebChromeClient()
    }

    /** Desktop Chrome UA so the site serves the full browser client instead of an "install the app" page. */
    fun applyUserAgent(webView: WebView, state: AppState, mode: UaMode = UaMode.DEFAULT) {
        val base = defaultUserAgent ?: webView.settings.userAgentString
        val chrome = Regex("Chrome/([\\d.]+)").find(base)?.groupValues?.get(1) ?: "130.0.0.0"
        val effective = if (mode == UaMode.DEFAULT) (if (state.desktopUserAgent) UaMode.DESKTOP else UaMode.MOBILE) else mode
        val ua = when (effective) {
            UaMode.DESKTOP -> "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome Safari/537.36"
            // Default WebView UA minus the "wv" / "Version/4.0" markers that identify an embedded browser.
            UaMode.MOBILE -> base.replace("; wv)", ")").replace(" Version/4.0", "")
            UaMode.TV -> TV_USER_AGENT
            UaMode.DEFAULT -> base
        }
        if (webView.settings.userAgentString != ua) webView.settings.userAgentString = ua
    }

    /** YouTube's TV ("Leanback") interface is only served to TV-like user agents. */
    private const val TV_USER_AGENT =
        "Mozilla/5.0 (PS4; Leanback Shell) Gecko/20100101 Firefox/65.0 LeanbackShell/01.00.01.75 Sony PS4/ (PS4, , no, CH)"
}
