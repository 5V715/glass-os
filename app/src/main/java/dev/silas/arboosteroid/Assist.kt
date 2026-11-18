package dev.silas.arboosteroid

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import android.util.TypedValue
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import java.io.ByteArrayOutputStream

/** A glasses overlay that takes all cursor clicks while shown (see [InputBridge.modal]). */
interface ModalOverlay {
    /** Right click or Esc. */
    fun cancel()

    /** Enter. */
    fun confirm() {}

    /** Cursor moved (also without a button held). */
    fun onCursor(x: Float, y: Float) {}
}

// ------------------------------------------------------------------ voice

/**
 * Speech recognition on the phone (Android SpeechRecognizer, needs RECORD_AUDIO).
 * Partial results stream in while speaking; [onFinal] gets the text, or null on error/silence.
 */
class VoiceInput(private val context: Context, private val state: AppState) {
    private var recognizer: SpeechRecognizer? = null
    private val main = Handler(Looper.getMainLooper())

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start(onPartial: (String) -> Unit, onFinal: (String?) -> Unit) {
        stop()
        if (!available) {
            state.log("voice: no speech recognition service")
            onFinal(null)
            return
        }
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        state.voiceListening = true
        var done = false
        fun finish(text: String?) {
            if (done) return
            done = true
            state.voiceListening = false
            main.post { if (recognizer === r) stop() }
            onFinal(text?.takeIf { it.isNotBlank() })
        }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = state.log("voice: listening")
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                state.log("voice: error $error")
                finish(null)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?.takeIf { it.isNotBlank() }?.let(onPartial)
            }
            override fun onResults(results: Bundle?) {
                finish(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
            }
        })
        val langs = state.voiceLanguageList()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        if (langs.isNotEmpty()) {
            // Primary language plus the others the user speaks; the recognizer picks per utterance.
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, langs.first())
            intent.putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", langs.drop(1).toTypedArray())
            if (android.os.Build.VERSION.SDK_INT >= 34 && langs.size > 1) {
                intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                intent.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, ArrayList(langs))
                intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                intent.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, ArrayList(langs))
            }
        }
        state.log("voice: languages ${langs.joinToString()}")
        r.startListening(intent)
    }

    fun stop() {
        recognizer?.let {
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        recognizer = null
        state.voiceListening = false
    }
}

// ------------------------------------------------------------- glass views

private fun Context.dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

private fun Context.sora(bold: Boolean): Typeface =
    Typeface.create(runCatching { resources.getFont(R.font.sora) }.getOrNull(), if (bold) Typeface.BOLD else Typeface.NORMAL)

private fun glassPanel(context: Context, radiusDp: Int = 28) = GradientDrawable().apply {
    cornerRadius = context.dp(radiusDp).toFloat()
    setColor(0xF00A2530.toInt())
    setStroke(context.dp(1), 0x59AAE1FF)
}

private fun glassButton(context: Context, label: String, primary: Boolean = false, onClick: () -> Unit) =
    TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        typeface = context.sora(true)
        setTextColor(if (primary) 0xFF04121A.toInt() else 0xFFEEF8FB.toInt())
        gravity = Gravity.CENTER
        minHeight = context.dp(68)
        setPadding(context.dp(26), 0, context.dp(26), 0)
        background = GradientDrawable().apply {
            cornerRadius = context.dp(20).toFloat()
            setColor(if (primary) 0xFF7FE7DA.toInt() else 0x2EAAE1FF)
        }
        isClickable = true
        setOnClickListener { onClick() }
    }

/**
 * Context menu on the glasses: the browser's text-selection actions (Copy, Paste, …)
 * plus our own entries, as a large vertical list. Clicking outside closes it.
 * Sizes follow the display height so it reads the same at any resolution.
 */
