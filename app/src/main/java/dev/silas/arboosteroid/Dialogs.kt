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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ServiceDialog(service: Service, isNew: Boolean, state: AppState, controls: GlassesControls) {
    var name by remember(service.id) { mutableStateOf(service.name) }
    var url by remember(service.id) { mutableStateOf(service.url) }
    var ua by remember(service.id) { mutableStateOf(service.userAgent) }
    val valid = name.isNotBlank() && url.isNotBlank()
    AlertDialog(
        onDismissRequest = { state.editingService = null },
        title = { Text(if (isNew) "Add service" else "Edit service") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isNew) {
                    val missing = ServiceStore.presets.filter { p -> p.url != "https://" && state.services.none { it.url == p.url } }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ServiceStore.presets.forEach { preset ->
                            AssistChip(
                                onClick = {
                                    name = preset.name
                                    url = preset.url
                                    ua = preset.userAgent
                                },
                                label = { Text(preset.name) },
                            )
                        }
                    }
                    if (missing.isNotEmpty()) {
                        TextButton(onClick = {
                            missing.forEach { controls.saveService(it.copy(id = ServiceStore.newId())) }
                            state.editingService = null
                        }) { Text("Add all ${missing.size} presets") }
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
                DropdownSetting(
                    "Browser identity on the glasses",
                    null,
                    UaMode.entries.map { it.label },
                    UaMode.entries.indexOf(ua),
                    horizontalPadding = 0.dp,
                ) { ua = UaMode.entries[it] }
                Text(ua.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    controls.saveService(service.copy(name = name.trim(), url = ServiceStore.normalizeUrl(url), userAgent = ua))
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
internal fun SignInScreen(service: Service, state: AppState, controls: GlassesControls) {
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

