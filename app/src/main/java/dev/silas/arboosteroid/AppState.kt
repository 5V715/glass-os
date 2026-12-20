package dev.silas.arboosteroid

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val DEFAULT_URL = "https://cloud.boosteroid.com/"
private const val TAG = "ArBoosteroid"
private const val MAX_LOG_LINES = 200

enum class MouseMode(val label: String) {
    /** Script events while the page holds pointer lock, native Android events otherwise. */
    AUTO("Auto"),

    /** Always inject Android MotionEvents into the WebView (trusted events). */
    NATIVE("Native"),

    /** Always dispatch synthetic DOM events via JavaScript. */
    SCRIPT("Script"),
}

/** An item in the offline play queue ("jellyfin" id or "local" uri). */
data class QueueItem(val kind: String, val id: String, val title: String)

enum class Screen { HOME, CONTROL, MEDIA, SETTINGS, LOG, JELLYFIN, BOOST }

data class ModeInfo(val id: Int, val width: Int, val height: Int, val refreshRate: Float, val active: Boolean) {
    val label: String get() = "$width×$height · ${Math.round(refreshRate)} Hz"
}

/** All UI-observable state. Mutate on the main thread only. */
class AppState {
    var url by mutableStateOf(DEFAULT_URL)
    var glassesUrl by mutableStateOf<String?>(null)

    val services = mutableStateListOf<Service>()

    /** Service currently being signed in to on the phone screen (null = sign-in screen closed). */
    var signInService by mutableStateOf<Service?>(null)

    /** Service being added (id not yet in [services]) or edited; null = dialog closed. */
    var editingService by mutableStateOf<Service?>(null)

    /** True while a phone-side text UI needs the physical keyboard. */
    var addressBarFocused by mutableStateOf(false)

    val phoneNeedsKeyboard: Boolean
        get() = signInService != null || editingService != null || screen == Screen.SETTINGS || addressBarFocused
    var displayInfo by mutableStateOf<String?>(null)
    var sensitivity by mutableFloatStateOf(1f)
    var touchSensitivity by mutableFloatStateOf(1.5f)
    var mouseMode by mutableStateOf(MouseMode.AUTO)
    var pointerLocked by mutableStateOf(false)
    var captureActive by mutableStateOf(false)
    var fakePointerLock by mutableStateOf(true)
    var desktopUserAgent by mutableStateOf(true)

    /** Detected physical input devices (updated by the InputDeviceListener). */
    var physicalMouse by mutableStateOf(false)
    var physicalKeyboard by mutableStateOf(false)
    var physicalDevicesSummary by mutableStateOf("none")

    /** Show touchpad / soft keyboard even when physical devices are attached. */
    var forceTouchInput by mutableStateOf(false)
    /** Experimental native Boosteroid client (own stream protocol implementation). */
    var nativeBoost by mutableStateOf(false)
    var boostSignedIn by mutableStateOf(false)
    var boostPhase by mutableStateOf("IDLE")
    var boostMessage by mutableStateOf("Pick a game to start.")
    var boostQueuePosition by mutableStateOf<Int?>(null)
    var boostQueueEta by mutableStateOf<Int?>(null)
    var boostStreaming by mutableStateOf(false)
    var boostGames by mutableStateOf<List<dev.silas.arboosteroid.boost.BoostGame>>(emptyList())
    var boostGamesError by mutableStateOf<String?>(null)

    /** Landscape control panel: touchpad on the left half instead of the right. */
    var touchpadLeft by mutableStateOf(false)
    /** Comma-separated BCP-47 tags for voice input; empty = the phone's languages + German + English. */
    var voiceLanguages by mutableStateOf("")

    fun voiceLanguageList(): List<String> {
        val chosen = voiceLanguages.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (chosen.isNotEmpty()) return chosen
        val phone = android.os.LocaleList.getDefault().let { l -> (0 until l.size()).map { l[it].toLanguageTag() } }
        return (phone + listOf("de-DE", "en-US")).distinctBy { it.substringBefore('-').lowercase() }
    }

    /** The phone is listening for voice input. */
    var voiceListening by mutableStateOf(false)
    var screen by mutableStateOf(Screen.HOME)
    var gamepadActive by mutableStateOf(false)

    /** Supported modes of the glasses' display; 0 = automatic. */
    val displayModes = mutableStateListOf<ModeInfo>()
    var preferredModeId by mutableStateOf(0)
    /** Remembered as WxH@Hz because mode ids change between connections. */
    var preferredModeKey by mutableStateOf("")
    var showCalendar by mutableStateOf(false)
    /** Opt-in: show phone notifications on the glasses (needs notification access). */
    var glassNotifications by mutableStateOf(false)
    var notificationText by mutableStateOf(true)
    var notificationAccess by mutableStateOf(false)
    /** Stats overlay on the glasses (fps, stream, CPU, network, …). */
    var debugOverlay by mutableStateOf(false)
    /** Search engine name from ServiceStore.searchEngines, or "Custom". */
    var searchEngine by mutableStateOf("DuckDuckGo")
    var customSearch by mutableStateOf("")

