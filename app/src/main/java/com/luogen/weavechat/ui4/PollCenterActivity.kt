package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.Msg
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 投票中心：进行中的投票和历史投票分开列，点一条回到原消息直接投。 */
class PollCenterActivity : Activity() {
    private lateinit var core: Core
    private var account: Account? = null
    private var peerFilter: String = ""
    private lateinit var list: LinearLayout

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        account = core.accounts.get(intent.getStringExtra("account") ?: "")
        peerFilter = intent.getStringExtra("peer") ?: ""
        setContentView(build())
        load()
    }

    private fun build(): android.view.View {
        val root = FrameLayout(this)
        root.background = Theme.canvas()
        val col = Ui.col(this)
        col.setPadding(Ui.dp(this, 14f), Ui.dp(this, 26f), Ui.dp(this, 14f), Ui.dp(this, 20f))
        val head = Ui.row(this)
        head.gravity = Gravity.CENTER_VERTICAL
        val back = Ui.title(this, "←", 24f, Theme.INK)
        back.setPadding(Ui.dp(this, 2f), 0, Ui.dp(this, 12f), 0)
        back.setOnClickListener { finish() }
        head.addView(back)
        head.addView(Ui.title(this, if (peerFilter.isEmpty()) "投票中心" else "本会话投票", 23f, Theme.INK))
        col.addView(head)
        col.addView(Ui.text(this,
            if (peerFilter.isEmpty()) "按群聊 / 房间 / 私聊归类，每个会话再分进行中 / 已结束；点一条回到原消息投票或看结果。"
            else "只显示这个会话里的投票，分进行中 / 已结束；点一条回到原消息投票或看结果。",
            11f, Theme.SUB))
        val sc = ScrollView(this)
        list = Ui.col(this)
        sc.addView(list)
        col.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return root
    }

    private fun load() {
        val acc = account ?: return
        list.removeAllViews()
        val hits = core.db.searchMessages(acc.id, peerFilter, "", "poll", 500)
        if (hits.isEmpty()) {
            val e = Ui.text(this, "还没有投票", 12f, Theme.SUB)
            e.gravity = Gravity.CENTER
            e.setPadding(0, Ui.dp(this, 32f), 0, 0)
            list.addView(e)
            return
        }
        // 不能只按全局“进行中/已结束”堆在一起：用户找的是“那个群/这个人”的投票。
        // 先按 peerId 分组，组内再分进行中与历史；组顺序按最近一条投票时间。
        val groups = LinkedHashMap<String, MutableList<Msg>>()
        val names = HashMap<String, String>()
        val kinds = HashMap<String, String>()
        for (h in hits) {
            val k = h.msg.peerId
            groups.getOrPut(k) { ArrayList() }.add(h.msg)
            names.putIfAbsent(k, h.sessionName.ifEmpty { k })
            kinds.putIfAbsent(k, h.sessionKind)
        }
        for ((peer, msgs) in groups) {
            val nm = names[peer].orEmpty().ifEmpty { peer }
            val kind = if (kinds[peer] == "group") "群聊/房间" else "私聊"
            val gh = Ui.title(this, nm + "  ·  " + kind, 15f, Theme.INK)
            gh.typeface = Theme.BOLD
            gh.setPadding(Ui.dp(this, 2f), Ui.dp(this, 16f), 0, Ui.dp(this, 2f))
            list.addView(gh)
            val open = ArrayList<Pair<Msg, String>>()
            val closed = ArrayList<Pair<Msg, String>>()
            for (m in msgs) {
                val o = try { JSONObject(m.extra) } catch (_: Exception) { JSONObject() }
                if (o.optBoolean("closed", false)) closed.add(m to nm)
                else open.add(m to nm)
            }
            section("进行中 · ${open.size}", open, Theme.ACCENT, false)
            section("已结束 · ${closed.size}", closed, Theme.SUB, false)
        }
    }

    private fun section(title: String, items: List<Pair<Msg, String>>, color: Int, showSession: Boolean = true) {
        val t = Ui.title(this, title, 14f, color)
        t.setPadding(Ui.dp(this, 2f), Ui.dp(this, 12f), 0, Ui.dp(this, 5f))
        list.addView(t)
        if (items.isEmpty()) {
            val e = Ui.text(this, "没有", 11f, Theme.SUB)
            e.setPadding(Ui.dp(this, 4f), Ui.dp(this, 4f), 0, Ui.dp(this, 4f))
            list.addView(e)
            return
        }
        for ((m, session) in items) {
            val card = Ui.col(this)
            card.setPadding(Ui.dp(this, 12f), Ui.dp(this, 10f), Ui.dp(this, 12f), Ui.dp(this, 10f))
            card.background = Theme.panel(this, Theme.SURF, Theme.LINE, 12f, 1.2f, 2f)
            val row = Ui.row(this)
            row.gravity = Gravity.CENTER_VERTICAL
            row.addView(Ui.text(this, "📊", 18f, Theme.INK))
            val q = Ui.title(this, m.body.ifEmpty { "投票" }, 13f, Theme.INK)
            q.maxLines = 2
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.leftMargin = Ui.dp(this, 8f)
            row.addView(q, lp)
            card.addView(row)
            val meta = Ui.mono(this,
                (if (showSession) session.ifEmpty { m.peerId } + " · " else "") +
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(m.ts)),
                8.8f, Theme.SUB)
            meta.setPadding(0, Ui.dp(this, 5f), 0, 0)
            card.addView(meta)
            card.setOnClickListener {
                val i = Intent(this, ThreadActivity::class.java)
                i.putExtra("account", account!!.id)
                i.putExtra("peer", m.peerId)
                i.putExtra("name", session)
                i.putExtra("kind", "chat")
                i.putExtra("msgId", m.msgId.ifEmpty { m.localId })
                i.putExtra("jumpTs", m.ts)
                startActivity(i)
            }
            list.addView(card)
            val lp2 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp2.bottomMargin = Ui.dp(this, 8f)
            card.layoutParams = lp2
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 弹层优先：返回键先关弹层，再返回上一页。
        if (Sheet.closeTop(this)) return
        super.onBackPressed()
    }
}
