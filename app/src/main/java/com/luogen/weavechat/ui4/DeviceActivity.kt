package com.luogen.weavechat.ui4

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.proto.MatrixBackend
import org.json.JSONArray
import org.json.JSONObject

/** 所有登录设备：改名、发送验证、删除。Matrix 的 /devices 是服务器真数据。 */
class DeviceActivity : Activity() {

    private lateinit var core: Core
    private var account: Account? = null
    private lateinit var backend: MatrixBackend
    private lateinit var body: LinearLayout
    private var arr: JSONArray = JSONArray()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        account = core.accounts.get(intent.getStringExtra("account") ?: "")
        val cb = account?.let { core.backend(it.id) }
        if (cb !is MatrixBackend) {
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
        head.addView(Ui.title(this, "设备管理", 23f, Theme.INK))
        col.addView(head)

        val note = Ui.text(
            this,
            "下面是这个账号在服务器上登录过的全部设备。可以给某台设备发验证、改名称，或删除不再使用的设备。",
            12.5f, Theme.SUB
        )
        note.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        note.setPadding(0, Ui.dp(this, 10f), 0, Ui.dp(this, 8f))
        col.addView(note)
        col.addView(Ui.mono(this, "本机 " + (account?.deviceId ?: "—"), 11f, Theme.SUB))

        val refresh = Ui.title(this, "刷新", 13f, Theme.ACCENT)
        refresh.setPadding(0, Ui.dp(this, 14f), 0, Ui.dp(this, 6f))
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
        body.addView(Ui.text(this, "正在读取设备…", 12f, Theme.SUB))
        backend.devices(object : ChatBackend.Callback<JSONArray> {
            override fun onOk(value: JSONArray) {
                runOnUiThread {
                    arr = value
                    render()
                }
            }

            override fun onErr(message: String) {
                runOnUiThread {
                    body.removeAllViews()
                    body.addView(Ui.text(this@DeviceActivity, "读取失败：" + message, 12f, Theme.DANGER))
                }
            }
        })
    }

