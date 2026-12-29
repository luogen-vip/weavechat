package com.luogen.weavechat.ui4;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.proto.ChatBackend;
import com.luogen.weavechat.proto.MatrixBackend;

import java.util.ArrayList;
import java.util.List;

/** Matrix 设备验证：接收别的客户端发来的验证申请，走 SAS 三位数字比对。 */
public class VerifyActivity extends Activity {

    private Core core;
    private Account account;
    private MatrixBackend backend;
    private LinearLayout body;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<String[]> rows = new ArrayList<>();
    private String openFlow = null;
    private List<Integer> decimals = new ArrayList<>();
    private boolean alive = true;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.load(this);
        Theme.window(this);
        core = Core.get(this);
        account = core.accounts.get(getIntent().getStringExtra("account"));
        ChatBackend cb = account == null ? null : core.backend(account.id);
        if (!(cb instanceof MatrixBackend)) {
            finish();
            return;
        }
        backend = (MatrixBackend) cb;
        setContentView(build());
        tick();
    }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackground(Theme.canvas());

        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(this, 18), Ui.dp(this, 26), Ui.dp(this, 18), Ui.dp(this, 30));

        LinearLayout head = Ui.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.title(this, "←", 24, Theme.INK);
        back.setPadding(Ui.dp(this, 2), 0, Ui.dp(this, 12), 0);
        Ui.tap(back, this::finish);
        head.addView(back);
        TextView t = Ui.title(this, "设备验证", 23, Theme.INK);
        t.setTypeface(Theme.BLACK);
        head.addView(t);
        col.addView(head);

        TextView note = Ui.text(this, "Matrix 的端到端加密需要确认“这台设备就是你”。别的客户端发来验证申请会出现在下面，双方看到同样的三组数字后点“一致”。", 12.5f, Theme.SUB);
        note.setLineSpacing(Ui.dp(this, 4), 1f);
        note.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 12));
        col.addView(note);

        TextView dev = Ui.mono(this, "本机设备 ID  " + (account.deviceId == null ? "—" : account.deviceId), 11, Theme.SUB);
        dev.setPadding(0, 0, 0, Ui.dp(this, 14));
        col.addView(dev);

        body = Ui.col(this);
        col.addView(body);

        TextView refresh = Ui.title(this, "刷新", 13, Theme.ACCENT);
        refresh.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 8));
        Ui.tap(refresh, () -> {
            openFlow = null;
            decimals = new ArrayList<>();
            tick();
        });
        col.addView(refresh);

        sc.addView(col);
        root.addView(sc, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }

    private void tick() {
        if (!alive) return;
        new Thread(() -> {
            List<String[]> got = backend.verificationRequests();
            List<Integer> dec = openFlow == null ? new ArrayList<>() : backend.sasDecimals(openFlow);
            ui.post(() -> {
                if (!alive) return;
                rows.clear();
                rows.addAll(got);
                decimals = dec;
                render();
                ui.postDelayed(this::tick, 1500);
            });
        }, "verify-poll").start();
    }

    private void render() {
        body.removeAllViews();
        if (rows.isEmpty()) {
            LinearLayout card = Ui.card(this);
            TextView e = Ui.title(this, "现在没有待处理的验证申请", 14, Theme.INK);
            card.addView(e);
            TextView s = Ui.text(this, "在 Element / FluffyChat 等客户端里对这台设备发起验证，这里会自动出现。", 12, Theme.SUB);
            s.setPadding(0, Ui.dp(this, 6), 0, 0);
            card.addView(s);
            body.addView(card);
            return;
        }
        for (String[] r : rows) {
            String flow = r[0];
            LinearLayout card = Ui.card(this);
            TextView who = Ui.title(this, r[1], 14, Theme.INK);
            who.setTypeface(Theme.BOLD);
            card.addView(who);
            TextView meta = Ui.mono(this, "设备 " + r[2] + "\n状态 " + friendly(r[3]) + (r[4].equals("1") ? " · 可以接受" : " · 等待对方"), 11, Theme.SUB);
            meta.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 10));
            card.addView(meta);

            if (flow.equals(openFlow)) {
                if (decimals.size() >= 3) {
                    LinearLayout nums = Ui.row(this);
                    for (int i = 0; i < 3; i++) {
                        TextView n = Ui.title(this, String.valueOf(decimals.get(i)), 30, Theme.INK);
                        n.setTypeface(Theme.BLACK);
                        n.setGravity(Gravity.CENTER);
                        n.setBackground(Theme.panel(this, Theme.SURF, Theme.LINE, 12, 1.4f, 2f));
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 64), 1f);
                        lp.rightMargin = Ui.dp(this, 8);
                        nums.addView(n, lp);
                    }
                    card.addView(nums);
                    TextView hint = Ui.text(this, "另一台设备上也应显示同样三个数字。", 11.5f, Theme.SUB);
                    hint.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 8));
                    card.addView(hint);
                    LinearLayout act = Ui.row(this);
                    act.addView(btn("三个数字一致", Theme.ACCENT, () -> {
                        new Thread(() -> {
                            backend.confirmSas(flow);
                            ui.post(() -> {
                                Ui.notice(this, "已确认，正在完成验证…");
                                openFlow = null;
                                decimals = new ArrayList<>();
                                tick();
                            });
                        }).start();
                    }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    TextView no = btn("不一致 / 取消", Theme.DANGER, () -> {
                        new Thread(() -> backend.cancelVerification(flow)).start();
                        openFlow = null;
                        decimals = new ArrayList<>();
                        tick();
                    });
                    LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    np.leftMargin = Ui.dp(this, 8);
                    act.addView(no, np);
                    card.addView(act);
                } else {
                    TextView wait = Ui.text(this, "已接受，等对方确认…（这一步通常几秒）", 12, Theme.SUB);
                    wait.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 8));
                    card.addView(wait);
                    card.addView(btn("取消这次验证", Theme.DANGER, () -> {
                        new Thread(() -> backend.cancelVerification(flow)).start();
                        openFlow = null;
                        tick();
                    }));
                }
            } else {
                TextView b = btn(r[4].equals("1") ? "接受验证" : "等待对方…", Theme.ACCENT, () -> {
                    if (!r[4].equals("1")) {
                        Ui.notice(this, "对方还没准备好，稍等几秒再刷新");
                        return;
                    }
                    openFlow = flow;
                    decimals = new ArrayList<>();
                    new Thread(() -> {
                        List<Integer> d = backend.acceptVerification(flow);
                        ui.post(() -> {
                            decimals = d == null ? new ArrayList<>() : d;
                            render();
                        });
                    }).start();
                });
                if (!r[4].equals("1")) b.setAlpha(0.55f);
                card.addView(b);
            }
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.bottomMargin = Ui.dp(this, 10);
            body.addView(card, clp);
        }
    }

    private TextView btn(String text, int color, Runnable r) {
        TextView b = Ui.title(this, text, 13, color == Theme.ACCENT ? Theme.ON_ACCENT : color);
        b.setGravity(Gravity.CENTER);
        b.setTypeface(Theme.BOLD);
        b.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        b.setBackground(Theme.panel(this, color, color, 10, 1.2f, 1f));
        Ui.tap(b, r);
        return b;
    }

    private static String friendly(String s) {
        if (s == null) return "未知";
        String v = s.toLowerCase();
        if (v.contains("requested")) return "对方已发起";
        if (v.contains("ready")) return "已就绪";
        if (v.contains("started")) return "比对数字中";
        if (v.contains("done")) return "已完成";
        if (v.contains("cancel")) return "已取消";
        return s;
    }

    @Override
    protected void onDestroy() {
        alive = false;
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
