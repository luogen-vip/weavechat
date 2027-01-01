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
import com.luogen.weavechat.core.FavoriteStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 收藏中心：所有会话收藏过的消息集中在这里，按收藏时间倒序。 */
class FavoriteActivity : Activity() {
    private lateinit var core: Core
    private var account: Account? = null
    private lateinit var list: LinearLayout
    private var query = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        account = core.accounts.get(intent.getStringExtra("account") ?: "")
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
        head.addView(Ui.title(this, "收藏中心", 23f, Theme.INK))
        col.addView(head)
        col.addView(Ui.text(this, "收藏时的消息快照；原消息被撤回或删除，这里仍然保留。点一条回到原聊天。", 11f, Theme.SUB))
        val search = Ui.field(this, "搜索收藏", "文字、发送者、聊天名字")
        search.edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(x: android.text.Editable?) {
                query = x?.toString()?.trim().orEmpty()
                load()
            }
        })
        col.addView(search.box)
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
        val all = FavoriteStore.all(this).filter { it.accountId == acc.id }
        val q = query.lowercase()
        val items = if (q.isEmpty()) all else all.filter {
            it.body.lowercase().contains(q) || it.sender.lowercase().contains(q) || it.sessionName.lowercase().contains(q)
        }
        if (items.isEmpty()) {
            val e = Ui.text(this, if (q.isEmpty()) "还没有收藏消息。长按任意消息 → 收藏这条消息。" else "没有匹配的收藏", 12f, Theme.SUB)
            e.gravity = Gravity.CENTER
            e.setPadding(0, Ui.dp(this, 32f), 0, 0)
            list.addView(e)
            return
        }
        for (item in items) {
            val card = Ui.col(this)
            card.setPadding(Ui.dp(this, 12f), Ui.dp(this, 10f), Ui.dp(this, 12f), Ui.dp(this, 10f))
            card.background = Theme.panel(this, Theme.SURF, Theme.LINE, 12f, 1.2f, 2f)
            val top = Ui.row(this)
            top.gravity = Gravity.CENTER_VERTICAL
            val name = Ui.title(this, item.sessionName.ifEmpty { item.peerId }, 12.5f, Theme.INK)
            top.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val kind = Ui.mono(this, kindLabel(item.kind), 9f, Theme.ACCENT)
            top.addView(kind)
            card.addView(top)
            val body = Ui.text(this, preview(item), 13f, Theme.INK)
            body.setPadding(0, Ui.dp(this, 5f), 0, Ui.dp(this, 3f))
            body.maxLines = 5
            card.addView(body)
            val meta = Ui.mono(this,
                "收藏于 " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(item.savedAt)) +
                    " · 原消息 " + SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(item.ts)) +
                    (if (item.sender.isEmpty()) "" else " · " + item.sender),
                8.8f, Theme.SUB)
            card.addView(meta)
            card.setOnClickListener { open(item) }
            card.setOnLongClickListener {
                Sheet.of(this).title("这条收藏")
                    .note(preview(item))
                    .danger(Glyph.TRASH, "取消收藏") {
                        FavoriteStore.remove(this, acc.id, item.msgKey)
                        load()
                    }.cancelRow().show()
                true
            }
            list.addView(card)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = Ui.dp(this, 8f)
            card.layoutParams = lp
        }
    }

    private fun kindLabel(k: String): String = when (k) {
        "image" -> "图片"; "video" -> "视频"; "audio" -> "语音"; "file" -> "文件"
        "poll" -> "投票"; "card" -> "名片"; "location" -> "位置"; "sticker" -> "贴纸"
        else -> "文字"
    }

    private fun preview(it: FavoriteStore.Item): String {
        val body = it.body.ifEmpty { "[${kindLabel(it.kind)}]" }
        return when (it.kind) {
            "image" -> "[图片] " + body
            "video" -> "[视频] " + body
            "audio" -> "[语音] " + body
            "file" -> "[文件] " + body
            "location" -> "[位置] " + body
            "poll" -> "[投票] " + body
            "card" -> "[名片] " + body
            else -> body
        }
    }

    private fun open(it: FavoriteStore.Item) {
        val acc = account ?: return
        val i = Intent(this, ThreadActivity::class.java)
        i.putExtra("account", acc.id)
        i.putExtra("peer", it.peerId)
        i.putExtra("name", it.sessionName)
        i.putExtra("kind", "chat")
        i.putExtra("msgId", it.msgKey)
        i.putExtra("jumpTs", it.ts)
        startActivity(i)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 弹层优先：返回键先关弹层，再返回上一页。
        if (Sheet.closeTop(this)) return
        super.onBackPressed()
    }
}
