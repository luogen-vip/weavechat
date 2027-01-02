package com.luogen.weavechat.ui4

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.proto.XmppBackend

/**
 * XMPP OMEMO 设备管理。
 *
 * 与 Matrix 的 /devices 不同，OMEMO 设备列表是账号在服务器 PEP 上发布的 bundle 列表：
 * - 能真实读取设备 ID 和指纹；
 * - OMEMO 协议没有“单台设备改名/删除”的标准接口，所以改名只保存在本机备注；
 * - 唯一能真实清理的是“清空整个设备列表并只重新发布本机”，必须明确警告。
 */
class XmppDeviceActivity : Activity() {

    private lateinit var core: Core
    private var account: Account? = null
    private lateinit var backend: XmppBackend
    private lateinit var body: LinearLayout

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        account = core.accounts.get(intent.getStringExtra("account") ?: "")
        val cb = account?.let { core.backend(it.id) }
        if (cb !is XmppBackend) {
            finish()
            return
        }
        backend = cb
        setContentView(build())
        load()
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
        head.addView(Ui.title(this, "XMPP 设备管理", 23f, Theme.INK))
        col.addView(head)

        val note = Ui.text(
            this,
            "下面是这个 XMPP 账号发布在服务器上的 OMEMO 设备。织语能真实读取设备 ID、指纹和" +
                "本机标记；OMEMO 没有给单台设备改名或单独删除的标准接口，所以“备注”只保存在本机。",
            12.5f, Theme.SUB
        )
        note.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        note.setPadding(0, Ui.dp(this, 10f), 0, Ui.dp(this, 8f))
        col.addView(note)

        val refresh = Ui.title(this, "刷新设备列表", 13f, Theme.ACCENT)
        refresh.setPadding(0, Ui.dp(this, 12f), 0, Ui.dp(this, 6f))
        Ui.tap(refresh) { load() }
        col.addView(refresh)

        body = Ui.col(this)
        col.addView(body)
        sc.addView(col)
        root.addView(sc, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return root
    }

    private fun load() {
        body.removeAllViews()
        body.addView(Ui.text(this, "正在读取 OMEMO 设备…", 12f, Theme.SUB))
        backend.omemoDevices(object : ChatBackend.Callback<List<Array<String>>> {
            override fun onOk(value: List<Array<String>>) {
                runOnUiThread { render(value) }
            }

            override fun onErr(message: String) {
                runOnUiThread {
                    body.removeAllViews()
                    body.addView(Ui.text(this@XmppDeviceActivity, "读取失败：" + message, 12f, Theme.DANGER))
                }
            }
        })
    }

    private fun render(rows: List<Array<String>>) {
        body.removeAllViews()
        if (rows.isEmpty()) {
            body.addView(Ui.text(this, "服务器没有返回 OMEMO 设备。", 12f, Theme.SUB))
            return
        }
        for (row in rows) {
            val id = row.getOrNull(0).orEmpty()
            val fp = row.getOrNull(1).orEmpty()
            val own = row.getOrNull(2) == "1"
            val label = row.getOrNull(3).orEmpty()
            val card = Ui.card(this)
            val top = Ui.row(this)
            top.gravity = Gravity.CENTER_VERTICAL
            val title = Ui.title(
                this,
                if (label.isNotEmpty()) label else if (own) "本机设备" else "XMPP 设备 " + id,
                14.5f, Theme.INK
            )
            title.typeface = Theme.BOLD
            top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (own) {
                val tag = Ui.mono(this, "本机", 10f, Theme.ON_ACCENT)
                tag.setPadding(Ui.dp(this, 7f), Ui.dp(this, 3f), Ui.dp(this, 7f), Ui.dp(this, 3f))
                tag.background = Theme.panel(this, Theme.ACCENT, Theme.ACCENT, 8f, 0f, 1f)
                top.addView(tag)
            }
            card.addView(top)
            val meta = Ui.mono(
                this,
                "设备 ID  " + id + "\n" +
                    "指纹  " + (if (fp.isEmpty()) "服务器没有返回" else fp) + "\n" +
                    "信任  本应用当前自动信任所有 OMEMO 设备",
                10.5f, Theme.SUB
            )
            meta.setPadding(0, Ui.dp(this, 5f), 0, Ui.dp(this, 8f))
            card.addView(meta)
            val actions = Ui.row(this)
            val rename = Ui.title(this, "设备备注", 12f, Theme.ACCENT)
            rename.setPadding(0, Ui.dp(this, 4f), Ui.dp(this, 18f), Ui.dp(this, 4f))
            Ui.tap(rename) { renameDevice(id.toIntOrNull() ?: 0, label) }
            actions.addView(rename)
            val copy = Ui.title(this, "复制 ID", 12f, Theme.ACCENT)
            copy.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 4f))
            Ui.tap(copy) {
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("omemo-device", id))
                Ui.notice(this, "已复制设备 ID")
            }
            actions.addView(copy)
            card.addView(actions)
            body.addView(card)
        }

        val danger = Ui.card(this)
        val t = Ui.title(this, "清理服务器设备列表", 14f, Theme.DANGER)
        t.typeface = Theme.BOLD
        danger.addView(t)
        val n = Ui.text(
            this,
            "OMEMO 不支持只删除某一台设备。点下面会清空服务器上的整套设备列表并只重新发布本机，"
                + "其他设备的旧密钥会失效，需要重新登录/重新发布。",
            11.5f, Theme.SUB
        )
        n.setLineSpacing(Ui.dp(this, 3f).toFloat(), 1f)
        n.setPadding(0, Ui.dp(this, 5f), 0, Ui.dp(this, 8f))
        danger.addView(n)
        val purge = Ui.title(this, "清空并只保留本机…", 12.5f, Theme.DANGER)
        Ui.tap(purge) {
            val sh = Sheet.of(this).title("确认清空设备列表？")
            sh.note("这会让其他所有 XMPP 设备的 OMEMO 密钥失效。只有在你确认旧设备都不用了才继续。")
            sh.item(Glyph.CLOSE, "取消", Theme.SUB) { sh.dismiss() }
            sh.item(Glyph.TRASH, "确认清空，只保留本机", Theme.DANGER) {
                sh.dismiss()
                if (backend.purgeOtherOmemoDevices()) {
                    Ui.notice(this, "正在清理并重新发布本机，稍后点刷新查看")
                    body.postDelayed({ load() }, 2500L)
                } else {
                    Ui.notice(this, "现在不能清理：账号未连接或 OMEMO 未初始化")
                }
            }
            sh.show()
        }
        danger.addView(purge)
        body.addView(danger)
    }

    private fun renameDevice(id: Int, old: String) {
        if (id <= 0) return
        val sh = Sheet.of(this).title("设备备注")
        val f = Ui.field(this, "备注（只存本机）", "例如：我的主力手机")
        f.setText(old)
        sh.custom(f.box)
        sh.note("OMEMO 没有服务器端设备名字段；这里改的只是本机显示名，不会同步给其他客户端。")
        sh.item(Glyph.CHECK, "保存备注", Theme.ACCENT) {
            backend.setOmemoLabel(id, f.value())
            sh.dismiss()
            load()
        }
        sh.cancelRow().show()
    }
}
