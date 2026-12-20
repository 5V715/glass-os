package dev.silas.arboosteroid

import androidx.compose.material3.FilterChip
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.silas.arboosteroid.jellyfin.JellyfinRepo
import dev.silas.arboosteroid.jellyfin.JellyfinScreen
import dev.silas.arboosteroid.jellyfin.OfflineItem
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

interface GlassesControls {
    val jellyfin: JellyfinRepo
    fun playOffline(item: OfflineItem)
    fun loadUrl(url: String)
    fun showHome()
    fun navigate(input: String)
    fun saveCurrentAsService()
    fun openService(service: Service)
    fun signIn(service: Service)
    fun finishSignIn(openOnGlasses: Boolean)
    fun saveService(service: Service)
    fun deleteService(service: Service)
    fun reload()
    fun goBack()
    fun startCapture()
    fun stopCapture()
    fun toggleSoftKeyboard()
    fun webSettingsChanged()
    fun escapeGame()
    fun setDisplayMode(modeId: Int)
    fun setShowCalendar(enabled: Boolean)
    fun setGlassNotifications(enabled: Boolean)
    fun setDebugOverlay(enabled: Boolean)
    fun voiceSearch()
    fun boostLoadGames()
    fun boostPlay(game: dev.silas.arboosteroid.boost.BoostGame)
    fun boostStop()
    fun boostForgetSession()
    fun askAboutScreen()
    fun setSearchEngine(name: String, custom: String)
    fun setPhoneDimmed(dimmed: Boolean, pocket: Boolean = false)
    /** Shows the full-screen intro first unless the user opted out. */
    fun requestPhoneDimmed(pocket: Boolean)
    fun finishDimIntro(start: Boolean, dontShowAgain: Boolean)

    fun pickVideo()
    fun playRecent(recent: RecentVideo)
    fun videoTogglePlay()
    fun videoSeekBy(deltaMs: Long)
    fun videoSeekTo(positionMs: Long)
    fun videoTracks(type: Int): List<VideoController.TrackOption>
    fun videoSelectTrack(type: Int, index: Int)
    fun videoStop()
    fun videoPositionMs(): Long
    fun videoDurationMs(): Long
}

// ------------------------------------------------------------------ theme

/** "Tide" theme: cool aqua glass on a deep-sea gradient. */
object Palette {
    val Bg = Color(0xFF04121A)
    /** Glass fill (aqua-tinted white at low alpha) and its stronger variant. */
    val Surface = Color(0x14AAE1FF)
    val Surface2 = Color(0x24AAE1FF)
    val Nav = Color(0x1AAAE1FF)
    val Outline = Color(0x33AAE1FF)
    val Highlight = Color(0x1FAAE1FF)
    val Text = Color(0xFFEEF8FB)
    val Muted = Color(0xA8D6ECF4)
    /** Accent fill (translucent teal) and accent text/icon colour. */
    val Accent = Color(0x2E7FE7DA)
    val AccentText = Color(0xFF7FE7DA)
    val Pill = Color(0x2E7FE7DA)
    val Banner = Color(0x1F7FE7DA)
    val Green = Color(0xFF7FE7DA)
    val Danger = Color(0xFFFF9B9B)
    /** Opaque glass colour for menus and dialogs, which can't be see-through. */
    val Solid = Color(0xFF0C2430)
    val tiles = listOf(
        Color(0xFF2FA7C9), Color(0xFF3D7BD9), Color(0xFF2FB38A),
        Color(0xFF6B6FD6), Color(0xFF1F8FA0), Color(0xFF4AA8E8),
    )
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val Sora = FontFamily(
    listOf(300, 400, 500, 600, 700, 800).map { w ->
        Font(R.font.sora, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    },
)

fun appTypography(): Typography {
    val base = Typography()
    fun TextStyle.sora() = copy(fontFamily = Sora)
    return Typography(
        displayLarge = base.displayLarge.sora(), displayMedium = base.displayMedium.sora(), displaySmall = base.displaySmall.sora(),
        headlineLarge = base.headlineLarge.sora(), headlineMedium = base.headlineMedium.sora(), headlineSmall = base.headlineSmall.sora(),
        titleLarge = base.titleLarge.sora(), titleMedium = base.titleMedium.sora(), titleSmall = base.titleSmall.sora(),
        bodyLarge = base.bodyLarge.sora(), bodyMedium = base.bodyMedium.sora(), bodySmall = base.bodySmall.sora(),
        labelLarge = base.labelLarge.sora(), labelMedium = base.labelMedium.sora(), labelSmall = base.labelSmall.sora(),
    )
}

fun appColorScheme(): ColorScheme = darkColorScheme(
    primary = Palette.AccentText,
    onPrimary = Palette.Bg,
    primaryContainer = Palette.Pill,
    onPrimaryContainer = Palette.Text,
    secondaryContainer = Palette.Pill,
    onSecondaryContainer = Palette.Text,
    background = Palette.Bg,
    onBackground = Palette.Text,
    surface = Palette.Solid,
    onSurface = Palette.Text,
    surfaceVariant = Palette.Surface2,
    onSurfaceVariant = Palette.Muted,
    surfaceContainer = Palette.Solid,
    surfaceContainerHigh = Palette.Solid,
    surfaceContainerHighest = Color(0xFF12313F),
    surfaceContainerLow = Palette.Solid,
    outline = Palette.Outline,
    outlineVariant = Palette.Outline,
    error = Palette.Danger,
)

/** Frosted-glass panel: translucent aqua fill with a lit top edge and a hairline border. */
fun Modifier.glass(radius: Dp = 20.dp, strong: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .clip(shape)
        .background(
            Brush.verticalGradient(
                if (strong) listOf(Color(0x2EAAE1FF), Color(0x1AAAE1FF)) else listOf(Color(0x1FAAE1FF), Color(0x0DAAE1FF)),
            ),
        )
        .border(1.dp, Brush.verticalGradient(listOf(Color(0x40AAE1FF), Color(0x14AAE1FF))), shape)
}

/** Deep-sea background with soft aqua/blue light pools (static on the phone to save battery). */
@Composable
fun TideBackground(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxSize()
            .background(Palette.Bg)
            .drawBehind {
                fun pool(cx: Float, cy: Float, r: Float, c: Color) = drawCircle(
                    Brush.radialGradient(listOf(c, Color.Transparent), center = Offset(cx, cy), radius = r),
                    radius = r,
                    center = Offset(cx, cy),
                )
                val w = size.width
                val h = size.height
                pool(w * 0.1f, h * 0.05f, w * 0.95f, Color(0x8C0E5D6E))
                pool(w * 0.95f, h * 0.55f, w * 0.85f, Color(0x701A3F7A))
                pool(w * 0.05f, h * 0.95f, w * 0.8f, Color(0x660B6B5C))
            },
    )
}

private object AppIcons {
    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

