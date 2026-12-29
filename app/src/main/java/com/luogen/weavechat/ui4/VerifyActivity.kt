package com.luogen.weavechat.ui4

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import java.util.ArrayList

/** Matrix 设备验证：接收别的客户端发来的验证申请，走 SAS 三位数字比对。 */
class VerifyActivity : Activity() {

    private lateinit var core: Core
    private var account: Account? = null
    private lateinit var backend: MatrixBackend
    private lateinit var body: LinearLayout
    private val ui = Handler(Looper.getMainLooper())
    private val rows = ArrayList<Array<String>>()
    private var openFlow: String? = null
    private var decimals: List<Int> = ArrayList()
    @Volatile private var alive = true

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        account = core.accounts.get(intent.getStringExtra("account") ?: "")
        val cb: ChatBackend? = account?.let { core.backend(it.id) }
        if (cb !is MatrixBackend) {
            finish()
            return
        }
        backend = cb
        setContentView(build())
        tick()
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
        val t = Ui.title(this, "设备验证", 23f, Theme.INK)
        t.typeface = Theme.BLACK
        head.addView(t)
        col.addView(head)

        val note = Ui.text(
            this,
            "Matrix 的端到端加密需要确认“这台设备就是你”。别的客户端发来验证申请会出现在下面，双方看到同样的三组数字后点“一致”。",
            12.5f, Theme.SUB
        )
        note.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        note.setPadding(0, Ui.dp(this, 10f), 0, Ui.dp(this, 12f))
        col.addView(note)

        val dev = Ui.mono(this, "本机设备 ID  " + (account?.deviceId ?: "—"), 11f, Theme.SUB)
        dev.setPadding(0, 0, 0, Ui.dp(this, 14f))
        col.addView(dev)

        body = Ui.col(this)
        col.addView(body)

        val refresh = Ui.title(this, "刷新", 13f, Theme.ACCENT)
        refresh.setPadding(0, Ui.dp(this, 18f), 0, Ui.dp(this, 8f))
        Ui.tap(refresh) {
            openFlow = null
            decimals = ArrayList()
            tick()
        }
        col.addView(refresh)

        sc.addView(col)
        root.addView(
            sc,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        return root
    }

    private fun tick() {
        if (!alive) return
        Thread({
            val got = backend.verificationRequests()
            val dec = openFlow?.let { backend.sasDecimals(it) } ?: ArrayList()
            ui.post {
                if (!alive) return@post
                rows.clear()
                rows.addAll(got)
                decimals = dec
                render()
                ui.postDelayed({ tick() }, 1500)
            }
        }, "verify-poll").start()
    }

    private fun render() {
        body.removeAllViews()
        if (rows.isEmpty()) {
            val card = Ui.card(this)
            val e = Ui.title(this, "现在没有待处理的验证申请", 14f, Theme.INK)
            card.addView(e)
            val s = Ui.text(
                this,
                "在 Element / FluffyChat 等客户端里对这台设备发起验证，这里会自动出现。",
                12f, Theme.SUB
            )
            s.setPadding(0, Ui.dp(this, 6f), 0, 0)
            card.addView(s)
            body.addView(card)
            return
        }
        for (r in rows) {
            val flow = r[0]
            val card = Ui.card(this)
            val who = Ui.title(this, r[1], 14f, Theme.INK)
            who.typeface = Theme.BOLD
            card.addView(who)
            val meta = Ui.mono(
                this,
                "设备 " + r[2] + "\n状态 " + friendly(r[3]) + (if (r[4] == "1") " · 可以接受" else " · 等待对方"),
                11f, Theme.SUB
            )
            meta.setPadding(0, Ui.dp(this, 5f), 0, Ui.dp(this, 10f))
            card.addView(meta)

            if (flow == openFlow) {
                if (decimals.size >= 3) {
                    val nums = Ui.row(this)
                    for (i in 0 until 3) {
                        val n = Ui.title(this, decimals[i].toString(), 30f, Theme.INK)
                        n.typeface = Theme.BLACK
                        n.gravity = Gravity.CENTER
                        n.background = Theme.panel(this, Theme.SURF, Theme.LINE, 12f, 1.4f, 2f)
                        val lp = LinearLayout.LayoutParams(0, Ui.dp(this, 64f), 1f)
                        lp.rightMargin = Ui.dp(this, 8f)
                        nums.addView(n, lp)
                    }
                    card.addView(nums)
                    val hint = Ui.text(this, "另一台设备上也应显示同样三个数字。", 11.5f, Theme.SUB)
                    hint.setPadding(0, Ui.dp(this, 7f), 0, Ui.dp(this, 8f))
                    card.addView(hint)
                    val act = Ui.row(this)
                    act.addView(btn("三个数字一致", Theme.ACCENT) {
                        Thread {
                            backend.confirmSas(flow)
                            ui.post {
                                Ui.notice(this, "已确认，正在完成验证…")
                                openFlow = null
                                decimals = ArrayList()
                                tick()
                            }
                        }.start()
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val no = btn("不一致 / 取消", Theme.DANGER) {
                        Thread { backend.cancelVerification(flow) }.start()
                        openFlow = null
                        decimals = ArrayList()
                        tick()
                    }
                    val np = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    np.leftMargin = Ui.dp(this, 8f)
                    act.addView(no, np)
                    card.addView(act)
                } else {
                    val wait = Ui.text(this, "已接受，等对方确认…（这一步通常几秒）", 12f, Theme.SUB)
                    wait.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 8f))
                    card.addView(wait)
                    card.addView(btn("取消这次验证", Theme.DANGER) {
                        Thread { backend.cancelVerification(flow) }.start()
                        openFlow = null
                        tick()
                    })
                }
            } else {
                val b = btn(if (r[4] == "1") "接受验证" else "等待对方…", Theme.ACCENT) {
                    if (r[4] != "1") {
                        Ui.notice(this, "对方还没准备好，稍等几秒再刷新")
                        return@btn
                    }
                    openFlow = flow
                    decimals = ArrayList()
                    Thread {
                        val d = backend.acceptVerification(flow)
                        ui.post {
                            decimals = d ?: ArrayList()
                            render()
                        }
                    }.start()
                }
                if (r[4] != "1") b.alpha = 0.55f
                card.addView(b)
            }
            val clp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            clp.bottomMargin = Ui.dp(this, 10f)
            body.addView(card, clp)
        }
    }

    private fun btn(text: String, color: Int, r: Runnable): TextView {
        val b = Ui.title(this, text, 13f, if (color == Theme.ACCENT) Theme.ON_ACCENT else color)
        b.gravity = Gravity.CENTER
        b.typeface = Theme.BOLD
        b.setPadding(Ui.dp(this, 12f), Ui.dp(this, 10f), Ui.dp(this, 12f), Ui.dp(this, 10f))
        b.background = Theme.panel(this, color, color, 10f, 1.2f, 1f)
        Ui.tap(b, r)
        return b
    }

    override fun onDestroy() {
        alive = false
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        private fun friendly(s: String?): String {
            if (s == null) return "未知"
            val v = s.lowercase()
            if (v.contains("requested")) return "对方已发起"
            if (v.contains("ready")) return "已就绪"
            if (v.contains("started")) return "比对数字中"
            if (v.contains("done")) return "已完成"
            if (v.contains("cancel")) return "已取消"
            return s
        }
    }
}
