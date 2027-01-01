package com.luogen.weavechat.util

/** 把协议层抛出来的英文异常翻译成一句人话，界面上不再出现 XmppStringprepException 这种字。 */
object Err {
    @JvmStatic
    fun friendly(raw: String?): String {
        if (raw == null || raw.trim().isEmpty()) return "操作没成功，稍后再试一次"
        var s = raw
        val low = s.lowercase()
        if (low.contains("xmppstringprep") || low.contains("stringprep") || low.contains("not a valid jid")) {
            return "这台服务器不接受用户名里的某些字符。XMPP 协议允许中文，但每台服务器可以更严格；换英文用户名，或去这台服务器的网页注册"
        }
        if (low.contains("host-unknown") || low.contains("host_unknown") || low.contains("no such host") ||
            low.contains("unknownhost") || low.contains("unable to resolve")
        ) {
            return "找不到这台服务器，检查一下域名有没有写错"
        }
        if (low.contains("not-authorized") || low.contains("unauthorized") || low.contains("401") ||
            low.contains("invalid password") || low.contains("invalid username or password")
        ) {
            return "账号或密码不对"
        }
        if (low.contains("service-unavailable") || low.contains("feature-not-implemented") ||
            low.contains("not-allowed") || low.contains("403") || low.contains("forbidden")
        ) {
            return "服务器不允许这个操作（多数是关掉了客户端注册），可以改用网页注册"
        }
        if (low.contains("timeout") || low.contains("timed out") || low.contains("connect") ||
            low.contains("failed to connect") || low.contains("unreachable")
        ) {
            return "连不上服务器，检查网络或换一个网络再试"
        }
        if (low.contains("ssl") || low.contains("certificate") || low.contains("handshake")) {
            return "安全连接握手失败，这台服务器的证书可能有问题"
        }
        if (low.contains("conflict") || low.contains("already")) {
            return "这个名字已经被占用了，换一个"
        }
        if (low.contains("no known servers") || low.contains("m_unknown") && low.contains("server")) {
            return "服务器解析不到这个房间所在的服务器。房间可能已被删除、服务器不可达，或邀请里的房间地址不完整；不是本机网络问题"
        }
        if (low.contains("remote server not found")) {
            return "对方服务器没有响应，可能这个 ID 不存在"
        }
        // 已经是中文的错误就直接用
        for (ch in s) {
            if (ch.code > 0x4E00) return s
        }
        if (s.length > 90) s = s.substring(0, 90) + "…"
        return "没成功：$s"
    }
}