    val Mouse = icon(
        "mouse",
        "M13,1.07V9h7c0,-4.08 -3.05,-7.44 -7,-7.93zM4,15c0,4.42 3.58,8 8,8s8,-3.58 8,-8v-4H4v4zM11,1.07C7.05,1.56 4,4.92 4,9h7V1.07z",
    )
    val Mic = icon(
        "Mic",
        "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3zM17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z",
    )
    val Sparkle = icon(
        "Sparkle",
        "M19,9l1.25,-2.75L23,5l-2.75,-1.25L19,1l-1.25,2.75L15,5l2.75,1.25L19,9zM11.5,9.5L9,4L6.5,9.5L1,12l5.5,2.5L9,20l2.5,-5.5L17,12l-5.5,-2.5zM19,15l-1.25,2.75L15,19l2.75,1.25L19,23l1.25,-2.75L23,19l-2.75,-1.25L19,15z",
    )
    val ZoomIn = icon(
        "ZoomIn",
        "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14zM12,10h-2v2L9,12v-2L7,10L7,9h2L9,7h1v2h2v1z",
    )
    val Keyboard = icon(
        "keyboard",
        "M20,5L4,5c-1.1,0 -1.99,0.9 -1.99,2L2,17c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2L22,7c0,-1.1 -0.9,-2 -2,-2zM11,8h2v2h-2L11,8zM11,11h2v2h-2v-2zM8,8h2v2L8,10L8,8zM8,11h2v2L8,13v-2zM7,13L5,13v-2h2v2zM7,10L5,10L5,8h2v2zM16,17L8,17v-2h8v2zM16,13h-2v-2h2v2zM16,10h-2L14,8h2v2zM19,13h-2v-2h2v2zM19,10h-2L17,8h2v2z",
    )
    val Movie = icon(
        "movie",
        "M18,4l2,4h-3l-2,-4h-2l2,4h-3l-2,-4H8l2,4H7L5,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V4h-4z",
    )
    val Pause = icon("pause", "M6,19h4L10,5L6,5v14zM14,5v14h4L18,5h-4z")
    val Replay = icon(
        "replay",
        "M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6 -6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8 -3.58,-8 -8,-8z",
    )
    val Forward = icon(
        "forward",
        "M12,5V1l5,5 -5,5V7c-3.31,0 -6,2.69 -6,6s2.69,6 6,6 6,-2.69 6,-6h2c0,4.42 -3.58,8 -8,8s-8,-3.58 -8,-8 3.58,-8 8,-8z",
    )
    val ScreenOff = icon(
        "screen_off",
        "M17,1.01L7,1c-1.1,0 -2,0.9 -2,2v18c0,1.1 0.9,2 2,2h10c1.1,0 2,-0.9 2,-2V3c0,-1.1 -0.9,-1.99 -2,-1.99zM17,19H7V5h10v14z",
    )
    val Exit = icon(
        "exit",
        "M17,7l-1.41,1.41L18.17,11H8v2h10.17l-2.58,2.58L17,17l5,-5zM4,5h8V3H4c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h8v-2H4V5z",
    )
}

// --------------------------------------------------------------- root

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlScreen(state: AppState, bridge: InputBridge, controls: GlassesControls) {
    if (state.phoneDimmed) {
        // Back does nothing while the screen is off (a pocket can trigger it);
        // exit is the same in both modes: hold both volume buttons for 1 s.
        BackHandler { }
        DimScreen(bridge, pocket = state.pocketMode)
        return
    }
    Box(Modifier.fillMaxSize()) {
        TideBackground()
        val intro = state.dimIntro
        if (intro != null) {
            BackHandler { controls.finishDimIntro(start = false, dontShowAgain = false) }
            DimIntroScreen(pocket = intro, controls = controls)
        } else {
            ScreenContent(state, bridge, controls)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScreenContent(state: AppState, bridge: InputBridge, controls: GlassesControls) {
    state.signInService?.let { service ->
        SignInScreen(service, state, controls)
        return
    }
    state.editingService?.let { service ->
        ServiceDialog(service, isNew = state.services.none { it.id == service.id }, state, controls)
    }
    when (state.screen) {
        Screen.SETTINGS -> {
            BackHandler { state.screen = Screen.HOME }
            SettingsScreen(state, bridge, controls)
            return
        }
        Screen.LOG -> {
            BackHandler { state.screen = Screen.SETTINGS }
            LogScreen(state)
            return
        }
        Screen.JELLYFIN -> {
            BackHandler { state.screen = Screen.HOME }
            JellyfinScreen(state, controls)
            return
        }
        Screen.BOOST -> {
            BackHandler { state.screen = Screen.HOME }
            BoostScreen(state, controls)
            return
        }
        else -> Unit
    }

    val imeVisible = WindowInsets.isImeVisible
    // The tab bar sits at the bottom, and slides up to the top on the Control tab so the
    // touchpad can take the lower part of the screen.
    val atTop = state.screen == Screen.CONTROL
    val progress by animateFloatAsState(if (atTop) 1f else 0f, tween(380, easing = FastOutSlowInEasing), label = "nav")
    var navHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val navH = with(density) { navHeightPx.toDp() }
    val showNav = !imeVisible || atTop
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        val reserved = if (showNav) navH else 0.dp
        Box(
            Modifier
                .fillMaxSize()
                .padding(top = reserved * progress, bottom = reserved * (1f - progress)),
        ) {
            when (state.screen) {
                Screen.CONTROL -> ControlTab(state, bridge, controls)
                Screen.MEDIA -> MediaTab(state, controls)
                else -> HomeTab(state, controls)
            }
        }
        if (showNav) {
            val travel = with(density) { (maxHeight - navH).roundToPx() }
            Box(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { navHeightPx = it.height }
                    .offset { androidx.compose.ui.unit.IntOffset(0, (travel * (1f - progress)).toInt()) },
            ) { BottomNav(state, top = progress > 0.5f) }
        }
    }
}

@Composable
private fun BottomNav(state: AppState, top: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = if (top) 4.dp else 10.dp, top = if (top) 8.dp else 4.dp)
            .glass(24.dp, strong = true)
            .padding(4.dp),
    ) {
        NavItem("Home", Icons.Filled.Home, state.screen == Screen.HOME) { state.screen = Screen.HOME }
        NavItem("Control", AppIcons.Mouse, state.screen == Screen.CONTROL) { state.screen = Screen.CONTROL }
        NavItem("Media", AppIcons.Movie, state.screen == Screen.MEDIA) { state.screen = Screen.MEDIA }
    }
}

@Composable
private fun RowScope.NavItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) Palette.Highlight else Color.Transparent)
            .clickable(onClickLabel = label, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) Palette.Text else Palette.Muted, modifier = Modifier.size(22.dp))
        Text(label, fontSize = 11.sp, color = if (selected) Palette.Text else Palette.Muted, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun Header(title: String, subtitle: String?, online: Boolean?, action: @Composable () -> Unit = {}) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (online != null) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (online) Palette.Green else Palette.Outline),
                        )
                    }
                    Text(subtitle, fontSize = 13.sp, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        action()
    }
}

