package dev.silas.arboosteroid

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Large glass controls for video on the glasses (the standard Media3 controller is far too
 * small to use there). Operated with the glasses cursor (taps are routed here by InputBridge),
 * the keyboard or a controller. Fades out after a few seconds without input.
 */
class VideoOverlay(context: Context, private val actions: Actions) : FrameLayout(context) {
    interface Actions {
        fun seekBy(deltaMs: Long)
        fun seekToFraction(fraction: Float)
        fun togglePlay()
        fun next()
        fun trackOptions(type: Int): List<VideoController.TrackOption>
        fun selectTrack(type: Int, index: Int)
        fun close()
    }

    private val main = Handler(Looper.getMainLooper())
    private val hide = Runnable { if (picker.visibility == VISIBLE) return@Runnable; animate().alpha(0f).setDuration(400).withEndAction { visibility = GONE }.start() }

    private val title = text(30f, bold = true)
    private val upNext = text(18f, alpha = 0.7f)
    private val time = text(20f, alpha = 0.8f)
    private val progressFill = View(context)
    private val progressTrack = FrameLayout(context)
    private val playButton: TextView
    private val nextButton: TextView
    private val audioButton: TextView
    private val subsButton: TextView

    private val font: Typeface? = runCatching { context.resources.getFont(R.font.sora) }.getOrNull()

    /** Track picker (dropdown-style list) for audio or subtitles, shown above the controls. */
    private val pickerList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val pickerTitle = text(24f, bold = true)
    private val picker = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = GONE
        setPadding(dp(24), dp(20), dp(24), dp(20))
        background = GradientDrawable().apply {
            cornerRadius = dp(30).toFloat()
            setColor(0xF00A2530.toInt())
            setStroke(dp(1), 0x59AAE1FF)
        }
        isClickable = true
    }

    init {
        visibility = GONE
        // Darken the bottom of the picture so the panel stays readable.
        background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0x00000000))

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(36), dp(28), dp(36), dp(28))
            background = GradientDrawable().apply {
                cornerRadius = dp(36).toFloat()
                setColor(0xCC0A2530.toInt())
                setStroke(dp(1), 0x40AAE1FF)
            }
        }
        panel.addView(title)
        panel.addView(upNext)

        progressTrack.apply {
            background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(0x40AAE1FF) }
            addView(progressFill, LayoutParams(0, LayoutParams.MATCH_PARENT))
            progressFill.background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(0xFF7FE7DA.toInt()) }
            setOnTouchListener { v, e ->
                if (e.action == MotionEvent.ACTION_UP) actions.seekToFraction((e.x / v.width).coerceIn(0f, 1f))
                true
            }
        }
        panel.addView(progressTrack, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(16)).apply {
            topMargin = dp(18)
            bottomMargin = dp(8)
        })
        panel.addView(time)

        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        buttons.addView(button("−10 s") { actions.seekBy(-10_000) })
        playButton = button("Pause", primary = true) { actions.togglePlay() }
        buttons.addView(playButton)
        buttons.addView(button("+30 s") { actions.seekBy(30_000) })
        nextButton = button("Next ›") { actions.next() }
        buttons.addView(nextButton)
        audioButton = button("Audio") { openPicker(androidx.media3.common.C.TRACK_TYPE_AUDIO, "Audio") }
        buttons.addView(audioButton)
        subsButton = button("Subtitles") { openPicker(androidx.media3.common.C.TRACK_TYPE_TEXT, "Subtitles") }
        buttons.addView(subsButton)
        buttons.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        buttons.addView(button("✕  Close") { actions.close() })
        panel.addView(buttons, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(22)
        })

        addView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(48), 0, dp(48), dp(40))
        })

        picker.addView(pickerTitle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })
        val scroll = android.widget.ScrollView(context).apply { isVerticalScrollBarEnabled = true; addView(pickerList) }
        picker.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(picker, LayoutParams(dp(640), LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
            topMargin = dp(40)
        })
    }

    private fun openPicker(type: Int, label: String) {
        val options = actions.trackOptions(type)
        if (options.isEmpty()) return
        pickerTitle.text = label
        pickerList.removeAllViews()
        options.forEachIndexed { i, o ->
            val row = button((if (o.selected) "✓  " else "     ") + o.label, primary = o.selected) {
                actions.selectTrack(type, i)
                closePicker()
            }.apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72)).apply { bottomMargin = dp(10) }
            }
            pickerList.addView(row)
        }
        pickerList.addView(button("Cancel") { closePicker() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72))
        })
        // Keep the list within the screen: at most ~60 % of the height, scrolling beyond.
        val maxH = (height * 0.62f).toInt().coerceAtLeast(dp(300))
        val rows = options.size + 1
        picker.layoutParams = (picker.layoutParams as LayoutParams).apply {
            height = if (rows * dp(82) + dp(100) > maxH) maxH else LayoutParams.WRAP_CONTENT
        }
        picker.visibility = VISIBLE
        poke()
    }

    private fun closePicker() {
        picker.visibility = GONE
        poke()
    }

    /** Shows the panel and restarts the auto-hide timer. */
    fun poke() {
        main.removeCallbacks(hide)
        animate().cancel()
        visibility = VISIBLE
        alpha = 1f
        main.postDelayed(hide, 4500)
    }

    fun hideNow() {
        main.removeCallbacks(hide)
        picker.visibility = GONE
        visibility = GONE
    }

    fun update(
        titleText: String,
        positionMs: Long,
        durationMs: Long,
        playing: Boolean,
        nextTitle: String?,
        audio: String?,
        subtitles: String?,
    ) {
        title.text = titleText
        upNext.text = nextTitle?.let { "Up next: $it" } ?: ""
        upNext.visibility = if (nextTitle != null) VISIBLE else GONE
        time.text = "${VideoController.formatTime(positionMs)}  /  ${VideoController.formatTime(durationMs)}"
        val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        progressTrack.post {
            progressFill.layoutParams = progressFill.layoutParams.apply { width = (progressTrack.width * fraction).toInt() }
        }
        playButton.text = if (playing) "❚❚  Pause" else "▶  Play"
        nextButton.visibility = if (nextTitle != null) VISIBLE else GONE
        audioButton.text = "Audio: ${audio ?: "–"}"
        subsButton.text = "Subtitles: ${subtitles ?: "Off"}"
    }

    // --------------------------------------------------------------- views

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun text(sizeSp: Float, bold: Boolean = false, alpha: Float = 1f) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(Color.argb((alpha * 255).toInt(), 0xEE, 0xF8, 0xFB))
        typeface = Typeface.create(runCatching { context.resources.getFont(R.font.sora) }.getOrNull(), if (bold) Typeface.BOLD else Typeface.NORMAL)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        typeface = Typeface.create(font, Typeface.BOLD)
        setTextColor(if (primary) 0xFF04121A.toInt() else 0xFFEEF8FB.toInt())
        gravity = Gravity.CENTER
        minHeight = dp(72)
        minWidth = dp(120)
        setPadding(dp(26), 0, dp(26), 0)
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(if (primary) 0xFF7FE7DA.toInt() else 0x2EAAE1FF)
            if (!primary) setStroke(dp(1), 0x40AAE1FF)
        }
        isClickable = true
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(72)).apply { marginEnd = dp(14) }
    }
}
