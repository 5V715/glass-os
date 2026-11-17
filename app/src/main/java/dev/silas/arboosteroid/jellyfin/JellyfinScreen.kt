package dev.silas.arboosteroid.jellyfin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.silas.arboosteroid.AppState
import dev.silas.arboosteroid.GlassesControls
import dev.silas.arboosteroid.Palette
import dev.silas.arboosteroid.Screen
import dev.silas.arboosteroid.DropdownSetting
import dev.silas.arboosteroid.Segmented
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun JellyfinScreen(state: AppState, controls: GlassesControls) {
    val repo = controls.jellyfin
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding(),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { state.screen = Screen.HOME }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(Modifier.weight(1f)) {
                Text("Jellyfin offline", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                repo.session?.let {
                    Text("${it.userName} · ${it.server.substringAfter("://")}", fontSize = 12.sp, color = Palette.Muted, maxLines = 1)
                }
            }
            if (repo.session != null) TextButton(onClick = repo::logout) { Text("Sign out") }
        }
        repo.lastError?.let { error ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(androidx.compose.ui.graphics.Color(0xFF3A1D22))
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(error, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { repo.lastError = null }) { Text("OK") }
            }
        }
        if (repo.session == null) {
            LoginForm(repo)
        } else {
            var tab by remember { mutableIntStateOf(if (repo.items.isEmpty()) 1 else 0) }
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Segmented(listOf("Downloads", "Browse"), tab) { tab = it }
            }
            if (tab == 0) DownloadsView(state, controls, repo) else BrowseView(repo)
        }
    }
}

