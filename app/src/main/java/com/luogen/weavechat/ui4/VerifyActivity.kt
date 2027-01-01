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
import com.luogen.weavechat.util.Fmt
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
    private var wantFlow: String? = null
    private var autoOpened = false
    private var decimals: List<Int> = ArrayList()
    @Volatile private var alive = true
    private var polling = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        wantFlow = intent.getStringExtra("flow")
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
        // 页面按钮也会触发刷新；没有这个开关每点一次就多一条永不停止的轮询线程。
        if (!alive || polling) return
        polling = true
        Thread({
            try {
                val got = backend.verificationRequests()
                val dec = openFlow?.let { backend.sasDecimals(it) } ?: ArrayList()
                ui.post {
                    polling = false
                    if (!alive) return@post
                    rows.clear()
                    rows.addAll(got)
                    decimals = dec
                    // 从应用内“立即验证”进来时，直接把这个请求打开；
                    // 对方已就绪就自动接受（只对收到的请求），还没就绪就等下一次轮询。
                    // 通知里可能只有 to_device 的 transaction_id（raw:...），
                    // 真正的 flow id 要等加密库解析后才知道；这里自动落到当前收到的请求上。
                    val wf = wantFlow?.let { w ->
                        if (w.startsWith("raw:")) got.firstOrNull { it.getOrNull(5) != "1" }?.get(0) ?: w else w
                    }
                    if (!autoOpened && wf != null) {
                        val rr = got.firstOrNull { it[0] == wf }
                        if (rr != null && rr.getOrNull(4) == "1") {
                            autoOpened = true
                            openFlow = wf
                            if (rr.getOrNull(5) == "1") {
                                // 自己发起的：SAS 已经在对方接受时启动，不再调用 accept。
                                decimals = backend.sasDecimals(wf)
                                render()
                            } else {
                                Thread {
                                    try {
                                        val d = backend.acceptVerification(wf)
                                        ui.post {
                                            decimals = d ?: ArrayList()
                                            render()
                                        }
                                    } catch (e: Exception) {
                                        ui.post {
                                            openFlow = null
                                            Ui.notice(this, "接受验证失败：" + (e.message ?: "网络错误"))
                                            tick()
                                        }
                                    }
                                }.start()
                            }
                            ui.postDelayed({ tick() }, 1500)
                            return@post
                        }
                    }
                    render()
                    ui.postDelayed({ tick() }, 1500)
                }
            } catch (e: Exception) {
                ui.post {
                    polling = false
                    if (!alive) return@post
                    Ui.notice(this, "验证状态刷新失败：" + (e.message ?: "网络错误"))
                    ui.postDelayed({ tick() }, 2500)
                }
            }
        }, "verify-poll").start()
    }

    private fun render() {
        body.removeAllViews()
        if (rows.isEmpty()) {
            val card = Ui.card(this)
            val e = Ui.title(
                this,
                if (wantFlow?.startsWith("raw:") == true) "正在读取对方发来的验证请求…" else "现在没有待处理的验证申请",
                14f, Theme.INK
            )
            card.addView(e)
            val s = Ui.text(
                this,
                "在 Element / FluffyChat 等客户端里对这台设备发起验证，这里会自动出现。已取消、过期或完成的请求会留在下面的历史里。",
                12f, Theme.SUB
            )
            s.setPadding(0, Ui.dp(this, 6f), 0, 0)
            card.addView(s)
            body.addView(card)
            renderHistory(HashSet())
            return
        }
        val active = HashSet<String>()
        for (r in rows) {
            val flow = r[0]
            active.add(flow)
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
                            try {
                                backend.confirmSas(flow)
                                ui.post {
                                    Ui.notice(this, "已确认，正在完成验证…")
                                    openFlow = null
                                    decimals = ArrayList()
                                    tick()
                                }
                            } catch (e: Exception) {
                                ui.post { Ui.notice(this, "确认失败：" + (e.message ?: "网络错误")) }
                            }
                        }.start()
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val no = btn("不一致 / 取消", Theme.DANGER) {
                        Thread {
                            try {
                                backend.cancelVerification(flow)
                            } catch (e: Exception) {
                                ui.post { Ui.notice(this, "取消失败：" + (e.message ?: "网络错误")) }
                            }
                        }.start()
                        openFlow = null
                        decimals = ArrayList()
                        tick()
                    }
                    val np = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    np.leftMargin = Ui.dp(this, 8f)
                    act.addView(no, np)
                    card.addView(act)
                } else {
                    val wait = Ui.text(
                        this,
                        "已接受。按 Matrix SAS 规范，下一步等发起方发来 m.key.verification.start，" +
                            "双方才会出现同一组三位数字；如果一直停在这里，让对方在 Element/FluffyChat 里重新发起一次。",
                        12f, Theme.SUB
                    )
                    wait.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 8f))
                    card.addView(wait)
                    card.addView(btn("取消这次验证", Theme.DANGER) {
                        Thread {
                            try {
                                backend.cancelVerification(flow)
                            } catch (e: Exception) {
                                ui.post { Ui.notice(this, "取消失败：" + (e.message ?: "网络错误")) }
                            }
                        }.start()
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
                        try {
                            val d = backend.acceptVerification(flow)
                            ui.post {
                                decimals = d ?: ArrayList()
                                render()
                            }
                        } catch (e: Exception) {
                            ui.post {
                                openFlow = null
                                Ui.notice(this, "接受验证失败：" + (e.message ?: "网络错误"))
                                tick()
                            }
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
        renderHistory(active)
    }

    /** 所有对本机发起过的验证：已取消/过期/完成也要留痕，未过期的还能继续验证。 */
    private fun renderHistory(active: HashSet<String>) {
        val acct = account ?: return
        val hist = core.verifyLog.history(acct.id)
        val shown = hist.filter { !active.contains(it.flowId) }
        if (shown.isEmpty()) return
        val title = Ui.title(this, "验证历史", 13f, Theme.INK)
        title.setPadding(0, Ui.dp(this, 12f), 0, Ui.dp(this, 8f))
        body.addView(title)
        for (e in shown) {
            val card = Ui.card(this)
            val who = Ui.title(
                this,
                (if (e.userId.isBlank()) "未知用户" else e.userId) + (if (e.weStarted) " · 我发起" else " · 对方发起"),
                13f, Theme.INK
            )
            card.addView(who)
            val whenText = if (e.firstSeen > 0) Fmt.listTime(e.firstSeen) else "时间未知"
            val state = when (e.status) {
                "done" -> "已完成"
                "cancelled" -> "已取消"
                "expired" -> "已过期"
                else -> "待处理/已失效"
            }
            val meta = Ui.mono(
                this,
                "设备 " + (if (e.deviceId.isBlank()) "未知" else e.deviceId) +
                    "\n" + whenText + " · " + state +
                    (if (e.state.isNotBlank()) "\n协议状态 " + friendly(e.state) else ""),
                11f, Theme.SUB
            )
            meta.setPadding(0, Ui.dp(this, 5f), 0, 0)
            card.addView(meta)
            val clp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            clp.bottomMargin = Ui.dp(this, 8f)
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 弹层优先：返回键先关弹层，再返回上一页。
        if (Sheet.closeTop(this)) return
        super.onBackPressed()
    }
}