@Composable
private fun SquareIconButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean = true,
    container: Color = Palette.Surface2,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(container)
            .clickable(enabled = enabled, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = if (enabled) Palette.Text else Palette.Outline, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun Section(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .glass(22.dp)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

private fun tileColor(name: String) = Palette.tiles[Math.floorMod(name.hashCode(), Palette.tiles.size)]

@Composable
private fun LetterIcon(name: String, size: Int = 40) {
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size * 0.28f).dp))
            .background(tileColor(name)),
        contentAlignment = Alignment.Center,
    ) {
        Text(name.trim().take(1).uppercase().ifEmpty { "?" }, fontWeight = FontWeight.Bold, fontSize = (size * 0.45f).sp, color = Color.White)
    }
}

// --------------------------------------------------------------- home tab

@Composable
private fun HomeTab(state: AppState, controls: GlassesControls) {
    val connected = state.displayInfo != null
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(greeting(), fontSize = 13.sp, color = Palette.Muted, letterSpacing = 0.5.sp)
                Text("Glasses", fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
            }
            StatusPill(state)
            Box(
                Modifier
                    .size(44.dp)
                    .glass(14.dp)
                    .clickable(onClickLabel = "Settings") { state.screen = Screen.SETTINGS },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = Palette.Text, modifier = Modifier.size(20.dp)) }
        }

        AddressBar(state, controls, connected)
        OnGlassesCard(state, controls, connected)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Services", fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(
                "Hold a tile to edit",
                fontSize = 12.sp,
                color = Palette.Muted,
            )
        }

        val tiles: List<Any> = state.services +
            (if (state.nativeBoost) listOf(BOOST_TILE) else emptyList()) +
            listOf(VIDEOS_TILE, JELLYFIN_TILE, ADD_TILE)
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { tile ->
                    Box(Modifier.weight(1f)) {
                        when (tile) {
                            is Service -> ServiceTile(tile, state, controls, connected)
                            VIDEOS_TILE -> VideosTile(state)
                            JELLYFIN_TILE -> JellyfinTile(state, controls)
                            BOOST_TILE -> BoostTile(state)
                            else -> AddTile { state.editingService = Service(ServiceStore.newId(), "", "") }
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

private fun greeting(): String {
    val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return when (h) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }
}

@Composable
private fun StatusPill(state: AppState) {
    val connected = state.displayInfo != null
    val mode = state.displayModes.firstOrNull { it.active }
    Row(
        Modifier
            .height(36.dp)
            .glass(18.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (connected) Palette.AccentText else Palette.Outline),
        )
        Text(
            if (!connected) "Not connected" else mode?.let { "${Math.round(it.refreshRate)} Hz" } ?: "Connected",
            fontSize = 13.sp,
        )
    }
}

/** Tile layout shared by all Home tiles: icon left, two lines of text right. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TileFrame(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    dashed: Boolean = false,
    icon: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(68.dp)
            .then(if (dashed) Modifier.clip(RoundedCornerShape(18.dp)).border(1.dp, Palette.Outline, RoundedCornerShape(18.dp)) else Modifier.glass(18.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon()
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, fontSize = 11.sp, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The site's own icon on a white rounded square, or a lettered tile while loading / when there is none. */
@Composable
fun FaviconIcon(url: String, name: String, size: Int = 40) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val icon by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, url) {
        value = Favicons.load(context.applicationContext, url)
    }
    val img = icon
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size * 0.27f).dp))
            .background(if (img != null) Color.White else tileColor(name)),
        contentAlignment = Alignment.Center,
    ) {
        if (img != null) {
            androidx.compose.foundation.Image(
                img,
                contentDescription = null,
                modifier = Modifier
                    .size((size * 0.72f).dp)
                    .clip(RoundedCornerShape((size * 0.12f).dp)),
            )
        } else {
            Text(name.trim().take(1).uppercase().ifEmpty { "?" }, fontWeight = FontWeight.Bold, fontSize = (size * 0.45f).sp, color = Color.White)
        }
    }
}

@Composable
private fun ServiceTile(service: Service, state: AppState, controls: GlassesControls, connected: Boolean) {
    var menu by remember { mutableStateOf(false) }
    Box {
        TileFrame(
            title = service.name,
            subtitle = Uri.parse(service.url).host.orEmpty().removePrefix("www.") +
                if (service.userAgent != UaMode.DEFAULT) " · ${service.userAgent.label}" else "",
            onClick = {
                if (connected) {
                    controls.openService(service)
                    if (!state.physicalMouse) state.screen = Screen.CONTROL
                } else {
                    menu = true
                }
            },
            onLongClick = { menu = true },
        ) { FaviconIcon(service.url, service.name) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Open on glasses") },
                enabled = connected,
                onClick = {
                    menu = false
                    controls.openService(service)
                },
            )
            DropdownMenuItem(text = { Text("Sign in on phone") }, onClick = {
                menu = false
                controls.signIn(service)
            })
            DropdownMenuItem(text = { Text("Edit") }, onClick = {
                menu = false
                state.editingService = service
            })
        }
    }
}

private const val VIDEOS_TILE = "tile:videos"
private const val JELLYFIN_TILE = "tile:jellyfin"
private const val BOOST_TILE = "tile:boost-native"

@Composable
private fun BoostTile(state: AppState) {
    TileFrame(
        title = "Boosteroid native",
        subtitle = when {
            state.boostStreaming -> "Streaming"
            state.boostPhase == "QUEUED" -> "In the queue" + (state.boostQueuePosition?.let { " · #$it" } ?: "")
            !state.boostSignedIn -> "Sign in via the web version"
            else -> "Experimental"
        },
        onClick = { state.screen = Screen.BOOST },
    ) { SymbolIcon(Icons.Filled.PlayArrow) }
}
private const val ADD_TILE = "tile:add"

@Composable
private fun SymbolIcon(icon: ImageVector, tint: Color = Palette.AccentText) {
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(Palette.Accent),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp)) }
}

@Composable
private fun JellyfinTile(state: AppState, controls: GlassesControls) {
    val repo = controls.jellyfin
    val ready = repo.items.count { it.status == OfflineItem.Status.DONE }
    val loading = repo.items.count { it.status == OfflineItem.Status.DOWNLOADING }
    TileFrame(
        title = "Jellyfin offline",
        subtitle = when {
            repo.session == null -> "Sign in to download"
            loading > 0 -> "$ready ready · $loading loading"
            else -> "$ready downloaded"
        },
        onClick = { state.screen = Screen.JELLYFIN },
    ) {
        val server = repo.session?.server
        if (server != null) FaviconIcon(server, "Jellyfin") else SymbolIcon(AppIcons.Movie)
    }
}

@Composable
private fun VideosTile(state: AppState) {
    TileFrame(title = "Local videos", subtitle = "From this phone", onClick = { state.screen = Screen.MEDIA }) {
        SymbolIcon(Icons.Filled.PlayArrow)
    }
}

@Composable
private fun AddTile(onClick: () -> Unit) {
    TileFrame(title = "Add service", subtitle = "", onClick = onClick, dashed = true) {
        SymbolIcon(Icons.Filled.Add, tint = Palette.Muted)
    }
}

