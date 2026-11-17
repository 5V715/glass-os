package dev.silas.arboosteroid

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** One notification to show on the glasses. */
data class GlassNotification(val key: String, val app: String, val icon: Drawable?, val title: String, val text: String)

/** In-process hand-off from the listener service to whatever shows the overlay. */
object NotificationBus {
    @Volatile
    var listener: ((GlassNotification) -> Unit)? = null

    fun hasAccess(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        val me = ComponentName(context, GlassNotificationService::class.java).flattenToString()
        return flat.split(':').any { it == me }
    }
}

/**
 * Receives the phone's notifications once the user grants notification access (opt-in).
 * Skips ongoing ones (music, downloads, navigation), group summaries and this app.
 */
class GlassNotificationService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val listener = NotificationBus.listener ?: return
        val n = sbn.notification
        if (sbn.packageName == packageName) return
        if (sbn.isOngoing || (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (n.category == Notification.CATEGORY_PROGRESS || n.category == Notification.CATEGORY_TRANSPORT ||
            n.category == Notification.CATEGORY_SERVICE
        ) return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val pm = packageManager
        val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
        val icon = runCatching { pm.getApplicationIcon(sbn.packageName) }.getOrNull()
        Handler(Looper.getMainLooper()).post { listener(GlassNotification(sbn.key, app, icon, title, text)) }
    }
}

/** Glass cards in the top-right corner of the glasses, above web pages, games and video. */
class NotificationOverlay(context: Context) : LinearLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    private val font: Typeface? = runCatching { context.resources.getFont(R.font.sora) }.getOrNull()

    init {
        orientation = VERTICAL
        gravity = Gravity.END
        isClickable = false
        isFocusable = false
    }

    fun show(n: GlassNotification, showText: Boolean) {
        // Replace an update of the same notification instead of stacking it.
        for (i in 0 until childCount) {
            if (getChildAt(i).tag == n.key) {
                removeViewAt(i)
                break
            }
        }
        while (childCount >= 3) removeViewAt(0)
        val card = card(n, showText)
        card.tag = n.key
        addView(card, LayoutParams(dp(560), LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(14) })
        card.alpha = 0f
        card.translationX = dp(80).toFloat()
        card.animate().alpha(1f).translationX(0f).setDuration(300).start()
        main.postDelayed({
            card.animate().alpha(0f).translationX(dp(80).toFloat()).setDuration(400).withEndAction { removeView(card) }.start()
        }, 7000)
    }

    private fun card(n: GlassNotification, showText: Boolean) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        setPadding(dp(22), dp(18), dp(24), dp(18))
        background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setColor(0xE60A2530.toInt())
            setStroke(dp(1), 0x59AAE1FF)
        }
        elevation = dp(8).toFloat()

        addView(ImageView(context).apply {
            setImageDrawable(n.icon)
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.WHITE) }
            setPadding(dp(6), dp(6), dp(6), dp(6))
            clipToOutline = true
        }, LayoutParams(dp(60), dp(60)).apply { marginEnd = dp(18) })

        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(text(n.app, 16f, 0.65f, bold = false, lines = 1))
            if (n.title.isNotBlank()) addView(text(n.title, 24f, 1f, bold = true, lines = 1))
            if (showText && n.text.isNotBlank()) addView(text(n.text, 21f, 0.85f, bold = false, lines = 3))
            if (!showText) addView(text("New notification", 21f, 0.85f, bold = false, lines = 1))
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun text(value: String, sp: Float, alpha: Float, bold: Boolean, lines: Int) = TextView(context).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(Color.argb((alpha * 255).toInt(), 0xEE, 0xF8, 0xFB))
        typeface = Typeface.create(font, if (bold) Typeface.BOLD else Typeface.NORMAL)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    companion object {
        fun layoutParams(context: Context): FrameLayout.LayoutParams {
            val d = context.resources.displayMetrics.density
            return FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END,
            ).apply { setMargins(0, (36 * d).toInt(), (40 * d).toInt(), 0) }
        }
    }
}