@Composable
private fun LoginForm(repo: JellyfinRepo) {
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Sign in to your Jellyfin server to download movies and episodes for offline viewing on the glasses. " +
                "Watch progress syncs back to the server.",
            color = Palette.Muted,
            fontSize = 14.sp,
        )
        OutlinedTextField(
            value = server, onValueChange = { server = it }, label = { Text("Server, e.g. https://jellyfin.example.com") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            value = user, onValueChange = { user = it }, label = { Text("Username") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = password, onValueChange = { password = it }, label = { Text("Password") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button(
            onClick = {
                busy = true
                scope.launch {
                    runCatching { repo.login(server, user, password) }
                        .onFailure { repo.lastError = "Sign-in failed: ${it.message}" }
                    busy = false
                }
            },
            enabled = !busy && server.isNotBlank() && user.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (busy) "Signing in…" else "Sign in") }
    }
}

// ------------------------------------------------------------- downloads

@Composable
private fun DownloadsView(state: AppState, controls: GlassesControls, repo: JellyfinRepo) {
    LaunchedEffect(Unit) {
        repo.syncPending()
        while (true) {
            repo.refreshDownloads()
            delay(1000)
        }
    }
    val connected = state.displayInfo != null
    val movies = repo.items.filter { it.type != "Episode" }.sortedBy { it.name }
    val series = repo.items.filter { it.type == "Episode" }.groupBy { it.seriesName ?: "Series" }.toSortedMap()

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { StorageCard(repo) }
        if (repo.items.isEmpty()) {
            item {
                Text("Nothing downloaded yet. Open Browse to pick movies and episodes.", color = Palette.Muted, fontSize = 14.sp)
            }
        }
        if (movies.isNotEmpty()) {
            item { SectionTitle("Movies") }
            items(movies, key = { it.id }) { OfflineRow(it, repo, controls, connected) }
        }
        series.forEach { (name, episodes) ->
            item(key = "series-$name") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    episodes.firstOrNull()?.seriesId?.let { sid ->
                        Cover(repo, sid, null, name, 40.dp, 60.dp, persistent = true)
                    }
                    SectionTitle(name, Modifier.weight(1f))
                    TextButton(onClick = { repo.deleteAll { it.type == "Episode" && (it.seriesName ?: "Series") == name } }) {
                        Text("Delete series", color = Palette.Muted)
                    }
                }
            }
            episodes.groupBy { it.season ?: 0 }.toSortedMap().forEach { (season, inSeason) ->
                item(key = "season-$name-$season") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Season $season", fontSize = 13.sp, color = Palette.Muted, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            repo.deleteAll { it.type == "Episode" && (it.seriesName ?: "Series") == name && (it.season ?: 0) == season }
                        }) { Text("Delete season", color = Palette.Muted, fontSize = 13.sp) }
                    }
                }
                items(inSeason.sortedBy { it.episode ?: 0 }, key = { it.id }) { OfflineRow(it, repo, controls, connected) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageCard(repo: JellyfinRepo) {
    // Recomposes with the item list (progress polling), so free space stays current.
    val volumes = remember(repo.items.size, repo.storageIndex, repo.items.sumOf { it.bytes }) { repo.volumes() }
    val selected = volumes.firstOrNull { it.index == repo.storageIndex } ?: volumes.firstOrNull()
    val watched = repo.items.filter { it.played && it.status == OfflineItem.Status.DONE }
    Card {
        Text("Storage", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        if (selected != null) {
            val used = selected.totalBytes - selected.freeBytes
            LinearProgressIndicator(
                progress = { if (selected.totalBytes > 0) used.toFloat() / selected.totalBytes else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Downloads use ${formatBytes(repo.usedBytes)} · ${formatBytes(selected.freeBytes)} free of " +
                    "${formatBytes(selected.totalBytes)} on ${selected.label}",
                fontSize = 13.sp,
                color = Palette.Muted,
            )
        }
        if (volumes.size > 1) {
            DropdownSetting(
                "Save new downloads to",
                null,
                volumes.map { it.label },
                volumes.indexOfFirst { it.index == repo.storageIndex }.coerceAtLeast(0),
                optionDetail = { i -> "${formatBytes(volumes[i].freeBytes)} free" },
                horizontalPadding = 0.dp,
            ) { repo.setStorage(volumes[it].index) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { repo.deleteAll { it.played && it.status == OfflineItem.Status.DONE } }, enabled = watched.isNotEmpty()) {
                Text("Remove watched (${watched.size} · ${formatBytes(watched.sumOf { java.io.File(it.filePath).length() })})")
            }
            OutlinedButton(
                onClick = { repo.deleteAll { it.status == OfflineItem.Status.FAILED } },
                enabled = repo.items.any { it.status == OfflineItem.Status.FAILED },
            ) { Text("Clear failed") }
        }
        var metered by remember { mutableStateOf(repo.allowMetered) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Download over mobile data", fontSize = 14.sp)
                Text("Off: downloads wait for Wi-Fi", fontSize = 12.sp, color = Palette.Muted)
            }
            Switch(checked = metered, onCheckedChange = {
                metered = it
                repo.allowMetered = it
            })
        }
    }
}

@Composable
private fun OfflineRow(item: OfflineItem, repo: JellyfinRepo, controls: GlassesControls, connected: Boolean) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Surface)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (item.type == "Episode") {
                Cover(repo, item.id, item.seriesId, item.name, 96.dp, 54.dp, persistent = true)
            } else {
                Cover(repo, item.id, null, item.name, 54.dp, 80.dp, persistent = true)
            }
            Column(Modifier.weight(1f)) {
                Text(item.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val status = when (item.status) {
                    OfflineItem.Status.DOWNLOADING -> {
                        val pct = if (item.totalBytes > 0) (item.bytes * 100 / item.totalBytes) else 0
                        if (item.bytes == 0L) "Waiting to download…" else "Downloading $pct% · ${formatBytes(item.bytes)} of ${formatBytes(item.totalBytes)}"
                    }
                    OfflineItem.Status.FAILED -> "Download failed"
                    OfflineItem.Status.DONE -> buildString {
                        append(formatBytes(java.io.File(item.filePath).length()))
                        when {
                            item.played && item.positionTicks == 0L -> append(" · watched")
                            item.positionTicks > 0 -> append(" · ${(item.progressFraction * 100).toInt()}% watched")
                        }
                        if (item.pendingSync) append(" · sync pending")
                    }
                }
                Text(status, fontSize = 12.sp, color = Palette.Muted)
            }
            if (item.played && item.positionTicks == 0L) {
                Icon(Icons.Filled.Check, contentDescription = "Watched", tint = Palette.Green)
            }
        }
        when (item.status) {
            OfflineItem.Status.DOWNLOADING -> LinearProgressIndicator(
                progress = { if (item.totalBytes > 0) item.bytes.toFloat() / item.totalBytes else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            OfflineItem.Status.DONE -> if (item.positionTicks > 0) {
                LinearProgressIndicator(progress = { item.progressFraction }, modifier = Modifier.fillMaxWidth())
            }
            else -> Unit
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (item.status) {
                OfflineItem.Status.DONE -> Button(onClick = { controls.playOffline(item) }, enabled = connected) {
                    Text(if (item.positionTicks > 0) "Resume on glasses" else "Play on glasses")
                }
                OfflineItem.Status.FAILED -> Button(onClick = { repo.retry(item) }, enabled = repo.session != null) { Text("Retry") }
                else -> Unit
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { repo.delete(item) }) {
                Text(if (item.status == OfflineItem.Status.DOWNLOADING) "Cancel" else "Delete", color = Palette.Muted)
            }
        }
    }
}

// ---------------------------------------------------------------- browse

@Composable
private fun BrowseView(repo: JellyfinRepo) {
    val session = repo.session ?: return
    var library by remember { mutableStateOf<JfLibrary?>(null) }
    var series by remember { mutableStateOf<JfItem?>(null) }

    when {
        series != null -> {
            androidx.activity.compose.BackHandler { series = null }
            SeriesView(repo, session, series!!) { series = null }
        }
        library != null -> {
            androidx.activity.compose.BackHandler { library = null }
            LibraryView(repo, session, library!!, onBack = { library = null }, onSeries = { series = it })
        }
        else -> LibrariesView(repo, session) { library = it }
    }
}

@Composable
private fun LibrariesView(repo: JellyfinRepo, session: JfSession, onOpen: (JfLibrary) -> Unit) {
    var libraries by remember { mutableStateOf<List<JfLibrary>?>(null) }
    LaunchedEffect(session) {
        runCatching { repo.client.libraries(session) }
            .onSuccess { libraries = it }
            .onFailure { repo.lastError = "Could not load libraries: ${it.message}"; libraries = emptyList() }
    }
    val list = libraries
    if (list == null) {
        Loading()
        return
    }
    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(list, key = { it.id }) { lib ->
            NavRow(lib.name, when (lib.collectionType) { "movies" -> "Movies"; "tvshows" -> "Shows"; else -> "Library" }) { onOpen(lib) }
        }
    }
}

