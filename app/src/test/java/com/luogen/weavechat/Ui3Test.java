package com.luogen.weavechat;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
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
import com.luogen.weavechat.core.Session;
import com.luogen.weavechat.ui3.Inbox3Activity;
import com.luogen.weavechat.ui3.SignIn3Activity;
import com.luogen.weavechat.ui3.Thread3Activity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** ui3：六个页面真实渲染 + 交互冒烟（点按钮、长按、开关弹层都不许崩）。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w411dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class Ui3Test {

    private static int SEQ = 0;

    private Account seed(ContextHolder h) {
        Application app = ApplicationProvider.getApplicationContext();
        AccountStore store = new AccountStore(app);
        Account a = new Account();
        a.id = "ui3-" + (SEQ++);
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
        c.drawColor(com.luogen.weavechat.ui3.Theme.BG);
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
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<SignIn3Activity> c = Robolectric.buildActivity(SignIn3Activity.class).setup();
        assertNotNull(c.get().findViewById(android.R.id.content));
        shoot(c.get(), "01-signin.png");
        c.pause().stop().destroy();
    }

    @Test
    public void inboxRenders() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<Inbox3Activity> c = Robolectric.buildActivity(Inbox3Activity.class).setup();
        shoot(c.get(), "02-inbox.png");
        c.pause().stop().destroy();
    }

    @Test
    public void threadRenders() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
        Intent i = new Intent(ApplicationProvider.getApplicationContext(), Thread3Activity.class);
        i.putExtra("account", h.acc.id);
        i.putExtra("peer", h.session.peerId);
        i.putExtra("name", h.session.name);
        i.putExtra("kind", "group");
        ActivityController<Thread3Activity> c = Robolectric.buildActivity(Thread3Activity.class, i).setup();
        shoot(c.get(), "03-thread.png");
        c.pause().stop().destroy();
    }

    @Test
    public void panesRender() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<Inbox3Activity> c = Robolectric.buildActivity(Inbox3Activity.class).setup();
        Inbox3Activity a = c.get();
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
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), true);
        ActivityController<Inbox3Activity> c = Robolectric.buildActivity(Inbox3Activity.class).setup();
        shoot(c.get(), "06-inbox-dark.png");
        c.pause().stop().destroy();
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
    }

    // ---------------- 交互：不许崩 ----------------

    @Test
    public void longPressSessionOpensSheetAndBackClosesIt() throws Exception {
        ContextHolder h = new ContextHolder();
        seed(h);
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<Inbox3Activity> c = Robolectric.buildActivity(Inbox3Activity.class).setup();
        Inbox3Activity a = c.get();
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
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<Inbox3Activity> c = Robolectric.buildActivity(Inbox3Activity.class).setup();
        Inbox3Activity a = c.get();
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
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
        Intent i = new Intent(ApplicationProvider.getApplicationContext(), Thread3Activity.class);
        i.putExtra("account", h.acc.id);
        i.putExtra("peer", h.session.peerId);
        i.putExtra("name", h.session.name);
        i.putExtra("kind", "group");
        ActivityController<Thread3Activity> c = Robolectric.buildActivity(Thread3Activity.class, i).setup();
        Thread3Activity a = c.get();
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
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<Inbox3Activity> c = Robolectric.buildActivity(Inbox3Activity.class).setup();
        Inbox3Activity a = c.get();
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

        Intent i = new Intent(ApplicationProvider.getApplicationContext(), Thread3Activity.class);
        i.putExtra("account", h.acc.id);
        i.putExtra("peer", h.session.peerId);
        i.putExtra("name", h.session.name);
        i.putExtra("kind", "group");
        ActivityController<Thread3Activity> tc =
                Robolectric.buildActivity(Thread3Activity.class, i).setup();
        idle();
        Thread3Activity t = tc.get();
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
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), true);
        Intent i = new Intent(ApplicationProvider.getApplicationContext(), Thread3Activity.class);
        i.putExtra("account", h.acc.id);
        i.putExtra("peer", h.session.peerId);
        i.putExtra("name", h.session.name);
        i.putExtra("kind", "group");
        ActivityController<Thread3Activity> c = Robolectric.buildActivity(Thread3Activity.class, i).setup();
        shoot(c.get(), "09-thread-dark.png");
        c.pause().stop().destroy();
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
    }

    @Test
    public void signInPresetSheetWorks() throws Exception {
        new AccountStore(ApplicationProvider.getApplicationContext()).setCurrent(null);
        com.luogen.weavechat.ui3.Theme.save(ApplicationProvider.getApplicationContext(), false);
        ActivityController<SignIn3Activity> c = Robolectric.buildActivity(SignIn3Activity.class).setup();
        SignIn3Activity a = c.get();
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
                    && ((ViewGroup) v).getChildAt(0) instanceof com.luogen.weavechat.ui3.IconView) {
                com.luogen.weavechat.ui3.IconView icon = (com.luogen.weavechat.ui3.IconView)
                        ((ViewGroup) v).getChildAt(0);
                if (icon.glyph() == com.luogen.weavechat.ui3.Glyph.CHEVRON) return v;
            }
            if (v instanceof ViewGroup) {
                View found = findClickableWithIcon((ViewGroup) v);
                if (found != null) return found;
            }
        }
        return null;
    }
}
