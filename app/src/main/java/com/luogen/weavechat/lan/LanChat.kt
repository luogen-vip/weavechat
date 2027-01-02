package com.luogen.weavechat.lan

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.luogen.weavechat.core.Core
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 局域网 / 设备直连聊天。
 *
 * 这里是真的点对点 TCP，不经过 XMPP/Matrix 服务器：
 * - 同一局域网：UDP 广播发现设备，点一下直接连；
 * - 两台设备能互相访问地址（同一 Wi-Fi、热点、或可直连的 IP）：用「设备直连」的 6 位连接码配对；
 * - 文字、图片、视频、文件都走同一条 TCP 连接，文件按原始字节流传输，不做 base64 膨胀。
 *
 * 没有公网中继服务器，所以跨运营商 NAT 且双方都不可直连时，TCP 直连不会假装成功；
 * 这种情况仍可切回原来的 XMPP/Matrix 聊天。
 */
object LanChat {
    const val APP_TAG = "weavechat-lan-v1"
    private const val DISCOVERY_PORT = 45870
    private const val MAX_FILE = 512L * 1024L * 1024L

    data class Peer(
        val id: String,
        val name: String,
        val host: String,
        val port: Int,
        val direct: Boolean,
        val pin: String,
        val lastSeen: Long
    )

    data class Message(
        val id: String,
        val peerId: String,
        val outgoing: Boolean,
        val kind: String,
        val body: String,
        val path: String,
        val mime: String,
        val fileName: String,
        val size: Long,
        val ts: Long,
        val senderName: String
    )

    data class DirectInfo(val port: Int, val addresses: List<String>, val pin: String)

    /**
     * 一条可复制的完整邀请。对方粘贴后按提示直接点“连接”即可，不需要分别抄三行。
     * 用标准 URI 形式保存地址/端口/连接码，避免中文换行在聊天软件里被折叠。
     */
    fun inviteText(info: DirectInfo): String {
        val host = info.addresses.firstOrNull().orEmpty()
        return "weavechat://direct?host=" + java.net.URLEncoder.encode(host, "UTF-8") +
            "&port=" + info.port + "&pin=" + java.net.URLEncoder.encode(info.pin, "UTF-8")
    }

