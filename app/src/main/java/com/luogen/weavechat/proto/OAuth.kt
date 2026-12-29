package com.luogen.weavechat.proto

import android.util.Base64
import com.luogen.weavechat.core.Account
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Matrix 的下一代登录（MSC2965 / MAS）：动态注册客户端 → 浏览器授权（PKCE）→
 * 本地回环收授权码 → 换 access token。第三方客户端也能完成，不再只能「打开网页看看」。
 */
object OAuth {
    const val CLIENT_URI = "https://github.com/luogen-vip/weavechat"
    const val REDIRECT = "http://127.0.0.1:"

    private val HTTP = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    class Meta {
        @JvmField var issuer: String = ""
        @JvmField var authorization: String = ""
        @JvmField var token: String = ""
        @JvmField var registration: String = ""
        @JvmField var account: String = ""
    }

    /** 读 homeserver 的 /_matrix/client/v1/auth_metadata；没有就返回 null。 */
    @JvmStatic
    fun discover(base: String): Meta? {
        return try {
            val body = get("$base/_matrix/client/v1/auth_metadata") ?: return null
            parse(JSONObject(body))
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 多路找认证元数据：先用登录页已经探测到的 homeserver / issuer，
     * 再退回自己解析域名。手机网络下 well-known 偶尔失败时也能接上。
     */
    /** 候选 homeserver，供 whoami 逐个试，防止拿到一个能出授权页却连不上 C-S API 的地址。 */
    @JvmStatic
    fun candidates(server: String, baseHint: String?): MutableList<String> {
        val c = LinkedHashSet<String>()
        if (!baseHint.isNullOrEmpty()) c.add(trim(baseHint))
        val d = MatrixBackend.discover(server)
        if (d.isNotEmpty()) c.add(trim(d))
        val host = Addr.host(server)
        if (host.isNotEmpty()) c.add("https://$host")
        return ArrayList(c)
    }

    /** 在候选地址里挑真正能应答 Matrix C-S API 的那一个（避免把营销站当 homeserver）。 */
    @JvmStatic
    fun homeserver(server: String, baseHint: String?): String {
        val cands = LinkedHashSet<String>()
        if (!baseHint.isNullOrEmpty()) cands.add(trim(baseHint))
        val d = MatrixBackend.discover(server)
        if (d.isNotEmpty()) cands.add(trim(d))
        val host = Addr.host(server)
        if (host.isNotEmpty()) cands.add("https://$host")
        for (c in cands) {
            val body = get("$c/_matrix/client/versions")
            if (body != null && body.contains("versions")) return c
        }
        return if (cands.isEmpty()) "" else cands.first()
    }

    @JvmStatic
    fun discoverAny(server: String, baseHint: String?, issuerHint: String?): Meta? {
        val bases = LinkedHashSet<String>()
        if (!baseHint.isNullOrEmpty()) bases.add(trim(baseHint))
        val byServer = MatrixBackend.discover(server)
        if (byServer.isNotEmpty()) bases.add(trim(byServer))
        val host = Addr.host(server)
        if (host.isNotEmpty()) bases.add("https://$host")
        for (b in bases) {
            val m = discover(b)
            if (m != null) return m
        }
        if (!issuerHint.isNullOrEmpty()) {
            val m = discoverIssuer(issuerHint)
            if (m != null) return m
        }
        // 最后再试一次 issuer 的 account 域名（MAS 常见 /account）
        if (!issuerHint.isNullOrEmpty()) {
            try {
                val u = java.net.URL(trim(issuerHint))
                val root = u.protocol + "://" + u.host + (if (u.port > 0) ":" + u.port else "")
                val m = discover(root)
                if (m != null) return m
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun trim(s: String): String {
        var v = s.trim()
        while (v.endsWith("/")) v = v.substring(0, v.length - 1)
        return v
    }

    /** 有的服务器只暴露 issuer 的 openid-configuration。 */
    @JvmStatic
    fun discoverIssuer(issuer: String): Meta? {
        return try {
            val b = if (issuer.endsWith("/")) issuer.substring(0, issuer.length - 1) else issuer
            val body = get("$b/.well-known/openid-configuration") ?: return null
            val m = parse(JSONObject(body)) ?: return null
            if (m.authorization.isEmpty() || m.token.isEmpty()) return null
            m
        } catch (_: Exception) {
            null
        }
    }

    private fun parse(o: JSONObject): Meta? {
        val m = Meta()
        m.issuer = o.optString("issuer")
        m.authorization = o.optString("authorization_endpoint")
        m.token = o.optString("token_endpoint")
        m.registration = o.optString("registration_endpoint")
        m.account = o.optString("account_management_uri")
        if (m.authorization.isEmpty() || m.token.isEmpty() || m.registration.isEmpty()) return null
        return m
    }

    @JvmStatic
    @Throws(Exception::class)
    fun register(m: Meta, redirectUri: String): String {
        val b = JSONObject()
        b.put("client_name", "织语 WeaveChat")
        b.put("client_uri", CLIENT_URI)
        b.put("redirect_uris", JSONArray().put(redirectUri))
        b.put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
        b.put("response_types", JSONArray().put("code"))
        b.put("token_endpoint_auth_method", "none")
        b.put("application_type", "native")
        val body = RequestBody.create(
            "application/json; charset=utf-8".toMediaType(),
            b.toString()
        )
        val req = Request.Builder().url(m.registration).post(body).build()
        HTTP.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw IOException("注册客户端失败：" + shortJson(text))
            val o = JSONObject(text)
            val id = o.optString("client_id")
            if (id.isEmpty()) throw IOException("服务器没给 client_id")
            return id
        }
    }

    @JvmStatic
    fun verifier(): String {
        val b = ByteArray(48)
        SecureRandom().nextBytes(b)
        return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    @JvmStatic
    fun challenge(verifier: String): String {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val d = md.digest(verifier.toByteArray(charset("US-ASCII")))
            Base64.encodeToString(d, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        } catch (e: Exception) {
            throw RuntimeException(e)
        }
    }

    @JvmStatic
    fun state(): String {
        val b = ByteArray(16)
        SecureRandom().nextBytes(b)
        return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    @JvmStatic
    fun deviceId(): String {
        val b = ByteArray(5)
        SecureRandom().nextBytes(b)
        val sb = StringBuilder("WVC")
        for (x in b) sb.append(String.format("%02X", x))
        return sb.toString()
    }

    @JvmStatic
    fun scope(deviceId: String): String =
        "openid urn:matrix:client:api:* urn:matrix:client:device:$deviceId"

    @JvmStatic
    fun authorizeUrl(
        m: Meta,
        clientId: String,
        redirectUri: String,
        scope: String,
        state: String,
        challenge: String
    ): String {
        return m.authorization +
            (if (m.authorization.contains("?")) "&" else "?") +
            "client_id=" + enc(clientId) +
            "&redirect_uri=" + enc(redirectUri) +
            "&response_type=code" +
            "&response_mode=query" +
            "&scope=" + enc(scope) +
            "&state=" + enc(state) +
            "&code_challenge=" + enc(challenge) +
            "&code_challenge_method=S256"
    }

    @JvmStatic
    @Throws(Exception::class)
    fun exchange(m: Meta, clientId: String, code: String, redirectUri: String, verifier: String): JSONObject {
        val body = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("client_id", clientId)
            .add("code_verifier", verifier)
            .build()
        val req = Request.Builder().url(m.token).post(body).build()
        HTTP.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw IOException("换取令牌失败：" + shortJson(text))
            return JSONObject(text)
        }
    }

    /** 用 access token 查 whoami，拿到真实 user_id / device_id，组装成账号。 */
    @JvmStatic
    @Throws(Exception::class)
    fun account(base: String, m: Meta, clientId: String, tok: JSONObject): Account {
        val access = tok.optString("access_token")
        if (access.isEmpty()) throw IOException("服务器没返回 access_token")
        var who = JSONObject()
        val req = Request.Builder()
            .url("$base/_matrix/client/v3/account/whoami")
            .header("Authorization", "Bearer $access").build()
        HTTP.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw IOException("令牌无效：" + shortJson(text))
            who = JSONObject(text)
        }
        val a = Account()
        a.protocol = Account.P_MATRIX
        a.server = base
        a.token = access
        a.userId = who.optString("user_id")
        a.deviceId = who.optString("device_id")
        if (a.deviceId.isEmpty()) a.deviceId = tok.optString("device_id")
        a.username = localpart(a.userId)
        a.displayName = a.username
        a.refreshToken = tok.optString("refresh_token")
        val ttl = tok.optLong("expires_in", 0)
        a.tokenExpiry = if (ttl > 0) System.currentTimeMillis() + ttl * 1000L else 0
        a.oauthClientId = clientId
        a.oauthTokenEndpoint = m.token
        a.id = "mx_" + System.currentTimeMillis()
        return a
    }

    /** 快过期就续一次；失败不抛，让上层拿到 401 再说话。 */
    @JvmStatic
    @Synchronized
    fun token(a: Account?): String {
        if (a == null) return ""
        val expiring = a.tokenExpiry > 0 && System.currentTimeMillis() > a.tokenExpiry - 60_000L
        if (!expiring || a.refreshToken.isEmpty() || a.oauthTokenEndpoint.isEmpty()) {
            return a.token
        }
        try {
            val body = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", a.refreshToken)
                .add("client_id", a.oauthClientId)
                .build()
            val req = Request.Builder().url(a.oauthTokenEndpoint).post(body).build()
            HTTP.newCall(req).execute().use { resp ->
                val text = resp.body?.string() ?: ""
                if (!resp.isSuccessful) return a.token
                val o = JSONObject(text)
                val t = o.optString("access_token")
                if (t.isEmpty()) return a.token
                a.token = t
                val r = o.optString("refresh_token")
                if (r.isNotEmpty()) a.refreshToken = r
                val ttl = o.optLong("expires_in", 0)
                a.tokenExpiry = if (ttl > 0) System.currentTimeMillis() + ttl * 1000L else 0
                return t
            }
        } catch (_: Exception) {
            return a.token
        }
    }

    private fun get(url: String): String? {
        return try {
            val req = Request.Builder().url(url).header("Accept", "application/json").build()
            HTTP.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) return null
                resp.body!!.string()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun enc(s: String): String {
        return try {
            URLEncoder.encode(s, "UTF-8")
        } catch (_: Exception) {
            s
        }
    }

    private fun localpart(userId: String?): String {
        if (userId == null) return ""
        val s = if (userId.startsWith("@")) userId.substring(1) else userId
        val c = s.indexOf(':')
        return if (c > 0) s.substring(0, c) else s
    }

    private fun shortJson(text: String?): String {
        if (text == null) return ""
        try {
            val o = JSONObject(text)
            var e = o.optString("error_description")
            if (e.isEmpty()) e = o.optString("error")
            if (e.isNotEmpty()) return e
        } catch (_: Exception) {
        }
        return if (text.length > 160) text.substring(0, 160) else text
    }
}