class GlassMenuView(context: Context, private val onDismiss: () -> Unit) : FrameLayout(context), ModalOverlay {
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = android.widget.ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(list)
    }
    private val panel = FrameLayout(context).apply {
        background = glassPanel(context, 30)
        elevation = context.dp(12).toFloat()
        isClickable = true
        addView(scroll)
    }

    init {
        addView(panel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) onDismiss()
            true
        }
    }

    /** Shows [items] next to [anchor] (in this view's coordinates). */
    fun show(items: List<Pair<String, () -> Unit>>, anchor: Rect) {
        visibility = VISIBLE
        post { layoutItems(items, anchor) }
    }

    private fun layoutItems(items: List<Pair<String, () -> Unit>>, anchor: Rect) {
        val h = height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val itemH = h / 10
        val pad = h / 90
        val textPx = h / 24f
        list.removeAllViews()
        list.setPadding(pad, pad, pad, pad)
        items.forEachIndexed { i, (label, action) ->
            val primary = label.startsWith("✦")
            val row = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx)
                typeface = context.sora(true)
                setTextColor(if (primary) 0xFF04121A.toInt() else 0xFFEEF8FB.toInt())
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(h / 28, 0, h / 18, 0)
                minWidth = h / 2
                background = android.graphics.drawable.StateListDrawable().apply {
                    val radius = h / 60f
                    addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { cornerRadius = radius; setColor(0x557FE7DA) })
                    addState(intArrayOf(), GradientDrawable().apply { cornerRadius = radius; setColor(if (primary) 0xFF7FE7DA.toInt() else 0x00000000) })
                }
                isClickable = true
                setOnClickListener { action() }
            }
            list.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, itemH).apply {
                if (i > 0) topMargin = pad / 2
            })
        }
        list.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        val pw = list.measuredWidth.coerceAtMost(width - 2 * pad)
        val ph = list.measuredHeight.coerceAtMost((h * 0.9f).toInt())
        panel.layoutParams = (panel.layoutParams as LayoutParams).apply { width = pw; height = ph }
        // Beside the anchor (right of it if there is room), vertically centred on it, kept on screen.
        val gap = h / 40
        val x = if (anchor.right + gap + pw < width - pad) anchor.right + gap else (anchor.left - gap - pw).coerceAtLeast(pad)
        val y = (anchor.centerY() - ph / 2).coerceIn(pad, (h - ph - pad).coerceAtLeast(pad))
        panel.translationX = x.toFloat()
        panel.translationY = y.toFloat()
    }

    override fun cancel() = onDismiss()
}

/**
 * Dims the screen and lets the user mark the region to ask about with the cursor:
 * press to set the first corner, then either drag and release, or move and click
 * again. The "Whole screen" button (or Enter) takes everything.
 */
class RegionSelectView(context: Context, private val onDone: (Rect?) -> Unit) : View(context), ModalOverlay {
    private var start: Pair<Float, Float>? = null
    private var end: Pair<Float, Float>? = null
    /** First corner set by a click (no drag): the box follows the cursor until the next click. */
    private var following = false
    private var downAt: Pair<Float, Float>? = null
    private var pillPressed = false
    private val pill = RectF()

