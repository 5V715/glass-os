package dev.silas.arboosteroid

import android.net.Uri
import android.view.KeyEvent
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

interface GlassesControls {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlScreen(state: AppState, bridge: InputBridge, controls: GlassesControls) {
    state.signInService?.let { service ->
        SignInScreen(service, state, controls)
        return
    }
    state.editingService?.let { service ->
        ServiceDialog(service, isNew = state.services.none { it.id == service.id }, state, controls)
    }
    val connected = state.displayInfo != null
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // --- Top: status + settings (scrolls). Gets all space when no touchpad is shown.
        Column(
            Modifier
                .fillMaxWidth()
                .weight(if (state.showTouchpad) 0.45f else 1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Status(state, bridge)

            AddressBar(state, controls, connected)

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.physicalMouse) {
                    Button(
                        onClick = { if (state.captureActive) controls.stopCapture() else controls.startCapture() },
                        enabled = connected,
                    ) { Text(if (state.captureActive) "Release mouse (Right Ctrl)" else "Capture mouse") }
                }
                OutlinedButton(onClick = controls::showHome, enabled = connected) { Text("Home") }
                OutlinedButton(onClick = controls::reload, enabled = connected) { Text("Reload") }
                OutlinedButton(onClick = controls::goBack, enabled = connected) { Text("Back") }
                TextButton(onClick = { state.showSettings = !state.showSettings }) {
                    Text(if (state.showSettings) "Hide settings" else "Settings")
                }
            }

            Services(state, controls, connected)

            Media(state, controls, connected)

            if (state.showSettings) Settings(state, bridge, controls)

            LogView(state)
        }

        // --- Bottom: touch input (only when needed).
        if (state.showSoftKeyboard) KeyRow(bridge, controls, connected)
        if (state.showTouchpad) {
            Touchpad(
                bridge,
                Modifier
                    .fillMaxWidth()
                    .weight(0.55f)
                    .heightIn(min = 120.dp),
            )
        }
    }
}

@Composable
private fun Status(state: AppState, bridge: InputBridge) {
    val lines = buildList {
        add("Glasses: ${state.displayInfo ?: "not connected – plug in the glasses"}")
        state.glassesUrl?.let { url ->
            add("Showing: ${if (HomePage.isHome(url)) "Home" else Uri.parse(url).host ?: url}")
        }
        add("Physical input: ${state.physicalDevicesSummary}")
        add("Pointer lock: ${if (state.pointerLocked) "on" else "off"} · Capture: ${if (state.captureActive) "on" else "off"}")
        add("Mouse mode: ${state.mouseMode.label} · native buttons: ${if (bridge.nativeButtonsAvailable) "yes" else "no"}")
    }
    Text(lines.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Settings(state: AppState, bridge: InputBridge, controls: GlassesControls) {
    Text("Mouse sensitivity: ${"%.2f".format(Locale.ROOT, state.sensitivity)}")
    Slider(value = state.sensitivity, onValueChange = { state.sensitivity = it }, valueRange = 0.1f..5f)
    Text("Touchpad sensitivity: ${"%.2f".format(Locale.ROOT, state.touchSensitivity)}")
    Slider(value = state.touchSensitivity, onValueChange = { state.touchSensitivity = it }, valueRange = 0.2f..6f)

    Text("Mouse injection")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MouseMode.entries.forEach { mode ->
            FilterChip(
                selected = state.mouseMode == mode,
                onClick = {
                    state.mouseMode = mode
                    bridge.onModeChanged()
                },
                label = { Text(mode.label) },
            )
        }
    }

    SwitchRow("Always show touchpad + keyboard", state.forceTouchInput) { state.forceTouchInput = it }
    SwitchRow("Desktop user agent (reloads)", state.desktopUserAgent) {
        state.desktopUserAgent = it
        controls.webSettingsChanged()
    }
    SwitchRow("Fake pointer lock (reloads)", state.fakePointerLock) {
        state.fakePointerLock = it
        controls.webSettingsChanged()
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
    val current = state.glassesUrl?.takeUnless { HomePage.isHome(it) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            placeholder = { Text("Search or enter address", maxLines = 1) },
            singleLine = true,
            enabled = connected,
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { state.addressBarFocused = it.isFocused },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { go() }),
        )
        Button(onClick = go, enabled = connected && input.isNotBlank()) { Text("Go") }
    }
    if (current != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                current,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { input = current }) { Text("Edit") }
            TextButton(onClick = controls::saveCurrentAsService) { Text("Save as service") }
        }
    }
}