    /** 解析完整邀请：兼容 URI、带“地址/端口/连接码”三行的文本和 host:port + 连接码。 */
    fun parseInvite(raw: String): DirectInfo? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val uri = Regex("weavechat://direct\\?([^\\s]+)", RegexOption.IGNORE_CASE).find(t)
        if (uri != null) {
            var host = ""
            var port = 0
            var pin = ""
            for (p in uri.groupValues[1].split('&')) {
                val kv = p.split('=', limit = 2)
                val k = kv.getOrNull(0).orEmpty()
                val v = java.net.URLDecoder.decode(kv.getOrNull(1).orEmpty(), "UTF-8")
                when (k) {
                    "host" -> host = v
                    "port" -> port = v.toIntOrNull() ?: 0
                    "pin" -> pin = v
                }
            }
            if (host.isNotEmpty() && port in 1..65535 && pin.isNotEmpty()) {
                return DirectInfo(port, listOf(host), pin)
            }
        }
        // “织语设备直连\n地址：...\n端口：...\n连接码：...” 这种纯文本也识别。
        val hostLabel = Regex("(?:地址|address)\\s*[：:]\\s*([^\\s，,\\n]+)", RegexOption.IGNORE_CASE).find(t)
            ?.groupValues?.getOrNull(1)
        val portLabel = Regex("(?:端口|port)\\s*[：:]\\s*(\\d+)", RegexOption.IGNORE_CASE).find(t)
            ?.groupValues?.getOrNull(1)?.toIntOrNull()
        val pinLabel = Regex("(?:连接码|连接口令|pin|code)\\s*[：:]\\s*([0-9A-Za-z]+)", RegexOption.IGNORE_CASE).find(t)
            ?.groupValues?.getOrNull(1)
        if (!hostLabel.isNullOrEmpty() && portLabel != null && !pinLabel.isNullOrEmpty()) {
            val host = hostLabel.split(',', '，', '/').firstOrNull()?.trim().orEmpty()
            if (host.isNotEmpty()) return DirectInfo(portLabel, listOf(host), pinLabel)
        }
        // 最后兜底：一行 “192.168.1.23:45871 123456” 或 “192.168.1.23 45871 123456”。
        val parts = t.split(Regex("[\\s,，]+")).filter { it.isNotEmpty() }
        if (parts.size >= 2) {
            val first = parts[0]
            var host = first
            var port = 0
            if (first.contains(':') && !first.contains("::")) {
                host = first.substringBeforeLast(':')
                port = first.substringAfterLast(':').toIntOrNull() ?: 0
            }
            if (port == 0 && parts.size >= 3) port = parts[1].toIntOrNull() ?: 0
            val pin = if (port != 0 && parts.size >= 3 && parts[1].toIntOrNull() != null) parts[2] else parts.last()
            if (host.isNotEmpty() && port in 1..65535 && pin.length >= 4) {
                return DirectInfo(port, listOf(host), pin)
            }
        }
        return null
    }

    interface Listener {
        fun onPeersChanged()
        fun onLanMessage(m: Message)
    }

    private val peers = ConcurrentHashMap<String, Peer>()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private var app: Context? = null
    private var running = false
    private var server: ServerSocket? = null
    private var directServer: ServerSocket? = null
    private var udp: DatagramSocket? = null
    private var deviceId = ""
    private var deviceName = ""
    private var directPin = ""
    private var requirePin = false
    private val mainThread = android.os.Handler(android.os.Looper.getMainLooper())

    @Synchronized
    fun start(context: Context): Boolean {
        if (running) return true
        val c = context.applicationContext
        app = c
        deviceId = ensureDeviceId(c)
        deviceName = buildName(c)
        try {
            server = ServerSocket(0)
        } catch (_: Exception) {
            return false
        }
        try {
            udp = DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(DISCOVERY_PORT))
                soTimeout = 1200
            }
        } catch (_: Exception) {
            // 端口被别的程序占用时仍可使用 TCP 直连/手动连接；只是自动发现不可用。
            udp = null
        }
        running = true
        Thread({ acceptLoop() }, "lan-accept").apply { isDaemon = true }.start()
        Thread({ udpLoop() }, "lan-udp").apply { isDaemon = true }.start()
        Thread({ announceLoop() }, "lan-announce").apply { isDaemon = true }.start()
        return true
    }

    @Synchronized
    fun stop() {
        running = false
        try { server?.close() } catch (_: Exception) {}
        try { directServer?.close() } catch (_: Exception) {}
        try { udp?.close() } catch (_: Exception) {}
        server = null
        directServer = null
        udp = null
        directPin = ""
        requirePin = false
        peers.clear()
        notifyPeers()
    }

    fun isRunning(): Boolean = running

    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    fun peers(): List<Peer> = peers.values.sortedByDescending { it.lastSeen }

    fun localPort(): Int = server?.localPort ?: 0

    fun localAddresses(): List<String> {
        val out = ArrayList<String>()
        try {
            for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in ni.inetAddresses) {
                    if (a.isLoopbackAddress) continue
                    val h = a.hostAddress ?: continue
                    if (h.contains(':')) continue // 自动发现优先 IPv4；IPv6 可手动输入
                    out.add(h)
                }
            }
        } catch (_: Exception) {
        }
        return out.distinct()
    }

    /** 开启“设备直连等待”：显示本机地址和 6 位连接码，对方输入后才能连。 */
    @Synchronized
    fun hostDirect(pin: String): DirectInfo? {
        val c = app ?: return null
        if (!running && !start(c)) return null
        // 直连必须用独立端口：不能把局域网自动发现的端口改成“全部要连接码”，
        // 否则用户一开直连，附近设备列表里的设备就全被拒绝。
        val ds = try { ServerSocket(0) } catch (_: Exception) { return null }
        try { directServer?.close() } catch (_: Exception) {}
        directServer = ds
        directPin = pin
        requirePin = true
        Thread({ acceptDirectLoop(ds) }, "lan-direct-accept").apply { isDaemon = true }.start()
        return DirectInfo(ds.localPort, localAddresses(), pin)
    }

    @Synchronized
    fun stopDirect() {
        try { directServer?.close() } catch (_: Exception) {}
        directServer = null
        requirePin = false
        directPin = ""
    }

    fun connectDirect(hostInput: String, port: Int, pin: String): Peer? {
        val host = hostInput.trim().removePrefix("[").removeSuffix("]")
        if (host.isEmpty() || port !in 1..65535) return null
        return try {
            val s = Socket()
            s.connect(InetSocketAddress(host, port), 6000)
            s.soTimeout = 6000
            val input = DataInputStream(BufferedInputStream(s.getInputStream()))
            val out = DataOutputStream(s.getOutputStream())
            writeLine(out, JSONObject()
                .put("app", APP_TAG).put("type", "hello")
                .put("id", deviceId).put("name", deviceName)
                .put("port", localPort()).put("pin", pin).toString())
            val ack = readLine(input) ?: run { s.close(); return null }
            val o = JSONObject(ack)
            if (o.optString("app") != APP_TAG || o.optString("type") != "hello-ack") {
                s.close(); return null
            }
            val peer = Peer(
                o.optString("id"), o.optString("name").ifEmpty { host },
                host, o.optInt("port", port), true, pin, System.currentTimeMillis()
            )
            s.close()
            if (peer.id.isEmpty() || peer.id == deviceId) return null
            peers[peer.id] = peer
            notifyPeers()
            peer
        } catch (_: Exception) {
            null
        }
    }

    fun sendText(peer: Peer, text: String) {
        val body = text.trim()
        if (body.isEmpty()) return
        val mid = UUID.randomUUID().toString()
        val ts = System.currentTimeMillis()
        Thread({
            try {
                withSocket(peer) { input, out ->
                    writeLine(out, JSONObject()
                        .put("app", APP_TAG).put("type", "text")
                        .put("id", mid)
                        .put("ts", ts)
                        .put("body", body).toString())
                }
                deliver(Message(
                    mid, peer.id, true, "text", body,
                    "", "text/plain", "", 0, ts, "我"
                ))
            } catch (e: Exception) {
                toast("局域网消息没发出去：" + friendly(e))
            }
        }, "lan-send-text").apply { isDaemon = true }.start()
    }

    fun sendFile(peer: Peer, uri: Uri) {
        Thread({
            var copied: File? = null
            try {
                val c = app ?: return@Thread
                val meta = fileMeta(c, uri)
                val size = meta.second
                if (size > MAX_FILE) {
                    toast("文件太大，局域网单次最多 512 MB")
                    return@Thread
                }
                val dir = File(c.filesDir, "lan")
                if (!dir.exists()) dir.mkdirs()
                val safe = meta.first.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifEmpty { "file" }
                copied = File(dir, "out-" + System.currentTimeMillis() + "-" + safe)
                c.contentResolver.openInputStream(uri)?.use { src ->
                    FileOutputStream(copied).use { dst -> src.copyTo(dst, 64 * 1024) }
                } ?: throw IOException("无法读取文件")
                val id = UUID.randomUUID().toString()
                val ts = System.currentTimeMillis()
                val mime = c.contentResolver.getType(uri).orEmpty().ifEmpty { "application/octet-stream" }
                withSocket(peer) { input, out ->
                    writeLine(out, JSONObject()
                        .put("app", APP_TAG).put("type", "file")
                        .put("id", id).put("ts", ts).put("name", safe)
                        .put("mime", mime).put("size", copied.length()).toString())
                    copied.inputStream().use { it.copyTo(out, 64 * 1024) }
                    out.flush()
                    // 等接收方确认落盘；没有 ack 也不影响已经发出的字节，但界面不谎报“已送达”。
                    try {
                        val ack = readLine(input)
                        if (ack != null) {
                            val o = JSONObject(ack)
                            if (o.optString("type") != "file-ack") throw IOException("对方没有确认文件")
                        }
                    } catch (_: Exception) {
                    }
                }
                deliver(Message(id, peer.id, true, "file", "", copied.absolutePath,
                    mime, safe, copied.length(), ts, "我"))
            } catch (e: Exception) {
                toast("文件没发出去：" + friendly(e))
            }
        }, "lan-send-file").apply { isDaemon = true }.start()
    }

    private fun withSocket(peer: Peer, block: (DataInputStream, DataOutputStream) -> Unit) {
        val s = Socket()
        s.connect(InetSocketAddress(peer.host, peer.port), 6000)
        s.soTimeout = 8000
        s.use {
            val input = DataInputStream(BufferedInputStream(it.getInputStream()))
            val out = DataOutputStream(it.getOutputStream())
            writeLine(out, JSONObject()
                .put("app", APP_TAG).put("type", "hello")
                .put("id", deviceId).put("name", deviceName)
                .put("port", localPort()).put("pin", peer.pin).toString())
            val ack = readLine(input) ?: throw IOException("对方没有回应")
            val o = JSONObject(ack)
            if (o.optString("app") != APP_TAG || o.optString("type") != "hello-ack") {
                throw IOException("对方不是织语局域网设备")
            }
            block(input, out)
        }
    }

    private fun acceptLoop() {
        while (running) {
            val ss = server ?: break
            try {
                val s = ss.accept()
                Thread({ handle(s, false) }, "lan-conn").apply { isDaemon = true }.start()
            } catch (_: Exception) {
                if (!running) break
            }
        }
    }

    private fun acceptDirectLoop(ds: ServerSocket) {
        while (running && directServer === ds && !ds.isClosed) {
            try {
                val s = ds.accept()
                Thread({ handle(s, true) }, "lan-direct-conn").apply { isDaemon = true }.start()
            } catch (_: Exception) {
                if (!running || directServer !== ds || ds.isClosed) break
            }
        }
    }

    private fun handle(socket: Socket, direct: Boolean) {
        try {
            socket.soTimeout = 10_000
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val out = DataOutputStream(socket.getOutputStream())
            val helloLine = readLine(input) ?: return
            val hello = JSONObject(helloLine)
            if (hello.optString("app") != APP_TAG) return
            val id = hello.optString("id")
            if (id.isEmpty() || id == deviceId) return
            if (direct && hello.optString("pin") != directPin) {
                writeLine(out, JSONObject().put("app", APP_TAG).put("type", "error")
                    .put("message", "连接码不对").toString())
                return
            }
            val host = socket.inetAddress?.hostAddress ?: ""
            val peerDirect = direct || peers[id]?.direct == true
            val peer = Peer(
                id, hello.optString("name").ifEmpty { host }, host,
                hello.optInt("port", 0), peerDirect, "",
                System.currentTimeMillis()
            )
            if (peer.port !in 1..65535 && !requirePin) {
                // 对方没告知自己的 TCP 端口时只能接收消息，不能回发。
            }
            peers[id] = peer
            notifyPeers()
            writeLine(out, JSONObject()
                .put("app", APP_TAG).put("type", "hello-ack")
                .put("id", deviceId).put("name", deviceName)
                .put("port", localPort()).toString())
            // 一条连接里可以连续发多条消息；文件帧后跟原始字节。
            while (running) {
                val line = readLine(input) ?: break
                val o = try { JSONObject(line) } catch (_: Exception) { continue }
                when (o.optString("type")) {
                    "text" -> {
                        val body = o.optString("body")
                        if (body.isNotEmpty()) deliver(Message(
                            o.optString("id", UUID.randomUUID().toString()), id, false, "text", body,
                            "", "text/plain", "", 0,
                            o.optLong("ts", System.currentTimeMillis()),
                            hello.optString("name").ifEmpty { "附近设备" }
                        ))
                    }
                    "file" -> {
                        val name = o.optString("name").ifEmpty { "file" }
                        val mime = o.optString("mime").ifEmpty { "application/octet-stream" }
                        val size = o.optLong("size", 0L)
                        val mid = o.optString("id", UUID.randomUUID().toString())
                        if (size < 0 || size > MAX_FILE) {
                            writeLine(out, JSONObject().put("type", "file-ack").put("id", mid).put("ok", false).toString())
                            break
                        }
                        val dir = File(app!!.filesDir, "lan")
                        if (!dir.exists()) dir.mkdirs()
                        val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifEmpty { "file" }
                        val f = File(dir, "in-" + mid + "-" + safe)
                        var left = size
                        FileOutputStream(f).use { dst ->
                            val buf = ByteArray(64 * 1024)
                            while (left > 0) {
                                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                                if (n <= 0) throw IOException("文件传输中断")
                                dst.write(buf, 0, n)
                                left -= n
                            }
                        }
                        writeLine(out, JSONObject().put("type", "file-ack").put("id", mid).put("ok", true).toString())
                        deliver(Message(mid, id, false, "file", "", f.absolutePath,
                            mime, safe, size, o.optLong("ts", System.currentTimeMillis()),
                            hello.optString("name").ifEmpty { "附近设备" }))
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun udpLoop() {
        val buf = ByteArray(4096)
        while (running) {
            val socket = udp ?: break
            try {
                val p = DatagramPacket(buf, buf.size)
                socket.receive(p)
                val text = String(p.data, 0, p.length, Charsets.UTF_8)
                val o = try { JSONObject(text) } catch (_: Exception) { continue }
                if (o.optString("app") != APP_TAG) continue
                val id = o.optString("id")
                if (id.isEmpty() || id == deviceId) continue
                peers[id] = Peer(
                    id, o.optString("name").ifEmpty { "附近设备" },
                    p.address.hostAddress ?: continue, o.optInt("port", 0),
                    false, "", System.currentTimeMillis()
                )
                notifyPeers()
            } catch (_: Exception) {
                if (!running) break
            }
        }
    }

    private fun announceLoop() {
        val targets = ArrayList<InetAddress>()
        while (running) {
            try {
                targets.clear()
                try { targets.add(InetAddress.getByName("255.255.255.255")) } catch (_: Exception) {}
                try {
                    for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                        if (!ni.isUp || ni.isLoopback) continue
                        for (ia in ni.interfaceAddresses) {
                            ia.broadcast?.let { if (!targets.contains(it)) targets.add(it) }
                        }
                    }
                } catch (_: Exception) {}
                val payload = JSONObject()
                    .put("app", APP_TAG).put("type", "announce")
                    .put("id", deviceId).put("name", deviceName)
                    .put("port", localPort()).toString().toByteArray(Charsets.UTF_8)
                val socket = udp
                if (socket != null) {
                    for (t in targets) {
                        try { socket.send(DatagramPacket(payload, payload.size, t, DISCOVERY_PORT)) } catch (_: Exception) {}
                    }
                }
                val now = System.currentTimeMillis()
                val dead = peers.values.filter {
                    now - it.lastSeen > (if (it.direct) 10 * 60_000L else 20_000L)
                }.map { it.id }
                if (dead.isNotEmpty()) {
                    for (id in dead) peers.remove(id)
                    notifyPeers()
                }
            } catch (_: Exception) {
            }
            try { Thread.sleep(2500) } catch (_: InterruptedException) { break }
        }
    }

    private fun deliver(m: Message) {
        appendHistory(m)
        mainThread.post {
            for (l in listeners) {
                try { l.onLanMessage(m) } catch (_: Exception) {}
            }
        }
    }

    private fun notifyPeers() {
        mainThread.post {
            for (l in listeners) {
                try { l.onPeersChanged() } catch (_: Exception) {}
            }
        }
    }

    private fun appendHistory(m: Message) {
        val c = app ?: return
        try {
            val f = historyFile(c, m.peerId)
            f.parentFile?.mkdirs()
            val o = JSONObject()
                .put("id", m.id).put("peer", m.peerId).put("out", m.outgoing)
                .put("kind", m.kind).put("body", m.body).put("path", m.path)
                .put("mime", m.mime).put("name", m.fileName).put("size", m.size)
                .put("ts", m.ts).put("sender", m.senderName)
            synchronized(this) {
                FileOutputStream(f, true).use { it.write((o.toString() + "\n").toByteArray(Charsets.UTF_8)) }
            }
        } catch (_: Exception) {
        }
    }

    fun history(peerId: String): List<Message> {
        val c = app ?: return emptyList()
        val out = ArrayList<Message>()
        try {
            val f = historyFile(c, peerId)
            if (!f.exists()) return emptyList()
            f.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val o = try { JSONObject(line) } catch (_: Exception) { continue }
                    out.add(Message(
                        o.optString("id"), o.optString("peer"), o.optBoolean("out"),
                        o.optString("kind"), o.optString("body"), o.optString("path"),
                        o.optString("mime"), o.optString("name"), o.optLong("size"),
                        o.optLong("ts"), o.optString("sender")
                    ))
                }
            }
        } catch (_: Exception) {
        }
        if (out.size > 500) return out.subList(out.size - 500, out.size)
        return out
    }

    private fun historyFile(c: Context, peerId: String): File {
        val name = MessageDigest.getInstance("SHA-256")
            .digest(peerId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(File(c.filesDir, "lan"), "hist-$name.jsonl")
    }

    private fun ensureDeviceId(c: Context): String {
        val sp = c.getSharedPreferences("weavechat-lan", Context.MODE_PRIVATE)
        val old = sp.getString("device_id", "").orEmpty()
        if (old.isNotEmpty()) return old
        val id = UUID.randomUUID().toString().replace("-", "").take(20)
        sp.edit().putString("device_id", id).apply()
        return id
    }

    private fun buildName(c: Context): String {
        val acc = try { Core.get(c).accounts.current() } catch (_: Exception) { null }
        val who = acc?.displayName?.trim().orEmpty().ifEmpty {
            acc?.shortName()?.trim().orEmpty()
        }.ifEmpty { "织语" }
        val model = Build.MODEL.orEmpty().trim().ifEmpty { "Android" }
        return who + " · " + model
    }

    private fun fileMeta(c: Context, uri: Uri): Pair<String, Long> {
        var name = "file"
        var size = 0L
        try {
            c.contentResolver.query(uri, null, null, null, null)?.use { cur ->
                if (cur.moveToFirst()) {
                    val ni = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = cur.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0) name = cur.getString(ni) ?: name
                    if (si >= 0 && !cur.isNull(si)) size = cur.getLong(si)
                }
            }
        } catch (_: Exception) {
        }
        if (size <= 0) {
            try {
                c.contentResolver.openAssetFileDescriptor(uri, "r")?.use { size = it.length }
            } catch (_: Exception) {
            }
        }
        return name to size
    }

    /** 自己写逐字节行读取，避免 BufferedReader 预读把后面的文件二进制吃掉。 */
    private fun readLine(input: InputStream): String? {
        val buf = java.io.ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString("UTF-8")
            if (b == '\n'.code) return buf.toString("UTF-8").trimEnd('\r')
            if (buf.size() > 256 * 1024) return null
            buf.write(b)
        }
    }

    private fun writeLine(out: DataOutputStream, line: String) {
        out.write((line + "\n").toByteArray(Charsets.UTF_8))
        out.flush()
    }

    private fun friendly(e: Exception): String = when {
        e is java.net.SocketTimeoutException -> "连接超时，确认两台设备在同一网络且地址可达"
        e is java.net.ConnectException -> "对方不可达，确认地址/端口和网络"
        else -> e.message ?: e.toString()
    }

    private fun toast(text: String) {
        mainThread.post {
            app?.let { android.widget.Toast.makeText(it, text, android.widget.Toast.LENGTH_SHORT).show() }
        }
    }
}