@Composable
private fun AddressBar(state: AppState, controls: GlassesControls, connected: Boolean) {
    var input by remember { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    val go = {
        controls.navigate(input)
        input = ""
        focusManager.clearFocus()
    }
    OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        placeholder = { Text("Search or enter address", maxLines = 1) },
        singleLine = true,
        enabled = connected,
        shape = RoundedCornerShape(26.dp),
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = Palette.Muted) },
        trailingIcon = {
            if (input.isBlank()) {
                IconButton(onClick = { controls.voiceSearch() }, enabled = connected, modifier = Modifier.padding(end = 4.dp)) {
                    Icon(
                        AppIcons.Mic,
                        contentDescription = "Voice search",
                        tint = if (state.voiceListening) Palette.AccentText else Palette.Muted,
                    )
                }
            } else {
                Button(
                    onClick = go,
                    enabled = connected,
                    modifier = Modifier.padding(end = 6.dp),
                    shape = RoundedCornerShape(20.dp),
                ) { Text("Go") }
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Palette.Surface2,
            unfocusedContainerColor = Palette.Surface2,
            disabledContainerColor = Palette.Surface2,
            unfocusedBorderColor = Color.Transparent,
            disabledBorderColor = Color.Transparent,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { state.addressBarFocused = it.isFocused },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { go() }),
    )
}

@Composable
private fun OnGlassesCard(state: AppState, controls: GlassesControls, connected: Boolean) {
    Section {
        if (!connected) {
            Text("Plug in the glasses", fontWeight = FontWeight.SemiBold)
            Text(
                "Connect them over USB-C. The Home screen opens on them automatically.",
                fontSize = 13.sp,
                color = Palette.Muted,
            )
            return@Section
        }
        val url = state.glassesUrl
        val video = state.videoTitle
        val isHome = url == null || HomePage.isHome(url)
        val host = url?.let { Uri.parse(it).host }.orEmpty()
        val service = state.services.firstOrNull { !isHome && Uri.parse(it.url).host == host }
        val title = when {
            video != null -> video
            isHome -> "Home"
            service != null -> service.name
            else -> host.ifEmpty { "Web page" }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (url != null && !isHome && video == null) FaviconIcon(url, title, 44) else LetterIcon(title, size = 44)
            Column(Modifier.weight(1f)) {
                Text("ON GLASSES NOW", fontSize = 11.sp, color = Palette.Muted, letterSpacing = 0.8.sp)
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!isHome && video == null && url != null) {
                    Text(url.substringAfter("://"), fontSize = 13.sp, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SquareIconButton(Icons.Filled.Home, "Home on glasses") { controls.showHome() }
            SquareIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { controls.goBack() }
            SquareIconButton(Icons.Filled.Refresh, "Reload") { controls.reload() }
            Spacer(Modifier.weight(1f))
            if (!isHome && video == null) {
                OutlinedButton(onClick = controls::saveCurrentAsService, shape = RoundedCornerShape(12.dp)) {
                    Text("Save as service", color = Palette.Text)
                }
            }
        }
    }
}

// ------------------------------------------------------------ control tab

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlTab(state: AppState, bridge: InputBridge, controls: GlassesControls) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    if (landscape) ControlLandscape(state, bridge, controls) else ControlPortrait(state, bridge, controls)
}

private fun pageLabel(state: AppState): String {
    val page = state.glassesUrl?.let { if (HomePage.isHome(it)) "Home" else Uri.parse(it).host } ?: "Not connected"
    return buildString {
        append(page)
        if (state.pointerLocked) append(" · pointer locked")
        if (state.gamepadActive) append(" · controller")
    }
}

/** Home, magnifier, Ask about this, screen off and settings, shared by both layouts. */
@Composable
private fun ControlToolbar(state: AppState, bridge: InputBridge, controls: GlassesControls, connected: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.weight(1f))
        MagnifierChip(state, bridge)
        SquareIconButton(AppIcons.Sparkle, "Ask about this", enabled = connected) { controls.askAboutScreen() }
        ScreenOffButton(controls, enabled = connected)
        SquareIconButton(Icons.Filled.Settings, "Input settings") { state.screen = Screen.SETTINGS }
    }
}

/** Esc/Tab/⌫, keyboard and Enter next to the arrow keys. */
@Composable
private fun KeyCluster(bridge: InputBridge, controls: GlassesControls, connected: Boolean, dpadSize: androidx.compose.ui.unit.Dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PadKey("Esc", connected, Modifier.weight(1f)) { bridge.pressKey(KeyEvent.KEYCODE_ESCAPE) }
                PadKey("Tab", connected, Modifier.weight(1f)) { bridge.pressKey(KeyEvent.KEYCODE_TAB) }
                PadKey("⌫", connected, Modifier.weight(1f)) { bridge.pressKey(KeyEvent.KEYCODE_DEL) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PadIconKey(Icons.AutoMirrored.Filled.ArrowBack, "Browser back", connected, Modifier.weight(1f), label = "Back") {
                    controls.goBack()
                }
                PadIconKey(AppIcons.Keyboard, "Open keyboard", connected, Modifier.weight(1f), accent = true) {
                    controls.toggleSoftKeyboard()
                }
                PadKey("Enter", connected, Modifier.weight(1.3f)) { bridge.pressKey(KeyEvent.KEYCODE_ENTER) }
            }
        }
        DPad(bridge, connected, dpadSize)
    }
}

/**
 * Portrait: buttons in the upper half, the touchpad fills the whole lower half
 * (edge to edge, where the thumb rests when holding the phone).
 */
@Composable
private fun ControlPortrait(state: AppState, bridge: InputBridge, controls: GlassesControls) {
    val connected = state.displayInfo != null
    BackHandler { state.screen = Screen.HOME }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ControlToolbar(state, bridge, controls, connected)
            ControlBanners(state, controls, connected)
            Spacer(Modifier.weight(1f))
            if (state.showSoftKeyboard) KeyCluster(bridge, controls, connected, 46.dp)
            if (state.showTouchpad) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HoldButton("Left click", Modifier.weight(1f).height(60.dp)) { down -> bridge.button(0, down) }
                    HoldButton("Right click", Modifier.weight(1f).height(60.dp)) { down -> bridge.button(2, down) }
                }
            }
        }
        if (state.showTouchpad) {
            Touchpad(
                bridge,
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                status = pageLabel(state),
                online = connected,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            )
        } else {
            PhysicalMouseHint(Modifier.fillMaxWidth().weight(1f))
        }
    }
}

/**
 * Landscape: one half buttons, the other half (right by default, left via
 * Settings) the full-height touchpad.
 */