@Composable
private fun LibraryView(repo: JellyfinRepo, session: JfSession, library: JfLibrary, onBack: () -> Unit, onSeries: (JfItem) -> Unit) {
    var items by remember { mutableStateOf<List<JfItem>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(library.id) {
        runCatching { repo.client.libraryItems(session, library.id) }
            .onSuccess { items = it }
            .onFailure { repo.lastError = "Could not load ${library.name}: ${it.message}"; items = emptyList() }
    }
    Column(Modifier.padding(horizontal = 16.dp)) {
        BackRow(library.name, onBack)
        OutlinedTextField(
            value = query, onValueChange = { query = it }, label = { Text("Filter") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
    }
    val list = items
    if (list == null) {
        Loading()
        return
    }
    val filtered = list.filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(112.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        gridItems(filtered, key = { it.id }) { item -> PosterTile(item, repo) { onSeries(item) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeriesView(repo: JellyfinRepo, session: JfSession, series: JfItem, onBack: () -> Unit) {
    var seasons by remember { mutableStateOf<List<JfItem>?>(null) }
    var selected by remember { mutableIntStateOf(0) }
    var episodes by remember { mutableStateOf<List<JfItem>?>(null) }
    LaunchedEffect(series.id) {
        runCatching { repo.client.seasons(session, series.id) }
            .onSuccess { seasons = it }
            .onFailure { repo.lastError = "Could not load seasons: ${it.message}"; seasons = emptyList() }
    }
    val seasonList = seasons
    val season = seasonList?.getOrNull(selected)
    LaunchedEffect(season?.id) {
        episodes = null
        if (season != null) {
            runCatching { repo.client.episodes(session, series.id, season.id) }
                .onSuccess { episodes = it }
                .onFailure { repo.lastError = "Could not load episodes: ${it.message}"; episodes = emptyList() }
        }
    }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BackRow(series.name, onBack)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(repo, series.id, null, series.name, 72.dp, 108.dp)
            Column {
                Text(series.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                series.year?.let { Text(it.toString(), fontSize = 13.sp, color = Palette.Muted) }
                seasonList?.let { Text("${it.size} seasons", fontSize = 13.sp, color = Palette.Muted) }
            }
        }
        if (seasonList == null) {
            Loading()
            return@Column
        }
        DropdownSetting("Season", null, seasonList.map { it.name }, selected, horizontalPadding = 0.dp) { selected = it }
        val eps = episodes
        if (eps != null && eps.isNotEmpty()) {
            val missing = eps.filter { !repo.isDownloaded(it.id) }
            Button(
                onClick = { missing.forEach { repo.download(it) } },
                enabled = missing.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (missing.isEmpty()) "Whole season downloaded"
                    else "Download ${missing.size} episodes (${formatBytes(missing.sumOf { it.sizeBytes })})",
                )
            }
            OutlinedButton(
                onClick = { eps.filter { !it.played && !repo.isDownloaded(it.id) }.forEach { repo.download(it) } },
                enabled = eps.any { !it.played && !repo.isDownloaded(it.id) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Download unwatched only") }
        }
    }
    val eps = episodes
    if (seasonList != null && eps == null) {
        Loading()
        return
    }
    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(eps.orEmpty(), key = { it.id }) { ep ->
            val prefix = ep.indexNumber?.let { "E$it · " }.orEmpty()
            DownloadRow(
                ep, repo,
                thumbnail = true,
                title = prefix + ep.name,
                detail = listOfNotNull(runtime(ep), size(ep), if (ep.played) "watched" else null).joinToString(" · "),
            )
        }
    }
}

@Composable
private fun DownloadRow(item: JfItem, repo: JellyfinRepo, title: String, detail: String, thumbnail: Boolean = false) {
    val downloaded = repo.isDownloaded(item.id)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Surface)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (thumbnail) Cover(repo, item.id, item.seriesId, item.name, 112.dp, 63.dp)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, fontSize = 12.sp, color = Palette.Muted)
        }
        if (downloaded) {
            Icon(Icons.Filled.Check, contentDescription = "Downloaded", tint = Palette.Green)
        } else {
            TextButton(onClick = { repo.download(item) }) { Text("Download") }
        }
    }
}

/** Poster tile in the library grid: tap a series to open it, download a movie in place. */
@Composable
private fun PosterTile(item: JfItem, repo: JellyfinRepo, onOpenSeries: () -> Unit) {
    val isSeries = item.type == "Series"
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable {
                if (isSeries) onOpenSeries() else if (!repo.isDownloaded(item.id)) repo.download(item)
            },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            Cover(repo, item.id, null, item.name, 112.dp, 168.dp)
            if (!isSeries) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(androidx.compose.ui.graphics.Color(0xCC000000))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        if (repo.isDownloaded(item.id)) "✓ Saved" else "↓ Get",
                        fontSize = 12.sp,
                        color = if (repo.isDownloaded(item.id)) Palette.Green else Palette.Text,
                    )
                }
            }
            if (item.played) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(androidx.compose.ui.graphics.Color(0xCC000000))
                        .padding(4.dp),
                ) { Icon(Icons.Filled.Check, contentDescription = "Watched", tint = Palette.Green) }
            }
        }
        Text(item.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull(if (isSeries) "Series" else runtime(item), item.year?.toString(), if (isSeries) null else size(item)).joinToString(" · "),
            fontSize = 11.sp,
            color = Palette.Muted,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------- helpers

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Palette.Surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = modifier.padding(top = 6.dp))
}

@Composable
private fun NavRow(title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Surface)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(detail, fontSize = 12.sp, color = Palette.Muted)
        }
        Text("›", fontSize = 22.sp, color = Palette.Muted)
    }
}

@Composable
private fun BackRow(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
        TextButton(onClick = onBack) { Text("‹ Back") }
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Loading() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(120.dp),
        contentAlignment = Alignment.Center,
    ) { CircularProgressIndicator() }
}

private fun runtime(item: JfItem): String? =
    item.runtimeTicks.takeIf { it > 0 }?.let { "${it / JellyfinClient.TICKS_PER_MS / 60_000} min" }

private fun size(item: JfItem): String? = item.sizeBytes.takeIf { it > 0 }?.let(::formatBytes)

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.ROOT, "%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(Locale.ROOT, "%.0f MB", bytes / (1L shl 20).toDouble())
    else -> String.format(Locale.ROOT, "%d KB", bytes / 1024)
}
