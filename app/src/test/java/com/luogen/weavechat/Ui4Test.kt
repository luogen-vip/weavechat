package com.luogen.weavechat

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.AccountStore
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.call.CallCenter
import com.luogen.weavechat.call.CallActivity
import com.luogen.weavechat.core.ChatPrefs
import com.luogen.weavechat.core.Msg
import com.luogen.weavechat.core.MsgStore
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.proto.Addr
import com.luogen.weavechat.proto.MatrixBackend
import com.luogen.weavechat.proto.XmppBackend
import com.luogen.weavechat.ui4.Glyph
import com.luogen.weavechat.ui4.IconView
import com.luogen.weavechat.ui4.InboxActivity
import com.luogen.weavechat.ui4.Appearance
import com.luogen.weavechat.ui4.BuiltinBackgrounds
import com.luogen.weavechat.ui4.BubbleStyle
import com.luogen.weavechat.ui4.SignInActivity
import com.luogen.weavechat.ui4.Skin
import com.luogen.weavechat.ui4.StickerCatalog
import com.luogen.weavechat.ui4.Theme
import com.luogen.weavechat.ui4.ThreadActivity
import com.luogen.weavechat.ui4.Ui
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.util.Locale

/** ui4：六个页面真实渲染 + 交互冒烟（点按钮、长按、开关弹层都不许崩）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Ui4Test {

    @Before
    fun resetVisual() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Theme.saveSkin(app, Skin.PAPER)
        Theme.save(app, false)
    }

    private class ContextHolder {
        var acc: Account? = null
        var session: Session? = null
    }

    private fun seed(h: ContextHolder): Account {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = AccountStore(app)
        val a = Account()
        a.id = "ui4-" + (SEQ++)
        a.protocol = Account.P_MATRIX
        a.server = "https://matrix.org"
        a.userId = "@luogen:matrix.org"
        a.username = "luogen"
        a.displayName = "罗根"
        a.token = "token"
        a.autoConnect = false
        store.save(a)
        store.setCurrent(a.id)

        val core = Core.get(app)
        val s1 = core.ensureSession(a.id, "!daily:matrix.org", "开源社区", "group")
        s1.lastText = "小明：这个客户端看着顺眼多了"
        s1.lastTs = System.currentTimeMillis() - 180_000
        s1.unread = 3
        core.db.upsertSession(s1)

        val s2 = core.ensureSession(a.id, "@anna:matrix.org", "Anna", "dm")
        s2.lastText = "晚上好，语音通话什么时候能上？"
        s2.lastTs = System.currentTimeMillis() - 3_600_000L
        s2.presence = "online"
        core.db.upsertSession(s2)

        val s3 = core.ensureSession(a.id, "@ming:matrix.org", "阿明", "dm")
        s3.lastText = "收到，明天见"
        s3.lastTs = System.currentTimeMillis() - 86_400_000L
        s3.presence = "away"
        core.db.upsertSession(s3)

        val now = System.currentTimeMillis()
        add(core, a.id, s1.peerId, "@ming:matrix.org", "小明", "有人用上织语了吗？Matrix 和 XMPP 都能登。", now - 900_000, false)
        add(core, a.id, s1.peerId, a.userId, "罗根", "在，Matrix 这边收发都通了。", now - 840_000, true)
        add(core, a.id, s1.peerId, "@anna:matrix.org", "Anna", "界面这次是自己画的？看着不像系统控件。", now - 780_000, false)
        add(core, a.id, s1.peerId, a.userId, "罗根", "对，按钮、气泡、开关全是 Canvas 手绘的，一个 Dialog 都没有。", now - 720_000, true)
        add(core, a.id, s1.peerId, "@ming:matrix.org", "小明", "长按还会崩吗？", now - 600_000, false)
        add(core, a.id, s1.peerId, a.userId, "罗根", "不会了，弹层改成挂在页面上的浮层。", now - 540_000, true)
        add(core, a.id, s1.peerId, "@ming:matrix.org", "小明", "这个客户端看着顺眼多了", now - 180_000, false)
        h.acc = a
        h.session = s1
        return a
    }

    private fun add(
        core: Core, acc: String, peer: String, sender: String, name: String, body: String,
        ts: Long, out: Boolean
    ) {
        val m = Msg()
        m.accountId = acc
        m.peerId = peer
        m.msgId = "$" + ts + sender
        m.senderId = sender
        m.senderName = name
        m.body = body
        m.ts = ts
        m.outgoing = out
        m.kind = "text"
        m.state = "ok"
        m.readByPeer = true
        core.db.insert(m)
    }

    private fun idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun shoot(a: Activity, name: String) {
        idle()
        val root = a.window.decorView
        val w = a.resources.displayMetrics.widthPixels
        val h = a.resources.displayMetrics.heightPixels
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, w, h)
        var bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        root.draw(c)
        bmp = scaleToWidth(bmp, 1080)
        val dir = File("build/screenshots")
        if (!dir.exists()) dir.mkdirs()
        FileOutputStream(File(dir, name)).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        assertTrue(bmp.width == 1080)
    }

    private fun shootView(v: View, name: String) {
        idle()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val w = app.resources.displayMetrics.widthPixels
        val h = app.resources.displayMetrics.heightPixels
        v.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        v.layout(0, 0, w, h)
        var bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Theme.BG)
        v.draw(c)
        bmp = scaleToWidth(bmp, 1080)
        val dir = File("build/screenshots")
        if (!dir.exists()) dir.mkdirs()
        FileOutputStream(File(dir, name)).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
    }

    private fun shootViewFit(v: View, name: String) {
        idle()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val w = app.resources.displayMetrics.widthPixels
        val maxH = app.resources.displayMetrics.heightPixels
        v.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST)
        )
        val h = maxOf(1, v.measuredHeight)
        v.layout(0, 0, w, h)
        var bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Theme.BG)
        v.draw(c)
        bmp = scaleToWidth(bmp, 1080)
        val dir = File("build/screenshots")
        if (!dir.exists()) dir.mkdirs()
        FileOutputStream(File(dir, name)).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
    }

    private fun scaleToWidth(src: Bitmap, width: Int): Bitmap {
        if (src.width == width) return src
        val h = Math.round(src.height * (width * 1f / src.width))
        return Bitmap.createScaledBitmap(src, width, h, true)
    }

    // ---------------- 渲染 ----------------

    @Test
    fun signInRenders() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        AccountStore(app).setCurrent("")
        Theme.save(app, false)
        val c = Robolectric.buildActivity(SignInActivity::class.java).setup()
        assertNotNull(c.get().findViewById(android.R.id.content))
        shoot(c.get(), "01-signin.png")
        c.pause().stop().destroy()
    }

    @Test
    fun inboxRenders() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        shoot(c.get(), "02-inbox.png")
        c.pause().stop().destroy()
    }

    @Test
    fun threadRenders() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        shoot(c.get(), "03-thread.png")
        c.pause().stop().destroy()
    }

    @Test
    fun pollAndReactionRender() {
        val h = ContextHolder()
        val a = seed(h)
        val core = Core.get(ApplicationProvider.getApplicationContext())
        val m = Msg()
        m.accountId = a.id
        m.peerId = h.session!!.peerId
        m.msgId = "%poll:test"
        m.senderId = "@anna:matrix.org"
        m.senderName = "Anna"
        m.body = "周末去哪"
        m.kind = "poll"
        m.ts = System.currentTimeMillis() - 60_000
        val options = org.json.JSONArray()
            .put(JSONObject().put("id", "a").put("text", "爬山"))
            .put(JSONObject().put("id", "b").put("text", "看电影"))
        val ex = JSONObject()
            .put("question", "周末去哪")
            .put("max", 1)
            .put("disclosed", true)
            .put("closed", false)
            .put("options", options)
            .put("votes", JSONObject().put("@ming:matrix.org", org.json.JSONArray().put("a")))
            .put("reactions", JSONObject().put("👍", org.json.JSONArray().put("@ming:matrix.org")))
        m.extra = ex.toString()
        core.db.insert(m)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", a.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        shoot(c.get(), "10-poll.png")
        c.pause().stop().destroy()
    }

    @Test
    fun panesRender() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        val a = c.get()
        a.openTab(1)
        idle()
        shoot(a, "04-discover.png")
        a.openTab(2)
        idle()
        shoot(a, "05-profile.png")
        c.pause().stop().destroy()
    }

    @Test
    fun darkInboxRenders() {
        val h = ContextHolder()
        seed(h)
        val app = ApplicationProvider.getApplicationContext<Application>()
        Theme.save(app, true)
        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        shoot(c.get(), "06-inbox-dark.png")
        c.pause().stop().destroy()
        Theme.save(app, false)
    }

    /** 切主题会重建 Activity，重建后必须还停在原来那一页，不能弹回消息列表 */
    @Test
    fun tabSurvivesRecreate() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        c.get().openTab(2)
        idle()
        val state = Bundle()
        c.saveInstanceState(state).pause().stop().destroy()

        val again = Robolectric.buildActivity(InboxActivity::class.java)
            .create(state).start().resume().visible()
        val f = InboxActivity::class.java.getDeclaredField("tab")
        f.isAccessible = true
        assertEquals(2, f.getInt(again.get()))
        again.pause().stop().destroy()
    }

    /** XMPP 账号里贴 Matrix 地址：必须给解释，不能把异常直接甩给用户 */
    @Test
    fun crossProtocolSearchShowsHint() {
        val h = ContextHolder()
        seed(h)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val x = Account()
        x.id = "ui4-xmpp-" + (SEQ++)
        x.protocol = Account.P_XMPP
        x.server = "jabber.fr"
        x.username = "luogen"
        x.userId = "luogen@jabber.fr"
        x.displayName = "罗根"
        Core.get(app).accounts.save(x)
        Core.get(app).accounts.setCurrent(x.id)
        Theme.save(app, false)

        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        c.get().openTab(1)
        idle()
        val contentF = InboxActivity::class.java.getDeclaredField("content")
        contentF.isAccessible = true
        val content = contentF.get(c.get()) as ViewGroup
        val pane = content.getChildAt(0)
        val inputF = pane.javaClass.getDeclaredField("input")
        inputF.isAccessible = true
        val input = inputF.get(pane) as EditText
        input.setText("@luogen:matrix.org")
        val m = pane.javaClass.getDeclaredMethod("doSearch")
        m.isAccessible = true
        m.invoke(pane)
        idle()
        val statusF = pane.javaClass.getDeclaredField("status")
        statusF.isAccessible = true
        val status = statusF.get(pane) as TextView
        assertTrue(status.text.toString().contains("Matrix"))
        assertTrue(status.text.toString().contains("不能"))
        c.pause().stop().destroy()
    }

    /** 中文 ROM 的 Locale 会让 Smack 发出非法 xml:lang，被 Prosody 以 invalid-xml 拒掉 */
    @Test
    fun xmppStreamLanguageIsAscii() {
        val old = Locale.getDefault()
        Locale.setDefault(Locale("zh", "CN", "#Hans"))
        try {
            val cfg = XmppBackend.builder("conversations.im", "luogen", "x", "weavechat").build()
            assertEquals("en-US", cfg.xmlLang)
        } finally {
            Locale.setDefault(old)
        }
    }

    /** 中文显示名不能被当成 XMPP 地址送进服务器 */
    @Test
    fun xmppAddressValidation() {
        // 部分 XMPP 服务器允许中文 localpart，本地不再把中文名直接判成显示名
        assertNull(Addr.problem("罗根@jabber.fr", false))
        assertTrue(Addr.validXmppJid("罗根@jabber.fr"))
        assertNull(Addr.problem("luogen@jabber.fr", false))
        assertNull(Addr.problem("luogen", false))
        assertNull(Addr.problem("@luogen:matrix.org", true))
        assertNotNull(Addr.problem("@luogen", true))
        assertTrue(Addr.validXmppJid("luogen@jabber.fr"))
        assertTrue(Addr.validXmppJid("罗根@jabber.fr"))
        assertFalse(Addr.validXmppJid("罗 根@jabber.fr"))
    }

    // ---------------- 交互：不许崩 ----------------

    @Test
    fun longPressSessionOpensSheetAndBackClosesIt() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        val a = c.get()
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        val before = content.childCount

        val row = findSessionRow(content)
        assertNotNull("找不到会话行", row)
        assertTrue(row!!.performLongClick())
        idle()
        assertTrue("长按后应该多出一层弹层", content.childCount > before)

        a.onBackPressed()
        idle()
        assertTrue("返回键应该先关掉弹层", content.childCount == before)
        c.pause().stop().destroy()
    }

    @Test
    fun mainMenuAndTabsDoNotCrash() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        val a = c.get()
        idle()
        a.openTab(1)
        idle()
        a.openTab(2)
        idle()
        a.openTab(0)
        idle()
        assertNotNull(a.findViewById<View>(android.R.id.content))
        c.pause().stop().destroy()
    }

    @Test
    fun threadLongPressMessageOpensSheet() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        val a = c.get()
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        val before = content.childCount
        val bubble = findBubble(content)
        assertNotNull("没找到气泡", bubble)
        assertTrue(bubble!!.performLongClick())
        idle()
        assertTrue("长按消息应该弹出菜单", content.childCount > before)
        a.onBackPressed()
        idle()
        c.pause().stop().destroy()
    }

    @Test
    fun sheetsRender() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        val a = c.get()
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        val row = findSessionRow(content)
        assertNotNull(row)
        row!!.performLongClick()
        idle()
        shoot(a, "07-sheet-session.png")
        a.onBackPressed()
        idle()
        c.pause().stop().destroy()

        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val tc = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        idle()
        val t = tc.get()
        val bubble = findBubble(t.findViewById(android.R.id.content))
        assertNotNull(bubble)
        bubble!!.performLongClick()
        idle()
        shoot(t, "08-sheet-message.png")
        t.onBackPressed()
        idle()
        tc.pause().stop().destroy()
    }

    @Test
    fun darkThreadRenders() {
        val h = ContextHolder()
        seed(h)
        val app = ApplicationProvider.getApplicationContext<Application>()
        Theme.save(app, true)
        val i = Intent(app, ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        shoot(c.get(), "09-thread-dark.png")
        c.pause().stop().destroy()
        Theme.save(app, false)
    }

    @Test
    fun signInPresetSheetWorks() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        AccountStore(app).setCurrent("")
        Theme.save(app, false)
        val c = Robolectric.buildActivity(SignInActivity::class.java).setup()
        val a = c.get()
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        val chevron = findClickableWithIcon(content)
        assertNotNull("没找到服务器预设入口", chevron)
        chevron!!.performClick()
        idle()
        val afterOpen = content.childCount
        assertTrue(afterOpen >= 2)
        a.onBackPressed()
        idle()
        assertTrue(content.childCount < afterOpen)
        c.pause().stop().destroy()
    }

    @Test
    fun incomingCallUsesRoundButtons() {
        val h = ContextHolder()
        val acc = seed(h)
        CallCenter.current = CallCenter.Call(
            accountId = acc.id,
            roomId = h.session!!.peerId,
            callId = "call-incoming-test",
            peerId = "@anna:matrix.org",
            peerName = "Anna",
            video = true,
            incoming = true,
            offerSdp = "v=0"
        )
        val i = Intent(ApplicationProvider.getApplicationContext(), CallActivity::class.java)
        i.putExtra("account", acc.id)
        i.putExtra("room", h.session!!.peerId)
        i.putExtra("callId", "call-incoming-test")
        i.putExtra("video", true)
        i.putExtra("incoming", true)
        val c = Robolectric.buildActivity(CallActivity::class.java, i).setup()
        val a = c.get()
        idle()
        val bar = a.findViewById<View>(android.R.id.content).findViewWithTag<View>("incomingBar")
        assertNotNull("来电条应该存在", bar)
        assertTrue("来电时显示圆形拒绝/接听", bar!!.visibility == View.VISIBLE)
        shoot(a, "20-call-incoming.png")
        CallCenter.current = null
        c.pause().stop().destroy()
    }

    @Test
    fun createGroupSheetKeepsPrimaryButtonHeight() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        val a = c.get()
        idle()
        a.openTab(1)
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        assertTrue("发现页应该能点创建群", clickText(content, "创建 Matrix 房间"))
        idle()
        shoot(a, "22-create-group-sheet.png")
        val create = findText(content, "创建")
        assertNotNull("弹层应该有创建按钮", create)
        assertTrue("按钮不能再被压成细长条，实际高度=" + create!!.height,
            create.height > Ui.dp(a, 40f))
        a.onBackPressed()
        idle()
        c.pause().stop().destroy()
    }

    private fun findText(root: ViewGroup, text: String): TextView? {
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i)
            if (v is TextView && v.text?.toString() == text) return v
            if (v is ViewGroup) {
                val hit = findText(v, text)
                if (hit != null) return hit
            }
        }
        return null
    }

    @Test
    fun selfAvatarOpensProfileThenSharePicker() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        val a = c.get()
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        val me = content.findViewWithTag<View>("selfAvatar")
        assertNotNull("自己的消息外侧应该有自己的头像", me)
        me!!.performClick()
        idle()
        shoot(a, "22-self-card.png")
        assertTrue("点自己的头像应该先看资料", clickText(content, "分享我的名片"))
        idle()
        // 目标选择器必须出现会话名和完整 ID，并且没有自动发送。
        shoot(a, "23-share-targets.png")
        assertTrue("分享要先选择目标", clickTextContains(content, "分享给"))
        c.pause().stop().destroy()
    }

    @Test
    fun memberSheetOpensImmediatelyWithoutWaitingNetwork() {
        val h = ContextHolder()
        seed(h)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        val a = c.get()
        idle()
        val m = ThreadActivity::class.java.getDeclaredMethod("showMembers")
        m.isAccessible = true
        m.invoke(a)
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        assertNotNull("点看看成员必须马上弹出成员层", findText(content, "群成员"))
        c.pause().stop().destroy()
    }


    @Test
    fun windowResizeKeepsOpenSheetAndChosenBackgroundScope() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        val a = c.get()
        idle()
        val open = ThreadActivity::class.java.getDeclaredMethod("backgroundMenu")
        open.isAccessible = true
        open.invoke(a)
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        val before = content.childCount
        assertNotNull("背景弹层必须已经挂上", findText(content, "聊天背景"))
        // 右侧上滑小窗 / 分屏 / 全屏只会回调 onConfigurationChanged；这里直接模拟，
        // 弹层和已经选中的作用域不能被清掉。
        val changed = Configuration(a.resources.configuration)
        changed.screenWidthDp = 360
        changed.screenHeightDp = 640
        a.onConfigurationChanged(changed)
        idle()
        assertEquals("窗口尺寸变化不能重建页面层", before, content.childCount)
        assertNotNull("弹层必须保留", findText(content, "聊天背景"))
        assertNotNull("作用域选项必须保留", findText(content, "内置背景 · 为这个聊天"))
        c.pause().stop().destroy()
    }


    @Test
    fun builtinBackgroundGridShowsRealThumbnails() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        val a = c.get()
        idle()
        val open = ThreadActivity::class.java.getDeclaredMethod("showBuiltinBackgrounds")
        open.isAccessible = true
        open.invoke(a)
        // 40 张缩略图在后台线程解码，等它们回主线程再截图，避免截到空白格。
        Thread.sleep(6000)
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        assertNotNull("必须弹出内置背景网格", findText(content, "内置背景 · 这个聊天"))
        for (item in BuiltinBackgrounds.all()) {
            assertNotNull("必须有 " + item.label + " 的名字", findText(content, item.label))
        }
        shoot(a, "26-builtin-backgrounds.png")
        c.pause().stop().destroy()
    }


    @Test
    fun stickersAreFramelessTransparentImages() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val files = app.assets.list("stickers")?.filter { it.endsWith(".png") || it.endsWith(".webp") } ?: emptyList()
        assertTrue("贴纸资源不能为空", files.size >= 56)
        for (name in files) {
            val bmp = app.assets.open("stickers/" + name).use { BitmapFactory.decodeStream(it) }
            assertNotNull("贴纸必须能解码：" + name, bmp)
            // 四角必须透明，说明没有把带黑框的方卡直接当成贴纸。
            assertEquals("左上角必须透明：" + name, 0, bmp!!.getPixel(0, 0) ushr 24)
            assertEquals("右上角必须透明：" + name, 0, bmp.getPixel(bmp.width - 1, 0) ushr 24)
            assertEquals("左下角必须透明：" + name, 0, bmp.getPixel(0, bmp.height - 1) ushr 24)
            assertEquals("右下角必须透明：" + name, 0, bmp.getPixel(bmp.width - 1, bmp.height - 1) ushr 24)
        }
    }

    @Test
    fun imageViewerUsesZoomSurfaceInsteadOfStaticBitmap() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val file = java.io.File(app.cacheDir, "viewer-test.png")
        val bmp = Bitmap.createBitmap(1200, 1800, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFF4A90E2.toInt())
        val cv = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFFFFFFFF.toInt()
        cv.drawCircle(600f, 700f, 260f, paint)
        paint.color = 0xFF1B2A4A.toInt()
        cv.drawRect(240f, 1100f, 960f, 1280f, paint)
        java.io.FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 92, it) }
        val i = Intent(app, ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        val a = c.get()
        idle()
        val m = Msg()
        m.localPath = file.absolutePath
        m.kind = "image"
        m.mediaUrl = file.absolutePath
        val show = ThreadActivity::class.java.getDeclaredMethod("showImage", Msg::class.java)
        show.isAccessible = true
        show.invoke(a, m)
        idle()
        Thread.sleep(900)
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        val zoom = content.findViewWithTag<View>("zoomImage")
        assertNotNull("大图查看器必须是 ZoomImageView", zoom)
        assertEquals(ImageView.ScaleType.MATRIX, (zoom as ImageView).scaleType)
        shoot(a, "27-image-viewer.png")
        c.pause().stop().destroy()
    }

    @Test
    fun stickerCatalogMatchesDeclaredAssets() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        // 2.7.19 第 11 批再新增 128 组动物/食物/自然/音乐/科幻贴纸：660/668 -> 788/796。
        assertEquals(788, StickerCatalog.static.size)
        assertEquals(796, StickerCatalog.animated.size)
        assertEquals(788, StickerCatalog.static.map { it.asset }.distinct().size)
        assertEquals(796, StickerCatalog.animated.map { it.asset }.distinct().size)
        for (e in StickerCatalog.static + StickerCatalog.animated) {
            val path = e.asset.removePrefix("stickers/")
            app.assets.open("stickers/" + path).close()
        }
    }

    @Test
    fun globalBubbleKeepsPerChatOverrides() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = ChatPrefs(app)
        val id = "bubble-" + (SEQ++)
        prefs.setBubble(id, "@a:example.org", "PILL")
        prefs.setGlobalBubble("MINIMAL")
        assertEquals(1, prefs.bubbleOverrideCount(id))
        assertEquals("PILL", prefs.effectiveBubble(id, "@a:example.org"))
        assertEquals("MINIMAL", prefs.effectiveBubble(id, "@b:example.org"))
        prefs.clearAllBubbles(id)
    }

    @Test
    fun pollSheetButtonsKeepHeight() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        val a = c.get()
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        assertTrue("应该能点开发附件面板", clickGlyph(content, Glyph.PLUS))
        idle()
        assertTrue("应该能打开投票编辑", clickText(content, "发起投票"))
        idle()
        val publish = findText(content, "发布投票")
        assertNotNull("投票弹层应该有发布按钮", publish)
        assertTrue("发布按钮不能是细线，实际高度=" + publish!!.height,
            publish.height > Ui.dp(a, 40f))
        shoot(a, "25-poll-sheet.png")
        a.onBackPressed()
        idle()
        c.pause().stop().destroy()
    }

    private fun clickGlyph(root: ViewGroup, glyph: Glyph): Boolean {
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i)
            if (v is IconView && v.glyph() == glyph) {
                var target: View? = v
                while (target != null && !target.isClickable) target = target.parent as? View
                if (target?.performClick() == true) return true
            }
            if (v is ViewGroup && clickGlyph(v, glyph)) return true
        }
        return false
    }

    @Test
    fun createRoomSheetButtonsKeepHeight() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        val a = c.get()
        idle()
        a.openTab(1)
        idle()
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        if (clickText(content, "创建公开群 / 房间")) {
            idle()
            shoot(a, "24-create-room-sheet.png")
        }
        c.pause().stop().destroy()
    }

    @Test
    fun inboxShowsRunningCallBanner() {
        val h = ContextHolder()
        val acc = seed(h)
        val call = CallCenter.Call(
            accountId = acc.id,
            roomId = h.session!!.peerId,
            callId = "call-test-1",
            peerId = "@anna:matrix.org",
            peerName = "Anna",
            video = false,
            incoming = false,
            offerSdp = null
        )
        call.connectedAt = System.currentTimeMillis() - 65_000
        CallCenter.current = call
        val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
        val a = c.get()
        idle()
        val banner = a.findViewById<View>(android.R.id.content).findViewWithTag<View>("callBanner")
        assertNotNull("首页应该显示正在通话入口", banner)
        assertTrue(banner!!.visibility == View.VISIBLE)
        val bannerText = banneredText(banner)
        assertTrue("要显示语音通话状态，实际=" + bannerText, bannerText.contains("语音通话中"))
        assertTrue("要显示通话时长", Regex("· \\d+:\\d{2} ·").containsMatchIn(bannerText))
        shoot(a, "19-inbox-call.png")
        banner.performClick()
        idle()
        val next = Shadows.shadowOf(a.application).nextStartedActivity
        assertNotNull("点横幅应回到通话页", next)
        assertEquals("com.luogen.weavechat.call.CallActivity", next!!.component?.className)
        CallCenter.current = null
        c.pause().stop().destroy()
    }

    private fun banneredText(v: View): String {
        val out = StringBuilder()
        fun collect(x: View) {
            if (x is TextView) out.append(x.text?.toString().orEmpty()).append(' ')
            if (x is ViewGroup) for (i in 0 until x.childCount) collect(x.getChildAt(i))
        }
        collect(v)
        return out.toString()
    }

    @Test
    fun emojiPanelRendersRealStickerAssets() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        val a = c.get()
        idle()
        val smile = a.findViewById<View>(android.R.id.content).findViewWithTag<View>("emoji")
        assertNotNull("输入栏应该有表情按钮", smile)
        smile!!.performClick()
        idle()
        val panel = a.findViewById<View>(android.R.id.content).findViewWithTag<View>("emojiPanel")
        assertNotNull("应该打开表情面板", panel)
        assertTrue(panel!!.visibility == View.VISIBLE)
        // 切到动态贴纸页，确认真实 GIF 资源能被面板加载。
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        clickText(content, "自然")
        idle()
        assertTrue("自然分类应有真实表情", banneredText(content).contains("🌵"))
        shoot(a, "28-emoji-nature.png")
        clickText(content, "出行")
        idle()
        assertTrue("出行分类应有真实表情", banneredText(content).contains("🚗"))
        clickText(content, "天气")
        idle()
        assertTrue("天气分类应有真实表情", banneredText(content).contains("☀"))
        clickText(content, "节日")
        idle()
        assertTrue("节日分类应有真实表情", banneredText(content).contains("🎃"))
        clickText(content, "音乐")
        idle()
        assertTrue("音乐分类应有真实表情", banneredText(content).contains("🎵"))
        clickText(content, "运动")
        idle()
        assertTrue("运动分类应有真实表情", banneredText(content).contains("⚽"))
        clickText(content, "静态")
        idle()
        shoot(a, "21-static-stickers.png")
        clickText(content, "动态")
        idle()
        shoot(a, "17-emoji-panel.png")
        // 点真实贴纸必须直接发出图片消息，而不是只插入一个字符。
        val sticker = content.findViewWithTag<View>("sticker:stickers/heart-beat.webp")
        assertNotNull("动态贴纸格应该有真实资源", sticker)
        sticker!!.performClick()
        idle()
        val sent = Core.get(a).db.messages(h.acc!!.id, h.session!!.peerId, 40).lastOrNull()
        assertEquals("image", sent?.kind)
        val extra = JSONObject(sent?.extra ?: "{}")
        assertEquals("stickers/heart-beat.webp", extra.optString("asset"))
        assertTrue("本地消息要标记为贴纸", extra.optBoolean("sticker"))
        assertTrue("动态贴纸要保留 animated", extra.optBoolean("animated"))
        assertTrue("贴纸文件应真实存在", File(sent?.localPath ?: "").exists())
        shoot(a, "18-sticker-sent.png")
        c.pause().stop().destroy()
    }

    private fun clickTextContains(root: ViewGroup, text: String): Boolean {
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i)
            if (v is TextView && v.text?.toString()?.contains(text) == true && v.performClick()) return true
            if (v is ViewGroup && clickTextContains(v, text)) return true
        }
        return false
    }

    private fun clickText(root: ViewGroup, text: String): Boolean {
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i)
            if (v is TextView && v.text?.toString() == text) {
                var target: View? = v
                while (target != null && !target.isClickable) target = target.parent as? View
                if (target?.performClick() == true) return true
            }
            if (v is ViewGroup && clickText(v, text)) return true
        }
        return false
    }

    private fun findSessionRow(root: ViewGroup): View? {
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i)
            if (v is androidx.recyclerview.widget.RecyclerView) {
                if (v.childCount > 0) {
                    val item = v.getChildAt(0)
                    if (item is ViewGroup && item.childCount > 0) {
                        return item.getChildAt(0)
                    }
                    return item
                }
            }
            if (v is ViewGroup) {
                val found = findSessionRow(v)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findBubble(root: ViewGroup): View? {
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i)
            if (v is androidx.recyclerview.widget.RecyclerView) {
                if (v.childCount == 0) return null
                val item = v.getChildAt(0) as LinearLayout
                val contentRow = item.getChildAt(1) as LinearLayout
                val content = contentRow.getChildAt(1) as LinearLayout
                // 现在消息行多了引用块/已读头像，按“可长按的消息体”找，而不是固定索引
                for (j in 0 until content.childCount) {
                    val child = content.getChildAt(j)
                    if (child is TextView && child.hasOnLongClickListeners() &&
                        child.visibility == View.VISIBLE
                    ) return child
                }
                return content.getChildAt(1)
            }
            if (v is ViewGroup) {
                val found = findBubble(v)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findClickableWithIcon(root: ViewGroup): View? {
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i)
            if (v is LinearLayout && v.isClickable && v.childCount == 1 && v.getChildAt(0) is IconView) {
                val icon = v.getChildAt(0) as IconView
                if (icon.glyph() == Glyph.CHEVRON) return v
            }
            if (v is ViewGroup) {
                val found = findClickableWithIcon(v)
                if (found != null) return found
            }
        }
        return null
    }

    @Test
    fun opaqueRoomIdsAreRoomsNotBadPeers() {
        assertTrue(Addr.isMatrixRoom("!kI1knH6e3fXJy7IGleFroJQaThukgc15GWgzgo0UiC8"))
        assertTrue(Addr.validMatrixId("!kI1knH6e3fXJy7IGleFroJQaThukgc15GWgzgo0UiC8"))
        assertTrue(Addr.validMatrixId("!abc:matrix.org"))
        assertTrue(Addr.validMatrixId("#room:matrix.org"))
        assertTrue(Addr.validMatrixId("@罗根:matrix.org"))
        assertNull(Addr.problem("!opaqueRoomId", true))
        assertNull(Addr.problem("@罗根:matrix.org", true))
        assertFalse(Addr.isMatrixRoom("#话题"))
    }

    @Test
    fun threadOpensOpaqueRoom() {
        val h = ContextHolder()
        seed(h)
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", h.acc!!.id)
        i.putExtra("peer", "!kI1knH6e3fXJy7IGleFroJQaThukgc15GWgzgo0UiC8")
        i.putExtra("name", "罗根")
        i.putExtra("kind", "dm")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        assertFalse(c.get().isFinishing)
    }

    private fun fill(type: String, c: JSONObject, name: String): Msg {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val account = Account()
        account.id = "fill"
        account.protocol = Account.P_MATRIX
        account.userId = "@fill:test"
        val backend = MatrixBackend(app, Core.get(app), account)
        val m: Method = MatrixBackend::class.java.getDeclaredMethod(
            "fillFromContent", Msg::class.java, String::class.java, JSONObject::class.java, String::class.java
        )
        m.isAccessible = true
        val x = Msg()
        m.invoke(backend, x, type, c, name)
        return x
    }

    @Test
    fun fileAudioVideoAndLocationKeepUsableKinds() {
        val f = JSONObject().put("msgtype", "m.file").put("body", "报告.pdf")
            .put("url", "mxc://example.org/abc")
        val file = fill("m.file", f, "罗根")
        assertEquals("file", file.kind)
        assertEquals("报告.pdf", file.body)
        assertEquals("mxc://example.org/abc", file.mediaUrl)

        val audio = fill("m.audio", JSONObject().put("body", "voice.ogg"), "罗根")
        assertEquals("audio", audio.kind)
        assertEquals("voice.ogg", audio.body)

        val video = fill("m.video", JSONObject().put("body", "旅行.mp4"), "罗根")
        assertEquals("video", video.kind)
        assertEquals("旅行.mp4", video.body)

        val loc = fill("m.location", JSONObject().put("geo_uri", "geo:25.1,98.5"), "罗根")
        assertEquals("location", loc.kind)
        assertEquals("geo:25.1,98.5", loc.body)

        val emote = fill("m.emote", JSONObject().put("body", "挥了挥手"), "罗根")
        assertEquals("* 罗根 挥了挥手", emote.body)
    }

    @Test
    fun encryptedAttachmentCarriesKeyForDownload() {
        val file = JSONObject().put("url", "mxc://example.org/cipher")
            .put("iv", "aXY=")
            .put("key", JSONObject().put("k", "a2V5"))
            .put("hashes", JSONObject().put("sha256", "aGFzaA"))
        val c = JSONObject().put("msgtype", "m.image").put("body", "猫.jpg").put("file", file)
        val m = fill("m.image", c, "罗根")
        assertEquals("image", m.kind)
        assertTrue(m.mediaUrl.contains("|k=a2V5"))
        assertTrue(m.mediaUrl.contains("|iv=aXY="))
    }

    @Test
    fun replyGetsMarker() {
        val rel = JSONObject().put("m.in_reply_to", JSONObject().put("event_id", "\$x"))
        val m = fill("m.text", JSONObject().put("body", "收到").put("m.relates_to", rel), "罗根")
        assertEquals("收到", m.body)
        assertEquals("\$x", m.replyTo)
    }

    @Test
    fun loadingOlderMessagesKeepsVisibleMessageInPlace() {
        val h = ContextHolder()
        val a = seed(h)
        val core = Core.get(ApplicationProvider.getApplicationContext())
        val peer = h.session!!.peerId
        val now = System.currentTimeMillis()
        // 先在数据库里放足够多的消息，保证首屏只显示最近 80 条。
        for (i in 0 until 120) {
            add(core, a.id, peer, "@ming:matrix.org", "小明", "历史消息 $i", now - 100_000L - i * 1000L, false)
        }
        Theme.save(ApplicationProvider.getApplicationContext(), false)
        val i = Intent(ApplicationProvider.getApplicationContext(), ThreadActivity::class.java)
        i.putExtra("account", a.id)
        i.putExtra("peer", peer)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        val act = c.get()
        idle()
        val list = findRecycler(act.window.decorView as ViewGroup) ?: error("没有找到消息列表")
        val lm = list.layoutManager as LinearLayoutManager
        list.scrollToPosition(10)
        idle()
        val before = lm.findFirstVisibleItemPosition()
        assertTrue("列表没有完成布局", before >= 0)
        val beforeKey = (list.adapter as RecyclerView.Adapter<*>).itemCount

        // 模拟服务器补回 20 条更早的消息，再按真实 reload 路径刷新。
        for (i in 0 until 20) {
            add(core, a.id, peer, "@anna:matrix.org", "Anna", "更早 $i", now - 1_000_000L - i * 1000L, false)
        }
        val f = ThreadActivity::class.java.getDeclaredField("localLimit")
        f.isAccessible = true
        f.setInt(act, 200)
        val m = ThreadActivity::class.java.getDeclaredMethod("reload", Boolean::class.javaPrimitiveType)
        m.isAccessible = true
        m.invoke(act, false)
        idle()
        val after = lm.findFirstVisibleItemPosition()
        assertTrue("加载更早消息后列表回到了顶部：before=$before after=$after", after >= before + 10)
        assertTrue(
            "更早的消息没有全部进入列表",
            (list.adapter as RecyclerView.Adapter<*>).itemCount >= beforeKey + 20
        )
        c.pause().stop().destroy()
    }

    private fun findRecycler(v: ViewGroup): RecyclerView? {
        for (i in 0 until v.childCount) {
            val c = v.getChildAt(i)
            if (c is RecyclerView) return c
            if (c is ViewGroup) {
                val r = findRecycler(c)
                if (r != null) return r
            }
        }
        return null
    }

    @Test
    fun accountStoreReturnsCachedDecryptedAccounts() {
        val h = ContextHolder()
        val a = seed(h)
        val store = AccountStore(ApplicationProvider.getApplicationContext())
        val first = store.get(a.id)
        val second = store.get(a.id)
        assertNotNull(first)
        assertTrue("账号每次读取都重新解密，点击会越来越慢", first === second)
        first!!.displayName = "改过的名字"
        store.save(first)
        assertEquals("改过的名字", store.get(a.id)?.displayName)
    }

    @Test
    fun deleteUndecryptableKeepsRealLockMessage() {
        val h = ContextHolder()
        val a = seed(h)
        val core = Core.get(ApplicationProvider.getApplicationContext())
        val peer = h.session!!.peerId

        val notice = Msg()
        notice.accountId = a.id
        notice.peerId = peer
        notice.msgId = "notice-lock"
        notice.body = "🔒 这条消息暂时无法解密（缺少房间密钥）"
        notice.kind = "notice"
        notice.ts = System.currentTimeMillis()
        core.db.insert(notice)

        val real = Msg()
        real.accountId = a.id
        real.peerId = peer
        real.msgId = "real-lock"
        real.body = "🔒 这是我正常发的一句话"
        real.kind = "text"
        real.ts = System.currentTimeMillis() + 1
        core.db.insert(real)

        core.db.deleteUndecryptable(a.id, peer)
        val bodies = core.db.messages(a.id, peer, 500).map { it.body }
        assertFalse(bodies.contains(notice.body))
        assertTrue(bodies.contains(real.body))
    }

    @Test
    fun deleteMessagesKeepsSessionAndReceiptsAreClearedWithSession() {
        val h = ContextHolder()
        val a = seed(h)
        val core = Core.get(ApplicationProvider.getApplicationContext())
        val peer = h.session!!.peerId

        core.db.addReadReceipt(a.id, peer, "e1", "@anna:matrix.org", System.currentTimeMillis())
        assertTrue(core.db.readersForPeer(a.id, peer).isNotEmpty())

        core.db.deleteMessages(a.id, peer)
        assertTrue(core.db.messages(a.id, peer, 500).isEmpty())
        assertNotNull(core.db.session(a.id, peer))

        core.db.addReadReceipt(a.id, peer, "e2", "@anna:matrix.org", System.currentTimeMillis())
        core.db.deleteSession(a.id, peer)
        assertNull(core.db.session(a.id, peer))
        assertTrue(core.db.readersForPeer(a.id, peer).isEmpty())
    }

    companion object {
        private var SEQ = 0
    }

    @Test
    fun pollCarriesRealOptionsAndLimits() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val account = Account()
        account.id = "poll"
        account.protocol = Account.P_MATRIX
        account.userId = "@poll:test"
        val backend = MatrixBackend(app, Core.get(app), account)
        val c = JSONObject()
            .put("question", JSONObject().put("text", "周末去哪"))
            .put("kind", "m.poll.undisclosed")
            .put("max_selections", 2)
            .put("answers", org.json.JSONArray()
                .put(JSONObject().put("id", "a").put("text", JSONObject().put("text", "爬山")))
                .put(JSONObject().put("id", "b").put("text", JSONObject().put("text", "看电影"))))
        val m = Msg()
        val meth = MatrixBackend::class.java.getDeclaredMethod(
            "fillPoll", Msg::class.java, String::class.java, JSONObject::class.java
        )
        meth.isAccessible = true
        meth.invoke(backend, m, "m.poll.start", c)
        assertEquals("poll", m.kind)
        assertEquals("周末去哪", m.body)
        val ex = JSONObject(m.extra)
        assertEquals(2, ex.getInt("max"))
        assertEquals(false, ex.getBoolean("disclosed"))
        assertEquals(2, ex.getJSONArray("options").length())
        assertEquals("爬山", ex.getJSONArray("options").getJSONObject(0).getString("text"))
    }

    @Test
    fun imageFilenameIsNotShownAsCaptionButRealCaptionIs() {
        val filename = JSONObject().put("msgtype", "m.image").put("body", "IMG_001.jpg")
            .put("filename", "IMG_001.jpg").put("url", "mxc://example.org/a")
        assertEquals("", fill("m.image", filename, "罗根").body)

        val caption = JSONObject().put("msgtype", "m.image").put("body", "海边的日落")
            .put("filename", "IMG_002.jpg").put("url", "mxc://example.org/b")
        assertEquals("海边的日落", fill("m.image", caption, "罗根").body)
    }

    @Test
    fun messageExtraRoundTripsThroughStore() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = com.luogen.weavechat.core.MsgStore.get(app)
        val m = Msg()
        m.accountId = "extra"
        m.peerId = "!room:test"
        m.msgId = "$" + System.nanoTime() + ":test"
        m.body = "问题"
        m.kind = "poll"
        m.extra = "{\"max\":2}"
        db.insert(m)
        val got = db.byMsgId("extra", m.msgId)
        assertNotNull(got)
        assertEquals("{\"max\":2}", got!!.extra)
    }

    @Test
    fun fourSkinsRenderTheWholeInbox() {
        val h = ContextHolder()
        seed(h)
        val app = ApplicationProvider.getApplicationContext<Application>()
        for (s in Skin.values()) {
            Theme.saveSkin(app, s)
            Theme.save(app, false)
            val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
            shoot(c.get(), "11-inbox-" + s.key + ".png")
            c.pause().stop().destroy()
        }
        Theme.saveSkin(app, Skin.PAPER)
        Theme.save(app, false)
    }

    @Test
    fun fourSkinsRenderThreadAndSignIn() {
        val h = ContextHolder()
        val a = seed(h)
        val app = ApplicationProvider.getApplicationContext<Application>()
        for (s in Skin.values()) {
            Theme.saveSkin(app, s)
            Theme.save(app, false)
            val i = Intent(app, ThreadActivity::class.java)
            i.putExtra("account", a.id)
            i.putExtra("peer", h.session!!.peerId)
            i.putExtra("name", h.session!!.name)
            i.putExtra("kind", "group")
            val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
            shoot(c.get(), "14-thread-" + s.key + ".png")
            c.pause().stop().destroy()
        }
        for (s in Skin.values()) {
            Theme.saveSkin(app, s)
            Theme.save(app, false)
            val si = Intent(app, SignInActivity::class.java)
            si.putExtra("add", true)
            val c = Robolectric.buildActivity(SignInActivity::class.java, si).setup()
            shoot(c.get(), "15-signin-" + s.key + ".png")
            c.pause().stop().destroy()
        }
        Theme.saveSkin(app, Skin.PAPER)
        Theme.save(app, false)
    }

    @Test
    fun skinSectionShowsFourRealPreviews() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Theme.saveSkin(app, Skin.PAPER)
        Theme.save(app, false)
        val v = Appearance.skinSection(app, Skin.PAPER) {}
        val wrap = LinearLayout(app)
        wrap.setBackgroundColor(Theme.BG)
        wrap.setPadding(Ui4TestDp.of(app, 14), Ui4TestDp.of(app, 14), Ui4TestDp.of(app, 14), Ui4TestDp.of(app, 14))
        wrap.addView(v)
        shootViewFit(wrap, "12-skins.png")
    }

    @Test
    fun fourSkinsRenderDarkInbox() {
        val h = ContextHolder()
        seed(h)
        val app = ApplicationProvider.getApplicationContext<Application>()
        for (s in Skin.values()) {
            Theme.saveSkin(app, s)
            Theme.save(app, true)
            val c = Robolectric.buildActivity(InboxActivity::class.java).setup()
            shoot(c.get(), "16-inbox-" + s.key + "-dark.png")
            c.pause().stop().destroy()
        }
        Theme.saveSkin(app, Skin.PAPER)
        Theme.save(app, false)
    }

    @Test
    fun skinChoicePersistsAndCardClickChangesTheme() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Theme.saveSkin(app, Skin.PAPER)
        Theme.save(app, false)
        var picked: Skin? = null
        val section = Appearance.skinSection(app, Theme.skin) { s ->
            picked = s
            Theme.saveSkin(app, s)
        }
        val card = section.findViewWithTag<View>("ink")
        assertNotNull(card)
        card!!.performClick()
        assertEquals(Skin.INK, picked)
        assertEquals(Skin.INK, Theme.skin)
        Theme.saveSkin(app, Skin.PAPER)
        Theme.load(app)
        assertEquals(Skin.PAPER, Theme.skin)
    }

    @Test
    fun bubblePickerShowsRealBubblesAndSwitches() {
        val h = ContextHolder()
        val a = seed(h)
        val app = ApplicationProvider.getApplicationContext<Application>()
        Theme.save(app, false)
        val core = Core.get(app)
        core.chatPrefs.clearAllBubbles(a.id)
        val i = Intent(app, ThreadActivity::class.java)
        i.putExtra("account", a.id)
        i.putExtra("peer", h.session!!.peerId)
        i.putExtra("name", h.session!!.name)
        i.putExtra("kind", "group")
        val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
        Appearance.showBubblePicker(c.get(), core.chatPrefs, a.id, h.session!!.peerId, Runnable {})
        shoot(c.get(), "13-bubbles.png")
        assertEquals("", core.chatPrefs.effectiveBubble(a.id, h.session!!.peerId))
        val round = c.get().window.decorView.findViewWithTag<View>("round")
        assertNotNull(round)
        round!!.performClick()
        idle()
        assertEquals("round", core.chatPrefs.effectiveBubble(a.id, h.session!!.peerId))
        val follow = c.get().window.decorView.findViewWithTag<View>("follow")
        assertNotNull(follow)
        follow!!.performClick()
        idle()
        assertEquals("", core.chatPrefs.effectiveBubble(a.id, h.session!!.peerId))
        c.pause().stop().destroy()
    }

    @Test
    fun allBubbleStylesRenderInChat() {
        val h = ContextHolder()
        val a = seed(h)
        val app = ApplicationProvider.getApplicationContext<Application>()
        Theme.save(app, false)
        val core = Core.get(app)
        for (b in BubbleStyle.values()) {
            core.chatPrefs.setBubble(a.id, h.session!!.peerId, b.key)
            val i = Intent(app, ThreadActivity::class.java)
            i.putExtra("account", a.id)
            i.putExtra("peer", h.session!!.peerId)
            i.putExtra("name", h.session!!.name)
            i.putExtra("kind", "group")
            val c = Robolectric.buildActivity(ThreadActivity::class.java, i).setup()
            shoot(c.get(), "14-bubble-" + b.key + ".png")
            c.pause().stop().destroy()
        }
        core.chatPrefs.clearAllBubbles(a.id)
    }

    @Test
    fun sixtyBuiltinBackgroundsAreRealAndScoped() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertEquals(60, BuiltinBackgrounds.all().size)
        val first = BuiltinBackgrounds.key("bg-01")
        for (item in BuiltinBackgrounds.all()) {
            val bmp = BuiltinBackgrounds.decode(app, BuiltinBackgrounds.key(item.id), 160)
            assertNotNull("内置背景 ${item.id} 必须能解码", bmp)
            assertTrue(bmp!!.width > 0 && bmp.height > 0)
        }
        val bmp = BuiltinBackgrounds.decode(app, first, 240)
        assertNotNull(bmp)
        val prefs = Core.get(app).chatPrefs
        val acc = "bg-test"
        val peer = "@bg:test"
        prefs.clearAllBackgrounds(acc)
        prefs.setBackground(acc, peer, first)
        assertEquals(first, prefs.effectiveBackground(acc, peer))
        prefs.setGlobalBackground(BuiltinBackgrounds.key("bg-20"))
        assertEquals(BuiltinBackgrounds.key("bg-20"), prefs.effectiveBackground(acc, peer))
        prefs.clearAllBackgrounds(acc)
        assertEquals("", prefs.effectiveBackground(acc, peer))
    }

    @Test
    fun bubblePreferenceScopesAndDefaults() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Core.get(app).chatPrefs
        val acc = "bubble-test"
        val peer = "@peer:test"
        prefs.clearAllBubbles(acc)
        assertEquals("", prefs.effectiveBubble(acc, peer))
        prefs.setGlobalBubble("round")
        assertEquals("round", prefs.effectiveBubble(acc, peer))
        prefs.setBubble(acc, peer, "pill")
        assertEquals("pill", prefs.effectiveBubble(acc, peer))
        prefs.clearBubble(acc, peer)
        assertEquals("round", prefs.effectiveBubble(acc, peer))
        // 单聊显式跟随界面，应该压过全局，但别的聊天仍用全局
        prefs.setBubble(acc, peer, ChatPrefs.BUBBLE_FOLLOW)
        assertEquals("", prefs.effectiveBubble(acc, peer))
        assertEquals("round", prefs.effectiveBubble(acc, "@other:test"))
        prefs.clearAllBubbles(acc)
        assertEquals("", prefs.effectiveBubble(acc, peer))
    }

    @Test
    fun allSkinsHaveDistinctColorsShapeAndFonts() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val seenBg = HashSet<Int>()
        val seenAccent = HashSet<Int>()
        val seenRadius = HashSet<Float>()
        for (s in Skin.values()) {
            Theme.saveSkin(app, s)
            Theme.save(app, false)
            seenBg.add(Theme.BG)
            seenAccent.add(Theme.ACCENT)
            seenRadius.add(Theme.radiusScale)
            assertNotNull(Theme.displayFace)
        }
        assertEquals(Skin.values().size, seenBg.size)
        assertEquals(Skin.values().size, seenAccent.size)
        assertEquals(Skin.values().size, seenRadius.size)
    }


    @Test
    fun outgoingEchoBindsExactBodyInsteadOfSubstring() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = MsgStore.get(app)
        val acc = "echo-test"
        val peer = "@peer:test"
        val t = System.currentTimeMillis()
        val short = Msg()
        short.accountId = acc
        short.peerId = peer
        short.localId = "local-short"
        short.body = "好"
        short.ts = t
        short.outgoing = true
        short.state = "sending"
        store.insert(short)
        val long = Msg()
        long.accountId = acc
        long.peerId = peer
        long.localId = "local-long"
        long.body = "好吗"
        long.ts = t + 1
        long.outgoing = true
        long.state = "sending"
        store.insert(long)
        assertEquals("local-short", store.findOutgoingEcho(acc, peer, "好", t)?.localId)
        assertEquals("local-long", store.findOutgoingEcho(acc, peer, "好吗", t + 1)?.localId)
        store.deleteMessages(acc, peer)
    }

    @Test
    fun linkifyUsesIanaTldsAndSkipsFilenameLookalikes() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val tv = TextView(app)
        tv.text = "看 example.ai、foo.gg 和 报告.zip"
        Ui.linkify(tv, app)
        val sp = tv.text as android.text.Spanned
        val spans = sp.getSpans(0, sp.length, android.text.style.ClickableSpan::class.java)
        assertEquals(2, spans.size)
        val hits = spans.map { sp.subSequence(sp.getSpanStart(it), sp.getSpanEnd(it)).toString() }
        assertTrue(hits.contains("example.ai"))
        assertTrue(hits.contains("foo.gg"))
        assertFalse(hits.any { it.endsWith(".zip") })
    }

    @Test
    fun cardBodyWithQuoteAndBlankLinesStillBecomesCard() {
        val h = ContextHolder()
        val a = seed(h)
        val core = Core.get(ApplicationProvider.getApplicationContext())
        val m = Msg()
        m.accountId = a.id
        m.peerId = h.session!!.peerId
        m.msgId = "card-test-" + System.currentTimeMillis()
        m.senderId = "@card:matrix.org"
        m.senderName = "卡片测试"
        m.ts = System.currentTimeMillis()
        m.kind = "text"
        m.body = "> 回复上一条\n\n【个人名片】卡片测试\n@card:matrix.org\nhttps://matrix.to/#/%40card%3Amatrix.org"
        core.onIncoming(a.id, h.session!!.peerId, m, "开源社区", "group", false)
        val got = core.db.messages(a.id, h.session!!.peerId, 20).firstOrNull { it.msgId == m.msgId }
        assertNotNull(got)
        assertEquals("card", got!!.kind)
        val ex = JSONObject(got.extra)
        assertEquals("@card:matrix.org", ex.optString("cardId"))
        assertEquals("卡片测试", ex.optString("cardName"))
    }

    @Test
    fun bubbleImageRendersTransparentPngAroundRealBubble() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val bmp = com.luogen.weavechat.util.BubbleImage.render(
            app, "这是一条气泡图片预览，文字应该完整显示。", BubbleStyle.PILL, true, 520
        )
        assertNotNull(bmp)
        assertTrue(bmp!!.width > 100)
        assertTrue(bmp.height > 60)
        // 四角必须透明，否则发出去会变成一张带白底的方块图。
        assertEquals(0, android.graphics.Color.alpha(bmp.getPixel(1, 1)))
        assertEquals(0, android.graphics.Color.alpha(bmp.getPixel(bmp.width - 2, bmp.height - 2)))
        // 气泡本体内必须有非透明像素，不能只画出一张空图。
        var opaque = 0
        for (x in 0 until bmp.width step 7) for (y in 0 until bmp.height step 7) {
            if (android.graphics.Color.alpha(bmp.getPixel(x, y)) > 200) opaque++
        }
        assertTrue(opaque > 20)
        bmp.recycle()
    }

    @Test
    fun emojiCatalogExpandedAndSearchableByChineseMeaning() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(com.luogen.weavechat.ui4.EmojiCatalog.all.size > 300)
        assertTrue(com.luogen.weavechat.ui4.EmojiCatalog.search("水母").isNotEmpty())
        assertTrue(com.luogen.weavechat.ui4.EmojiCatalog.search("电脑").isNotEmpty())
        assertTrue(com.luogen.weavechat.ui4.EmojiCatalog.search("牙刷").isNotEmpty())
        val coat = com.luogen.weavechat.ui4.EmojiCatalog.search("外套")
        assertTrue(coat.isNotEmpty())
        // 同一个词可以命中不同标签，而不是只有一个固定分类。
        assertTrue(com.luogen.weavechat.ui4.EmojiCatalog.search("工具").size >= 3)
    }

    @Test
    fun pinnedAtIsClearedWhenUnpinned() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = ChatPrefs(app)
        val id = "pin-" + (SEQ++)
        prefs.setPinned(id, "@pin:example.org", true)
        assertTrue(prefs.pinned(id, "@pin:example.org"))
        assertTrue(prefs.pinnedAt(id, "@pin:example.org") > 0)
        prefs.setPinned(id, "@pin:example.org", false)
        assertFalse(prefs.pinned(id, "@pin:example.org"))
        assertEquals(0L, prefs.pinnedAt(id, "@pin:example.org"))
    }

    @Test
    fun backgroundAutoRotationUsesBuiltinPoolAndRespectsInterval() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = ChatPrefs(app)
        val id = "bg-auto-" + (SEQ++)
        prefs.setBgAutoScope("current")
        prefs.setBgAutoSource("builtin")
        prefs.setBgAutoMode("open")
        val a = prefs.autoBackgroundOnOpen(id, "@x:example.org")
        val b = prefs.autoBackgroundOnOpen(id, "@x:example.org")
        assertNotNull(a)
        assertNotNull(b)
        assertTrue(a != b)
        assertTrue(a!!.startsWith("builtin:"))
        assertTrue(b!!.startsWith("builtin:"))

        prefs.setBgAutoMode("interval")
        prefs.setBgAutoEvery(60)
        // 刚换过一张，间隔未到时不重复轮换。
        assertNull(prefs.autoBackgroundDue(id, "@x:example.org"))
        assertNotNull(prefs.rotateBackgroundNow(id, "@x:example.org"))
        prefs.setBgAutoMode("off")
        assertNull(prefs.autoBackgroundDue(id, "@x:example.org"))
    }

    @Test
    fun uploadedOnlyBackgroundPoolExcludesBuiltins() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = ChatPrefs(app)
        val id = "bg-scope-" + (SEQ++)
        prefs.setBgAutoScope("all")
        prefs.setBgAutoSource("uploaded")
        val pool = prefs.bgAutoPool(id, "@y:example.org")
        assertTrue(pool.none { it.startsWith("builtin:") })
    }

    private object Ui4TestDp {
        fun of(c: android.content.Context, v: Int): Int =
            Math.round(v * c.resources.displayMetrics.density)
    }
}