@Composable
private fun ControlLandscape(state: AppState, bridge: InputBridge, controls: GlassesControls) {
    val connected = state.displayInfo != null
    BackHandler { state.screen = Screen.HOME }
    val padLeft = state.touchpadLeft
    Row(Modifier.fillMaxSize()) {
        if (padLeft) LandscapePad(state, bridge, connected, padLeft)
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ControlToolbar(state, bridge, controls, connected)
            ControlBanners(state, controls, connected)
            Spacer(Modifier.weight(1f))
            if (state.showSoftKeyboard) KeyCluster(bridge, controls, connected, 46.dp)
            if (state.showTouchpad) {
                Row(Modifier.height(76.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HoldButton("Left click", Modifier.weight(1.4f).fillMaxHeight(), radius = 20.dp) { down -> bridge.button(0, down) }
                    HoldButton("Right click", Modifier.weight(1f).fillMaxHeight(), radius = 20.dp) { down -> bridge.button(2, down) }
                }
            }
        }
        if (!padLeft) LandscapePad(state, bridge, connected, padLeft)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.LandscapePad(state: AppState, bridge: InputBridge, connected: Boolean, padLeft: Boolean) {
    val modifier = Modifier
        .weight(1f)
        .fillMaxHeight()
    if (state.showTouchpad) {
        Touchpad(
            bridge,
            modifier,
            status = pageLabel(state),
            online = connected,
            shape = if (padLeft) RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp) else RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp),
            stripStart = padLeft,
        )
    } else {
        PhysicalMouseHint(modifier)
    }
}

@Composable
private fun ControlBanners(state: AppState, controls: GlassesControls, connected: Boolean) {
    if (state.pointerLocked) {
        Banner(
            icon = AppIcons.Exit,
            title = "A game has the pointer",
            detail = "Exit holds Esc for 2 s · or hold Esc on a keyboard",
            button = "Exit game focus",
            onClick = controls::escapeGame,
        )
    }
    if (state.physicalMouse) {
        Banner(
            icon = AppIcons.Mouse,
            title = state.physicalDevicesSummary,
            detail = if (state.captureActive) "Captured · Right Ctrl releases" else "Capture to control the glasses",
            button = if (state.captureActive) "Release" else "Capture",
            enabled = connected,
            onClick = { if (state.captureActive) controls.stopCapture() else controls.startCapture() },
        )
    }
}

@Composable
private fun PhysicalMouseHint(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            "Mouse and keyboard connected.\nThe touchpad can be turned on in Settings.",
            color = Palette.Muted,
            textAlign = TextAlign.Center,
            fontSize = 13.sp,
        )
    }
}

/** Magnifier level as a chip; tap for levels and style. */
@Composable
private fun MagnifierChip(state: AppState, bridge: InputBridge, modifier: Modifier = Modifier) {
    var menu by remember { mutableStateOf(false) }
    val levels = listOf(1f, 1.5f, 2f, 3f)
    val names = listOf("Off", "1.5×", "2×", "3×")
    val current = names[levels.indexOf(state.magnification).coerceAtLeast(0)]
    Box {
        Row(
            modifier
                .height(44.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(if (state.magnification > 1f) Palette.Accent else Palette.Surface2)
                .clickable(onClickLabel = "Magnifier") { menu = true }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Icon(AppIcons.ZoomIn, contentDescription = null, tint = Palette.Text, modifier = Modifier.size(18.dp))
            Text(current, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            Text("Magnifier", fontSize = 12.sp, color = Palette.Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            levels.forEachIndexed { i, level ->
                DropdownMenuItem(
                    text = { Text(names[i], fontWeight = if (level == state.magnification) FontWeight.Bold else FontWeight.Normal) },
                    onClick = {
                        state.magnification = level
                        bridge.applyMagnifier()
                        menu = false
                    },
                )
            }
            Text("Style", fontSize = 12.sp, color = Palette.Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            listOf("Follow cursor" to true, "Page zoom" to false).forEach { (label, follow) ->
                DropdownMenuItem(
                    text = { Text(label, fontWeight = if (state.magnifierFollow == follow) FontWeight.Bold else FontWeight.Normal) },
                    onClick = {
                        state.magnifierFollow = follow
                        bridge.applyMagnifier()
                        menu = false
                    },
                )
            }
        }
    }
}

@Composable
private fun PadKey(label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Surface2)
            .border(1.dp, Palette.Outline, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) Palette.Text else Palette.Outline)
    }
}

@Composable
private fun PadIconKey(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    modifier: Modifier,
    accent: Boolean = false,
    label: String? = null,
    onClick: () -> Unit,
) {
    val tint = if (!enabled) Palette.Outline else if (accent) Palette.AccentText else Palette.Text
    Row(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (accent) Palette.Accent else Palette.Surface2)
            .border(1.dp, if (accent) Color(0x597FE7DA) else Palette.Outline, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClickLabel = description, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = if (label == null) description else null, tint = tint, modifier = Modifier.size(20.dp))
        if (label != null) Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = tint)
    }
}

/** Inverted-T arrow keys. */
@Composable
private fun DPad(bridge: InputBridge, enabled: Boolean, size: androidx.compose.ui.unit.Dp) {
    @Composable
    fun Arrow(icon: ImageVector, code: Int) =
        PadIconKey(icon, "Arrow key", enabled, Modifier.size(size)) { bridge.pressKey(code) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Arrow(Icons.Filled.KeyboardArrowUp, KeyEvent.KEYCODE_DPAD_UP)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Arrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, KeyEvent.KEYCODE_DPAD_LEFT)
            Arrow(Icons.Filled.KeyboardArrowDown, KeyEvent.KEYCODE_DPAD_DOWN)
            Arrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, KeyEvent.KEYCODE_DPAD_RIGHT)
        }
    }
}

@Composable
private fun Banner(
    icon: ImageVector,
    title: String,
    detail: String,
    button: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.Banner)
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Palette.AccentText, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 12.sp, color = Color(0xFFA9B3C8))
        }
        Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp)) { Text(button) }
    }
}

@Composable
private fun KeyButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(44.dp)
            .widthIn(min = 44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Surface2)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) Palette.Text else Palette.Outline,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Button that reports press and release, so click-and-hold (drag) works. */
@Composable
private fun HoldButton(label: String, modifier: Modifier, radius: androidx.compose.ui.unit.Dp = 18.dp, onChange: (Boolean) -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .clip(RoundedCornerShape(radius))
            .background(if (pressed) Palette.Accent else Palette.Surface2)
            .border(1.dp, Palette.Outline, RoundedCornerShape(radius))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    pressed = true
                    onChange(true)
                    tryAwaitRelease()
                    onChange(false)
                    pressed = false
                })
            },
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

/**
 * One finger: move. Tap: left click. Two-finger tap: right click.
 * Two-finger drag: scroll. Strip on the right: scroll.
 */
@Composable
private fun Touchpad(
    bridge: InputBridge,
    modifier: Modifier,
    status: String? = null,
    online: Boolean = false,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(26.dp),
    stripStart: Boolean = false,
) {
    Box(
        modifier
            .clip(shape)
            .background(Palette.Surface)
            .border(1.dp, Palette.Outline, shape),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .touchpadGestures(bridge),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Drag to move · tap to click\nTwo fingers: tap = right click, drag = scroll",
                color = Palette.Muted,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(start = if (stripStart) 48.dp else 0.dp, end = if (stripStart) 0.dp else 48.dp),
            )
        }
        if (status != null) {
            Row(
                Modifier
                    .align(if (stripStart) Alignment.TopEnd else Alignment.TopStart)
                    .padding(start = if (stripStart) 64.dp else 16.dp, top = 12.dp, end = if (stripStart) 16.dp else 64.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (online) Palette.Green else Palette.Outline))
                Text(status, fontSize = 12.sp, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            Modifier
                .align(if (stripStart) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(10.dp),
        ) { ScrollStrip(bridge) }
    }
}

