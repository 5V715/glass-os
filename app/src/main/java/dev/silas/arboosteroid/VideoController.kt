package dev.silas.arboosteroid

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import dev.silas.arboosteroid.jellyfin.PlaybackEvent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class RecentVideo(val uri: String, val name: String, val positionMs: Long, val durationMs: Long)

/**
 * Plays local videos (picked via the system file picker) in a native
 * ExoPlayer view on the glasses, on top of the WebView. Controlled from the phone.
 */
@OptIn(UnstableApi::class)
class VideoController(private val context: Context, private val state: AppState) {
    private var player: ExoPlayer? = null
    private var presentation: GlassesPresentation? = null
    private var currentUri: String? = null

    /** Set for Jellyfin offline items: receives position updates for server sync. */
    private var progressListener: ((positionMs: Long, durationMs: Long, event: PlaybackEvent) -> Unit)? = null
    private var startReported = false
    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (p.isPlaying) progressListener?.invoke(p.currentPosition, durationMs, PlaybackEvent.PROGRESS)
            ticker.postDelayed(this, 15_000)
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            state.videoPlaying = isPlaying
            if (!isPlaying) saveProgress()
            val p = player ?: return
            progressListener?.let { listener ->
                if (isPlaying && !startReported) {
                    startReported = true
                    listener(p.currentPosition, durationMs, PlaybackEvent.START)
                } else if (!isPlaying && p.playbackState == Player.STATE_READY) {
                    listener(p.currentPosition, durationMs, PlaybackEvent.PAUSE)
                }
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            updateTrackLabels()
            tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.forEach { g ->
                for (i in 0 until g.length) {
                    val f = g.getTrackFormat(i)
                    state.log(
                        "audio track: ${f.sampleMimeType} ${f.channelCount}ch ${f.language ?: ""} " +
                            if (g.isTrackSupported(i)) "supported" else "NOT SUPPORTED",
                    )
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                state.log("video ended")
                progressListener?.invoke(durationMs, durationMs, PlaybackEvent.STOP)
                progressListener = null
                saveProgress(finished = true)
                stop()
                onEnded?.invoke()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            state.log("video error: ${error.errorCodeName} ${error.message.orEmpty()}")
        }
    }

    // ------------------------------------------------------------ lifecycle

    /** Large glass controls on the glasses; null while no glasses are connected. */
    var overlay: VideoOverlay? = null
        private set

    /** Title of the next queued item, or null. */
    var upNextProvider: (() -> String?)? = null
    var onNext: (() -> Unit)? = null
    /** Called after an item played to its end (used for the play queue). */
    var onEnded: (() -> Unit)? = null

    private val overlayActions = object : VideoOverlay.Actions {
        override fun seekBy(deltaMs: Long) = this@VideoController.seekBy(deltaMs)
        override fun seekToFraction(fraction: Float) = seekTo((durationMs * fraction).toLong())
        override fun togglePlay() = this@VideoController.togglePlay()
        override fun next() { onNext?.invoke() }
        override fun trackOptions(type: Int) = this@VideoController.trackOptions(type)
        override fun selectTrack(type: Int, index: Int) = this@VideoController.selectTrack(type, index)
        override fun close() = stop()
    }

    private val overlayTicker = object : Runnable {
        override fun run() {
            val o = overlay ?: return
            if (o.visibility == View.VISIBLE) refreshOverlay()
            ticker.postDelayed(this, 500)
        }
    }

    private fun refreshOverlay() {
        val p = player ?: return
        overlay?.update(
            state.videoTitle.orEmpty(), p.currentPosition, durationMs, p.isPlaying,
            upNextProvider?.invoke(), state.audioTrackLabel, state.subtitleTrackLabel,
        )
    }

    fun attach(presentation: GlassesPresentation?) {
        this.presentation = presentation
        overlay?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        overlay = presentation?.let { p ->
            VideoOverlay(p.context, overlayActions).also { o ->
                p.root.addView(
                    o,
                    p.root.indexOfChild(p.cursor),
                    android.widget.FrameLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        }
        ticker.removeCallbacks(overlayTicker)
        if (overlay != null) ticker.post(overlayTicker)
        presentation?.playerView?.let { view ->
            view.player = player
            view.useController = false
            view.keepScreenOn = true
        }
        updateVisibility()
        if (presentation == null) player?.pause() // glasses unplugged: don't keep playing on the phone
    }

    /** Lines for the debug overlay while a video is loaded. */
    fun debugStats(): List<String> {
        val p = player ?: return emptyList()
        if (p.playbackState == Player.STATE_IDLE || p.mediaItemCount == 0) return emptyList()
        val lines = mutableListOf<String>()
        p.videoFormat?.let { f ->
            val fps = if (f.frameRate > 0) String.format(java.util.Locale.ROOT, " %.2f fps", f.frameRate) else ""
            val codec = (f.codecs ?: f.sampleMimeType ?: "").removePrefix("video/")
            val rate = if (f.bitrate > 0) "  ${f.bitrate / 1000} kbit/s" else ""
            lines += "${f.width}×${f.height}$fps  $codec$rate"
        }
        p.videoDecoderCounters?.let { c ->
            c.ensureUpdated()
            lines += "rendered ${c.renderedOutputBufferCount}  dropped ${c.droppedBufferCount}  skipped ${c.skippedOutputBufferCount}"
        }
        p.audioFormat?.let { a ->
            val codec = (a.codecs ?: a.sampleMimeType ?: "").removePrefix("audio/")
            lines += "audio $codec  ${a.channelCount} ch  ${a.sampleRate} Hz"
        }
        lines += "buffered ${p.totalBufferedDuration / 1000} s  ${if (p.isPlaying) "playing" else "paused"}"
        return lines
    }

    fun release() {
        stopReporting()
        saveProgress()
        player?.release()
        player = null
    }

    private fun updateVisibility() {
        val p = presentation ?: return
        val active = state.videoTitle != null
        p.playerView.visibility = if (active) View.VISIBLE else View.GONE
        if (!active) overlay?.hideNow()
        // Pause page media/timers while the video covers it.
        if (active) p.webView.onPause() else p.webView.onResume()
    }

    // ------------------------------------------------------------- playback

    /** Plays a downloaded Jellyfin file; [listener] receives progress for syncing with the server. */
    fun openOffline(
        file: java.io.File,
        title: String,
        startMs: Long,
        listener: (positionMs: Long, durationMs: Long, event: PlaybackEvent) -> Unit,
    ) {
        stopReporting()
        val p = ensurePlayer()
        presentation?.playerView?.player = p
        p.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)), startMs)
        p.prepare()
        p.play()
        currentUri = null
        progressListener = listener
        startReported = false
        ticker.removeCallbacks(tick)
        ticker.postDelayed(tick, 15_000)
        state.videoTitle = title
        state.log("jellyfin offline: $title${if (startMs > 0) " (resume at ${formatTime(startMs)})" else ""}")
        updateVisibility()
        showOsd()
    }

