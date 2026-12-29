package com.luogen.weavechat.proto;

import android.content.Context;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.core.Msg;
import com.luogen.weavechat.core.RoomInfo;
import com.luogen.weavechat.core.Session;
import com.luogen.weavechat.core.UserInfo;

import org.jivesoftware.smack.AbstractXMPPConnection;
import org.jivesoftware.smack.ConnectionConfiguration;
import org.jivesoftware.smack.ConnectionListener;
import org.jivesoftware.smack.SmackException;
import org.jivesoftware.smack.XMPPConnection;
import org.jivesoftware.smack.chat.Chat;
import org.jivesoftware.smack.chat.ChatManager;
import org.jivesoftware.smack.chat.ChatManagerListener;
import org.jivesoftware.smack.chat.ChatMessageListener;
import org.jivesoftware.smack.packet.Message;
import org.jivesoftware.smack.packet.Presence;
import org.jivesoftware.smack.packet.StandardExtensionElement;
import org.jivesoftware.smack.packet.Stanza;
import org.jivesoftware.smack.packet.StanzaBuilder;
import org.jivesoftware.smack.roster.Roster;
import org.jivesoftware.smack.roster.RosterEntry;
import org.jivesoftware.smack.roster.RosterListener;
import org.jivesoftware.smack.roster.SubscribeListener;
import org.jivesoftware.smack.tcp.XMPPTCPConnection;
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration;
import org.jivesoftware.smackx.ping.PingManager;
import org.jivesoftware.smackx.carbons.CarbonCopyReceivedListener;
import org.jivesoftware.smackx.carbons.packet.CarbonExtension;
import org.jivesoftware.smack.packet.ExtensionElement;
import org.jivesoftware.smackx.carbons.CarbonManager;
import org.jivesoftware.smackx.disco.ServiceDiscoveryManager;
import org.jivesoftware.smackx.disco.packet.DiscoverItems;
import org.jivesoftware.smackx.httpfileupload.HttpFileUploadManager;
import org.jivesoftware.smackx.mam.MamManager;
import org.jivesoftware.smackx.muc.HostedRoom;
import org.jivesoftware.smackx.muc.MultiUserChat;
import org.jivesoftware.smackx.muc.MultiUserChatManager;
import org.jivesoftware.smackx.muc.Occupant;
import org.jivesoftware.smackx.receipts.DeliveryReceipt;
import org.jivesoftware.smackx.receipts.DeliveryReceiptManager;
import org.jivesoftware.smackx.receipts.DeliveryReceiptManager.AutoReceiptMode;
import org.jivesoftware.smackx.receipts.ReceiptReceivedListener;
import org.jivesoftware.smackx.search.ReportedData;
import org.jivesoftware.smackx.search.UserSearchManager;
import org.jivesoftware.smackx.iqregister.AccountManager;
import org.jivesoftware.smackx.vcardtemp.VCardManager;
import org.jivesoftware.smackx.vcardtemp.packet.VCard;
import org.jivesoftware.smackx.xdata.form.FillableForm;
import org.jivesoftware.smackx.xdata.form.Form;
import org.jxmpp.jid.DomainBareJid;
import org.jxmpp.jid.EntityBareJid;
import org.jxmpp.jid.Jid;
import org.jxmpp.jid.impl.JidCreate;
import org.jxmpp.jid.parts.Resourcepart;
import org.jxmpp.stringprep.XmppStringprepException;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** XMPP 客户端：TCP 长连接 + TLS，支持单聊、MUC 群、回执、输入状态、MAM 历史、用户搜索、HTTP 上传。 */
public class XmppBackend implements ChatBackend {
    private static final String NS_CHATSTATES = "http://jabber.org/protocol/chatstates";
    private static final String NS_OOB = "jabber:x:oob";

    private final Context app;
    private final Core core;
    private final Account acc;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build();

    private volatile AbstractXMPPConnection con;
    private volatile boolean wantConnected;
    private Thread connector;
    private final Map<String, Session> known = new ConcurrentHashMap<>();
    private final Map<String, MultiUserChat> mucs = new ConcurrentHashMap<>();
    private final Map<String, String> mucNicks = new ConcurrentHashMap<>();
    private final Map<String, Chat> chats = new ConcurrentHashMap<>();

    public XmppBackend(Context app, Core core, Account acc) {
        this.app = app;
        this.core = core;
        this.acc = acc;
    }

    @Override
    public void connect() {
        if (wantConnected) return;
        wantConnected = true;
        connector = new Thread(this::connectLoop, "xmpp-" + acc.host());
        connector.start();
    }

    @Override
    public void disconnect() {
        wantConnected = false;
        if (connector != null) connector.interrupt();
        AbstractXMPPConnection c = con;
        if (c != null && c.isConnected()) {
            try {
                c.disconnect();
            } catch (Exception ignored) {
            }
        }
        core.setState(acc.id, Core.ST_OFFLINE, "已断开");
    }

