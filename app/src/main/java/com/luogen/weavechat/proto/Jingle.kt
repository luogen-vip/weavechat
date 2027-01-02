package com.luogen.weavechat.proto

import org.jivesoftware.smack.packet.StandardExtensionElement
import org.json.JSONArray
import org.json.JSONObject

/**
 * XEP-0166 / 0167 / 0176 的最小 Jingle 适配：
 * 把 WebRTC 的 SDP 与 Jingle 的 content/description/transport 互转，
 * 让 Conversations 等标准 XMPP 客户端可以和织语一对一通话。
 *
 * 只处理 1:1 的 audio/video，不假装支持群组 Jingle / 会议 SFU。
 */
object Jingle {
    const val NS_JINGLE = "urn:xmpp:jingle:1"
    const val NS_RTP = "urn:xmpp:jingle:apps:rtp:1"
    const val NS_DTLS = "urn:xmpp:jingle:apps:dtls:0"
    const val NS_ICE = "urn:xmpp:jingle:transports:ice-udp:1"

    private data class Section(
        val name: String,
        val media: String,
        val payloads: MutableList<Payload> = ArrayList(),
        val candidates: MutableList<String> = ArrayList(),
        var ufrag: String = "",
        var pwd: String = "",
        var fingerprint: String = "",
        var setup: String = "actpass"
    )

    private data class Payload(
        val id: String,
        var name: String = "",
        var clock: Int = 0,
        var channels: Int = 0,
        val params: MutableList<Pair<String, String>> = ArrayList()
    )

    /** 从 SDP 生成 session-initiate / session-accept。 */
    fun fromSdp(action: String, sid: String, initiator: String?, sdp: String, video: Boolean): StandardExtensionElement? {
        val sections = parseSdp(sdp)
        if (sections.isEmpty()) return null
        val root = StandardExtensionElement.builder("jingle", NS_JINGLE)
            .addAttribute("action", action)
            .addAttribute("sid", sid)
        if (!initiator.isNullOrBlank()) root.addAttribute("initiator", initiator)
        for (sec in sections) {
            if (sec.media != "audio" && sec.media != "video") continue
            if (!video && sec.media == "video") continue
            val content = StandardExtensionElement.builder("content", NS_JINGLE)
                .addAttribute("creator", if (action == "session-initiate") "initiator" else "responder")
                .addAttribute("name", sec.name)
                .addAttribute("senders", "both")
            val desc = StandardExtensionElement.builder("description", NS_RTP)
                .addAttribute("media", sec.media)
            for (p in sec.payloads) {
                val b = StandardExtensionElement.builder("payload-type", NS_RTP)
                    .addAttribute("id", p.id)
                if (p.name.isNotEmpty()) b.addAttribute("name", p.name)
                if (p.clock > 0) b.addAttribute("clockrate", p.clock.toString())
                if (p.channels > 0) b.addAttribute("channels", p.channels.toString())
                for ((k, v) in p.params) {
                    b.addElement(
                        StandardExtensionElement.builder("parameter", NS_RTP)
                            .addAttribute("name", k).addAttribute("value", v).build()
                    )
                }
                desc.addElement(b.build())
            }
            if (sec.fingerprint.isNotEmpty()) {
                desc.addElement(
                    StandardExtensionElement.builder("fingerprint", NS_DTLS)
                        .addAttribute("hash", "sha-256")
                        .addAttribute("setup", sec.setup.ifEmpty { "actpass" })
                        .setText(sec.fingerprint)
                        .build()
                )
            }
            content.addElement(desc.build())
            val tr = StandardExtensionElement.builder("transport", NS_ICE)
                .addAttribute("ufrag", sec.ufrag)
                .addAttribute("pwd", sec.pwd)
            for (raw in sec.candidates) {
                candidateElement(raw)?.let { tr.addElement(it) }
            }
            content.addElement(tr.build())
            root.addElement(content.build())
        }
        return root.build()
    }

