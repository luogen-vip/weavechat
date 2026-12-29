package com.luogen.weavechat.proto

import com.luogen.weavechat.core.Account
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 服务器能力探测：先弄清这台服务器到底怎么登录、怎么注册，再决定是直接连还是跳网页。
 * 只做有依据的判断——探测到的地址才算「确认」，猜的一律标记成未确认。
 */
object AuthDiscovery {

    private val HTTP = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // ---------------- Matrix ----------------

    @JvmStatic
    fun matrix(serverInput: String?): AuthInfo {
        val a = AuthInfo()
        a.protocol = Account.P_MATRIX
        a.server = serverInput?.trim() ?: ""
        val host = Addr.host(a.server)
        if (host.isEmpty()) {
            a.error = "服务器地址是空的"
            return a
        }
        a.baseUrl = MatrixBackend.discover(a.server)

        var wk = getJson("https://$host/.well-known/matrix/client")
        if (wk == null && !host.startsWith("www.")) {
            wk = getJson("https://www.$host/.well-known/matrix/client")
        }
        if (wk != null) {
            val hs = wk.optJSONObject("m.homeserver")
            if (hs != null && hs.optString("base_url").isNotEmpty()) {
                var b = hs.optString("base_url")
                while (b.endsWith("/")) b = b.substring(0, b.length - 1)
                a.baseUrl = b
            }
            var auth = wk.optJSONObject("m.authentication")
            if (auth == null) auth = wk.optJSONObject("org.matrix.msc2965.authentication")
            if (auth != null) a.issuer = auth.optString("issuer", "")
        }

        val ver = getJson(a.baseUrl + "/_matrix/client/versions")
        a.isServer = ver != null && ver.has("versions")

        val login = getJson(a.baseUrl + "/_matrix/client/v3/login")
        val flows = flowTypes(login)
        a.password = flows.contains("m.login.password")
        a.sso = flows.contains("m.login.sso") || flows.contains("m.login.sso_oauth")

        val reg = get(a.baseUrl + "/_matrix/client/v3/register?kind=user")
        if (reg != null) {
            try {
                val text = reg.body?.string() ?: ""
                val o = if (text.isEmpty()) null else JSONObject(text)
                val regFlows = flowTypes(o)
                val forbidden = reg.code == 403
                a.registerClient = !forbidden && regFlows.contains("m.login.dummy")
                a.registerToken = !forbidden && regFlows.contains("m.login.registration_token")
                a.registerNeedsWeb = forbidden || (!a.registerClient && !a.registerToken)
            } catch (_: Exception) {
            } finally {
                reg.close()
            }
        }

        // 网页地址：优先用服务器自己声明的认证页（MAS 的 issuer / 它自己的 Element）
        // 绝不再往任意域名后面硬拼 #/register —— 那会跳到营销页
        if (a.issuer.isNotEmpty()) {
            val p = probePage(a.issuer)
            if (p != null) {
                a.webVerified = true
                if (looksLikeWebClient(p.html)) {
                    val root = trimSlash(p.url)
                    a.loginUrl = "$root/#/login"
                    a.registerUrl = "$root/#/register"
                } else {
                    a.loginUrl = p.url
                    val regPage = probePage(trimSlash(p.url) + "/register")
                    a.registerUrl = regPage?.url ?: p.url
                }
                a.sso = true
            }
            // MAS 的账号注册在 /account/register，比 Element 的 #/register 更准
            val mas = probePage(trimSlash(a.issuer) + "/account/register")
            if (mas != null) {
                a.registerUrl = trimSlash(a.issuer) + "/account/register"
                a.webVerified = true
            }
        }
        if (a.loginUrl.isEmpty()) {
            val base = probePage(trimSlash(a.baseUrl) + "/")
            if (base != null && looksLikeWebClient(base.html)) {
                val root = trimSlash(base.url)
                a.loginUrl = "$root/#/login"
                a.registerUrl = "$root/#/register"
                a.webVerified = true
            }
        }

        if (a.registerUrl.isEmpty() && a.registerNeedsWeb && a.baseUrl.isNotEmpty()) {
            val root = probePage(trimSlash(a.baseUrl) + "/")
            if (root != null) a.registerUrl = root.url
        }

        a.note = describe(a)
        return a
    }

    /** 这个域名到底是不是 Matrix 服务器（用来纠正「用 XMPP 账号连 Matrix 服务器」） */
    @JvmStatic
    fun looksMatrix(host: String?): Boolean {
        if (host.isNullOrEmpty()) return false
        val ver = getJson("https://$host/_matrix/client/versions")
        return ver != null && ver.has("versions")
    }

    // ---------------- XMPP ----------------

