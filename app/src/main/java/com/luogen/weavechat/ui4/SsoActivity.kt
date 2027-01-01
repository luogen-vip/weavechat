package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.proto.OAuth
import com.luogen.weavechat.service.LinkService
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * 浏览器授权：本地起一个回环端口收 code，浏览器里完成 MAS 登录/同意后自动回来换令牌。
 * 这就是 FluffyChat 那种「点一下就跳到服务器自己的登录页」的做法。
 */
class SsoActivity : Activity() {

    private lateinit var status: TextView
    private var server = ""
    private var base = ""
    private var issuerHint = ""
    private var lastUrl = ""
    @Volatile private var done = false
    @Volatile private var serverSocket: ServerSocket? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        server = intent.getStringExtra("server") ?: ""
        val baseHint = intent.getStringExtra("base")
        issuerHint = intent.getStringExtra("issuer") ?: ""
        base = OAuth.homeserver(server, baseHint)
        setContentView(build())
        start()
    }

    private fun build(): ViewGroup {
        val page = Ui.col(this)
        page.background = Theme.canvas()
        page.setPadding(Ui.dp(this, 20f), Ui.dp(this, 14f), Ui.dp(this, 20f), Ui.dp(this, 20f))

        val bar = Ui.row(this)
        page.addView(bar)
        bar.addView(Ui.iconButton(this, Glyph.BACK) { finish() })
        val t = Ui.title(this, "浏览器授权", 22f, Theme.INK)
        t.typeface = Theme.BLACK
        val tlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        tlp.leftMargin = Ui.dp(this, 10f)
        bar.addView(t, tlp)

        val shown = if (issuerHint.isEmpty()) base else issuerHint
        val sub = Ui.text(
            this,
            "会打开 " + shown.replaceFirst(Regex("^https?://"), "") +
                " 自己的登录 / 授权页。登录并同意后，授权结果会自动回到织语，不用手填密码。",
            13f, Theme.SUB
        )
        sub.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        val slp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        slp.topMargin = Ui.dp(this, 18f)
        page.addView(sub, slp)

        val card = Ui.col(this)
        card.background = Theme.panel(this, Theme.SURF, Theme.LINE, 16f, 1.5f, 5f)
        card.setPadding(Ui.dp(this, 18f), Ui.dp(this, 18f), Ui.dp(this, 18f), Ui.dp(this, 16f))
        val clp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        clp.topMargin = Ui.dp(this, 18f)
        page.addView(card, clp)

        status = Ui.text(this, "正在准备授权…", 14f, Theme.INK)
        status.setLineSpacing(Ui.dp(this, 5f).toFloat(), 1f)
        card.addView(status)

        val hint = Ui.text(
            this,
            "浏览器里如果显示「继续前往 织语 WeaveChat」，点继续即可。完成后回到这里，会自动进入消息页。",
            12f, Theme.SUB
        )
        hint.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        hint.setPadding(0, Ui.dp(this, 10f), 0, 0)
        card.addView(hint)

        val row = Ui.row(this)
        row.setPadding(0, Ui.dp(this, 18f), 0, 0)
        page.addView(row)
        row.addView(Ui.pill(this, "重新打开浏览器", true) { reopen() })
        val glp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Ui.dp(this, 40f)
        )
        glp.leftMargin = Ui.dp(this, 10f)
        row.addView(Ui.outline(this, "复制链接") { copyUrl() }, glp)
        return page
    }

    private fun start() {
        if (base.isEmpty()) {
            status.text = "服务器地址是空的，退回去重新填。"
            return
        }
        Thread({
            var ss: ServerSocket? = null
            try {
                runOnUiThread { status.text = "正在确认 $server 的登录方式…" }
                val meta = OAuth.discoverAny(server, base, issuerHint)
                if (meta == null) {
                    fail(
                        "连不上这台服务器的浏览器授权入口。\n\n" +
                            "已经试过：\n· $base 的 /_matrix/client/v1/auth_metadata\n" +
                            (if (issuerHint.isEmpty()) "" else "· $issuerHint 的 openid-configuration\n") +
                            "\n可能是网络访问不到它，或者它确实还是老式 SSO。" +
                            "可以先用它的网页版，或换一台支持密码登录的服务器。"
                    )
                    return@Thread
                }
                if (!meta.issuer.isNullOrEmpty() && issuerHint.isEmpty()) {
                    issuerHint = meta.issuer
                }
                runOnUiThread { status.text = "正在向服务器注册这个客户端…" }
                val sock = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
                ss = sock
                serverSocket = sock
                val port = sock.localPort
                val redirect = "http://127.0.0.1:$port/callback"
                val clientId = OAuth.register(meta, redirect)
                val verifier = OAuth.verifier()
                val state = OAuth.state()
                val device = OAuth.deviceId()
                val url = OAuth.authorizeUrl(
                    meta, clientId, redirect,
                    OAuth.scope(device), state, OAuth.challenge(verifier)
                )
                lastUrl = url
                runOnUiThread {
                    status.text = "已在浏览器打开授权页。\n如果没看到浏览器，点下面的「重新打开浏览器」。"
                    open(url)
                }

                sock.soTimeout = 5 * 60 * 1000
                var code: String? = null
                var err: String? = null
                while (code == null && err == null) {
                    try {
                        sock.accept().use { s ->
                            s.soTimeout = 15000
                            val input = s.getInputStream()
                            val reader = BufferedReader(InputStreamReader(input, "UTF-8"))
                            val first = reader.readLine()
                            if (first == null || !first.startsWith("GET ")) {
                                return@use
                            }
                            val target = first.split(" ")[1]
                            val q = target.indexOf('?')
                            val path = if (q >= 0) target.substring(0, q) else target
                            if (!path.startsWith("/callback")) {
                                reply(s, "织语", "这个地址只是授权回调，请回到织语。")
                                return@use
                            }
                            val query = if (q >= 0) target.substring(q + 1) else ""
                            val gotState = param(query, "state")
                            code = param(query, "code")
                            err = param(query, "error_description")
                            if (err == null) err = param(query, "error")
                            // 必须严格相等。回调里没有 state（gotState == null）时
                            // 不能放行，否则别人构造一个带 code 的回调就能塞进来。
                            if (state == null || gotState != state) {
                                reply(s, "授权失败", "state 不匹配，请重新发起。")
                                throw Exception("授权 state 不匹配，出于安全已中止")
                            }
                            if (code != null) {
                                reply(s, "登录完成", "可以回到织语了，正在自动进入消息页。")
                            } else {
                                reply(s, "授权没有完成", err ?: "没有拿到授权码。")
                            }
                        }
                    } catch (e: java.net.SocketTimeoutException) {
                        if (sock.soTimeout <= 0) throw e
                    }
                }
                if (code == null) {
                    fail("浏览器里的授权没有完成：" + (err ?: "超时"))
                    return@Thread
                }
                runOnUiThread { status.text = "拿到授权码，正在换取登录凭证…" }
                val tok: JSONObject = OAuth.exchange(meta, clientId, code!!, redirect, verifier)
                var a: Account? = null
                var last: Exception? = null
                for (b in OAuth.candidates(server, base)) {
                    try {
                        a = OAuth.account(b, meta, clientId, tok)
                        base = b
                        break
                    } catch (e: Exception) {
                        last = e
                    }
                }
                if (a == null) throw last ?: Exception("拿不到账号信息")
                if (done) return@Thread
                val acc = a
                runOnUiThread { finishLogin(acc) }
            } catch (e: Exception) {
                val m = e.message ?: e.javaClass.simpleName
                fail("授权没成功：" + m)
            } finally {
                try {
                    ss?.close()
                } catch (_: Exception) {
                }
            }
        }, "weavechat-sso").start()
    }

    private fun finishLogin(a: Account) {
        done = true
        val core = Core.get(this)
        core.accounts.save(a)
        core.accounts.setCurrent(a.id)
        remember(a.host())
        try {
            startForegroundService(Intent(this, LinkService::class.java))
        } catch (_: Exception) {
        }
        core.connect(a)
        status.text = "已登录：" + a.userId + "，正在进入…"
        status.postDelayed({
            val i = Intent(this, InboxActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(i)
            finish()
        }, 500)
    }

    private fun remember(host: String?) {
        if (host.isNullOrEmpty()) return
        val key = "recent_matrix"
        val old = getSharedPreferences("weavechat", MODE_PRIVATE).getString(key, "") ?: ""
        val sb = StringBuilder(host).append('\n')
        var n = 1
        for (line in old.split("\n")) {
            if (line.isEmpty() || line == host) continue
            if (n++ >= 6) break
            sb.append(line).append('\n')
        }
        getSharedPreferences("weavechat", MODE_PRIVATE).edit().putString(key, sb.toString()).apply()
    }

    private fun reopen() {
        if (lastUrl.isEmpty()) {
            status.text = "授权链接还没准备好，稍等一下再点。"
            return
        }
        open(lastUrl)
    }

    private fun open(url: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (_: Exception) {
            status.text = "没找到浏览器。可以复制链接到浏览器打开：\n$url"
        }
    }

    private fun copyUrl() {
        if (lastUrl.isEmpty()) return
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("url", lastUrl))
        Ui.notice(this, "授权链接已复制")
    }

    private fun fail(msg: String) {
        runOnUiThread { status.text = msg }
    }

    override fun onDestroy() {
        super.onDestroy()
        done = true
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        private fun param(query: String, key: String): String? {
            for (kv in query.split("&")) {
                val e = kv.indexOf('=')
                if (e <= 0) continue
                if (kv.substring(0, e) == key) {
                    return try {
                        URLDecoder.decode(kv.substring(e + 1), "UTF-8")
                    } catch (_: Exception) {
                        kv.substring(e + 1)
                    }
                }
            }
            return null
        }

        private fun esc(v: String): String {
            return v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;")
        }

        private fun reply(s: Socket, title: String, body: String) {
            try {
                val t = esc(title)
                val b = esc(body)
                val html = "<!doctype html><meta charset='utf-8'><meta name='viewport' content='width=device-width'>" +
                    "<title>$t</title><body style='font-family:sans-serif;padding:32px;line-height:1.7'>" +
                    "<h2>$t</h2><p>$b</p></body>"
                val bytes = html.toByteArray(charset("UTF-8"))
                val out: OutputStream = s.getOutputStream()
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " +
                        bytes.size + "\r\nConnection: close\r\n\r\n").toByteArray(charset("UTF-8"))
                )
                out.write(bytes)
                out.flush()
            } catch (_: Exception) {
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 弹层优先：返回键先关弹层，再返回上一页。
        if (Sheet.closeTop(this)) return
        super.onBackPressed()
    }
}
