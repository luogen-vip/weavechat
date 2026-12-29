package com.luogen.weavechat.proto;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.net.Uri;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.core.Msg;
import com.luogen.weavechat.core.RoomInfo;
import com.luogen.weavechat.core.Session;
import com.luogen.weavechat.core.UserInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Matrix 客户端：直接走 Client-Server API（/_matrix/client/v3）。
 * 长轮询 /sync 保持在线；支持文字、图片、已读回执、输入状态、在线状态、公开房间与用户搜索。
 */
public class MatrixBackend implements ChatBackend {
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private final Context app;
    private final Core core;
    private final Account acc;
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private volatile MatrixCrypto crypto;
    private volatile String cryptoError = "";

    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();
    private final OkHttpClient syncHttp = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(75, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();
    private final OkHttpClient mediaHttp = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build();

    private volatile boolean running;
    private Thread syncThread;
    private String since = "";
    private String nextBatchSaved = "";

    private final java.util.Set<String> encryptedRooms = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /** roomId -> (userId -> [displayName, avatarUrl]) */
    private final Map<String, Map<String, String[]>> members = new HashMap<>();
    private final Map<String, String> roomNames = new HashMap<>();
    /** roomId -> 往前翻页的 end token；拿到空 token 表示到底了 */
    private final Map<String, String> historyEnd = new HashMap<>();
    private final Map<String, String> roomAvatars = new HashMap<>();
    private final Map<String, String> roomTopics = new HashMap<>();
    private final Map<String, Long> eventTs = new LinkedHashMap<String, Long>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > 600;
        }
    };

    public MatrixBackend(Context app, Core core, Account acc) {
        this.app = app;
        this.core = core;
        this.acc = acc;
        this.since = acc.extra != null && acc.extra.startsWith("since:") ? acc.extra.substring(6) : "";
    }

    public String baseUrl() {
        String s = acc.server == null ? "" : acc.server.trim();
        if (s.isEmpty()) s = hostOf(acc.userId);
        if (!s.startsWith("http")) {
            s = (s.endsWith(":8448") ? "https://" : "https://") + s;
        }
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static String hostOf(String userId) {
        if (userId == null) return "";
        int c = userId.indexOf(':');
        return c > 0 ? userId.substring(c + 1) : "";
    }

    // ---------------------------------------------------------------- 连接

    @Override
    public void connect() {
        if (running) return;
        running = true;
        core.setState(acc.id, Core.ST_CONNECTING, "正在连接 Matrix…");
        syncThread = new Thread(this::syncLoop, "matrix-sync-" + acc.host());
        syncThread.start();
    }

    @Override
    public void disconnect() {
        running = false;
        if (syncThread != null) syncThread.interrupt();
        core.setState(acc.id, Core.ST_OFFLINE, "已断开");
    }

    @Override
    public void logout() {
        running = false;
        if (syncThread != null) syncThread.interrupt();
        io.execute(() -> {
            try {
                call("POST", new String[]{"logout"}, new JSONObject(), true);
            } catch (Exception ignored) {
            }
        });
        core.setState(acc.id, Core.ST_OFFLINE, "已退出登录");
    }

    @Override
    public boolean isConnected() {
        return running && core.stateOf(acc.id) == Core.ST_ONLINE;
    }

    private void syncLoop() {
        int backoff = 1;
        int failures = 0;
        while (running) {
            try {
                // 加密初始化失败不能把普通消息同步一起拖死：先照常 sync，
                // 把错误显示在界面上，用户至少还能收发未加密房间。
                try {
                    ensureCrypto();
                } catch (Exception ce) {
                    cryptoError = ce.getMessage() == null ? ce.toString() : ce.getMessage();
                }
                // 不再订阅 presence：之前每来一个 presence 事件都会全表扫会话并逐条写库，
                // 多账号/大房间时会把 CPU 和 SQLite 占满，表现就是整个 App 点一下卡 2–3 秒。
                String filter = "{\"room\":{\"timeline\":{\"limit\":30},\"state\":{\"lazy_load_members\":true}," +
                        "\"ephemeral\":{\"limit\":50}}}";
                HttpUrl.Builder ub = HttpUrl.parse(baseUrl() + "/_matrix/client/v3/sync").newBuilder()
                        .addQueryParameter("timeout", "30000")
                        .addQueryParameter("set_presence", "online")
                        .addQueryParameter("filter", filter);
                if (!since.isEmpty()) ub.addQueryParameter("since", since);
                Request req = new Request.Builder().url(ub.build()).get()
                        .header("Authorization", "Bearer " + token()).build();
                Response resp = syncHttp.newCall(req).execute();
                String body = resp.body() == null ? "" : resp.body().string();
                if (resp.code() == 401) {
                    running = false;
                    core.setState(acc.id, Core.ST_ERROR, "登录已失效，请重新登录");
                    break;
                }
                if (!resp.isSuccessful()) {
                    throw new IOException("sync http " + resp.code());
                }
                core.setState(acc.id, Core.ST_ONLINE, "已连接");
                backoff = 1;
                failures = 0;
                JSONObject json = new JSONObject(body);
                try {
                    ensureCrypto();
                    if (crypto != null) crypto.receiveSync(json);
                } catch (Exception ce) {
                    cryptoError = ce.getMessage() == null ? ce.toString() : ce.getMessage();
                }
                String nb = json.optString("next_batch", "");
                if (!nb.isEmpty() && !nb.equals(since)) {
                    since = nb;
                    saveSince(nb);
                }
                try {
                    handleSync(json);
                } catch (Exception he) {
                    // 单个房间/单条事件解析失败，不能把整条连接判死
                    core.toast("同步中有数据没处理成功：" + msg(he));
                }
            } catch (Exception e) {
                if (!running) break;
                failures++;
                // 长轮询被服务器/网络掐断很常见，前两次保持“在线”静默重试，
                // 连续三次失败才显示“重连中”，避免状态在在线/连接中之间跳。
                if (failures >= 3) {
                    core.setState(acc.id, Core.ST_CONNECTING, "网络波动，重连中…");
                }
                try {
                    Thread.sleep(failures >= 3 ? Math.min(30000, 1000L * backoff) : 600L);
                } catch (InterruptedException ie) {
                    break;
                }
                backoff = Math.min(backoff * 2, 30);
            }
        }
    }

    /** OAuth 令牌默认只有几分钟，快过期时先续一次再发请求 */
    private String token() {
        String before = acc.token;
        String now = OAuth.token(acc);
        if (now != null && !now.equals(before)) {
            try {
                core.accounts.save(acc);
            } catch (Exception ignored) {
            }
        }
        return now == null ? "" : now;
    }

    private void saveSince(String token) {
        if (token.equals(nextBatchSaved)) return;
        nextBatchSaved = token;
        acc.extra = "since:" + token;
        core.accounts.save(acc);
    }

    private void handleSync(JSONObject json) {
        JSONObject rooms = json.optJSONObject("rooms");
        JSONArray presence = json.optJSONArray("presence");
        if (presence != null && presence.length() > 0) {
            // 服务端如果仍然塞 presence，只做一次会话表扫描，最后统一刷新一次；
            // 绝不能每个事件都 sessions() + 逐条 UPDATE + refreshSessions()。
            java.util.Map<String, String> byUser = new java.util.HashMap<>();
            for (int i = 0; i < presence.length(); i++) {
                JSONObject ev = presence.optJSONObject(i);
                if (ev == null) continue;
                String p = ev.optString("presence");
                byUser.put(ev.optString("sender"),
                        "online".equals(p) ? "online" : ("unavailable".equals(p) ? "away" : "offline"));
            }
            if (!byUser.isEmpty()) {
                boolean changed = false;
                for (Session s : core.db.sessions(acc.id)) {
                    for (java.util.Map.Entry<String, String> e : byUser.entrySet()) {
                        if (isPeerUser(s, e.getKey()) && !e.getValue().equals(s.presence)) {
                            core.db.setPresence(acc.id, s.peerId, e.getValue());
                            changed = true;
                        }
                    }
                }
                if (changed) core.refreshSessions();
            }
        }
        if (rooms == null) return;
        JSONObject join = rooms.optJSONObject("join");
        if (join != null) {
            for (String roomId : keys(join)) {
                try {
                    handleRoom(roomId, join.optJSONObject(roomId));
                } catch (Exception ignored) {
                }
            }
        }
        JSONObject invite = rooms.optJSONObject("invite");
        if (invite != null) {
            for (String roomId : keys(invite)) {
                JSONObject r = invite.optJSONObject(roomId);
                Session s = core.ensureSession(acc.id, roomId, "邀请：" + shortId(roomId), "group");
                s.joined = false;
                JSONArray invEvents = r == null ? null : r.optJSONArray("invite_state");
                applyStateEvents(roomId, invEvents, s);
                s.joined = false;
                s.name = roomNames.containsKey(roomId) && !roomNames.get(roomId).isEmpty()
                        ? roomNames.get(roomId) : s.name;
                s.avatar = roomAvatars.get(roomId);
                core.db.upsertSession(s);
                core.refreshSessions();
            }
        }
        JSONObject leave = rooms.optJSONObject("leave");
        if (leave != null) {
            for (String roomId : keys(leave)) {
                Session s = core.db.session(acc.id, roomId);
                if (s != null) {
                    s.joined = false;
                    core.db.upsertSession(s);
                }
            }
            core.refreshSessions();
        }
    }

    private void handleRoom(String roomId, JSONObject room) throws Exception {
        if (room == null) return;
        JSONObject state = room.optJSONObject("state");
        applyStateEvents(roomId, state == null ? null : state.optJSONArray("events"), null);

        Session s = core.ensureSession(acc.id, roomId, displayName(roomId), kindOf(roomId));
        boolean changed = false;
        String name = displayName(roomId);
        if (!name.equals(s.name)) {
            s.name = name;
            changed = true;
        }
        String av = avatarOf(roomId);
        if (av != null && !av.equals(s.avatar)) {
            s.avatar = av;
            changed = true;
        }
        String kind = kindOf(roomId);
        if (!kind.equals(s.kind)) {
            s.kind = kind;
            changed = true;
        }
        if (!s.joined) {
            s.joined = true;
            changed = true;
        }
        if (changed) core.db.upsertSession(s);
        rememberDmPeer(roomId);

        JSONObject timeline = room.optJSONObject("timeline");
        JSONArray events = timeline == null ? null : timeline.optJSONArray("events");
        if (events != null) applyTimeline(roomId, events);

        JSONObject unread = room.optJSONObject("unread_notifications");
        if (unread != null && unread.optInt("notification_count") > 0 && !roomId.equals(core.openPeer)) {
            // 只做提醒，实际未读数由逐条消息累加，避免与本地已读冲突
        }

        JSONObject ephemeral = room.optJSONObject("ephemeral");
        JSONArray eph = ephemeral == null ? null : ephemeral.optJSONArray("events");
        if (eph != null) {
            for (int i = 0; i < eph.length(); i++) {
                JSONObject ev = eph.optJSONObject(i);
                if (ev == null) continue;
                String type = ev.optString("type");
                JSONObject content = ev.optJSONObject("content");
                if (content == null) continue;
                if ("m.typing".equals(type)) {
                    JSONArray ids = content.optJSONArray("user_ids");
                    java.util.List<String> users = new ArrayList<>();
                    if (ids != null) {
                        for (int k = 0; k < ids.length(); k++) {
                            String uid = ids.optString(k);
                            if (!acc.userId.equals(uid)) users.add(uid);
                        }
                    }
                    core.dispatchTyping(acc.id, roomId, !users.isEmpty());
                    core.dispatchTypingUsers(acc.id, roomId, users);
                } else if ("m.receipt".equals(type)) {
                    boolean receiptChanged = false;
                    for (String eid : keys(content)) {
                        JSONObject read = content.optJSONObject(eid);
                        if (read == null) continue;
                        JSONObject mr = read.optJSONObject("m.read");
                        if (mr == null) continue;
                        for (String uid : keys(mr)) {
                            if (acc.userId.equals(uid)) continue;
                            Long ts = eventTs.get(roomId + "|" + eid);
                            long when = ts == null ? System.currentTimeMillis() : ts;
                            core.db.addReadReceipt(acc.id, roomId, eid, uid, when);
                            core.db.markReadByMsgId(acc.id, eid);
                            if (ts != null) core.db.setPeerReadTs(acc.id, roomId, ts);
                            receiptChanged = true;
                        }
                    }
                    if (receiptChanged) core.dispatchMessages(acc.id, roomId);
                }
            }
        }
    }

    private void applyStateEvents(String roomId, JSONArray events, Session session) {
        if (events != null && containsEncryption(events)) encryptedRooms.add(roomId);
        if (events == null) return;
        for (int i = 0; i < events.length(); i++) {
            JSONObject ev = events.optJSONObject(i);
            if (ev == null) continue;
            String type = ev.optString("type");
            JSONObject content = ev.optJSONObject("content");
            if (content == null) continue;
            if ("m.room.name".equals(type)) {
                roomNames.put(roomId, content.optString("name"));
            } else if ("m.room.avatar".equals(type)) {
                roomAvatars.put(roomId, content.optString("url"));
            } else if ("m.room.topic".equals(type)) {
                roomTopics.put(roomId, content.optString("topic"));
            } else if ("m.room.member".equals(type)) {
                String uid = ev.optString("state_key");
                if ("join".equals(content.optString("membership"))) {
                    memberMap(roomId).put(uid, new String[]{
                            content.optString("displayname", localpart(uid)),
                            content.optString("avatar_url", "")});
                } else {
                    memberMap(roomId).remove(uid);
                }
            }
        }
    }

    /** 把 Matrix 的各种 msgtype 落到本地消息模型上；加密附件把密钥拼进 mediaUrl 供下载时解密。 */
    private static boolean isRenderable(String type) {
        return "m.room.message".equals(type) || "m.room.encrypted".equals(type)
                || "m.sticker".equals(type)
                || "m.poll.start".equals(type) || "org.matrix.msc3381.poll.start".equals(type)
                || "m.poll.response".equals(type) || "org.matrix.msc3381.poll.response".equals(type);
    }

    /** 投票：把问题、选项和已选项落成可读文本，先保证任何客户端发的投票都能看见。 */
    private static void fillPoll(Msg m, String type, JSONObject c) {
        StringBuilder sb = new StringBuilder();
        if (type.contains("poll.response")) {
            JSONArray ans = c.optJSONArray("answers");
            sb.append("📊 投票回应");
            if (ans != null && ans.length() > 0) {
                sb.append("：");
                for (int i = 0; i < ans.length(); i++) {
                    if (i > 0) sb.append("、");
                    sb.append(ans.optString(i));
                }
            }
        } else {
            String q = textOf(c.opt("question"));
            if (q.isEmpty()) q = c.optString("body");
            sb.append("📊 投票：").append(q);
            JSONArray answers = c.optJSONArray("answers");
            if (answers != null) {
                for (int i = 0; i < answers.length(); i++) {
                    JSONObject a = answers.optJSONObject(i);
                    if (a == null) continue;
                    String t = textOf(a.opt("text"));
                    if (t.isEmpty()) t = a.optString("org.matrix.msc1767.text", a.optString("body", a.optString("id")));
                    sb.append("\n").append(i + 1).append(". ").append(t);
                }
            }
        }
        m.kind = "notice";
        m.body = sb.toString();
    }

    private static String textOf(Object o) {
        if (o == null) return "";
        if (o instanceof String) return (String) o;
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            String t = j.optString("org.matrix.msc1767.text", "");
            if (!t.isEmpty()) return t;
            return j.optString("body", j.optString("text", ""));
        }
        return String.valueOf(o);
    }

    private static void fillFromContent(Msg m, String msgtype, JSONObject c, String senderName) {
        String body = c.optString("body");
        JSONObject info = c.optJSONObject("info");
        JSONObject file = c.optJSONObject("file");
        String url = c.optString("url");
        String key = "", iv = "", sha = "";
        if (file != null) {
            if (url.isEmpty()) url = file.optString("url");
            JSONObject k = file.optJSONObject("key");
            if (k != null) key = k.optString("k");
            iv = file.optString("iv");
            JSONObject h = file.optJSONObject("hashes");
            if (h != null) sha = h.optString("sha256");
        }
        if (!key.isEmpty() && !iv.isEmpty()) {
            url = url + "|k=" + key + "|iv=" + iv + "|sha=" + sha;
        }
        m.mediaUrl = url;
        m.mediaSize = info == null ? 0 : info.optLong("size");
        if ("m.image".equals(msgtype)) {
            m.kind = "image";
            m.body = body;
        } else if ("m.file".equals(msgtype)) {
            m.kind = "file";
            m.body = body;
        } else if ("m.audio".equals(msgtype)) {
            m.kind = "file";
            m.body = "🎵 " + body;
        } else if ("m.video".equals(msgtype)) {
            m.kind = "file";
            m.body = "🎬 " + body;
        } else if ("m.location".equals(msgtype)) {
            m.kind = "text";
            m.body = "📍 " + c.optString("geo_uri", body);
        } else if ("m.emote".equals(msgtype)) {
            m.kind = "text";
            m.body = "* " + senderName + " " + body;
        } else if ("m.notice".equals(msgtype)) {
            m.kind = "notice";
            m.body = body;
        } else {
            m.kind = "text";
            m.body = body.isEmpty() ? "[" + msgtype + "]" : body;
        }
        JSONObject rel = c.optJSONObject("m.relates_to");
        JSONObject inReply = rel == null ? null : rel.optJSONObject("m.in_reply_to");
        if (inReply != null) {
            m.replyTo = inReply.optString("event_id");
            String raw = m.body == null ? "" : m.body;
            String quote = "";
            if (raw.startsWith(">")) {
                String[] lines = raw.split("\n", -1);
                StringBuilder q = new StringBuilder();
                int i = 0;
                while (i < lines.length && lines[i].startsWith(">")) {
                    q.append(lines[i].substring(1).trim()).append(' ');
                    i++;
                }
                while (i < lines.length && lines[i].trim().isEmpty()) i++;
                StringBuilder rest = new StringBuilder();
                while (i < lines.length) {
                    if (rest.length() > 0) rest.append('\n');
                    rest.append(lines[i]);
                    i++;
                }
                quote = q.toString().trim();
                if (rest.length() > 0) raw = rest.toString();
            }
            if (!quote.isEmpty()) {
                int lt = quote.indexOf('<');
                int gt = quote.indexOf('>', lt + 1);
                if (lt >= 0 && gt > lt) {
                    m.replySender = quote.substring(lt + 1, gt);
                    quote = quote.substring(gt + 1).trim();
                }
                m.replyBody = quote;
            }
            m.body = raw;
        }
    }

    private void applyTimeline(String roomId, JSONArray events) {
        for (int i = 0; i < events.length(); i++) {
            JSONObject ev = events.optJSONObject(i);
            if (ev == null) continue;
            String type = ev.optString("type");
            String sender = ev.optString("sender");
            String eid = ev.optString("event_id");
            long ts = ev.optLong("origin_server_ts", System.currentTimeMillis());
            JSONObject content = ev.optJSONObject("content");
            boolean wasEncrypted = "m.room.encrypted".equals(type);
            JSONObject clear = null;
            if (wasEncrypted) {
                if (crypto != null) clear = crypto.decrypt(ev, roomId);
                if (clear != null) {
                    type = clear.optString("type");
                    content = clear.optJSONObject("content");
                }
                if (content == null) continue;
            }
            if (content == null) continue;

            if ("m.room.member".equals(type)) {
                applyStateEvents(roomId, new JSONArray().put(ev), null);
                continue;
            }
            if ("m.room.redaction".equals(type)) {
                core.db.markRedacted(acc.id, content.optString("redacts"));
                core.dispatchMessages(acc.id, roomId);
                continue;
            }
            if (!isRenderable(type)) continue;
            if (sender.equals(acc.userId)) {
                eventTs.put(roomId + "|" + eid, ts);
                continue;   // 自己发的消息已本地入库
            }
            if (core.db.exists(acc.id, eid)) continue;

            Msg m = new Msg();
            m.accountId = acc.id;
            m.peerId = roomId;
            m.msgId = eid;
            m.senderId = sender;
            m.senderName = senderName(roomId, sender);
            m.ts = ts;
            m.outgoing = false;
            m.state = "ok";
            if (wasEncrypted && clear == null) {
                m.kind = "notice";
                m.body = "🔒 这条消息暂时无法解密（缺少房间密钥）";
            } else if (type.contains("poll.")) {
                fillPoll(m, type, content);
            } else if ("m.sticker".equals(type)) {
                fillFromContent(m, "m.image", content, m.senderName);
                if (m.body == null || m.body.isEmpty()) m.body = "贴纸";
            } else {
                fillFromContent(m, content.optString("msgtype"), content, m.senderName);
            }
            String display = displayName(roomId);
            String kind = kindOf(roomId);
            core.onIncoming(acc.id, roomId, m, display, kind, !roomId.equals(core.openPeer));
        }
        core.refreshSessions();
    }

    private Map<String, String[]> memberMap(String roomId) {
        Map<String, String[]> m = members.get(roomId);
        if (m == null) {
            m = new HashMap<>();
            members.put(roomId, m);
        }
        return m;
    }

    private boolean isPeerUser(Session s, String uid) {
        Map<String, String[]> m = members.get(s.peerId);
        return m != null && m.containsKey(uid);
    }

    private String kindOf(String roomId) {
        Map<String, String[]> m = members.get(roomId);
        if (m == null) return "dm";
        if (m.size() > 2) return "group";
        String name = roomNames.get(roomId);
        return name != null && !name.isEmpty() ? "group" : (m.size() <= 2 ? "dm" : "group");
    }

    /** 私聊房间里的对方用户 ID；群聊/找不到返回 null。 */
    private String dmPeer(String roomId) {
        Map<String, String[]> m = members.get(roomId);
        if (m == null || m.size() > 2) return null;
        for (String uid : m.keySet()) {
            if (!uid.equals(acc.userId)) return uid;
        }
        return null;
    }

    private void rememberDmPeer(String roomId) {
        String peer = dmPeer(roomId);
        if (peer == null || peer.isEmpty()) return;
        Session s = core.db.session(acc.id, roomId);
        if (s == null || s.isGroup()) return;
        String tag = "peer:" + peer;
        if (s.extra == null || !s.extra.contains(tag)) {
            s.extra = (s.extra == null || s.extra.isEmpty()) ? tag : s.extra + "," + tag;
            core.db.upsertSession(s);
        }
    }

    private String displayName(String roomId) {
        String name = roomNames.get(roomId);
        if (name != null && !name.isEmpty()) return name;
        Map<String, String[]> m = members.get(roomId);
        if (m != null) {
            for (Map.Entry<String, String[]> e : m.entrySet()) {
                if (!e.getKey().equals(acc.userId)) {
                    String n = e.getValue()[0];
                    if (n != null && !n.isEmpty()) return n;
                    return localpart(e.getKey());
                }
            }
        }
        return shortId(roomId);
    }

    private String avatarOf(String roomId) {
        String av = roomAvatars.get(roomId);
        if (av != null && !av.isEmpty()) return av;
        Map<String, String[]> m = members.get(roomId);
        if (m != null) {
            for (Map.Entry<String, String[]> e : m.entrySet()) {
                if (!e.getKey().equals(acc.userId) && e.getValue()[1] != null && !e.getValue()[1].isEmpty()) {
                    return e.getValue()[1];
                }
            }
        }
        return "";
    }

    private String senderName(String roomId, String userId) {
        Map<String, String[]> m = members.get(roomId);
        if (m != null) {
            String[] v = m.get(userId);
            if (v != null && v[0] != null && !v[0].isEmpty()) return v[0];
        }
        return localpart(userId);
    }

    private static String localpart(String uid) {
        if (uid == null) return "";
        if (uid.startsWith("@")) {
            int c = uid.indexOf(':');
            return c > 0 ? uid.substring(1, c) : uid.substring(1);
        }
        int at = uid.indexOf('@');
        return at > 0 ? uid.substring(0, at) : uid;
    }

    private static String shortId(String roomId) {
        String s = roomId.startsWith("!") ? roomId.substring(1) : roomId;
        int c = s.indexOf(':');
        return c > 0 ? s.substring(0, c) : s;
    }

    private static List<String> keys(JSONObject o) {
        List<String> out = new ArrayList<>();
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) out.add(it.next());
        return out;
    }

    // ---------------------------------------------------------------- 发送

    /** 加密房间：先用 Olm/Megolm 加密 content，再以 m.room.encrypted 发送；普通房间原样发。 */
    private void sendRoomContent(Session s, JSONObject content, Msg local, String msgtype) throws Exception {
        String type = "m.room.message";
        JSONObject out = content;
        if (isEncryptedRoom(s.peerId)) {
            MatrixCrypto c = crypto;
            if (c == null) throw new IOException("加密还没准备好，请等连接完成后重试");
            out = c.encryptForRoom(s.peerId, content);
            type = "m.room.encrypted";
        }
        String path = "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/send/" + enc(type) + "/" + enc(local.localId);
        JSONObject r = raw("PUT", path, out);
        String eid = r.optString("event_id");
        core.db.updateState(acc.id, local.localId, eid, "ok");
        eventTs.put(s.peerId + "|" + eid, local.ts);
        // 同步把会话预览换成本地明文，别让列表显示密文
        core.db.touchSession(acc.id, s.peerId, previewFor(msgtype, content), local.ts, false);
        core.dispatchMessages(acc.id, s.peerId);
    }

    private static String previewFor(String msgtype, JSONObject content) {
        if ("m.image".equals(msgtype)) return "[图片]";
        return content.optString("body", "[消息]");
    }

    boolean isEncryptedRoom(String roomId) {
        if (encryptedRooms.contains(roomId)) return true;
        Session s = core.db.session(acc.id, roomId);
        return s != null && s.extra != null && s.extra.contains("e2ee");
    }

    @Override
    public void sendText(Session s, String text, Msg local) {
        io.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("msgtype", "m.text");
                String sendBody = text;
                if (local != null && local.replyTo != null && !local.replyTo.isEmpty()) {
                    String who = local.replySender == null ? "" : local.replySender;
                    String prev = local.replyBody == null ? "" : local.replyBody;
                    if (prev.length() > 160) prev = prev.substring(0, 160) + "…";
                    sendBody = "> <" + who + "> " + prev.replace("\n", "\n> ") + "\n\n" + text;
                    JSONObject rel = new JSONObject();
                    JSONObject inReply = new JSONObject();
                    inReply.put("event_id", local.replyTo);
                    rel.put("m.in_reply_to", inReply);
                    body.put("m.relates_to", rel);
                }
                body.put("body", sendBody);
                sendRoomContent(s, body, local, "m.text");
            } catch (Exception e) {
                core.db.markFailed(acc.id, local.localId);
                core.dispatchMessages(acc.id, s.peerId);
                core.toast("发送失败：" + msg(e));
            }
        });
    }

    @Override
    public void sendImage(Session s, File file, Msg local) {
        io.execute(() -> {
            try {
                byte[] bytes = readAll(file);
                String mime = java.net.URLConnection.guessContentTypeFromName(file.getName());
                if (mime == null || !mime.startsWith("image/")) mime = "image/jpeg";
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getAbsolutePath(), o);
                JSONObject info = new JSONObject();
                info.put("mimetype", mime);
                info.put("size", bytes.length);
                if (o.outWidth > 0) {
                    info.put("w", o.outWidth);
                    info.put("h", o.outHeight);
                }
                JSONObject body = new JSONObject();
                body.put("msgtype", "m.image");
                body.put("body", file.getName());
                body.put("info", info);
                String upload = "/_matrix/media/v3/upload?filename=" + Uri.encode(file.getName());
                if (isEncryptedRoom(s.peerId)) {
                    // 加密房间：附件本体也用 AES-CTR 加密后再上传，密钥随事件一起被 Megolm 加密
                    byte[] key = new byte[32];
                    byte[] iv = new byte[16];
                    new SecureRandom().nextBytes(key);
                    new SecureRandom().nextBytes(iv);
                    byte[] cipher = aesCtr(bytes, key, iv, Cipher.ENCRYPT_MODE);
                    String up = rawUpload(upload, cipher, "application/octet-stream").optString("content_uri");
                    JSONObject f = new JSONObject();
                    f.put("url", up);
                    f.put("v", "v2");
                    f.put("iv", b64(iv));
                    JSONObject k = new JSONObject();
                    k.put("alg", "AES-CTR");
                    k.put("kty", "oct");
                    k.put("key_ops", new JSONArray().put("encrypt").put("decrypt"));
                    k.put("k", b64u(key));
                    k.put("ext", true);
                    f.put("key", k);
                    JSONObject h = new JSONObject();
                    h.put("sha256", b64(MessageDigest.getInstance("SHA-256").digest(bytes)));
                    f.put("hashes", h);
                    body.put("file", f);
                } else {
                    String mxc = rawUpload(upload, bytes, mime).optString("content_uri");
                    body.put("url", mxc);
                }
                sendRoomContent(s, body, local, "m.image");
            } catch (Exception e) {
                core.db.markFailed(acc.id, local.localId);
                core.dispatchMessages(acc.id, s.peerId);
                core.toast("图片发送失败：" + msg(e));
            }
        });
    }

    @Override
    public void sendFile(Session s, File file, Msg local) {
        io.execute(() -> {
            try {
                byte[] bytes = readAll(file);
                String mime = java.net.URLConnection.guessContentTypeFromName(file.getName());
                if (mime == null) mime = "application/octet-stream";
                JSONObject info = new JSONObject();
                info.put("mimetype", mime);
                info.put("size", bytes.length);
                JSONObject body = new JSONObject();
                body.put("msgtype", "m.file");
                body.put("body", file.getName());
                body.put("info", info);
                String upload = "/_matrix/media/v3/upload?filename=" + Uri.encode(file.getName());
                if (isEncryptedRoom(s.peerId)) {
                    byte[] key = new byte[32];
                    byte[] iv = new byte[16];
                    new SecureRandom().nextBytes(key);
                    new SecureRandom().nextBytes(iv);
                    byte[] cipher = aesCtr(bytes, key, iv, Cipher.ENCRYPT_MODE);
                    String up = rawUpload(upload, cipher, "application/octet-stream").optString("content_uri");
                    body.put("file", fileObj(up, bytes, key, iv));
                } else {
                    String mxc = rawUpload(upload, bytes, mime).optString("content_uri");
                    body.put("url", mxc);
                }
                sendRoomContent(s, body, local, "m.file");
            } catch (Exception e) {
                core.db.markFailed(acc.id, local.localId);
                core.dispatchMessages(acc.id, s.peerId);
                core.toast("文件发送失败：" + msg(e));
            }
        });
    }

    private static JSONObject fileObj(String mxc, byte[] plain, byte[] key, byte[] iv) throws Exception {
        JSONObject f = new JSONObject();
        f.put("url", mxc);
        f.put("v", "v2");
        f.put("iv", b64(iv));
        JSONObject k = new JSONObject();
        k.put("alg", "AES-CTR");
        k.put("kty", "oct");
        k.put("key_ops", new JSONArray().put("encrypt").put("decrypt"));
        k.put("k", b64u(key));
        k.put("ext", true);
        f.put("key", k);
        JSONObject h = new JSONObject();
        h.put("sha256", b64(MessageDigest.getInstance("SHA-256").digest(plain)));
        f.put("hashes", h);
        return f;
    }

    @Override
    public void sendTyping(String peerId, boolean typing) {
        io.execute(() -> {
            try {
                JSONObject b = new JSONObject();
                b.put("typing", typing);
                b.put("timeout", 10000);
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(peerId) + "/typing/" + enc(acc.userId), b);
            } catch (Exception ignored) {
            }
        });
    }

    @Override
    public void markRead(Session s, String eventId) {
        if (!core.accounts.sendReadReceipts()) return;
        io.execute(() -> {
            try {
                String eid = eventId;
                if (eid == null || eid.isEmpty()) {
                    Msg last = core.db.lastMessage(acc.id, s.peerId);
                    if (last == null || last.msgId.isEmpty()) return;
                    eid = last.msgId;
                }
                String path = "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/receipt/m.read/" + enc(eid);
                raw("POST", path, new JSONObject());
            } catch (Exception ignored) {
            }
        });
    }

    @Override
    public void deleteMessage(Session s, Msg m) {
        io.execute(() -> {
            try {
                String eid = m.msgId;
                if (eid == null || eid.isEmpty()) {
                    core.db.deleteMessage(acc.id, m.id);
                    core.dispatchMessages(acc.id, s.peerId);
                    return;
                }
                String txn = "r" + System.currentTimeMillis();
                JSONObject body = new JSONObject();
                body.put("reason", "");
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/redact/" + enc(eid) + "/" + txn, body);
                core.db.markRedacted(acc.id, eid);
                core.dispatchMessages(acc.id, s.peerId);
                core.toast("服务器已确认撤回");
            } catch (Exception e) {
                core.toast("撤回失败：" + msg(e));
            }
        });
    }

    // ---------------- 设备验证（供 UI 调用） ----------------

    public boolean hasCrypto() {
        return crypto != null;
    }

    public List<String[]> verificationRequests() {
        return crypto == null ? new ArrayList<>() : crypto.verificationRequests();
    }

    public List<Integer> acceptVerification(String flowId) {
        return crypto == null ? new ArrayList<>() : crypto.acceptVerification(flowId);
    }

    public List<Integer> sasDecimals(String flowId) {
        return crypto == null ? new ArrayList<>() : crypto.sasDecimals(flowId);
    }

    public void confirmSas(String flowId) {
        if (crypto != null) crypto.confirmSas(flowId);
    }

    public void cancelVerification(String flowId) {
        if (crypto != null) crypto.cancelVerification(flowId);
    }

    @Override
    public void loadHistory(Session s, int limit) {
        historyEnd.remove(s.peerId);
        fetchHistory(s, limit, null);
    }

    @Override
    public void loadMoreHistory(Session s, int limit) {
        fetchHistory(s, limit, historyEnd.get(s.peerId));
    }

    private void fetchHistory(Session s, int limit, String from) {
        io.execute(() -> {
            loadRoomMeta(s);
            try {
                String path = "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/messages?dir=b&limit=" + limit;
                if (from != null && !from.isEmpty()) path += "&from=" + enc(from);
                JSONObject r = raw("GET", path, null);
                String next = r.optString("end", "");
                if (next.isEmpty() || next.equals(from)) historyEnd.remove(s.peerId);
                else historyEnd.put(s.peerId, next);
                JSONArray chunk = r.optJSONArray("chunk");
                if (chunk == null) return;
                for (int i = chunk.length() - 1; i >= 0; i--) {
                    JSONObject ev = chunk.optJSONObject(i);
                    if (ev == null) continue;
                    String et = ev.optString("type");
                    if (!isRenderable(et)) continue;
                    String eid = ev.optString("event_id");
                    if (core.db.exists(acc.id, eid)) continue;
                    JSONObject c = ev.optJSONObject("content");
                    if (c == null) continue;
                    boolean wasEnc = "m.room.encrypted".equals(et);
                    if (wasEnc) {
                        JSONObject clear = crypto == null ? null : crypto.decrypt(ev, s.peerId);
                        if (clear != null) {
                            et = clear.optString("type");
                            c = clear.optJSONObject("content");
                        } else {
                            et = "";
                        }
                    }
                    if (c == null) continue;
                    String sender = ev.optString("sender");
                    Msg m = new Msg();
                    m.accountId = acc.id;
                    m.peerId = s.peerId;
                    m.msgId = eid;
                    m.senderId = sender;
                    m.senderName = senderName(s.peerId, sender);
                    m.ts = ev.optLong("origin_server_ts");
                    m.outgoing = sender.equals(acc.userId);
                    String mt = c.optString("msgtype");
                    if (wasEnc && "".equals(et)) {
                        m.kind = "notice";
                        m.body = "🔒 这条消息暂时无法解密（缺少房间密钥）";
                    } else if (et.contains("poll.")) {
                        fillPoll(m, et, c);
                    } else if ("m.sticker".equals(et)) {
                        fillFromContent(m, "m.image", c, m.senderName);
                        if (m.body == null || m.body.isEmpty()) m.body = "贴纸";
                    } else {
                        fillFromContent(m, mt, c, m.senderName);
                    }
                    core.db.insert(m);
                    eventTs.put(s.peerId + "|" + eid, m.ts);
                }
                core.dispatchMessages(acc.id, s.peerId);
            } catch (Exception ignored) {
            }
        });
    }

    /** 打开房间时补一次状态：名字、头像、成员、是否加密。懒加载成员时 sync 里可能没有这些。 */
    private void loadRoomMeta(Session s) {
        if (s == null) return;
        try {
            JSONArray st = rawArray("GET", "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/state", null);
            if (st == null) return;
            applyStateEvents(s.peerId, st, s);
            boolean changed = false;
            String nm = displayName(s.peerId);
            if (nm != null && !nm.isEmpty() && !nm.equals(s.name)) { s.name = nm; changed = true; }
            String av = avatarOf(s.peerId);
            if (av != null && !av.equals(s.avatar)) { s.avatar = av; changed = true; }
            String kd = kindOf(s.peerId);
            if (kd != null && !kd.equals(s.kind) && !s.isGroup()) { s.kind = kd; changed = true; }
            if (encryptedRooms.contains(s.peerId) && !s.extra.contains("e2ee")) {
                s.extra = s.extra.isEmpty() ? "e2ee" : s.extra + ",e2ee";
                changed = true;
            }
            if (changed) { core.db.upsertSession(s); core.refreshSessions(); }
            rememberDmPeer(s.peerId);
        } catch (Exception ignored) {
        }
    }

    private static boolean containsEncryption(JSONArray events) {
        for (int i = 0; i < events.length(); i++) {
            JSONObject ev = events.optJSONObject(i);
            if (ev != null && "m.room.encryption".equals(ev.optString("type"))) return true;
        }
        return false;
    }

    private JSONArray rawArray(String method, String pathAndQuery, JSONObject body) throws Exception {
        HttpUrl url = HttpUrl.parse(baseUrl() + pathAndQuery);
        if (url == null) throw new IOException("服务器地址无效");
        Request.Builder rb = new Request.Builder().url(url).header("Authorization", "Bearer " + token());
        if ("GET".equals(method)) rb.get();
        else rb.method(method, body == null ? null : RequestBody.create(body.toString(), JSON));
        Response resp = http.newCall(rb.build()).execute();
        String text = resp.body() == null ? "" : resp.body().string();
        if (!resp.isSuccessful()) throw new IOException(errText(resp.code(), text));
        return text.isEmpty() ? new JSONArray() : new JSONArray(text);
    }

    // ---------------------------------------------------------------- 房间与搜索

    @Override
    public void joinRoom(String idOrAlias, Callback<String> cb) {
        io.execute(() -> {
            try {
                String id = idOrAlias.trim();
                String path;
                if (id.startsWith("#") || id.startsWith("!")) {
                    String alias = id.replace("#", "%23");
                    path = "/_matrix/client/v3/join/" + alias;
                } else if (id.contains(":") && !id.startsWith("@")) {
                    path = "/_matrix/client/v3/join/" + enc("#" + id);
                } else {
                    cb.onErr("请输入房间地址，如 #room:server.org 或 !id:server.org");
                    return;
                }
                JSONObject r = raw("POST", path, new JSONObject());
                String roomId = r.optString("room_id");
                core.ensureSession(acc.id, roomId, shortId(roomId), "group");
                cb.onOk(roomId);
            } catch (Exception e) {
                cb.onErr(msg(e));
            }
        });
    }

    @Override
    public void searchPublicRooms(String q, Callback<List<RoomInfo>> cb) {
        io.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("limit", 30);
                JSONObject filter = new JSONObject();
                filter.put("generic_search_term", q);
                body.put("filter", filter);
                JSONObject r = raw("POST", "/_matrix/client/v3/publicRooms", body);
                List<RoomInfo> list = new ArrayList<>();
                JSONArray chunk = r.optJSONArray("chunk");
                if (chunk != null) {
                    for (int i = 0; i < chunk.length(); i++) {
                        JSONObject o = chunk.optJSONObject(i);
                        if (o == null) continue;
                        RoomInfo ri = new RoomInfo();
                        ri.id = o.optString("room_id");
                        ri.name = o.optString("name", o.optString("canonical_alias", ri.id));
                        ri.topic = o.optString("topic");
                        ri.avatar = o.optString("avatar_url");
                        ri.members = o.optInt("num_joined_members");
                        list.add(ri);
                    }
                }
                cb.onOk(list);
            } catch (Exception e) {
                cb.onErr(msg(e));
            }
        });
    }

    @Override
    public void searchUsers(String q, Callback<List<UserInfo>> cb) {
        io.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("search_term", q);
                body.put("limit", 20);
                JSONObject r = raw("POST", "/_matrix/client/v3/user_directory/search", body);
                List<UserInfo> list = new ArrayList<>();
                JSONArray results = r.optJSONArray("results");
                if (results != null) {
                    for (int i = 0; i < results.length(); i++) {
                        JSONObject o = results.optJSONObject(i);
                        if (o == null) continue;
                        UserInfo u = new UserInfo();
                        u.id = o.optString("user_id");
                        u.name = o.optString("display_name", localpart(u.id));
                        u.avatar = o.optString("avatar_url");
                        list.add(u);
                    }
                }
                if (list.isEmpty() && Addr.validMatrixId(q)) {
                    // 服务器目录搜不到中文显示名时，只要用户输的是完整合法 ID，也允许直接开会话
                    UserInfo u = new UserInfo();
                    u.id = q;
                    u.name = localpart(q);
                    list.add(u);
                }
                cb.onOk(list);
            } catch (Exception e) {
                cb.onErr(msg(e));
            }
        });
    }

    @Override
    public void addContact(String userId, Callback<String> cb) {
        io.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("preset", "trusted_private_chat");
                body.put("is_direct", true);
                JSONArray invite = new JSONArray();
                invite.put(userId);
                body.put("invite", invite);
                JSONObject r = raw("POST", "/_matrix/client/v3/createRoom", body);
                String roomId = r.optString("room_id");
                Session s = core.ensureSession(acc.id, roomId, localpart(userId), "dm");
                memberMap(roomId).put(userId, new String[]{localpart(userId), ""});
                memberMap(roomId).put(acc.userId, new String[]{acc.shortName(), ""});
                core.db.upsertSession(s);
                cb.onOk(roomId);
            } catch (Exception e) {
                cb.onErr(msg(e));
            }
        });
    }

    public void inviteToRoom(String roomId, String userId, Callback<String> cb) {
        io.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("user_id", userId);
                raw("POST", "/_matrix/client/v3/rooms/" + enc(roomId) + "/invite", body);
                cb.onOk("");
            } catch (Exception e) {
                cb.onErr(msg(e));
            }
        });
    }

    @Override
    public void removeContact(String userId, Callback<String> cb) {
        cb.onOk("");
    }

    @Override
    public void acceptInvite(String roomId) {
        io.execute(() -> {
            try {
                raw("POST", "/_matrix/client/v3/rooms/" + enc(roomId) + "/join", new JSONObject());
                Session s = core.db.session(acc.id, roomId);
                if (s == null) s = core.ensureSession(acc.id, roomId, displayName(roomId), "group");
                s.joined = true;
                core.db.upsertSession(s);
                core.refreshSessions();
            } catch (Exception e) {
                core.toast("加入失败：" + msg(e));
            }
        });
    }

    @Override
    public void leaveRoom(String peerId) {
        io.execute(() -> {
            try {
                raw("POST", "/_matrix/client/v3/rooms/" + enc(peerId) + "/leave", new JSONObject());
                core.db.deleteSession(acc.id, peerId);
                core.refreshSessions();
            } catch (Exception e) {
                core.toast("退出失败：" + msg(e));
            }
        });
    }

    @Override
    public void updateProfile(String displayName, File avatar, Callback<String> cb) {
        io.execute(() -> {
            try {
                if (displayName != null && !displayName.isEmpty()) {
                    JSONObject b = new JSONObject();
                    b.put("displayname", displayName);
                    raw("PUT", "/_matrix/client/v3/profile/" + enc(acc.userId) + "/displayname", b);
                    acc.displayName = displayName;
                }
                if (avatar != null && avatar.exists()) {
                    byte[] bytes = readAll(avatar);
                    String mxc = rawUpload("/_matrix/media/v3/upload?filename=" + Uri.encode(avatar.getName()), bytes, "image/*")
                            .optString("content_uri");
                    JSONObject b = new JSONObject();
                    b.put("avatar_url", mxc);
                    raw("PUT", "/_matrix/client/v3/profile/" + enc(acc.userId) + "/avatar_url", b);
                    acc.avatarUrl = mxc;
                }
                core.accounts.save(acc);
                cb.onOk("");
            } catch (Exception e) {
                cb.onErr(msg(e));
            }
        });
    }

    @Override
    public void members(String peerId, Callback<List<UserInfo>> cb) {
        io.execute(() -> {
            try {
                JSONObject r = raw("GET", "/_matrix/client/v3/rooms/" + enc(peerId) + "/joined_members", null);
                JSONObject joined = r.optJSONObject("joined");
                String creator = "";
                java.util.Map<String, Integer> power = new java.util.HashMap<>();
                int adminLevel = 50;
                try {
                    JSONObject create = raw("GET", "/_matrix/client/v3/rooms/" + enc(peerId)
                            + "/state/m.room.create", null);
                    creator = create.optString("creator", "");
                } catch (Exception ignored) {
                }
                try {
                    JSONObject pl = raw("GET", "/_matrix/client/v3/rooms/" + enc(peerId)
                            + "/state/m.room.power_levels", null);
                    JSONObject users = pl.optJSONObject("users");
                    if (users != null) {
                        for (String uid : keys(users)) power.put(uid, users.optInt(uid, 0));
                    }
                    adminLevel = 50;
                } catch (Exception ignored) {
                }
                List<UserInfo> list = new ArrayList<>();
                if (joined != null && joined.length() == 2) {
                    for (String uid : keys(joined)) {
                        if (uid.equals(acc.userId)) continue;
                        Session dm = core.db.session(acc.id, peerId);
                        if (dm != null && !dm.isGroup()) {
                            String tag = "peer:" + uid;
                            if (dm.extra == null || !dm.extra.contains(tag)) {
                                dm.extra = (dm.extra == null || dm.extra.isEmpty()) ? tag : dm.extra + "," + tag;
                                core.db.upsertSession(dm);
                                core.refreshSessions();
                            }
                        }
                    }
                }
                if (joined != null) {
                    for (String uid : keys(joined)) {
                        JSONObject o = joined.optJSONObject(uid);
                        UserInfo u = new UserInfo();
                        u.id = uid;
                        u.name = o == null ? localpart(uid) : o.optString("display_name", localpart(uid));
                        u.avatar = o == null ? "" : o.optString("avatar_url");
                        u.friend = uid.equals(acc.userId);
                        Integer pw = power.get(uid);
                        u.power = pw == null ? 0 : pw;
                        u.creator = !creator.isEmpty() && creator.equals(uid);
                        u.admin = u.creator || u.power >= adminLevel;
                        list.add(u);
                    }
                }
                cb.onOk(list);
            } catch (Exception e) {
                cb.onErr(msg(e));
            }
        });
    }

    @Override
    public InputStream openMedia(String url) throws Exception {
        if (url == null || url.isEmpty()) throw new IOException("空地址");
        String key = "", iv = "", sha = "";
        int bar = url.indexOf('|');
        if (bar > 0) {
            String meta = url.substring(bar + 1);
            url = url.substring(0, bar);
            for (String kv : meta.split("\\|")) {
                int eq = kv.indexOf('=');
                if (eq <= 0) continue;
                String k = kv.substring(0, eq), v = kv.substring(eq + 1);
                if ("k".equals(k)) key = v;
                else if ("iv".equals(k)) iv = v;
                else if ("sha".equals(k)) sha = v;
            }
        }
        String real;
        if (url.startsWith("mxc://")) {
            String rest = url.substring(6);
            int slash = rest.indexOf('/');
            if (slash < 0) throw new IOException("bad mxc");
            String server = rest.substring(0, slash);
            String id = rest.substring(slash + 1);
            real = baseUrl() + "/_matrix/media/v3/download/" + server + "/" + id + "?allow_redirect=true";
        } else {
            real = url;
        }
        Request req = new Request.Builder().url(real).header("Authorization", "Bearer " + token()).build();
        Response resp = mediaHttp.newCall(req).execute();
        if (!resp.isSuccessful()) {
            resp.close();
            throw new IOException("图片下载失败 " + resp.code());
        }
        ResponseBody b = resp.body();
        if (b == null) return null;
        if (key.isEmpty() || iv.isEmpty()) return b.byteStream();
        try {
            byte[] cipher = b.bytes();
            byte[] plain = aesCtr(cipher, b64d(key), b64d(iv));
            if (!sha.isEmpty()) {
                String got = b64(MessageDigest.getInstance("SHA-256").digest(plain));
                if (!got.equals(sha)) throw new IOException("附件校验失败");
            }
            return new java.io.ByteArrayInputStream(plain);
        } finally {
            resp.close();
        }
    }

    static byte[] aesCtr(byte[] in, byte[] key, byte[] iv) throws Exception {
        return aesCtr(in, key, iv, Cipher.DECRYPT_MODE);
    }

    static byte[] aesCtr(byte[] in, byte[] key, byte[] iv, int mode) throws Exception {
        Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return c.doFinal(in);
    }

    static String b64(byte[] b) {
        return Base64.getEncoder().withoutPadding().encodeToString(b);
    }

    static String b64u(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static byte[] b64d(String s) {
        try {
            return Base64.getUrlDecoder().decode(s);
        } catch (Exception e) {
            return Base64.getDecoder().decode(s);
        }
    }

    @Override
    public void enrichSession(Session s, Callback<Session> cb) {
        if (s == null || (s.avatar != null && !s.avatar.isEmpty())) {
            if (cb != null) cb.onOk(s);
            return;
        }
        io.execute(() -> {
            try {
                // 先看房间自己的头像（群/频道），没有再退到成员头像（私聊）
                try {
                    JSONObject ra = raw("GET", "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/state/m.room.avatar", null);
                    String ru = ra.optString("url");
                    if (ru != null && !ru.isEmpty()) {
                        s.avatar = ru;
                        core.db.upsertSession(s);
                        if (cb != null) cb.onOk(s);
                        return;
                    }
                } catch (Exception ignored) {
                }
                JSONObject r = raw("GET", "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/joined_members", null);
                JSONObject joined = r.optJSONObject("joined");
                if (joined == null) return;
                String av = "";
                int n = 0;
                java.util.Iterator<String> it = joined.keys();
                while (it.hasNext()) {
                    String uid = it.next();
                    JSONObject m = joined.optJSONObject(uid);
                    if (m == null) continue;
                    n++;
                    String a = m.optString("avatar_url");
                    if (uid.equals(acc.userId)) continue;
                    if (av.isEmpty() && a != null && !a.isEmpty()) av = a;
                    if (s.name == null || s.name.isEmpty() || s.name.equals(s.peerId)) {
                        String dn = m.optString("display_name");
                        if (dn != null && !dn.isEmpty()) s.name = dn;
                    }
                }
                if (n > 2) s.kind = "group";
                if (!av.isEmpty()) s.avatar = av;
                core.db.upsertSession(s);
                if (cb != null) cb.onOk(s);
            } catch (Exception e) {
                if (cb != null) cb.onErr(msg(e));
            }
        });
    }

    MatrixCrypto crypto() {
        return crypto;
    }

    /** 房间成员（含自己），用于把 Megolm 会话分发给每个人的设备。 */
    List<String> memberIds(String roomId) {
        Map<String, String[]> m = null;
        // 加密必须发给房间里的每一个人；这里不省这次请求，避免懒加载成员不全导致别人解不开
        try {
            JSONObject r = raw("GET", "/_matrix/client/v3/rooms/" + enc(roomId) + "/joined_members", null);
            JSONObject joined = r.optJSONObject("joined");
            if (joined != null) {
                Map<String, String[]> fresh = new HashMap<>();
                java.util.Iterator<String> it = joined.keys();
                while (it.hasNext()) {
                    String uid = it.next();
                    JSONObject u = joined.optJSONObject(uid);
                    fresh.put(uid, new String[]{u == null ? "" : u.optString("display_name"),
                            u == null ? "" : u.optString("avatar_url")});
                }
                members.put(roomId, fresh);
                m = fresh;
            }
        } catch (Exception ignored) {
            m = members.get(roomId);
        }
        List<String> out = new ArrayList<>();
        if (m != null) out.addAll(m.keySet());
        return out;
    }

    public String cryptoError() {
        return cryptoError == null ? "" : cryptoError;
    }

    /** 密钥上传/请求错误；为空表示链路没有报错。 */
    public String cryptoWarning() {
        MatrixCrypto c = crypto;
        return c == null ? "" : c.requestError();
    }

    /** 加密机当前状态（含最近一次密钥请求/解密错误），给界面和诊断页用。 */
    public String cryptoStatus() {
        MatrixCrypto c = crypto;
        if (c == null) return cryptoError();
        try {
            return c.status();
        } catch (Throwable t) {
            return String.valueOf(t.getMessage());
        }
    }

    /** 加密机按账号初始化一次；device_id 必须是当前 access token 绑定的那个。 */
    private void ensureCrypto() throws Exception {
        if (crypto != null) return;
        // 不能只信本地存的 deviceId：老版本、OAuth 迁移或服务器换绑后，
        // 本地可能留着一个和当前 token 不一致的旧 ID。密钥上传到错误设备上，
        // 表现就是“加密已开启、但所有消息都缺房间密钥”。这里每次都向服务器核对。
        try {
            JSONObject who = raw("GET", "/_matrix/client/v3/account/whoami", null);
            String did = who.optString("device_id");
            if (!did.isEmpty() && !did.equals(acc.deviceId)) {
                acc.deviceId = did;
                core.accounts.save(acc);
                // 设备身份变了，旧的加密库不能继续用；MatrixCrypto 的存储路径按设备 ID 隔离。
                crypto = null;
            }
        } catch (Exception ignored) {
            // whoami 失败不阻塞普通 sync，后面真要用加密再报错
        }
        if (acc.deviceId == null || acc.deviceId.isEmpty()) {
            throw new IOException("服务器没有返回 device_id，无法启用端到端加密");
        }
        try {
            crypto = MatrixCrypto.create(this, acc, core);
            cryptoError = "";
        } catch (Throwable t) {
            crypto = null;
            cryptoError = t.getMessage() == null ? t.toString() : t.getMessage();
            throw new IOException("加密初始化失败：" + cryptoError, t);
        }
    }

    public String cryptoDiagnostics() {
        StringBuilder sb = new StringBuilder();
        sb.append("加密核心：").append(crypto == null ? "未就绪" : "已加载").append("\n");
        if (cryptoError != null && !cryptoError.isEmpty()) {
            sb.append("最近错误：").append(cryptoError).append("\n");
        }
        if (crypto != null) {
            sb.append(crypto.status()).append("\n");
            java.util.Map<String, String> id = crypto.identity();
            if (id != null && !id.isEmpty()) {
                for (java.util.Map.Entry<String, String> e : id.entrySet()) {
                    String v = e.getValue() == null ? "" : e.getValue();
                    sb.append(e.getKey()).append("：")
                            .append(v.length() > 24 ? v.substring(0, 24) + "…" : v).append("\n");
                }
            }
        }
        sb.append("设备 ID：").append(acc.deviceId == null ? "—" : acc.deviceId);
        return sb.toString();
    }

    @Override
    public String capabilityNote() {
        return "Matrix：文字/图片/文件/语音/位置等消息、已读回执、正在输入、在线状态、"
                + "公开房间与用户搜索；端到端加密（Megolm）收发与加密附件。";
    }

    // ---------------------------------------------------------------- 底层请求

    JSONObject api(String method, String path, JSONObject body) throws Exception {
        return raw(method, path, body);
    }

    static String encSeg(String seg) {
        return Uri.encode(seg);
    }

    private String enc(String seg) {
        return Uri.encode(seg);
    }

    /** 直接按绝对路径发请求（路径里已经自行编码）。 */
    private JSONObject raw(String method, String pathAndQuery, JSONObject body) throws Exception {
        HttpUrl url = HttpUrl.parse(baseUrl() + pathAndQuery);
        if (url == null) throw new IOException("服务器地址无效");
        Request.Builder rb = new Request.Builder().url(url).header("Authorization", "Bearer " + token());
        RequestBody reqBody = body == null ? null : RequestBody.create(body.toString(), JSON);
        if ("GET".equals(method)) rb.get();
        else if ("PUT".equals(method)) rb.put(reqBody == null ? RequestBody.create("{}", JSON) : reqBody);
        else if ("POST".equals(method)) rb.post(reqBody == null ? RequestBody.create("{}", JSON) : reqBody);
        else rb.method(method, reqBody);
        Response resp = http.newCall(rb.build()).execute();
        String text = resp.body() == null ? "" : resp.body().string();
        if (!resp.isSuccessful()) throw new IOException(errText(resp.code(), text));
        return text.isEmpty() ? new JSONObject() : new JSONObject(text);
    }

    private JSONObject rawUpload(String pathAndQuery, byte[] bytes, String mime) throws Exception {
        HttpUrl url = HttpUrl.parse(baseUrl() + pathAndQuery);
        if (url == null) throw new IOException("服务器地址无效");
        Request req = new Request.Builder().url(url)
                .header("Authorization", "Bearer " + token())
                .post(RequestBody.create(bytes, MediaType.parse(mime)))
                .build();
        Response resp = http.newCall(req).execute();
        String text = resp.body() == null ? "" : resp.body().string();
        if (!resp.isSuccessful()) throw new IOException(errText(resp.code(), text));
        return new JSONObject(text);
    }

    private JSONObject call(String method, String[] segments, JSONObject body, boolean auth) throws Exception {
        HttpUrl.Builder ub = HttpUrl.parse(baseUrl() + "/").newBuilder();
        for (String s : segments) ub.addPathSegment(s);
        Request.Builder rb = new Request.Builder().url(ub.build());
        if (auth) rb.header("Authorization", "Bearer " + token());
        RequestBody reqBody = RequestBody.create(body == null ? "{}" : body.toString(), JSON);
        if ("GET".equals(method)) rb.get();
        else if ("POST".equals(method)) rb.post(reqBody);
        else rb.method(method, reqBody);
        Response resp = http.newCall(rb.build()).execute();
        String text = resp.body() == null ? "" : resp.body().string();
        if (!resp.isSuccessful()) throw new IOException(errText(resp.code(), text));
        return text.isEmpty() ? new JSONObject() : new JSONObject(text);
    }

    private static String errText(int code, String body) {
        try {
            JSONObject o = new JSONObject(body);
            String e = o.optString("error");
            String c = o.optString("errcode");
            if (!e.isEmpty()) return e + (c.isEmpty() ? "" : " (" + c + ")");
        } catch (Exception ignored) {
        }
        return "HTTP " + code;
    }

    private static String msg(Exception e) {
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    private static byte[] readAll(File f) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    // ---------------------------------------------------------------- 静态：登录/注册

    /** 用域名或 URL 解析真实 homeserver 地址（支持 .well-known）。 */
    public static String discover(String input) {
        String s = input.trim();
        if (s.isEmpty()) return "";
        if (s.startsWith("http")) {
            while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
            return s;
        }
        // 有些域名的裸域会 301 到 www，手机网络/IPv6 下这一跳偶尔失败，直接两个都试
        String[] hosts = s.startsWith("www.") ? new String[]{s}
                : new String[]{s, "www." + s};
        OkHttpClient c = new OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS).build();
        for (String h : hosts) {
            try {
                Response r = c.newCall(new Request.Builder()
                        .url("https://" + h + "/.well-known/matrix/client").build()).execute();
                if (r.isSuccessful() && r.body() != null) {
                    JSONObject o = new JSONObject(r.body().string());
                    JSONObject hs = o.optJSONObject("m.homeserver");
                    if (hs != null && !hs.optString("base_url").isEmpty()) {
                        String base = hs.optString("base_url");
                        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
                        return base;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return "https://" + s;
    }

    public static Account login(String serverInput, String user, String password) throws Exception {
        String base = discover(serverInput);
        JSONObject body = new JSONObject();
        body.put("type", "m.login.password");
        JSONObject ident = new JSONObject();
        ident.put("type", "m.id.user");
        ident.put("user", user);
        body.put("identifier", ident);
        body.put("password", password);
        body.put("initial_device_display_name", "织语 WeaveChat");
        OkHttpClient c = new OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS).build();
        Request req = new Request.Builder()
                .url(base + "/_matrix/client/v3/login")
                .post(RequestBody.create(body.toString(), JSON))
                .build();
        Response resp = c.newCall(req).execute();
        String text = resp.body() == null ? "" : resp.body().string();
        if (!resp.isSuccessful()) throw new IOException(errText(resp.code(), text));
        JSONObject o = new JSONObject(text);
        Account a = new Account();
        a.protocol = Account.P_MATRIX;
        a.server = o.optString("well_known", "") != null && !o.optString("well_known").isEmpty()
                ? base : base;
        a.token = o.optString("access_token");
        a.userId = o.optString("user_id");
        a.deviceId = o.optString("device_id");
        a.username = user;
        a.displayName = localpart(a.userId);
        a.id = "mx_" + System.currentTimeMillis();
        return a;
    }

    /** 原生注册；服务器要求 recaptcha/邮箱/令牌时抛 RegistrationNeedsWeb。 */
    public static class RegistrationNeedsWeb extends Exception {
        public final String flows;

        public RegistrationNeedsWeb(String flows) {
            super("需要网页注册：" + flows);
            this.flows = flows;
        }
    }

    public static Account register(String serverInput, String user, String password, String token)
            throws Exception {
        String base = discover(serverInput);
        OkHttpClient c = new OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS).build();
        JSONObject body = new JSONObject();
        body.put("username", user);
        body.put("password", password);
        body.put("initial_device_display_name", "织语 WeaveChat");
        if ("__dummy__".equals(token) || token == null || token.isEmpty()) {
            JSONObject auth = new JSONObject();
            auth.put("type", "m.login.dummy");

            body.put("auth", auth);
        } else {
            JSONObject auth = new JSONObject();
            auth.put("type", "m.login.registration_token");
            auth.put("token", token);
            body.put("auth", auth);
        }
        Request req = new Request.Builder()
                .url(base + "/_matrix/client/v3/register?kind=user")
                .post(RequestBody.create(body.toString(), JSON)).build();
        Response resp = c.newCall(req).execute();
        String text = resp.body() == null ? "" : resp.body().string();
        if (resp.code() == 401) {
            JSONObject o = new JSONObject(text);
            JSONArray flows = o.optJSONArray("flows");
            StringBuilder sb = new StringBuilder();
            boolean dummy = false;
            if (flows != null) {
                for (int i = 0; i < flows.length(); i++) {
                    String t = flows.optJSONObject(i) == null ? "" : flows.optJSONObject(i).optString("type");
                    if ("m.login.dummy".equals(t)) dummy = true;
                    sb.append(t).append(" ");
                }
            }
            if (dummy && (token == null || token.isEmpty())) {
                // 服务器支持 dummy，直接重试一次
                return register(serverInput, user, password, "__dummy__");
            }
            throw new RegistrationNeedsWeb(sb.toString().trim());
        }
        if (!resp.isSuccessful()) throw new IOException(errText(resp.code(), text));
        JSONObject o = new JSONObject(text);
        Account a = new Account();
        a.protocol = Account.P_MATRIX;
        a.server = base;
        a.token = o.optString("access_token");
        a.userId = o.optString("user_id");
        a.deviceId = o.optString("device_id");
        a.username = user;
        a.displayName = user;
        a.id = "mx_" + System.currentTimeMillis();
        return a;
    }

    /** 网页登录回来的一次性令牌换取 access token。 */
    public static Account loginWithToken(String serverInput, String token) throws Exception {
        String base = discover(serverInput);
        JSONObject body = new JSONObject();
        body.put("type", "m.login.token");
        body.put("token", token);
        body.put("initial_device_display_name", "织语 WeaveChat");
        OkHttpClient c = new OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS).build();
        Request req = new Request.Builder()
                .url(base + "/_matrix/client/v3/login")
                .post(RequestBody.create(body.toString(), JSON)).build();
        Response resp = c.newCall(req).execute();
        String text = resp.body() == null ? "" : resp.body().string();
        if (!resp.isSuccessful()) throw new IOException(errText(resp.code(), text));
        JSONObject o = new JSONObject(text);
        Account a = new Account();
        a.protocol = Account.P_MATRIX;
        a.server = base;
        a.token = o.optString("access_token");
        a.userId = o.optString("user_id");
        a.deviceId = o.optString("device_id");
        a.username = localpart(a.userId);
        a.displayName = localpart(a.userId);
        a.id = "mx_" + System.currentTimeMillis();
        return a;
    }

    /** 探测服务器的网页注册/登录入口，优先返回 Element Web 常见路径。 */
    public static String webAuthUrl(String serverInput, boolean register) {
        String base = discover(serverInput);
        String[] candidates = register
                ? new String[]{"/#/register", "/element/#/register", "/app/#/register", "/"}
                : new String[]{"/#/login", "/element/#/login", "/app/#/login", "/"};
        OkHttpClient c = new OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS).build();
        for (String path : candidates) {
            try {
                Response r = c.newCall(new Request.Builder().url(base + path).get().build()).execute();
                String ct = r.header("Content-Type", "");
                r.close();
                if (r.isSuccessful() && ct != null && ct.contains("text/html")) return base + path;
            } catch (Exception ignored) {
            }
        }
        return base + (register ? "/#/register" : "/#/login");
    }
}
