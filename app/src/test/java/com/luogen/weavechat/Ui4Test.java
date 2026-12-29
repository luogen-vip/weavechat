package com.luogen.weavechat;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.AccountStore;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.core.Msg;
import com.luogen.weavechat.proto.Addr;
import com.luogen.weavechat.proto.MatrixBackend;
import com.luogen.weavechat.proto.XmppBackend;
import com.luogen.weavechat.core.Session;
import com.luogen.weavechat.ui4.InboxActivity;
import com.luogen.weavechat.ui4.SignInActivity;
import com.luogen.weavechat.ui4.ThreadActivity;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.lang.reflect.Method;
import java.io.FileOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** ui4：六个页面真实渲染 + 交互冒烟（点按钮、长按、开关弹层都不许崩）。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w411dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class Ui4Test {

    private static int SEQ = 0;

    private Account seed(ContextHolder h) {
        Application app = ApplicationProvider.getApplicationContext();
        AccountStore store = new AccountStore(app);
        Account a = new Account();
        a.id = "ui4-" + (SEQ++);
        a.protocol = Account.P_MATRIX;
        a.server = "https://matrix.org";
        a.userId = "@luogen:matrix.org";
        a.username = "luogen";
        a.displayName = "罗根";
        a.token = "token";
        a.autoConnect = false;
        store.save(a);
        store.setCurrent(a.id);

        Core core = Core.get(app);
        Session s1 = core.ensureSession(a.id, "!daily:matrix.org", "开源社区", "group");
        s1.lastText = "小明：这个客户端看着顺眼多了";
        s1.lastTs = System.currentTimeMillis() - 180_000;
        s1.unread = 3;
        core.db.upsertSession(s1);

        Session s2 = core.ensureSession(a.id, "@anna:matrix.org", "Anna", "dm");
        s2.lastText = "晚上好，语音通话什么时候能上？";
        s2.lastTs = System.currentTimeMillis() - 3_600_000L;
        s2.presence = "online";
        core.db.upsertSession(s2);

        Session s3 = core.ensureSession(a.id, "@ming:matrix.org", "阿明", "dm");
        s3.lastText = "收到，明天见";
        s3.lastTs = System.currentTimeMillis() - 86_400_000L;
        s3.presence = "away";
        core.db.upsertSession(s3);

        long now = System.currentTimeMillis();
        add(core, a.id, s1.peerId, "@ming:matrix.org", "小明", "有人用上织语了吗？Matrix 和 XMPP 都能登。", now - 900_000, false);
        add(core, a.id, s1.peerId, a.userId, "罗根", "在，Matrix 这边收发都通了。", now - 840_000, true);
        add(core, a.id, s1.peerId, "@anna:matrix.org", "Anna", "界面这次是自己画的？看着不像系统控件。", now - 780_000, false);
        add(core, a.id, s1.peerId, a.userId, "罗根", "对，按钮、气泡、开关全是 Canvas 手绘的，一个 Dialog 都没有。", now - 720_000, true);
        add(core, a.id, s1.peerId, "@ming:matrix.org", "小明", "长按还会崩吗？", now - 600_000, false);
        add(core, a.id, s1.peerId, a.userId, "罗根", "不会了，弹层改成挂在页面上的浮层。", now - 540_000, true);
        add(core, a.id, s1.peerId, "@ming:matrix.org", "小明", "这个客户端看着顺眼多了", now - 180_000, false);
        h.acc = a;
        h.session = s1;
        return a;
    }

    static class ContextHolder {
        Account acc;
        Session session;
    }

    private void add(Core core, String acc, String peer, String sender, String name, String body,
                     long ts, boolean out) {
        Msg m = new Msg();
        m.accountId = acc;
        m.peerId = peer;
        m.msgId = "$" + ts + sender;
        m.senderId = sender;
        m.senderName = name;
        m.body = body;
        m.ts = ts;
        m.outgoing = out;
        m.kind = "text";
        m.state = "ok";
        m.readByPeer = true;
        core.db.insert(m);
    }

    private void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private void shoot(Activity a, String name) throws Exception {
        idle();
        View root = a.getWindow().getDecorView();
        int w = a.getResources().getDisplayMetrics().widthPixels;
        int h = a.getResources().getDisplayMetrics().heightPixels;
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, w, h);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        root.draw(c);
        bmp = scaleToWidth(bmp, 1080);
        File dir = new File("build/screenshots");
        if (!dir.exists()) dir.mkdirs();
        try (FileOutputStream fos = new FileOutputStream(new File(dir, name))) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
        }
        assertTrue(bmp.getWidth() == 1080);
    }

    private void shootView(View v, String name) throws Exception {
        idle();
        int w = ApplicationProvider.getApplicationContext().getResources()
                .getDisplayMetrics().widthPixels;
        int h = ApplicationProvider.getApplicationContext().getResources()
                .getDisplayMetrics().heightPixels;
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(com.luogen.weavechat.ui4.Theme.BG);
        v.draw(c);
        bmp = scaleToWidth(bmp, 1080);
        File dir = new File("build/screenshots");
        if (!dir.exists()) dir.mkdirs();
        try (FileOutputStream fos = new FileOutputStream(new File(dir, name))) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
        }
    }

    private Bitmap scaleToWidth(Bitmap src, int width) {
        if (src.getWidth() == width) return src;
        int h = Math.round(src.getHeight() * (width * 1f / src.getWidth()));
        return Bitmap.createScaledBitmap(src, width, h, true);
    }

    // ---------------- 渲染 ----------------

    @Test
    public void signInRenders() throws Exception {
        new AccountStore(ApplicationProvider.getApplicationContext()).setCurrent(null);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<SignInActivity> c = Robolectric.buildActivity(SignInActivity.class).setup();
        assertNotNull(c.get().findViewById(android.R.id.content));
        shoot(c.get(), "01-signin.png");
        c.pause().stop().destroy();
    }

    @Test
    public void inboxRenders() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<InboxActivity> c = Robolectric.buildActivity(InboxActivity.class).setup();
        shoot(c.get(), "02-inbox.png");
        c.pause().stop().destroy();
    }

    @Test
    public void threadRenders() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        Intent i = new Intent(ApplicationProvider.getApplicationContext(), ThreadActivity.class);
        i.putExtra("account", h.acc.id);
        i.putExtra("peer", h.session.peerId);
        i.putExtra("name", h.session.name);
        i.putExtra("kind", "group");
        ActivityController<ThreadActivity> c = Robolectric.buildActivity(ThreadActivity.class, i).setup();
        shoot(c.get(), "03-thread.png");
        c.pause().stop().destroy();
    }

    @Test
    public void panesRender() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<InboxActivity> c = Robolectric.buildActivity(InboxActivity.class).setup();
        InboxActivity a = c.get();
        a.openTab(1);
        idle();
        ViewGroup content = a.findViewById(android.R.id.content);
        shoot(a, "04-discover.png");
        a.openTab(2);
        idle();
        shoot(a, "05-profile.png");
        c.pause().stop().destroy();
    }

    @Test
    public void darkInboxRenders() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), true);
        ActivityController<InboxActivity> c = Robolectric.buildActivity(InboxActivity.class).setup();
        shoot(c.get(), "06-inbox-dark.png");
        c.pause().stop().destroy();
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
    }

    /** 切主题会重建 Activity，重建后必须还停在原来那一页，不能弹回消息列表 */
    @Test
    public void tabSurvivesRecreate() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<InboxActivity> c = Robolectric.buildActivity(InboxActivity.class).setup();
        c.get().openTab(2);
        idle();
        Bundle state = new Bundle();
        c.saveInstanceState(state).pause().stop().destroy();

        ActivityController<InboxActivity> again =
                Robolectric.buildActivity(InboxActivity.class).create(state).start().resume().visible();
        java.lang.reflect.Field f = InboxActivity.class.getDeclaredField("tab");
        f.setAccessible(true);
        assertEquals(2, f.getInt(again.get()));
        again.pause().stop().destroy();
    }

    /** XMPP 账号里贴 Matrix 地址：必须给解释，不能把异常直接甩给用户 */
    @Test
    public void crossProtocolSearchShowsHint() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        Account x = new Account();
        x.id = "ui4-xmpp-" + (SEQ++);
        x.protocol = Account.P_XMPP;
        x.server = "jabber.fr";
        x.username = "luogen";
        x.userId = "luogen@jabber.fr";
        x.displayName = "罗根";
        Core.get(ApplicationProvider.getApplicationContext()).accounts.save(x);
        Core.get(ApplicationProvider.getApplicationContext()).accounts.setCurrent(x.id);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);

        ActivityController<InboxActivity> c = Robolectric.buildActivity(InboxActivity.class).setup();
        c.get().openTab(1);
        idle();
        java.lang.reflect.Field contentF = InboxActivity.class.getDeclaredField("content");
        contentF.setAccessible(true);
        ViewGroup content = (ViewGroup) contentF.get(c.get());
        View pane = content.getChildAt(0);
        java.lang.reflect.Field inputF = pane.getClass().getDeclaredField("input");
        inputF.setAccessible(true);
        android.widget.EditText input = (android.widget.EditText) inputF.get(pane);
        input.setText("@luogen:matrix.org");
        java.lang.reflect.Method m = pane.getClass().getDeclaredMethod("doSearch");
        m.setAccessible(true);
        m.invoke(pane);
        idle();
        java.lang.reflect.Field statusF = pane.getClass().getDeclaredField("status");
        statusF.setAccessible(true);
        TextView status = (TextView) statusF.get(pane);
        assertTrue(status.getText().toString().contains("Matrix"));
        assertTrue(status.getText().toString().contains("不能"));
        c.pause().stop().destroy();
    }

    /** 中文 ROM 的 Locale 会让 Smack 发出非法 xml:lang，被 Prosody 以 invalid-xml 拒掉 */
    @Test
    public void xmppStreamLanguageIsAscii() throws Exception {
        java.util.Locale old = java.util.Locale.getDefault();
        java.util.Locale.setDefault(new java.util.Locale("zh", "CN", "#Hans"));
        try {
            org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration cfg =
                    XmppBackend.builder("conversations.im", "luogen", "x", "weavechat").build();
            assertEquals("en-US", cfg.getXmlLang());
        } finally {
            java.util.Locale.setDefault(old);
        }
    }

    /** 中文显示名不能被当成 XMPP 地址送进服务器 */
    @Test
    public void xmppAddressValidation() {
        // 部分 XMPP 服务器允许中文 localpart，本地不再把中文名直接判成显示名
        assertNull(Addr.problem("罗根@jabber.fr", false));
        assertTrue(Addr.validXmppJid("罗根@jabber.fr"));
        assertNull(Addr.problem("luogen@jabber.fr", false));
        assertNull(Addr.problem("luogen", false));
        assertNull(Addr.problem("@luogen:matrix.org", true));
        assertNotNull(Addr.problem("@luogen", true));
        assertTrue(Addr.validXmppJid("luogen@jabber.fr"));
        assertTrue(Addr.validXmppJid("罗根@jabber.fr"));
        assertFalse(Addr.validXmppJid("罗 根@jabber.fr"));
    }

    // ---------------- 交互：不许崩 ----------------

    @Test
    public void longPressSessionOpensSheetAndBackClosesIt() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<InboxActivity> c = Robolectric.buildActivity(InboxActivity.class).setup();
        InboxActivity a = c.get();
        idle();
        ViewGroup content = a.findViewById(android.R.id.content);
        int before = content.getChildCount();

        View row = findSessionRow(content);
        assertNotNull("找不到会话行", row);
        assertTrue(row.performLongClick());
        idle();
        assertTrue("长按后应该多出一层弹层", content.getChildCount() > before);

        a.onBackPressed();
        idle();
        assertTrue("返回键应该先关掉弹层", content.getChildCount() == before);
        c.pause().stop().destroy();
    }

    @Test
    public void mainMenuAndTabsDoNotCrash() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<InboxActivity> c = Robolectric.buildActivity(InboxActivity.class).setup();
        InboxActivity a = c.get();
        idle();
        a.openTab(1);
        idle();
        a.openTab(2);
        idle();
        a.openTab(0);
        idle();
        assertNotNull(a.findViewById(android.R.id.content));
        c.pause().stop().destroy();
    }

    @Test
    public void threadLongPressMessageOpensSheet() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        Intent i = new Intent(ApplicationProvider.getApplicationContext(), ThreadActivity.class);
        i.putExtra("account", h.acc.id);
        i.putExtra("peer", h.session.peerId);
        i.putExtra("name", h.session.name);
        i.putExtra("kind", "group");
        ActivityController<ThreadActivity> c = Robolectric.buildActivity(ThreadActivity.class, i).setup();
        ThreadActivity a = c.get();
        idle();
        ViewGroup content = a.findViewById(android.R.id.content);
        int before = content.getChildCount();
        View bubble = findBubble(content);
        assertNotNull("没找到气泡", bubble);
        assertTrue(bubble.performLongClick());
        idle();
        assertTrue("长按消息应该弹出菜单", content.getChildCount() > before);
        a.onBackPressed();
        idle();
        c.pause().stop().destroy();
    }

    @Test
    public void sheetsRender() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<InboxActivity> c = Robolectric.buildActivity(InboxActivity.class).setup();
        InboxActivity a = c.get();
        idle();
        ViewGroup content = a.findViewById(android.R.id.content);
        View row = findSessionRow(content);
        assertNotNull(row);
        row.performLongClick();
        idle();
        shoot(a, "07-sheet-session.png");
        a.onBackPressed();
        idle();
        c.pause().stop().destroy();

        Intent i = new Intent(ApplicationProvider.getApplicationContext(), ThreadActivity.class);
        i.putExtra("account", h.acc.id);
        i.putExtra("peer", h.session.peerId);
        i.putExtra("name", h.session.name);
        i.putExtra("kind", "group");
        ActivityController<ThreadActivity> tc =
                Robolectric.buildActivity(ThreadActivity.class, i).setup();
        idle();
        ThreadActivity t = tc.get();
        View bubble = findBubble(t.findViewById(android.R.id.content));
        assertNotNull(bubble);
        bubble.performLongClick();
        idle();
        shoot(t, "08-sheet-message.png");
        t.onBackPressed();
        idle();
        tc.pause().stop().destroy();
    }

    @Test
    public void darkThreadRenders() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), true);
        Intent i = new Intent(ApplicationProvider.getApplicationContext(), ThreadActivity.class);
        i.putExtra("account", h.acc.id);
        i.putExtra("peer", h.session.peerId);
        i.putExtra("name", h.session.name);
        i.putExtra("kind", "group");
        ActivityController<ThreadActivity> c = Robolectric.buildActivity(ThreadActivity.class, i).setup();
        shoot(c.get(), "09-thread-dark.png");
        c.pause().stop().destroy();
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
    }

    @Test
    public void signInPresetSheetWorks() throws Exception {
        new AccountStore(ApplicationProvider.getApplicationContext()).setCurrent(null);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<SignInActivity> c = Robolectric.buildActivity(SignInActivity.class).setup();
        SignInActivity a = c.get();
        idle();
        ViewGroup content = a.findViewById(android.R.id.content);
        View chevron = findClickableWithIcon(content);
        assertNotNull("没找到服务器预设入口", chevron);
        chevron.performClick();
        idle();
        int afterOpen = content.getChildCount();
        assertTrue(afterOpen >= 2);
        a.onBackPressed();
        idle();
        assertTrue(content.getChildCount() < afterOpen);
        c.pause().stop().destroy();
    }

    private View findSessionRow(ViewGroup root) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (v instanceof androidx.recyclerview.widget.RecyclerView) {
                androidx.recyclerview.widget.RecyclerView rv = (androidx.recyclerview.widget.RecyclerView) v;
                if (rv.getChildCount() > 0) {
                    View item = rv.getChildAt(0);
                    if (item instanceof ViewGroup && ((ViewGroup) item).getChildCount() > 0) {
                        return ((ViewGroup) item).getChildAt(0);
                    }
                    return item;
                }
            }
            if (v instanceof ViewGroup) {
                View found = findSessionRow((ViewGroup) v);
                if (found != null) return found;
            }
        }
        return null;
    }

    private View findBubble(ViewGroup root) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (v instanceof androidx.recyclerview.widget.RecyclerView) {
                androidx.recyclerview.widget.RecyclerView rv = (androidx.recyclerview.widget.RecyclerView) v;
                if (rv.getChildCount() == 0) return null;
                View item = rv.getChildAt(0);
                // item = wrap(day, contentRow(av, content(sender, body, image, meta)))
                LinearLayout wrap = (LinearLayout) item;
                LinearLayout contentRow = (LinearLayout) wrap.getChildAt(1);
                LinearLayout content = (LinearLayout) contentRow.getChildAt(1);
                // 现在消息行多了引用块/已读头像，按“可长按的消息体”找，而不是固定索引
                for (int j = 0; j < content.getChildCount(); j++) {
                    View child = content.getChildAt(j);
                    if (child instanceof TextView && child.hasOnLongClickListeners()
                            && child.getVisibility() == View.VISIBLE) return child;
                }
                return content.getChildAt(1);
            }
            if (v instanceof ViewGroup) {
                View found = findBubble((ViewGroup) v);
                if (found != null) return found;
            }
        }
        return null;
    }

    private View findClickableWithIcon(ViewGroup root) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (v instanceof LinearLayout && v.isClickable() && ((ViewGroup) v).getChildCount() == 1
                    && ((ViewGroup) v).getChildAt(0) instanceof com.luogen.weavechat.ui4.IconView) {
                com.luogen.weavechat.ui4.IconView icon = (com.luogen.weavechat.ui4.IconView)
                        ((ViewGroup) v).getChildAt(0);
                if (icon.glyph() == com.luogen.weavechat.ui4.Glyph.CHEVRON) return v;
            }
            if (v instanceof ViewGroup) {
                View found = findClickableWithIcon((ViewGroup) v);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test
    public void opaqueRoomIdsAreRoomsNotBadPeers() {
        assertTrue(com.luogen.weavechat.proto.Addr.isMatrixRoom("!kI1knH6e3fXJy7IGleFroJQaThukgc15GWgzgo0UiC8"));
        assertTrue(com.luogen.weavechat.proto.Addr.validMatrixId("!kI1knH6e3fXJy7IGleFroJQaThukgc15GWgzgo0UiC8"));
        assertTrue(com.luogen.weavechat.proto.Addr.validMatrixId("!abc:matrix.org"));
        assertTrue(com.luogen.weavechat.proto.Addr.validMatrixId("#room:matrix.org"));
        assertTrue(com.luogen.weavechat.proto.Addr.validMatrixId("@罗根:matrix.org"));
        assertNull(com.luogen.weavechat.proto.Addr.problem("!opaqueRoomId", true));
        assertNull(com.luogen.weavechat.proto.Addr.problem("@罗根:matrix.org", true));
        assertFalse(com.luogen.weavechat.proto.Addr.isMatrixRoom("#话题"));
    }

    @Test
    public void threadOpensOpaqueRoom() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui4.Theme.save(ApplicationProvider.getApplicationContext(), false);
        Intent i = new Intent(ApplicationProvider.getApplicationContext(), ThreadActivity.class);
        i.putExtra("account", h.acc.id);
        i.putExtra("peer", "!kI1knH6e3fXJy7IGleFroJQaThukgc15GWgzgo0UiC8");
        i.putExtra("name", "罗根");
        i.putExtra("kind", "dm");
        ActivityController<ThreadActivity> c = Robolectric.buildActivity(ThreadActivity.class, i).setup();
        assertFalse(c.get().isFinishing());
    }

    private static Msg fill(String type, JSONObject c, String name) throws Exception {
        Method m = MatrixBackend.class.getDeclaredMethod(
                "fillFromContent", Msg.class, String.class, JSONObject.class, String.class);
        m.setAccessible(true);
        Msg x = new Msg();
        m.invoke(null, x, type, c, name);
        return x;
    }

    @Test
    public void fileAudioVideoAndLocationKeepUsableKinds() throws Exception {
        JSONObject f = new JSONObject().put("msgtype", "m.file").put("body", "报告.pdf")
                .put("url", "mxc://example.org/abc");
        Msg file = fill("m.file", f, "罗根");
        assertEquals("file", file.kind);
        assertEquals("报告.pdf", file.body);
        assertEquals("mxc://example.org/abc", file.mediaUrl);

        Msg audio = fill("m.audio", new JSONObject().put("body", "voice.ogg"), "罗根");
        assertEquals("file", audio.kind);
        assertTrue(audio.body.startsWith("🎵 "));

        Msg loc = fill("m.location", new JSONObject().put("geo_uri", "geo:25.1,98.5"), "罗根");
        assertTrue(loc.body.startsWith("📍 geo:25.1,98.5"));

        Msg emote = fill("m.emote", new JSONObject().put("body", "挥了挥手"), "罗根");
        assertEquals("* 罗根 挥了挥手", emote.body);
    }

    @Test
    public void encryptedAttachmentCarriesKeyForDownload() throws Exception {
        JSONObject file = new JSONObject().put("url", "mxc://example.org/cipher")
                .put("iv", "aXY=")
                .put("key", new JSONObject().put("k", "a2V5"))
                .put("hashes", new JSONObject().put("sha256", "aGFzaA"));
        JSONObject c = new JSONObject().put("msgtype", "m.image").put("body", "猫.jpg").put("file", file);
        Msg m = fill("m.image", c, "罗根");
        assertEquals("image", m.kind);
        assertTrue(m.mediaUrl.contains("|k=a2V5"));
        assertTrue(m.mediaUrl.contains("|iv=aXY="));
    }

    @Test
    public void replyGetsMarker() throws Exception {
        JSONObject rel = new JSONObject().put("m.in_reply_to", new JSONObject().put("event_id", "$x"));
        Msg m = fill("m.text", new JSONObject().put("body", "收到").put("m.relates_to", rel), "罗根");
        assertEquals("收到", m.body);
        assertEquals("$x", m.replyTo);
    }
}
