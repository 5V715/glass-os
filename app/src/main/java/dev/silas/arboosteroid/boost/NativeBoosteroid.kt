package dev.silas.arboosteroid.boost

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where the native session reports progress (called on the main thread). */
interface NativeListener {
    fun onPhase(phase: NativeBoosteroid.Phase, message: String)
    fun onQueue(position: Int, etaSeconds: Int)
    fun onStreamingChanged(streaming: Boolean)
    fun log(message: String)
}

/**
 * Experimental native Boosteroid client (protocol: docs/boosteroid-native-protocol.md).
 * Runs queue → session → gateway → control WebSocket → UDP media, decodes video onto a
 * Surface on the glasses and plays audio, and sends input. Every step is logged.
 */
class NativeBoosteroid(private val listener: NativeListener) {
    enum class Phase { IDLE, QUEUED, STARTING, CONNECTING, STREAMING, ENDED, ERROR }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val timers = Executors.newSingleThreadScheduledExecutor()
    private val http = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val api = BoostApi { log(it) }

    @Volatile var phase = Phase.IDLE
        private set
    @Volatile private var generation = 0

    @Volatile private var queueSocket: WebSocket? = null
    @Volatile private var control: WebSocket? = null
    @Volatile private var controlOpen = false

    // Stream parameters
    private var width = 1920
    private var height = 1080
    @Volatile private var surface: Surface? = null
    @Volatile private var udpIp: String? = null
    @Volatile private var videoPort = 0
    @Volatile private var audioPort = 0
    @Volatile private var key: String? = null
    @Volatile private var codec = VideoAssembler.CODEC_H264
    @Volatile private var codecKnown = false
    @Volatile private var svc = 0
    @Volatile private var mouseIntervalNs = 1_000_000L
    private var mediaStarted = false
    private var appId = 0
    var bitrateMax = 15_000_000

    @Volatile private var video: VideoChannel? = null
    @Volatile private var audio: AudioChannel? = null
    @Volatile private var keepalive: ScheduledFuture<*>? = null

    private val idCmd = AtomicLong(0)
    private var timeCounter = 0

    val videoStats: VideoAssembler.Stats? get() = video?.assembler?.stats
    val audioStats: AudioDepacketizer? get() = audio?.depacketizer

    private fun log(msg: String) = main.post { listener.log("native: $msg") }

    private fun setPhase(p: Phase, msg: String, quiet: Boolean = false) {
        phase = p
        main.post { listener.onPhase(p, msg) }
        if (!quiet) log("$p — $msg")
    }

    // ------------------------------------------------------------------ games

    fun loadGames(callback: (List<BoostGame>?, String?) -> Unit) {
        io.execute {
            val result = runCatching { api.installedGames() }
            main.post { callback(result.getOrNull(), result.exceptionOrNull()?.let { describe(it) }) }
        }
    }

    private fun describe(e: Throwable): String = when {
        e is BoostHttpException && (e.code == 401 || e.code == 403) ->
            "Not signed in: open Boosteroid (web) in Glass OS once so the session can be picked up."
        e is BoostHttpException -> "Server answered ${e.code}"
        else -> e.message ?: e.javaClass.simpleName
    }

    // ------------------------------------------------------------- session flow

    /** Queues [game] and streams it once a machine is ready. */
    fun play(game: BoostGame, streamWidth: Int, streamHeight: Int) {
        stop(silent = true)
        val gen = ++generation
        appId = game.id
        width = streamWidth
        height = streamHeight
        if (!BoostAuth.available) {
            setPhase(Phase.ERROR, "Not signed in: open Boosteroid (web) in Glass OS once so the session can be picked up.")
            return
        }
        setPhase(Phase.QUEUED, "Joining the queue for ${game.name}…")
        io.execute {
            try {
                val possible = runCatching { api.possibility(game.id) }.getOrDefault(-1)
                log("possibility for ${game.id}: $possible")
                val uid = api.userId()
                if (gen != generation) return@execute
                openQueue(gen, uid, game.id)
            } catch (e: Exception) {
                if (gen == generation) setPhase(Phase.ERROR, describe(e))
            }
        }
    }

