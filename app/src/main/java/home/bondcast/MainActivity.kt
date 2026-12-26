package home.bondcast

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.*
import android.util.Log
import android.view.*
import android.widget.*
import androidx.media3.common.*
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.net.Inet4Address
import java.util.UUID
import java.util.concurrent.*
import kotlin.math.roundToInt

@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class MainActivity : Activity(), SurfaceHolder.Callback, Player.Listener {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var stage: FrameLayout
    private lateinit var screen: SurfaceView
    private var about: AboutView? = null
    private lateinit var home: Lobby
    private lateinit var player: ExoPlayer
    private var lock: WifiManager.MulticastLock? = null
    private var foreground = false
    private var ready = false
    private var generation = 0
    private var ip: Inet4Address? = null
    private var mirror: MirrorSession? = null
    private var renderer: Renderer? = null
    private var mirroring = false
    private var highRefreshRequested = false
    private var pictureSize: String? = null
    private var media = ""
    private var stopped = false
    private var muted = false
    private var volume = 80
    private val pref by lazy { getSharedPreferences("receiver", Context.MODE_PRIVATE) }
    private val id by lazy {
        pref.getString("id", null) ?: UUID.randomUUID().toString().also { pref.edit().putString("id", it).apply() }
    }
    companion object { private val network = Executors.newSingleThreadExecutor() }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        // Both players resize the SurfaceView. Fill the exposed margins, not the video surface.
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        stage = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        screen = SurfaceView(this).apply { holder.addCallback(this@MainActivity) }
        home = Lobby(this)
        home.alternate = pref.getBoolean("mirrorAlternate", false)
        home.mode = if (BuildConfig.FLAVOR == "legacy") {
            MirrorMode.legacy(pref.getBoolean("mirrorFullHd", false))
        } else {
            val defaults = MirrorMode.defaults(Build.VERSION.SDK_INT, Build.PRODUCT)
            MirrorMode.standard(
                pref.getInt("mirrorHeight", defaults.height),
                pref.getInt("mirrorFps", defaults.fps)
            )
        }
        stage.addView(screen, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        stage.addView(home, FrameLayout.LayoutParams(-1, -1))
        setContentView(stage)
        home.onAbout = ::openAbout
        home.setOnClickListener { reconnect() }
        // Keep the first directional key for the Activity even after touch input.
        home.isFocusable = false
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultHttpDataSource.Factory()
                .setUserAgent(USER_AGENT).setConnectTimeoutMs(8000).setReadTimeoutMs(12000)))
            .build().also {
                it.addListener(this)
                it.volume = volume / 100f
                it.setAudioAttributes(AudioAttributes.DEFAULT, true)
            }
        onBackInvoked()
    }

    private fun onBackInvoked() {
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
    }
    override fun onBackPressed() = back()
    private fun closeAbout() {
        about?.let { stage.removeView(it) }
        about = null
    }
    private fun openAbout() {
        if (about != null || mirroring || media.isNotEmpty()) return
        about = AboutView(this, home.mode, ::closeAbout).also { stage.addView(it, FrameLayout.LayoutParams(-1,-1)) }
    }
    private fun back() {
        about?.let { it.back(); return }
        if (mirroring || media.isNotEmpty()) {
            val restart = mirroring
            endMedia()
            if (restart) reconnect()
        } else finish()
    }

    override fun onStart() {
        super.onStart()
        foreground = true
        if (ready) reconnect()
        ui.post(poll)
    }

    override fun onStop() {
        closeAbout()
        foreground = false
        ui.removeCallbacks(poll)
        shutdown()
        super.onStop()
    }
    override fun onDestroy() { player.release(); super.onDestroy() }
    override fun surfaceCreated(holder: SurfaceHolder) { ready = true; if (foreground) reconnect() }
    override fun surfaceDestroyed(holder: SurfaceHolder) { ready = false; shutdown() }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {}

    private fun address(): Inet4Address? {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val active = if (Build.VERSION.SDK_INT >= 23) cm.activeNetwork else {
            // Android 5 exposes the default network's type, but not its Network handle.
            val type = cm.activeNetworkInfo?.type ?: return null
            cm.allNetworks.firstOrNull { network ->
                cm.getNetworkInfo(network)?.let { it.type == type && it.isConnected } == true
            }
        } ?: return null
        return cm.getLinkProperties(active)?.linkAddresses?.map { it.address }
            ?.filterIsInstance<Inet4Address>()?.firstOrNull { it.isSiteLocalAddress || it.isLinkLocalAddress }
    }
    private val poll = object : Runnable {
        override fun run() {
            if (!foreground) return
            if (ready && address() != ip) reconnect()
            ui.postDelayed(this, 4000)
        }
    }
    // A hint scoped to this video surface or window. Leave display mode selection to Android.
    private fun preferHighRefresh(enable: Boolean) {
        if (highRefreshRequested == enable) return
        highRefreshRequested = enable
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val surface = screen.holder.surface
                if (surface.isValid) surface.setFrameRate(if (enable) 120f else 0f,
                    Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            } else if (Build.VERSION.SDK_INT >= 23) {
                val rate = if (enable) {
                    val display = screen.display ?: return
                    val current = display.mode
                    display.supportedModes.firstOrNull {
                        it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight &&
                            it.refreshRate in 119f..121f
                    }?.refreshRate ?: return
                } else 0f
                window.attributes = window.attributes.apply { preferredRefreshRate = rate }
            }
        } catch (e: RuntimeException) {
            Log.w("BondCast", "Display refresh preference unavailable", e)
        }
    }

    private fun shutdown() {
        generation++
        preferHighRefresh(false)
        val oldMirror = mirror
        val oldRenderer = renderer
        mirror = null
        renderer = null
        ip = null
        mirroring = false
        pictureSize = null
        home.busy = false
        home.mirrorStatus = null
        home.contact = 0
        endMedia()
        network.execute { oldRenderer?.close(); oldMirror?.close() }
        lock?.let { if (it.isHeld) it.release() }
        lock = null
    }

    private fun reconnect() {
        if (!ready || !foreground) return
        shutdown()
        val addr = address()
        ip = addr
        val useAlternate = home.alternate
        val mode = home.mode
        home.update(addr?.hostAddress, false, false, addr != null)
        if (addr == null) return
        // Wired TVs may omit the Wi-Fi service or reject multicast locks.
        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            lock = wifi?.createMulticastLock("BondCast")?.apply { acquire() }
        } catch (e: RuntimeException) {
            Log.w("BondCast", "Wi-Fi multicast lock unavailable", e)
        }
        val token = generation
        val surface = screen.holder.surface
        val uuid = id
        val mac = ByteArray(6) { (UUID.fromString(uuid).leastSignificantBits ushr (it*8)).toByte() }
        mac[0] = if (useAlternate) 6 else 2
        val apple = createMirror(applicationContext, surface, MirrorEvents({ running, error ->
            ui.post {
                if (token == generation) {
                    if (running && !mirroring) {
                        closeAbout()
                        endMedia()
                        mirroring = true
                        preferHighRefresh(mode.highFrameRate)
                        pictureSize = null
                        home.visibility = View.VISIBLE
                    } else if (!running && mirroring) {
                        mirroring = false
                        preferHighRefresh(false)
                        home.contact = 0
                        home.visibility = View.VISIBLE
                        fit(16,9)
                    }
                    if (error != null) message(error)
                }
            }
        }, { w,h -> ui.post {
            if (token == generation && mirroring) {
                pictureSize = "$w × $h"
                fit(w,h)
            }
        } },
        { status ->
            ui.post {
                if (token == generation) {
                    home.mirrorStatus = status
                    if (mirroring) home.visibility = if (status == null) View.GONE else View.VISIBLE
                }
            }
        }, { stage ->
            ui.post { if (token == generation) home.contact = stage }
        }))
        mirror = apple
        var air: Boolean? = null
        var rendererReady = false
        fun updateServices() {
            home.update(addr.hostAddress, air == true, renderer != null, air == null || !rendererReady)
        }
        network.execute {
            apple.open(mac, useAlternate, mode) { available ->
                ui.post {
                    if (token == generation) {
                        air = available
                        updateServices()
                    }
                }
            }
            var dlna: Renderer? = null
            try {
                dlna = Renderer(addr,"uuid:$uuid") { cmd ->
                    val task = FutureTask {
                        check(token == generation)
                        control(cmd)
                    }
                    ui.post(task)
                    try { task.get(2500, TimeUnit.MILLISECONDS) }
                    catch (e: ExecutionException) { throw e.cause ?: e }
                    catch (e: TimeoutException) { task.cancel(false); throw e }
                }
                Log.i("BondCast", "Renderer ${dlna.start()}")
            } catch (e: Exception) {
                Log.e("BondCast","DLNA",e)
                dlna?.close()
                dlna = null
            }
            ui.post {
                if (token == generation) {
                    renderer = dlna
                    rendererReady = true
                    updateServices()
                } else network.execute { dlna?.close() }
            }
        }
    }

    private fun fit(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || stage.width == 0) return
        val scale = minOf(stage.width.toFloat()/w, stage.height.toFloat()/h)
        val width = (w*scale).toInt().coerceAtLeast(1)
        val height = (h*scale).toInt().coerceAtLeast(1)
        if (screen.layoutParams.width != width || screen.layoutParams.height != height)
            screen.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER)
    }

    private fun endMedia() {
        media = ""
        stopped = false
        player.stop()
        player.clearMediaItems()
        player.clearVideoSurface()
        if (!mirroring) { home.visibility = View.VISIBLE; fit(16,9) }
        renderer?.changed(snapshot())
    }
    private fun snapshot(): Playback {
        val state = when {
            media.isEmpty() -> "NO_MEDIA_PRESENT"
            stopped -> "STOPPED"
            !player.playWhenReady -> "PAUSED_PLAYBACK"
            player.playbackState == Player.STATE_BUFFERING -> "TRANSITIONING"
            else -> "PLAYING"
        }
        return Playback(media,state,player.currentPosition,player.duration.coerceAtLeast(0),volume,muted)
    }

    private fun control(cmd: Command): Playback {
        val args = cmd.args
        if (mirroring && !cmd.action.startsWith("Get")) throw Fault(701,"Transition not available")
        when (cmd.action) {
            "SetAVTransportURI" -> {
                val uri = args.getValue("CurrentURI")
                if (uri.isNotEmpty() && !playable(uri)) throw Fault(714,"Unsupported resource")
                endMedia()
                if (uri.isNotEmpty()) {
                    closeAbout()
                    media = uri
                    stopped = true
                    player.playWhenReady = false
                    player.setMediaItem(MediaItem.fromUri(uri))
                }
            }
            "Play" -> {
                if (media.isEmpty()) throw Fault(701,"No media")
                stopped = false
                home.visibility = View.GONE
                player.setVideoSurface(screen.holder.surface)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
            "Pause" -> player.pause()
            "Stop" -> endMedia()
            "Seek" -> {
                if (args["Unit"] !in setOf("REL_TIME","ABS_TIME")) throw Fault(710,"Seek mode not supported")
                player.seekTo(seconds(args.getValue("Target")) * 1000)
            }
            "SetVolume" -> volume = args.getValue("DesiredVolume").toInt().coerceIn(0,100)
            "SetMute" -> muted = args.getValue("DesiredMute").lowercase() in setOf("1","yes","true")
        }
        player.volume = if (muted) 0f else volume / 100f
        return snapshot()
    }

    override fun onVideoSizeChanged(size: VideoSize) {
        if (!mirroring && media.isNotEmpty()) fit((size.width*size.pixelWidthHeightRatio).toInt(),size.height)
    }
    override fun onEvents(p: Player, events: Player.Events) {
        if (media.isNotEmpty() && p.playbackState == Player.STATE_ENDED) endMedia()
        else renderer?.changed(snapshot())
    }
    override fun onPlayerError(error: PlaybackException) {
        Log.w("BondCast", error.errorCodeName)
        endMedia()
        message("无法播放，请检查视频地址、格式或投屏权限")
    }
    private fun message(text: String) = Toast.makeText(this,text,Toast.LENGTH_SHORT).show()
    private fun chooseMode(up: Boolean) {
        if (home.busy || !foreground || !ready) return
        if (mirroring && home.mirrorStatus == null) {
            message("请先停止屏幕镜像，再切换画质")
            return
        }
        val legacy = BuildConfig.FLAVOR == "legacy"
        val mode = when {
            legacy -> MirrorMode.legacy(up)
            up -> home.mode.nextFps()
            home.mode.highResolution && home.mirrorStatus != null -> home.mode.copy(height = 1080)
            else -> home.mode.nextSize()
        }
        if (mode == home.mode) return
        home.mode = mode
        if (legacy) pref.edit().putBoolean("mirrorFullHd", mode.height == 1080).apply()
        else pref.edit().putInt("mirrorHeight", mode.height).putInt("mirrorFps", mode.fps).apply()
        // A new /info exchange is required for the sender to see this selection.
        reconnect()
        val label = if (mode.experimental) "实验档 " else ""
        message("已选择 $label${mode.resolution} · ${mode.fps} 帧/秒，请重新发起镜像")
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        about?.let { return if (it.key(keyCode, event.repeatCount)) true else super.onKeyDown(keyCode, event) }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (event.repeatCount > 0) return true
                if (media.isNotEmpty() && !stopped) {
                    if (player.playWhenReady) player.pause() else player.play()
                } else if (mirroring && home.mirrorStatus == null) {
                    pictureSize?.let { size ->
                        if (BuildConfig.FLAVOR == "legacy") message("镜像输入  $size")
                        else {
                            val hz = screen.display?.refreshRate?.takeIf { it > 0 }?.roundToInt()
                            val display = hz?.let { "  ·  系统 $it Hz" }.orEmpty()
                            val input = mirror?.inputFps() ?: "统计中"
                            val decoded = mirror?.decodedFps() ?: "统计中"
                            val late = mirror?.peakLateMs()?.let { "  ·  最晚 ${it}ms" }.orEmpty()
                            message("$size$display\n输入 $input  ·  解码 $decoded 帧/秒$late")
                        }
                    }
                } else if (!home.busy) reconnect()
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (media.isNotEmpty()) return super.onKeyDown(keyCode, event)
                if (event.repeatCount == 0) chooseMode(keyCode == KeyEvent.KEYCODE_DPAD_UP)
            }
            KeyEvent.KEYCODE_MEDIA_STOP -> if (mirroring || media.isNotEmpty()) back()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (media.isNotEmpty()) {
                player.seekTo((player.currentPosition + if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -10000 else 10000).coerceAtLeast(0))
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && event.repeatCount == 0) {
                openAbout()
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && event.repeatCount == 0 &&
                !mirroring && !home.busy && ready && foreground) {
                home.alternate = !home.alternate
                pref.edit().putBoolean("mirrorAlternate", home.alternate).apply()
                reconnect()
            }
            else -> return super.onKeyDown(keyCode,event)
        }
        return true
    }
}
