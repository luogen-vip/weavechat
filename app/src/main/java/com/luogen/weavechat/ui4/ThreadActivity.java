package com.luogen.weavechat.ui4;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.MimeTypeMap;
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
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.core.Msg;
import com.luogen.weavechat.core.Session;
import com.luogen.weavechat.core.UserInfo;
import com.luogen.weavechat.proto.Addr;
import com.luogen.weavechat.proto.ChatBackend;
import com.luogen.weavechat.util.Fmt;
import com.luogen.weavechat.util.ImageCache;
import com.luogen.weavechat.util.Perf;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 会话详情。 */
public class ThreadActivity extends Activity implements Core.Listener {

    private static final int REQ_IMAGE = 3001;
    private static final int REQ_FILE = 3002;

    private Core core;
    private Account account;
    private Session session;
    private ChatBackend backend;

    private RecyclerView list;
    private Adapter adapter;
    private EditText input;
    private TextView title, subtitle, typing, e2ee;
    private Ui.Avatar avatar;
    private View jump;
    private boolean loadingMore;
    private long lastTyping;
    /** 本机一次渲染多少条；上滑时再逐步放大，避免一进会话就建几千行 */
    private int localLimit = 80;
    private final Map<String, String> memberAvatars = new HashMap<>();
    private final Map<String, String> memberNames = new HashMap<>();
    private final List<UserInfo> memberList = new ArrayList<>();
    /** event id -> 已读用户；群聊里用来显示“谁读过” */
    private final Map<String, List<String>> readers = new HashMap<>();
    private Msg replyTarget;
    private LinearLayout replyBar;
    private TextView replyWho, replyText;
    private TextView moreTip;
    /** 私聊详情里显示对方地址，而不是 Matrix 房间 ID */
    private String peerAddress = "";
    private boolean refreshAtBottom = true;
    private final android.os.Handler refreshHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refreshRunnable = () -> {
        if (!isFinishing()) {
            reload(refreshAtBottom);
            if (refreshAtBottom) markRead();
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        long __t = android.os.SystemClock.uptimeMillis();
        super.onCreate(b);
        Perf.mark("会话.super", android.os.SystemClock.uptimeMillis() - __t);
        overridePendingTransition(0, 0);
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
        boolean roomPeer = account.isMatrix() && Addr.isMatrixRoom(peer);
        boolean group = "group".equals(kind) || roomPeer;
        boolean okPeer = account.isMatrix() ? (roomPeer || Addr.validMatrixId(peer)) : Addr.validXmppJid(peer);
        if (!okPeer) {
            setContentView(badPeer(peer));
            return;
        }
        session = core.db.session(account.id, peer);
        if (session == null) {
            session = core.ensureSession(account.id, peer,
                    TextUtils.isEmpty(name) ? peer : name, TextUtils.isEmpty(kind) ? "dm" : kind);
        }
        backend = core.ensureBackend(account);
        peerAddress = session.address();
        if (!backend.isConnected()) core.connect(account);
        setContentView(build());
        Perf.mark("会话.建视图", android.os.SystemClock.uptimeMillis() - __t);
        core.addListener(this);
        core.openPeer = session.peerId;
        loadMemberAvatars();
        reload(true);
        Perf.mark("会话.消息", android.os.SystemClock.uptimeMillis() - __t);
        if (backend.isConnected()) {
            backend.loadHistory(session, 40);
            markRead();
        }
        long __ms = android.os.SystemClock.uptimeMillis() - __t;
        Perf.mark("会话创建", __ms);
        Perf.stop("进入会话");
    }

    /** 地址不合法时给一页说明，别让底层异常把人顶出去 */
    private View badPeer(String peer) {
        LinearLayout page = Ui.col(this);
        page.setBackground(Theme.canvas());
        page.setPadding(Ui.dp(this, 20), Ui.dp(this, 14), Ui.dp(this, 20), Ui.dp(this, 20));
        LinearLayout bar = Ui.row(this);
        page.addView(bar);
        bar.addView(Ui.iconButton(this, Glyph.BACK, this::finish));
        TextView t = Ui.title(this, "这个会话打不开", 22, Theme.INK);
        t.setTypeface(Theme.BLACK);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = Ui.dp(this, 10);
        bar.addView(t, lp);
        TextView body = Ui.text(this, "「" + peer + "」不是一个完整的 " + (account.isMatrix() ? "Matrix" : "XMPP")
                + " 地址，服务器无法投递消息。\n\n"
                + (account.isMatrix() ? "Matrix 要写成 @名字:服务器。" : "XMPP 要写成 用户名@服务器，用户名只能是英文、数字和 . _ -。")
                + "\n\n这是旧版本留下的坏记录（以前把提示语或残缺 ID 当成了地址）。删掉这个会话，"
                + "再从「发现」里用正确的 ID 重新打开即可；房间 ID 以 ! 开头、用户 ID 以 @ 开头。",
                13, Theme.SUB);
        body.setLineSpacing(Ui.dp(this, 5), 1f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(this, 20);
        page.addView(body, blp);
        TextView del = Ui.pill(this, "删除这个坏会话", true, () -> {
            core.db.deleteSession(account.id, peer);
            core.refreshSessions();
            finish();
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(this, 44));
        dlp.topMargin = Ui.dp(this, 20);
        page.addView(del, dlp);
        return page;
    }

    private View build() {
        FrameLayout shell = new FrameLayout(this);
        shell.setBackground(Theme.canvas());

        LinearLayout page = Ui.col(this);
        shell.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // 顶栏
        LinearLayout bar = Ui.row(this);
        bar.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        page.addView(bar);
        bar.addView(Ui.iconButton(this, Glyph.BACK, this::finish));
        avatar = new Ui.Avatar(this);
        bar.addView(avatar, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        LinearLayout.LayoutParams avatarLp = (LinearLayout.LayoutParams) avatar.getLayoutParams();
        avatarLp.leftMargin = Ui.dp(this, 2);
        LinearLayout who = Ui.col(this);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wlp.leftMargin = Ui.dp(this, 10);
        bar.addView(who, wlp);
        title = Ui.title(this, "", 15.5f, Theme.INK);
        title.setTypeface(Theme.BLACK);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        who.addView(title);
        subtitle = Ui.mono(this, "", 9.5f, Theme.SUB);
        subtitle.setPadding(0, Ui.dp(this, 2), 0, 0);
        subtitle.setSingleLine(true);
        who.addView(subtitle);
        bar.addView(Ui.iconButton(this, Glyph.MORE, Theme.SUB, this::menu));
        page.addView(Ui.hair(this));

        // 邀请条
        if (!session.joined) {
            LinearLayout invite = Ui.row(this);
            invite.setBackground(Theme.panel(this, Theme.ACCENT_SOFT, Theme.LINE, 12, 1.4f, 3f));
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

        // 加密房间提示：不假装能解密，也不让用户对着空白发呆
        e2ee = Ui.text(this, "🔒 端到端加密已开启：消息只在本机加密后发出。"
                + "如果对方用的是没有这把房间密钥的新设备，会显示「无法解密」，这是加密本身的结果。", 12, Theme.INK);
        e2ee.setLineSpacing(Ui.dp(this, 4), 1f);
        e2ee.setBackground(Theme.panel(this, Theme.ACCENT_SOFT, Theme.LINE, 12, 1.4f, 2f));
        e2ee.setPadding(Ui.dp(this, 12), Ui.dp(this, 9), Ui.dp(this, 12), Ui.dp(this, 9));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.leftMargin = Ui.dp(this, 14);
        elp.rightMargin = Ui.dp(this, 14);
        elp.topMargin = Ui.dp(this, 6);
        page.addView(e2ee, elp);
        e2ee.setVisibility(View.GONE);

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
                    if (localLimit < 2000) localLimit = Math.min(2000, localLimit + 80);
                    if (moreTip != null) moreTip.setVisibility(View.VISIBLE);
                    backend.loadMoreHistory(session, 80);
                    list.postDelayed(() -> {
                        loadingMore = false;
                        if (moreTip != null) moreTip.setVisibility(View.GONE);
                    }, 1600);
                }
            }
        });

        // 正在输入
        typing = Ui.mono(this, "", 10, Theme.ACCENT);
        typing.setPadding(Ui.dp(this, 22), 0, Ui.dp(this, 22), Ui.dp(this, 2));
        page.addView(typing);

        page.addView(buildReplyBar());
        page.addView(buildComposer());

        // 上滑到顶部时的加载提示：先告诉用户“在加载”，别让人以为没有更多了
        moreTip = Ui.text(this, "正在加载更早的消息…", 11, Theme.SUB);
        moreTip.setGravity(Gravity.CENTER);
        moreTip.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 7));
        moreTip.setBackground(Theme.panel(this, Theme.SURF, Theme.LINE, 12, 1f, 2f));
        moreTip.setVisibility(View.GONE);
        FrameLayout.LayoutParams mtlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mtlp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        mtlp.topMargin = Ui.dp(this, 58);
        shell.addView(moreTip, mtlp);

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

