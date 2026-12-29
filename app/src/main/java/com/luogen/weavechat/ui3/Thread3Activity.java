package com.luogen.weavechat.ui3;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.core.Msg;
import com.luogen.weavechat.core.Session;
import com.luogen.weavechat.proto.ChatBackend;
import com.luogen.weavechat.util.Fmt;
import com.luogen.weavechat.util.ImageCache;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** 会话详情。 */
public class Thread3Activity extends Activity implements Core.Listener {

    private static final int REQ_IMAGE = 3001;

    private Core core;
    private Account account;
    private Session session;
    private ChatBackend backend;

    private RecyclerView list;
    private Adapter adapter;
    private EditText input;
    private TextView title, subtitle, typing;
    private Ui.Avatar avatar;
    private View jump;
    private boolean loadingMore;
    private long lastTyping;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.load(this);
        Theme.window(this);
        core = Core.get(this);
        account = core.accounts.get(getIntent().getStringExtra("account"));
        if (account == null) {
            finish();
            return;
        }
        String peer = getIntent().getStringExtra("peer");
        if (TextUtils.isEmpty(peer)) {
            finish();
            return;
        }
        String name = getIntent().getStringExtra("name");
        String kind = getIntent().getStringExtra("kind");
        session = core.db.session(account.id, peer);
        if (session == null) {
            session = core.ensureSession(account.id, peer,
                    TextUtils.isEmpty(name) ? peer : name, TextUtils.isEmpty(kind) ? "dm" : kind);
        }
        backend = core.ensureBackend(account);
        if (!backend.isConnected()) core.connect(account);
        setContentView(build());
        core.addListener(this);
        core.openPeer = session.peerId;
        reload(true);
        if (backend.isConnected()) {
            backend.loadHistory(session, 40);
            markRead();
        }
    }

    private View build() {
        FrameLayout shell = new FrameLayout(this);
        shell.setBackground(Theme.canvas());

        LinearLayout page = Ui.col(this);
        shell.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // 顶栏
        LinearLayout bar = Ui.row(this);
        bar.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 8));
        page.addView(bar);
        bar.addView(Ui.iconButton(this, Glyph.BACK, this::finish));
        avatar = new Ui.Avatar(this);
        bar.addView(avatar, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        LinearLayout who = Ui.col(this);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wlp.leftMargin = Ui.dp(this, 10);
        bar.addView(who, wlp);
        title = Ui.title(this, "", 16, Theme.INK);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        who.addView(title);
        subtitle = Ui.text(this, "", 10.5f, Theme.SUB);
        subtitle.setPadding(0, Ui.dp(this, 2), 0, 0);
        subtitle.setSingleLine(true);
        who.addView(subtitle);
        bar.addView(Ui.iconButton(this, Glyph.MORE, Theme.SUB, this::menu));

        // 邀请条
        if (!session.joined) {
            LinearLayout invite = Ui.row(this);
            invite.setBackground(Theme.stroke(Theme.ACCENT_SOFT, this, 14,
                    Theme.alpha(Theme.ACCENT, 0.3f), 0.9f));
            invite.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10));
            TextView t = Ui.text(this, "这是别人拉你进的群，加入后才能收发消息", 12, Theme.INK);
            invite.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView j = Ui.pill(this, "加入", true, () -> {
                backend.acceptInvite(session.peerId);
                session.joined = true;
            });
            invite.addView(j);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.leftMargin = Ui.dp(this, 14);
            ilp.rightMargin = Ui.dp(this, 14);
            page.addView(invite, ilp);
        }

        // 消息区
        list = new RecyclerView(this);
        LinearLayoutManager lm = new LinearLayoutManager(this);
        lm.setStackFromEnd(true);
        list.setLayoutManager(lm);
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new Adapter();
        list.setAdapter(adapter);
        page.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                if (jump != null) jump.setVisibility(atBottom() ? View.GONE : View.VISIBLE);
                if (lm.findFirstVisibleItemPosition() <= 1 && adapter.getItemCount() > 6 && !loadingMore) {
                    loadingMore = true;
                    backend.loadHistory(session, 30);
                    list.postDelayed(() -> loadingMore = false, 1600);
                }
            }
        });

        // 正在输入
        typing = Ui.text(this, "", 11, Theme.ACCENT);
        typing.setPadding(Ui.dp(this, 22), 0, Ui.dp(this, 22), Ui.dp(this, 2));
        page.addView(typing);

        page.addView(buildComposer());

        // 回到底部
        jump = buildJump();
        FrameLayout.LayoutParams jlp = new FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        jlp.gravity = Gravity.BOTTOM | Gravity.END;
        jlp.rightMargin = Ui.dp(this, 18);
        jlp.bottomMargin = Ui.dp(this, 84);
        shell.addView(jump, jlp);
        jump.setVisibility(View.GONE);

        updateHeader();
        Ui.insets(shell);
        return shell;
    }

    private View buildComposer() {
        LinearLayout bar = Ui.row(this);
        bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 12));

        LinearLayout field = Ui.row(this);
        field.setBackground(Theme.stroke(Theme.SURF, this, 22, Theme.LINE, 0.9f));
        field.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f);
        flp.rightMargin = Ui.dp(this, 8);
        bar.addView(field, flp);

        field.addView(Ui.iconButton(this, Glyph.IMAGE, Theme.SUB, this::pickImage));

        input = new EditText(this);
        input.setHint("说点什么…");
        input.setTextSize(14.5f);
        input.setTextColor(Theme.INK);
        input.setHintTextColor(Theme.alpha(Theme.SUB, 0.75f));
        input.setBackground(null);
        input.setMaxLines(4);
        input.setPadding(0, 0, Ui.dp(this, 8), 0);
        field.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        FrameLayout send = new FrameLayout(this);
        send.setBackground(Theme.solid(Theme.ACCENT, this));
        IconView ic = new IconView(this);
        ic.glyph(Glyph.SEND).color(Theme.ON_ACCENT).stroke(2f);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
        ilp.gravity = Gravity.CENTER;
        send.addView(ic, ilp);
        bar.addView(send, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        Ui.tap(send, this::send);

        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void afterTextChanged(Editable e) {
                if (!core.accounts.sendTyping()) return;
                long now = System.currentTimeMillis();
                if (now - lastTyping > 4000) {
                    lastTyping = now;
                    backend.sendTyping(session.peerId, e.length() > 0);
                }
            }
        });
        input.setOnEditorActionListener((v, actionId, ev) -> {
            if (core.accounts.sendOnEnter()) {
                send();
                return true;
            }
            return false;
        });
        return bar;
    }

    private View buildJump() {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(Theme.stroke(Theme.SURF, this, 20, Theme.LINE, 0.9f));
        IconView ic = new IconView(this);
        ic.glyph(Glyph.CHEVRON).color(Theme.ACCENT).stroke(2.2f);
        ic.setRotation(90);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
        lp.gravity = Gravity.CENTER;
        f.addView(ic, lp);
        Ui.tap(f, () -> {
            if (adapter.getItemCount() > 0) list.smoothScrollToPosition(adapter.getItemCount() - 1);
        });
        return f;
    }

    private void updateHeader() {
        title.setText(TextUtils.isEmpty(session.name) ? session.peerId : session.name);
        avatar.set(session.name).group(session.isGroup()).online("online".equals(session.presence));
        avatar.dot(!session.isGroup() && "online".equals(session.presence));
        if (core.stateOf(account.id) != Core.ST_ONLINE) {
            subtitle.setText("离线 · 消息会在连上之后发出");
        } else if ("online".equals(session.presence)) {
            subtitle.setText("在线");
        } else if (session.isGroup()) {
            subtitle.setText("群聊 · " + session.peerId);
        } else {
            subtitle.setText(session.peerId);
        }
    }

    private boolean atBottom() {
        LinearLayoutManager lm = (LinearLayoutManager) list.getLayoutManager();
        if (lm == null) return true;
        return lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 1;
    }

    private void reload(boolean toBottom) {
        List<Msg> all = core.db.messages(account.id, session.peerId, 300);
        adapter.set(all);
        if (toBottom && !all.isEmpty()) list.scrollToPosition(all.size() - 1);
    }

    private void send() {
        String t = input.getText().toString().trim();
        if (t.isEmpty()) return;
        input.setText("");
        core.sendText(account, session, t);
        reload(true);
        markRead();
    }

    private void markRead() {
        if (!core.accounts.sendReadReceipts()) return;
        List<Msg> all = adapter.data;
        for (int i = all.size() - 1; i >= 0; i--) {
            Msg m = all.get(i);
            if (!m.outgoing) {
                backend.markRead(session, TextUtils.isEmpty(m.msgId) ? null : m.msgId);
                core.db.clearUnread(account.id, session.peerId);
                return;
            }
        }
        core.db.clearUnread(account.id, session.peerId);
    }

    private void pickImage() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        startActivityForResult(i, REQ_IMAGE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_IMAGE || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        new Thread(() -> {
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                File f = new File(getCacheDir(), "img_" + System.currentTimeMillis() + ".jpg");
                FileOutputStream out = new FileOutputStream(f);
                byte[] buf = new byte[8192];
                int n;
                while (in != null && (n = in.read(buf)) > 0) out.write(buf, 0, n);
                if (in != null) in.close();
                out.close();
                runOnUiThread(() -> {
                    core.sendImage(account, session, Uri.fromFile(f), "image/jpeg");
                    reload(true);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Ui.notice(this, "这张图读不出来"));
            }
        }).start();
    }

    private void menu() {
        Sheet3 s = Sheet3.of(this).title(TextUtils.isEmpty(session.name) ? session.peerId : session.name)
                .note((session.isGroup() ? "群聊" : "私聊") + " · " + session.peerId);
        s.item(Glyph.USERS, "会话资料", Theme.INK, this::showInfo);
        if (session.isGroup()) s.item(Glyph.USERS, "看看成员", Theme.INK, this::showMembers);
        s.item(Glyph.INFO, "这个协议能做什么", Theme.INK, () -> {
            Sheet3 d = Sheet3.of(this).title(account.isMatrix() ? "Matrix 能力" : "XMPP 能力");
            d.note(backend.capabilityNote());
            d.cancelRow().show();
        });
        s.item(Glyph.TRASH, "清掉本机记录", Theme.INK, () -> {
            for (Msg m : new ArrayList<>(adapter.data)) core.db.deleteMessage(account.id, m.id);
            reload(false);
        });
        if (session.isGroup()) {
            s.danger(Glyph.EXIT, "退出这个群", () -> {
                backend.leaveRoom(session.peerId);
                core.db.deleteSession(account.id, session.peerId);
                finish();
            });
        }
        s.cancelRow().show();
    }

    private void showInfo() {
        Sheet3 s = Sheet3.of(this).title(TextUtils.isEmpty(session.name) ? session.peerId : session.name);
        s.note("地址：" + session.peerId
                + "\n类型：" + (session.isGroup() ? "群聊" : "私聊")
                + "\n协议：" + (account.isMatrix() ? "Matrix" : "XMPP")
                + (TextUtils.isEmpty(session.presence) ? "" : "\n状态：" + session.presence));
        s.item(Glyph.COPY, "复制地址", Theme.INK, () -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("peer", session.peerId));
            Ui.notice(this, "已复制");
        });
        s.cancelRow().show();
    }

    private void showMembers() {
        backend.members(session.peerId, new ChatBackend.Callback<List<com.luogen.weavechat.core.UserInfo>>() {
            @Override
            public void onOk(List<com.luogen.weavechat.core.UserInfo> value) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    Sheet3 s = Sheet3.of(Thread3Activity.this).title("成员（" + value.size() + "）");
                    for (com.luogen.weavechat.core.UserInfo u : value) {
                        s.item(Glyph.AT, (u.name == null || u.name.isEmpty() ? u.id : u.name) + "  " + u.id,
                                Theme.INK, () -> {
                                });
                    }
                    s.cancelRow().show();
                });
            }

            @Override
            public void onErr(String message) {
                runOnUiThread(() -> Ui.notice(Thread3Activity.this, message));
            }
        });
    }

    private void msgMenu(Msg m) {
        Sheet3 s = Sheet3.of(this).title("这条消息");
        s.item(Glyph.COPY, "复制文字", Theme.INK, () -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("msg", m.body));
            Ui.notice(this, "已复制");
        });
        if (m.outgoing) {
            s.item(Glyph.TRASH, "撤回这条消息", Theme.INK, () -> {
                backend.deleteMessage(session, m);
                reload(false);
            });
        }
        s.item(Glyph.INFO, "消息详情", Theme.INK, () -> {
            Sheet3 d = Sheet3.of(this).title("消息详情");
            d.note("发送者：" + (TextUtils.isEmpty(m.senderName) ? m.senderId : m.senderName)
                    + "\n时间：" + Fmt.fullTime(m.ts)
                    + "\n状态：" + m.state
                    + "\n事件：" + (TextUtils.isEmpty(m.msgId) ? "仅本机" : m.msgId));
            d.cancelRow().show();
        });
        s.danger(Glyph.TRASH, "从本机删除这条记录", () -> {
            core.db.deleteMessage(account.id, m.id);
            Sheet3.of(this).title("已删除")
                    .note("只删掉这台手机上的记录，服务器上的消息还在。")
                    .cancelRow().show();
            reload(false);
        });
        s.cancelRow().show();
    }

    /** 看大图：叠在当前页面上，不走 Dialog，返回键或点一下即关 */
    private void showImage(Msg m) {
        FrameLayout holder = new FrameLayout(this);
        holder.setBackgroundColor(0xF2000000);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        holder.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        String url = !TextUtils.isEmpty(m.localPath) ? m.localPath : m.mediaUrl;
        Bitmap bmp = ImageCache.get(this).peek(url);
        if (bmp != null) iv.setImageBitmap(bmp);
        else ImageCache.get(this).load(account.id, url, b -> {
            if (b != null) iv.setImageBitmap(b);
        });
        ViewGroup root = findViewById(android.R.id.content);
        root.addView(holder, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        holder.setOnClickListener(v -> root.removeView(holder));
        holder.setTag("imageOverlay");
    }

    @Override
    public void onBackPressed() {
        ViewGroup root = findViewById(android.R.id.content);
        View overlay = root.findViewWithTag("imageOverlay");
        if (overlay != null) {
            root.removeView(overlay);
            return;
        }
        if (Sheet3.closeTop(this)) return;
        super.onBackPressed();
    }

    // ---------------- 列表 ----------------

    private class Adapter extends RecyclerView.Adapter<H> {
        final List<Msg> data = new ArrayList<>();

        void set(List<Msg> d) {
            data.clear();
            data.addAll(d);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public H onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new H();
        }

        @Override
        public void onBindViewHolder(@NonNull H h, int pos) {
            if (pos < 0 || pos >= data.size()) return;
            h.bind(data.get(pos), pos);
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    private class H extends RecyclerView.ViewHolder {
        final LinearLayout wrap, dayRow, row, content;
        final TextView day, sender, body, meta;
        final ImageView image;
        final Ui.Avatar av;

        H() {
            super(Ui.col(Thread3Activity.this));
            wrap = (LinearLayout) itemView;
            wrap.setOrientation(LinearLayout.VERTICAL);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(Ui.dp(Thread3Activity.this, 14), 0, Ui.dp(Thread3Activity.this, 14), 0);
            wrap.setLayoutParams(lp);

            dayRow = new LinearLayout(Thread3Activity.this);
            dayRow.setOrientation(LinearLayout.HORIZONTAL);
            dayRow.setGravity(Gravity.CENTER);
            dayRow.setPadding(0, Ui.dp(Thread3Activity.this, 14), 0, Ui.dp(Thread3Activity.this, 12));
            day = Ui.text(Thread3Activity.this, "", 10.5f, Theme.SUB);
            day.setPadding(Ui.dp(Thread3Activity.this, 11), Ui.dp(Thread3Activity.this, 4),
                    Ui.dp(Thread3Activity.this, 11), Ui.dp(Thread3Activity.this, 4));
            day.setBackground(Theme.round(Theme.SURF2, Thread3Activity.this, 20));
            dayRow.addView(day, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            wrap.addView(dayRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            row = Ui.row(Thread3Activity.this);
            row.setGravity(Gravity.TOP);
            wrap.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            av = new Ui.Avatar(Thread3Activity.this);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(Thread3Activity.this, 30),
                    Ui.dp(Thread3Activity.this, 30));
            alp.rightMargin = Ui.dp(Thread3Activity.this, 8);
            alp.topMargin = Ui.dp(Thread3Activity.this, 2);
            row.addView(av, alp);

            content = Ui.col(Thread3Activity.this);
            row.addView(content, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            sender = Ui.text(Thread3Activity.this, "", 11, Theme.SUB);
            sender.setPadding(0, Ui.dp(Thread3Activity.this, 1), 0, Ui.dp(Thread3Activity.this, 4));
            content.addView(sender, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            body = Ui.text(Thread3Activity.this, "", 14.5f, Theme.INK);
            body.setLineSpacing(Ui.dp(Thread3Activity.this, 3.5f), 1f);
            body.setPadding(Ui.dp(Thread3Activity.this, 13), Ui.dp(Thread3Activity.this, 10),
                    Ui.dp(Thread3Activity.this, 13), Ui.dp(Thread3Activity.this, 10));
            body.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.72f));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.START;
            content.addView(body, blp);

            image = new ImageView(Thread3Activity.this);
            image.setAdjustViewBounds(true);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.62f));
            image.setMaxHeight(Ui.dp(Thread3Activity.this, 320));
            image.setPadding(Ui.dp(Thread3Activity.this, 3), Ui.dp(Thread3Activity.this, 3),
                    Ui.dp(Thread3Activity.this, 3), Ui.dp(Thread3Activity.this, 3));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.gravity = Gravity.START;
            content.addView(image, ilp);

            meta = Ui.text(Thread3Activity.this, "", 9.5f, Theme.alpha(Theme.SUB, 0.85f));
            meta.setPadding(Ui.dp(Thread3Activity.this, 6), Ui.dp(Thread3Activity.this, 5),
                    Ui.dp(Thread3Activity.this, 6), 0);
            content.addView(meta, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        void bind(Msg m, int pos) {
            boolean out = m.outgoing;
            boolean newDay = pos == 0 || !sameDay(adapter.data.get(pos - 1).ts, m.ts);
            dayRow.setVisibility(newDay ? View.VISIBLE : View.GONE);
            day.setText(newDay ? dayLabel(m.ts) : "");

            Msg prev = pos > 0 ? adapter.data.get(pos - 1) : null;
            Msg next = pos + 1 < adapter.data.size() ? adapter.data.get(pos + 1) : null;
            boolean grouped = prev != null && prev.outgoing == out
                    && TextUtils.equals(prev.senderId, m.senderId)
                    && !newDay && m.ts - prev.ts < 5 * 60_000L;
            boolean lastOfGroup = next == null || next.outgoing != out
                    || !TextUtils.equals(next.senderId, m.senderId)
                    || !sameDay(next.ts, m.ts)
                    || next.ts - m.ts >= 5 * 60_000L;

            row.setGravity(out ? (Gravity.END | Gravity.TOP) : Gravity.TOP);
            av.setVisibility(out ? View.GONE : (grouped ? View.INVISIBLE : View.VISIBLE));
            if (!out) {
                av.set(session.isGroup() ? m.senderName : session.name);
                av.online(false);
            }

            content.setGravity(out ? Gravity.END : Gravity.START);

            sender.setVisibility(!out && session.isGroup() && !grouped ? View.VISIBLE : View.GONE);
            sender.setText(m.senderName);

            boolean img = "image".equals(m.kind);
            body.setVisibility(img ? View.GONE : View.VISIBLE);
            image.setVisibility(img ? View.VISIBLE : View.GONE);
            body.setBackground(new Ui.BubbleBg(Thread3Activity.this, out, 18));
            if (img) {
                image.setBackground(new Ui.BubbleBg(Thread3Activity.this, out, 16));
                String url = !TextUtils.isEmpty(m.localPath) ? m.localPath : m.mediaUrl;
                Bitmap cached = ImageCache.get(Thread3Activity.this).peek(url);
                if (cached != null) image.setImageBitmap(cached);
                else {
                    image.setImageBitmap(null);
                    ImageCache.get(Thread3Activity.this).load(account.id, url, bmp -> {
                        if (bmp != null) image.setImageBitmap(bmp);
                    });
                }
                image.setOnClickListener(v -> showImage(m));
                image.setOnLongClickListener(v -> {
                    msgMenu(m);
                    return true;
                });
            } else {
                body.setText(m.body);
                body.setOnLongClickListener(v -> {
                    msgMenu(m);
                    return true;
                });
            }

            meta.setVisibility(lastOfGroup ? View.VISIBLE : View.GONE);
            String state = "";
            if (out) {
                if ("sending".equals(m.state)) state = " · 发送中";
                else if ("failed".equals(m.state)) state = " · 没发出去";
                else state = m.readByPeer ? " · 已读" : " · 已送达";
            }
            meta.setTextColor("failed".equals(m.state) ? Theme.DANGER : Theme.alpha(Theme.SUB, 0.85f));
            meta.setText(Fmt.chatTime(m.ts) + state);
            meta.setGravity(out ? Gravity.END : Gravity.START);

            RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) wrap.getLayoutParams();
            lp.topMargin = newDay ? 0 : (grouped ? Ui.dp(Thread3Activity.this, 2)
                    : Ui.dp(Thread3Activity.this, 10));
            lp.bottomMargin = lastOfGroup ? Ui.dp(Thread3Activity.this, 4) : 0;
            wrap.setLayoutParams(lp);
        }
    }

    private static boolean sameDay(long a, long b) {
        Calendar ca = Calendar.getInstance();
        Calendar cb = Calendar.getInstance();
        ca.setTimeInMillis(a);
        cb.setTimeInMillis(b);
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR)
                && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR);
    }

    private static String dayLabel(long ts) {
        Calendar now = Calendar.getInstance();
        if (sameDay(ts, now.getTimeInMillis())) return "今天";
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(ts, now.getTimeInMillis())) return "昨天";
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ts);
        boolean sameYear = c.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR);
        return (sameYear ? "" : c.get(Calendar.YEAR) + " 年 ")
                + (c.get(Calendar.MONTH) + 1) + " 月 " + c.get(Calendar.DAY_OF_MONTH) + " 日";
    }

    // ---------------- Core 回调 ----------------

    @Override
    public void onSessionsChanged() {
    }

    @Override
    public void onMessagesChanged(String accountId, String peerId) {
        if (session == null || !session.peerId.equals(peerId)) return;
        runOnUiThread(() -> {
            if (isFinishing()) return;
            boolean bottom = atBottom();
            reload(bottom);
            if (bottom) markRead();
            Session fresh = core.db.session(account.id, session.peerId);
            if (fresh != null) {
                session.name = fresh.name;
                updateHeader();
            }
        });
    }

    @Override
    public void onConnectionChanged(String accountId, int state, String detail) {
        runOnUiThread(() -> {
            if (!isFinishing()) updateHeader();
        });
    }

    @Override
    public void onTyping(String accountId, String peerId, boolean isTyping) {
        if (session == null || !session.peerId.equals(peerId)) return;
        runOnUiThread(() -> {
            if (isFinishing()) return;
            typing.setText(isTyping ? "对方正在输入…" : "");
            typing.removeCallbacks(hideTyping);
            if (isTyping) typing.postDelayed(hideTyping, 6000);
        });
    }

    private final Runnable hideTyping = () -> {
        if (typing != null) typing.setText("");
    };

    @Override
    protected void onResume() {
        super.onResume();
        if (session == null) return;
        core.openPeer = session.peerId;
        markRead();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (core != null) core.openPeer = null;
    }

    @Override
    protected void onDestroy() {
        if (core != null) core.removeListener(this);
        super.onDestroy();
    }
}