    private val dim = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val clear = Paint().apply { color = Color.argb(30, 127, 231, 218) }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7FE7DA.toInt(); style = Paint.Style.STROKE }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF00A2530.toInt() }
    private val pillEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x997FE7DA.toInt(); style = Paint.Style.STROKE }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; typeface = context.sora(true); textAlign = Paint.Align.CENTER
    }
    private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 238, 248, 251); typeface = context.sora(false); textAlign = Paint.Align.CENTER
    }

    private fun rect(): RectF? {
        val (x0, y0) = start ?: return null
        val (x1, y1) = end ?: return null
        return RectF(minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1), maxOf(y0, y1))
    }

    private fun bigEnough(r: RectF?) = r != null && r.width() >= height / 25f && r.height() >= height / 25f

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        hint.textSize = h / 26
        sub.textSize = h / 38
        edge.strokeWidth = h / 360
        pillEdge.strokeWidth = h / 540
        val r = rect()
        if (r == null) {
            canvas.drawRect(0f, 0f, width.toFloat(), h, dim)
        } else {
            canvas.drawRect(0f, 0f, width.toFloat(), r.top, dim)
            canvas.drawRect(0f, r.bottom, width.toFloat(), h, dim)
            canvas.drawRect(0f, r.top, r.left, r.bottom, dim)
            canvas.drawRect(r.right, r.top, width.toFloat(), r.bottom, dim)
            canvas.drawRect(r, clear)
            canvas.drawRoundRect(r, 8f, 8f, edge)
        }
        if (start == null) {
            canvas.drawText("Ask about this: mark the area", width / 2f, h * 0.11f, hint)
            canvas.drawText(
                "Click for the first corner, then click again (or hold and drag) · right click cancels",
                width / 2f, h * 0.11f + hint.textSize * 1.3f, sub,
            )
            // "Whole screen" button
            val label = "Whole screen"
            val tw = hint.measureText(label)
            val ph = h / 11
            val top = h * 0.11f + hint.textSize * 1.3f + sub.textSize * 1.6f
            pill.set(width / 2f - tw / 2 - ph / 2, top, width / 2f + tw / 2 + ph / 2, top + ph)
            pillPaint.color = if (pillPressed) 0xFF7FE7DA.toInt() else 0xF00A2530.toInt()
            canvas.drawRoundRect(pill, ph / 2, ph / 2, pillPaint)
            canvas.drawRoundRect(pill, ph / 2, ph / 2, pillEdge)
            hint.color = if (pillPressed) 0xFF04121A.toInt() else Color.WHITE
            canvas.drawText(label, pill.centerX(), pill.centerY() + hint.textSize * 0.35f, hint)
            hint.color = Color.WHITE
        } else if (following) {
            canvas.drawText("Click again for the second corner", width / 2f, h * 0.08f, sub)
        }
    }

    private fun whole() = onDone(Rect(0, 0, width, height))

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val p = e.x to e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downAt = p
                when {
                    start == null && pill.contains(e.x, e.y) -> pillPressed = true
                    start == null -> { start = p; end = p }
                    following -> end = p
                }
            }
            MotionEvent.ACTION_MOVE -> if (!pillPressed && start != null) end = p
            MotionEvent.ACTION_UP -> {
                when {
                    pillPressed -> { pillPressed = false; if (pill.contains(e.x, e.y)) whole() }
                    following -> {
                        end = p
                        if (bigEnough(rect())) finish()
                    }
                    start != null -> {
                        end = p
                        if (bigEnough(rect())) finish() else following = true // a click: now follow the cursor
                    }
                }
            }
        }
        invalidate()
        return true
    }

    override fun onCursor(x: Float, y: Float) {
        if (following) {
            end = x to y
            invalidate()
        }
    }

    private fun finish() {
        val r = rect() ?: return
        onDone(Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()))
    }

    override fun confirm() = if (bigEnough(rect())) finish() else whole()

    override fun cancel() = onDone(null)
}