/**
 * One finger: move. Tap: left click. Two-finger tap: right click. Two-finger drag: scroll.
 * Optional long press (no movement, ~0.8 s) for [onLongPress].
 */
private fun Modifier.touchpadGestures(bridge: InputBridge, onLongPress: (() -> Unit)? = null) =
    this.pointerInput(bridge, onLongPress) {
                    awaitEachGesture {
                        val first = awaitFirstDown(requireUnconsumed = false)
                        val start = first.uptimeMillis
                        var moved = 0f
                        var maxPointers = 1
                        var end = start
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            maxPointers = max(maxPointers, pressed.size)
                            if (pressed.size >= 2) {
                                val dy = pressed.map { it.positionChange().y }.average().toFloat()
                                moved += abs(dy)
                                if (moved > viewConfiguration.touchSlop && dy != 0f) bridge.scroll(-dy / 30f, 0f)
                            } else if (pressed.size == 1 && maxPointers == 1) {
                                val d = pressed[0].positionChange()
                                moved += abs(d.x) + abs(d.y)
                                if (moved > viewConfiguration.touchSlop) bridge.moveRelative(d.x, d.y, fromTouch = true)
                            }
                            event.changes.forEach { it.consume() }
                            end = event.changes.maxOf { it.uptimeMillis }
                            if (pressed.isEmpty()) break
                        }
                        val still = moved <= viewConfiguration.touchSlop
                        if (still && onLongPress != null && maxPointers == 1 && end - start >= 800) {
                            onLongPress()
                        } else if (still && end - start < 300) {
                            bridge.click(if (maxPointers >= 2) 2 else 0)
                        }
                    }
                }

/** Screen-off button with a choice between touchpad mode and pocket mode. */
@Composable
private fun ScreenOffButton(controls: GlassesControls, enabled: Boolean) {
    var menu by remember { mutableStateOf(false) }
    Box {
        SquareIconButton(AppIcons.ScreenOff, "Turn phone screen off", enabled = enabled) { menu = true }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text("Screen off")
                        Text("Black screen stays a touchpad", fontSize = 12.sp, color = Palette.Muted)
                    }
                },
                onClick = {
                    menu = false
                    controls.requestPhoneDimmed(pocket = false)
                },
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("Pocket mode")
                        Text("Touch disabled · mouse, keyboard, controller still work", fontSize = 12.sp, color = Palette.Muted)
                    }
                },
                onClick = {
                    menu = false
                    controls.requestPhoneDimmed(pocket = true)
                },
            )
            Text(
                "Exit either: hold both volume buttons for 1 s",
                fontSize = 12.sp,
                color = Palette.Muted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * Full-screen explanation before the phone goes dark. The "Got it" button fills up
 * over 10 s; when full (or tapped) the selected mode starts.
 */
@Composable
private fun DimIntroScreen(pocket: Boolean, controls: GlassesControls) {
    var dontShowAgain by remember { mutableStateOf(false) }
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, androidx.compose.animation.core.tween(10_000, easing = androidx.compose.animation.core.LinearEasing))
        controls.finishDimIntro(start = true, dontShowAgain = dontShowAgain)
    }
    val secondsLeft = kotlin.math.ceil((1f - progress.value) * 10f).toInt()

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Spacer(Modifier.weight(1f))
        Text(if (pocket) "Pocket mode" else "Screen off", fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text(
            if (pocket) {
                "The phone screen goes black and ignores every touch, so it's safe in your pocket. " +
                    "A mouse, keyboard or controller keeps controlling the glasses."
            } else {
                "The phone screen goes black at minimum brightness. The whole black screen stays a touchpad: " +
                    "drag to move, tap to click, two fingers to scroll or right-click."
            },
            fontSize = 16.sp,
            color = Palette.Muted,
            lineHeight = 24.sp,
        )

        Row(
            Modifier
                .fillMaxWidth()
                .glass(22.dp)
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            VolumeKeysIllustration()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("To turn the screen back on", fontSize = 13.sp, color = Palette.Muted)
                Text("Hold both volume buttons for 1 second", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp)
                Text("You'll feel a short vibration.", fontSize = 13.sp, color = Palette.Muted)
            }
        }

        Spacer(Modifier.weight(1f))

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { dontShowAgain = !dontShowAgain }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Checkbox(checked = dontShowAgain, onCheckedChange = { dontShowAgain = it })
            Text("Don't show this again", fontSize = 15.sp)
        }

        // Dismiss button: the 10 s countdown fills its background.
        Box(
            Modifier
                .fillMaxWidth()
                .height(58.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Palette.Surface2)
                .border(1.dp, Palette.Outline, RoundedCornerShape(18.dp))
                .clickable(onClickLabel = "Start now") { controls.finishDimIntro(start = true, dontShowAgain = dontShowAgain) },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .fillMaxWidth(progress.value)
                    .background(Color(0x667FE7DA)),
            )
            Text(
                "Got it · starting in ${secondsLeft.coerceAtLeast(0)} s",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        TextButton(
            onClick = { controls.finishDimIntro(start = false, dontShowAgain = dontShowAgain) },
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) { Text("Cancel", color = Palette.Muted) }
    }
}

/** Phone outline with the two volume buttons highlighted. */
@Composable
private fun VolumeKeysIllustration() {
    Box(Modifier.size(width = 64.dp, height = 112.dp)) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .size(width = 52.dp, height = 104.dp)
                .border(2.dp, Palette.Muted, RoundedCornerShape(12.dp)),
        )
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 22.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(2) {
                Box(
                    Modifier
                        .size(width = 8.dp, height = 22.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Palette.AccentText),
                )
            }
        }
    }
}