    private fun openQueue(gen: Int, uid: Int, gameId: Int) {
        val token = URLEncoder.encode(BoostAuth.rawToken ?: "", "UTF-8")
        val req = Request.Builder()
            .url("wss://cloud.boosteroid.com/ws?uid=$uid&token=$token")
            .header("User-Agent", BoostApi.USER_AGENT)
            .build()
        queueSocket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen != generation) {
                    webSocket.cancel()
                    return
                }
                log("queue socket open")
                io.execute {
                    if (gen != generation) return@execute
                    try {
                        api.enqueue(gameId)
                    } catch (e: Exception) {
                        end(gen, Phase.ERROR, "Could not join the queue: ${describe(e)}")
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (gen == generation && phase == Phase.QUEUED) {
                    end(gen, Phase.ERROR, "The queue connection was closed by the server ($code).")
                }
                runCatching { webSocket.close(1000, null) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen != generation) return
                log("queue ← ${if (text.contains("\"start\"")) "queues/start (token redacted)" else text.take(300)}")
                handleQueue(gen, text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen == generation && phase == Phase.QUEUED) {
                    end(gen, Phase.ERROR, "Queue connection failed: ${t.message} ${response?.code ?: ""}")
                }
            }
        })
    }

    private fun handleQueue(gen: Int, text: String) {
        val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
        val type = msg.optString("type")
        val action = msg.optString("action")
        val value = msg.opt("value")
        when {
            type.equals("queues", true) && action.equals("state", true) && value is JSONObject -> {
                val pos = value.optInt("position")
                val eta = value.optInt("eta")
                main.post { listener.onQueue(pos, eta) }
            }
            type.equals("queues", true) && action.equals("start", true) && value is JSONObject -> {
                val token = value.optString("token")
                if (value.optInt("appId", appId) != appId) log("start for another app ${value.optInt("appId")}")
                queueSocket?.close(1000, "Close socket")
                queueSocket = null
                io.execute { startSession(gen, token) }
            }
            type.equals("queues", true) && (action.equals("removed", true) || action.equals("unavailable", true) || action.equals("canceled", true)) -> {
                val reason = (value as? JSONObject)?.optString("reason")?.takeIf { it.isNotBlank() }
                end(gen, Phase.ERROR, "Queue: $action${reason?.let { " — $it" } ?: ""}")
            }
            type.equals("websocket", true) && action.equals("closed", true) && phase == Phase.QUEUED ->
                end(gen, Phase.ERROR, "The queue connection was closed by the server.")
        }
    }

    private fun startSession(gen: Int, sessionToken: String) {
        if (gen != generation) return
        try {
            setPhase(Phase.STARTING, "Machine ready, starting the session…")
            val start = api.start(sessionToken)
            log("session ${start.sessionId} status=${start.status} gateways=${start.gateways.size}")
            val details = api.details(start.sessionId)
            log("details gw=${details.gateway} vmTime=${details.vmTimeSeconds}")
            if (gen != generation) return
            val gateway = details.gateway ?: pickGateway(start.gateways.ifEmpty { api.gateways() }, details.queryString)
            if (gen != generation) return
            if (gateway == null) {
                end(gen, Phase.ERROR, "No gateway reachable.")
                return
            }
            connect(gen, gateway, details.queryString)
        } catch (e: Exception) {
            end(gen, Phase.ERROR, "Starting failed: ${describe(e)}")
        }
    }

    private fun hostPort(address: String): String = address.substringAfter("//").trimEnd('/')

    /** Pings every gateway over WebSocket (priority ones first) and returns the fastest. */
    private fun pickGateway(gateways: List<BoostGateway>, qs: String): String? {
        val ordered = gateways.filter { it.priority }.ifEmpty { gateways }
        if (ordered.size == 1) return ordered[0].address
        val results = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val latch = java.util.concurrent.CountDownLatch(ordered.size)
        val sockets = mutableListOf<WebSocket>()
        for (g in ordered) {
            val done = java.util.concurrent.atomic.AtomicBoolean(false)
            val req = Request.Builder()
                .url("wss://${hostPort(g.address)}/?$qs&ping=1")
                .header("User-Agent", BoostApi.USER_AGENT)
                .build()
            var sent = 0L
            sockets += http.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    sent = System.currentTimeMillis()
                    webSocket.send("{\"type\":\"settings\",\"action\":\"ping\",\"value\":$sent}")
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (!done.compareAndSet(false, true)) return
                    results[g.address] = System.currentTimeMillis() - sent
                    webSocket.close(1000, "End ping")
                    latch.countDown()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (done.compareAndSet(false, true)) latch.countDown()
                }
            })
        }
        latch.await(5, TimeUnit.SECONDS)
        sockets.forEach { it.cancel() }
        log("gateway pings: $results")
        return results.minByOrNull { it.value }?.key ?: ordered.firstOrNull()?.address
    }

    private fun connect(gen: Int, gateway: String, qs: String) {
        setPhase(Phase.CONNECTING, "Connecting to the stream…")
        val url = "wss://${hostPort(gateway)}/native?$qs&x=$width&y=$height&mobile=1"
        log("stream socket → wss://${hostPort(gateway)}/native?…&x=$width&y=$height&mobile=1")
        control = http.newWebSocket(
            Request.Builder().url(url).header("User-Agent", BoostApi.USER_AGENT).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (gen != generation) {
                        webSocket.cancel()
                        return
                    }
                    controlOpen = true
                    webSocket.send(JSONObject().put("type", "stream").put("action", "page").put("is_visible", true).toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (gen != generation) return
                    handleControl(text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    end(gen, Phase.ENDED, "Stream closed ($code${if (reason.isNotBlank()) " $reason" else ""})")
                    runCatching { webSocket.close(1000, null) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    end(gen, Phase.ENDED, "Stream closed ($code)")
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    end(gen, Phase.ERROR, "Stream connection failed: ${t.message} ${response?.code ?: ""}")
                }
            },
        )
    }

    private fun send(json: JSONObject) = sendText(json.toString())

    private fun sendText(text: String) {
        val ws = control ?: return
        if (!controlOpen) return
        ws.send(text)
    }

    private fun handleControl(text: String) {
        val msg = runCatching { JSONObject(text) }.getOrNull()
        if (msg == null) {
            log("control ← (non-JSON) ${text.take(200)}")
            return
        }
        val type = msg.optString("type")
        val action = msg.optString("action")
        val value = msg.opt("value")
        val chatty = (type == "stream" && action == "bitrate") || msg.has("time")
        when {
            type == "stream" && action == "key" -> log("control ← stream/key (redacted)")
            !chatty -> log("control ← ${text.take(300)}")
        }
        when (type) {
            "settings" -> when (action) {
                "udpforward" -> {
                    val src = if (msg.has("ip")) msg else (value as? JSONObject ?: msg)
                    val host = src.optString("ip")
                    videoPort = src.optInt("videoport")
                    audioPort = src.optInt("audioport")
                    val gen = generation
                    // Resolve off the main thread in case it is ever a host name.
                    io.execute {
                        val ip = runCatching { InetAddress.getByName(host).hostAddress }.getOrNull()
                        if (ip == null) {
                            end(gen, Phase.ERROR, "Bad stream address: $host")
                        } else {
                            main.post {
                                if (gen == generation) {
                                    udpIp = ip
                                    maybeStartMedia()
                                }
                            }
                        }
                    }
                }
                "progress" -> if (phase != Phase.STREAMING) {
                    (value as? Number)?.let { setPhase(Phase.CONNECTING, "Loading the game… ${it.toInt()} %") }
                }
                "terminating" -> end(generation, Phase.ENDED, "The session is ending.")
            }
            "stream" -> when (action) {
                "key" -> {
                    val hex = value?.toString().orEmpty()
                    send(JSONObject().put("type", "stream").put("action", "key").put("value", "ok"))
                    key = hex
                    video?.assembler?.setKey(hex)
                    audio?.depacketizer?.setKey(hex)
                    maybeStartMedia()
                }
                "setstatus" -> {
                    val st = when (value) {
                        is JSONObject -> value
                        is String -> runCatching { JSONObject(value) }.getOrNull()
                        else -> null
                    }
                    if (st != null) {
                        codec = when (st.optString("codec").lowercase()) {
                            "h265", "hevc" -> VideoAssembler.CODEC_HEVC
                            "av1" -> VideoAssembler.CODEC_AV1
                            else -> VideoAssembler.CODEC_H264
                        }
                        mouseIntervalNs = if (st.optBoolean("mouse_drv")) 5_000_000L else 1_000_000L
                        svc = st.optInt("svc", 0)
                        video?.assembler?.setSvc(svc)
                        codecKnown = true
                        maybeStartMedia()
                    }
                }
                "getstatus" -> sendStatus()
            }
            "message" -> if (phase != Phase.STREAMING) setPhase(phase, "Server: ${value ?: action}") else log("server message: ${value ?: action}")
            "controller" -> if (action == "connected") {
                val name = msg.optString("name")
                val id = msg.optInt("id")
                if (name.isNotEmpty() && id > 0) controllerIds[name] = id
                log("controller $name → id $id")
            }
        }
    }

    private fun sendStatus() {
        val codecName = if (hasDecoder(MediaFormat.MIMETYPE_VIDEO_HEVC) && preferHevc) "h265" else "h264"
        send(
            JSONObject().put("type", "stream").put("action", "status").put("value", "ok").put(
                "params",
                JSONObject().put("ver", "v.1.7.9").put("type", "android").put("proto", 5)
                    .put("codec", codecName).put("bitrate_max", bitrateMax).put("framerate_max", 0)
                    .put("gpu", "unknown"),
            ),
        )
        send(
            JSONObject().put("type", "stream").put("action", "screenSize")
                .put("value", JSONObject().put("width", width).put("height", height)),
        )
    }

    var preferHevc = false

    private fun hasDecoder(mime: String): Boolean =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { !it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }

    // ------------------------------------------------------------------ media

    /** The glasses surface to render on; may arrive before or after the stream. */
    fun setSurface(s: Surface?) {
        surface = s
        val v = video
        when {
            s == null -> v?.releaseDecoder()
            v != null -> v.attachSurface(s)
            else -> maybeStartMedia()
        }
    }

    private fun maybeStartMedia() {
        main.post {
            val ip = udpIp ?: return@post
            val k = key ?: return@post
            if (!codecKnown || mediaStarted) return@post
            val s = surface ?: run { log("waiting for the glasses surface"); return@post }
            mediaStarted = true
            log("starting media: $ip video:$videoPort audio:$audioPort codec:$codec")
            try {
                video = VideoChannel(ip, videoPort, k, codec, s).also { it.start() }
                audio = AudioChannel(ip, audioPort, k).also { it.start() }
                keepalive = timers.scheduleWithFixedDelay({
                    video?.sendText("{\"type\":\"keepalive\"}")
                    audio?.sendText("{\"type\":\"keepalive\"}")
                }, 10, 10, TimeUnit.SECONDS)
                // Announce mouse and keyboard.
                send(
                    JSONObject().put("type", "mouse").put("action", "connected")
                        .put("LeftBtnState", false).put("MiddleBtnState", false).put("RightBtnState", false),
                )
                send(JSONObject().put("type", "cursor").put("action", "missed").put("name", ""))
                send(
                    JSONObject().put("type", "keyboard").put("action", "connected")
                        .put("LShiftBtnState", false).put("RShiftBtnState", false)
                        .put("LCtrlBtnState", false).put("RCtrlBtnState", false)
                        .put("LAltBtnState", false).put("RAltBtnState", false)
                        .put("CapslockState", false).put("NumlockState", false),
                )
                setPhase(Phase.STREAMING, "Streaming")
                listener.onStreamingChanged(true)
            } catch (e: Exception) {
                end(generation, Phase.ERROR, "Media start failed: ${e.message}")
            }
        }
    }

    /** UDP socket with the "ping" punch-through and the settings hand-off. */
    private abstract inner class UdpChannel(ip: String, private val port: Int, bufSize: Int) {
        val socket = DatagramSocket().apply { receiveBufferSize = 1 shl 20 }
        private val address: InetAddress = InetAddress.getByName(ip)
        protected val buf = ByteArray(bufSize)
        @Volatile private var running = true
        @Volatile private var handshakeDone = false
        private val sender = Executors.newSingleThreadExecutor()
        private var thread: Thread? = null

        fun start() {
            thread = Thread({ loop() }, "boost-udp-$port").apply { priority = Thread.MAX_PRIORITY; start() }
            sender.execute {
                val ping = "ping".toByteArray()
                repeat(10) { runCatching { socket.send(DatagramPacket(ping, ping.size, address, port)) } }
            }
        }

        fun sendText(text: String) {
            if (!running) return
            val bytes = text.toByteArray()
            sender.execute { runCatching { socket.send(DatagramPacket(bytes, bytes.size, address, port)) } }
        }

        private fun loop() {
            val packet = DatagramPacket(buf, buf.size)
            while (running) {
                try {
                    socket.receive(packet)
                } catch (e: Exception) {
                    if (running) log("udp $port: ${e.message}")
                    break
                }
                val len = packet.length
                if (!handshakeDone) {
                    val text = String(buf, 0, len, Charsets.UTF_8)
                    if (text.contains("settings")) {
                        handshakeDone = true
                        log("udp $port handshake: ${text.take(200)}")
                        sendText2Control(text)
                    }
                    continue
                }
                onDatagram(buf, len)
            }
        }

        abstract fun onDatagram(data: ByteArray, len: Int)

        open fun close() {
            running = false
            socket.close()
            sender.shutdownNow()
        }
    }

    private fun sendText2Control(text: String) = sendText(text)

    private inner class VideoChannel(ip: String, port: Int, key: String, private val codec: Int, private var surface: Surface) :
        UdpChannel(ip, port, 1500), VideoAssembler.Sink {
        val assembler = VideoAssembler(this).apply { setKey(key); setCodec(codec); setSvc(svc) }
        @Volatile private var decoder: MediaCodec? = null
        /** Guards decoder input against release/re-create from the main thread. */
        private val decoderLock = Any()
        /** After a new decoder: drop frames until the next keyframe. */
        @Volatile private var needKeyframe = false
        @Volatile private var outputRunning = false
        private var pts = 0L

        init {
            createDecoder()
        }

        private fun mime() = when (codec) {
            VideoAssembler.CODEC_HEVC -> MediaFormat.MIMETYPE_VIDEO_HEVC
            VideoAssembler.CODEC_AV1 -> "video/av01"
            else -> MediaFormat.MIMETYPE_VIDEO_AVC
        }

        private fun createDecoder() = synchronized(decoderLock) { createDecoderLocked() }

        private fun createDecoderLocked() {
            val format = MediaFormat.createVideoFormat(mime(), width, height).apply {
                setInteger(MediaFormat.KEY_MAX_WIDTH, maxOf(width, 1920))
                setInteger(MediaFormat.KEY_MAX_HEIGHT, maxOf(height, 1080))
                if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger("vendor.qti-ext-dec-low-latency.enable", 1)
            }
            val codec = MediaCodec.createDecoderByType(mime())
            try {
                codec.configure(format, surface, null, 0)
            } catch (e: Exception) {
                log("decoder: low-latency config refused (${e.message}), retrying plain")
                codec.reset()
                codec.configure(MediaFormat.createVideoFormat(mime(), width, height), surface, null, 0)
            }
            codec.start()
            decoder = codec
            log("decoder ${codec.name} for ${mime()} ${width}x$height")
            outputRunning = true
            needKeyframe = true
            Thread({ drain(codec) }, "boost-video-out").apply { priority = Thread.MAX_PRIORITY; start() }
        }

        private fun drain(codec: MediaCodec) {
            val info = MediaCodec.BufferInfo()
            while (outputRunning && decoder === codec) {
                try {
                    val idx = codec.dequeueOutputBuffer(info, 10_000)
                    if (idx >= 0) codec.releaseOutputBuffer(idx, true)
                } catch (e: Exception) {
                    break
                }
            }
        }

        /** New glasses surface (e.g. the presentation was recreated): new decoder, fresh keyframe. */
        fun attachSurface(s: Surface) {
            releaseDecoder()
            surface = s
            runCatching { createDecoder() }.onFailure { log("decoder re-create failed: ${it.message}") }
            onKeyframeNeeded("new surface")
        }

        fun releaseDecoder() = synchronized(decoderLock) {
            outputRunning = false
            decoder?.let { runCatching { it.stop() }; runCatching { it.release() } }
            decoder = null
        }

        override fun onDatagram(data: ByteArray, len: Int) {
            assembler.onPacket(data, len, android.os.SystemClock.uptimeMillis())
        }

        override fun onFrame(data: ByteArray, length: Int, frameNumber: Int, keyframe: Boolean) {
            synchronized(decoderLock) { feed(data, length, frameNumber, keyframe) }
        }

        private fun feed(data: ByteArray, length: Int, frameNumber: Int, keyframe: Boolean) {
            val codec = decoder ?: return
            if (needKeyframe) {
                if (!keyframe) return
                needKeyframe = false
            }
            try {
                val idx = codec.dequeueInputBuffer(20_000)
                if (idx < 0) {
                    log("decoder busy, dropping frame $frameNumber")
                    onKeyframeNeeded("decoder busy")
                    return
                }
                val input = codec.getInputBuffer(idx) ?: return
                input.clear()
                if (length > input.capacity()) {
                    codec.queueInputBuffer(idx, 0, 0, 0, 0)
                    log("frame $frameNumber too big for decoder buffer ($length)")
                    return
                }
                input.put(data, 0, length)
                pts += 16_666
                codec.queueInputBuffer(idx, 0, length, pts, if (keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            } catch (e: Exception) {
                log("decoder error: ${e.message}")
            }
        }

        override fun onKeyframeNeeded(reason: String) {
            log("requesting keyframe ($reason)")
            send(JSONObject().put("type", "stream").put("action", "lostkeyframe"))
        }

        override fun onNack(packetNumbers: MutableList<Int>) {
            send(JSONObject().put("type", "stream").put("action", "lostpackets").put("value", JSONArray(packetNumbers)))
        }

        override fun log(message: String) {
            this@NativeBoosteroid.log(message)
        }

        override fun close() {
            super.close()
            releaseDecoder()
        }
    }

    private inner class AudioChannel(ip: String, port: Int, key: String) :
        UdpChannel(ip, port, 1 shl 14), AudioDepacketizer.Sink {
        val depacketizer = AudioDepacketizer(this).apply { setKey(key) }
        private val decoder: MediaCodec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        private val track: AudioTrack
        private val silence = ByteArray(960 * 2 * 2)
        private var pts = 0L
        private val info = MediaCodec.BufferInfo()
        private var pcm = ByteArray(960 * 2 * 2 * 2)

        init {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 48000, 2)
            val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("OpusHead".toByteArray()); put(1); put(2); putShort(0); putInt(48000); putShort(0); put(0)
            }.array()
            format.setByteBuffer("csd-0", ByteBuffer.wrap(head))
            format.setByteBuffer("csd-1", ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(0).apply { flip() })
            format.setByteBuffer("csd-2", ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(80_000_000L).apply { flip() })
            decoder.configure(format, null, null, 0)
            decoder.start()
            val min = AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(min, 960 * 4 * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .apply { if (Build.VERSION.SDK_INT >= 26) setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY) }
                .build()
            track.play()
        }

        override fun onDatagram(data: ByteArray, len: Int) = depacketizer.onPacket(data, len)

        override fun onOpus(data: ByteArray, length: Int) {
            try {
                val idx = decoder.dequeueInputBuffer(5_000)
                if (idx >= 0) {
                    val input = decoder.getInputBuffer(idx)!!
                    input.clear()
                    input.put(data, 0, length)
                    pts += 20_000
                    decoder.queueInputBuffer(idx, 0, length, pts, 0)
                }
                while (true) {
                    val out = decoder.dequeueOutputBuffer(info, 0)
                    if (out < 0) break
                    val buffer = decoder.getOutputBuffer(out)!!
                    if (pcm.size < info.size) pcm = ByteArray(info.size)
                    buffer.position(info.offset)
                    buffer.get(pcm, 0, info.size)
                    decoder.releaseOutputBuffer(out, false)
                    track.write(pcm, 0, info.size)
                }
            } catch (e: Exception) {
                log("audio decode: ${e.message}")
            }
        }

        override fun onLost() {
            track.write(silence, 0, silence.size)
        }

        override fun close() {
            super.close()
            runCatching { track.stop(); track.release() }
            runCatching { decoder.stop(); decoder.release() }
        }
    }

    // ------------------------------------------------------------------ input

    private val controllerIds = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val axisState = HashMap<String, Int>()
    private var pendingDx = 0f
    private var pendingDy = 0f
    private var lastMoveNs = 0L

    val streaming: Boolean get() = phase == Phase.STREAMING

    private fun nextTime(): Long? {
        timeCounter++
        if (timeCounter >= 20) {
            timeCounter = 0
            return System.currentTimeMillis()
        }
        return null
    }

    /** Sends over the control socket and (for moves/axes) again over the video UDP socket. */
    private fun sendInput(json: JSONObject, alsoUdp: Boolean) {
        if (!streaming) return
        if (alsoUdp) json.put("id_cmd", idCmd.incrementAndGet())
        nextTime()?.let { json.put("time", it) }
        send(json)
        if (alsoUdp) {
            json.put("from_udp", true)
            video?.sendText(json.toString())
        }
    }

    fun mouseMove(dx: Float, dy: Float) {
        pendingDx += dx
        pendingDy += dy
        val now = System.nanoTime()
        if (now - lastMoveNs < mouseIntervalNs) return
        lastMoveNs = now
        val ix = pendingDx.toInt()
        val iy = pendingDy.toInt()
        if (ix == 0 && iy == 0) return
        pendingDx -= ix
        pendingDy -= iy
        sendInput(
            JSONObject().put("type", "mouse").put("action", "move")
                .put("X", ix.toDouble()).put("Y", iy.toDouble()).put("offsetX", ix).put("offsetY", iy)
                .put("isVisible", false),
            alsoUdp = true,
        )
    }

    /** 0 left, 1 middle, 2 right (same as DOM button numbers), 3/4 side buttons. */
    fun mouseButton(btn: Int, down: Boolean) {
        sendInput(JSONObject().put("type", "mouse").put("action", "button").put("btn", btn).put("isPressed", down), false)
    }

    fun wheel(vertical: Float) {
        if (vertical == 0f) return
        sendInput(JSONObject().put("type", "mouse").put("action", "wheel").put("deltaY", if (vertical > 0) -1 else 1), false)
    }

    fun keyboardKey(virtualKey: Int, down: Boolean) {
        sendInput(JSONObject().put("type", "keyboard").put("action", "button").put("code", virtualKey).put("isPressed", down), false)
    }

    /** Physical/soft keyboard event; returns false if the key has no mapping. */
    fun key(event: KeyEvent): Boolean {
        val vk = BoostKeys.toVirtualKey(event.keyCode) ?: return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0) return true
        when (event.action) {
            KeyEvent.ACTION_DOWN -> keyboardKey(vk, true)
            KeyEvent.ACTION_UP -> keyboardKey(vk, false)
            else -> return false
        }
        return true
    }

    /** Text from the phone's soft keyboard, typed as key presses (with Shift where needed). */
    fun typeText(text: String) {
        val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray()) ?: return
        for (e in events) {
            val vk = BoostKeys.toVirtualKey(e.keyCode) ?: continue
            keyboardKey(vk, e.action == KeyEvent.ACTION_DOWN)
        }
    }

    // Controllers ---------------------------------------------------------------

    private fun controllerId(deviceId: Int): Int? {
        val name = deviceId.toString()
        controllerIds[name]?.let { return if (it > 0) it else null }
        if (!controllerIds.containsKey("pending-$name")) {
            controllerIds["pending-$name"] = -1
            send(JSONObject().put("type", "controller").put("action", "connected").put("name", name))
        }
        return null
    }

    fun controllerKey(event: KeyEvent): Boolean {
        val id = controllerId(event.deviceId) ?: return true
        val down = event.action == KeyEvent.ACTION_DOWN
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT -> {
                val bit = when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> 1
                    KeyEvent.KEYCODE_DPAD_RIGHT -> 2
                    KeyEvent.KEYCODE_DPAD_DOWN -> 4
                    else -> 8
                }
                val k = "$id:hat"
                val prev = axisState[k] ?: 0
                val hat = if (down) prev or bit else prev and bit.inv()
                if (hat != prev) {
                    axisState[k] = hat
                    sendInput(JSONObject().put("type", "controller").put("action", "pad").put("hat", hat).put("id", id), false)
                }
            }
            KeyEvent.KEYCODE_BUTTON_L2 -> axis(id, 2, if (down) 32767 else -32767, force = true)
            KeyEvent.KEYCODE_BUTTON_R2 -> axis(id, 5, if (down) 32767 else -32767, force = true)
            else -> {
                val b = BoostKeys.controllerButton(event.keyCode) ?: return true
                fun button(v: Int) = sendInput(
                    JSONObject().put("type", "controller").put("action", "button")
                        .put("button", b).put("value", v).put("id", id),
                    false,
                )
                if (b == 6 || b == 7) {
                    // Like the official client: Back/Start are tapped on release.
                    if (!down) {
                        button(1)
                        main.postDelayed({ button(0) }, 60)
                    }
                } else {
                    button(if (down) 1 else 0)
                }
            }
        }
        return true
    }

    private fun axis(id: Int, index: Int, value: Int, force: Boolean = false) {
        val k = "$id:$index"
        val prev = axisState[k]
        if (!force && prev != null && abs(prev - value) <= 1000 && value != 0 && abs(value) != 32767) return
        if (prev == value) return
        axisState[k] = value
        sendInput(
            JSONObject().put("type", "controller").put("action", "axes").put("axes", index).put("value", value).put("id", id),
            alsoUdp = true,
        )
    }

    fun controllerMotion(event: MotionEvent): Boolean {
        val id = controllerId(event.deviceId) ?: return true
        fun stick(a: Int) = (event.getAxisValue(a) * 32767f).roundToInt()
        fun trigger(a: Int) = (event.getAxisValue(a) * 32767f * 2f).roundToInt() - 32767
        axis(id, 0, stick(MotionEvent.AXIS_X))
        axis(id, 1, stick(MotionEvent.AXIS_Y))
        axis(id, 3, stick(MotionEvent.AXIS_Z))
        axis(id, 4, stick(MotionEvent.AXIS_RZ))
        val lt = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val rt = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
        axis(id, 2, (lt * 32767f * 2f).roundToInt() - 32767)
        axis(id, 5, (rt * 32767f * 2f).roundToInt() - 32767)
        val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        var hat = 0
        if (hy < -0.5f) hat = hat or 1
        if (hx > 0.5f) hat = hat or 2
        if (hy > 0.5f) hat = hat or 4
        if (hx < -0.5f) hat = hat or 8
        val k = "$id:hat"
        if (axisState[k] != hat) {
            axisState[k] = hat
            sendInput(JSONObject().put("type", "controller").put("action", "pad").put("hat", hat).put("id", id), false)
        }
        return true
    }

    // ------------------------------------------------------------------- stop

    /**
     * Ends the session from a callback of generation [gen]: frees everything and reports
     * [p]. Ignored if the session was already replaced or stopped.
     */
    private fun end(gen: Int, p: Phase, msg: String) {
        main.post {
            if (gen != generation) return@post
            teardown()
            setPhase(p, msg)
            listener.onStreamingChanged(false)
        }
    }

    /** Stops the session the user started (also leaves the queue). */
    fun stop(silent: Boolean = false) {
        val wasQueued = phase == Phase.QUEUED
        teardown()
        if (wasQueued) io.execute { runCatching { api.dequeue() } }
        setPhase(Phase.IDLE, "Stopped", quiet = silent)
        main.post { listener.onStreamingChanged(false) }
    }

    /** Frees executors and the HTTP client; the instance is unusable afterwards. */
    fun release() {
        stop(silent = true)
        io.shutdown()
        timers.shutdownNow()
        http.dispatcher.executorService.shutdown()
    }

    private fun teardown() {
        generation++
        queueSocket?.close(1000, "Close socket")
        queueSocket = null
        control?.close(1000, "Close socket")
        control = null
        controlOpen = false
        keepalive?.cancel(false)
        keepalive = null
        video?.close()
        audio?.close()
        video = null
        audio = null
        mediaStarted = false
        udpIp = null
        key = null
        codecKnown = false
        controllerIds.clear()
        axisState.clear()
    }
}