@Composable
private fun Services(state: AppState, controls: GlassesControls, connected: Boolean) {
    Text("Services", style = MaterialTheme.typography.titleMedium)
    state.services.forEach { service ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(service.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            Uri.parse(service.url).host.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { state.editingService = service }) { Text("Edit") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { controls.openService(service) }, enabled = connected) { Text("Open on glasses") }
                    OutlinedButton(onClick = { controls.signIn(service) }) { Text("Sign in on phone") }
                }
            }
        }
    }
    OutlinedButton(onClick = { state.editingService = Service(ServiceStore.newId(), "", "") }) {
        Text("+ Add service")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Media(state: AppState, controls: GlassesControls, connected: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Local videos", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = controls::pickVideo, enabled = connected) { Text("Open video") }
    }
    val title = state.videoTitle
    if (title != null) {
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
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Playing on glasses", style = MaterialTheme.typography.labelSmall)
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    Text(VideoController.formatTime(position), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text("-" + VideoController.formatTime(duration - position), style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    FilledTonalButton(onClick = { controls.videoSeekBy(-10_000) }) { Text("-10 s") }
                    Button(onClick = controls::videoTogglePlay) { Text(if (state.videoPlaying) "Pause" else "Play") }
                    FilledTonalButton(onClick = { controls.videoSeekBy(30_000) }) { Text("+30 s") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = controls::videoCycleAudio, enabled = state.audioTrackCount > 1) {
                        Text("Audio: ${state.audioTrackLabel ?: "–"}", maxLines = 1)
                    }
                    OutlinedButton(onClick = controls::videoCycleSubtitles, enabled = state.subtitleTrackCount > 0) {
                        Text("Subtitles: ${state.subtitleTrackLabel ?: "Off"}", maxLines = 1)
                    }
                    TextButton(onClick = controls::videoStop) { Text("Stop") }
                }
            }
        }
    }
    state.recentVideos.take(5).forEach { recent ->
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = connected) { controls.playRecent(recent) }
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(recent.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = when {
                    recent.positionMs > 5_000 -> "Resume at ${VideoController.formatTime(recent.positionMs)}"
                    recent.durationMs > 0 -> VideoController.formatTime(recent.durationMs)
                    else -> ""
                }
                if (detail.isNotEmpty()) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("▶", color = MaterialTheme.colorScheme.primary)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServiceDialog(service: Service, isNew: Boolean, state: AppState, controls: GlassesControls) {
    var name by remember(service.id) { mutableStateOf(service.name) }
    var url by remember(service.id) { mutableStateOf(service.url) }
    val valid = name.isNotBlank() && url.isNotBlank()
    AlertDialog(
        onDismissRequest = { state.editingService = null },
        title = { Text(if (isNew) "Add service" else "Edit service") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isNew) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "Jellyfin" to "https://",
                            "Boosteroid" to DEFAULT_URL,
                            "YouTube" to "https://www.youtube.com/",
                        ).forEach { (presetName, presetUrl) ->
                            AssistChip(
                                onClick = { name = presetName; url = presetUrl },
                                label = { Text(presetName) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("URL, e.g. https://jellyfin.example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    controls.saveService(service.copy(name = name.trim(), url = ServiceStore.normalizeUrl(url)))
                    state.editingService = null
                },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (!isNew) {
                    TextButton(onClick = {
                        controls.deleteService(service)
                        state.editingService = null
                    }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = { state.editingService = null }) { Text("Cancel") }
            }
        },
    )
}

/** Full-screen phone WebView for logging in; the session is shared with the glasses. */
@Composable
private fun SignInScreen(service: Service, state: AppState, controls: GlassesControls) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    BackHandler {
        val wv = webView
        if (wv != null && wv.canGoBack()) wv.goBack() else controls.finishSignIn(openOnGlasses = false)
    }
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { controls.finishSignIn(openOnGlasses = false) }) { Text("Close") }
            Text(
                "Sign in: ${service.name}",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = { controls.finishSignIn(openOnGlasses = true) },
                enabled = state.displayInfo != null,
            ) { Text("Open on glasses") }
        }
        AndroidView(
            factory = { context ->
                WebView(context).also {
                    WebViewSetup.configurePhone(it, state)
                    it.loadUrl(service.url)
                    webView = it
                }
            },
            onRelease = { it.destroy() },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyRow(bridge: InputBridge, controls: GlassesControls, enabled: Boolean) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = controls::toggleSoftKeyboard, enabled = enabled) { Text("⌨ Keyboard") }
        listOf(
            "Esc" to KeyEvent.KEYCODE_ESCAPE,
            "Tab" to KeyEvent.KEYCODE_TAB,
            "Enter" to KeyEvent.KEYCODE_ENTER,
            "⌫" to KeyEvent.KEYCODE_DEL,
            "←" to KeyEvent.KEYCODE_DPAD_LEFT,
            "↑" to KeyEvent.KEYCODE_DPAD_UP,
            "↓" to KeyEvent.KEYCODE_DPAD_DOWN,
            "→" to KeyEvent.KEYCODE_DPAD_RIGHT,
        ).forEach { (label, code) ->
            FilledTonalButton(onClick = { bridge.pressKey(code) }, enabled = enabled) { Text(label) }
        }
    }
}

@Composable
private fun Touchpad(bridge: InputBridge, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .pointerInput(bridge) {
                    detectTapGestures(
                        onTap = { bridge.click(0) },
                        onLongPress = { bridge.click(2) },
                    )
                }
                .pointerInput(bridge) {
                    detectDragGestures { change, amount ->
                        change.consume()
                        bridge.moveRelative(amount.x, amount.y, fromTouch = true)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Touchpad\ntap = click · long-press = right click",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(
            Modifier
                .width(56.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .pointerInput(bridge) {
                    detectVerticalDragGestures { change, dy ->
                        change.consume()
                        bridge.scroll(-dy / 40f, 0f)
                    }
                },
            contentAlignment = Alignment.Center,
        ) { Text("⇕", color = MaterialTheme.colorScheme.onSecondaryContainer) }
    }
}

@Composable
private fun LogView(state: AppState) {
    Text(
        state.logLines.takeLast(60).joinToString("\n"),
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 13.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
