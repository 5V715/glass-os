package dev.silas.arboosteroid

import android.view.KeyEvent
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

interface GlassesControls {
    fun loadUrl(url: String)
    fun reload()
    fun goBack()
    fun startCapture()
    fun stopCapture()
    fun toggleSoftKeyboard()
    fun webSettingsChanged()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlScreen(state: AppState, bridge: InputBridge, controls: GlassesControls) {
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

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.physicalMouse) {
                    Button(
                        onClick = { if (state.captureActive) controls.stopCapture() else controls.startCapture() },
                        enabled = connected,
                    ) { Text(if (state.captureActive) "Release mouse (Right Ctrl)" else "Capture mouse") }
                }
                OutlinedButton(onClick = controls::reload, enabled = connected) { Text("Reload") }
                OutlinedButton(onClick = controls::goBack, enabled = connected) { Text("Back") }
                TextButton(onClick = { state.showSettings = !state.showSettings }) {
                    Text(if (state.showSettings) "Hide settings" else "Settings")
                }
            }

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
        add("Physical input: ${state.physicalDevicesSummary}")
        add("Pointer lock: ${if (state.pointerLocked) "on" else "off"} · Capture: ${if (state.captureActive) "on" else "off"}")
        add("Mouse mode: ${state.mouseMode.label} · native buttons: ${if (bridge.nativeButtonsAvailable) "yes" else "no"}")
    }
    Text(lines.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Settings(state: AppState, bridge: InputBridge, controls: GlassesControls) {
    OutlinedTextField(
        value = state.url,
        onValueChange = { state.url = it },
        label = { Text("URL") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { controls.loadUrl(state.url) }),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { controls.loadUrl(state.url) }) { Text("Open URL") }
        OutlinedButton(onClick = {
            state.url = DEFAULT_URL
            controls.loadUrl(DEFAULT_URL)
        }) { Text("Boosteroid home") }
    }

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