    /** Jingle session-initiate / accept 转成 WebRTC 能吃的 SDP。 */
    fun toSdp(jingle: StandardExtensionElement): String? {
        val contents = jingle.getElements("content", NS_JINGLE).ifEmpty { jingle.getElements("content") }
        if (contents.isEmpty()) return null
        val sections = ArrayList<Section>()
        for (content in contents) {
            val name = content.getAttributeValue("name").orEmpty().ifEmpty { "content" }
            val desc = content.getFirstElement("description", NS_RTP)
                ?: content.getFirstElement("description") ?: continue
            val media = desc.getAttributeValue("media").orEmpty().ifEmpty { "audio" }
            val sec = Section(name, media)
            for (p in desc.getElements("payload-type", NS_RTP).ifEmpty { desc.getElements("payload-type") }) {
                val pl = Payload(
                    p.getAttributeValue("id").orEmpty(),
                    p.getAttributeValue("name").orEmpty(),
                    p.getAttributeValue("clockrate")?.toIntOrNull() ?: 0,
                    p.getAttributeValue("channels")?.toIntOrNull() ?: 0
                )
                for (par in p.getElements("parameter", NS_RTP).ifEmpty { p.getElements("parameter") }) {
                    val k = par.getAttributeValue("name").orEmpty()
                    val v = par.getAttributeValue("value").orEmpty()
                    if (k.isNotEmpty()) pl.params.add(k to v)
                }
                if (pl.id.isNotEmpty()) sec.payloads.add(pl)
            }
            val fp = desc.getFirstElement("fingerprint", NS_DTLS) ?: desc.getFirstElement("fingerprint")
            if (fp != null) {
                sec.fingerprint = fp.text.orEmpty().trim()
                sec.setup = fp.getAttributeValue("setup").orEmpty().ifEmpty { "actpass" }
            }
            val tr = content.getFirstElement("transport", NS_ICE) ?: content.getFirstElement("transport")
            if (tr != null) {
                sec.ufrag = tr.getAttributeValue("ufrag").orEmpty()
                sec.pwd = tr.getAttributeValue("pwd").orEmpty()
                for (c in tr.getElements("candidate", NS_ICE).ifEmpty { tr.getElements("candidate") }) {
                    candidateLine(c)?.let { sec.candidates.add(it) }
                }
            }
            if (sec.payloads.isEmpty()) continue
            sections.add(sec)
        }
        if (sections.isEmpty()) return null
        val sb = StringBuilder()
        sb.append("v=0\r\no=- 0 0 IN IP4 0.0.0.0\r\ns=-\r\nt=0 0\r\n")
        if (sections.size > 1) {
            sb.append("a=group:BUNDLE ")
            for (s in sections) sb.append(s.name).append(' ')
            sb.append("\r\n")
        }
        for (sec in sections) {
            sb.append("m=").append(sec.media).append(" 9 RTP/SAVPF ")
            for (p in sec.payloads) sb.append(p.id).append(' ')
            sb.append("\r\nc=IN IP4 0.0.0.0\r\n")
            sb.append("a=mid:").append(sec.name).append("\r\n")
            sb.append("a=sendrecv\r\na=rtcp-mux\r\n")
            if (sec.ufrag.isNotEmpty()) sb.append("a=ice-ufrag:").append(sec.ufrag).append("\r\n")
            if (sec.pwd.isNotEmpty()) sb.append("a=ice-pwd:").append(sec.pwd).append("\r\n")
            sb.append("a=ice-options:trickle\r\n")
            if (sec.fingerprint.isNotEmpty()) {
                // RFC 8122 需要大写冒号分隔的指纹；Jingle 里通常已经带冒号。
                sb.append("a=fingerprint:sha-256 ").append(sec.fingerprint).append("\r\n")
            }
            sb.append("a=setup:").append(sec.setup.ifEmpty { "actpass" }).append("\r\n")
            for (p in sec.payloads) {
                if (p.name.isNotEmpty()) {
                    val clock = if (p.clock > 0) p.clock else 90000
                    sb.append("a=rtpmap:").append(p.id).append(' ').append(p.name).append('/').append(clock)
                    if (p.channels > 0) sb.append('/').append(p.channels)
                    sb.append("\r\n")
                }
                if (p.params.isNotEmpty()) {
                    sb.append("a=fmtp:").append(p.id).append(' ')
                    sb.append(p.params.joinToString(";") { it.first + "=" + it.second })
                    sb.append("\r\n")
                }
            }
            for (c in sec.candidates) sb.append("a=").append(c).append("\r\n")
            sb.append("a=end-of-candidates\r\n")
        }
        return sb.toString()
    }