/** "Listening…" card on the glasses with live text, an optional thumbnail and buttons. */
class VoiceCardView(context: Context, private val onCancel: () -> Unit) : FrameLayout(context), ModalOverlay {
    private val title = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); typeface = context.sora(true); setTextColor(0xFF7FE7DA.toInt())
    }
    private val text = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f); typeface = context.sora(false); setTextColor(0xFFEEF8FB.toInt())
        maxLines = 3
    }
    private val thumb = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToOutline = true
        background = GradientDrawable().apply { cornerRadius = context.dp(16).toFloat(); setColor(0x33000000) }
        visibility = GONE
    }
    private val buttons = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    init {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(context.dp(28), context.dp(24), context.dp(28), context.dp(24))
            background = glassPanel(context, 32)
            elevation = context.dp(12).toFloat()
            isClickable = true
        }
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(title)
        column.addView(text, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(6)
        })
        column.addView(buttons, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(18)
        })
        card.addView(thumb, LinearLayout.LayoutParams(context.dp(220), context.dp(150)).apply { marginEnd = context.dp(24) })
        card.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(card, LayoutParams(context.dp(900), LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply {
            bottomMargin = context.dp(60)
        })
    }

    fun set(titleText: String, body: String, image: Bitmap? = null, actions: List<Pair<String, () -> Unit>> = emptyList()) {
        title.text = titleText
        text.text = body
        if (image != null) {
            thumb.setImageBitmap(image)
            thumb.visibility = VISIBLE
        }
        buttons.removeAllViews()
        actions.forEachIndexed { i, (label, action) ->
            buttons.addView(
                glassButton(context, label, primary = i == 0) { action() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(64)).apply {
                    if (i > 0) marginStart = context.dp(10)
                },
            )
        }
        buttons.visibility = if (actions.isEmpty()) GONE else VISIBLE
    }

    fun setText(body: String) {
        text.text = body
    }

    override fun cancel() = onCancel()
}

// ------------------------------------------------------- browser action mode

/**
 * Stands in for the browser's floating text-selection toolbar, which is a separate popup
 * window the glasses cursor cannot reach. Its items are drawn by [GlassAssist] instead.
 */
class GlassActionMode(
    private val context: Context,
    anchor: View,
    val callback: ActionMode.Callback,
    private val onChanged: (GlassActionMode) -> Unit,
    private val onFinished: (GlassActionMode) -> Unit,
) : ActionMode() {
    private val menu: Menu = PopupMenu(context, anchor).menu
    var finished = false
        private set

    override fun setTitle(title: CharSequence?) {}
    override fun setTitle(resId: Int) {}
    override fun setSubtitle(subtitle: CharSequence?) {}
    override fun setSubtitle(resId: Int) {}
    override fun setCustomView(view: View?) {}
    override fun invalidate() {
        runCatching { callback.onPrepareActionMode(this, menu) }
        onChanged(this)
    }
    override fun invalidateContentRect() = onChanged(this)
    override fun finish() {
        if (finished) return
        finished = true
        runCatching { callback.onDestroyActionMode(this) }
        onFinished(this)
    }
    override fun getMenu(): Menu = menu
    override fun getTitle(): CharSequence? = null
    override fun getSubtitle(): CharSequence? = null
    override fun getCustomView(): View? = null
    override fun getMenuInflater(): MenuInflater = MenuInflater(context)

    fun visibleItems(): List<MenuItem> = (0 until menu.size()).map { menu.getItem(it) }.filter { it.isVisible && it.isEnabled && !it.title.isNullOrBlank() }

    /** Selection bounds in [view] coordinates, if the browser provides them. */
    fun contentRect(view: View): Rect? {
        val cb = callback as? ActionMode.Callback2 ?: return null
        val r = Rect()
        runCatching { cb.onGetContentRect(this, view, r) }.onFailure { return null }
        return r.takeIf { !it.isEmpty }
    }
}

// --------------------------------------------------------------- orchestrator

/**
 * Glasses assist features: voice input, the context menu and "Ask about this"
 * (region screenshot + spoken question → Google Lens with the question added).
 */