    /**
     * Platform decoders first; FFmpeg (AC3, E-AC3, DTS, TrueHD, …) for audio formats the
     * phone has no decoder for — common in MKV movies, which otherwise play without sound.
     */
    private fun ensurePlayer(): ExoPlayer = player ?: ExoPlayer.Builder(
        context,
        androidx.media3.exoplayer.DefaultRenderersFactory(context)
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON),
    ).build().also {
        it.addListener(listener)
        player = it
    }

    /** Sends a final STOP for a Jellyfin item that is being replaced or stopped. */
    private fun stopReporting() {
        val p = player
        val l = progressListener
        if (p != null && l != null && startReported) l(p.currentPosition, durationMs, PlaybackEvent.STOP)
        progressListener = null
        ticker.removeCallbacks(tick)
    }

    fun open(uri: Uri) {
        stopReporting()
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val name = displayName(uri)
        val recent = state.recentVideos.firstOrNull { it.uri == uri.toString() }
        val resumeAt = recent?.positionMs?.takeIf { pos ->
            pos > 5_000 && (recent.durationMs <= 0 || pos < recent.durationMs - 10_000)
        } ?: 0L

        val p = ensurePlayer()
        presentation?.playerView?.player = p
        p.setMediaItem(MediaItem.fromUri(uri), resumeAt)
        p.prepare()
        p.play()

        currentUri = uri.toString()
        state.videoTitle = name
        state.log("video: $name${if (resumeAt > 0) " (resume at ${formatTime(resumeAt)})" else ""}")
        remember(RecentVideo(uri.toString(), name, resumeAt, recent?.durationMs ?: 0))
        updateVisibility()
        showOsd()
    }

    fun playRecent(recent: RecentVideo) = open(Uri.parse(recent.uri))

    fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
        showOsd()
    }

    fun seekBy(deltaMs: Long) {
        val p = player ?: return
        p.seekTo((p.currentPosition + deltaMs).coerceIn(0, p.duration.coerceAtLeast(0)))
        showOsd()
    }

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs.coerceAtLeast(0))
        showOsd()
    }

    fun stop() {
        stopReporting()
        saveProgress()
        player?.stop()
        player?.clearMediaItems()
        currentUri = null
        state.videoTitle = null
        state.videoPlaying = false
        updateVisibility()
    }

    val positionMs: Long get() = player?.currentPosition ?: 0
    val durationMs: Long get() = player?.duration?.takeIf { it != C.TIME_UNSET } ?: 0

    /** Shows the glass controls on the glasses (called on any input while a video plays). */
    fun showOsd() {
        overlay?.poke()
        refreshOverlay()
    }


    // --------------------------------------------------------------- tracks

    private fun groups(type: Int) = player?.currentTracks?.groups.orEmpty().filter { it.type == type && it.isSupported }

    data class TrackOption(val label: String, val selected: Boolean)

    private fun trackLabel(f: androidx.media3.common.Format, i: Int, type: Int): String {
        val lang = f.language?.let { Locale.forLanguageTag(it).displayLanguage }?.takeIf { it.isNotBlank() }
        val channels = if (type == C.TRACK_TYPE_AUDIO && f.channelCount > 0) {
            when (f.channelCount) { 1 -> " mono"; 2 -> " stereo"; 6 -> " 5.1"; 8 -> " 7.1"; else -> " ${f.channelCount}ch" }
        } else ""
        val name = listOfNotNull(f.label, lang?.takeIf { f.label == null || !f.label!!.contains(it, true) }).joinToString(" · ")
        return (name.ifEmpty { "Track ${i + 1}" } + channels).trim()
    }

    /** Choices for a picker: audio tracks, or "Off" followed by the subtitle tracks. */
    fun trackOptions(type: Int): List<TrackOption> {
        val p = player ?: return emptyList()
        val textOff = type == C.TRACK_TYPE_TEXT && p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        val tracks = groups(type).flatMap { g ->
            (0 until g.length).map { i -> TrackOption(trackLabel(g.getTrackFormat(i), i, type), !textOff && g.isTrackSelected(i)) }
        }
        if (type != C.TRACK_TYPE_TEXT) return tracks
        return listOf(TrackOption("Off", tracks.none { it.selected })) + tracks
    }

    /** Selects option [index] of [trackOptions] (for subtitles, 0 = off). */
    fun selectTrack(type: Int, index: Int) {
        val p = player ?: return
        val options = groups(type).flatMap { g -> (0 until g.length).map { g to it } }
        val builder = p.trackSelectionParameters.buildUpon()
        val trackIndex = if (type == C.TRACK_TYPE_TEXT) index - 1 else index
        if (type == C.TRACK_TYPE_TEXT && trackIndex < 0) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val (group, i) = options.getOrNull(trackIndex) ?: return
            builder.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
        }
        p.trackSelectionParameters = builder.build()
        showOsd()
    }

    /** Cycles through audio tracks. */
    fun cycleAudio() {
        val p = player ?: return
        val options = groups(C.TRACK_TYPE_AUDIO).flatMap { g -> (0 until g.length).map { g to it } }
        if (options.size < 2) return
        val current = options.indexOfFirst { (g, i) -> g.isTrackSelected(i) }
        val (group, index) = options[(current + 1) % options.size]
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            .build()
        showOsd()
    }

    /** Cycles: off → each subtitle track → off. */
    fun cycleSubtitles() {
        val p = player ?: return
        val options = groups(C.TRACK_TYPE_TEXT).flatMap { g -> (0 until g.length).map { g to it } }
        if (options.isEmpty()) {
            state.log("no subtitle tracks")
            return
        }
        val disabled = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        val current = if (disabled) -1 else options.indexOfFirst { (g, i) -> g.isTrackSelected(i) }
        val next = current + 1
        val builder = p.trackSelectionParameters.buildUpon()
        if (next >= options.size) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val (group, index) = options[next]
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        }
        p.trackSelectionParameters = builder.build()
        showOsd()
    }

    private fun updateTrackLabels() {
        val p = player ?: return
        fun label(type: Int): String? {
            for (g in groups(type)) for (i in 0 until g.length) {
                if (!g.isTrackSelected(i)) continue
                val f = g.getTrackFormat(i)
                val lang = f.language?.let { Locale.forLanguageTag(it).displayLanguage }?.takeIf { it.isNotBlank() }
                val channels = if (type == C.TRACK_TYPE_AUDIO && f.channelCount > 0) {
                    when (f.channelCount) { 1 -> " mono"; 2 -> " stereo"; 6 -> " 5.1"; 8 -> " 7.1"; else -> " ${f.channelCount}ch" }
                } else ""
                return ((f.label ?: lang ?: "Track ${i + 1}") + channels).trim()
            }
            return null
        }
        state.audioTrackLabel = label(C.TRACK_TYPE_AUDIO)
        state.subtitleTrackLabel =
            if (p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) null else label(C.TRACK_TYPE_TEXT)
        state.audioTrackCount = groups(C.TRACK_TYPE_AUDIO).sumOf { it.length }
        state.subtitleTrackCount = groups(C.TRACK_TYPE_TEXT).sumOf { it.length }
    }

    // -------------------------------------------------------------- recents

    private fun displayName(uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "Video"

    private fun saveProgress(finished: Boolean = false) {
        val uri = currentUri ?: return
        val p = player ?: return
        val existing = state.recentVideos.firstOrNull { it.uri == uri } ?: return
        val duration = durationMs
        remember(existing.copy(positionMs = if (finished) 0 else p.currentPosition, durationMs = duration))
    }

    private fun remember(video: RecentVideo) {
        state.recentVideos.removeAll { it.uri == video.uri }
        state.recentVideos.add(0, video)
        while (state.recentVideos.size > MAX_RECENTS) state.recentVideos.removeAt(state.recentVideos.lastIndex)
        persist()
    }

    private fun persist() {
        val array = JSONArray()
        state.recentVideos.forEach {
            array.put(
                JSONObject().put("uri", it.uri).put("name", it.name)
                    .put("position", it.positionMs).put("duration", it.durationMs),
            )
        }
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putString("recentVideos", array.toString()).apply()
    }

    fun loadRecents() {
        val raw = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("recentVideos", null) ?: return
        runCatching {
            val array = JSONArray(raw)
            state.recentVideos.clear()
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                state.recentVideos.add(
                    RecentVideo(o.getString("uri"), o.getString("name"), o.optLong("position"), o.optLong("duration")),
                )
            }
        }
    }

    companion object {
        private const val MAX_RECENTS = 10

        fun formatTime(ms: Long): String {
            val total = (ms / 1000).coerceAtLeast(0)
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
            else String.format(Locale.ROOT, "%d:%02d", m, s)
        }
    }
}