    /** Magnifier on the glasses: 1 = off. Zooms around the cursor. */
    var magnification by mutableFloatStateOf(1f)
    /** true = follow the cursor (page scaled around it, re-rendered sharp); false = page zoom (reflows). */
    var magnifierFollow by mutableStateOf(true)
    /** Phone screen blacked out at minimum brightness; the whole screen acts as touchpad. */
    var phoneDimmed by mutableStateOf(false)
    /** Pocket mode: phone screen off and all touch input ignored. */
    var pocketMode by mutableStateOf(false)
    /** Intro shown before entering a dark mode: null = none, false = screen off, true = pocket. */
    var dimIntro by mutableStateOf<Boolean?>(null)
    var skipDimIntro by mutableStateOf(false)

    // Local video playback
    var videoTitle by mutableStateOf<String?>(null)
    var videoPlaying by mutableStateOf(false)
    var audioTrackLabel by mutableStateOf<String?>(null)
    var subtitleTrackLabel by mutableStateOf<String?>(null)
    var audioTrackCount by mutableStateOf(0)
    var subtitleTrackCount by mutableStateOf(0)
    val recentVideos = mutableStateListOf<RecentVideo>()
    /** Offline play queue; the next item starts when the current one ends. */
    val playQueue = mutableStateListOf<QueueItem>()

    val logLines = mutableStateListOf<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

    val showTouchpad: Boolean get() = forceTouchInput || !physicalMouse
    val showSoftKeyboard: Boolean get() = forceTouchInput || !physicalKeyboard

    fun log(message: String) {
        Log.d(TAG, message)
        logLines.add("${timeFormat.format(Date())} $message")
        while (logLines.size > MAX_LOG_LINES) logLines.removeAt(0)
    }

    fun load(context: Context) {
        val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        url = p.getString("url", DEFAULT_URL) ?: DEFAULT_URL
        sensitivity = p.getFloat("sensitivity", 1f)
        touchSensitivity = p.getFloat("touchSensitivity", 1.5f)
        mouseMode = runCatching { MouseMode.valueOf(p.getString("mouseMode", null) ?: "") }
            .getOrDefault(MouseMode.AUTO)
        fakePointerLock = p.getBoolean("fakePointerLock", true)
        desktopUserAgent = p.getBoolean("desktopUserAgent", true)
        forceTouchInput = p.getBoolean("forceTouchInput", false)
        touchpadLeft = p.getBoolean("touchpadLeft", false)
        nativeBoost = p.getBoolean("nativeBoost", false)
        voiceLanguages = p.getString("voiceLanguages", "") ?: ""
        preferredModeKey = p.getString("preferredModeKey", "") ?: ""
        showCalendar = p.getBoolean("showCalendar", false)
        glassNotifications = p.getBoolean("glassNotifications", false)
        notificationText = p.getBoolean("notificationText", true)
        searchEngine = p.getString("searchEngine", "DuckDuckGo") ?: "DuckDuckGo"
        customSearch = p.getString("customSearch", "") ?: ""
        magnifierFollow = p.getBoolean("magnifierFollow", true)
        skipDimIntro = p.getBoolean("skipDimIntro", false)
        debugOverlay = p.getBoolean("debugOverlay", false)
    }

    fun save(context: Context) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putString("url", url)
            .putFloat("sensitivity", sensitivity)
            .putFloat("touchSensitivity", touchSensitivity)
            .putString("mouseMode", mouseMode.name)
            .putBoolean("fakePointerLock", fakePointerLock)
            .putBoolean("desktopUserAgent", desktopUserAgent)
            .putBoolean("forceTouchInput", forceTouchInput)
            .putBoolean("touchpadLeft", touchpadLeft)
            .putBoolean("nativeBoost", nativeBoost)
            .putString("voiceLanguages", voiceLanguages)
            .putString("preferredModeKey", preferredModeKey)
            .putBoolean("showCalendar", showCalendar)
            .putBoolean("glassNotifications", glassNotifications)
            .putBoolean("notificationText", notificationText)
            .putString("searchEngine", searchEngine)
            .putString("customSearch", customSearch)
            .putBoolean("magnifierFollow", magnifierFollow)
            .putBoolean("skipDimIntro", skipDimIntro)
            .putBoolean("debugOverlay", debugOverlay)
            .apply()
    }
}

/** Languages offered in Settings → Voice input. */
val VOICE_LANGUAGES = listOf(
    "de-DE" to "Deutsch", "en-US" to "English", "fr-FR" to "Français", "es-ES" to "Español",
    "it-IT" to "Italiano", "nl-NL" to "Nederlands", "pl-PL" to "Polski", "tr-TR" to "Türkçe",
)
