package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.luogen.weavechat.lan.LanChat
import java.util.UUID

/** 附近设备：局域网自动发现 + 设备直连连接码。 */
class NearbyActivity : Activity(), LanChat.Listener {

    private lateinit var list: LinearLayout
    private lateinit var state: android.widget.TextView
    private var started = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        setContentView(build())
        LanChat.addListener(this)
        started = LanChat.start(this)
        if (!started) Ui.notice(this, "局域网服务启动失败，仍可使用设备直连输入地址")
        refresh()
    }

    private fun build(): View {
        val root = FrameLayout(this)
        root.background = Theme.canvas()
        val sc = ScrollView(this)
        sc.isFillViewport = true
        val col = Ui.col(this)
        col.setPadding(Ui.dp(this, 18f), Ui.dp(this, 26f), Ui.dp(this, 18f), Ui.dp(this, 30f))

        val head = Ui.row(this)
        head.gravity = Gravity.CENTER_VERTICAL
        val back = Ui.title(this, "←", 24f, Theme.INK)
        back.setPadding(Ui.dp(this, 2f), 0, Ui.dp(this, 12f), 0)
        Ui.tap(back) { finish() }
        head.addView(back)
        head.addView(Ui.title(this, "附近设备", 23f, Theme.INK))
        col.addView(head)

        val note = Ui.text(
            this,
            "同一个 Wi-Fi / 热点下会自动发现设备，点一台就能发文字、图片、视频和文件；" +
                "不在同一个局域网时，用「设备直连」输入对方地址和 6 位连接码。直连不经过 XMPP/Matrix 服务器。",
            12f, Theme.SUB
        )
        note.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        note.setPadding(0, Ui.dp(this, 10f), 0, Ui.dp(this, 8f))
        col.addView(note)

        state = Ui.mono(this, "", 10f, Theme.SUB)
        col.addView(state)

        val direct = Ui.primary(this, "设备直连（连接码）", Runnable { directMenu() })
        val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 44f))
        dlp.topMargin = Ui.dp(this, 12f)
        col.addView(direct, dlp)

        list = Ui.col(this)
        val llp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        llp.topMargin = Ui.dp(this, 8f)
        col.addView(list, llp)
        sc.addView(col)
        root.addView(sc, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return root
    }

    private fun refresh() {
        if (!::state.isInitialized) return
        val ips = LanChat.localAddresses()
        state.text = "本机端口 " + LanChat.localPort() +
            (if (ips.isEmpty()) "" else " · " + ips.joinToString(" / ") + ":" + LanChat.localPort())
        list.removeAllViews()
        val ps = LanChat.peers()
        if (ps.isEmpty()) {
            val e = Ui.text(this, if (started) "正在搜索附近设备…\n也可以点上面的设备直连，用连接码配对。" else "局域网服务未启动", 12f, Theme.SUB)
            e.gravity = Gravity.CENTER
            e.setPadding(0, Ui.dp(this, 30f), 0, 0)
            list.addView(e)
            return
        }
        for (p in ps) {
            val card = Ui.card(this)
            val row = Ui.row(this)
            row.gravity = Gravity.CENTER_VERTICAL
            val av = Ui.Avatar(this)
            av.set(p.name.take(1).ifEmpty { "近" })
            row.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))
            val mid = Ui.col(this)
            val n = Ui.title(this, p.name, 14f, Theme.INK)
            n.typeface = Theme.BOLD
            mid.addView(n)
            val sub = Ui.mono(
                this,
                (if (p.direct) "设备直连" else "局域网") + " · " + p.host + ":" + p.port,
                9f, Theme.SUB
            )
            mid.addView(sub)
            row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val go = Ui.text(this, "聊天", 11f, Theme.ACCENT)
            go.typeface = Theme.BOLD
            row.addView(go)
            card.addView(row)
            card.setOnClickListener { openThread(p) }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = Ui.dp(this, 9f)
            list.addView(card, lp)
        }
    }

    private fun directMenu() {
        val sh = Sheet.of(this).title("设备直连")
        sh.note(
            "两台设备都能访问对方地址时可用（同一 Wi-Fi、手机热点，或对方有可直连的 IP）。" +
                "这不是账号登录，不依赖 XMPP/Matrix；连接码只用于这次直连。"
        )
        sh.item(Glyph.USERS, "让对方连我（生成连接码）", Theme.ACCENT) {
            sh.dismiss()
            host()
        }
        sh.item(Glyph.SEND, "连接对方（输入地址/连接码）", Theme.INK) {
            sh.dismiss()
            connect()
        }
        sh.cancelRow().show()
    }

    private fun host() {
        val pin = (100000 + (Math.random() * 900000).toInt()).toString()
        val info = LanChat.hostDirect(pin)
        if (info == null) {
            Ui.notice(this, "无法启动直连服务，请确认没有其他程序占用网络端口")
            return
        }
        val sh = Sheet.of(this).title("让对方连我")
        sh.note(
            "把下面这组信息发给对方：\n\n" +
                "地址：" + (info.addresses.ifEmpty { listOf("（没有检测到局域网地址）") }.joinToString(" 或 ")) +
                "\n端口：" + info.port + "\n连接码：" + info.pin +
                "\n\n保持这个页面打开，对方连接后会出现在「附近设备」里。"
        )
        sh.item(Glyph.CHECK, "复制连接信息", Theme.ACCENT) {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText(
                "weavechat-direct",
                "织语设备直连\n地址：" + info.addresses.joinToString(",") +
                    "\n端口：" + info.port + "\n连接码：" + info.pin
            ))
            Ui.notice(this, "已复制，发给对方即可")
        }
        sh.item(Glyph.CLOSE, "关闭等待", Theme.SUB) {
            LanChat.stopDirect()
            sh.dismiss()
        }
        sh.cancelRow().show()
    }

    private fun connect() {
        val sh = Sheet.of(this).title("连接对方")
        val addr = Ui.field(this, "对方地址", "例如 192.168.1.23 或 2001:db8::1")
        val port = Ui.field(this, "端口", "例如 45871")
        val pin = Ui.field(this, "6 位连接码", "对方页面上显示的数字")
        sh.custom(addr.box)
        sh.custom(port.box)
        sh.custom(pin.box)
        sh.item(Glyph.CHECK, "连接", Theme.ACCENT) {
            var host = addr.value().trim()
            var p = port.value().trim().toIntOrNull() ?: 0
            // 允许对方直接粘贴 “192.168.1.23:45871” 这种整体地址。
            if (host.contains(':') && !host.contains("::")) {
                val a = host.substringBeforeLast(':')
                val b = host.substringAfterLast(':').toIntOrNull()
                if (b != null) { host = a; p = b }
            }
            val code = pin.value().trim()
            if (host.isEmpty() || p !in 1..65535 || code.length < 4) {
                Ui.notice(this, "地址、端口、连接码都要填对")
                return@item
            }
            sh.dismiss()
            Ui.notice(this, "正在连接…")
            Thread({
                val peer = LanChat.connectDirect(host, p, code)
                runOnUiThread {
                    if (peer == null) {
                        Ui.notice(this, "连接失败：地址/端口不可达，或连接码不对")
                    } else {
                        Ui.notice(this, "已连接 " + peer.name)
                        openThread(peer)
                    }
                }
            }, "lan-connect").start()
        }
        sh.cancelRow().show()
    }

    private fun openThread(p: LanChat.Peer) {
        val i = Intent(this, NearbyThreadActivity::class.java)
        i.putExtra("id", p.id)
        i.putExtra("name", p.name)
        i.putExtra("host", p.host)
        i.putExtra("port", p.port)
        i.putExtra("pin", p.pin)
        i.putExtra("direct", p.direct)
        startActivity(i)
    }

    override fun onPeersChanged() {
        runOnUiThread { refresh() }
    }

    override fun onLanMessage(m: LanChat.Message) {
        // 列表页不显示消息内容；进入会话后由会话页自己刷新。
    }

    override fun onDestroy() {
        LanChat.removeListener(this)
        // 离开页面就停止“等待直连”，不要把局域网自动发现端口永久锁成要连接码。
        LanChat.stopDirect()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (Sheet.closeTop(this)) return
        super.onBackPressed()
    }
}
