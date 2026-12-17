package home.bondcast

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.*
import android.util.Log
import android.view.Surface

// Only the Surface and control messages cross processes. Compressed media and
// decoded frames stay on the receiver side, including during a codec failure.
private const val OPEN = 1
private const val READY = 2
private const val STATE = 3
private const val RESIZE = 4
private const val PROGRESS = 5
private const val CONTACT = 6

internal fun createMirror(context: Context, surface: Surface, events: MirrorEvents): MirrorSession =
    RemoteMirror(context, surface, events)

private class RemoteMirror(
    private val context: Context, private val surface: Surface, private val events: MirrorEvents
) : MirrorSession, ServiceConnection {
    // Bind/unbind and all callbacks are serialized on the UI thread.
    private val main = Handler(Looper.getMainLooper())
    private var bound = false
    private lateinit var request: Message
    private lateinit var availability: (Boolean) -> Unit
    private var phase: String? = null
    private val timeout = Runnable { lost() }
    private val replies = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (bound) when (msg.what) {
            READY -> {
                main.removeCallbacks(timeout)
                if (msg.arg1 == 1) availability(true) else lost()
            }
            STATE -> {
                if (msg.arg1 == 0) phase = null
                events.state(msg.arg1 == 1, msg.data.getString("text"))
            }
            RESIZE -> events.resize(msg.arg1, msg.arg2)
            PROGRESS -> {
                val status = msg.data.getString("text")
                phase = status?.substringBefore(' ') ?: phase?.let { "播放" }
                events.progress(status)
            }
            CONTACT -> events.contact(msg.arg1)
        }
        true
    })

    override fun open(id: ByteArray, alternate: Boolean, mode: MirrorMode, ready: (Boolean) -> Unit) {
        main.post {
            availability = ready
            request = Message.obtain(null, OPEN).apply {
                replyTo = replies
                data = Bundle().apply {
                    putParcelable("surface", surface)
                    putByteArray("id", id)
                    putBoolean("alternate", alternate)
                    putBoolean("fullHd", mode.height == 1080)
                }
            }
            bound = try {
                context.bindService(Intent(context, MirrorService::class.java), this, Context.BIND_AUTO_CREATE)
            } catch (e: RuntimeException) {
                Log.e("BondCast", "Cannot bind mirror service", e)
                false
            }
            if (bound) main.postDelayed(timeout, 10000) else lost()
        }
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (!bound) return
        try {
            Messenger(service).send(request)
        } catch (e: RemoteException) {
            lost()
        }
    }

    override fun onServiceDisconnected(name: ComponentName) { if (bound) lost() }
    override fun onBindingDied(name: ComponentName) { if (bound) lost() }
    override fun onNullBinding(name: ComponentName) { if (bound) lost() }

    private fun unbind() {
        main.removeCallbacks(timeout)
        if (bound) {
            bound = false
            context.unbindService(this)
        }
    }

    private fun lost() {
        // Drop the binding so Android cannot loop on a crashing vendor codec.
        unbind()
        Log.w("BondCast", "Mirror service unavailable, last phase=$phase")
        availability(false)
        events.state(false, null)
        val stage = phase?.let { "（$it）" }.orEmpty()
        events.progress("A7  镜像服务中断$stage，请按确定键后重连")
    }

    override fun close() { main.post { unbind() } }
}

class MirrorService : Service() {
    // Rebinding after a refresh must wait for the previous listener to relinquish its port.
    private companion object {
        val worker = Handler(HandlerThread("MirrorService").apply { start() }.looper)
    }

    private var mirror: Mirror? = null
    private var output: Surface? = null

    @Suppress("DEPRECATION")
    override fun onBind(intent: Intent): IBinder = Messenger(Handler(worker.looper) { msg ->
        if (msg.what != OPEN || mirror != null) return@Handler true
        val client = msg.replyTo
        fun send(what: Int, a: Int = 0, b: Int = 0, text: String? = null) {
            val reply = Message.obtain(null, what, a, b)
            if (text != null) reply.data.putString("text", text)
            try { client.send(reply) } catch (_: RemoteException) { /* Client has unbound. */ }
        }
        val surface = msg.data.getParcelable<Surface>("surface")
        val id = msg.data.getByteArray("id")
        if (surface == null || !surface.isValid || id?.size != 6) {
            surface?.release()
            send(READY)
            return@Handler true
        }
        output = surface
        mirror = Mirror(surface,
            { active, error -> send(STATE, if (active) 1 else 0, text = error) },
            { w, h -> send(RESIZE, w, h) },
            { status -> send(PROGRESS, text = status) },
            { stage -> send(CONTACT, stage) }
        ).also { receiver ->
            receiver.open(id, msg.data.getBoolean("alternate"), MirrorMode.legacy(msg.data.getBoolean("fullHd"))) {
                send(READY, if (it) 1 else 0)
            }
        }
        true
    }).binder

    override fun onUnbind(intent: Intent): Boolean {
        worker.post {
            mirror?.close()
            mirror = null
            output?.release()
            output = null
        }
        return false
    }
}
