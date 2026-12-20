package dev.silas.arboosteroid

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.media3.ui.PlayerView

/**
 * Fullscreen window on the glasses' display. It is deliberately NOT focusable:
 * the phone activity keeps window focus (needed for pointer capture and the
 * soft keyboard) and all input is forwarded programmatically.
 */
class GlassesPresentation(outerContext: Context, display: Display, private val initialModeId: Int = 0) :
    Presentation(outerContext, display) {

    /** Requests a display mode (resolution/refresh rate) for the glasses; 0 = automatic. */
    fun applyMode(modeId: Int) {
        val w = window ?: return
        val lp = w.attributes
        lp.preferredDisplayModeId = modeId
        w.attributes = lp
    }

    lateinit var webView: GlassesWebView
        private set
    lateinit var cursor: CursorView
        private set
    lateinit var playerView: PlayerView
        private set
    lateinit var root: FrameLayout
        private set
    /** Video surface for the native Boosteroid client (hidden unless streaming). */
    lateinit var nativeSurface: android.view.SurfaceView
        private set
    /** Status line shown over the black surface while the native stream connects. */
    lateinit var nativeStatus: android.widget.TextView
        private set
    lateinit var notifications: NotificationOverlay
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )
        root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        webView = GlassesWebView(context)
        cursor = CursorView(context)
        playerView = PlayerView(context).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        root.addView(
            webView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        root.addView(
            playerView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        nativeSurface = android.view.SurfaceView(context).apply { visibility = View.GONE }
        root.addView(
            nativeSurface,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        nativeStatus = android.widget.TextView(context).apply {
            visibility = View.GONE
            setTextColor(Color.WHITE)
            textSize = 26f
            gravity = android.view.Gravity.CENTER
            typeface = runCatching { context.resources.getFont(R.font.sora) }.getOrNull()
        }
        root.addView(
            nativeStatus,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER),
        )
        notifications = NotificationOverlay(context)
        root.addView(notifications, NotificationOverlay.layoutParams(context))
        root.addView(cursor, FrameLayout.LayoutParams(CursorView.SIZE_PX, CursorView.SIZE_PX))
        setContentView(root)
        if (initialModeId != 0) applyMode(initialModeId)
    }
}

/**
 * The glasses window never has real window focus, so Chromium would treat the
 * page as blurred and may drop keyboard input. Pretend the window is focused.
 */
@SuppressLint("ViewConstructor")
class GlassesWebView(context: Context) : WebView(context) {
    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun hasWindowFocus(): Boolean = true

    /**
     * Text selection menus normally open as a floating toolbar in its own popup window,
     * which the glasses cursor cannot click. They are handed to [GlassAssist] instead.
     */
    var actionModeHandler: ((android.view.ActionMode.Callback) -> android.view.ActionMode?)? = null

    override fun startActionMode(callback: android.view.ActionMode.Callback?, type: Int): android.view.ActionMode? {
        val handler = actionModeHandler
        return if (callback != null && handler != null) handler(callback) else super.startActionMode(callback, type)
    }

    override fun startActionMode(callback: android.view.ActionMode.Callback?): android.view.ActionMode? =
        startActionMode(callback, android.view.ActionMode.TYPE_PRIMARY)

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(true)
    }
}

/** Software cursor drawn on the glasses (injected events don't show a system pointer there). */
class CursorView(context: Context) : View(context) {
    companion object {
        const val SIZE_PX = 40
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val arrow = Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, 28f)
        lineTo(8f, 21f)
        lineTo(13f, 32f)
        lineTo(18f, 30f)
        lineTo(13f, 19f)
        lineTo(23f, 19f)
        close()
    }

    init {
        isClickable = false
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(arrow, fill)
        canvas.drawPath(arrow, stroke)
    }

    fun moveTo(x: Float, y: Float) {
        translationX = x
        translationY = y
    }
}
