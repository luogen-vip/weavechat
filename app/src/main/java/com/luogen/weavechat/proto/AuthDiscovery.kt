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
            if (auth != null) {
                a.issuer = auth.optString("issuer", "")
                // MSC2965 / 新版 MAS 会直接给出账号管理页；这是最准的来源，
                // 比在 issuer 后面猜 /account 可靠。
                a.accountUrl = auth.optString("account", "")
            }
        }

        // MSC2965 / MAS 公开的认证元数据：这是最权威的“账号管理 / 登录 issuer”来源，
        // 自建 MAS 服务器也能直接读到，不依赖我们预先写死域名。
        val meta = authMetadata(a.baseUrl)
        if (meta != null) {
            val issuer = meta.optString("issuer", "")
            if (issuer.isNotEmpty()) a.issuer = issuer
            val account = meta.optString("account_management_uri", "")
            if (account.isNotEmpty()) a.accountUrl = account
            a.sso = true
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
            val issuer = trimSlash(a.issuer)
            val p = probePage(issuer)
            if (p != null) {
                a.webVerified = true
                // 有 MAS issuer 就说明支持浏览器授权，即使 /login 的 flows 没列出来。
                a.sso = true
                if (looksLikeWebClient(p.html)) {
                    val root = trimSlash(p.url)
                    a.loginUrl = "$root/#/login"
                    a.registerUrl = "$root/#/register"
                    // Element 的设置页就是账号管理；重置密码是 #/forgot_password。
                    if (a.accountUrl.isEmpty()) a.accountUrl = "$root/#/settings"
                    a.resetUrl = "$root/#/forgot_password"
                } else {
                    // MAS / 自定义登录页：issuer 根页是登录入口，不是账号管理页。
                    // 账号管理必须再探 /account、/account/account、/settings，不能把根页当管理页。
                    a.loginUrl = p.url
                    if (a.accountUrl.isEmpty()) {
                        a.accountUrl = firstValid(
                            "account",
                            issuer + "/account",
                            issuer + "/account/account",
                            issuer + "/settings",
                            issuer + "/profile"
                        ) ?: ""
                    }
                    val regPage = probePage(issuer + "/register")
                    if (regPage != null) a.registerUrl = regPage.url
                    a.resetUrl = firstPage(
                        issuer + "/recover",
                        issuer + "/reset",
                        issuer + "/forgot_password",
                        issuer + "/account/recover"
                    ) ?: ""
                }
            }
            // MAS 的账号注册在 /account/register，比 Element 的 #/register 更准
            val mas = probePage(issuer + "/account/register")
            if (mas != null) {
                a.registerUrl = mas.url
                a.webVerified = true
            }
            if (a.accountUrl.isEmpty()) {
                a.accountUrl = firstPage(issuer + "/account", issuer + "/account/account") ?: ""
            }
            // 有些 MAS 的 /recover 就是重置密码；没有就再试常见的重置路径。
            if (a.resetUrl.isEmpty()) {
                a.resetUrl = firstPage(issuer + "/recover", issuer + "/reset") ?: ""
            }
        }
        // auth_metadata 的 issuer 是权威的 MAS 地址：登录 / 注册 / 重置按 MAS 的真实页面取，
        // 账号管理直接用 account_management_uri，不被 Element 的 #/settings 覆盖。
        if (meta != null && a.issuer.isNotEmpty()) {
            val issuer = trimSlash(a.issuer)
            // issuer 本身就是 Element Web（chat.mozilla.org 这类）时，它的前端路由是
            // #/login、#/register、#/forgot_password；不能再探测 /login，SPA 会把未知路径
            // 也回成 200，结果把真正的 #/ 路由覆盖成 404 页面。
            val issuerIsWebClient = a.loginUrl.contains("#/")
            if (!issuerIsWebClient) {
                val ml = probePage(issuer + "/login")
                if (ml != null) a.loginUrl = ml.url
                val mr = firstPage(issuer + "/register", issuer + "/account/register")
                if (mr != null) a.registerUrl = mr
                val md = firstPage(issuer + "/recover", issuer + "/reset", issuer + "/forgot_password")
                if (md != null) a.resetUrl = md
            }
            if (a.accountUrl.isNotEmpty() || a.loginUrl.isNotEmpty()) a.webVerified = true
        }
        // Element Web + 同域 MAS（如 chat.mozilla.org）：账号管理在 /account/account/，
        // 重置密码不是 Element 的 #/forgot_password，而是 MAS 的 /account/recover。
        // 地址从 auth_metadata 的 account_management_uri 推导，避免把用户送进 Element 的旧路由。
        if (a.loginUrl.contains("#/") && a.accountUrl.isNotEmpty()) {
            val issuer = trimSlash(a.issuer)
            val acc = trimSlash(a.accountUrl)
            val candidate = when {
                acc.endsWith("/account/account") -> "$issuer/account/recover"
                acc.endsWith("/account") -> "$issuer/recover"
                else -> ""
            }
            if (candidate.isNotEmpty()) {
                val p = probePage(candidate)
                if (p != null) a.resetUrl = p.url
            }
        }
        if (a.loginUrl.isEmpty()) {
            val base = probePage(trimSlash(a.baseUrl) + "/")
            if (base != null && looksLikeWebClient(base.html)) {
                val root = trimSlash(base.url)
                a.loginUrl = "$root/#/login"
                a.registerUrl = "$root/#/register"
                if (a.accountUrl.isEmpty()) a.accountUrl = "$root/#/settings"
                a.resetUrl = "$root/#/forgot_password"
                a.webVerified = true
            }
        }

        // 自建服务器可能把 Element 放在 /element、/chat 之类的子路径：只在
        // 主页确实探测到 Element 时才拼 #/；否则留空，让界面提示去服务器主页，
        // 不给一个看起来像账号页的 404。
        if (a.loginUrl.isEmpty() && a.baseUrl.isNotEmpty()) {
            val rootUrl = trimSlash(a.baseUrl)
            val sub = firstPage(rootUrl + "/element/", rootUrl + "/chat/", rootUrl + "/app/")
            if (sub != null) {
                val root = trimSlash(sub)
                a.loginUrl = "$root/#/login"
                a.registerUrl = "$root/#/register"
                if (a.accountUrl.isEmpty()) a.accountUrl = "$root/#/settings"
                a.resetUrl = "$root/#/forgot_password"
                a.webVerified = true
            }
        }

        // 已核对过的服务器：网络探测失败或被墙时仍然给出正确地址，而不是退到营销页。
        val known = ServerLinks.knownMatrix(host)
        if (known != null) {
            // 动态探测到的 auth_metadata 地址优先；静态表只补探测失败的缺口。
            if (a.loginUrl.isEmpty() && known.login.isNotEmpty()) a.loginUrl = known.login
            if (a.registerUrl.isEmpty() && known.register.isNotEmpty()) a.registerUrl = known.register
            if (a.accountUrl.isEmpty() && known.manage.isNotEmpty()) a.accountUrl = known.manage
            if (a.resetUrl.isEmpty() && known.reset.isNotEmpty()) a.resetUrl = known.reset
            if (a.note.isEmpty() && known.note.isNotEmpty()) a.note = known.note
            a.webVerified = !known.isEmpty()
        }

        if (a.registerUrl.isEmpty() && a.registerNeedsWeb) {
            // 服务器要求网页注册，但没探到真正的注册页：宁可留空并说明，
            // 也不能把服务器营销首页冒充成注册页。
            if (a.note.isEmpty()) {
                a.note = "这台服务器要求在网页注册，但没有探测到独立注册页；请打开服务器主页按说明操作。"
            }
        }

        if (a.note.isEmpty()) a.note = describe(a)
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
        "xmpp.jp" to "https://www.xmpp.jp/signup?lang=zh-cn",
        "jabber.fr" to "https://jabber.fr/inscription/",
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

        // 已核对过的服务器：注册、账号管理、重置地址一起给出，不再只给注册页。
        val known = ServerLinks.knownXmpp(host)
        if (known != null) {
            a.loginUrl = known.login
            a.registerUrl = known.register
            a.accountUrl = known.manage
            a.resetUrl = known.reset
            a.note = known.note
            a.webVerified = !known.isEmpty()
            // 已核对过的服务器以事实表为准：没有的入口就是没有，不再去探测营销页。
            return a
        }

        if (a.loginUrl.isEmpty()) {
            a.loginUrl = firstValid(
                "login",
                "https://$host/login",
                "https://$host/signin",
                "https://$host/sign-in",
                "https://$host/web/login"
            ) ?: ""
        }

        if (a.registerUrl.isEmpty()) {
            val fixed = XMPP_WEB[host.lowercase()]
            val probe = fixed?.let { probePage(it) }
            if (probe != null) {
                a.registerUrl = probe.url
                a.webVerified = true
            }
        }

        if (a.registerUrl.isEmpty()) {
            a.registerUrl = firstValid(
                "register",
                "https://$host/register",
                "https://$host/signup",
                "https://$host/inscription",
                "https://$host/accounts/register",
                "https://$host:5281/register"
            ) ?: ""
        }
        if (a.registerUrl.isNotEmpty()) a.webVerified = true

        if (a.accountUrl.isEmpty()) {
            a.accountUrl = firstValid(
                "account",
                "https://$host/settings",
                "https://$host/account",
                "https://$host/accounts",
                "https://$host/manage",
                "https://$host/profile"
            ) ?: ""
        }
        if (a.resetUrl.isEmpty()) {
            a.resetUrl = firstValid(
                "reset",
                "https://$host/forgot_password",
                "https://$host/password-recovery",
                "https://$host/recover",
                "https://$host/reset"
            ) ?: ""
        }

        // 不再把服务器主页同时当成登录、注册、管理、重置四个入口；
        // 没有独立页面就留空，由界面提示去服务器主页按说明操作。

        // XMPP 正常都允许客户端登录，注册要看服务器；具体能不能注册由 XEP-0077 在真正注册时判断
        a.password = true
        a.registerClient = true
        if (a.note.isEmpty()) a.note = describe(a)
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

    /** 依次探测多个候选地址，返回第一个真实 HTML 页的最终地址。 */
    private fun firstPage(vararg urls: String): String? {
        for (u in urls) {
            val p = probePage(u) ?: continue
            return p.url
        }
        return null
    }

    /** 只接受标题/路径确实像这个功能的页面，避免把服务器营销首页当登录页。 */
    private fun firstValid(kind: String, vararg urls: String): String? {
        for (u in urls) {
            val p = probePage(u) ?: continue
            if (looksAuthPage(p, kind)) return p.url
        }
        return null
    }

    private fun looksAuthPage(p: Page, kind: String): Boolean {
        val title = Regex("<title[^>]*>(.*?)</title>", RegexOption.IGNORE_CASE)
            .find(p.html)?.groupValues?.getOrNull(1).orEmpty()
            .replace(Regex("<[^>]+>"), " ").trim().lowercase()
        val url = p.url.lowercase()
        val text = (title + " " + url).replace(Regex("[-_/]+"), " ")
        return when (kind) {
            "login" -> listOf("log in", "sign in", "login", "登录", "登入").any { text.contains(it) }
            "register" -> listOf("register", "sign up", "signup", "create an account", "注册", "inscription").any { text.contains(it) }
            "account" -> listOf("settings", "account", "profile", "manage", "设置", "账号", "帐户").any { text.contains(it) }
            "reset" -> listOf("reset", "recover", "forgot", "password", "找回密码", "重置").any { text.contains(it) }
            else -> false
        }
    }

    /** MSC2965 / MAS 的公开认证元数据；v1 是正式端点，unstable 兼容旧服务器。 */
    private fun authMetadata(base: String): JSONObject? {
        if (base.isEmpty()) return null
        val b = trimSlash(base)
        return getJson(b + "/_matrix/client/v1/auth_metadata")
            ?: getJson(b + "/_matrix/client/unstable/org.matrix.msc2965/auth_metadata")
    }

    private fun get(url: String): Response? {
        return try {
            HTTP.newCall(Request.Builder().url(url).get().build()).execute()
        } catch (_: Exception) {
            null
        }
    }
}