    /** 从 Jingle 的 transport-info 里取候选，转成 WebRtcEngine.addRemoteIce 要的 JSON。 */
    fun candidates(jingle: StandardExtensionElement): JSONArray {
        val out = JSONArray()
        val contents = jingle.getElements("content", NS_JINGLE).ifEmpty { jingle.getElements("content") }
        var idx = 0
        for (content in contents) {
            val name = content.getAttributeValue("name").orEmpty().ifEmpty { "audio" }
            val tr = content.getFirstElement("transport", NS_ICE) ?: content.getFirstElement("transport") ?: continue
            for (c in tr.getElements("candidate", NS_ICE).ifEmpty { tr.getElements("candidate") }) {
                val raw = candidateLine(c) ?: continue
                out.put(
                    JSONObject()
                        .put("candidate", raw)
                        .put("sdpMid", name)
                        .put("sdpMLineIndex", idx)
                )
            }
            idx++
        }
        return out
    }

    fun transportInfo(sid: String, candidates: JSONArray): StandardExtensionElement? {
        if (candidates.length() == 0) return null
        val byName = LinkedHashMap<String, MutableList<String>>()
        for (i in 0 until candidates.length()) {
            val o = candidates.optJSONObject(i) ?: continue
            val raw = o.optString("candidate")
            if (raw.isEmpty()) continue
            val name = o.optString("sdpMid").ifEmpty { "audio" }
            byName.getOrPut(name) { ArrayList() }.add(raw)
        }
        if (byName.isEmpty()) return null
        val root = StandardExtensionElement.builder("jingle", NS_JINGLE)
            .addAttribute("action", "transport-info")
            .addAttribute("sid", sid)
        for ((name, list) in byName) {
            val tr = StandardExtensionElement.builder("transport", NS_ICE)
            for (raw in list) candidateElement(raw)?.let { tr.addElement(it) }
            root.addElement(
                StandardExtensionElement.builder("content", NS_JINGLE)
                    .addAttribute("creator", "initiator")
                    .addAttribute("name", name)
                    .addElement(tr.build())
                    .build()
            )
        }
        return root.build()
    }

    fun terminate(sid: String, reason: String): StandardExtensionElement {
        val root = StandardExtensionElement.builder("jingle", NS_JINGLE)
            .addAttribute("action", "session-terminate")
            .addAttribute("sid", sid)
        val r = StandardExtensionElement.builder("reason", NS_JINGLE)
        val tag = when (reason) {
            "busy" -> "busy"
            "declined", "decline" -> "decline"
            "timeout" -> "timeout"
            "cancel" -> "cancel"
            else -> "success"
        }
        r.addElement(StandardExtensionElement.builder(tag, NS_JINGLE).build())
        root.addElement(r.build())
        return root.build()
    }

