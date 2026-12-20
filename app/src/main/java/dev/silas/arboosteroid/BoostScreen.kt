package dev.silas.arboosteroid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.silas.arboosteroid.boost.BoostAuth
import dev.silas.arboosteroid.boost.BoostGame

/** Phone screen for the experimental native Boosteroid client: games, queue, status. */
@Composable
fun BoostScreen(state: AppState, controls: GlassesControls) {
    LaunchedEffect(Unit) { if (state.boostGames.isEmpty() && state.boostSignedIn) controls.boostLoadGames() }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { state.screen = Screen.HOME }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(Modifier.weight(1f)) {
                Text("Boosteroid native", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Experimental · own stream client", fontSize = 12.sp, color = Palette.Muted)
            }
        }

        // Status / queue card
        Column(
            Modifier
                .fillMaxWidth()
                .glass(22.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(state.boostPhase, fontSize = 12.sp, color = Palette.AccentText, fontWeight = FontWeight.SemiBold)
            Text(state.boostMessage, fontSize = 15.sp)
            state.boostQueuePosition?.let { pos ->
                Text(
                    "Queue position $pos" + (state.boostQueueEta?.takeIf { it > 0 }?.let { " · about ${formatEta(it)}" } ?: ""),
                    fontSize = 13.sp,
                    color = Palette.Muted,
                )
            }
            if (state.boostPhase != "IDLE" && state.boostPhase != "ENDED" && state.boostPhase != "ERROR") {
                Button(onClick = { controls.boostStop() }, shape = RoundedCornerShape(14.dp)) {
                    Text(if (state.boostStreaming) "End stream" else "Leave queue")
                }
            }
        }

        if (!state.boostSignedIn) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .glass(22.dp)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Not signed in yet", fontWeight = FontWeight.SemiBold)
                Text(
                    "Open your Boosteroid service (web) in Glass OS once and sign in there. The native client " +
                        "reuses that session; Glass OS never asks for your password.",
                    fontSize = 13.sp,
                    color = Palette.Muted,
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your games", fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { controls.boostLoadGames() }, shape = RoundedCornerShape(14.dp)) { Text("Refresh") }
            }
            state.boostGamesError?.let { Text(it, fontSize = 13.sp, color = Palette.Muted) }
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.boostGames, key = { it.id }) { game -> GameRow(game, state, controls) }
                item {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Session picked up from the web app" +
                            (if (BoostAuth.capturedAt > 0) " · " + android.text.format.DateUtils.getRelativeTimeSpanString(BoostAuth.capturedAt) else ""),
                        fontSize = 11.sp,
                        color = Palette.Muted,
                    )
                    Text(
                        "Forget session",
                        fontSize = 12.sp,
                        color = Palette.AccentText,
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .clickable { controls.boostForgetSession() },
                    )
                }
            }
        }
    }
}

@Composable
private fun GameRow(game: BoostGame, state: AppState, controls: GlassesControls) {
    Row(
        Modifier
            .fillMaxWidth()
            .glass(18.dp)
            .clickable(enabled = !game.maintenance) { controls.boostPlay(game) }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0x337FE7DA)),
            contentAlignment = Alignment.Center,
        ) {
            Text(game.name.take(1).uppercase(), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Palette.AccentText)
        }
        Column(Modifier.weight(1f)) {
            Text(game.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (game.maintenance) "Maintenance" else "Play on the glasses",
                fontSize = 12.sp,
                color = Palette.Muted,
            )
        }
    }
}

private fun formatEta(seconds: Int): String =
    if (seconds < 3600) "${seconds / 60} min ${seconds % 60} s" else "${seconds / 3600} h ${(seconds % 3600) / 60} min"