class GlassAssist(private val context: Context, private val state: AppState, private val bridge: InputBridge) {
    val voice = VoiceInput(context, state)
    /** Asks for the microphone permission; the callback runs with the result. */
    var requestMicPermission: ((onGranted: () -> Unit) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    var presentation: GlassesPresentation? = null
        set(value) {
            closeAll()
            field = value
            value?.webView?.actionModeHandler = { cb -> startActionMode(cb) }
        }

    private var menuView: GlassMenuView? = null
    private var regionView: RegionSelectView? = null
    private var voiceCard: VoiceCardView? = null
    private var actionMode: GlassActionMode? = null

    /** Topmost modal overlay; [InputBridge] routes clicks there while one is shown. */
    fun modal(): View? = voiceCard?.takeIf { it.tag == "modal" } ?: regionView ?: menuView?.takeIf { it.visibility == View.VISIBLE }

    // ---------------------------------------------------------------- views

    private fun addOverlay(view: View) {
        val p = presentation ?: return
        p.root.addView(view, p.root.indexOfChild(p.cursor), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun remove(view: View?) {
        (view?.parent as? android.view.ViewGroup)?.removeView(view)
    }

    private fun closeMenu() {
        actionMode?.let { if (!it.finished) it.finish() }
        actionMode = null
        remove(menuView)
        menuView = null
    }

    private fun closeVoiceCard() {
        remove(voiceCard)
        voiceCard = null
    }

    fun closeAll() {
        voice.stop()
        closeMenu()
        remove(regionView)
        regionView = null
        closeVoiceCard()
    }

    private fun cursorRect(): Rect {
        val (x, y) = bridge.cursorPosition()
        return Rect(x.toInt() - 4, y.toInt() - 4, x.toInt() + 4, y.toInt() + 4)
    }

    private fun showMenu(items: List<Pair<String, () -> Unit>>, anchor: Rect) {
        val v = menuView ?: GlassMenuView(presentation?.context ?: return) { closeMenu() }.also {
            menuView = it
            addOverlay(it)
        }
        v.show(items, anchor)
    }

    // ---------------------------------------------------------- action mode

    private fun startActionMode(callback: ActionMode.Callback): ActionMode? {
        val p = presentation ?: return null
        closeMenu()
        val mode = GlassActionMode(p.context, p.webView, callback, onChanged = { renderActionMode(it) }, onFinished = { m ->
            if (actionMode === m) {
                actionMode = null
                remove(menuView)
                menuView = null
            }
        })
        val created = runCatching { callback.onCreateActionMode(mode, mode.menu) }
            .onFailure { state.log("selection menu failed: ${it.message}") }
            .getOrDefault(false)
        if (!created) return null
        runCatching { callback.onPrepareActionMode(mode, mode.menu) }
        actionMode = mode
        renderActionMode(mode)
        return mode
    }

    private fun renderActionMode(mode: GlassActionMode) {
        if (mode.finished || actionMode !== mode) return
        val p = presentation ?: return
        val items = mode.visibleItems().map { item ->
            item.title.toString() to {
                runCatching { mode.callback.onActionItemClicked(mode, item) }
                Unit
            }
        } + ("✦ Ask about this" to { startAsk() })
        showMenu(items, mode.contentRect(p.webView) ?: cursorRect())
    }

    /**
     * Right click reported by the page shim. Shows our own menu unless the page handled the
     * click itself (games, web apps) or the browser already opened its selection menu.
     */
    fun onPageContextMenu(prevented: Boolean, href: String) {
        main.postDelayed({
            if (prevented || state.pointerLocked || actionMode != null || presentation == null) return@postDelayed
            val wv = presentation?.webView ?: return@postDelayed
            val items = mutableListOf<Pair<String, () -> Unit>>("✦ Ask about this" to { startAsk() })
            if (href.startsWith("http")) {
                items += "Open link" to { closeMenu(); wv.loadUrl(href) }
                items += "Copy link" to {
                    closeMenu()
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Link", href))
                }
            }
            if (wv.canGoBack()) items += "Back" to { closeMenu(); wv.goBack() }
            items += "Reload" to { closeMenu(); wv.reload() }
            items += "Home" to { closeMenu(); wv.loadUrl(HomePage.URL) }
            showMenu(items, cursorRect())
        }, 150)
    }

    // ----------------------------------------------------------------- voice

    /**
     * Voice input for a search or address: shows a listening card on the glasses,
     * streams the text to [onPartial] and calls [onFinal] with the result (null if nothing heard).
     */
    fun listen(title: String, onPartial: (String) -> Unit = {}, onFinal: (String?) -> Unit) {
        val start = {
            val p = presentation
            closeVoiceCard()
            if (p != null) {
                val card = VoiceCardView(p.context) { voice.stop(); closeVoiceCard(); onFinal(null) }
                card.set(title, "Listening…")
                voiceCard = card
                addOverlay(card)
            }
            voice.start(
                onPartial = { text -> voiceCard?.setText(text); onPartial(text) },
                onFinal = { text ->
                    if (text == null) {
                        voiceCard?.set(title, "Didn't catch that.")
                        main.postDelayed({ closeVoiceCard() }, 1800)
                    } else {
                        closeVoiceCard()
                    }
                    onFinal(text)
                },
            )
        }
        val ask = requestMicPermission
        if (ask != null) ask(start) else start()
    }

    // ------------------------------------------------------------ ask about

    private var pendingImage: String? = null
    private var pendingQuery: String? = null
    private var queryTries = 0

    /** Step 1: select a region on the glasses. */
    fun startAsk() {
        val p = presentation ?: return
        closeAll()
        val v = RegionSelectView(p.context) { rect ->
            remove(regionView)
            regionView = null
            if (rect != null) capture(rect)
        }
        regionView = v
        addOverlay(v)
    }

    /** Step 2: screenshot of the region (overlays and cursor hidden). */
    private fun capture(rect: Rect) {
        val p = presentation ?: return
        val window = p.window ?: return
        p.cursor.visibility = View.INVISIBLE
        p.root.postDelayed({
            val bitmap = Bitmap.createBitmap(rect.width().coerceAtLeast(1), rect.height().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            runCatching {
                PixelCopy.request(window, rect, bitmap, { result ->
                    p.cursor.visibility = View.VISIBLE
                    if (result == PixelCopy.SUCCESS) askQuestion(bitmap) else state.log("screenshot failed: $result")
                }, main)
            }.onFailure {
                p.cursor.visibility = View.VISIBLE
                state.log("screenshot failed: ${it.message}")
            }
        }, 80)
    }

    /** Step 3: spoken question about the screenshot. */
    private fun askQuestion(shot: Bitmap) {
        val p = presentation ?: return
        val title = "Ask about this"
        val card = VoiceCardView(p.context) { voice.stop(); closeVoiceCard() }
        card.tag = "modal"
        voiceCard = card
        addOverlay(card)
        fun showListening() {
            card.set(title, "Listening… ask your question", shot, listOf(
                "Image only" to { voice.stop(); send(shot, null) },
                "Cancel" to { voice.stop(); closeVoiceCard() },
            ))
        }
        fun run() {
            showListening()
            voice.start(
                onPartial = { card.setText(it) },
                onFinal = { text ->
                    if (voiceCard !== card) return@start
                    if (text != null) {
                        card.set(title, "“$text”", shot)
                        send(shot, text)
                    } else {
                        card.set(title, "Didn't catch that.", shot, listOf(
                            "Try again" to { run() },
                            "Image only" to { send(shot, null) },
                            "Cancel" to { closeVoiceCard() },
                        ))
                    }
                },
            )
        }
        val ask = requestMicPermission
        if (ask != null) ask { run() } else run()
    }

    /**
     * Step 4: open Google Lens with the screenshot. The upload is posted from a
     * lens.google.com page (so Google's cookies and consent apply); the question is
     * then typed into the results page's search box ("add to your search").
     */
    private fun send(shot: Bitmap, query: String?) {
        val p = presentation ?: return
        val scale = minOf(1f, 1280f / maxOf(shot.width, shot.height))
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(shot, (shot.width * scale).toInt(), (shot.height * scale).toInt(), true) else shot
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
        pendingImage = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        pendingQuery = query
        queryTries = 0
        voiceCard?.setText(if (query != null) "“$query” · sending to Google…" else "Sending to Google…")
        main.postDelayed({ closeVoiceCard() }, 1500)
        state.log("ask: ${out.size() / 1024} KB image, query=${query ?: "-"}")
        // Start on google.com: the upload is then same-site, so Google's cookies and consent apply.
        p.webView.loadUrl("https://www.google.com/")
    }

    private fun isGoogle(host: String) = host == "google.com" || host.endsWith(".google.com") ||
        Regex("""(^|\.)google\.[a-z.]+$""").containsMatchIn(host)

    /** Called for every finished page load on the glasses. */
    fun onPageFinished(url: String) {
        val wv = presentation?.webView ?: return
        val uri = android.net.Uri.parse(url)
        val host = uri.host.orEmpty()
        val path = uri.path.orEmpty()
        if (pendingImage != null || pendingQuery != null) state.log("ask: page $host$path")
        val image = pendingImage
        if (image != null && isGoogle(host) && !host.startsWith("consent.") && (path.isEmpty() || path == "/" || path == "/webhp")) {
            pendingImage = null
            state.log("ask: uploading image to Google Lens")
            wv.evaluateJavascript(
                """
                (function(){
                  var bin = atob("$image"), bytes = new Uint8Array(bin.length);
                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                  var file = new File([bytes], 'screen.jpg', {type: 'image/jpeg'});
                  var f = document.createElement('form');
                  f.method = 'POST'; f.enctype = 'multipart/form-data';
                  f.action = 'https://lens.google.com/v3/upload';
                  var input = document.createElement('input');
                  input.type = 'file'; input.name = 'encoded_image';
                  var dt = new DataTransfer(); dt.items.add(file); input.files = dt.files;
                  f.appendChild(input); document.body.appendChild(f); f.submit();
                  return 'posted';
                })();
                """.trimIndent(),
            ) { r -> state.log("ask: upload $r") }
            return
        }
        val query = pendingQuery ?: return
        if (image != null || !isGoogle(host) || path != "/search") return
        // Lens results (google.com/search?…udm=26): add the question to the image search.
        queryTries = 0
        main.postDelayed({ fillQuery(query) }, 600)
    }

    /**
     * Focuses the results page's search box and types the question with trusted input
     * (insertText + a real Enter key), so Google treats it like typing "add to your search".
     */
    private fun fillQuery(query: String) {
        val wv = presentation?.webView ?: return
        val q = org.json.JSONObject.quote(query)
        wv.evaluateJavascript(
            """
            (function(){
              var el = document.querySelector('textarea[name=q], input[name=q]');
              if (!el) return 'missing';
              el.scrollIntoView({block: 'center'});
              el.focus();
              if (el.select) el.select();
              var ok = document.execCommand && document.execCommand('insertText', false, $q);
              if (!ok) {
                var setter = Object.getOwnPropertyDescriptor(el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype, 'value').set;
                setter.call(el, $q);
                el.dispatchEvent(new Event('input', {bubbles: true}));
              }
              return 'typed';
            })();
            """.trimIndent(),
        ) { result ->
            if (result?.contains("missing") == true) {
                if (queryTries++ < 15) {
                    main.postDelayed({ fillQuery(query) }, 700)
                } else {
                    pendingQuery = null
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Question", query))
                    state.log("ask: no search box on the results page, question copied to clipboard")
                    showNote("Couldn't add the question", "It's on the phone's clipboard: paste it into Google's search box.")
                }
                return@evaluateJavascript
            }
            pendingQuery = null
            state.log("ask: question typed, pressing Enter")
            main.postDelayed({ bridge.pressKey(android.view.KeyEvent.KEYCODE_ENTER) }, 250)
        }
    }

    private fun showNote(titleText: String, body: String) {
        val p = presentation ?: return
        closeVoiceCard()
        val card = VoiceCardView(p.context) { closeVoiceCard() }
        card.set(titleText, body)
        voiceCard = card
        addOverlay(card)
        main.postDelayed({ if (voiceCard === card) closeVoiceCard() }, 5000)
    }
}