    private fun parseSdp(sdp: String): List<Section> {
        val out = ArrayList<Section>()
        var cur: Section? = null
        var ufrag = ""
        var pwd = ""
        var fingerprint = ""
        var setup = "actpass"
        for (line0 in sdp.lines()) {
            val line = line0.trim()
            when {
                line.startsWith("a=ice-ufrag:") -> {
                    ufrag = line.substringAfter(':').trim()
                    cur?.ufrag = ufrag
                }
                line.startsWith("a=ice-pwd:") -> {
                    pwd = line.substringAfter(':').trim()
                    cur?.pwd = pwd
                }
                line.startsWith("a=fingerprint:") -> {
                    val v = line.substringAfter(':').trim()
                    fingerprint = v.substringAfter(' ').trim()
                    cur?.fingerprint = fingerprint
                }
                line.startsWith("a=setup:") -> {
                    setup = line.substringAfter(':').trim()
                    cur?.setup = setup
                }
                line.startsWith("m=") -> {
                    val parts = line.removePrefix("m=").split(' ')
                    val media = parts.firstOrNull().orEmpty()
                    val s = Section(media, media)
                    s.ufrag = ufrag
                    s.pwd = pwd
                    s.fingerprint = fingerprint
                    s.setup = setup
                    for (id in parts.drop(3)) {
                        if (id.isNotBlank()) s.payloads.add(Payload(id.trim()))
                    }
                    cur = s
                    out.add(s)
                }
                line.startsWith("a=mid:") -> cur?.let {
                    val n = line.substringAfter(':').trim()
                    if (n.isNotEmpty()) {
                        val replaced = Section(n, it.media, it.payloads, it.candidates, it.ufrag, it.pwd, it.fingerprint, it.setup)
                        out[out.size - 1] = replaced
                        cur = replaced
                    }
                }
                line.startsWith("a=rtpmap:") -> cur?.let {
                    val v = line.substringAfter(':')
                    val id = v.substringBefore(' ').trim()
                    val rest = v.substringAfter(' ', "").trim()
                    val bits = rest.split('/')
                    val p = it.payloads.firstOrNull { p -> p.id == id }
                    if (p != null) {
                        p.name = bits.getOrNull(0).orEmpty()
                        p.clock = bits.getOrNull(1)?.toIntOrNull() ?: 0
                        p.channels = bits.getOrNull(2)?.toIntOrNull() ?: 0
                    }
                }
                line.startsWith("a=fmtp:") -> cur?.let {
                    val v = line.substringAfter(':')
                    val id = v.substringBefore(' ').trim()
                    val rest = v.substringAfter(' ', "").trim()
                    val p = it.payloads.firstOrNull { p -> p.id == id }
                    if (p != null) {
                        for (part in rest.split(';')) {
                            val k = part.substringBefore('=', "").trim()
                            val vv = part.substringAfter('=', "").trim()
                            if (k.isNotEmpty()) p.params.add(k to vv)
                        }
                    }
                }
                line.startsWith("a=candidate:") -> cur?.candidates?.add(line.removePrefix("a="))
            }
        }
        return out
    }

    private fun candidateElement(raw: String): StandardExtensionElement? {
        val s = raw.removePrefix("a=").removePrefix("candidate:")
        val v = s.split(' ').filter { it.isNotBlank() }
        if (v.size < 8) return null
        // foundation component protocol priority ip port typ type [raddr rport]
        val b = StandardExtensionElement.builder("candidate", NS_ICE)
            .addAttribute("foundation", v[0])
            .addAttribute("component", v[1])
            .addAttribute("protocol", v[2].lowercase())
            .addAttribute("priority", v[3])
            .addAttribute("ip", v[4])
            .addAttribute("port", v[5])
            .addAttribute("type", v[7])
            .addAttribute("id", v[0] + "-" + v[1])
            .addAttribute("generation", "0")
        var i = 8
        while (i + 1 < v.size) {
            when (v[i]) {
                "raddr" -> b.addAttribute("rel-addr", v[i + 1])
                "rport" -> b.addAttribute("rel-port", v[i + 1])
                "generation" -> b.addAttribute("generation", v[i + 1])
                "network" -> b.addAttribute("network", v[i + 1])
            }
            i += 2
        }
        return b.build()
    }

    private fun candidateLine(c: StandardExtensionElement): String? {
        fun a(k: String) = c.getAttributeValue(k).orEmpty()
        val foundation = a("foundation").ifEmpty { a("id").substringBefore('-', "1") }
        val component = a("component").ifEmpty { "1" }
        val protocol = a("protocol").ifEmpty { "udp" }.uppercase()
        val priority = a("priority").ifEmpty { "1" }
        val ip = a("ip").ifEmpty { return null }
        val port = a("port").ifEmpty { return null }
        val type = a("type").ifEmpty { "host" }
        val sb = StringBuilder("candidate:")
        sb.append(foundation).append(' ').append(component).append(' ').append(protocol).append(' ')
            .append(priority).append(' ').append(ip).append(' ').append(port).append(" typ ").append(type)
        if (a("rel-addr").isNotEmpty()) sb.append(" raddr ").append(a("rel-addr"))
        if (a("rel-port").isNotEmpty()) sb.append(" rport ").append(a("rel-port"))
        if (a("generation").isNotEmpty()) sb.append(" generation ").append(a("generation"))
        return sb.toString()
    }
}
