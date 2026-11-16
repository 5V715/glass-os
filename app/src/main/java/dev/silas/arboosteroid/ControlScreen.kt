package dev.silas.arboosteroid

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
    fun setPhoneDimmed(dimmed: Boolean)

    fun pickVideo()
    fun playRecent(recent: RecentVideo)
    fun videoTogglePlay()
    fun videoSeekBy(deltaMs: Long)
    fun videoSeekTo(positionMs: Long)
    fun videoCycleAudio()
    fun videoCycleSubtitles()
    fun videoStop()
    fun videoPositionMs(): Long
    fun videoDurationMs(): Long
}

// ------------------------------------------------------------------ theme

object Palette {
    val Bg = Color(0xFF0F1115)
    val Surface = Color(0xFF181B21)
    val Surface2 = Color(0xFF22262E)
    val Nav = Color(0xFF151820)
    val Outline = Color(0xFF343944)
    val Text = Color(0xFFEEF0F4)
    val Muted = Color(0xFF9AA1AD)
    val Accent = Color(0xFF3D63E0)
    val AccentText = Color(0xFF8AA6FF)
    val Pill = Color(0xFF2B3550)
    val Banner = Color(0xFF1B2238)
    val Green = Color(0xFF3ECF8E)
    val tiles = listOf(
        Color(0xFF4F7CFF), Color(0xFFE0556B), Color(0xFF2FB38A),
        Color(0xFFE8A33D), Color(0xFF9B6BF2), Color(0xFF2FA7C9),
    )
}

fun appColorScheme(): ColorScheme = darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Color.White,
    primaryContainer = Palette.Pill,
    onPrimaryContainer = Palette.Text,
    secondaryContainer = Palette.Pill,
    onSecondaryContainer = Palette.Text,
    background = Palette.Bg,
    onBackground = Palette.Text,
    surface = Palette.Bg,
    onSurface = Palette.Text,
    surfaceVariant = Palette.Surface2,
    onSurfaceVariant = Palette.Muted,
    surfaceContainer = Palette.Nav,
    surfaceContainerHigh = Palette.Surface,
    surfaceContainerHighest = Palette.Surface2,
    outline = Palette.Outline,
)

private object AppIcons {
    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

    val Mouse = icon(
        "mouse",
        "M13,1.07V9h7c0,-4.08 -3.05,-7.44 -7,-7.93zM4,15c0,4.42 3.58,8 8,8s8,-3.58 8,-8v-4H4v4zM11,1.07C7.05,1.56 4,4.92 4,9h7V1.07z",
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
        BackHandler { controls.setPhoneDimmed(false) }
        DimScreen(bridge) { controls.setPhoneDimmed(false) }
        return
    }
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
        else -> Unit
    }

    val imeVisible = WindowInsets.isImeVisible
    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.Bg)
            .safeDrawingPadding(),
    ) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (state.screen) {
                Screen.CONTROL -> ControlTab(state, bridge, controls)
                Screen.MEDIA -> MediaTab(state, controls)
                else -> HomeTab(state, controls)
            }
        }
        if (!imeVisible) BottomNav(state)
    }
}