@Composable
private fun DimScreen(bridge: InputBridge, pocket: Boolean) {
    var hintVisible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(5000)
        hintVisible = false
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .then(
                if (pocket) {
                    // Swallow every touch so nothing reaches the UI underneath.
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false).consume()
                            do {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                } else {
                    Modifier.touchpadGestures(bridge)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (hintVisible) {
            Text(
                (if (pocket) "Pocket mode · touch disabled" else "Screen off · the whole screen is a touchpad") +
                    "\nHold both volume buttons for 1 s to turn the screen back on",
                color = Color(0xFF4A5560),
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ScrollStrip(bridge: InputBridge) {
    Box(
        Modifier
            .width(42.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(21.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Highlight, RoundedCornerShape(21.dp))
            .pointerInput(bridge) {
                detectVerticalDragGestures { change, dy ->
                    change.consume()
                    bridge.scroll(-dy / 30f, 0f)
                }
            },
    ) {
        Icon(
            Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = Palette.Muted,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(18.dp),
        )
        Box(
            Modifier
                .align(Alignment.Center)
                .width(3.dp)
                .fillMaxHeight(0.6f)
                .clip(RoundedCornerShape(2.dp))
                .background(Palette.Outline),
        )
        Icon(
            Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Palette.Muted,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).size(18.dp),
        )
    }
}

// -------------------------------------------------------------- media tab

@Composable
private fun MediaTab(state: AppState, controls: GlassesControls) {
    val connected = state.displayInfo != null
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Header("Media", if (connected) null else "Glasses not connected", online = if (connected) null else false) {
            if (connected) {
                ScreenOffButton(controls, enabled = true)
                Spacer(Modifier.width(8.dp))
            }
            Button(onClick = controls::pickVideo, enabled = connected, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open video")
            }
        }

        state.videoTitle?.let { title -> NowPlaying(state, controls, title) }

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.Surface)
                .clickable { state.screen = Screen.JELLYFIN }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Jellyfin offline", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "${controls.jellyfin.items.count { it.status == OfflineItem.Status.DONE }} downloaded · browse and download",
                    fontSize = 12.sp,
                    color = Palette.Muted,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Palette.Muted)
        }

        if (state.recentVideos.isNotEmpty()) {
            Text("Recent", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Column {
                state.recentVideos.forEach { recent ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = connected, onClickLabel = "Play on glasses") { controls.playRecent(recent) }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Palette.Surface2),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Palette.Muted) }
                        Column(Modifier.weight(1f)) {
                            Text(recent.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val detail = when {
                                recent.positionMs > 5_000 -> "Resume at ${VideoController.formatTime(recent.positionMs)}"
                                recent.durationMs > 0 -> VideoController.formatTime(recent.durationMs)
                                else -> "Not started"
                            }
                            Text(detail, fontSize = 12.sp, color = Palette.Muted)
                        }
                    }
                }
            }
        } else if (state.videoTitle == null) {
            Text(
                "Open a video file from this phone, an SD card, a USB drive or a cloud app. It plays full-screen on the glasses.",
                color = Palette.Muted,
                fontSize = 14.sp,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NowPlaying(state: AppState, controls: GlassesControls, title: String) {
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(title) {
        while (true) {
            position = controls.videoPositionMs()
            duration = controls.videoDurationMs()
            delay(500)
        }
    }
    Section {
        Column {
            Text("PLAYING ON GLASSES", fontSize = 11.sp, color = Palette.Muted, letterSpacing = 0.8.sp)
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column {
            val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            Slider(
                value = dragging ?: fraction,
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { controls.videoSeekTo((it * duration).toLong()) }
                    dragging = null
                },
                enabled = duration > 0,
            )
            Row {
                Text(VideoController.formatTime(position), fontSize = 12.sp, color = Palette.Muted, modifier = Modifier.weight(1f))
                Text("−" + VideoController.formatTime(duration - position), fontSize = 12.sp, color = Palette.Muted)
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(AppIcons.Replay, "Back 10 seconds", 56) { controls.videoSeekBy(-10_000) }
            RoundButton(
                if (state.videoPlaying) AppIcons.Pause else Icons.Filled.PlayArrow,
                if (state.videoPlaying) "Pause" else "Play",
                76,
                container = Palette.Text,
                tint = Palette.Bg,
            ) { controls.videoTogglePlay() }
            RoundButton(AppIcons.Forward, "Forward 30 seconds", 56) { controls.videoSeekBy(30_000) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TrackDropdown("Audio", state.audioTrackLabel ?: "–", state.audioTrackCount > 1, androidx.media3.common.C.TRACK_TYPE_AUDIO, controls)
            TrackDropdown("Subtitles", state.subtitleTrackLabel ?: "Off", state.subtitleTrackCount > 0, androidx.media3.common.C.TRACK_TYPE_TEXT, controls)
            KeyButton("Stop", true) { controls.videoStop() }
        }
    }
}

@Composable
private fun RoundButton(
    icon: ImageVector,
    description: String,
    size: Int,
    container: Color = Palette.Surface2,
    tint: Color = Palette.Text,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(container)
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size((size * 0.42f).dp)) }
}

// --------------------------------------------------------------- settings

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsScreen(state: AppState, bridge: InputBridge, controls: GlassesControls) {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { state.screen = Screen.HOME }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Caption("Input")
            Group {
                SwitchItem(
                    "Touchpad on the left",
                    "Landscape control panel: touchpad on the left half, buttons on the right",
                    state.touchpadLeft,
                ) { state.touchpadLeft = it }
                Divider()
                DropdownSetting(
                    "Mouse injection",
                    "Auto uses script events while a game locks the pointer",
                    MouseMode.entries.map { it.label },
                    MouseMode.entries.indexOf(state.mouseMode),
                ) {
                    state.mouseMode = MouseMode.entries[it]
                    bridge.onModeChanged()
                }
                Divider()
                SliderItem("Mouse sensitivity", state.sensitivity, 0.1f..5f) { state.sensitivity = it }
                Divider()
                SliderItem("Touchpad sensitivity", state.touchSensitivity, 0.2f..6f) { state.touchSensitivity = it }
                Divider()
                SwitchItem(
                    "Always show touchpad and keyboard",
                    "Even when a mouse or keyboard is connected",
                    state.forceTouchInput,
                ) { state.forceTouchInput = it }
            }

            Caption("Glasses display")
            Group {
                if (state.displayModes.isEmpty()) {
                    Text(
                        "Connect the glasses to choose a display mode.",
                        fontSize = 13.sp,
                        color = Palette.Muted,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    val modes = state.displayModes.toList()
                    DropdownSetting(
                        "Display mode",
                        "Resolution and refresh rate of the glasses",
                        listOf("Automatic") + modes.map { it.label },
                        if (state.preferredModeId == 0) 0 else modes.indexOfFirst { it.id == state.preferredModeId } + 1,
                        optionDetail = { i -> if (i == 0) "Let the phone decide" else if (modes[i - 1].active) "Active now" else null },
                    ) { i -> controls.setDisplayMode(if (i == 0) 0 else modes[i - 1].id) }
                }
            }

            if (BuildConfig.NOTIFICATIONS) Caption("Notifications")
            if (BuildConfig.NOTIFICATIONS) Group {
                SwitchItem(
                    "Show notifications on the glasses",
                    when {
                        !state.glassNotifications -> "Off · incoming notifications appear as a card over anything on the glasses"
                        state.notificationAccess -> "On · ongoing ones (music, downloads, navigation) are skipped"
                        else -> "Needs notification access – tap to open the system setting"
                    },
                    state.glassNotifications,
                ) { controls.setGlassNotifications(it) }
                if (state.glassNotifications) {
                    Divider()
                    SwitchItem("Show message text", "Off: only app and sender/title are shown", state.notificationText) {
                        state.notificationText = it
                    }
                }
            }

            Caption("Voice input")
            Group {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Languages you speak", fontSize = 15.sp)
                    Text(
                        "Recognition listens for all selected languages (automatic switching needs Android 14+). " +
                            "The first one is used when the phone can't tell.",
                        fontSize = 12.sp,
                        color = Palette.Muted,
                    )
                    val selected = state.voiceLanguageList()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        VOICE_LANGUAGES.forEach { (tag, name) ->
                            val on = selected.any { it.equals(tag, true) }
                            FilterChip(
                                selected = on,
                                onClick = {
                                    val next = if (on) selected.filterNot { it.equals(tag, true) } else selected + tag
                                    if (next.isNotEmpty()) state.voiceLanguages = next.joinToString(",")
                                },
                                label = { Text(name) },
                            )
                        }
                    }
                }
            }

            Caption("Search")
            Group {
                val engines = ServiceStore.searchEngines.map { it.first } + "Custom"
                DropdownSetting(
                    "Search engine",
                    "Used for searches from the address bar and the glasses",
                    engines,
                    engines.indexOf(state.searchEngine).coerceAtLeast(0),
                    optionDetail = { i -> if (engines[i] == "Custom") "Your own URL with %s for the search terms" else null },
                ) { i -> controls.setSearchEngine(engines[i], state.customSearch) }
                if (state.searchEngine == "Custom") {
                    var custom by remember { mutableStateOf(state.customSearch) }
                    OutlinedTextField(
                        value = custom,
                        onValueChange = { custom = it },
                        label = { Text("e.g. https://search.example.com/?q=%s") },
                        singleLine = true,
                        isError = custom.isNotBlank() && "%s" !in custom,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { controls.setSearchEngine("Custom", custom) }),
                    )
                    TextButton(
                        onClick = { controls.setSearchEngine("Custom", custom) },
                        enabled = "%s" in custom,
                        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
                    ) { Text("Use this URL") }
                }
            }

            Caption("Phone screen")
            Group {
                SwitchItem("Explain screen off & pocket mode", "Full-screen intro with countdown before the screen goes dark", !state.skipDimIntro) {
                    state.skipDimIntro = !it
                }
            }

            Caption("Home screen")
            Group {
                SwitchItem("Show calendar", "Upcoming events from this phone's calendars", state.showCalendar) {
                    controls.setShowCalendar(it)
                }
            }

            Caption("Boosteroid")
            Group {
                SwitchItem(
                    "Native Boosteroid (experimental)",
                    "Own stream client instead of the web version · adds a tile on Home. Reuses your web session",
                    state.nativeBoost,
                ) { state.nativeBoost = it }
            }

            Caption("Web")
            Group {
                SwitchItem("Desktop user agent", "Glasses only · reloads the page", state.desktopUserAgent) {
                    state.desktopUserAgent = it
                    controls.webSettingsChanged()
                }
                Divider()
                SwitchItem("Fake pointer lock", "Needed for mouse-look in games · reloads", state.fakePointerLock) {
                    state.fakePointerLock = it
                    controls.webSettingsChanged()
                }
            }

            Caption("Diagnostics")
            Group {
                SwitchItem(
                    "Debug overlay on the glasses",
                    if (state.debugOverlay) {
                        "On · fps, frame times, stream, video, input, CPU, network, battery. Reload a page to see its WebRTC stream stats"
                    } else {
                        "Off · live performance stats in the top-left corner"
                    },
                    state.debugOverlay,
                ) { controls.setDebugOverlay(it) }
                Divider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { state.screen = Screen.LOG }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Event log", fontSize = 15.sp)
                        Text("Display, input and page events", fontSize = 12.sp, color = Palette.Muted)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Palette.Muted)
                }
                Divider()
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Status", fontSize = 15.sp)
                    listOf(
                        "Glasses: ${state.displayInfo ?: "not connected"}",
                        "Input devices: ${state.physicalDevicesSummary}",
                        "Controller forwarded: ${if (state.gamepadActive) "yes" else "not yet"}",
                        "Native mouse buttons: ${if (bridge.nativeButtonsAvailable) "available" else "unavailable"}",
                    ).forEach { Text(it, fontSize = 12.sp, color = Palette.Muted) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Surface2)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val isSelected = index == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (isSelected) Palette.Accent else Color.Transparent)
                    .clickable { onSelect(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 14.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) Palette.AccentText else Palette.Muted,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Button showing the current track; opens a dropdown of all tracks. */
@Composable
private fun TrackDropdown(label: String, current: String, enabled: Boolean, type: Int, controls: GlassesControls) {
    var open by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(emptyList<VideoController.TrackOption>()) }
    Box {
        KeyButton("$label: $current ▾", enabled) {
            options = controls.videoTracks(type)
            open = options.isNotEmpty()
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, o ->
                DropdownMenuItem(
                    text = { Text(o.label, fontWeight = if (o.selected) FontWeight.Bold else FontWeight.Normal) },
                    trailingIcon = if (o.selected) ({ Icon(Icons.Filled.Check, contentDescription = "Selected", tint = Palette.AccentText) }) else null,
                    onClick = {
                        controls.videoSelectTrack(type, i)
                        open = false
                    },
                )
            }
        }
    }
}

