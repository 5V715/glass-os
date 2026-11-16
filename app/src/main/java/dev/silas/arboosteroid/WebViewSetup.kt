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
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Called from page JavaScript as `window.ARB`. Runs on a binder thread. */
class JsBridge(
    private val state: AppState,
    private val onPointerLockChanged: (Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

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
}

object WebViewSetup {
    private var defaultUserAgent: String? = null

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
        if (documentStart) {
            WebViewCompat.addDocumentStartJavaScript(webView, shim, setOf("*"))
            state.log("shim: injected at document start")
        } else {
            state.log("shim: DOCUMENT_START_SCRIPT unsupported, injecting on page start (less reliable)")
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                state.log("loading $url")
                if (!documentStart) view.evaluateJavascript(shim, null)
            }

            override fun onPageFinished(view: WebView, url: String) {
                state.log("loaded $url")
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) state.log("error ${error.errorCode}: ${error.description}")
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val host = request.origin.host.orEmpty()
                if (host == "boosteroid.com" || host.endsWith(".boosteroid.com")) {
                    state.log("granting ${request.resources.joinToString()} to $host")
                    request.grant(request.resources)
                } else {
                    state.log("denying ${request.resources.joinToString()} to $host")
                    request.deny()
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

    /** Desktop Chrome UA so the site serves the full browser client instead of an "install the app" page. */
    fun applyUserAgent(webView: WebView, state: AppState) {
        val base = defaultUserAgent ?: webView.settings.userAgentString
        webView.settings.userAgentString = if (state.desktopUserAgent) {
            val chrome = Regex("Chrome/([\\d.]+)").find(base)?.groupValues?.get(1) ?: "130.0.0.0"
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome Safari/537.36"
        } else {
            base
        }
    }
}