@Composable
private fun BottomNav(state: AppState) {
    NavigationBar(containerColor = Palette.Nav) {
        val colors = NavigationBarItemDefaults.colors(
            selectedIconColor = Palette.Text,
            selectedTextColor = Palette.Text,
            indicatorColor = Palette.Pill,
            unselectedIconColor = Palette.Muted,
            unselectedTextColor = Palette.Muted,
        )
        NavigationBarItem(
            selected = state.screen == Screen.HOME,
            onClick = { state.screen = Screen.HOME },
            icon = { Icon(Icons.Filled.Home, contentDescription = null) },
            label = { Text("Home") },
            colors = colors,
        )
        NavigationBarItem(
            selected = state.screen == Screen.CONTROL,
            onClick = { state.screen = Screen.CONTROL },
            icon = { Icon(AppIcons.Mouse, contentDescription = null) },
            label = { Text("Control") },
            colors = colors,
        )
        NavigationBarItem(
            selected = state.screen == Screen.MEDIA,
            onClick = { state.screen = Screen.MEDIA },
            icon = { Icon(AppIcons.Movie, contentDescription = null) },
            label = { Text("Media") },
            colors = colors,
        )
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
            .clip(RoundedCornerShape(20.dp))
            .background(Palette.Surface)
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Header(
            "AR Boosteroid",
            state.displayInfo ?: "Glasses not connected",
            online = connected,
        ) { SquareIconButton(Icons.Filled.Settings, "Settings") { state.screen = Screen.SETTINGS } }

        AddressBar(state, controls, connected)
        OnGlassesCard(state, controls, connected)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Services", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { state.editingService = Service(ServiceStore.newId(), "", "") }) {
                Text("+ Add", color = Palette.AccentText, fontWeight = FontWeight.SemiBold)
            }
        }

        val tiles: List<Any> = state.services + listOf(VIDEOS_TILE, JELLYFIN_TILE)
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { tile ->
                    Box(Modifier.weight(1f)) {
                        when (tile) {
                            is Service -> ServiceTile(tile, state, controls, connected)
                            VIDEOS_TILE -> VideosTile(state)
                            else -> JellyfinTile(state, controls)
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Text(
            "Tap a tile to open it on the glasses · hold for sign-in and edit",
            fontSize = 12.sp,
            color = Palette.Muted,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ServiceTile(service: Service, state: AppState, controls: GlassesControls, connected: Boolean) {
    var menu by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Palette.Surface)
            .combinedClickable(
                onClickLabel = "Open on glasses",
                onLongClickLabel = "More actions",
                onClick = {
                    if (connected) {
                        controls.openService(service)
                        if (!state.physicalMouse) state.screen = Screen.CONTROL
                    } else {
                        menu = true
                    }
                },
                onLongClick = { menu = true },
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LetterIcon(service.name)
        Column {
            Text(service.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detail = Uri.parse(service.url).host.orEmpty() +
                if (service.userAgent != UaMode.DEFAULT) " · ${service.userAgent.label}" else ""
            Text(detail, fontSize = 12.sp, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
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

@Composable
private fun JellyfinTile(state: AppState, controls: GlassesControls) {
    val repo = controls.jellyfin
    val ready = repo.items.count { it.status == OfflineItem.Status.DONE }
    val loading = repo.items.count { it.status == OfflineItem.Status.DOWNLOADING }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Palette.Surface)
            .clickable(onClickLabel = "Open Jellyfin offline") { state.screen = Screen.JELLYFIN }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(Color(0xFF9B6BF2)),
            contentAlignment = Alignment.Center,
        ) { Icon(AppIcons.Movie, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp)) }
        Column {
            Text("Jellyfin offline", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(
                when {
                    repo.session == null -> "Sign in to download"
                    loading > 0 -> "$ready ready · $loading downloading"
                    else -> "$ready downloaded"
                },
                fontSize = 12.sp,
                color = Palette.Muted,
            )
        }
    }
}

@Composable
private fun VideosTile(state: AppState) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Palette.Surface)
            .clickable(onClickLabel = "Open media") { state.screen = Screen.MEDIA }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(Color(0xFFE8A33D)),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Palette.Bg) }
        Column {
            Text("Local videos", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text("From this phone", fontSize = 12.sp, color = Palette.Muted)
        }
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
            Button(
                onClick = go,
                enabled = connected && input.isNotBlank(),
                modifier = Modifier.padding(end = 6.dp),
                shape = RoundedCornerShape(20.dp),
            ) { Text("Go") }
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
            LetterIcon(title, size = 44)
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
    val connected = state.displayInfo != null
    val page = state.glassesUrl?.let { if (HomePage.isHome(it)) "Home" else Uri.parse(it).host } ?: "Not connected"
    val subtitle = buildString {
        append(page)
        if (state.pointerLocked) append(" · pointer locked")
        if (state.gamepadActive) append(" · controller")
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Header("Control", subtitle, online = connected) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SquareIconButton(AppIcons.ScreenOff, "Turn phone screen off", enabled = connected) { controls.setPhoneDimmed(true) }
                SquareIconButton(Icons.Filled.Settings, "Input settings") { state.screen = Screen.SETTINGS }
            }
        }

        if (state.pointerLocked) {
            Banner(
                icon = AppIcons.Exit,
                title = "A game has the pointer",
                detail = "Esc releases it (hold 1.5 s if the game locks the keyboard)",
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

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Magnifier", fontSize = 14.sp, color = Palette.Muted)
            Box(Modifier.weight(1f)) {
                val levels = listOf(1f, 1.5f, 2f, 3f)
                Segmented(
                    options = listOf("Off", "1.5×", "2×", "3×"),
                    selected = levels.indexOf(state.magnification).coerceAtLeast(0),
                ) {
                    state.magnification = levels[it]
                    bridge.applyMagnifier()
                }
            }
        }
        if (state.magnification > 1f) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Style", fontSize = 14.sp, color = Palette.Muted)
                Box(Modifier.weight(1f)) {
                    Segmented(listOf("Sharp (page zoom)", "Lens (follows cursor)"), if (state.magnifierSharp) 0 else 1) {
                        state.magnifierSharp = it == 0
                        bridge.applyMagnifier()
                    }
                }
            }
        }

        if (state.showTouchpad) {
            Touchpad(
                bridge,
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .heightIn(min = 140.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HoldButton("Left click", Modifier.weight(1f)) { down -> bridge.button(0, down) }
                HoldButton("Right click", Modifier.weight(1f)) { down -> bridge.button(2, down) }
            }
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Mouse and keyboard connected.\nThe touchpad can be turned on in Settings.",
                    color = Palette.Muted,
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                )
            }
        }

        if (state.showSoftKeyboard) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SquareIconButton(AppIcons.Keyboard, "Open keyboard", enabled = connected, container = Palette.Accent) {
                    controls.toggleSoftKeyboard()
                }
                listOf(
                    "Esc" to KeyEvent.KEYCODE_ESCAPE,
                    "Tab" to KeyEvent.KEYCODE_TAB,
                    "Enter" to KeyEvent.KEYCODE_ENTER,
                    "⌫" to KeyEvent.KEYCODE_DEL,
                ).forEach { (label, code) -> KeyButton(label, connected) { bridge.pressKey(code) } }
                listOf(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft to KeyEvent.KEYCODE_DPAD_LEFT,
                    Icons.Filled.KeyboardArrowUp to KeyEvent.KEYCODE_DPAD_UP,
                    Icons.Filled.KeyboardArrowDown to KeyEvent.KEYCODE_DPAD_DOWN,
                    Icons.AutoMirrored.Filled.KeyboardArrowRight to KeyEvent.KEYCODE_DPAD_RIGHT,
                ).forEach { (icon, code) ->
                    SquareIconButton(icon, "Arrow key", enabled = connected) { bridge.pressKey(code) }
                }
            }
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
private fun HoldButton(label: String, modifier: Modifier, onChange: (Boolean) -> Unit) {
    Box(
        modifier
            .height(56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.Surface2)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    onChange(true)
                    tryAwaitRelease()
                    onChange(false)
                })
            },
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
}