/** Settings row showing the current choice; tap opens a dropdown with all options. */
@Composable
fun DropdownSetting(
    title: String,
    detail: String?,
    options: List<String>,
    selected: Int,
    optionDetail: (Int) -> String? = { null },
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp,
    onSelect: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = title) { open = true }
                .padding(horizontal = horizontalPadding, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp)
                if (detail != null) Text(detail, fontSize = 12.sp, color = Palette.Muted)
            }
            Text(
                options.getOrNull(selected) ?: "–",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Palette.AccentText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 180.dp),
            )
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Palette.Muted)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, o ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(o, fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal)
                            optionDetail(i)?.let { Text(it, fontSize = 12.sp, color = Palette.Muted) }
                        }
                    },
                    trailingIcon = if (i == selected) ({ Icon(Icons.Filled.Check, contentDescription = "Selected", tint = Palette.AccentText) }) else null,
                    onClick = {
                        open = false
                        onSelect(i)
                    },
                )
            }
        }
    }
}

@Composable
private fun ModeItem(label: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 15.sp)
            if (detail != null) Text(detail, fontSize = 12.sp, color = Palette.Muted)
        }
        if (selected) Icon(Icons.Filled.Check, contentDescription = "Selected", tint = Palette.AccentText)
    }
}

@Composable
private fun Caption(text: String) {
    Text(
        text.uppercase(),
        fontSize = 12.sp,
        color = Palette.Muted,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
    )
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .glass(18.dp),
        content = content,
    )
}

@Composable
private fun Divider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Palette.Surface2),
    )
}

@Composable
private fun SliderItem(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row {
            Text(label, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(String.format(Locale.ROOT, "%.2f×", value), fontSize = 14.sp, color = Palette.Muted)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun SwitchItem(label: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 15.sp)
            Text(detail, fontSize = 12.sp, color = Palette.Muted)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun LogScreen(state: AppState) {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { state.screen = Screen.SETTINGS }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Event log", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { state.logLines.clear() }) { Text("Clear") }
        }
        val listState = rememberLazyListState()
        LaunchedEffect(state.logLines.size) {
            if (state.logLines.isNotEmpty()) listState.scrollToItem(state.logLines.lastIndex)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
        ) {
            items(state.logLines) { line ->
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp, color = Palette.Muted)
            }
        }
    }
}
