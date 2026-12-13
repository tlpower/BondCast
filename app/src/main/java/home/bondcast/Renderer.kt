package home.bondcast

import java.io.*
import java.net.*
import java.util.UUID
import java.util.concurrent.*

class Renderer(private val address: Inet4Address, private val uuid: String,
               private val control: (Command) -> Playback) : Closeable {
    private val group = InetSocketAddress("239.255.255.250", 1900)
    private val types = listOf("upnp:rootdevice", uuid, DEVICE) + Upnp.actions.keys.map(::service)
    private val http = ServerSocket()
    private val multicast = MulticastSocket(null)
    private val events = ScheduledThreadPoolExecutor(1)
    private val clients = ThreadPoolExecutor(3, 5, 10, TimeUnit.SECONDS, ArrayBlockingQueue(10))
    private val subscriptions = ConcurrentHashMap<String, Sub>()
    private class Sub(val service: String, val endpoint: URI, @Volatile var until: Long, var sequence: Long = 0)
    private val location get() = "http://${address.hostAddress}:${http.localPort}/device.xml"
    @Volatile private var closed = false
    @Volatile private var snapshot = Playback()

    fun start(): String {
        val network = requireNotNull(NetworkInterface.getByInetAddress(address))
        http.bind(InetSocketAddress(address, 0))
        multicast.reuseAddress = true
        multicast.bind(InetSocketAddress(1900))
        multicast.networkInterface = network
        multicast.timeToLive = 2
        multicast.joinGroup(group, network)
        Thread({
            while (!closed) {
                try {
                    val peer = http.accept()
                    try {
                        clients.execute { peer.use { runCatching { handle(it) } } }
                    } catch (_: RejectedExecutionException) { peer.close() }
                } catch (_: IOException) { break }
            }
        }, "UPnP HTTP").start()
        Thread({
            val packet = DatagramPacket(ByteArray(8192), 8192)
            while (!closed) {
                try {
                    packet.length = packet.data.size
                    multicast.receive(packet)
                    if (!local(packet.address)) continue
                    val request = String(packet.data, 0, packet.length, Charsets.US_ASCII)
                    if (!request.startsWith("M-SEARCH ", true) || !request.contains("ssdp:discover", true)) continue
                    val search = request.lineSequence().firstOrNull { it.startsWith("ST:", true) }
                        ?.substringAfter(':')?.trim() ?: continue
                    for (type in types) if (search.equals("ssdp:all",true) || search.equals(type,true))
                        send(type, "response", packet.socketAddress)
                } catch (_: IOException) { if (closed) break }
            }
        }, "SSDP").start()
        events.scheduleAtFixedRate({
            val now = System.nanoTime()
            for ((sid, sub) in subscriptions) {
                if (sub.until <= now) subscriptions.remove(sid, sub)
            }
            types.forEach { send(it, "alive", group) }
        }, 0, 120, TimeUnit.SECONDS)
        return location
    }

    private fun local(ip: InetAddress) = ip.isSiteLocalAddress || ip.isLinkLocalAddress || ip.isLoopbackAddress

    private fun send(type: String, kind: String, dest: SocketAddress) {
        val usn = if (type == uuid) uuid else "$uuid::$type"
        val start = if (kind == "response") "HTTP/1.1 200 OK\r\nEXT:\r\nST: $type"
            else "NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nNT: $type\r\nNTS: ssdp:$kind"
        val msg = "$start\r\nUSN: $usn\r\nLOCATION: $location\r\nSERVER: $SERVER\r\nCACHE-CONTROL: max-age=300\r\n\r\n".toByteArray()
        runCatching { multicast.send(DatagramPacket(msg,msg.size,dest)) }
    }

    private fun handle(peer: Socket) {
        if (!local(peer.inetAddress)) return
        peer.soTimeout = 4000
        val input = peer.getInputStream().buffered()
        val output = peer.getOutputStream()
        var remaining = 16384
        fun line(): String {
            val s = StringBuilder()
            while (--remaining >= 0) {
                val c = input.read()
                if (c < 0) throw EOFException()
                if (c == 10) return s.toString().trimEnd()
                s.append(c.toChar())
            }
            throw IOException()
        }
        val (method,path) = line().split(" ")
        val headers = mutableMapOf<String,String>()
        while (true) {
            val entry = line()
            if (entry.isEmpty()) break
            headers[entry.substringBefore(':').lowercase()] = entry.substringAfter(':').trim()
        }
        fun reply(body: String = "", status: String = "200 OK", extra: String = "") {
            val bytes = body.toByteArray()
            output.write(("HTTP/1.1 $status\r\nSERVER: $SERVER\r\nConnection: close\r\n" +
                "Content-Type: text/xml; charset=\"utf-8\"\r\nContent-Length: ${bytes.size}\r\n$extra\r\n").toByteArray())
            if (method != "HEAD") output.write(bytes)
            output.flush()
        }
        val name = path.substringAfterLast('/').removeSuffix(".xml")
        when {
            method in setOf("GET","HEAD") && path == "/device.xml" -> reply(Upnp.device(uuid))
            method in setOf("GET","HEAD") && name in Upnp.actions && path == "/$name.xml" -> reply(Upnp.description(name))
            method == "POST" && path == "/control/$name" && name in Upnp.actions -> {
                val size = headers["content-length"]?.toIntOrNull() ?: 0
                if (size !in 1..262144) return reply(status="400 Bad Request")
                if (headers["expect"] == "100-continue") output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
                val body = ByteArray(size)
                DataInputStream(input).readFully(body)
                try {
                    val cmd = Upnp.parse(name, body)
                    val result = control(cmd)
                    reply(Upnp.result(name, cmd.action, result))
                    changed(result)
                } catch (e: Exception) {
                    reply(Upnp.fault(e as? Fault ?: Fault(402,"Invalid Args")), "500 Internal Server Error")
                }
            }
            method in setOf("SUBSCRIBE","UNSUBSCRIBE") && path == "/event/$name" && name in Upnp.actions -> {
                val sid = headers["sid"] ?: "uuid:${UUID.randomUUID()}"
                val sub = subscriptions[sid]
                val ip = peer.inetAddress.hostAddress
                val until = System.nanoTime() + 300_000_000_000L
                if (sub != null && sub.endpoint.host == ip && sub.service == name) {
                    if (method == "UNSUBSCRIBE") { subscriptions.remove(sid); return reply() }
                    sub.until = until
                } else {
                    val uri = runCatching { URI(headers["callback"]!!.removeSurrounding("<",">")) }.getOrNull()
                    if (method != "SUBSCRIBE" || "sid" in headers || uri == null || uri.scheme != "http" ||
                        uri.host != ip || uri.port !in 1..65535 || subscriptions.size >= 24)
                        return reply(status="412 Precondition Failed")
                    subscriptions[sid] = Sub(name, uri, until)
                }
                reply(extra="SID: $sid\r\nTIMEOUT: Second-300\r\n")
                if (sub == null) events.execute { notify(sid, snapshot) }
            }
            else -> reply(status="404 Not Found")
        }
    }

    fun changed(next: Playback) {
        if (closed || snapshot.copy(position = next.position) == next) return
        snapshot = next
        runCatching { events.execute { subscriptions.keys.forEach { notify(it, next) } } }
    }

    private fun notify(sid: String, p: Playback) {
        val sub = subscriptions[sid] ?: return
        val uri = sub.endpoint
        if (sub.until <= System.nanoTime()) { subscriptions.remove(sid); return }
        try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(uri.host, uri.port), 800)
                val body = Upnp.event(sub.service, p).toByteArray()
                val path = uri.rawPath.ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
                val msg = "NOTIFY $path HTTP/1.1\r\nHOST: ${uri.host}:${uri.port}\r\n" +
                    "NT: upnp:event\r\nNTS: upnp:propchange\r\nSID: $sid\r\nSEQ: ${sub.sequence++}\r\n" +
                    "Content-Type: text/xml; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                sock.getOutputStream().apply { write(msg.toByteArray()); write(body); flush() }
            }
        } catch (_: IOException) { subscriptions.remove(sid) }
    }

    override fun close() {
        closed = true
        events.shutdownNow()
        clients.shutdownNow()
        if (http.isBound) types.forEach { send(it, "byebye", group) }
        multicast.close()
        http.close()
    }
}