/**
 * One finger: move. Tap: left click. Two-finger tap: right click.
 * Two-finger drag: scroll. Strip on the right: scroll.
 */
@Composable
private fun Touchpad(bridge: InputBridge, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(22.dp))
                .background(Palette.Surface)
                .border(1.dp, Palette.Surface2, RoundedCornerShape(22.dp))
                .touchpadGestures(bridge),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Drag to move · tap to click\nTwo fingers: tap = right click, drag = scroll",
                color = Palette.Muted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
        }
        ScrollStrip(bridge)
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

@Composable
private fun DimScreen(bridge: InputBridge, onWake: () -> Unit) {
    var hintVisible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(4000)
        hintVisible = false
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .touchpadGestures(bridge, onLongPress = onWake),
        contentAlignment = Alignment.Center,
    ) {
        if (hintVisible) {
            Text(
                "Phone screen off · the whole screen is a touchpad\nLong-press to turn the screen back on",
                color = Color(0xFF555A63),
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
                .width(52.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF1D2129))
                .pointerInput(bridge) {
                    detectVerticalDragGestures { change, dy ->
                        change.consume()
                        bridge.scroll(-dy / 30f, 0f)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = Palette.Muted)
                Box(
                    Modifier
                        .width(4.dp)
                        .height(60.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Palette.Outline),
                )
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Palette.Muted)
            }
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
                SquareIconButton(AppIcons.ScreenOff, "Turn phone screen off") { controls.setPhoneDimmed(true) }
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
            KeyButton("Audio: ${state.audioTrackLabel ?: "–"}", state.audioTrackCount > 1) { controls.videoCycleAudio() }
            KeyButton("Subtitles: ${state.subtitleTrackLabel ?: "Off"}", state.subtitleTrackCount > 0) { controls.videoCycleSubtitles() }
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

@Composable
private fun SettingsScreen(state: AppState, bridge: InputBridge, controls: GlassesControls) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.Bg)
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
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Mouse injection", fontSize = 15.sp)
                    Text("Auto uses script events while a game locks the pointer", fontSize = 12.sp, color = Palette.Muted)
                    Segmented(
                        options = MouseMode.entries.map { it.label },
                        selected = MouseMode.entries.indexOf(state.mouseMode),
                    ) {
                        state.mouseMode = MouseMode.entries[it]
                        bridge.onModeChanged()
                    }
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
                    ModeItem("Automatic", "Let the phone decide", state.preferredModeId == 0) { controls.setDisplayMode(0) }
                    state.displayModes.forEach { mode ->
                        Divider()
                        ModeItem(
                            mode.label,
                            if (mode.active) "Active now" else null,
                            state.preferredModeId == mode.id,
                        ) { controls.setDisplayMode(mode.id) }
                    }
                }
            }

            Caption("Home screen")
            Group {
                SwitchItem("Show calendar", "Upcoming events from this phone's calendars", state.showCalendar) {
                    controls.setShowCalendar(it)
                }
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
                    color = if (isSelected) Color.White else Color(0xFFC9CED8),
                    maxLines = 1,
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
            .clip(RoundedCornerShape(18.dp))
            .background(Palette.Surface),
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
            .background(Palette.Bg)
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