    private fun render() {
        body.removeAllViews()
        if (arr.length() == 0) {
            body.addView(Ui.text(this, "服务器没有返回设备。", 12f, Theme.SUB))
            return
        }
        val me = account?.deviceId.orEmpty()
        val trust = backend.deviceTrust(account?.userId.orEmpty())
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            val id = d.optString("device_id")
            val name = d.optString("display_name").ifEmpty { "未命名设备" }
            val current = id == me
            val card = Ui.card(this)
            val top = Ui.row(this)
            top.gravity = Gravity.CENTER_VERTICAL
            val title = Ui.title(this, name, 14.5f, Theme.INK)
            title.typeface = Theme.BOLD
            top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (current) {
                val tag = Ui.mono(this, "本机", 10f, Theme.ON_ACCENT)
                tag.setPadding(Ui.dp(this, 7f), Ui.dp(this, 3f), Ui.dp(this, 7f), Ui.dp(this, 3f))
                tag.background = Theme.panel(this, Theme.ACCENT, Theme.ACCENT, 8f, 0f, 1f)
                top.addView(tag)
            }
            val ok = trust[id] == true
            val state = Ui.mono(this, if (ok) "已验证" else "未验证", 10f, if (ok) Theme.ACCENT else Theme.SUB)
            state.setPadding(Ui.dp(this, 7f), Ui.dp(this, 3f), Ui.dp(this, 7f), Ui.dp(this, 3f))
            state.background = Theme.panel(
                this,
                if (ok) Theme.ACCENT_SOFT else Theme.SURF,
                if (ok) Theme.ACCENT else Theme.LINE, 8f, 1f, 1f
            )
            val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            slp.leftMargin = Ui.dp(this, 5f)
            top.addView(state, slp)
            card.addView(top)
            val meta = Ui.mono(
                this,
                "设备类型  " + deviceKindLabel(name, current) + "\n" +
                    "设备 ID  " + id + "\n" +
                    "最近活跃  " + timeText(d.optLong("last_seen_ts", 0L)) +
                    (if (d.optString("last_seen_ip").isNotEmpty()) "\n最近 IP  " + d.optString("last_seen_ip") else ""),
                10.5f, Theme.SUB
            )
            meta.setPadding(0, Ui.dp(this, 5f), 0, Ui.dp(this, 8f))
            card.addView(meta)

            val actions = Ui.row(this)
            val verify = Ui.pill(this, if (current) "验证本机" else "发送验证", false, null)
            verify.setOnClickListener {
                if (current) {
                    Ui.notice(this, "本机验证请在别的客户端发起，然后在「设备验证」里接受")
                } else {
                    verify.isEnabled = false
                    verify.text = "发送中…"
                    backend.requestDeviceVerification(account!!.userId, id, object : ChatBackend.Callback<String> {
                        override fun onOk(value: String) {
                            runOnUiThread {
                                verify.isEnabled = true
                                verify.text = "发送验证"
                                Ui.notice(this@DeviceActivity, "验证请求已发送，双方到「设备验证」比对三组数字")
                            }
                        }

                        override fun onErr(message: String) {
                            runOnUiThread {
                                verify.isEnabled = true
                                verify.text = "发送验证"
                                Ui.notice(this@DeviceActivity, "发送失败：" + message)
                            }
                        }
                    })
                }
            }
            actions.addView(verify)
            val rename = Ui.pill(this, "改名", false, null)
            rename.setOnClickListener { renameDevice(id, name) }
            val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 32f))
            rlp.leftMargin = Ui.dp(this, 6f)
            actions.addView(rename, rlp)
            if (!current) {
                val del = Ui.pill(this, "删除", false, null)
                del.setTextColor(Theme.DANGER)
                del.setOnClickListener { deleteDevice(id, name) }
                val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 32f))
                dlp.leftMargin = Ui.dp(this, 6f)
                actions.addView(del, dlp)
            }
            card.addView(actions)
            val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clp.bottomMargin = Ui.dp(this, 10f)
            body.addView(card, clp)
        }
    }

    /**
     * Matrix 的 /devices 只保证 display_name，不提供机型字段。能确定的：
     * 本机直接读 Build；其他设备按 display_name 里常见的客户端/平台字样判断；
     * 判断不了就明确写“其他/未知设备”，不猜成手机。
     */
    private fun deviceKindLabel(name: String, current: Boolean): String {
        if (current) {
            val type = if (resources.configuration.smallestScreenWidthDp >= 600) "平板" else "手机"
            val maker = android.os.Build.MANUFACTURER.orEmpty().trim()
            val model = android.os.Build.MODEL.orEmpty().trim()
            val hw = listOf(maker, model).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { "Android 设备" }
            return "本机 · Android $type · $hw"
        }
        val n = name.lowercase()
        val desktop = listOf("desktop", "web", "linux", "windows", "macos", "mac os", "电脑", "笔记本", "element web", "cinny")
        val phone = listOf("android", "iphone", "ipad", "mobile", "phone", "手机", "平板", "fluffychat", "element", "gomuks", "nheko")
        return when {
            desktop.any { n.contains(it) } -> "电脑（按设备名称识别）"
            phone.any { n.contains(it) } -> "手机/平板（按设备名称识别）"
            else -> "其他/未知设备（服务器未提供机型）"
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 改名/删除弹层打开时，返回键先关弹层，不能直接退回「我」页。
        if (Sheet.closeTop(this)) return
        super.onBackPressed()
    }

    private fun renameDevice(id: String, old: String) {        val sh = Sheet.of(this).title("修改设备名称")
        val f = Ui.field(this, "设备名称", "例如：我的荣耀手机")
        f.edit.setText(old)
        sh.custom(f.box)
        sh.item(Glyph.EDIT, "保存", Theme.ACCENT) {
            val name = f.value().trim()
            if (name.isEmpty()) {
                Ui.notice(this, "名称不能为空")
                return@item
            }
            sh.dismiss()
            backend.renameDevice(id, name, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    runOnUiThread { Ui.notice(this@DeviceActivity, "设备名称已更新"); load() }
                }

                override fun onErr(message: String) {
                    runOnUiThread { Ui.notice(this@DeviceActivity, "改名失败：" + message) }
                }
            })
        }
        sh.cancelRow().show()
    }

    private fun deleteDevice(id: String, name: String) {
        val sh = Sheet.of(this).title("删除设备")
        sh.note("删除后这台设备会退出登录，不能再收发这个账号的消息。服务器可能要求再次验证密码。")
        sh.danger(Glyph.TRASH, "删除 " + name) {
            sh.dismiss()
            backend.deleteDevice(id, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    runOnUiThread { Ui.notice(this@DeviceActivity, "设备已删除"); load() }
                }

                override fun onErr(message: String) {
                    runOnUiThread {
                        Ui.notice(this@DeviceActivity, "删除失败：" + message + "；如果服务器要求密码，请到账号网页管理里删除")
                    }
                }
            })
        }
        sh.cancelRow().show()
    }

    private fun timeText(ts: Long): String {
        if (ts <= 0L) return "未知"
        return android.text.format.DateFormat.format("yyyy-MM-dd HH:mm", ts).toString()
    }
}
