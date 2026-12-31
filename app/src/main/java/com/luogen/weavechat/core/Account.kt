package com.luogen.weavechat.core

import org.json.JSONException
import org.json.JSONObject

/** 一个登录态账号，Matrix 或 XMPP。 */
class Account {
    @JvmField var id: String = ""
    @JvmField var protocol: String = P_MATRIX

    /** Matrix: homeserver base url(https://host)；XMPP: domain 或 host:port */
    @JvmField var server: String = ""
    @JvmField var userId: String = ""
    @JvmField var username: String = ""
    @JvmField var displayName: String = ""
    @JvmField var avatarUrl: String = ""
    @JvmField var token: String = ""
    @JvmField var deviceId: String = ""

    /** 仅 XMPP 需要，落盘时用 Keystore 加密 */
    @JvmField var password: String = ""
    @JvmField var extra: String = ""

    /** 浏览器授权（MAS/OAuth）拿到的续期凭证与过期时间 */
    @JvmField var refreshToken: String = ""
    @JvmField var tokenExpiry: Long = 0L
    @JvmField var oauthClientId: String = ""
    @JvmField var oauthTokenEndpoint: String = ""

    /** 本地加密库的随机口令，用 Keystore 加密后落盘；只在本机使用 */
    @JvmField var cryptoPass: String = ""
    @JvmField var autoConnect: Boolean = true

    /** 上次切换到这个账号的时间；账号列表用它把上一次用的排第二。 */
    @JvmField var lastUsed: Long = 0L

    // 已经加密过的密文和它对应的明文；明文没变就复用密文，不必每次保存都再进一遍系统密钥库。
    private val cipherCache = HashMap<String, String>()
    private val plainCache = HashMap<String, String>()
    /** 系统密钥库临时故障导致解密失败的原文：保存时原样写回，绝不能用空字符串覆盖。 */
    private val unreadable = HashMap<String, String>()

    private fun enc(field: String, plain: String): String {
        if (plain.isEmpty() && unreadable[field] != null) return unreadable[field]!!
        val c = cipherCache[field]
        if (c != null && plainCache[field] == plain) return c
        unreadable.remove(field)
        val made = CryptoBox.enc(plain)
        if (made.startsWith("enc1:")) {
            cipherCache[field] = made
            plainCache[field] = plain
        }
        return made
    }

    private fun dec(field: String, stored: String): String {
        val p = CryptoBox.dec(stored)
        if (stored.startsWith("enc1:")) {
            if (p.isNotEmpty()) {
                cipherCache[field] = stored
                plainCache[field] = p
                unreadable.remove(field)
            } else {
                unreadable[field] = stored
            }
        }
        return p
    }

    fun isMatrix(): Boolean = P_MATRIX == protocol

    fun isXmpp(): Boolean = P_XMPP == protocol

    fun shortName(): String {
        if (displayName.isNotEmpty()) return displayName
        val u = userId
        val at = u.indexOf('@')
        if (at == 0) {
            val colon = u.indexOf(':')
            return if (colon > 1) u.substring(1, colon) else u.substring(1)
        }
        val at2 = u.indexOf('@')
        return if (at2 > 0) u.substring(0, at2) else u
    }

    fun host(): String {
        val s = server
        if (isMatrix()) {
            val h = s.replaceFirst(Regex("^https?://"), "")
            val slash = h.indexOf('/')
            return if (slash > 0) h.substring(0, slash) else h
        }
        var h = s
        val slash = h.indexOf('/')
        if (slash > 0) h = h.substring(0, slash)
        return h
    }

    fun toJson(): JSONObject {
        val o = JSONObject()
        try {
            o.put("id", id)
            o.put("protocol", protocol)
            o.put("server", server)
            o.put("userId", userId)
            o.put("username", username)
            o.put("displayName", displayName)
            o.put("avatarUrl", avatarUrl)
            o.put("token", enc("token", token))
            o.put("deviceId", deviceId)
            o.put("password", enc("password", password))
            o.put("extra", extra)
            o.put("refreshToken", enc("refreshToken", refreshToken))
            o.put("tokenExpiry", tokenExpiry)
            o.put("oauthClientId", oauthClientId)
            o.put("oauthTokenEndpoint", oauthTokenEndpoint)
            o.put("cryptoPass", enc("cryptoPass", cryptoPass))
            o.put("autoConnect", autoConnect)
            o.put("lastUsed", lastUsed)
        } catch (_: JSONException) {
        }
        return o
    }

    companion object {
        const val P_MATRIX = "matrix"
        const val P_XMPP = "xmpp"

        @JvmStatic
        fun fromJson(o: JSONObject): Account {
            val a = Account()
            a.id = o.optString("id")
            a.protocol = o.optString("protocol", P_MATRIX)
            a.server = o.optString("server")
            a.userId = o.optString("userId")
            a.username = o.optString("username")
            a.displayName = o.optString("displayName")
            a.avatarUrl = o.optString("avatarUrl")
            a.token = a.dec("token", o.optString("token"))
            a.deviceId = o.optString("deviceId")
            a.password = a.dec("password", o.optString("password"))
            a.extra = o.optString("extra")
            a.refreshToken = a.dec("refreshToken", o.optString("refreshToken"))
            a.tokenExpiry = o.optLong("tokenExpiry", 0L)
            a.oauthClientId = o.optString("oauthClientId")
            a.oauthTokenEndpoint = o.optString("oauthTokenEndpoint")
            a.cryptoPass = a.dec("cryptoPass", o.optString("cryptoPass"))
            a.autoConnect = o.optBoolean("autoConnect", true)
            a.lastUsed = o.optLong("lastUsed", 0L)
            return a
        }
    }
}
