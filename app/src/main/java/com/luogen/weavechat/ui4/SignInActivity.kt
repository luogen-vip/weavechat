package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.CryptoBox
import com.luogen.weavechat.proto.Addr
import com.luogen.weavechat.proto.AuthDiscovery
import com.luogen.weavechat.proto.AuthInfo
import com.luogen.weavechat.proto.MatrixBackend
import com.luogen.weavechat.proto.XmppBackend
import com.luogen.weavechat.service.LinkService
import com.luogen.weavechat.util.Err
import java.util.ArrayList

/** 登录 / 注册。默认 Matrix，可切到 XMPP；服务器可手填也可从预设里选。 */
class SignInActivity : Activity() {

    private var xmpp = false
    private var busy = false
    private lateinit var serverField: Ui.Field
    private lateinit var userField: Ui.Field
    private lateinit var passField: Ui.Field
    private lateinit var status: TextView
    private lateinit var hint: TextView
    private lateinit var cap: TextView
    private lateinit var loginBtn: LinearLayout
    private lateinit var seg: Ui.Seg
    private var auth: AuthInfo? = null
    private var authFor = ""
    private var detecting = false
    /** 连续改服务器地址时，只让最后一次探测的结果落地；旧线程回来直接丢掉。 */
    private var detectReq = 0
    private lateinit var chipsRow: LinearLayout
    private var detectPending: Runnable? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        val core = Core.get(this)
        val addMode = intent.getBooleanExtra("add", false)
        val proto = intent.getStringExtra("protocol")
        if (Account.P_XMPP == proto) xmpp = true
        if (!addMode && core.accounts.current() != null) {
            goInbox()
            return
        }
        setContentView(build())
    }

    private fun build(): View {
        val root = FrameLayout(this)
        root.background = Theme.canvas()

        // 角落大号编号水印
        val wm = TextView(this)
        wm.text = when (Theme.skin) {
            Skin.PAPER -> "01"; Skin.MINT -> "02"; Skin.SUNSET -> "03"; Skin.INK -> "04"
            Skin.FOREST -> "05"; Skin.OCEAN -> "06"; Skin.PLUM -> "07"; Skin.CANDY -> "08"
        }
        wm.setTextSize(132f)
        wm.typeface = Theme.displayFace
        wm.setTextColor(Theme.alpha(Theme.INK, if (Theme.skin == Skin.INK || Theme.skin == Skin.PLUM) 0.075f else 0.05f))
        wm.includeFontPadding = false
        val wlp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        wlp.gravity = Gravity.TOP or Gravity.END
        wlp.topMargin = Ui.dp(this, 46f)
        wlp.rightMargin = Ui.dp(this, -10f)
        root.addView(wm, wlp)

        val sc = ScrollView(this)
        sc.isFillViewport = true
        sc.isVerticalScrollBarEnabled = false
        root.addView(
            sc,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val page = Ui.col(this)
        page.setPadding(
            Ui.dp(this, maxOf(20f, Theme.pagePaddingDp + 2f)), Ui.dp(this, 14f),
            Ui.dp(this, maxOf(20f, Theme.pagePaddingDp + 2f)), Ui.dp(this, 32f)
        )
        sc.addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // 品牌
        val brand = Ui.row(this)
        val mk = Mark(this)
        val mklp = LinearLayout.LayoutParams(
            Ui.dp(this, if (Theme.skin == Skin.SUNSET) 50f else if (Theme.skin == Skin.MINT) 46f else 42f),
            Ui.dp(this, if (Theme.skin == Skin.SUNSET) 50f else if (Theme.skin == Skin.MINT) 46f else 42f)
        )
        brand.addView(mk, mklp)
        val bt = Ui.col(this)
        val blp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        blp.leftMargin = Ui.dp(this, 12f)
        brand.addView(bt, blp)
        if (Theme.skin == Skin.SUNSET) {
            brand.gravity = Gravity.CENTER
            blp.width = ViewGroup.LayoutParams.WRAP_CONTENT
            blp.weight = 0f
            bt.gravity = Gravity.CENTER_HORIZONTAL
        }
        val wordmark = Ui.title(this, "织语", 20f, Theme.INK)
        wordmark.typeface = Theme.BLACK
        wordmark.letterSpacing = 0.12f
        bt.addView(wordmark)
        val tag = Ui.mono(this, "WEAVECHAT 2.0", 9f, Theme.SUB)
        tag.letterSpacing = 0.18f
        tag.setPadding(0, Ui.dp(this, 4f), 0, 0)
        bt.addView(tag)
        page.addView(brand)
        if (Theme.skin == Skin.INK) {
            page.addView(Ui.spacer(this, 10f))
            val rule = View(this)
            rule.setBackgroundColor(Theme.INK)
            page.addView(rule, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 3f)))
        }

        page.addView(Ui.spacer(this, if (Theme.skin == Skin.SUNSET) 24f else 30f))

        val kicker = Ui.row(this)
        kicker.gravity = Gravity.CENTER_VERTICAL
        val kText = when (Theme.skin) {
            Skin.PAPER -> Theme.BG
            Skin.MINT -> Theme.ACCENT
            Skin.SUNSET, Skin.FOREST, Skin.OCEAN, Skin.PLUM -> Theme.ON_ACCENT
            Skin.INK -> Theme.INK
            Skin.CANDY -> Theme.ON_POP
        }
        val k = Ui.mono(this, when (Theme.skin) {
            Skin.PAPER -> "01"; Skin.MINT -> "02"; Skin.SUNSET -> "03"; Skin.INK -> "04"
            Skin.FOREST -> "05"; Skin.OCEAN -> "06"; Skin.PLUM -> "07"; Skin.CANDY -> "08"
        }, 10f, kText)
        k.typeface = Theme.BLACK
        k.gravity = Gravity.CENTER
        k.background = when (Theme.skin) {
            Skin.MINT -> Theme.panel(this, Theme.ACCENT_SOFT, Theme.ACCENT, 5f, 1.2f, 0f)
            Skin.SUNSET -> Theme.panel(this, Theme.ACCENT, Theme.ACCENT, 5f, 1.2f, 0f)
            Skin.INK -> Theme.panel(this, Theme.SURF2, Theme.INK, 0f, 1.4f, 0f)
            Skin.FOREST -> Theme.panel(this, Theme.ACCENT, Theme.ACCENT, 8f, 1f, 0f)
            Skin.OCEAN -> Theme.panel(this, Theme.ACCENT, Theme.ACCENT, 20f, 1f, 0f)
            Skin.PLUM -> Theme.panel(this, Theme.ACCENT, Theme.ACCENT, 2f, 1.2f, 0f)
            Skin.CANDY -> Theme.panel(this, Theme.POP, Theme.POP, 20f, 1.4f, 0f)
            else -> Theme.panel(this, Theme.INK, Theme.INK, 5f, 1.2f, 0f)
        }
        k.setPadding(Ui.dp(this, 6f), Ui.dp(this, 2f), Ui.dp(this, 6f), Ui.dp(this, 3f))
        kicker.addView(k)
        val kt = Ui.mono(this, "连接账号", 10f, Theme.SUB)
        kt.letterSpacing = 0.2f
        val klp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        klp.leftMargin = Ui.dp(this, 8f)
        kicker.addView(kt, klp)
        if (Theme.skin == Skin.SUNSET) kicker.gravity = Gravity.CENTER
        page.addView(kicker)
        page.addView(Ui.spacer(this, 10f))

        val h = Ui.display(this, "登录")
        h.setTextSize(36f)
        if (Theme.skin == Skin.SUNSET) h.gravity = Gravity.CENTER
        page.addView(h)
        val sub = Ui.text(this, "一个客户端，两种开放协议。账号仍然留在你自己的服务器上。", 13f, Theme.SUB)
        sub.setLineSpacing(Ui.dp(this, 3f).toFloat(), 1f)
        sub.setPadding(0, Ui.dp(this, 8f), 0, 0)
        if (Theme.skin == Skin.SUNSET) sub.gravity = Gravity.CENTER
        page.addView(sub)

        page.addView(Ui.spacer(this, 24f))

        val card = Ui.card(this)
        card.setPadding(Ui.dp(this, 18f), Ui.dp(this, 16f), Ui.dp(this, 18f), Ui.dp(this, 18f))
        page.addView(card)

        // 协议
        seg = Ui.Seg(this, "Matrix", "XMPP")
        seg.select(if (xmpp) 1 else 0)
        seg.onPick = Runnable {
            xmpp = seg.index() == 1
            applyProtocol()
        }
        card.addView(
            seg,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 40f)
            )
        )

        card.addView(Ui.spacer(this, 18f))

        // 服务器
        val srvRow = Ui.row(this)
        serverField = Ui.field(this, "服务器", "matrix.org")
        srvRow.addView(
            serverField.box,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        srvRow.addView(Ui.iconButton(this, Glyph.CHEVRON, Theme.SUB) { serverPresets() })
        card.addView(srvRow)

        card.addView(Ui.spacer(this, 16f))

        userField = Ui.field(this, "用户名", "luogen 或 @luogen:matrix.org")
        card.addView(userField.box)
        card.addView(Ui.spacer(this, 16f))

        passField = Ui.field(this, "密码", "服务器密码")
        passField.password()
        card.addView(passField.box)

        status = Ui.text(this, "", 12f, Theme.SUB)
        status.setPadding(0, Ui.dp(this, 12f), 0, 0)
        status.visibility = View.GONE
        card.addView(status)

        card.addView(Ui.spacer(this, 18f))

        loginBtn = LinearLayout(this)
        loginBtn.gravity = Gravity.CENTER
        loginBtn.background = Theme.panel(this, Theme.ACCENT, Theme.LINE, 13f, 1.6f, 4f)
        val lbl = Ui.title(this, "登录", 16f, Theme.ON_ACCENT)
        lbl.typeface = Theme.BLACK
        lbl.letterSpacing = 0.06f
        loginBtn.addView(lbl)
        card.addView(
            loginBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 52f)
            )
        )
        Ui.tap(loginBtn) { doLogin() }

        card.addView(Ui.spacer(this, 12f))

        val two = Ui.row(this)
        val reg = Ui.outline(this, "注册账号") { doRegister() }
        val web = Ui.outline(this, "网页登录 / 注册") { openWeb(true) }
        val l1 = LinearLayout.LayoutParams(0, Ui.dp(this, 48f), 1f)
        l1.rightMargin = Ui.dp(this, 6f)
        val l2 = LinearLayout.LayoutParams(0, Ui.dp(this, 48f), 1f)
        l2.leftMargin = Ui.dp(this, 6f)
        two.addView(reg, l1)
        two.addView(web, l2)
        card.addView(two)

        val reset = Ui.text(this, "忘记密码 / 重置账户", 12f, Theme.ACCENT)
        reset.gravity = Gravity.CENTER
        reset.setPadding(0, Ui.dp(this, 12f), 0, 0)
        Ui.tap(reset) { openResetWeb() }
        card.addView(reset)

        page.addView(Ui.spacer(this, 10f))
        cap = Ui.text(this, "", 11.5f, Theme.SUB)
        cap.setLineSpacing(Ui.dp(this, 3f).toFloat(), 1f)
        page.addView(cap)

        page.addView(Ui.spacer(this, 14f))

        hint = Ui.text(this, "", 12f, Theme.SUB)
        hint.setLineSpacing(Ui.dp(this, 3.5f).toFloat(), 1f)
        page.addView(hint)

        page.addView(Ui.spacer(this, 20f))

        // 常用服务器快捷键
        page.addView(Ui.label(this, "常用服务器"))
        page.addView(Ui.spacer(this, 8f))
        chipsRow = Ui.row(this)
        chipsRow.clipChildren = false
        page.addView(chipsRow)
        refreshChips()

        page.addView(Ui.spacer(this, 26f))
        val foot = Ui.text(
            this,
            if (CryptoBox.available()) {
                "账号密码只存在本机，用 Android Keystore 加密；清后台、重启后会自动恢复登录。"
            } else {
                "账号密码只存在本机应用私有存储；当前设备没有可用的 Keystore，无法加密保存。"
            },
            11f, Theme.alpha(Theme.SUB, 0.9f)
        )
        foot.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        page.addView(foot)

        applyProtocol()
        serverField.edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            }

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            }

            override fun afterTextChanged(e: Editable?) {
                serverField.normal()
                if (status.visibility == View.VISIBLE) status.visibility = View.GONE
                val v = e?.toString()?.trim() ?: ""
                detectPending?.let { serverField.edit.removeCallbacks(it) }
                if (v.length < 4 || !v.contains(".")) return
                val r = Runnable { detect() }
                detectPending = r
                serverField.edit.postDelayed(r, 900)
            }
        })
        userField.edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            }

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            }

            override fun afterTextChanged(e: Editable?) {
                val v = e?.toString()?.trim() ?: ""
                val kind = Addr.of(v)
                if (kind == Addr.MATRIX && xmpp) {
                    xmpp = false
                    seg.select(0)
                    applyProtocol()
                    Ui.notice(this@SignInActivity, "这是 Matrix ID，已切到 Matrix")
                } else if (kind == Addr.XMPP && !xmpp) {
                    xmpp = true
                    seg.select(1)
                    applyProtocol()
                    Ui.notice(this@SignInActivity, "这是 XMPP 地址，已切到 XMPP")
                }
                if (v.startsWith("@") && v.contains(":")) {
                    val colon = v.indexOf(':')
                    val host = v.substring(colon + 1).trim()
                    val name = v.substring(1, colon)
                    serverField.setText(host)
                    userField.edit.setText(name)
                    userField.edit.setSelection(name.length)
                }
            }
        })
        Ui.insets(root)
        return root
    }

    private fun addChip(parent: LinearLayout, host: String) {
        // 三个服务器等宽平分一行；长地址中间省略，绝不再被挤成竖排单字。
        val c = Ui.title(this, host, 11.5f, Theme.SUB)
        c.maxLines = 1
        c.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        c.gravity = Gravity.CENTER
        c.setPadding(Ui.dp(this, 6f), Ui.dp(this, 8f), Ui.dp(this, 6f), Ui.dp(this, 8f))
        c.background = Theme.panel(this, Theme.SURF, Theme.LINE, 10f, 1.4f, 2.5f)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.rightMargin = Ui.dp(this, 8f)
        parent.addView(c, lp)
        Ui.tap(c) { pickServer(host) }
    }

    private fun recents(): MutableList<String> {
        val raw = getSharedPreferences("weavechat", MODE_PRIVATE)
            .getString("recent_" + key(), "") ?: ""
        val out = ArrayList<String>()
        for (x in raw.split("\n")) {
            if (x.trim().isNotEmpty() && !out.contains(x.trim())) out.add(x.trim())
        }
        return out
    }

    private fun remember(host: String?) {
        if (host == null) return
        var h = host.trim()
        if (h.isEmpty() || Addr.isUrl(h)) {
            if (Addr.isUrl(h)) h = Addr.host(h)
            else return
        }
        val list = recents()
        list.remove(h)
        list.add(0, h)
        while (list.size > 6) list.removeAt(list.size - 1)
        val sb = StringBuilder()
        for (x in list) sb.append(x).append('\n')
        getSharedPreferences("weavechat", MODE_PRIVATE).edit()
            .putString("recent_" + key(), sb.toString()).apply()
    }

    private fun refreshChips() {
        if (!::chipsRow.isInitialized) return
        chipsRow.removeAllViews()
        val show = ArrayList(recents())
        val defaults = if (xmpp) {
            arrayOf("jabber.org", "jabber.fr", "xmpp.jp")
        } else {
            arrayOf("matrix.org", "mozilla.org", "envs.net")
        }
        for (d in defaults) if (!show.contains(d)) show.add(d)
        while (show.size > 3) show.removeAt(show.size - 1)
        for (h in show) addChip(chipsRow, h)
    }

    /** 服务器能力探测：弄清是密码登录还是网页登录，注册能不能在客户端做 */
    private fun detect() {
        val srv = serverField.value()
        if (srv.isEmpty()) {
            auth = null
            authFor = ""
            cap.text = ""
            return
        }
        val host = Addr.host(srv)
        val k = key() + "|" + host
        if (k == authFor && auth != null) {
            showAuth(auth)
            return
        }
        val req = ++detectReq
        detecting = true
        cap.setTextColor(Theme.SUB)
        cap.text = "正在检测 $host 的登录方式…"
        val asXmpp = xmpp
        Thread {
            val a = if (asXmpp) AuthDiscovery.xmpp(host) else AuthDiscovery.matrix(host)
            val wrong = asXmpp && AuthDiscovery.looksMatrix(host)
            runOnUiThread {
                if (req != detectReq) return@runOnUiThread
                detecting = false
                if (k != key() + "|" + Addr.host(serverField.value())) return@runOnUiThread
                auth = a
                authFor = k
                if (wrong) {
                    xmpp = false
                    seg.select(0)
                    applyProtocol()
                    Ui.notice(this, "这台服务器是 Matrix 服务器，已切换到 Matrix")
                    detect()
                    return@runOnUiThread
                }
                showAuth(a)
            }
        }.start()
    }

    private fun showAuth(a: AuthInfo?) {
        if (a == null) {
            cap.text = ""
            return
        }
        if (a.error.isNotEmpty()) {
            cap.setTextColor(Theme.DANGER)
            cap.text = a.error
            return
        }
        cap.setTextColor(if (a.registerNeedsWeb && !a.webVerified) Theme.DANGER else Theme.SUB)
        cap.text = "检测结果：" + a.note
    }

    private fun interface Ready {
        fun run()
    }

    /** 需要探测结果的按钮先等探测完，避免「不知道能不能网页登录就瞎跳」 */
    private fun resolve(next: Ready) {
        val srv = serverField.value()
        if (srv.isEmpty()) {
            next.run()
            return
        }
        val host = Addr.host(srv)
        val k = key() + "|" + host
        if (auth != null && k == authFor) {
            next.run()
            return
        }
        status.visibility = View.VISIBLE
        status.setTextColor(Theme.SUB)
        status.text = "先看一下这台服务器支持什么登录方式…"
        val asXmpp = xmpp
        Thread {
            val a = if (asXmpp) AuthDiscovery.xmpp(host) else AuthDiscovery.matrix(host)
            runOnUiThread {
                auth = a
                authFor = k
                showAuth(a)
                status.visibility = View.GONE
                next.run()
            }
        }.start()
    }

    private fun applyProtocol() {
        serverField.edit.hint = if (xmpp) "jabber.org" else "matrix.org"
        userField.edit.hint = if (xmpp) "luogen" else "luogen 或 @luogen:matrix.org"
        hint.text = if (xmpp) {
            "XMPP：填服务器域名即可，端口不是 5222 时写成 host:端口。XMPP 协议本身没有网页注册接口，账号要去服务器自己的网站注册。"
        } else {
            "Matrix：填域名就行，客户端会自动读取 .well-known 找到真正的 homeserver。用户名可以直接粘贴完整 ID。"
        }
        val last = getSharedPreferences("weavechat", MODE_PRIVATE)
            .getString("last_server_" + key(), "") ?: ""
        if (serverField.value().isEmpty() && last.isNotEmpty()) serverField.setText(last)
        auth = null
        authFor = ""
        cap.text = ""
        refreshChips()
        if (serverField.value().isNotEmpty()) detect()
    }

    private fun key(): String = if (xmpp) "xmpp" else "matrix"

    private fun serverPresets() {
        val s = Sheet.of(this).title(if (xmpp) "常用 XMPP 服务器" else "常用 Matrix 服务器")
            .note("「用过」是你登录或注册过的服务器，点一下直接填进去。")
        val used = recents()
        if (used.isNotEmpty()) {
            s.note("用过")
            for (h in used) s.item(Glyph.CHECK, h, Theme.INK) { pickServer(h) }
        }
        s.note("预置")
        val list = if (xmpp) {
            arrayOf("jabber.org", "jabber.fr", "xmpp.jp", "conversations.im", "jabber.de", "404.city")
        } else {
            arrayOf("matrix.org", "mozilla.org", "envs.net", "tchncs.de", "converser.eu")
        }
        for (h in list) {
            if (used.contains(h)) continue
            s.item(Glyph.HASH, h, Theme.INK) { pickServer(h) }
        }
        s.cancelRow().show()
    }

    private fun pickServer(h: String) {
        serverField.setText(h)
        remember(h)
        refreshChips()
        detect()
    }

    private fun setBusy(b: Boolean) {
        busy = b
        loginBtn.alpha = if (b) 0.55f else 1f
        if (b) {
            status.visibility = View.VISIBLE
            status.setTextColor(Theme.SUB)
            status.text = "正在连接服务器…"
        }
    }

    private fun fail(msg: String) {
        setBusy(false)
        status.visibility = View.VISIBLE
        status.setTextColor(Theme.DANGER)
        status.text = msg
    }

    private fun parse(): Array<String> {
        var srv = serverField.value()
        var user = userField.value()
        if (user.startsWith("@") && user.contains(":")) {
            val colon = user.indexOf(':')
            srv = user.substring(colon + 1).trim()
            user = user.substring(1, colon)
            serverField.setText(srv)
            userField.setText(user)
        } else if (user.contains("@") && srv.isEmpty()) {
            srv = user.substring(user.indexOf('@') + 1).trim()
            serverField.setText(srv)
        }
        if (srv.startsWith("@")) srv = srv.substring(1)
        return arrayOf(srv, user, passField.edit.text.toString())
    }

    private fun doLogin() {
        if (busy) return
        val p = parse()
        val srv = p[0]
        val user = p[1]
        val pass = p[2]
        if (srv.isEmpty()) {
            serverField.error()
            fail("还差服务器域名")
            return
        }
        if (user.isEmpty()) {
            userField.error()
            fail("用户名要填一下")
            return
        }
        val badName = if (xmpp) xmppUserProblem(user) else null
        if (badName != null) {
            userField.error()
            fail(badName)
            return
        }
        if (pass.isEmpty() && xmpp) {
            passField.error()
            fail("密码要填一下")
            return
        }
        getSharedPreferences("weavechat", MODE_PRIVATE).edit()
            .putString("last_server_" + key(), srv)
            .putString("last_user_" + key(), user).apply()
        if (pass.isEmpty()) {
            // Matrix 允许只走浏览器授权：没填密码先看服务器到底怎么说
            resolve {
                val au = auth
                if (au == null || (au.sso && !au.password)) {
                    startSso(srv)
                } else {
                    passField.error()
                    fail("密码要填一下")
                }
            }
            return
        }
        resolve {
            val au = auth
            if (!xmpp && au != null && !au.password) {
                if (au.sso) startSso(srv)
                else offerWebLogin()
                return@resolve
            }
            setBusy(true)
            Thread {
                try {
                    val a = if (xmpp) XmppBackend.login(srv, user, pass)
                    else MatrixBackend.login(srv, user, pass)
                    runOnUiThread { done(a) }
                } catch (e: Exception) {
                    val m = e.message ?: e.javaClass.simpleName
                    runOnUiThread { fail("登录没成功：" + Err.friendly(m)) }
                }
            }.start()
        }
    }

    /** 走 MSC2965：浏览器授权 + 本地回环收授权码，登录结果能回到 App */
    private fun startSso(srv: String) {
        remember(srv)
        val i = Intent(this, SsoActivity::class.java)
        i.putExtra("server", srv)
        val au = auth
        if (au != null) {
            i.putExtra("base", au.baseUrl)
            i.putExtra("issuer", au.issuer)
        }
        startActivity(i)
    }

    /** 这台服务器不收密码，只能浏览器授权：先说清楚再跳 */
    private fun offerWebLogin() {
        val au = auth
        val url = if (au != null && au.hasWebLogin()) au.loginUrl else ""
        val onlySso = au != null && au.sso && !au.password
        val s = Sheet.of(this).title(if (onlySso) "这台服务器只支持浏览器授权" else "这台服务器要网页登录")
        if (onlySso) {
            s.note(
                "它的登录走 OAuth（MAS）。织语会用浏览器授权，登录完自动把登录凭证带回来，" +
                    "不需要手填密码。"
            )
            s.item(Glyph.CHEVRON, "用浏览器登录（自动回到织语）", Theme.ACCENT) {
                startSso(serverField.value())
            }
        } else {
            s.note(
                "它不接受客户端密码登录，必须在这台服务器自己的页面上登录。" +
                    (if (url.isEmpty()) "" else "\n将要打开：" + url)
            )
        }
        if (url.isNotEmpty()) {
            s.item(Glyph.CHEVRON, "打开它的登录页", Theme.ACCENT) {
                openPage(
                    url, false,
                    if (onlySso) "这是它的网页登录页，登录后可以正常使用网页版" else "在网页上登录后，令牌会自动回到客户端"
                )
            }
            if (onlySso) s.item(Glyph.COPY, "复制登录地址", Theme.INK) { copy(url) }
        }
        s.cancelRow().show()
    }

    private fun copy(text: String?) {
        if (text.isNullOrEmpty()) return
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("url", text))
        Ui.notice(this, "已复制")
    }

    /** XMPP 的 localpart 只能是 ASCII；中文显示名直接拦下来，别丢给服务器报 Stringprep */
    private fun xmppUserProblem(user: String): String? {
        var local = user
        val at = local.indexOf('@')
        if (at > 0) local = local.substring(0, at)
        if (local.matches(Regex("^[A-Za-z0-9!#$%&'*+/=?^_`{|}~.-]+$"))) return null
        return "XMPP 用户名只能用英文字母、数字和 . _ -，「" + local + "」是显示名，不能用来登录。"
    }

    private fun doRegister() {
        val p = parse()
        val srv = p[0]
        val user = p[1]
        val pass = p[2]
        if (srv.isEmpty()) {
            serverField.error()
            fail("先填服务器域名")
            return
        }
        val badName = if (xmpp) xmppUserProblem(user) else null
        if (badName != null) {
            userField.error()
            fail(badName)
            return
        }
        pendingSrv = srv
        pendingUser = user
        pendingPass = pass
        pendingXmpp = xmpp
        if (xmpp) {
            resolve {
                val au = auth
                if (au != null && au.webVerified && au.hasWebRegister()) {
                    offerWebRegister("XMPP 账号一般要在服务器网页注册，已找到它的页面")
                } else {
                    Ui.notice(this, "没找到这台服务器的网页注册地址，先按客户端注册试一次")
                    registerXmpp(srv, user, pass)
                }
            }
            return
        }
        if (user.isEmpty() || pass.isEmpty()) {
            fail("客户端注册需要用户名和密码")
            return
        }
        resolve {
            val au = auth
            if (au != null && !au.registerClient && au.registerNeedsWeb) {
                offerWebRegister("这台服务器不接受客户端注册")
                return@resolve
            }
            registerMatrix(srv, user, pass)
        }
    }

    private fun registerMatrix(srv: String, user: String, pass: String) {
        setBusy(true)
        Thread {
            try {
                val a = MatrixBackend.register(srv, user, pass, null)
                runOnUiThread { done(a) }
            } catch (web: MatrixBackend.RegistrationNeedsWeb) {
                runOnUiThread {
                    setBusy(false)
                    offerWebRegister("这台服务器要求网页注册（" + web.flows + "）")
                }
            } catch (e: Exception) {
                val m = e.message ?: e.javaClass.simpleName
                runOnUiThread {
                    setBusy(false)
                    fail("注册没成功：" + Err.friendly(m))
                    offerWebRegister("客户端注册没成功，可以改走网页注册")
                }
            }
        }.start()
    }

    private fun registerXmpp(srv: String, user: String, pass: String) {
        setBusy(true)
        Thread {
            try {
                val a = XmppBackend.register(srv, user, pass)
                runOnUiThread { done(a) }
            } catch (e: Exception) {
                val m = e.message ?: e.javaClass.simpleName
                runOnUiThread {
                    setBusy(false)
                    fail("注册没成功：" + Err.friendly(m))
                    offerWebRegister("这台服务器不允许客户端注册")
                }
            }
        }.start()
    }

    private var pendingSrv: String? = null
    private var pendingUser: String? = null
    private var pendingPass: String? = null
    private var pendingXmpp = false

    private fun offerWebRegister(why: String) {
        val au = auth
        val url = au?.registerUrl ?: ""
        val verified = au != null && au.webVerified
        val s = Sheet.of(this).title("去网页注册").note(why + "。")
        if (url.isNotEmpty()) {
            val line = (if (verified) "已确认是它的注册页：" else "这是它的服务器页面，注册入口可能在页面里：") + "\n" + url
            s.note(line)
            s.item(Glyph.CHEVRON, "打开网页注册", Theme.ACCENT) {
                openPage(
                    url, true,
                    if (verified) "这是服务器自己的注册页，注册完会自动接回客户端" else "这是服务器页面，找到注册入口完成注册"
                )
            }
            s.item(Glyph.COPY, "复制注册地址", Theme.INK) { copy(url) }
        } else {
            s.note("没探测到它的网页注册地址。可以先打开服务器主页找「注册 / Sign up」，或者问服务器管理员要邀请。")
            s.item(Glyph.CHEVRON, "打开服务器主页", Theme.INK) {
                openPage("https://" + Addr.host(serverField.value()), true, "这是服务器主页，注册入口可能在页面里")
            }
        }
        s.cancelRow().show()
    }

    private fun openWeb(register: Boolean) {
        val srv = serverField.value()
        if (srv.isEmpty()) {
            serverField.error()
            fail("先填服务器域名")
            return
        }
        resolve {
            if (xmpp) {
                val au = auth
                if (au != null && au.hasWebRegister()) {
                    openPage(
                        au.registerUrl, true,
                        if (au.webVerified) "已打开这台服务器的注册页，注册完回来登录" else "这是服务器页面，注册入口可能在页面里"
                    )
                } else {
                    openPage("https://" + Addr.host(srv), true, "没找到它的注册页，先打开服务器主页找入口")
                }
                return@resolve
            }
            val au = auth
            if (!register && au != null && au.sso && !au.password) {
                startSso(srv)
                return@resolve
            }
            val url = if (register) (au?.registerUrl ?: "") else (au?.loginUrl ?: "")
            if (url.isEmpty()) {
                fail(if (register) "没探测到这台服务器的网页注册地址" else "没探测到这台服务器的网页登录地址")
                return@resolve
            }
            openPage(
                url, register,
                if (register) "已打开这台服务器的注册页" else "已打开这台服务器的登录页，拿到令牌会自动回传"
            )
        }
    }

    /** 忘记密码 / 重置账户：打开这台服务器自己的恢复页，而不是统一跳到 Element 公共页 */
    private fun openResetWeb() {
        val srv = serverField.value()
        if (srv.isEmpty()) {
            serverField.error()
            fail("先填服务器域名")
            return
        }
        resolve {
            val au = auth
            val url = when {
                au == null -> "https://" + Addr.host(srv) + "/"
                au.resetUrl.isNotEmpty() -> au.resetUrl
                au.accountUrl.isNotEmpty() -> au.accountUrl
                else -> "https://" + Addr.host(srv) + "/"
            }
            if (au == null || (au.resetUrl.isEmpty() && au.accountUrl.isEmpty())) {
                Ui.notice(this, "没有探测到这台服务器的重置页，先打开服务器主页找「忘记密码 / 重置」")
            }
            openPage(url, false, "已打开这台服务器的账号恢复页")
        }
    }

    private fun openPage(url: String, register: Boolean, tip: String) {
        remember(Addr.host(url))
        refreshChips()
        Ui.notice(this, tip)
        if (!xmpp && register) {
            // Element 的注册页要求现代浏览器，内置 WebView 会被判「不支持的浏览器」，交给系统浏览器
            try {
                val b = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                startActivity(b)
                Ui.notice(this, "已用系统浏览器打开注册页；注册完回到织语，用「登录」走浏览器授权")
                return
            } catch (_: Exception) {
            }
        }
        val i = Intent(this, WebActivity::class.java)
        i.putExtra("url", url)
        i.putExtra("protocol", if (xmpp) Account.P_XMPP else Account.P_MATRIX)
        i.putExtra("server", serverField.value())
        i.putExtra("register", register)
        i.putExtra("auth", true)
        startActivityForResult(i, 1001)
    }

    private fun done(a: Account) {
        remember(a.server)
        val core = Core.get(this)
        core.accounts.save(a)
        core.accounts.setCurrent(a.id)
        try {
            startForegroundService(Intent(this, LinkService::class.java))
        } catch (_: Exception) {
        }
        core.connect(a)
        setBusy(false)
        status.visibility = View.VISIBLE
        status.setTextColor(Theme.ACCENT)
        status.text = "登录成功，正在进入…"
        Handler(Looper.getMainLooper()).postDelayed({ goInbox() }, 240)
    }

    private fun goInbox() {
        if (isFinishing) return
        val i = Intent(this, InboxActivity::class.java)
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        startActivity(i)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 1001 && res == RESULT_OK && data != null) {
            val a = Core.get(this).accounts.get(data.getStringExtra("account_id") ?: "")
            if (a != null) done(a)
            else fail("网页登录没拿到令牌，可以改用密码登录")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (Sheet.closeTop(this)) return
        super.onBackPressed()
    }
}
