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

    fun isMatrix(): Boolean = P_MATRIX == protocol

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
            o.put("token", CryptoBox.enc(token))
            o.put("deviceId", deviceId)
            o.put("password", CryptoBox.enc(password))
            o.put("extra", extra)
            o.put("refreshToken", CryptoBox.enc(refreshToken))
            o.put("tokenExpiry", tokenExpiry)
            o.put("oauthClientId", oauthClientId)
            o.put("oauthTokenEndpoint", oauthTokenEndpoint)
            o.put("cryptoPass", CryptoBox.enc(cryptoPass))
            o.put("autoConnect", autoConnect)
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
            a.token = CryptoBox.dec(o.optString("token"))
            a.deviceId = o.optString("deviceId")
            a.password = CryptoBox.dec(o.optString("password"))
            a.extra = o.optString("extra")
            a.refreshToken = CryptoBox.dec(o.optString("refreshToken"))
            a.tokenExpiry = o.optLong("tokenExpiry", 0L)
            a.oauthClientId = o.optString("oauthClientId")
            a.oauthTokenEndpoint = o.optString("oauthTokenEndpoint")
            a.cryptoPass = CryptoBox.dec(o.optString("cryptoPass"))
            a.autoConnect = o.optBoolean("autoConnect", true)
            return a
        }
    }
}
