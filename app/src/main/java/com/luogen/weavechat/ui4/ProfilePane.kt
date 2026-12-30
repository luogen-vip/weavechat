package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.proto.MatrixBackend
import com.luogen.weavechat.util.ImageCache
import com.luogen.weavechat.util.Perf
import java.io.File
import java.io.FileOutputStream

/** 「我」：资料卡、偏好开关、账号管理、关于。 */
class ProfilePane(
    c: Context,
    private val core: Core,
    private var account: Account,
    private val host: Host
) : ScrollView(c) {

    interface Host {
        fun onSwitched(a: Account)
        fun onLoggedOut()
        fun recreateAll()
        fun current(): Account
        fun openTab(i: Int)
    }

    private val page: LinearLayout
    private val big: Ui.Avatar
    private val nameView: TextView
    private val idView: TextView
    private val protoView: TextView

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        clipToPadding = false

        page = Ui.col(c)
        page.setPadding(Ui.dp(c, 18f), Ui.dp(c, 4f), Ui.dp(c, 18f), Ui.dp(c, 96f))
        addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        page.addView(Ui.display(c, "我"))
        page.addView(Ui.spacer(c, 16f))

        // 资料卡
        val card = Ui.card(c)
        card.setPadding(Ui.dp(c, 18f), Ui.dp(c, 18f), Ui.dp(c, 18f), Ui.dp(c, 16f))
        page.addView(card)

        val top = Ui.row(c)
        card.addView(top)
        big = Ui.Avatar(c)
        top.addView(big, LinearLayout.LayoutParams(Ui.dp(c, 62f), Ui.dp(c, 62f)))
        val info = Ui.col(c)
        val ilp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        ilp.leftMargin = Ui.dp(c, 14f)
        top.addView(info, ilp)
        nameView = Ui.title(c, "", 19f, Theme.INK)
        info.addView(nameView)
        idView = Ui.text(c, "", 12f, Theme.SUB)
        idView.setPadding(0, Ui.dp(c, 4f), 0, 0)
        info.addView(idView)
        protoView = Ui.title(c, "", 10f, Theme.ON_ACCENT)
        protoView.letterSpacing = 0.12f
        protoView.gravity = Gravity.CENTER
        protoView.typeface = Theme.BLACK
        protoView.background = Theme.panel(c, Theme.ACCENT, Theme.LINE, 5f, 1.2f, 1.5f)
        protoView.setPadding(Ui.dp(c, 8f), Ui.dp(c, 3f), Ui.dp(c, 8f), Ui.dp(c, 3f))
        val plp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        plp.topMargin = Ui.dp(c, 6f)
        info.addView(protoView, plp)

        card.addView(Ui.spacer(c, 14f))
        val actions = Ui.row(c)
        card.addView(actions)
        val edit = Ui.outline(c, "编辑资料") { editProfile() }
        val copy = Ui.outline(c, "复制 ID") { copyId() }
        val a1 = LinearLayout.LayoutParams(0, Ui.dp(c, 42f), 1f)
        a1.rightMargin = Ui.dp(c, 5f)
        val a2 = LinearLayout.LayoutParams(0, Ui.dp(c, 42f), 1f)
        a2.leftMargin = Ui.dp(c, 5f)
        actions.addView(edit, a1)
        actions.addView(copy, a2)

        page.addView(Ui.spacer(c, 20f))
        page.addView(Ui.label(c, "偏好"))
        page.addView(Ui.spacer(c, 8f))

        val prefs = Ui.card(c)
        page.addView(prefs)
        addSwitch(prefs, "深色界面", "纸白与石墨之间切换", Theme.dark, Bool { v ->
            Theme.save(context, v)
            host.recreateAll()
        })
        addSwitch(prefs, "新消息通知", "锁屏和通知栏提醒", core.accounts.notifyEnabled(), Bool { v ->
            core.accounts.setNotifyEnabled(v)
        })
        addSwitch(prefs, "发送已读回执", "告诉对方你已经看过", core.accounts.sendReadReceipts(), Bool { v ->
            core.accounts.setSendReadReceipts(v)
        })
        addSwitch(prefs, "共享输入状态", "让对方看到「正在输入」", core.accounts.sendTyping(), Bool { v ->
            core.accounts.setSendTyping(v)
        })
        addSwitch(prefs, "回车即发送", "不按发送键，回车上屏直接发", core.accounts.sendOnEnter(), Bool { v ->
            core.accounts.setSendOnEnter(v)
        })

        page.addView(Ui.spacer(c, 22f))
        page.addView(Ui.label(c, "账号"))
        page.addView(Ui.spacer(c, 8f))
        val accounts = Ui.card(c)
        page.addView(accounts)
        rebuildAccounts(accounts)

        page.addView(Ui.spacer(c, 22f))
        page.addView(Ui.label(c, "关于"))
        page.addView(Ui.spacer(c, 8f))
        val about = Ui.card(c)
        page.addView(about)
        row(about, Glyph.INFO, "协议能力", if (account.isMatrix()) "Matrix" else "XMPP") {
            val d = Sheet.of(context as Activity)
                .title(if (account.isMatrix()) "Matrix 能力" else "XMPP 能力")
            d.note(core.ensureBackend(account).capabilityNote())
            d.cancelRow().show()
        }
        if (account.isMatrix()) {
            row(about, Glyph.LOCK, "加密诊断", "本机密钥与最近错误") {
                val b = core.ensureBackend(account)
                if (b is MatrixBackend) {
                    val d = Sheet.of(context as Activity).title("加密诊断")
                    d.note(b.cryptoDiagnostics())
                    d.cancelRow().show()
                }
            }
            row(about, Glyph.INFO, "运行诊断", "点击/返回的实际耗时") {
                val d = Sheet.of(context as Activity).title("运行诊断")
                d.note(Perf.report())
                d.cancelRow().show()
            }
            row(about, Glyph.LOCK, "设备验证", "接收其他客户端的验证申请") {
                val i = Intent(context, VerifyActivity::class.java)
                i.putExtra("account", account.id)
                context.startActivity(i)
            }
        }
        row(
            about, Glyph.BELL, "后台保活",
            if (core.ignoringBattery()) "已在允许名单里" else "允许后台常驻，消息才不漏"
        ) {
            if (core.ignoringBattery()) {
                Ui.notice(context as Activity, "已经在电池优化允许名单里，不需要再点")
                return@row
            }
            core.requestIgnoreBattery()
            Ui.notice(context as Activity, "已打开系统设置，请选择「允许」")
        }
        row(about, Glyph.LOCK, "版本", com.luogen.weavechat.BuildConfig.VERSION_NAME) {
            val d = Sheet.of(context as Activity).title("织语 " + com.luogen.weavechat.BuildConfig.VERSION_NAME)
            d.note(
                "Matrix 端到端加密走官方 Rust 加密核心（Olm/Megolm），XMPP 走 TLS。\n" +
                    "2.1.4 修掉 Matrix 同步里每个在线状态事件都全表扫会话、逐条写库、反复刷新的问题；去掉全部图标的软件层；" +
                    "复用头像和气泡的绘制对象，减少每帧分配；返回改为直接 finish，窗口底色与画布一致，不再黑一下。\n" +
                    "Matrix 设备验证在「我 → 设备验证」里接收和比对数字。"
            )
            d.cancelRow().show()
        }

        refresh()
    }

    private fun addSwitch(parent: LinearLayout, title: String, sub: String, def: Boolean, on: Bool) {
        val r = Ui.SwitchRow(context, title, sub, def, null)
        r.onChange { v -> on.set(v) }
        parent.addView(r)
        parent.addView(Ui.hair(context, 18f))
    }

    private fun interface Bool {
        fun set(v: Boolean)
    }

    private fun row(parent: LinearLayout, g: Glyph, title: String, value: String, click: Runnable) {
        val r = Ui.row(context)
        r.setPadding(
            Ui.dp(context, 18f), Ui.dp(context, 15f),
            Ui.dp(context, 18f), Ui.dp(context, 15f)
        )
        r.addView(Ui.icon(context, g, Theme.SUB, 18f))
        val t = Ui.title(context, title, 14.5f, Theme.INK)
        val tlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        tlp.leftMargin = Ui.dp(context, 12f)
        r.addView(t, tlp)
        val v = Ui.text(context, value, 12f, Theme.SUB)
        r.addView(v)
        Ui.tap(r, click)
        parent.addView(r)
        parent.addView(Ui.hair(context, 18f))
    }

    private fun rebuildAccounts(box: LinearLayout) {
        box.removeAllViews()
        val all = core.accounts.accounts()
        for (a in all) {
            val r = Ui.row(context)
            r.setPadding(
                Ui.dp(context, 16f), Ui.dp(context, 12f),
                Ui.dp(context, 12f), Ui.dp(context, 12f)
            )
            val av = Ui.Avatar(context)
            av.set(a.shortName())
            r.addView(av, LinearLayout.LayoutParams(Ui.dp(context, 38f), Ui.dp(context, 38f)))
            loadAvatar(av, a)
            val mid = Ui.col(context)
            val mlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            mlp.leftMargin = Ui.dp(context, 12f)
            r.addView(mid, mlp)
            mid.addView(
                Ui.title(
                    context,
                    a.shortName() + (if (a.id == account.id) " · 当前" else ""),
                    14.5f, Theme.INK
                )
            )
            val s = Ui.text(
                context,
                (if (a.isMatrix()) "Matrix" else "XMPP") + " · " + a.host(),
                11.5f, Theme.SUB
            )
            s.setPadding(0, Ui.dp(context, 3f), 0, 0)
            mid.addView(s)
            if (a.id == account.id) {
                val tag = Ui.title(context, "使用中", 10f, Theme.ON_ACCENT)
                tag.setPadding(
                    Ui.dp(context, 8f), Ui.dp(context, 4f),
                    Ui.dp(context, 8f), Ui.dp(context, 4f)
                )
                tag.typeface = Theme.BLACK
                tag.background = Theme.panel(context, Theme.ACCENT, Theme.LINE, 5f, 1.2f, 1.5f)
                r.addView(tag)
            }
            Ui.press(r) {
                if (a.id != account.id) {
                    core.accounts.setCurrent(a.id)
                    core.connect(a)
                    account = a
                    host.onSwitched(a)
                }
            }
            box.addView(r)
            box.addView(Ui.hair(context, 18f))

            val util = Ui.row(context)
            util.setPadding(
                Ui.dp(context, 16f), 0,
                Ui.dp(context, 12f), Ui.dp(context, 10f)
            )
            val out = Ui.text(context, "退出这个账号", 12f, Theme.DANGER)
            out.setPadding(0, Ui.dp(context, 4f), 0, Ui.dp(context, 4f))
            Ui.tap(out) { confirmLogout(a) }
            util.addView(out)
            box.addView(util)
        }
        val add = Ui.row(context)
        add.setPadding(
            Ui.dp(context, 16f), Ui.dp(context, 14f),
            Ui.dp(context, 16f), Ui.dp(context, 14f)
        )
        add.addView(Ui.icon(context, Glyph.PLUS, Theme.INK, 18f))
        val label = Ui.title(context, "添加另一个账号", 14.5f, Theme.INK)
        label.typeface = Theme.BOLD
        val llp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        llp.leftMargin = Ui.dp(context, 10f)
        add.addView(label, llp)
        Ui.tap(add) {
            val i = Intent(context, SignInActivity::class.java)
            i.putExtra("add", true)
            context.startActivity(i)
        }
        box.addView(add)
    }

    private fun confirmLogout(a: Account) {
        Sheet.of(context as Activity).title("退出 " + a.shortName())
            .note("只清本机登录状态，服务器消息不受影响。")
            .danger(Glyph.EXIT, "确定退出") {
                core.logout(a)
                core.accounts.remove(a.id)
                core.syncLinkService()
                host.onLoggedOut()
            }.cancelRow().show()
    }

    private fun loadAvatar(view: Ui.Avatar, a: Account) {
        val url = a.avatarUrl
        if (url.isEmpty()) {
            view.bitmap(null)
            return
        }
        val hit = ImageCache.get(context).peek(url)
        if (hit != null) {
            view.bitmap(hit)
            return
        }
        view.bitmap(null)
        val key = a.id + "|" + url
        view.tag = key
        core.ensureBackend(a)
        ImageCache.get(context).load(a.id, url) { bmp ->
            if (bmp != null && key == view.tag) view.bitmap(bmp)
        }
    }

    fun refreshProfile() {
        refresh()
    }

    private fun refresh() {
        big.set(account.shortName())
        loadAvatar(big, account)
        nameView.text = if (account.displayName.isEmpty()) account.shortName() else account.displayName
        idView.text = if (account.userId.isEmpty()) account.username + "@" + account.host() else account.userId
        protoView.text = if (account.isMatrix()) "MATRIX" else "XMPP"
    }

    private fun copyId() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val id = if (account.userId.isEmpty()) account.username + "@" + account.host() else account.userId
        cm?.setPrimaryClip(ClipData.newPlainText("id", id))
        Ui.notice(context as Activity, "ID 已复制")
    }

    private fun editProfile() {
        val act = context as Activity
        val box = Ui.col(context)
        box.setPadding(Ui.dp(context, 20f), 0, Ui.dp(context, 20f), Ui.dp(context, 4f))
        val nick = Ui.field(context, "昵称", "显示给别人看的名字")
        nick.setText(account.displayName)
        box.addView(nick.box)
        val av = Ui.text(context, "顺手换一张头像（从相册选）", 12f, Theme.ACCENT)
        av.setPadding(0, Ui.dp(context, 14f), 0, Ui.dp(context, 14f))
        Ui.tap(av) {
            val i = Intent(Intent.ACTION_GET_CONTENT)
            i.type = "image/*"
            act.startActivityForResult(i, 2001)
        }
        box.addView(av)
        val s = Sheet.of(act).title("编辑资料").custom(box)
        s.item(Glyph.CHECK, "保存昵称", Theme.ACCENT) {
            val n = nick.value()
            if (n.isEmpty()) {
                Ui.notice(act, "昵称不能空着")
                return@item
            }
            core.ensureBackend(account).updateProfile(n, null, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    // updateProfile 的回调在网络线程，直接改 UI / recreate 会崩或闪。
                    act.runOnUiThread {
                        account.displayName = n
                        core.accounts.save(account)
                        host.recreateAll()
                    }
                }

                override fun onErr(message: String) {
                    act.runOnUiThread { Ui.notice(act, "改名失败：$message") }
                }
            })
        }
        s.cancelRow().show()
    }

    /** Inbox 把选好的图交回来，这里上传头像 */
    fun onPicked(uri: Uri?) {
        if (uri == null) return
        val act = context as Activity
        Thread {
            try {
                val input = act.contentResolver.openInputStream(uri)
                if (input == null) {
                    act.runOnUiThread { Ui.notice(act, "图片读不出来") }
                    return@Thread
                }
                val f = File(act.cacheDir, "avatar_" + System.currentTimeMillis() + ".jpg")
                FileOutputStream(f).use { out ->
                    input.use { inp ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                core.ensureBackend(account).updateProfile(
                    if (account.displayName.isEmpty()) account.shortName() else account.displayName,
                    f,
                    object : ChatBackend.Callback<String> {
                        override fun onOk(value: String) {
                            act.runOnUiThread {
                                Ui.notice(act, "头像已更新")
                                host.recreateAll()
                            }
                        }

                        override fun onErr(message: String) {
                            act.runOnUiThread { Ui.notice(act, "头像没传上去：$message") }
                        }
                    }
                )
            } catch (_: Exception) {
                act.runOnUiThread { Ui.notice(act, "图片读不出来") }
            }
        }.start()
    }
}