    private View buildReplyBar() {
        replyBar = Ui.row(this);
        replyBar.setBackground(Theme.panel(this, Theme.ACCENT_SOFT, Theme.LINE, 12, 1.2f, 3f));
        replyBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 6), Ui.dp(this, 7));
        LinearLayout text = Ui.col(this);
        replyBar.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        replyWho = Ui.text(this, "", 11, Theme.ACCENT);
        replyWho.setTypeface(Theme.BOLD);
        replyWho.setSingleLine(true);
        text.addView(replyWho);
        replyText = Ui.text(this, "", 11.5f, Theme.SUB);
        replyText.setSingleLine(true);
        replyText.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(replyText);
        replyBar.addView(Ui.iconButton(this, Glyph.CLOSE, Theme.SUB, this::clearReply));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 12);
        lp.rightMargin = Ui.dp(this, 12);
        lp.topMargin = Ui.dp(this, 5);
        replyBar.setLayoutParams(lp);
        replyBar.setVisibility(View.GONE);
        return replyBar;
    }

    private void startReply(Msg m) {
        if (m == null) return;
        replyTarget = m;
        if (replyBar == null) return;
        String who = TextUtils.isEmpty(m.senderName) ? m.senderId : m.senderName;
        if (m.outgoing) who = "你";
        replyWho.setText("回复 " + who);
        replyText.setText(previewOf(m));
        replyBar.setVisibility(View.VISIBLE);
        input.requestFocus();
    }

    private void clearReply() {
        replyTarget = null;
        if (replyBar != null) replyBar.setVisibility(View.GONE);
    }

    private String previewOf(Msg m) {
        if (m == null) return "";
        if ("image".equals(m.kind) || "sticker".equals(m.kind)) return "🖼 图片";
        if ("file".equals(m.kind)) return "📎 " + (TextUtils.isEmpty(m.body) ? "附件" : m.body);
        String body = m.body == null ? "" : m.body.replace('\n', ' ');
        if (body.length() > 70) body = body.substring(0, 70) + "…";
        return body;
    }

    private View buildComposer() {
        LinearLayout bar = Ui.row(this);
        bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 14));

        LinearLayout field = Ui.row(this);
        field.setBackground(Theme.panel(this, Theme.SURF, Theme.LINE, 14, 1.5f, 3f));
        field.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f);
        flp.rightMargin = Ui.dp(this, 8);
        bar.addView(field, flp);

        field.addView(Ui.iconButton(this, Glyph.IMAGE, Theme.SUB, this::pickImage));
        TextView clip = Ui.text(this, "📎", 17, Theme.SUB);
        clip.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        Ui.tap(clip, this::pickFile);
        field.addView(clip);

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
        send.setBackground(Theme.panel(this, Theme.ACCENT, Theme.LINE, 12, 1.5f, 3f));
        IconView ic = new IconView(this);
        ic.glyph(Glyph.SEND).color(Theme.ON_ACCENT).stroke(2.4f);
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
        f.setBackground(Theme.panel(this, Theme.SURF, Theme.LINE, 16, 1.5f, 3f));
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

    /** 头像：先用首字母顶着，拿到真图再换掉（mxc://、vcard:、http 都走 ImageCache） */
    private void avatarInto(Ui.Avatar view, String name, String url) {
        if (view == null) return;
        view.set(name == null ? "" : name);
        if (TextUtils.isEmpty(url)) {
            view.bitmap(null);
            return;
        }
        Bitmap hit = ImageCache.get(this).peek(url);
        if (hit != null) {
            view.bitmap(hit);
            return;
        }
        view.bitmap(null);
        ImageCache.get(this).load(account.id, url, bmp -> {
            if (bmp != null && !isFinishing()) view.bitmap(bmp);
        });
    }

    private void loadMemberAvatars() {
        if (session == null) return;
        backend.members(session.peerId, new ChatBackend.Callback<List<com.luogen.weavechat.core.UserInfo>>() {
            @Override
            public void onOk(List<com.luogen.weavechat.core.UserInfo> value) {
                if (value == null) return;
                runOnUiThread(() -> {
                    memberList.clear();
                    memberList.addAll(value);
                    for (com.luogen.weavechat.core.UserInfo u : value) {
                        if (u == null || u.id == null) continue;
                        memberAvatars.put(u.id, u.avatar == null ? "" : u.avatar);
                        memberNames.put(u.id, u.name == null || u.name.isEmpty() ? u.id : u.name);
                        if (!session.isGroup() && !u.id.equals(account.userId)
                                && !u.id.equals(session.peerId)) {
                            peerAddress = u.id;
                        }
                    }
                    updateHeader();
                    if (adapter != null) adapter.notifyDataSetChanged();
                });
            }

            @Override
            public void onErr(String message) {
            }
        });
    }

    private void updateHeader() {
        title.setText(TextUtils.isEmpty(session.name) ? session.peerId : session.name);
        if (e2ee != null) {
            boolean enc = session.extra != null && session.extra.contains("e2ee");
            e2ee.setVisibility(enc ? View.VISIBLE : View.GONE);
            if (enc && backend instanceof com.luogen.weavechat.proto.MatrixBackend) {
                com.luogen.weavechat.proto.MatrixBackend mb =
                        (com.luogen.weavechat.proto.MatrixBackend) backend;
                String err = mb.cryptoError();
                String warn = mb.cryptoWarning();
                if (TextUtils.isEmpty(err)) err = warn;
                boolean bad = !TextUtils.isEmpty(err);
                if (bad) {
                    e2ee.setText("🔒 加密还没就绪：" + err
                            + "\n加密房间的消息可能收发失败，请到「我 → 加密诊断」查看。");
                } else {
                    e2ee.setText("🔒 端到端加密已开启：消息只在本机加密后发出。缺少房间密钥的消息会显示「无法解密」。");
                }
            }
            if (input != null) {
                input.setEnabled(true);
                input.setHint("说点什么…");
            }
        }
        avatarInto(avatar, session.name, session.avatar);
        avatar.group(session.isGroup()).online("online".equals(session.presence));
        avatar.dot(!session.isGroup() && "online".equals(session.presence));
        if (core.stateOf(account.id) != Core.ST_ONLINE) {
            subtitle.setText("离线 · 消息会在连上之后发出");
        } else if ("online".equals(session.presence)) {
            subtitle.setText("在线");
        } else if (session.isGroup()) {
            subtitle.setText("群聊 · " + session.peerId);
        } else {
            subtitle.setText(peerAddress);
        }
    }

    private boolean atBottom() {
        LinearLayoutManager lm = (LinearLayoutManager) list.getLayoutManager();
        if (lm == null) return true;
        return lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 1;
    }

    private void reload(boolean toBottom) {
        long __t = android.os.SystemClock.uptimeMillis();
        LinearLayoutManager lm = (LinearLayoutManager) list.getLayoutManager();
        int first = lm == null ? -1 : lm.findFirstVisibleItemPosition();
        int offset = 0;
        if (first >= 0 && lm.findViewByPosition(first) != null) {
            offset = lm.findViewByPosition(first).getTop() - list.getPaddingTop();
        }
        readers.clear();
        readers.putAll(core.db.readersForPeer(account.id, session.peerId));
        List<Msg> all = core.db.messages(account.id, session.peerId, localLimit);
        adapter.set(all);
        if (toBottom && !all.isEmpty()) {
            list.scrollToPosition(all.size() - 1);
        } else if (first >= 0 && first < all.size()) {
            // 上滑加载更早消息时，把原来那条消息钉在原位，别每次刷新都跳回底部
            lm.scrollToPositionWithOffset(first, offset);
        }
        Perf.mark("消息刷新", android.os.SystemClock.uptimeMillis() - __t);
    }

    private void send() {
        String t = input.getText().toString().trim();
        if (t.isEmpty()) return;
        input.setText("");
        if (replyTarget != null) {
            core.sendReply(account, session, t, replyTarget);
            clearReply();
        } else {
            core.sendText(account, session, t);
        }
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

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, REQ_FILE);
    }

    private String displayName(Uri uri, String fallback) {
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (!TextUtils.isEmpty(n)) return n;
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private File copyToCache(Uri uri, String name) throws Exception {
        File dir = new File(getCacheDir(), "out");
        if (!dir.exists()) dir.mkdirs();
        File f = new File(dir, name.replaceAll("[\\\\/:*?\"<>|]", "_"));
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(f)) {
            if (in == null) throw new IllegalStateException("读不到文件");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return f;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        if (req == REQ_FILE) {
            final Uri uri = data.getData();
            final String name = displayName(uri, "file_" + System.currentTimeMillis());
            new Thread(() -> {
                try {
                    File f = copyToCache(uri, name);
                    runOnUiThread(() -> {
                        core.sendFile(account, session, Uri.fromFile(f), name);
                        reload(true);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Ui.notice(this, "这个文件读不出来"));
                }
            }).start();
            return;
        }
        if (req != REQ_IMAGE) return;
        final Uri uri = data.getData();
        new Thread(() -> {
            try {
                String original = displayName(uri, "image.jpg");
                String ext = original.contains(".") ? original.substring(original.lastIndexOf('.')) : ".jpg";
                InputStream in = getContentResolver().openInputStream(uri);
                File f = new File(getCacheDir(), "img_" + System.currentTimeMillis() + ext);
                FileOutputStream out = new FileOutputStream(f);
                byte[] buf = new byte[8192];
                int n;
                while (in != null && (n = in.read(buf)) > 0) out.write(buf, 0, n);
                if (in != null) in.close();
                out.close();
                runOnUiThread(() -> {
                    core.sendImage(account, session, Uri.fromFile(f), "image/*");
                    reload(true);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Ui.notice(this, "这张图读不出来"));
            }
        }).start();
    }

    private void menu() {
        Sheet s = Sheet.of(this).title(TextUtils.isEmpty(session.name) ? session.peerId : session.name)
                .note((session.isGroup() ? "群聊" : "私聊") + " · " + peerAddress);
        s.item(Glyph.USERS, "会话资料", Theme.INK, this::showInfo);
        if (session.isGroup()) s.item(Glyph.USERS, "看看成员", Theme.INK, this::showMembers);
        s.item(Glyph.INFO, "这个协议能做什么", Theme.INK, () -> {
            Sheet d = Sheet.of(this).title(account.isMatrix() ? "Matrix 能力" : "XMPP 能力");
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
        Sheet s = Sheet.of(this).title(TextUtils.isEmpty(session.name) ? session.peerId : session.name);
        s.note("地址：" + peerAddress
                + "\n类型：" + (session.isGroup() ? "群聊" : "私聊")
                + "\n协议：" + (account.isMatrix() ? "Matrix" : "XMPP")
                + (TextUtils.isEmpty(session.presence) ? "" : "\n状态：" + session.presence));
        s.item(Glyph.COPY, "复制地址", Theme.INK, () -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("peer", peerAddress));
            Ui.notice(this, "已复制");
        });
        s.cancelRow().show();
    }

    private void showMembers() {
        backend.members(session.peerId, new ChatBackend.Callback<List<UserInfo>>() {
            @Override
            public void onOk(List<UserInfo> value) {
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    memberList.clear();
                    if (value != null) memberList.addAll(value);
                    for (UserInfo u : memberList) {
                        if (u == null || u.id == null) continue;
                        memberAvatars.put(u.id, u.avatar == null ? "" : u.avatar);
                        memberNames.put(u.id, u.name == null || u.name.isEmpty() ? u.id : u.name);
                    }
                    Sheet s = Sheet.of(ThreadActivity.this).title("成员（" + memberList.size() + "）");
                    s.note("创建者和管理员会标出来。点任意成员可以看资料、私聊或邀请进群。");
                    for (UserInfo u : memberList) {
                        s.custom(memberRow(u, () -> openMember(u)));
                    }
                    s.cancelRow().show();
                });
            }

            @Override
            public void onErr(String message) {
                runOnUiThread(() -> Ui.notice(ThreadActivity.this, com.luogen.weavechat.util.Err.friendly(message)));
            }
        });
    }

    private View memberRow(UserInfo u, Runnable action) {
        LinearLayout row = Ui.row(this);
        row.setPadding(Ui.dp(this, 18), Ui.dp(this, 9), Ui.dp(this, 18), Ui.dp(this, 9));
        Ui.Avatar av = new Ui.Avatar(this);
        row.addView(av, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        avatarInto(av, u.name, u.avatar);
        LinearLayout col = Ui.col(this);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Ui.dp(this, 11);
        row.addView(col, clp);
        LinearLayout nameRow = Ui.row(this);
        TextView name = Ui.text(this, TextUtils.isEmpty(u.name) ? u.id : u.name, 14, Theme.INK);
        name.setTypeface(Theme.BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        nameRow.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (u.creator) nameRow.addView(badge("创建者", Theme.ACCENT));
        else if (u.admin) nameRow.addView(badge("管理员", Theme.SUB));
        col.addView(nameRow);
        TextView id = Ui.mono(this, u.id, 9.5f, Theme.SUB);
        id.setSingleLine(true);
        id.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        col.addView(id);
        row.addView(Ui.icon(this, Glyph.CHEVRON, Theme.SUB, 16));
        Ui.tap(row, action);
        return row;
    }

    private TextView badge(String text, int color) {
        TextView t = Ui.text(this, text, 9, color);
        t.setTypeface(Theme.BOLD);
        t.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2));
        t.setBackground(Theme.panel(this, Theme.ACCENT_SOFT, Theme.LINE, 6, 1f, 0f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 6);
        t.setLayoutParams(lp);
        return t;
    }

    private void showReaders(Msg m, List<String> users) {
        if (users == null || users.isEmpty()) return;
        Sheet s = Sheet.of(this).title("已读 · " + users.size() + " 人");
        s.note("这些人已经读过你发的这条消息。点名字可以看资料或私聊。");
        for (String uid : users) {
            UserInfo found = null;
            for (UserInfo x : memberList) {
                if (x != null && uid.equals(x.id)) {
                    found = x;
                    break;
                }
            }
            UserInfo u = found == null ? new UserInfo() : found;
            u.id = uid;
            if (!memberNames.containsKey(uid)) u.name = uid;
            if (!memberAvatars.containsKey(uid)) u.avatar = "";
            UserInfo rowUser = u;
            s.custom(memberRow(rowUser, () -> openMember(rowUser)));
        }
        s.cancelRow().show();
    }

    private void openMember(UserInfo u) {
        if (u == null || TextUtils.isEmpty(u.id)) return;
        Sheet s = Sheet.of(this).title(TextUtils.isEmpty(u.name) ? u.id : u.name);
        LinearLayout head = Ui.row(this);
        head.setPadding(Ui.dp(this, 18), Ui.dp(this, 4), Ui.dp(this, 18), Ui.dp(this, 10));
        Ui.Avatar av = new Ui.Avatar(this);
        head.addView(av, new LinearLayout.LayoutParams(Ui.dp(this, 58), Ui.dp(this, 58)));
        avatarInto(av, u.name, u.avatar);
        LinearLayout info = Ui.col(this);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = Ui.dp(this, 12);
        head.addView(info, ilp);
        LinearLayout nr = Ui.row(this);
        TextView n = Ui.title(this, TextUtils.isEmpty(u.name) ? u.id : u.name, 17, Theme.INK);
        n.setTypeface(Theme.BLACK);
        nr.addView(n);
        if (u.creator) nr.addView(badge("创建者", Theme.ACCENT));
        else if (u.admin) nr.addView(badge("管理员", Theme.SUB));
        info.addView(nr);
        TextView id = Ui.mono(this, u.id, 10, Theme.SUB);
        id.setPadding(0, Ui.dp(this, 4), 0, 0);
        info.addView(id);
        s.custom(head);

        if (!account.userId.equals(u.id)) {
            s.item(Glyph.SEND, "私聊 " + (TextUtils.isEmpty(u.name) ? u.id : u.name), Theme.INK, () -> openDm(u));
        }
        if (session.isGroup() && account.isMatrix() && !hasMember(u.id)) {
            s.item(Glyph.USERS, "邀请进当前群", Theme.INK, () -> inviteToCurrentRoom(u));
        }
        s.item(Glyph.COPY, "复制 ID", Theme.INK, () -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("id", u.id));
            Ui.notice(this, "已复制");
        });
        s.cancelRow().show();
    }

    private boolean hasMember(String id) {
        if (id == null) return false;
        for (UserInfo x : memberList) {
            if (x != null && id.equals(x.id)) return true;
        }
        return false;
    }

    private void openDm(UserInfo u) {
        for (Session x : core.db.sessions(account.id)) {
            if (x == null || x.isGroup()) continue;
            if (u.id.equals(x.peerId) || u.id.equals(x.address())) {
                openThread(x);
                return;
            }
        }
        if (!account.isMatrix()) {
            openThread(core.ensureSession(account.id, u.id,
                    TextUtils.isEmpty(u.name) ? u.id : u.name, "dm"));
            return;
        }
        Ui.notice(this, "正在建立私聊…");
        backend.addContact(u.id, new ChatBackend.Callback<String>() {
            @Override
            public void onOk(String roomId) {
                runOnUiThread(() -> {
                    Session x = core.db.session(account.id, roomId);
                    if (x == null) x = core.ensureSession(account.id, roomId,
                            TextUtils.isEmpty(u.name) ? u.id : u.name, "dm");
                    openThread(x);
                });
            }

            @Override
            public void onErr(String message) {
                runOnUiThread(() -> Ui.notice(ThreadActivity.this,
                        com.luogen.weavechat.util.Err.friendly(message)));
            }
        });
    }

    private void openThread(Session s) {
        Intent i = new Intent(this, ThreadActivity.class);
        i.putExtra("account", account.id);
        i.putExtra("peer", s.peerId);
        i.putExtra("name", s.name);
        i.putExtra("kind", s.kind);
        startActivity(i);
    }

    private void inviteToCurrentRoom(UserInfo u) {
        if (!(backend instanceof com.luogen.weavechat.proto.MatrixBackend)) {
            Ui.notice(this, "XMPP 群邀请暂未接入");
            return;
        }
        ((com.luogen.weavechat.proto.MatrixBackend) backend).inviteToRoom(session.peerId, u.id,
                new ChatBackend.Callback<String>() {
                    @Override
                    public void onOk(String value) {
                        runOnUiThread(() -> Ui.notice(ThreadActivity.this, "已邀请 " +
                                (TextUtils.isEmpty(u.name) ? u.id : u.name)));
                    }

                    @Override
                    public void onErr(String message) {
                        runOnUiThread(() -> Ui.notice(ThreadActivity.this,
                                com.luogen.weavechat.util.Err.friendly(message)));
                    }
                });
    }

    private void jumpToMessage(String id) {
        if (TextUtils.isEmpty(id)) {
            Ui.notice(this, "这条旧消息没有可定位的记录");
            return;
        }
        for (int i = 0; i < adapter.data.size(); i++) {
            Msg m = adapter.data.get(i);
            if (id.equals(m.msgId) || id.equals(m.localId)) {
                list.scrollToPosition(i);
                Ui.notice(this, "已定位到原消息");
                return;
            }
        }
        Ui.notice(this, "原消息不在当前已加载的范围内");
    }

    private void msgMenu(Msg m) {
        Sheet s = Sheet.of(this).title("这条消息");
        s.item(Glyph.SEND, "回复这条消息", Theme.INK, () -> startReply(m));
        s.item(Glyph.COPY, "复制文字", Theme.INK, () -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("msg", m.body));
            Ui.notice(this, "已复制");
        });
        if (m.outgoing) {
            if (account.isMatrix()) {
                s.item(Glyph.TRASH, "撤回这条消息", Theme.INK, () -> {
                    backend.deleteMessage(session, m);
                    Ui.notice(this, "正在向服务器撤回…");
                });
            } else {
                s.item(Glyph.TRASH, "从本机删除这条消息", Theme.INK, () -> {
                    Sheet c = Sheet.of(this).title("XMPP 不能撤回");
                    c.note("XMPP 协议本身没有“服务器端撤回”。这里只能从这台手机删掉记录，对方仍然看得到这条消息。");
                    c.item(Glyph.TRASH, "仅从本机删除", Theme.DANGER, () -> {
                        backend.deleteMessage(session, m);
                    });
                    c.cancelRow().show();
                });
            }
        }
        s.item(Glyph.INFO, "消息详情", Theme.INK, () -> {
            Sheet d = Sheet.of(this).title("消息详情");
            d.note("发送者：" + (TextUtils.isEmpty(m.senderName) ? m.senderId : m.senderName)
                    + "\n时间：" + Fmt.fullTime(m.ts)
                    + "\n状态：" + m.state
                    + "\n事件：" + (TextUtils.isEmpty(m.msgId) ? "仅本机" : m.msgId));
            d.cancelRow().show();
        });
        s.danger(Glyph.TRASH, "从本机删除这条记录", () -> {
            core.db.deleteMessage(account.id, m.id);
            Sheet.of(this).title("已删除")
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
        if (Sheet.closeTop(this)) return;
        // 直接 finish，不走 super.onBackPressed 的 Fragment/预测返回分发；
        // 返回是最高频操作，少一层分发就少一帧卡顿。
        finish();
        overridePendingTransition(0, 0);
    }

    // ---------------- 列表 ----------------

    private class Adapter extends RecyclerView.Adapter<H> {
        final List<Msg> data = new ArrayList<>();

        Adapter() {
            setHasStableIds(true);
        }

        @Override
        public long getItemId(int pos) {
            if (pos < 0 || pos >= data.size()) return RecyclerView.NO_ID;
            Msg m = data.get(pos);
            if (m.id != 0) return m.id;
            long h = m.ts;
            if (m.msgId != null) h = h * 31 + m.msgId.hashCode();
            if (m.localId != null) h = h * 31 + m.localId.hashCode();
            return h;
        }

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
        final LinearLayout wrap, dayRow, row, content, readRow;
        final TextView day, sender, body, meta, quote;
        final ImageView image;
        final Ui.Avatar av, avOut;

        H() {
            super(Ui.col(ThreadActivity.this));
            wrap = (LinearLayout) itemView;
            wrap.setOrientation(LinearLayout.VERTICAL);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(Ui.dp(ThreadActivity.this, 14), 0, Ui.dp(ThreadActivity.this, 14), 0);
            wrap.setLayoutParams(lp);

            dayRow = new LinearLayout(ThreadActivity.this);
            dayRow.setOrientation(LinearLayout.HORIZONTAL);
            dayRow.setGravity(Gravity.CENTER);
            dayRow.setPadding(0, Ui.dp(ThreadActivity.this, 14), 0, Ui.dp(ThreadActivity.this, 12));
            day = Ui.mono(ThreadActivity.this, "", 9.5f, Theme.INK);
            day.setPadding(Ui.dp(ThreadActivity.this, 10), Ui.dp(ThreadActivity.this, 4),
                    Ui.dp(ThreadActivity.this, 10), Ui.dp(ThreadActivity.this, 4));
            day.setBackground(Theme.panel(ThreadActivity.this, Theme.SURF, Theme.LINE, 8, 1.3f, 0f));
            dayRow.addView(day, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            wrap.addView(dayRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            row = Ui.row(ThreadActivity.this);
            row.setGravity(Gravity.TOP);
            wrap.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            av = new Ui.Avatar(ThreadActivity.this);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(ThreadActivity.this, 30),
                    Ui.dp(ThreadActivity.this, 30));
            alp.rightMargin = Ui.dp(ThreadActivity.this, 8);
            alp.topMargin = Ui.dp(ThreadActivity.this, 2);
            row.addView(av, alp);

            content = Ui.col(ThreadActivity.this);
            row.addView(content, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            avOut = new Ui.Avatar(ThreadActivity.this);
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(Ui.dp(ThreadActivity.this, 30),
                    Ui.dp(ThreadActivity.this, 30));
            olp.leftMargin = Ui.dp(ThreadActivity.this, 8);
            olp.topMargin = Ui.dp(ThreadActivity.this, 2);
            row.addView(avOut, olp);

            sender = Ui.text(ThreadActivity.this, "", 11, Theme.SUB);
            sender.setTypeface(Theme.BOLD);
            sender.setPadding(0, Ui.dp(ThreadActivity.this, 1), 0, Ui.dp(ThreadActivity.this, 4));
            content.addView(sender, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            quote = Ui.text(ThreadActivity.this, "", 11.5f, Theme.SUB);
            quote.setPadding(Ui.dp(ThreadActivity.this, 9), Ui.dp(ThreadActivity.this, 6),
                    Ui.dp(ThreadActivity.this, 9), Ui.dp(ThreadActivity.this, 6));
            quote.setBackground(Theme.panel(ThreadActivity.this, Theme.ACCENT_SOFT, Theme.LINE, 8, 1f, 0f));
            quote.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.68f));
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            qlp.gravity = Gravity.START;
            qlp.bottomMargin = Ui.dp(ThreadActivity.this, 3);
            content.addView(quote, qlp);

            body = Ui.text(ThreadActivity.this, "", 14.5f, Theme.INK);
            body.setLineSpacing(Ui.dp(ThreadActivity.this, 3.5f), 1f);
            body.setPadding(Ui.dp(ThreadActivity.this, 13), Ui.dp(ThreadActivity.this, 10),
                    Ui.dp(ThreadActivity.this, 13), Ui.dp(ThreadActivity.this, 10));
            body.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.72f));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.START;
            body.setGravity(Gravity.START);
            content.addView(body, blp);

            image = new ImageView(ThreadActivity.this);
            image.setAdjustViewBounds(true);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.62f));
            image.setMaxHeight(Ui.dp(ThreadActivity.this, 320));
            image.setPadding(Ui.dp(ThreadActivity.this, 3), Ui.dp(ThreadActivity.this, 3),
                    Ui.dp(ThreadActivity.this, 3), Ui.dp(ThreadActivity.this, 3));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.gravity = Gravity.START;
            content.addView(image, ilp);

            readRow = new LinearLayout(ThreadActivity.this);
            readRow.setOrientation(LinearLayout.HORIZONTAL);
            readRow.setGravity(Gravity.CENTER_VERTICAL);
            readRow.setPadding(Ui.dp(ThreadActivity.this, 4), Ui.dp(ThreadActivity.this, 4), 0, 0);
            content.addView(readRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            meta = Ui.mono(ThreadActivity.this, "", 9, Theme.SUB);
            meta.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.72f));
            meta.setPadding(Ui.dp(ThreadActivity.this, 6), Ui.dp(ThreadActivity.this, 3),
                    Ui.dp(ThreadActivity.this, 6), 0);
            content.addView(meta, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        void bind(Msg m, int pos) {
            // 双保险：只要发送者是自己，就一定画在右侧，绝不因为同步/回显字段错误跑到别人那边
            boolean out = m.outgoing || (account.userId != null && account.userId.equals(m.senderId));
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

            row.setGravity(Gravity.TOP);
            av.setVisibility(out ? View.GONE : (grouped ? View.INVISIBLE : View.VISIBLE));
            avOut.setVisibility(out ? (grouped ? View.INVISIBLE : View.VISIBLE) : View.GONE);
            if (!out) {
                String avUrl = session.isGroup() ? memberAvatars.get(m.senderId) : session.avatar;
                avatarInto(av, session.isGroup() ? m.senderName : session.name, avUrl);
                av.online(false);
            } else if (!grouped) {
                avatarInto(avOut, TextUtils.isEmpty(account.displayName) ? account.username : account.displayName,
                        account.avatarUrl);
            }

            content.setGravity(out ? Gravity.END : Gravity.START);
            LinearLayout.LayoutParams bodyLp = (LinearLayout.LayoutParams) body.getLayoutParams();
            bodyLp.gravity = out ? Gravity.END : Gravity.START;
            body.setGravity(Gravity.START);
            LinearLayout.LayoutParams imgLp = (LinearLayout.LayoutParams) image.getLayoutParams();
            imgLp.gravity = out ? Gravity.END : Gravity.START;

            sender.setVisibility(!out && session.isGroup() && !grouped ? View.VISIBLE : View.GONE);
            sender.setText(m.senderName);

            boolean hasReply = !TextUtils.isEmpty(m.replyTo) || !TextUtils.isEmpty(m.replyBody);
            quote.setVisibility(hasReply ? View.VISIBLE : View.GONE);
            if (hasReply) {
                String who = TextUtils.isEmpty(m.replySender) ? "原消息" : m.replySender;
                if (account.userId.equals(who)) who = "你";
                quote.setText("↩ " + who + "：" + previewOf(m));
                quote.setOnClickListener(v -> jumpToMessage(m.replyTo));
                quote.setOnLongClickListener(v -> {
                    msgMenu(m);
                    return true;
                });
            }

            boolean img = "image".equals(m.kind);
            body.setVisibility(img ? View.GONE : View.VISIBLE);
            image.setVisibility(img ? View.VISIBLE : View.GONE);
            android.graphics.drawable.Drawable bg = body.getBackground();
            if (!(bg instanceof Ui.BubbleBg) || ((Ui.BubbleBg) bg).outgoing() != out) {
                body.setBackground(new Ui.BubbleBg(ThreadActivity.this, out, 18));
            }
            body.setTextColor(out ? Theme.ON_POP : Theme.INK);
            if (img) {
                image.setBackground(new Ui.BubbleBg(ThreadActivity.this, out, 16));
                String url = !TextUtils.isEmpty(m.localPath) ? m.localPath : m.mediaUrl;
                Bitmap cached = ImageCache.get(ThreadActivity.this).peek(url);
                if (cached != null) image.setImageBitmap(cached);
                else {
                    image.setImageBitmap(null);
                    ImageCache.get(ThreadActivity.this).load(account.id, url, bmp -> {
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
                Ui.linkify(body, ThreadActivity.this);
                body.setOnLongClickListener(v -> {
                    msgMenu(m);
                    return true;
                });
                body.setOnClickListener("file".equals(m.kind) ? v -> openAttachment(m) : null);
            }

            readRow.removeAllViews();
            readRow.setGravity(out ? Gravity.END : Gravity.START);
            readRow.setVisibility(View.GONE);
            List<String> readUsers = readers.get(m.msgId);
            if (readUsers == null) readUsers = readers.get(m.localId);
            final List<String> finalReadUsers = readUsers;
            if (out && session.isGroup() && finalReadUsers != null && !finalReadUsers.isEmpty()) {
                readRow.setVisibility(View.VISIBLE);
                int shown = 0;
                for (String uid : finalReadUsers) {
                    if (shown >= 5) break;
                    Ui.Avatar a = new Ui.Avatar(ThreadActivity.this);
                    LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(ThreadActivity.this, 17),
                            Ui.dp(ThreadActivity.this, 17));
                    alp.rightMargin = Ui.dp(ThreadActivity.this, 2);
                    readRow.addView(a, alp);
                    avatarInto(a, memberNames.get(uid), memberAvatars.get(uid));
                    shown++;
                }
                if (finalReadUsers.size() > shown) {
                    TextView plus = Ui.mono(ThreadActivity.this, "+" + (finalReadUsers.size() - shown), 8.5f, Theme.SUB);
                    plus.setPadding(Ui.dp(ThreadActivity.this, 2), 0, 0, 0);
                    readRow.addView(plus);
                }
                readRow.setOnClickListener(v -> showReaders(m, finalReadUsers));
            }

            meta.setVisibility(lastOfGroup ? View.VISIBLE : View.GONE);
            String state = "";
            if (out) {
                if ("sending".equals(m.state)) state = " · 发送中";
                else if ("failed".equals(m.state)) state = " · 没发出去";
                else if (session.isGroup() && finalReadUsers != null && !finalReadUsers.isEmpty())
                    state = " · " + finalReadUsers.size() + " 人已读";
                else state = m.readByPeer ? " · 已读" : " · 已送达";
            }
            meta.setOnClickListener(out && session.isGroup() && finalReadUsers != null && !finalReadUsers.isEmpty()
                    ? v -> showReaders(m, finalReadUsers) : null);
            meta.setTextColor("failed".equals(m.state) ? Theme.DANGER : Theme.SUB);
            meta.setText(Fmt.chatTime(m.ts) + state);
            meta.setGravity(out ? Gravity.END : Gravity.START);

            RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) wrap.getLayoutParams();
            lp.topMargin = newDay ? 0 : (grouped ? Ui.dp(ThreadActivity.this, 2)
                    : Ui.dp(ThreadActivity.this, 10));
            lp.bottomMargin = lastOfGroup ? Ui.dp(ThreadActivity.this, 4) : 0;
            wrap.setLayoutParams(lp);
        }
    }

    /** 附件：下载到缓存再交给系统打开。加密房间的附件会在 openMedia 里自动解密校验。 */
    private void openAttachment(Msg m) {
        if (TextUtils.isEmpty(m.mediaUrl)) {
            Ui.notice(this, "这条附件没有下载地址");
            return;
        }
        if (!TextUtils.isEmpty(m.localPath)) {
            try {
                Uri u = Uri.parse(m.localPath);
                String name = m.body == null ? "file" : m.body;
                String ext = MimeTypeMap.getFileExtensionFromUrl(name);
                String mime = ext.isEmpty() ? "*/*" : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (mime == null) mime = "*/*";
                if ("content".equals(u.getScheme())) {
                    Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "打开文件"));
                    return;
                }
                if ("file".equals(u.getScheme())) {
                    File f = new File(u.getPath());
                    if (f.exists()) {
                        Uri share = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
                        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(share, mime)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "打开文件"));
                        return;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        Ui.notice(this, "开始下载…");
        new Thread(() -> {
            try {
                String name = m.body == null ? "file" : m.body.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
                if (name.isEmpty()) name = "file";
                File dir = new File(getCacheDir(), "files");
                if (!dir.exists()) dir.mkdirs();
                File out = new File(dir, name);
                try (InputStream in = core.backend(account.id).openMedia(m.mediaUrl);
                     FileOutputStream fos = new FileOutputStream(out)) {
                    if (in == null) throw new IllegalStateException("没有拿到文件内容");
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                }
                String ext = MimeTypeMap.getFileExtensionFromUrl(name);
                String mime = ext.isEmpty() ? "*/*" : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (mime == null) mime = "*/*";
                Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", out);
                Intent i = new Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                runOnUiThread(() -> {
                    try {
                        startActivity(Intent.createChooser(i, "打开文件"));
                    } catch (Exception e) {
                        Ui.notice(this, "没有能打开这种文件的应用");
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> Ui.notice(this, "下载失败：" + e.getMessage()));
            }
        }).start();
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
            // 一次 sync 可能带回几十条消息；每条都重建列表会把主线程刷爆。
            // 合并到 100ms 一次，点击/返回才不会被消息刷新拖住。
            refreshAtBottom = atBottom();
            refreshHandler.removeCallbacks(refreshRunnable);
            refreshHandler.postDelayed(refreshRunnable, 100);
            Session fresh = core.db.session(account.id, session.peerId);
            if (fresh != null) {
                session.name = fresh.name;
                session.avatar = fresh.avatar;
                session.kind = fresh.kind;
                session.extra = fresh.extra;
                session.presence = fresh.presence;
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
            typing.setText(isTyping ? (session.isGroup() ? "有人正在输入…" : "对方正在输入…") : "");
            typing.removeCallbacks(hideTyping);
            if (isTyping) typing.postDelayed(hideTyping, 6000);
        });
    }

    @Override
    public void onTypingUsers(String accountId, String peerId, List<String> users) {
        if (session == null || !session.peerId.equals(peerId) || account == null
                || !account.id.equals(accountId)) return;
        runOnUiThread(() -> {
            if (isFinishing() || typing == null) return;
            typing.removeCallbacks(hideTyping);
            if (users == null || users.isEmpty()) {
                typing.setText("");
                return;
            }
            StringBuilder sb = new StringBuilder();
            int n = 0;
            for (String uid : users) {
                if (uid == null || uid.equals(account.userId)) continue;
                if (n > 0) sb.append("、");
                String name = memberNames.get(uid);
                if (TextUtils.isEmpty(name)) name = uid.startsWith("@") ? uid.substring(1).split(":")[0] : uid;
                sb.append(name);
                n++;
                if (n >= 3) break;
            }
            if (users.size() > 3) sb.append(" 等 ").append(users.size()).append(" 人");
            if (n == 0) {
                typing.setText("");
                return;
            }
            typing.setText(sb + " 正在输入…");
            typing.postDelayed(hideTyping, 7000);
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
    @Override
    public void finish() {
        Perf.start("返回收件箱");
        super.finish();
        overridePendingTransition(0, 0);
    }
}