    @Override
    public void logout() {
        wantConnected = false;
        if (connector != null) connector.interrupt();
        final AbstractXMPPConnection c = con;
        con = null;
        core.setState(acc.id, Core.ST_OFFLINE, "已退出登录");
        if (c == null) return;
        // Smack 的 disconnect 会等 socket 关闭，放到后台，别卡住“退出”按钮
        Thread t = new Thread(() -> {
            try {
                c.disconnect();
            } catch (Exception ignored) {
            }
        }, "xmpp-logout");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public boolean isConnected() {
        AbstractXMPPConnection c = con;
        return c != null && c.isConnected() && c.isAuthenticated();
    }

    private void connectLoop() {
        int backoff = 1;
        while (wantConnected) {
            try {
                core.setState(acc.id, Core.ST_CONNECTING, "正在连接 " + acc.server + "…");
                AbstractXMPPConnection c = build();
                c.addConnectionListener(new ConnectionListener() {
                    @Override
                    public void connected(XMPPConnection connection) {
                    }

                    @Override
                    public void authenticated(XMPPConnection connection, boolean resumed) {
                        core.setState(acc.id, Core.ST_ONLINE, "已连接");
                    }

                    @Override
                    public void connectionClosed() {
                        core.setState(acc.id, Core.ST_OFFLINE, "连接已关闭");
                    }

                    @Override
                    public void connectionClosedOnError(Exception e) {
                        core.setState(acc.id, Core.ST_CONNECTING, "连接中断，正在重连…");
                    }
                });
                c.connect();
                c.login();
                con = c;
                setup(c);
                backoff = 1;
                while (wantConnected && c.isConnected()) {
                    Thread.sleep(2000);
                }
            } catch (InterruptedException ie) {
                break;
            } catch (Exception e) {
                if (!wantConnected) break;
                core.setState(acc.id, Core.ST_CONNECTING, "连接失败：" + shortMsg(e));
                try {
                    Thread.sleep(Math.min(30000, 1000L * backoff));
                } catch (InterruptedException ie) {
                    break;
                }
                backoff = Math.min(backoff * 2, 30);
            }
        }
        if (!wantConnected) core.setState(acc.id, Core.ST_OFFLINE, "已断开");
    }

    private AbstractXMPPConnection build() throws Exception {
        String server = acc.server == null ? "" : acc.server.trim();
        String host = server;
        int port = -1;
        if (server.contains(":")) {
            String[] parts = server.split(":");
            host = parts[0];
            try {
                port = Integer.parseInt(parts[1]);
            } catch (Exception ignored) {
            }
        }
        String domain = host.contains("@") ? host.substring(host.indexOf('@') + 1) : host;
        XMPPTCPConnectionConfiguration.Builder b = XMPPTCPConnectionConfiguration.builder()
                .setXmppDomain(domain)
                .setUsernameAndPassword(acc.username, acc.password)
                .setResource("weavechat")
                .setSecurityMode(ConnectionConfiguration.SecurityMode.required)
                .setLanguage(Locale.US)
                .setCompressionEnabled(true)
                .setConnectTimeout(20000)
                .setSendPresence(true);
        if (port > 0) {
            b.setHostAddressByNameOrIp(host);
            b.setPort(port);
        } else if (!host.equals(domain)) {
            b.setHostAddressByNameOrIp(host);
            b.setPort(5222);
        }
        XMPPTCPConnection c = new XMPPTCPConnection(b.build());
        c.setReplyTimeout(20000);
        c.setUseStreamManagement(true);
        return c;
    }

    private void setup(AbstractXMPPConnection c) throws Exception {
        // 花名册
        Roster roster = Roster.getInstanceFor(c);
        roster.setSubscriptionMode(Roster.SubscriptionMode.accept_all);
        roster.addSubscribeListener((from, subRequest) -> SubscribeListener.SubscribeAnswer.Approve);
        roster.addRosterListener(new RosterListener() {
            @Override
            public void entriesAdded(java.util.Collection<Jid> addresses) {
                syncRoster();
            }

            @Override
            public void entriesUpdated(java.util.Collection<Jid> addresses) {
                syncRoster();
            }

            @Override
            public void entriesDeleted(java.util.Collection<Jid> addresses) {
                syncRoster();
            }

            @Override
            public void presenceChanged(Presence presence) {
                if (presence.getFrom() == null) return;
                String peer = presence.getFrom().asEntityBareJidIfPossible().toString();
                String st = presence.isAvailable() ? (presence.getMode() == Presence.Mode.away
                        || presence.getMode() == Presence.Mode.xa ? "away" : "online") : "offline";
                core.db.setPresence(acc.id, peer, st);
                core.refreshSessions();
            }
        });
        syncRoster();

        // 单聊
        ChatManager cm = ChatManager.getInstanceFor(c);
        cm.addChatListener(new ChatManagerListener() {
            @Override
            public void chatCreated(Chat chat, boolean createdLocally) {
                if (!createdLocally) {
                    chat.addMessageListener(XmppBackend.this::onChatMessage);
                }
                chats.put(chat.getParticipant().asEntityBareJidIfPossible().toString(), chat);
            }
        });

        // 回执
        DeliveryReceiptManager rm = DeliveryReceiptManager.getInstanceFor(c);
        rm.setAutoReceiptMode(AutoReceiptMode.always);
        rm.addReceiptReceivedListener((fromJid, toJid, receiptId, receipt) -> {
            if (receiptId == null) return;
            core.db.markReadByMsgId(acc.id, receiptId);
            core.refreshSessions();
            core.dispatchMessages(acc.id, fromJid.asEntityBareJidIfPossible().toString());
        });

        // 多端同步
        try {
            CarbonManager.getInstanceFor(c).enableCarbons();
            CarbonManager.getInstanceFor(c).addCarbonCopyReceivedListener(new CarbonCopyReceivedListener() {
                @Override
                public void onCarbonCopyReceived(CarbonExtension.Direction direction, Message carbonCopy, Message wrappingMessage) {
                    if (carbonCopy == null) return;
                    handleAnyMessage(carbonCopy, directoryOf(carbonCopy.getFrom()));
                }
            });
        } catch (Exception ignored) {
        }

        PingManager.getInstanceFor(c).setPingInterval(60);
        ServiceDiscoveryManager.getInstanceFor(c).addFeature(NS_CHATSTATES);

        // 自动恢复已加入的群
        for (Session s : core.db.sessions(acc.id)) {
            if (s.isGroup() && s.joined) {
                try {
                    joinMuc(s.peerId, false);
                } catch (Exception ignored) {
                }
            }
        }
        core.refreshSessions();
        core.setState(acc.id, Core.ST_ONLINE, "已连接");
    }

    private void syncRoster() {
        try {
            Roster roster = Roster.getInstanceFor(con);
            for (RosterEntry e : roster.getEntries()) {
                String jid = e.getJid().asEntityBareJidIfPossible().toString();
                String name = e.getName() == null || e.getName().isEmpty()
                        ? localpart(jid) : e.getName();
                Session s = core.ensureSession(acc.id, jid, name, "dm");
                if (!name.equals(s.name)) {
                    s.name = name;
                    core.db.upsertSession(s);
                }
                if (s.avatar.isEmpty()) {
                    s.avatar = "vcard:" + jid;
                    core.db.upsertSession(s);
                }
                known.put(jid, s);
            }
            core.refreshSessions();
        } catch (Exception ignored) {
        }
    }

    /** 对方发来的消息（包括 carbon 副本）。 */
    private void handleAnyMessage(Message m, String fromBare) {
        if (m == null || fromBare == null) return;
        if (m.getBody() == null && m.getExtension(NS_CHATSTATES) == null) return;
        String peer = fromBare;

        // 输入状态
        ExtensionElement cs = m.getExtension(NS_CHATSTATES);
        if (cs != null && m.getBody() == null) {
            core.dispatchTyping(acc.id, peer, "composing".equals(cs.getElementName()));
            return;
        }

        String body = m.getBody();
        if (body == null) return;
        if (DeliveryReceipt.NAMESPACE.equals(m.getExtension(DeliveryReceipt.NAMESPACE) == null ? "" : "x")) {
            return;
        }
        if (core.db.exists(acc.id, stanzaId(m))) return;

        boolean own = peer.equalsIgnoreCase(acc.userId);
        if (own) return;

        Msg msg = new Msg();
        msg.accountId = acc.id;
        msg.peerId = peer;
        msg.msgId = stanzaId(m);
        msg.senderId = peer;
        msg.senderName = displayFor(peer);
        msg.ts = System.currentTimeMillis();
        msg.outgoing = false;
        msg.state = "ok";
        String media = oobUrl(m);
        if (media != null) {
            msg.kind = isImage(media) ? "image" : "file";
            msg.mediaUrl = media;
            msg.body = body;
        } else if (isImage(body)) {
            msg.kind = "image";
            msg.mediaUrl = body.trim();
            msg.body = body;
        } else {
            msg.kind = "text";
            msg.body = body;
        }
        parseQuote(msg);
        core.onIncoming(acc.id, peer, msg, displayFor(peer), "dm", !peer.equals(core.openPeer));
    }

    private String oobUrl(Message m) {
        StandardExtensionElement oob = m.getExtension("x", NS_OOB);
        if (oob == null) return null;
        String url = oob.getFirstElement("url") != null
                ? oob.getFirstElement("url").getText() : null;
        return url;
    }

    private static boolean isImage(String s) {
        if (s == null) return false;
        String t = s.trim().toLowerCase();
        int q = t.indexOf('?');
        if (q > 0) t = t.substring(0, q);
        return t.startsWith("http") && (t.endsWith(".jpg") || t.endsWith(".jpeg") || t.endsWith(".png")
                || t.endsWith(".gif") || t.endsWith(".webp") || t.endsWith(".bmp") || t.endsWith(".heic"));
    }

    /** XMPP 没有统一的引用字段，兼容其他客户端发来的 “> 引用” 文本。 */
    private void parseQuote(Msg msg) {
        if (msg == null || msg.body == null || !msg.body.startsWith(">")) return;
        String[] lines = msg.body.split("\n", -1);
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
        if (q.length() > 0) msg.replyBody = q.toString().trim();
        if (rest.length() > 0) msg.body = rest.toString();
    }

    private String stanzaId(Message m) {
        String id = m.getStanzaId();
        if (id == null || id.isEmpty()) id = "x" + Math.abs(m.hashCode());
        return id;
    }

    private String displayFor(String bare) {
        Session s = core.db.session(acc.id, bare);
        if (s != null && s.name != null && !s.name.isEmpty()) return s.name;
        return localpart(bare);
    }

    // ---------------------------------------------------------------- 发消息

    @Override
    public void sendText(Session s, String text, Msg local) {
        io.execute(() -> {
            try {
                String send = text;
                if (local != null && local.replyTo != null && !local.replyTo.isEmpty()) {
                    String prev = local.replyBody == null ? "" : local.replyBody;
                    if (prev.length() > 160) prev = prev.substring(0, 160) + "…";
                    send = "> " + (local.replySender == null ? "" : local.replySender) + "：" + prev + "\n\n" + text;
                }
                if (s.isGroup()) {
                    MultiUserChat muc = joinMuc(s.peerId, false);
                    Message m = muc.createMessage();
                    m.setBody(send);
                    m.setStanzaId(local.localId);
                    muc.sendMessage(m);
                } else {
                    Chat chat = chatFor(s.peerId);
                    Message m = new Message();
                    m.setType(Message.Type.chat);
                    m.setBody(send);
                    m.setStanzaId(local.localId);
                    DeliveryReceiptManager.addDeliveryReceiptRequest(m);
                    chat.sendMessage(m);
                }
                core.db.updateState(acc.id, local.localId, local.localId, "ok");
                core.dispatchMessages(acc.id, s.peerId);
            } catch (Exception e) {
                core.db.markFailed(acc.id, local.localId);
                core.dispatchMessages(acc.id, s.peerId);
                core.toast("发送失败：" + shortMsg(e));
            }
        });
    }

    @Override
    public void sendImage(Session s, File file, Msg local) {
        io.execute(() -> {
            try {
                HttpFileUploadManager up = HttpFileUploadManager.getInstanceFor(con);
                if (!up.isUploadServiceDiscovered() && !up.discoverUploadService()) {
                    throw new IOException("该服务器未提供文件上传（XEP-0363）");
                }
                java.net.URL url = up.uploadFile(file);
                Message m = new Message();
                m.setType(Message.Type.chat);
                m.setBody(url.toString());
                m.setStanzaId(local.localId);
                StandardExtensionElement oob = StandardExtensionElement.builder("x", NS_OOB)
                        .addElement(StandardExtensionElement.builder("url", NS_OOB).setText(url.toString()).build())
                        .build();
                m.addExtension(oob);
                if (s.isGroup()) {
                    joinMuc(s.peerId, false).sendMessage(m);
                } else {
                    chatFor(s.peerId).sendMessage(m);
                }
                core.db.updateState(acc.id, local.localId, local.localId, "ok");
                core.db.touchSession(acc.id, s.peerId, "[图片]", local.ts, false);
                core.dispatchMessages(acc.id, s.peerId);
            } catch (Exception e) {
                core.db.markFailed(acc.id, local.localId);
                core.dispatchMessages(acc.id, s.peerId);
                core.toast("图片发送失败：" + shortMsg(e));
            }
        });
    }

    @Override
    public void sendFile(Session s, File file, Msg local) {
        io.execute(() -> {
            try {
                HttpFileUploadManager up = HttpFileUploadManager.getInstanceFor(con);
                if (!up.isUploadServiceDiscovered() && !up.discoverUploadService()) {
                    throw new IOException("该服务器未提供文件上传（XEP-0363）");
                }
                java.net.URL url = up.uploadFile(file);
                Message m = new Message();
                m.setType(Message.Type.chat);
                m.setBody(file.getName() + "\n" + url);
                m.setStanzaId(local.localId);
                StandardExtensionElement oob = StandardExtensionElement.builder("x", NS_OOB)
                        .addElement(StandardExtensionElement.builder("url", NS_OOB).setText(url.toString()).build())
                        .build();
                m.addExtension(oob);
                if (s.isGroup()) joinMuc(s.peerId, false).sendMessage(m);
                else chatFor(s.peerId).sendMessage(m);
                core.db.updateState(acc.id, local.localId, local.localId, "ok");
                core.dispatchMessages(acc.id, s.peerId);
            } catch (Exception e) {
                core.db.markFailed(acc.id, local.localId);
                core.dispatchMessages(acc.id, s.peerId);
                core.toast("文件发送失败：" + shortMsg(e));
            }
        });
    }

    @Override
    public void sendTyping(String peerId, boolean typing) {
        if (core.db.session(acc.id, peerId) == null) return;
        io.execute(() -> {
            try {
                Chat chat = chatFor(peerId);
                Message m = new Message();
                m.setType(Message.Type.chat);
                m.addExtension(StandardExtensionElement.builder(
                        typing ? "composing" : "active", NS_CHATSTATES).build());
                chat.sendMessage(m);
            } catch (Exception ignored) {
            }
        });
    }

    @Override
    public void markRead(Session s, String eventId) {
        // XMPP 标准里没有通用「已读」回执；XEP-0184 回执在收到消息时已自动回送
    }

    @Override
    public void loadHistory(Session s, int limit) {
        io.execute(() -> {
            try {
                if (s.isGroup()) return;
                MamManager mam = MamManager.getInstanceFor(con);
                if (!mam.isSupported()) return;
                EntityBareJid jid = JidCreate.entityBareFrom(s.peerId);
                MamManager.MamQuery q = mam.queryMostRecentPage(jid, limit);
                for (Message m : q.getMessages()) {
                    String id = stanzaId(m);
                    if (core.db.exists(acc.id, id)) continue;
                    if (m.getBody() == null) continue;
                    Msg msg = new Msg();
                    msg.accountId = acc.id;
                    msg.peerId = s.peerId;
                    msg.msgId = id;
                    msg.senderId = m.getFrom() == null ? s.peerId
                            : m.getFrom().asEntityBareJidIfPossible().toString();
                    msg.outgoing = msg.senderId.equalsIgnoreCase(acc.userId);
                    msg.senderName = msg.outgoing ? acc.shortName() : displayFor(s.peerId);
                    msg.ts = System.currentTimeMillis();
                    String body = m.getBody();
                    if (isImage(body)) {
                        msg.kind = "image";
                        msg.mediaUrl = body.trim();
                    } else {
                        msg.kind = "text";
                    }
                    msg.body = body;
                    msg.state = "ok";
                    core.db.insert(msg);
                }
                core.dispatchMessages(acc.id, s.peerId);
            } catch (Exception ignored) {
            }
        });
    }

    @Override
    public void joinRoom(String idOrAlias, Callback<String> cb) {
        io.execute(() -> {
            try {
                String room = idOrAlias.trim();
                if (room.startsWith("@")) {
                    cb.onErr("请填写房间地址，如 room@conference.example.org");
                    return;
                }
                if (!room.contains("@")) {
                    String mucDomain = mucDomain();
                    if (mucDomain == null) {
                        cb.onErr("服务器未提供群组服务（MUC）");
                        return;
                    }
                    room = room + "@" + mucDomain;
                }
                joinMuc(room, true);
                cb.onOk(room);
            } catch (Exception e) {
                cb.onErr(shortMsg(e));
            }
        });
    }

    private String mucDomain() {
        try {
            List<DomainBareJid> domains = MultiUserChatManager.getInstanceFor(con).getMucServiceDomains();
            if (!domains.isEmpty()) return domains.get(0).toString();
        } catch (Exception ignored) {
        }
        String d = acc.server;
        int c = d.indexOf(':');
        if (c > 0) d = d.substring(0, c);
        return "conference." + d;
    }

    private MultiUserChat joinMuc(String room, boolean force) throws Exception {
        MultiUserChat existing = mucs.get(room);
        if (existing != null && existing.isJoined() && !force) return existing;
        EntityBareJid jid = JidCreate.entityBareFrom(room);
        MultiUserChat muc = MultiUserChatManager.getInstanceFor(con).getMultiUserChat(jid);
        muc.addMessageListener(m -> {
            if (m.getBody() == null) return;
            String nick = m.getFrom() == null ? "" : m.getFrom().getResourceOrEmpty().toString();
            String full = m.getFrom() == null ? room : m.getFrom().toString();
            if (full.equalsIgnoreCase(con.getUser().toString())) return;
            String myNick = mucNicks.get(room);
            if (myNick != null && myNick.equals(nick)) return;
            if (core.db.exists(acc.id, stanzaId(m))) return;
            Msg msg = new Msg();
            msg.accountId = acc.id;
            msg.peerId = room;
            msg.msgId = stanzaId(m);
            // 群消息必须用“具体成员”的 JID 或 room/nick 做 senderId。
            // 不能用房间 bare JID，否则全群消息都会变成同一个发送者，头像/分组/己方判断全会串。
            String senderId = full;
            try {
                org.jxmpp.jid.EntityFullJid ff = m.getFrom().asEntityFullJidIfPossible();
                if (ff != null) {
                    Occupant occ = muc.getOccupant(ff);
                    if (occ != null && occ.getJid() != null) senderId = occ.getJid().toString();
                }
            } catch (Exception ignored) {
            }
            if (senderId.equalsIgnoreCase(acc.userId)) return;
            msg.senderId = senderId;
            msg.senderName = nick.isEmpty() ? senderId : nick;
            msg.ts = System.currentTimeMillis();
            msg.outgoing = false;
            msg.state = "ok";
            msg.kind = "text";
            msg.body = m.getBody();
            parseQuote(msg);
            core.onIncoming(acc.id, room, msg, roomName(room), "group", !room.equals(core.openPeer));
        });
        Resourcepart nick = Resourcepart.from(acc.shortName().replaceAll("[^\\w\\u4e00-\\u9fa5]", ""));
        if (nick.length() == 0) nick = Resourcepart.from("user" + (int) (Math.random() * 1000));
        muc.join(nick);
        mucs.put(room, muc);
        mucNicks.put(room, nick.toString());
        core.ensureSession(acc.id, room, roomName(room), "group");
        return muc;
    }

    private String roomName(String room) {
        try {
            MultiUserChatManager m = MultiUserChatManager.getInstanceFor(con);
            String info = m.getRoomInfo(JidCreate.entityBareFrom(room)).getName();
            if (info != null && !info.isEmpty()) return info;
        } catch (Exception ignored) {
        }
        return localpart(room);
    }

    @Override
    public void searchPublicRooms(String q, Callback<List<RoomInfo>> cb) {
        io.execute(() -> {
            try {
                List<RoomInfo> out = new ArrayList<>();
                MultiUserChatManager mgr = MultiUserChatManager.getInstanceFor(con);
                List<DomainBareJid> domains = mgr.getMucServiceDomains();
                if (domains.isEmpty()) {
                    cb.onErr("该服务器没有配置群组服务");
                    return;
                }
                String query = q == null ? "" : q.toLowerCase();
                for (DomainBareJid d : domains) {
                    if (out.size() >= 60) break;
                    try {
                        Map<EntityBareJid, HostedRoom> rooms = mgr.getRoomsHostedBy(d);
                        for (Map.Entry<EntityBareJid, HostedRoom> e : rooms.entrySet()) {
                            String name = e.getValue().getName() == null ? "" : e.getValue().getName();
                            String jid = e.getKey().toString();
                            if (!query.isEmpty() && !(name.toLowerCase().contains(query)
                                    || jid.toLowerCase().contains(query))) continue;
                            RoomInfo ri = new RoomInfo();
                            ri.id = jid;
                            ri.name = name.isEmpty() ? localpart(jid) : name;
                            out.add(ri);
                            if (out.size() >= 60) break;
                        }
                    } catch (Exception ignored) {
                    }
                }
                cb.onOk(out);
            } catch (Exception e) {
                cb.onErr(shortMsg(e));
            }
        });
    }

    @Override
    public void searchUsers(String q, Callback<List<UserInfo>> cb) {
        io.execute(() -> {
            try {
                List<UserInfo> out = new ArrayList<>();
                UserSearchManager usm = new UserSearchManager(con);
                List<DomainBareJid> services = new ArrayList<>();
                try {
                    services = usm.getSearchServices();
                } catch (Exception ignored) {
                }
                if (services.isEmpty()) {
                    // 退化为本地花名册过滤
                    for (Session s : core.db.sessions(acc.id)) {
                        if (!s.isGroup() && s.name.toLowerCase().contains(q.toLowerCase())) {
                            UserInfo u = new UserInfo();
                            u.id = s.peerId;
                            u.name = s.name;
                            u.avatar = "vcard:" + s.peerId;
                            u.friend = true;
                            out.add(u);
                        }
                    }
                    cb.onOk(out);
                    return;
                }
                DomainBareJid svc = services.get(0);
                org.jivesoftware.smackx.xdata.packet.DataForm form = usm.getSearchForm(svc);
                FillableForm fill = new FillableForm(form);
                for (String field : new String[]{"nick", "first", "last", "email", "search", "user"}) {
                    try {
                        if (fill.getField(field) != null) fill.setAnswer(field, q);
                    } catch (Exception ignored) {
                    }
                }
                ReportedData data = usm.getSearchResults(fill.getDataFormToSubmit(), svc);
                for (ReportedData.Row row : data.getRows()) {
                    List<CharSequence> jids = row.getValues("jid");
                    if (jids == null || jids.isEmpty()) continue;
                    UserInfo u = new UserInfo();
                    u.id = jids.get(0).toString();
                    List<CharSequence> nicks = row.getValues("nick");
                    u.name = nicks != null && !nicks.isEmpty() ? nicks.get(0).toString() : localpart(u.id);
                    u.avatar = "vcard:" + u.id;
                    out.add(u);
                }
                cb.onOk(out);
            } catch (Exception e) {
                cb.onErr("服务器用户搜索不可用：" + shortMsg(e));
            }
        });
    }

    @Override
    public void addContact(String userId, Callback<String> cb) {
        io.execute(() -> {
            try {
                EntityBareJid jid = JidCreate.entityBareFrom(userId.trim());
                Roster.getInstanceFor(con).createItemAndRequestSubscription(jid, localpart(userId), null);
                String peer = jid.toString();
                core.ensureSession(acc.id, peer, localpart(peer), "dm");
                // 必须回 peer id：调用方拿它开聊天，不能回一句提示语
                cb.onOk(peer);
            } catch (Exception e) {
                cb.onErr(shortMsg(e));
            }
        });
    }

    @Override
    public void removeContact(String userId, Callback<String> cb) {
        io.execute(() -> {
            try {
                Roster roster = Roster.getInstanceFor(con);
                RosterEntry e = roster.getEntry(JidCreate.entityBareFrom(userId));
                if (e != null) roster.removeEntry(e);
                cb.onOk("已删除好友");
            } catch (Exception ex) {
                cb.onErr(shortMsg(ex));
            }
        });
    }

    @Override
    public void acceptInvite(String roomId) {
        io.execute(() -> {
            try {
                joinMuc(roomId, true);
                core.refreshSessions();
            } catch (Exception e) {
                core.toast("加入失败：" + shortMsg(e));
            }
        });
    }

    @Override
    public void leaveRoom(String peerId) {
        io.execute(() -> {
            try {
                MultiUserChat muc = mucs.remove(peerId);
                if (muc != null && muc.isJoined()) muc.leave();
                core.db.deleteSession(acc.id, peerId);
                core.refreshSessions();
            } catch (Exception e) {
                core.toast("退出失败：" + shortMsg(e));
            }
        });
    }

    @Override
    public void updateProfile(String displayName, File avatar, Callback<String> cb) {
        io.execute(() -> {
            try {
                VCardManager vm = VCardManager.getInstanceFor(con);
                VCard vc = vm.loadVCard();
                if (displayName != null && !displayName.isEmpty()) vc.setNickName(displayName);
                if (avatar != null && avatar.exists()) {
                    byte[] bytes = new byte[(int) avatar.length()];
                    try (java.io.FileInputStream in = new java.io.FileInputStream(avatar)) {
                        int off = 0;
                        while (off < bytes.length) {
                            int n = in.read(bytes, off, bytes.length - off);
                            if (n < 0) break;
                            off += n;
                        }
                    }
                    vc.setAvatar(bytes, "image/jpeg");
                }
                vm.saveVCard(vc);
                if (displayName != null && !displayName.isEmpty()) acc.displayName = displayName;
                core.accounts.save(acc);
                cb.onOk("");
            } catch (Exception e) {
                cb.onErr(shortMsg(e));
            }
        });
    }

    @Override
    public void members(String peerId, Callback<List<UserInfo>> cb) {
        io.execute(() -> {
            try {
                List<UserInfo> out = new ArrayList<>();
                MultiUserChat muc = mucs.get(peerId);
                if (muc != null && muc.isJoined()) {
                    for (org.jxmpp.jid.EntityFullJid full : muc.getOccupants()) {
                        Occupant o = muc.getOccupant(full);
                        UserInfo u = new UserInfo();
                        u.id = o == null || o.getJid() == null ? full.toString() : o.getJid().toString();
                        String nick = o == null || o.getNick() == null ? full.getResourceOrEmpty().toString() : o.getNick().toString();
                        u.name = nick;
                        u.avatar = "vcard:" + u.id;
                        if (o != null) {
                            org.jivesoftware.smackx.muc.MUCAffiliation af = o.getAffiliation();
                            org.jivesoftware.smackx.muc.MUCRole role = o.getRole();
                            u.admin = af == org.jivesoftware.smackx.muc.MUCAffiliation.owner
                                    || af == org.jivesoftware.smackx.muc.MUCAffiliation.admin
                                    || role == org.jivesoftware.smackx.muc.MUCRole.moderator;
                            u.creator = af == org.jivesoftware.smackx.muc.MUCAffiliation.owner;
                        }
                        out.add(u);
                    }
                } else {
                    UserInfo u = new UserInfo();
                    u.id = acc.userId;
                    u.name = acc.shortName();
                    out.add(u);
                    UserInfo p = new UserInfo();
                    p.id = peerId;
                    p.name = displayFor(peerId);
                    p.avatar = "vcard:" + peerId;
                    out.add(p);
                }
                cb.onOk(out);
            } catch (Exception e) {
                cb.onErr(shortMsg(e));
            }
        });
    }

    @Override
    public void deleteMessage(Session s, Msg m) {
        core.db.deleteMessage(acc.id, m.id);
        core.dispatchMessages(acc.id, s.peerId);
        core.toast("XMPP 不支持服务器撤回，已从本机删除");
    }

    @Override
    public InputStream openMedia(String url) throws Exception {
        if (url == null || url.isEmpty()) throw new IOException("空地址");
        if (url.startsWith("vcard:")) {
            String jid = url.substring(6);
            VCard vc = VCardManager.getInstanceFor(con).loadVCard(JidCreate.entityBareFrom(jid));
            byte[] av = vc == null ? null : vc.getAvatar();
            if (av == null || av.length == 0) throw new IOException("无头像");
            return new java.io.ByteArrayInputStream(av);
        }
        Request req = new Request.Builder().url(url).build();
        Response resp = http.newCall(req).execute();
        if (!resp.isSuccessful()) {
            resp.close();
            throw new IOException("下载失败 " + resp.code());
        }
        ResponseBody b = resp.body();
        if (b == null) throw new IOException("空响应");
        return b.byteStream();
    }

    @Override
    public String capabilityNote() {
        return "XMPP：单聊/群聊、图片、输入状态、送达回执、MAM 历史、花名册、用户搜索、HTTP 上传。"
                + "服务端需支持 TLS；已读回执与语音视频通话需服务端额外支持。";
    }

    // ---------------------------------------------------------------- 工具

    private Chat chatFor(String peer) throws Exception {
        Chat c = chats.get(peer);
        if (c != null) return c;
        ChatManager cm = ChatManager.getInstanceFor(con);
        c = cm.createChat(JidCreate.entityBareFrom(peer));
        c.addMessageListener(this::onChatMessage);
        chats.put(peer, c);
        return c;
    }

    private void onChatMessage(Chat chat, Message message) {
        if (message.getBody() == null) {
            ExtensionElement cs = message.getExtension(NS_CHATSTATES);
            if (cs != null) {
                String peer = chat.getParticipant().asEntityBareJidIfPossible().toString();
                core.dispatchTyping(acc.id, peer, "composing".equals(cs.getElementName()));
            }
            return;
        }
        String from = message.getFrom() == null ? chat.getParticipant().toString()
                : message.getFrom().asEntityBareJidIfPossible().toString();
        handleAnyMessage(message, from);
    }

    private static String localpart(String jid) {
        if (jid == null) return "";
        int at = jid.indexOf('@');
        String s = at > 0 ? jid.substring(0, at) : jid;
        int slash = s.indexOf('/');
        return slash > 0 ? s.substring(0, slash) : s;
    }

    private String directoryOf(Jid jid) {
        if (jid == null) return null;
        return jid.asEntityBareJidIfPossible().toString();
    }

    private static String shortMsg(Exception e) {
        String m = e.getMessage();
        if (m == null) m = e.getClass().getSimpleName();
        return m.length() > 140 ? m.substring(0, 140) : m;
    }

    // ---------------------------------------------------------------- 静态：登录/注册

    /**
     * 统一连接参数。Smack 4.4.8 默认把系统 Locale 塞进 xml:lang，中文 ROM 会变成
     * zh_CN_#Hans 这种非法标签，Prosody 直接回 invalid-xml。这里固定 en-US。
     */
    public static XMPPTCPConnectionConfiguration.Builder builder(String domain, String username,
                                                          String password, String resource) throws Exception {
        return XMPPTCPConnectionConfiguration.builder()
                .setXmppDomain(domain)
                .setUsernameAndPassword(username, password)
                .setResource(resource)
                .setSecurityMode(ConnectionConfiguration.SecurityMode.required)
                .setLanguage(Locale.US)
                .setConnectTimeout(20000);
    }

    public static Account login(String server, String user, String password) throws Exception {
        String host = server.trim();
        String username = user.trim();
        String domain = host;
        int port = -1;
        if (host.contains(":")) {
            String[] p = host.split(":");
            domain = p[0];
            try {
                port = Integer.parseInt(p[1]);
            } catch (Exception ignored) {
            }
        }
        if (username.contains("@")) {
            String d = username.substring(username.indexOf('@') + 1);
            domain = d;
            username = username.substring(0, username.indexOf('@'));
        }
        XMPPTCPConnectionConfiguration.Builder b = builder(domain, username, password, "weavechat-login");
        if (port > 0) {
            b.setHostAddressByNameOrIp(host.split(":")[0]);
            b.setPort(port);
        }
        XMPPTCPConnection c = new XMPPTCPConnection(b.build());
        c.setReplyTimeout(20000);
        c.connect();
        c.login();
        Account a = new Account();
        a.protocol = Account.P_XMPP;
        a.server = host;
        a.username = username;
        a.userId = c.getUser().asEntityBareJidString();
        a.password = password;
        a.displayName = username;
        a.id = "xm_" + System.currentTimeMillis();
        try {
            VCard vc = VCardManager.getInstanceFor(c).loadVCard();
            if (vc != null) {
                String nick = vc.getNickName();
                if (nick != null && !nick.isEmpty()) a.displayName = nick;
            }
        } catch (Exception ignored) {
        }
        c.disconnect();
        return a;
    }

    /** 客户端内注册（XEP-0077）。服务器关掉这个能力时会抛异常，交给界面引导去网页。 */
    public static Account register(String server, String user, String password) throws Exception {
        String host = server.trim();
        String username = user.trim();
        String domain = host;
        int port = -1;
        if (host.contains(":")) {
            String[] p = host.split(":");
            domain = p[0];
            try {
                port = Integer.parseInt(p[1]);
            } catch (Exception ignored) {
            }
        }
        if (username.contains("@")) {
            String d = username.substring(username.indexOf('@') + 1);
            domain = d;
            username = username.substring(0, username.indexOf('@'));
        }
        XMPPTCPConnectionConfiguration.Builder b = builder(domain, username, password, "weavechat-register");
        if (port > 0) {
            b.setHostAddressByNameOrIp(host.split(":")[0]);
            b.setPort(port);
        }
        XMPPTCPConnection c = new XMPPTCPConnection(b.build());
        c.setReplyTimeout(20000);
        c.connect();
        try {
            AccountManager am = AccountManager.getInstance(c);
            try {
                am.sensitiveOperationOverInsecureConnection(true);
            } catch (Exception ignored) {
            }
            if (!am.supportsAccountCreation()) {
                throw new IOException("服务器不允许客户端注册（service-unavailable）");
            }
            am.createAccount(org.jxmpp.jid.parts.Localpart.from(username), password);
        } finally {
            try {
                c.disconnect();
            } catch (Exception ignored) {
            }
        }
        return login(server, user, password);
    }

    /** 常见 XMPP 服务器的网页注册入口。 */
    public static String webRegisterUrl(String server) {
        String host = server.trim();
        int c = host.indexOf(':');
        if (c > 0) host = host.substring(0, c);
        if (host.contains("@")) host = host.substring(host.indexOf('@') + 1);
        // 这些域名有官方网页注册
        if (host.endsWith("jabber.org")) return "https://register.jabber.org/";
        if (host.contains("xmpp.jp")) return "https://www.xmpp.jp/register";
        return "https://" + host + "/register";
    }
}