    /** 一些服务器确实有公开的网页注册页，写死在这里比乱猜靠谱。 */
    private val XMPP_WEB = linkedMapOf(
        "jabber.org" to "https://register.jabber.org/",
        "xmpp.jp" to "https://www.xmpp.jp/register",
        "jabber.fr" to "https://jabber.fr/inscription",
        "jabber.de" to "https://www.jabber.de/registrieren"
    )

    @JvmStatic
    fun xmpp(serverInput: String?): AuthInfo {
        val a = AuthInfo()
        a.protocol = Account.P_XMPP
        a.server = serverInput?.trim() ?: ""
        val host = Addr.host(a.server)
        a.baseUrl = "xmpp://$host"
        if (host.isEmpty()) {
            a.error = "服务器地址是空的"
            return a
        }

        val known = XMPP_WEB[host.lowercase()]
        if (known != null) {
            val ok = probeHtml(known)
            if (ok != null) {
                a.registerUrl = ok
                a.loginUrl = ok
                a.webVerified = true
            }
        }

        if (a.registerUrl.isEmpty()) {
            val candidates = arrayOf(
                "https://$host/register",
                "https://$host/signup",
                "https://$host/accounts/register",
                "https://$host:5281/register"
            )
            for (u in candidates) {
                val ok = probeHtml(u)
                if (ok != null) {
                    a.registerUrl = ok
                    a.loginUrl = ok
                    a.webVerified = true
                    break
                }
            }
        }

        if (a.registerUrl.isEmpty()) {
            val root = probeHtml("https://$host/")
            if (root != null) {
                a.registerUrl = root
                a.loginUrl = root
            }
        }

        // XMPP 正常都允许客户端登录，注册要看服务器；具体能不能注册由 XEP-0077 在真正注册时判断
        a.password = true
        a.registerClient = true
        a.note = describe(a)
        return a
    }

    // ---------------- 公共 ----------------

    private fun describe(a: AuthInfo): String {
        val sb = StringBuilder()
        if (Account.P_MATRIX == a.protocol) {
            sb.append(if (a.password) "支持客户端密码登录" else "不接受密码登录")
            if (a.sso) sb.append(if (a.password) "，也支持浏览器授权" else "，用浏览器授权登录（会自动回到织语）")
            sb.append("；")
            if (a.registerClient) sb.append("可在客户端直接注册")
            else if (a.registerToken) sb.append("注册需要邀请令牌")
            else sb.append("注册要在服务器网页完成")
            if (a.registerUrl.isNotEmpty()) {
                sb.append("（").append(if (a.webVerified) "" else "地址未确认：").append(a.registerUrl).append("）")
            }
        } else {
            sb.append("XMPP：客户端可登录；注册能否在客户端完成取决于服务器")
            if (a.webVerified) sb.append("；它的网页注册页已找到")
            else if (a.registerUrl.isNotEmpty()) sb.append("；只找到服务器主页，注册入口可能要自己找")
        }
        return sb.toString()
    }

    private fun flowTypes(o: JSONObject?): MutableList<String> {
        val out = ArrayList<String>()
        if (o == null) return out
        val flows = o.optJSONArray("flows") ?: return out
        for (i in 0 until flows.length()) {
            val f = flows.optJSONObject(i)
            if (f != null) out.add(f.optString("type"))
        }
        return out
    }

    private fun looksLikeWebClient(html: String): Boolean {
        val low = html.lowercase()
        val matrix = low.contains("matrix") || low.contains("element")
        val app = low.contains("id=\"root\"") || low.contains("id='root'") ||
            low.contains("id=\"matrixchat\"") || low.contains("id='matrixchat'") ||
            low.contains("matrix-react-sdk")
        return matrix && app
    }

    private fun trimSlash(s: String): String {
        var v = s
        while (v.endsWith("/")) v = v.substring(0, v.length - 1)
        return v
    }

    private fun getJson(url: String): JSONObject? {
        val r = get(url) ?: return null
        try {
            if (!r.isSuccessful || r.body == null) return null
            return JSONObject(r.body!!.string())
        } catch (_: Exception) {
            return null
        } finally {
            r.close()
        }
    }

    class Page(val url: String, val html: String)

    /** 探测一个网页：必须是 200 且真是 HTML，带回跳转后的最终地址与内容 */
    private fun probePage(url: String?): Page? {
        if (url == null || !url.startsWith("http")) return null
        val r = get(url) ?: return null
        try {
            if (!r.isSuccessful) return null
            val ct = r.header("Content-Type", "") ?: return null
            if (!ct.lowercase().contains("text/html")) return null
            val body = r.body?.string() ?: ""
            return Page(r.request.url.toString(), body)
        } catch (_: Exception) {
            return null
        } finally {
            r.close()
        }
    }

    private fun probeHtml(url: String): String? = probePage(url)?.url

    private fun get(url: String): Response? {
        return try {
            HTTP.newCall(Request.Builder().url(url).get().build()).execute()
        } catch (_: Exception) {
            null
        }
    }
}
