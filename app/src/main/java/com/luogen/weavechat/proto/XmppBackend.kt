package com.luogen.weavechat.proto

import android.content.Context
import android.util.Base64
import com.luogen.weavechat.App
import com.luogen.weavechat.call.CallCenter
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.Msg
import com.luogen.weavechat.core.RoomInfo
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.core.UserInfo
import com.luogen.weavechat.core.VCardInfo
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jivesoftware.smack.AbstractXMPPConnection
import org.jivesoftware.smack.ConnectionConfiguration
import org.jivesoftware.smack.ConnectionListener
import org.jivesoftware.smack.XMPPConnection
import org.jivesoftware.smack.chat.Chat
import org.jivesoftware.smack.chat.ChatManager
import org.jivesoftware.smack.chat.ChatManagerListener
import org.jivesoftware.smack.packet.ExtensionElement
import org.jivesoftware.smack.packet.IQ
import org.jivesoftware.smack.packet.Message
import org.jivesoftware.smack.packet.Presence
import org.jivesoftware.smack.packet.StanzaError
import org.jivesoftware.smack.packet.StandardExtensionElement
import org.jivesoftware.smack.packet.XmlEnvironment
import org.jivesoftware.smack.roster.Roster
import org.jivesoftware.smack.roster.RosterEntry
import org.jivesoftware.smack.roster.RosterListener
import org.jivesoftware.smack.roster.SubscribeListener
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import org.jivesoftware.smackx.carbons.CarbonCopyReceivedListener
import org.jivesoftware.smackx.carbons.CarbonManager
import org.jivesoftware.smackx.carbons.packet.CarbonExtension
import org.jivesoftware.smackx.delay.packet.DelayInformation
import org.jivesoftware.smackx.disco.ServiceDiscoveryManager
import org.jivesoftware.smackx.httpfileupload.HttpFileUploadManager
import org.jivesoftware.smackx.iqregister.AccountManager
import org.jivesoftware.smackx.mam.MamManager
import org.jivesoftware.smackx.muc.HostedRoom
import org.jivesoftware.smackx.muc.MUCAffiliation
import org.jivesoftware.smackx.muc.MUCRole
import org.jivesoftware.smackx.muc.MultiUserChat
import org.jivesoftware.smackx.muc.MultiUserChatManager
import org.jivesoftware.smackx.muc.Occupant
import org.jivesoftware.smack.packet.MessageBuilder
import org.jivesoftware.smackx.omemo.OmemoManager
import org.jivesoftware.smackx.omemo.OmemoMessage
import org.jivesoftware.smackx.omemo.OmemoService
import org.jivesoftware.smackx.omemo.internal.OmemoDevice
import org.jivesoftware.smackx.omemo.listener.OmemoMessageListener
import org.jivesoftware.smackx.omemo.signal.SignalOmemoService
import org.jivesoftware.smackx.omemo.signal.SignalFileBasedOmemoStore
import org.jivesoftware.smackx.omemo.trust.OmemoFingerprint
import org.jivesoftware.smackx.omemo.trust.OmemoTrustCallback
import org.jivesoftware.smackx.omemo.trust.TrustState
import org.jivesoftware.smackx.xhtmlim.packet.XHTMLExtension
import org.json.JSONArray
import org.json.JSONObject
import org.jivesoftware.smackx.ping.PingManager
import org.jivesoftware.smackx.receipts.DeliveryReceipt
import org.jivesoftware.smackx.receipts.DeliveryReceiptManager
import org.jivesoftware.smackx.receipts.DeliveryReceiptManager.AutoReceiptMode
import org.jivesoftware.smackx.search.ReportedData
import org.jivesoftware.smackx.search.UserSearchManager
import org.jivesoftware.smackx.vcardtemp.VCardManager
import org.jivesoftware.smackx.vcardtemp.packet.VCard
import org.jivesoftware.smackx.xdata.form.FillableForm
import org.jxmpp.jid.DomainBareJid
import org.jxmpp.jid.EntityBareJid
import org.jxmpp.jid.Jid
import org.jxmpp.jid.impl.JidCreate
import org.jxmpp.jid.parts.Localpart
import org.jxmpp.jid.parts.Resourcepart
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** XMPP 客户端：TCP 长连接 + TLS，支持单聊、MUC 群、回执、输入状态、MAM 历史、用户搜索、HTTP 上传。 */
class XmppBackend(
    private val app: Context,
    private val core: Core,
    private val acc: Account
) : ChatBackend {

    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build()

    @Volatile
    private var con: AbstractXMPPConnection? = null
    @Volatile
    private var wantConnected = false
    /** 每次 connect/disconnect 都自增；旧连接循环发现代数变了就自己退出，避免两个连接互相踢。 */
    @Volatile
    private var generation = 0
    @Volatile
    private var connector: Thread? = null
    private val fallbackSeq = AtomicLong()
    private val known = ConcurrentHashMap<String, Session>()
    private val mucs = ConcurrentHashMap<String, MultiUserChat>()
    private val mamQueries = ConcurrentHashMap<String, MamManager.MamQuery>()
    private val mucNicks = ConcurrentHashMap<String, String>()
    /** 房间昵称 -> 真实 JID / 角色，用来判断“谁加入了、谁被改权限”。 */
    private val mucRoster = ConcurrentHashMap<String, MutableMap<String, String>>()
    private val mucRoles = ConcurrentHashMap<String, MutableMap<String, String>>()
    private val mucJoinedAt = ConcurrentHashMap<String, Long>()
    private val chats = ConcurrentHashMap<String, Chat>()
    /** 已经给哪个 MultiUserChat 对象挂过监听，防止重复加入时同一条群消息被处理多次。 */
    private val mucBound = Collections.synchronizedMap(WeakHashMap<MultiUserChat, Boolean>())
    @Volatile private var omemo: OmemoManager? = null
    @Volatile private var omemoListener: OmemoMessageListener? = null
    /** 当前通过标准 Jingle 建立/接收的 1:1 通话；内部自定义信令仍保留。 */
    private val jingleSids: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** 每个 Jingle 会话真正的发起者；session-accept 里必须带回原发起者，不能写成接听方。 */
    private val jingleInitiators: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
    @Volatile private var omemoReady = false
    @Volatile private var omemoInfo = "尚未初始化"
    @Volatile private var omemoLastError = ""
    private val omemoSupport = ConcurrentHashMap<String, Pair<Boolean, Long>>()
    /** 同一条连接只挂一次“解密失败兜底”监听；换设备 ID 重试会重复调用初始化。 */
    private val omemoFallbackBound = Collections.synchronizedMap(WeakHashMap<AbstractXMPPConnection, Boolean>())

    override fun connect() {
        if (acc.avatarUrl.isEmpty() && acc.userId.isNotEmpty()) {
            acc.avatarUrl = "vcard:" + acc.userId
            core.accounts.save(acc)
        }
        if (wantConnected) return
        wantConnected = true
        generation++
        val gen = generation
        connector = Thread({ connectLoop(gen) }, "xmpp-" + acc.host())
        connector?.start()
    }

    override fun disconnect() {
        wantConnected = false
        generation++
        connector?.interrupt()
        val c = con
        con = null
        if (c != null && c.isConnected) {
            try {
                c.disconnect()
            } catch (_: Exception) {
            }
        }
        core.setState(acc.id, Core.ST_OFFLINE, "已断开")
    }

    override fun logout() {
        wantConnected = false
        generation++
        connector?.interrupt()
        val c = con
        con = null
        core.setState(acc.id, Core.ST_OFFLINE, "已退出登录")
        if (c == null) {
            // 没连上也要关线程池，否则退出后线程一直留着
            io.shutdown()
            return
        }
        // Smack 的 disconnect 会等 socket 关闭，放到后台，别卡住“退出”按钮
        val t = Thread({
            try {
                c.disconnect()
            } catch (_: Exception) {
            }
        }, "xmpp-logout")
        t.isDaemon = true
        t.start()
        io.shutdown()
    }

    override fun isConnected(): Boolean {
        val c = con
        return c != null && c.isConnected && c.isAuthenticated
    }

    /**
     * 界面上的“已加密/未加密”必须反映用户真实选择。
     * 以前没有重写这个方法，XMPP 永远返回 false：即使把会话设成“必须加密”，
     * 菜单仍然写“未加密”，看起来像开关没生效。
     */
    override fun isEncrypted(peerId: String): Boolean {
        val mode = core.chatPrefs.encryptMode(acc.id, peerId)
        if (mode == "on") return true
        if (mode == "off") return false
        // 自动模式只看已经探测过的结果，不能在 UI 线程上同步查 PEP。
        return omemoReady && (omemoSupport[peerId]?.first == true)
    }

    private fun connectLoop(gen: Int) {
        // 等应用启动时在后台做的 Smack 初始化结束（最多 3 秒），不在主线程上等。
        try {
            App.smackReady.await(3, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            return
        }
        var backoff = 1
        while (wantConnected && gen == generation) {
            var c: AbstractXMPPConnection? = null
            try {
                core.setState(acc.id, Core.ST_CONNECTING, "正在连接 " + acc.server + "…")
                c = build()
                c.addConnectionListener(object : ConnectionListener {
                    override fun connected(connection: XMPPConnection) {
                    }

                    override fun authenticated(connection: XMPPConnection, resumed: Boolean) {
                        if (gen == generation) core.setState(acc.id, Core.ST_ONLINE, "已连接")
                    }

                    override fun connectionClosed() {
                        if (gen == generation) core.setState(acc.id, Core.ST_OFFLINE, "连接已关闭")
                    }

                    override fun connectionClosedOnError(e: Exception) {
                        if (gen == generation) core.setState(acc.id, Core.ST_CONNECTING, "连接中断，正在重连…")
                    }
                })
                c.connect()
                c.login()
                if (!wantConnected || gen != generation) {
                    try {
                        c.disconnect()
                    } catch (_: Exception) {
                    }
                    break
                }
                con = c
                setup(c)
                omemo = null
                omemoReady = false
                initOmemo(c)
                backoff = 1
                while (wantConnected && gen == generation && c.isConnected) {
                    Thread.sleep(2000)
                }
            } catch (_: InterruptedException) {
                try {
                    c?.disconnect()
                } catch (_: Exception) {
                }
                break
            } catch (e: Exception) {
                // 登录失败/密码错误：必须关掉已经建立的连接，否则服务器侧还挂着半个会话；
                // 认证类错误也不能无限重试，否则界面会一直停在“正在连接”。
                try {
                    c?.disconnect()
                } catch (_: Exception) {
                }
                if (!wantConnected || gen != generation) break
                if (authFailed(e)) {
                    core.setState(acc.id, Core.ST_ERROR, "登录失败：" + shortMsg(e))
                    wantConnected = false
                    break
                }
                core.setState(acc.id, Core.ST_CONNECTING, "连接失败：" + shortMsg(e))
                try {
                    Thread.sleep(minOf(30000, 1000L * backoff))
                } catch (_: InterruptedException) {
                    break
                }
                backoff = minOf(backoff * 2, 30)
            }
        }
        if (gen == generation && !wantConnected) {
            if (core.stateOf(acc.id) != Core.ST_ERROR) core.setState(acc.id, Core.ST_OFFLINE, "已断开")
        }
    }

    /** OMEMO：只在单聊里启用；对方没有 OMEMO 设备时明确回退成普通消息并提示。 */
    private fun initOmemo(c: AbstractXMPPConnection) {
        try {
            core.db.sanitizeOmemoFallback(acc.id)
            core.refreshSessions()
        } catch (_: Exception) {
        }
        Thread({
            try {
                // 刚 login 完的极短窗口里，有些服务器/连接状态还没把 authenticated 置位。
                // 以前直接初始化会抛 “The connection XMPPTCPConnection[...] is not authenticated”。
                var authed = false
                for (i in 0 until 60) {
                    if (!wantConnected || con !== c || !c.isConnected) return@Thread
                    if (c.isAuthenticated) { authed = true; break }
                    try { Thread.sleep(250) } catch (_: InterruptedException) { return@Thread }
                }
                if (!authed) {
                    omemoReady = false
                    return@Thread
                }
                if (!OmemoService.isServiceRegistered()) {
                    SignalOmemoService.acknowledgeLicense()
                    SignalOmemoService.setup()
                }
                // Smack 默认 OMEMO 存储只在内存里：进程一被杀，身份密钥、预密钥
                // 和会话全部丢失，对方就会看到“设备变了/无法解密”。这里改成真正的
                // 文件存储（按账号 JID + 设备 ID 分子目录，多账号也不会互相覆盖）。
                val svc = OmemoService.getInstance()
                if (svc.getOmemoStoreBackend() !is SignalFileBasedOmemoStore) {
                    OmemoStoreInstaller.install(java.io.File(app.filesDir, "omemo"))
                }
                startOmemoManager(c, omemoDeviceId(), 0)
            } catch (e: Exception) {
                omemoReady = false
                // 不把“明文兜底”说成成功；保留真实原因，便于用户/我们继续排查。
                core.toast("OMEMO 暂时没就绪：" + shortMsg(e))
            }
        }, "omemo-" + acc.host()).start()
    }

    /**
     * 初始化一个 OMEMO 管理器。
     *
     * 服务器上如果还留着同一设备 ID 的旧 one-time key，重新安装/清数据后再发布
     * 会报 “One time key ... already”。这不是消息内容错误，换一个设备 ID 重新发布
     * 就能恢复；只在第一次失败时重试，避免无限换 ID 把联系人设备列表刷爆。
     */
    /**
     * OMEMO 解密后要把明文以外的扩展原样带回来。
     *
     * 之前只复制 body，导致加密聊天里的 XEP-0080 位置、XEP-0071 富文本、回复引用、
     * 送达回执等扩展全部丢失：对方分享的实时位置在织语里看起来“完全没有反应”。
     * 只过滤掉加密载荷本身，其它扩展交给 handleAnyMessage 按普通明文消息解析。
     */
    private fun copyPlainExtensions(src: Message, dst: Message) {
        try {
            for (e in src.extensions) {
                if (e.elementName.equals("encrypted", true) &&
                    e.namespace == "eu.siacs.conversations.axolotl"
                ) continue
                try {
                    dst.addExtension(e)
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun startOmemoManager(c: AbstractXMPPConnection, deviceId: Int, attempt: Int) {
        omemoReady = false
        val om = OmemoManager.getInstanceFor(c, deviceId)
        // 同一个 manager 反复初始化时，旧监听器必须摘掉，否则一条消息会被
        // 回调多次、入库多次，通知也会重复。
        omemoListener?.let { old -> try { om.removeOmemoMessageListener(old) } catch (_: Exception) {} }
        om.setTrustCallback(object : OmemoTrustCallback {
            override fun getTrust(device: OmemoDevice, fingerprint: OmemoFingerprint): TrustState =
                TrustState.trusted
            override fun setTrust(device: OmemoDevice, fingerprint: OmemoFingerprint, state: TrustState) {}
        })
        val listener = object : OmemoMessageListener {
            override fun onOmemoMessageReceived(stanza: org.jivesoftware.smack.packet.Stanza, msg: OmemoMessage.Received) {
                val raw = stanza as? Message ?: return
                val body = msg.body ?: return
                val m = Message()
                m.type = raw.type
                m.from = raw.from
                m.stanzaId = raw.stanzaId
                m.body = body
                copyPlainExtensions(raw, m)
                val from = raw.from?.asEntityBareJidIfPossible()?.toString() ?: return
                handleAnyMessage(m, from, false)
            }

            override fun onOmemoCarbonCopyReceived(
                direction: CarbonExtension.Direction,
                carbon: Message,
                wrapped: Message,
                msg: OmemoMessage.Received
            ) {
                val body = msg.body ?: return
                val outgoing = direction == CarbonExtension.Direction.sent
                val actual = if (outgoing) wrapped.to else wrapped.from
                val peer = actual?.asEntityBareJidIfPossible()?.toString() ?: return
                val m = Message()
                m.type = wrapped.type
                m.from = wrapped.from
                m.stanzaId = wrapped.stanzaId
                m.body = body
                copyPlainExtensions(wrapped, m)
                handleAnyMessage(m, peer, outgoing)
            }
        }
        om.addOmemoMessageListener(listener)
        omemoListener = listener
        // OMEMO 解密失败时 Smack 不会回调 onOmemoMessageReceived，界面上会“什么都没有”。
        // 这里兜底：看到加密消息但几秒后还没有入库，就写一条明确的“暂时无法解密”，
        // 不让对方的消息像丢失一样静默消失。
        if (omemoFallbackBound.put(c, true) == null) c.addAsyncStanzaListener({ stanza ->
            val raw = stanza as? Message ?: return@addAsyncStanzaListener
            if (raw.type != Message.Type.chat && raw.type != Message.Type.normal) return@addAsyncStanzaListener
            val enc = raw.getExtension<org.jivesoftware.smack.packet.ExtensionElement>(
                "encrypted", "eu.siacs.conversations.axolotl"
            )
            if (enc == null) return@addAsyncStanzaListener
            // 带 fallback 正文也算加密消息：正文可能只是“你的客户端不支持”，不能因为它非空就跳过兜底。
            val sid = raw.stanzaId ?: return@addAsyncStanzaListener
            val from = raw.from?.asEntityBareJidIfPossible()?.toString() ?: return@addAsyncStanzaListener
            if (from == acc.userId) return@addAsyncStanzaListener
            Thread {
                try {
                    Thread.sleep(6000)
                    if (!core.db.exists(acc.id, sid)) {
                        val m = Msg()
                        m.accountId = acc.id
                        m.peerId = from
                        m.msgId = sid
                        m.senderId = from
                        m.senderName = displayFor(from)
                        m.ts = System.currentTimeMillis()
                        m.outgoing = false
                        m.state = "ok"
                        m.kind = "notice"
                        m.body = "🔒 这条加密消息暂时无法解密（可能缺少对方的设备密钥）。可以让对方重新发送一次；如果一直这样，请在“我 → 加密诊断”里查看设备状态。"
                        val ex = org.json.JSONObject()
                        ex.put("decryptFailed", true)
                        m.extra = ex.toString()
                        core.onIncoming(acc.id, from, m, m.senderName, "dm", !core.isOpen(acc.id, from))
                    }
                } catch (_: Exception) {
                }
            }.apply {
                name = "omemo-miss-" + sid.hashCode()
                isDaemon = true
            }.start()
        }, org.jivesoftware.smack.filter.StanzaTypeFilter(Message::class.java))

        om.initializeAsync(object : OmemoManager.InitializationFinishedCallback {
            override fun initializationFinished(manager: OmemoManager) {
                omemo = manager
                omemoReady = true
                omemoLastError = ""
                val fp = try { manager.ownFingerprint?.toString().orEmpty() } catch (_: Exception) { "" }
                var devicesReadFailed = false
                val devices = try {
                    manager.getDevicesOf(JidCreate.entityBareFrom(acc.userId)).joinToString(",") { it.deviceId.toString() }
                } catch (_: Exception) { devicesReadFailed = true; "" }
                omemoInfo = "设备 ID ${manager.ownDevice.deviceId}" +
                    (if (fp.isEmpty()) "" else "\n指纹 $fp") +
                    (if (devicesReadFailed) "\n设备列表 读取失败" else if (devices.isEmpty()) "\n设备列表 空" else "\n设备列表 $devices")
                // 服务器 PEP 设备列表必须包含本机设备。旧版本随机设备 ID / 半途失败
                // 会留下“本机不在列表里”的状态：对方客户端因此以为我们没有 OMEMO，
                // 发回 “your client doesn't seem to support that”。这里自查并重发。
                val ownId = manager.ownDevice.deviceId
                val listed = try {
                    manager.getDevicesOf(JidCreate.entityBareFrom(acc.userId))
                } catch (_: Exception) {
                    null
                }
                // 设备列表为空也必须重发，不能只在“列表非空但没有本机”时才修。
                // 空列表正是对方客户端判断“你没有 OMEMO”的常见状态。
                if (listed != null && listed.none { it.deviceId == ownId }) {
                    if (attempt < 2) {
                        omemoReady = false
                        omemoLastError = "服务器设备列表里没有本机，正在重新发布"
                        core.toast("OMEMO 设备列表缺少本机，正在重新发布…")
                        Thread({
                            // 不能 purge：purge 会把同一账号其它设备从 PEP 列表删掉。
                            // 重新 initialize 会在保留其它设备的前提下把本机补回列表。
                            if (wantConnected && con === c && c.isConnected) {
                                startOmemoManager(c, deviceId, attempt + 1)
                            }
                        }, "omemo-selfcheck").start()
                        return
                    }
                    // 重发两次后服务器仍然没有本机设备：不能继续显示“已就绪”骗用户，
                    // 否则界面显示已加密，对方实际仍只能收到明文/回退正文。
                    omemoReady = false
                    omemoLastError = "服务器 PEP 设备列表仍为空；对方无法获取本机设备密钥"
                    core.toast("OMEMO 设备列表发布失败，请到“加密诊断”查看服务器返回")
                    return
                }
                core.setState(acc.id, Core.ST_ONLINE, "已连接（OMEMO 已就绪）")
            }

            override fun initializationFailed(cause: Exception) {
                // 用户已经切账号/断线时，这次失败没有意义，也不能弹一个过期英文错误吓人。
                if (con !== c || !c.isConnected) {
                    omemoReady = false
                    return
                }
                val text = shortMsg(cause).lowercase(Locale.US)
                val duplicateKey = text.contains("already") &&
                    (text.contains("key") || text.contains("one time"))
                val notAuthed = text.contains("not authenticated") || text.contains("not-authenticated") ||
                    text.contains("not connected") || text.contains("is not connected")
                if (attempt < 3 && notAuthed && c.isConnected) {
                    // 刚 login 完的极短窗口里，个别服务器/连接还没把 authenticated 置位。
                    // 最多退避重试 3 次，避免一次瞬时状态就显示“初始化失败”。
                    Thread({
                        try {
                            Thread.sleep(1500L * (attempt + 1))
                            if (wantConnected && con === c && c.isConnected && c.isAuthenticated) {
                                startOmemoManager(c, deviceId, attempt + 1)
                            }
                        } catch (_: Exception) {
                        }
                    }, "omemo-retry").start()
                    return
                }
                if (attempt == 0) {
                    // 服务器上残留的旧设备/旧 bundle 与新本地密钥冲突时，先清掉本设备的
                    // PEP 设备列表和 bundle，再用同一个持久化设备 ID 重新发布。
                    // 不能再随机换 ID：每换一次，对方客户端就会多出一台永远收不到消息的“幽灵设备”。
                    val conflict = duplicateKey || text.contains("bundle") || text.contains("device list") ||
                        text.contains("prekey") || text.contains("pre-key")
                    if (conflict) {
                        omemoLastError = "旧密钥冲突，正在重建服务器设备列表"
                        core.toast("OMEMO 正在清理旧设备密钥并重新发布…")
                        Thread({
                            try {
                                om.purgeDeviceList()
                            } catch (e: Exception) {
                                omemoLastError = "清理失败：" + shortMsg(e)
                            }
                            if (con === c && c.isConnected) {
                                startOmemoManager(c, deviceId, attempt + 1)
                            }
                        }, "omemo-republish").start()
                        return
                    }
                }
                omemoReady = false
                omemoLastError = shortMsg(cause)
                core.toast("OMEMO 没初始化成功：" + omemoLastError + "。加密消息不会降级成明文")
            }
        })
    }

    private fun omemoDeviceId(): Int {
        // 设备 ID 必须按账号持久化且永远稳定。旧代码只在“密钥冲突”后才用这个值，
        // 日常启动走 Smack 默认管理器，容易在重装/清数据后反复生成新设备，
        // 对方就会一直看到一台没有 bundle 的幽灵设备，最后发回“你的客户端不支持 OMEMO”。
        val sp = app.getSharedPreferences("weavechat-omemo", android.content.Context.MODE_PRIVATE)
        val key = "device_id:" + acc.id
        val saved = sp.getInt(key, 0)
        if (saved > 0) return saved
        // 兼容旧版本保存过的全局 ID；新账号必须各自有独立 ID。
        val legacy = sp.getInt("device_id", 0)
        val id = if (legacy > 0) legacy else {
            var v = OmemoManager.randomDeviceId()
            while (v == 0) v = OmemoManager.randomDeviceId()
            v
        }
        sp.edit().putInt(key, id).apply()
        return id
    }

    /**
     * @return 1 已加密并发出；0 对方没有 OMEMO 设备；-1 加密过程中真的失败。
     * 失败不能当成“对方不支持”静默降级成明文，否则用户会以为消息是加密的。
     */
    private fun sendWithOmemo(chat: Chat, peer: String, text: String, local: Msg): Int {
        val om = omemo ?: return 0
        if (!omemoReady) return 0
        return try {
            val jid = JidCreate.entityBareFrom(peer)
            val now = System.currentTimeMillis()
            val cached = omemoSupport[peer]
            // 对方刚换设备/刚启用 OMEMO 时，10 分钟缓存会让第一条消息仍走旧结论；
            // 缩短到 1 分钟，失败时再直接清缓存。
            val supports = if (cached != null && now - cached.second < 60_000L) cached.first
            else om.contactSupportsOmemo(jid).also { omemoSupport[peer] = it to now }
            if (!supports) return 0
            val sent = om.encrypt(jid, text)
            val msg = sent.buildMessage(
                MessageBuilder.buildMessage().ofType(Message.Type.chat).to(jid),
                jid
            )
            // Smack 默认把 "I sent you an OMEMO encrypted message..." 塞进
            // 明文 body 作为不支持客户端的提示。它会被 Conversations 等客户端
            // 当成对方说的话显示，也会让我们的“加密消息”看起来带一段英文。
            // 删除这段 fallback 正文；真正不支持 OMEMO 的客户端应显示自己的提示，
            // 而不是把英文误当成聊天内容。
            msg.body = null
            chat.sendMessage(msg)
            core.db.updateState(acc.id, local.localId, local.localId, "ok")
            core.dispatchMessages(acc.id, peer)
            1
        } catch (e: Throwable) {
            // 设备列表/会话可能已经过期；下次重新探测，不要 10 分钟内一直按失败缓存。
            omemoSupport.remove(peer)
            -1
        }
    }

    private fun authFailed(e: Exception): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is org.jivesoftware.smack.XMPPException.XMPPErrorException &&
                t.stanzaError?.condition == StanzaError.Condition.not_authorized
            ) return true
            t = t.cause
        }
        val m = (e.message ?: "").lowercase(Locale.US)
        return m.contains("not-authorized") || m.contains("authentication failed") ||
            m.contains("invalid password") || m.contains("not authorized")
    }

    private fun build(): AbstractXMPPConnection {
        val server = acc.server.trim()
        var host = server
        var port = -1
        if (server.contains(":")) {
            val parts = server.split(":")
            host = parts[0]
            try {
                port = parts[1].toInt()
            } catch (_: Exception) {
            }
        }
        val domain = if (host.contains("@")) host.substring(host.indexOf('@') + 1) else host
        val b = XMPPTCPConnectionConfiguration.builder()
            .setXmppDomain(domain)
            .setUsernameAndPassword(acc.username, acc.password)
            .setResource("weavechat")
            .setSecurityMode(ConnectionConfiguration.SecurityMode.required)
            .setLanguage(Locale.US)
            .setCompressionEnabled(true)
            .setConnectTimeout(20000)
            .setSendPresence(true)
        if (port > 0) {
            b.setHostAddressByNameOrIp(host)
            b.setPort(port)
        } else if (host != domain) {
            b.setHostAddressByNameOrIp(host)
            b.setPort(5222)
        }
        val c = XMPPTCPConnection(b.build())
        c.replyTimeout = 20000
        c.setUseStreamManagement(true)
        return c
    }

    private fun setup(c: AbstractXMPPConnection) {
        // 新连接不能复用旧连接上的 Chat/MUC 对象：旧 Chat 绑定的是已经断开的 connection，
        // 重连后从缓存里拿它发消息会直接失败。
        chats.clear()
        mucs.clear()
        mucNicks.clear()
        mucRoster.clear()
        mucRoles.clear()
        mucJoinedAt.clear()
        mucBound.clear()
        // 花名册
        val roster = Roster.getInstanceFor(c)
        roster.subscriptionMode = Roster.SubscriptionMode.accept_all
        roster.addSubscribeListener { _, _ -> SubscribeListener.SubscribeAnswer.Approve }
        roster.addRosterListener(object : RosterListener {
            override fun entriesAdded(addresses: MutableCollection<Jid>) {
                syncRoster()
            }

            override fun entriesUpdated(addresses: MutableCollection<Jid>) {
                syncRoster()
            }

            override fun entriesDeleted(addresses: MutableCollection<Jid>) {
                syncRoster()
            }

            override fun presenceChanged(presence: Presence) {
                val from = presence.from ?: return
                val peer = from.asEntityBareJidIfPossible().toString()
                val st = xmppState(presence)
                val text = presence.status ?: ""
                core.onPresence(acc.id, peer, peer, st, text)
            }
        })
        syncRoster()

        // 单聊
        val cm = ChatManager.getInstanceFor(c)
        cm.addChatListener(object : ChatManagerListener {
            override fun chatCreated(chat: Chat, createdLocally: Boolean) {
                if (!createdLocally) {
                    chat.addMessageListener { _, message -> onChatMessage(chat, message) }
                }
                chats[chat.participant.asEntityBareJidIfPossible().toString()] = chat
            }
        })
        // headline（公告）和 error（错误回执）不经过 ChatManager，但也是服务器/联系人真发来的
        // 消息；不挂这个监听，它们会被 Smack 直接丢掉。只接这两类，避免和单聊重复入库。
        c.addAsyncStanzaListener({ stanza ->
            val m = stanza as? Message ?: return@addAsyncStanzaListener
            if (m.type != Message.Type.headline && m.type != Message.Type.error) return@addAsyncStanzaListener
            val body = m.body
            if (body.isNullOrEmpty()) return@addAsyncStanzaListener
            val peer = directoryOf(m.from)
            if (peer != null) handleAnyMessage(m, peer, false)
        }, org.jivesoftware.smack.filter.StanzaTypeFilter(Message::class.java))

        // 有些服务器/客户端发来的通话邀请没有 body，ChatManager 不保证一定回调。
        // 这里独立接一份带 urn:weavechat:call 的私聊消息；CallCenter 会按 call_id 去重，
        // 不会因为两条路径都收到而响两次。
        c.addAsyncStanzaListener({ stanza ->
            val m = stanza as? Message ?: return@addAsyncStanzaListener
            if (m.type != Message.Type.chat && m.type != Message.Type.normal) return@addAsyncStanzaListener
            if (!m.body.isNullOrEmpty()) return@addAsyncStanzaListener
            val callExt = m.getExtension("call", NS_CALL) as? StandardExtensionElement
                ?: return@addAsyncStanzaListener
            val peer = directoryOf(m.from) ?: return@addAsyncStanzaListener
            handleAnyMessage(m, peer, false)
        }, org.jivesoftware.smack.filter.StanzaTypeFilter(Message::class.java))

        // 标准 XEP-0166 Jingle：Conversations 等客户端发来的是这个，不是织语自定义 JSON。
        // XEP-0166 规定 jingle 放在 IQ set 里，只监听 Message 会永远收不到第三方来电。
        c.addAsyncStanzaListener({ stanza ->
            val m = stanza as? Message ?: return@addAsyncStanzaListener
            if (m.type != Message.Type.chat && m.type != Message.Type.normal) return@addAsyncStanzaListener
            val el = m.getExtension("jingle", Jingle.NS_JINGLE) as? StandardExtensionElement
                ?: return@addAsyncStanzaListener
            handleJingleEl(m.from, false, el)
        }, org.jivesoftware.smack.filter.StanzaTypeFilter(Message::class.java))

        c.addAsyncStanzaListener({ stanza ->
            val iq = stanza as? IQ ?: return@addAsyncStanzaListener
            if (iq.type != IQ.Type.set) return@addAsyncStanzaListener
            val el = iq.getExtension("jingle", Jingle.NS_JINGLE) as? StandardExtensionElement
                ?: return@addAsyncStanzaListener
            try {
                handleJingleEl(iq.from, false, el)
            } finally {
                // 不回 result，Conversations 会认为对方没收到，反复重发并最终判超时。
                try { c.sendStanza(IQ.createResultIQ(iq)) } catch (_: Exception) {}
            }
        }, org.jivesoftware.smack.filter.StanzaTypeFilter(IQ::class.java))

        // 回执
        val rm = DeliveryReceiptManager.getInstanceFor(c)
        // 尊重“发送已读回执”开关：关掉后不再自动回送 XEP-0184 已读回执
        rm.autoReceiptMode = if (core.accounts.sendReadReceipts()) AutoReceiptMode.always else AutoReceiptMode.disabled
        rm.addReceiptReceivedListener { fromJid, _, receiptId, _ ->
            if (receiptId == null) return@addReceiptReceivedListener
            core.db.markDeliveredByMsgId(acc.id, receiptId)
            core.refreshSessions()
            core.dispatchMessages(acc.id, fromJid.asEntityBareJidIfPossible().toString())
        }

        // 多端同步
        try {
            CarbonManager.getInstanceFor(c).enableCarbons()
            CarbonManager.getInstanceFor(c).addCarbonCopyReceivedListener(object : CarbonCopyReceivedListener {
                override fun onCarbonCopyReceived(
                    direction: CarbonExtension.Direction,
                    carbonCopy: Message,
                    wrappingMessage: Message
                ) {
                    if (carbonCopy == null) return
                    // sent 是“我在别的客户端发出去的”，收件人是 to；
                    // received 才是别人发给我的，发件人是 from。原来一律用 from，
                    // 会把自己其他客户端发的消息当成自己发给自己而丢掉。
                    val outgoing = direction == CarbonExtension.Direction.sent
                    val peer = if (outgoing) directoryOf(carbonCopy.to) else directoryOf(carbonCopy.from)
                    handleAnyMessage(carbonCopy, peer, outgoing)
                }
            })
        } catch (_: Exception) {
        }

        PingManager.getInstanceFor(c).pingInterval = 60
        ServiceDiscoveryManager.getInstanceFor(c).addFeature(NS_CHATSTATES)
        val disco = ServiceDiscoveryManager.getInstanceFor(c)
        for (f in arrayOf(
            Jingle.NS_JINGLE, Jingle.NS_RTP, Jingle.NS_DTLS, Jingle.NS_ICE,
            "urn:xmpp:jingle:apps:rtp:audio", "urn:xmpp:jingle:apps:rtp:video",
            "urn:xmpp:jingle:apps:rtp:rtcp-fb:0", "urn:xmpp:jingle:apps:rtp:rtp-hdrext:0"
        )) disco.addFeature(f)

        // 群邀请：有密码的密码房把密码一起存下来，接受时才能真的进去。
        try {
            MultiUserChatManager.getInstanceFor(c).addInvitationListener { _, muc, _, reason, password, _, _ ->
                try {
                    val room = muc.room.toString()
                    val name = roomName(room)
                    val s = core.ensureSession(acc.id, room, name, "group")
                    s.joined = false
                    core.db.upsertSession(s)
                    if (!password.isNullOrEmpty()) saveRoomPassword(room, password)
                    core.toast(if (reason.isNullOrEmpty()) "收到群邀请：$name" else "收到群邀请：$name（$reason）")
                    core.refreshSessions()
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {
        }

        // 自动恢复已加入的群
        for (s in core.db.sessions(acc.id)) {
            if (s.isGroup() && s.joined) {
                try {
                    joinMuc(s.peerId, false)
                } catch (_: Exception) {
                }
            }
        }
        core.refreshSessions()
        core.setState(acc.id, Core.ST_ONLINE, "已连接")
        try { applyStatus() } catch (_: Exception) {}
    }

    private fun syncRoster() {
        try {
            val roster = Roster.getInstanceFor(con)
            for (e in roster.entries) {
                val jid = e.jid.asEntityBareJidIfPossible().toString()
                val name = if (e.name.isNullOrEmpty()) localpart(jid) else e.name
                val s = core.ensureSession(acc.id, jid, name, "dm")
                if (name != s.name) {
                    s.name = name
                    core.db.upsertSession(s)
                }
                if (s.avatar.isEmpty()) {
                    s.avatar = "vcard:$jid"
                    core.db.upsertSession(s)
                }
                known[jid] = s
            }
            core.refreshSessions()
        } catch (_: Exception) {
        }
    }

    /**
     * XEP-0424 撤回 / XEP-0425 群内审核移除。其他客户端可能附带 reason，
     * 也可能只发一个 retract；两种都要能显示“谁移除了哪条、为什么”。
     */
    private fun takeRetraction(m: Message, fromBare: String): Boolean {
        val direct = m.getExtension("retract", "urn:xmpp:message-retract:1")
            as? StandardExtensionElement
        val moderated = m.getExtension("moderated", "urn:xmpp:message-moderate:1")
            as? StandardExtensionElement
        if (direct == null && moderated == null) return false
        val retract = direct ?: moderated?.getFirstElement("retract")
        val target = retract?.getAttributeValue("id").orEmpty()
        if (target.isEmpty()) return false
        val reason = retract?.getFirstElement("reason")?.text
            ?: moderated?.getFirstElement("reason")?.text
            ?: m.body.orEmpty().takeIf { !it.contains("retract", true) && !it.contains("deleted", true) }.orEmpty()
        core.db.markRedacted(acc.id, target, reason.orEmpty(), fromBare)
        core.dispatchMessages(acc.id, fromBare)
        return true
    }

    /** 对方发来的消息（包括 carbon 副本）。 */
    private fun hasOmemoEncrypted(m: Message): Boolean {
        return try {
            for (e in m.extensions) {
                if (e.elementName.equals("encrypted", true) &&
                    e.namespace == "eu.siacs.conversations.axolotl"
                ) return true
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    /** Conversations 在找不到对方 OMEMO 设备时，会把这段英文当普通正文发出来。 */
    private fun isOmemoFallbackText(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        val b = body.lowercase(Locale.US)
        return (b.contains("omemo encrypted message") || b.contains("omemo 加密消息")) &&
            (b.contains("doesn't seem to support") || b.contains("does not seem to support") ||
                b.contains("客户端似乎不支持") || b.contains("客户端不支持"))
    }

    /**
     * 把 Conversations 的英文“你的客户端不支持 OMEMO”回退正文换成中文系统提示。
     * 这不是对方真正说的话，不能原样当聊天气泡展示；同时顺手刷新一次本机
     * PEP 设备列表，避免对方一直用旧的空列表发回退。
     */
    private fun handlePlainOmemoFallback(m: Message, fromBare: String, outgoing: Boolean): Boolean {
        if (outgoing || !isOmemoFallbackText(m.body)) return false
        // 对方可能连续发很多条回退正文；同一会话 10 分钟内只留一条中文提示，
        // 不能让聊天记录被一串重复的系统消息刷满。
        val bucket = System.currentTimeMillis() / 600_000L
        val nid = "omemo-fallback:" + fromBare + ":" + bucket
        if (!core.db.exists(acc.id, nid)) {
            val n = Msg()
            n.accountId = acc.id
            n.peerId = fromBare
            n.msgId = nid
            n.senderId = fromBare
            n.senderName = displayFor(fromBare)
            n.ts = DelayInformation.from(m)?.stamp?.time ?: System.currentTimeMillis()
            n.outgoing = false
            n.state = "ok"
            n.kind = "notice"
            n.body = "🔒 对方没能加密这条消息：对方的 OMEMO 设备列表里没有找到本机。" +
                "已在后台刷新本机设备列表，请让对方重新打开会话后再发一次。"
            n.extra = org.json.JSONObject().put("omemoUnsupported", true).toString()
            core.onIncoming(acc.id, fromBare, n, n.senderName, "dm", !core.isOpen(acc.id, fromBare))
        }
        refreshOwnOmemoList()
        // 对方刚刚因为拿不到本机设备而回退，之前缓存的“对方不支持/无设备”结果
        // 不能继续压 10 分钟；清掉这个人的缓存，下一次发送重新探测。
        omemoSupport.remove(fromBare)
        return true
    }

    @Volatile
    private var omemoRefreshing = false

    /** 只在发现本机不在自己的 PEP 设备列表时重发列表；有其它设备时不擅自清空。 */
    private fun refreshOwnOmemoList() {
        val mgr = omemo ?: return
        if (omemoRefreshing) return
        omemoRefreshing = true
        Thread {
            try {
                val own = JidCreate.entityBareFrom(acc.userId)
                // 读取失败不能当成“列表为空”：网络错误时如果直接 purge，
                // 会把服务器上本来正常的设备列表清掉，反而让所有会话都退回明文。
                val listed = try {
                    mgr.getDevicesOf(own)
                } catch (_: Exception) {
                    null
                }
                val ownId = try { mgr.ownDevice.deviceId } catch (_: Exception) { -1 }
                if (listed != null && ownId > 0 && listed.none { it.deviceId == ownId }) {
                    try {
                        // initialize 会重新发布 bundle，并在保留列表里其它设备的前提下
                        // 把本机 deviceId 补回去。purge 会把同一账号的其它设备全删掉，
                        // 多设备用户会因此让另一台手机失去 OMEMO。
                        mgr.initialize()
                        omemoReady = true
                        omemoLastError = ""
                        omemoSupport.clear()
                    } catch (e: Exception) {
                        omemoLastError = "刷新 OMEMO 设备列表失败：" + shortMsg(e)
                    }
                }
                try { mgr.requestDeviceListUpdateFor(own) } catch (_: Exception) {}
            } finally {
                omemoRefreshing = false
            }
        }.apply {
            name = "omemo-refresh"
            isDaemon = true
        }.start()
    }

    private fun handleAnyMessage(m: Message?, fromBare: String?, outgoing: Boolean = false) {
        if (m == null || fromBare == null) return
        // OMEMO 的密文 stanza 往往还带一段 fallback 正文
        // （Conversations 会写“I sent you an OMEMO encrypted message...”）。
        // 这段正文不是对方真正发的内容，绝不能再当普通文字入库；解密交给 OMEMO 监听器，
        // 解不开由下面的 6 秒兜底写“无法解密”，不能把“您的客户端不支持”冒充成对方的话。
        if (hasOmemoEncrypted(m)) return
        if (handlePlainOmemoFallback(m, fromBare, outgoing)) return
        if (takeCallEvent(m, fromBare, outgoing)) return
        if (takeWeaveEvent(m, fromBare, outgoing, if (outgoing) acc.userId else fromBare)) return
        if (takeRetraction(m, fromBare)) return
        val geoExt = geoUriOf(m)
        val rawBody = m.body.orEmpty()
        // 多数 XMPP 客户端发位置时没有 XEP-0080，而是直接把 “geo:lat,lon?q=...” 当正文。
        // 这种消息以前会被当成普通文字，位置卡片和地图都出不来。
        val geoBody = Regex("geo:-?\\d+(?:\\.\\d+)?,-?\\d+(?:\\.\\d+)?[^\\s]*")
            .find(rawBody)?.value
        val geo = geoExt ?: geoBody
        if (m.type == Message.Type.error) return
        if (m.body == null && m.getExtension(NS_CHATSTATES) == null && geo == null) return
        val peer = fromBare

        // 输入状态
        val cs = m.getExtension(NS_CHATSTATES)
        if (cs != null && m.body == null) {
            if (!outgoing) core.dispatchTyping(acc.id, peer, "composing" == cs.elementName)
            return
        }

        val body = m.body ?: ""
        // 纯送达回执没有正文，不能当聊天消息入库；旧判断比较的是命名空间字符串，
        // 永远不可能成立，等于没有过滤。
        if (body.isEmpty() && m.getExtension(DeliveryReceipt.NAMESPACE) != null) return
        val id = stanzaId(m)
        val old = core.db.msgByMsgIdOrNull(acc.id, id)
        if (old != null) {
            // 之前 OMEMO 解密失败写下的“暂时无法解密”占位，不能被当成
            // 真正的历史消息永久占位；真实明文到达时必须替换掉它。
            val isPlaceholder = old.kind == "notice" &&
                (old.extra.contains("decryptFailed") || old.body.contains("暂时无法解密"))
            if (!isPlaceholder) return
            core.db.deleteByMsgId(acc.id, id)
        }

        if (!outgoing && peer.equals(acc.userId, ignoreCase = true)) return

        val msg = Msg()
        msg.accountId = acc.id
        msg.peerId = peer
        msg.msgId = id
        msg.senderId = if (outgoing) acc.userId else peer
        msg.senderName = if (outgoing) (acc.displayName.ifEmpty { localpart(acc.userId) }) else displayFor(peer)
        // 离线补发/服务器转发会带 XEP-0203 delay；用原始时间，不能全排成“刚刚”。
        msg.ts = DelayInformation.from(m)?.stamp?.time ?: System.currentTimeMillis()
        msg.outgoing = outgoing
        msg.state = "ok"
        val media = oobUrl(m) ?: if (isMediaUrl(body)) body.trim() else null
        if (geo != null) {
            msg.kind = "location"
            msg.body = geo
            // 其他客户端的标准 geo: 文本也解析出坐标，位置卡片和地图跳转才可用。
            val hit = Regex("geo:(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)").find(geo)
            if (hit != null) {
                val ex = JSONObject()
                ex.put("location", true)
                ex.put("lat", hit.groupValues[1].toDoubleOrNull() ?: 0.0)
                ex.put("lon", hit.groupValues[2].toDoubleOrNull() ?: 0.0)
                msg.extra = ex.toString()
            }
        } else if (media != null) {
            msg.kind = mediaKind(media)
            msg.mediaUrl = media
            msg.body = body.replace(media, "").trim()
        } else {
            msg.kind = "text"
            msg.body = body
        }
        applyRich(msg, m)
        parseQuote(msg)
        core.onIncoming(acc.id, peer, msg, displayFor(peer), "dm", !outgoing && !core.isOpen(acc.id, peer))
    }

    /** XEP-0080 用户位置：有些客户端只发 geoloc 扩展、不带正文。 */
    private fun geoUriOf(m: Message): String? {
        val g = m.getExtension("geoloc", "http://jabber.org/protocol/geoloc") as? StandardExtensionElement ?: return null
        val lat = g.getFirstElement("lat")?.text?.trim().orEmpty()
        val lon = g.getFirstElement("lon")?.text?.trim().orEmpty()
        if (lat.isEmpty() || lon.isEmpty()) return null
        return "geo:$lat,$lon?q=$lat,$lon"
    }

    /** XHTML-IM（XEP-0071）富文本：保留加粗、颜色、链接等样式。 */
    private fun applyRich(msg: Msg, m: Message) {
        try {
            val x = XHTMLExtension.from(m)
            if (x.bodiesCount == 0) return
            val body = x.bodies.firstOrNull()?.toString().orEmpty()
            if (body.contains("<") && body.length < 20000) {
                // 保留位置/名片等已写入的结构化字段，HTML 只是附加信息，不能覆盖它们。
                val ex = try { JSONObject(msg.extra ?: "{}") } catch (_: Exception) { JSONObject() }
                ex.put("html", body)
                msg.extra = ex.toString()
            }
        } catch (_: Exception) {
        }
    }

    private fun oobUrl(m: Message): String? {
        val oob: StandardExtensionElement? = m.getExtension("x", NS_OOB)
        if (oob == null) return null
        return oob.getFirstElement("url")?.text
    }

    /** XMPP 没有统一的引用字段，兼容其他客户端发来的 “> 引用” 文本。 */
    private fun parseQuote(msg: Msg?) {
        if (msg == null || !msg.body.startsWith(">")) return
        val lines = msg.body.split("\n")
        val q = StringBuilder()
        var i = 0
        while (i < lines.size && lines[i].startsWith(">")) {
            q.append(lines[i].substring(1).trim()).append(' ')
            i++
        }
        while (i < lines.size && lines[i].trim().isEmpty()) i++
        val rest = StringBuilder()
        while (i < lines.size) {
            if (rest.isNotEmpty()) rest.append('\n')
            rest.append(lines[i])
            i++
        }
        if (q.isNotEmpty()) msg.replyBody = q.toString().trim()
        if (rest.isNotEmpty()) msg.body = rest.toString()
    }

    private fun stanzaId(m: Message): String {
        val id = m.stanzaId
        if (!id.isNullOrEmpty()) return id
        // 没有 stanza id 时不能用内容 hashCode：同一个人连发两条相同内容会被当成重复丢弃。
        return "x" + System.currentTimeMillis() + "-" + fallbackSeq.incrementAndGet()
    }

    private fun displayFor(bare: String): String {
        val s = core.db.session(acc.id, bare)
        if (s != null && s.name.isNotEmpty()) return s.name
        return localpart(bare)
    }

    // ---------------------------------------------------------------- 发消息

    override fun sendText(s: Session, text: String, local: Msg) {
        io.execute {
            try {
                var send = text
                if (local.replyTo.isNotEmpty()) {
                    var prev = local.replyBody
                    if (prev.length > 160) prev = prev.substring(0, 160) + "…"
                    send = "> " + local.replySender + "：" + prev + "\n\n" + text
                }
                if (s.isGroup()) {
                    val muc = joinMuc(s.peerId, false)
                    val m = muc.createMessage()
                    m.body = send
                    m.stanzaId = local.localId
                    // XEP-0372 引用：群聊里告诉 Conversations 等客户端“这是提及”，
                    // 不只是 @昵称 的普通文字。索引用正文里的 @昵称 定位。
                    for (id in mentionIdsOf(local)) {
                        val label = if (id == "@all" || id == "@room") "所有人" else localpart(id)
                        val at = send.indexOf("@" + label)
                        if (at < 0) continue
                        try {
                            m.addExtension(
                                StandardExtensionElement.builder("reference", "urn:xmpp:reference:0")
                                    .addAttribute("type", "mention")
                                    .addAttribute("uri", if (id == "@all" || id == "@room") "xmpp:room" else "xmpp:$id")
                                    .addAttribute("begin", at.toString())
                                    .addAttribute("end", (at + label.length + 1).toString())
                                    .build()
                            )
                        } catch (_: Exception) {
                        }
                    }
                    muc.sendMessage(m)
                } else {
                    val chat = chatFor(s.peerId)
                    val mode = core.chatPrefs.encryptMode(acc.id, s.peerId)
                    if (mode == "off") {
                        // 用户明确选了不加密：直接发明文，也不能再偷偷走 OMEMO。
                        val m = Message()
                        m.type = Message.Type.chat
                        m.body = send
                        m.stanzaId = local.localId
                        DeliveryReceiptManager.addDeliveryReceiptRequest(m)
                        chat.sendMessage(m)
                    } else {
                        val result = sendWithOmemo(chat, s.peerId, send, local)
                        if (result == -1) {
                            // 加密失败绝不能悄悄改发明文；用户看到失败原因后可以自己决定。
                            core.db.markFailed(acc.id, local.localId)
                            core.dispatchMessages(acc.id, s.peerId)
                            core.toast("OMEMO 加密失败，这条没有发出。可点输入框左侧锁图标改成“不加密”后重发")
                            return@execute
                        }
                        if (result == 0 && mode == "on") {
                            // “必须加密”时对方没有 OMEMO 设备不能降级成明文，否则用户以为加密了。
                            core.db.markFailed(acc.id, local.localId)
                            core.dispatchMessages(acc.id, s.peerId)
                            core.toast("对方没有可用的 OMEMO 设备，这条没有发送。可在会话菜单改成不加密")
                            return@execute
                        }
                        if (result == 0) {
                            val m = Message()
                            m.type = Message.Type.chat
                            m.body = send
                            m.stanzaId = local.localId
                            DeliveryReceiptManager.addDeliveryReceiptRequest(m)
                            chat.sendMessage(m)
                        }
                    }
                }
                core.db.updateState(acc.id, local.localId, local.localId, "ok")
                core.dispatchMessages(acc.id, s.peerId)
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("发送失败：" + shortMsg(e))
            }
        }
    }

    private fun xmppState(p: Presence): String {
        if (!p.isAvailable) return "offline"
        return when (p.mode) {
            Presence.Mode.away, Presence.Mode.xa -> "away"
            Presence.Mode.dnd -> "busy"
            else -> "online"
        }
    }

    private fun presenceMode(state: String): Presence.Mode = when (state) {
        "away" -> Presence.Mode.away
        "busy" -> Presence.Mode.dnd
        "offline", "invisible" -> Presence.Mode.available
        else -> Presence.Mode.available
    }

    /** 把「我」页保存的状态真正广播给花名册和已加入的群。 */
    private fun applyStatus() {
        val c = con ?: return
        val presence = core.chatPrefs.myPresence(acc.id)
        val text = core.chatPrefs.myStatus(acc.id)
        val visibility = core.chatPrefs.statusVisibility(acc.id)
        val p = Presence(
            if (visibility == "none" || presence == "invisible") Presence.Type.unavailable
            else Presence.Type.available
        )
        if (p.type == Presence.Type.available) {
            p.mode = presenceMode(presence)
            if (text.isNotEmpty()) p.status = text
        }
        try { c.sendStanza(p) } catch (_: Exception) {}
        // MUC 的在线状态只对房间成员可见；逐个房间更新，否则群里永远显示加入时的旧状态。
        if (p.type == Presence.Type.available) {
            for ((room, muc) in mucs) {
                try {
                    if (muc.isJoined) muc.changeAvailabilityStatus(text, presenceMode(presence))
                } catch (_: Exception) {}
            }
        }
    }

    override fun setStatus(presence: String, text: String, visibility: String, cb: ChatBackend.Callback<String>) {
        core.chatPrefs.setMyStatus(acc.id, presence, text, visibility)
        io.execute {
            try {
                val conn = con
                if (conn == null || !conn.isConnected) throw IOException("当前离线，状态已保存，连上后会广播")
                applyStatus()
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun fetchPresence(userId: String, peerId: String, cb: ChatBackend.Callback<Array<String>>) {
        val cached = core.db.memberPresence(acc.id, peerId, userId)
        try {
            val roster = Roster.getInstanceFor(con)
            val jid = JidCreate.entityBareFrom(userId)
            if (roster.getEntry(jid) != null) {
                val p = roster.getPresence(jid)
                cb.onOk(arrayOf(xmppState(p), p.status ?: ""))
                return
            }
        } catch (_: Exception) {
        }
        // 群里看到过的状态可以直接复用；没共享过就明确返回“没有公开状态”。
        if (cached != null) cb.onOk(cached) else cb.onErr("对方没有公开状态")
    }

    private fun sendLocationMessage(s: Session, local: Msg): Boolean {
        val ex = try { JSONObject(local.extra) } catch (_: Exception) { JSONObject() }
        val lat = ex.optDouble("lat", Double.NaN)
        val lon = ex.optDouble("lon", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return false
        val m = Message()
        m.type = if (s.isGroup()) Message.Type.groupchat else Message.Type.chat
        m.body = (if (local.body.isEmpty()) "位置" else local.body) + "\ngeo:$lat,$lon"
        m.stanzaId = local.localId
        val geo = StandardExtensionElement.builder("geoloc", "http://jabber.org/protocol/geoloc")
            .addElement(StandardExtensionElement.builder("lat", "http://jabber.org/protocol/geoloc").setText(lat.toString()).build())
            .addElement(StandardExtensionElement.builder("lon", "http://jabber.org/protocol/geoloc").setText(lon.toString()).build())
            .build()
        m.addExtension(geo)
        val payload = JSONObject()
        payload.put("t", "location")
        payload.put("lat", lat)
        payload.put("lon", lon)
        payload.put("name", ex.optString("name"))
        payload.put("address", ex.optString("address"))
        payload.put("accuracy", ex.optDouble("accuracy", 0.0))
        if (ex.optBoolean("live", false)) {
            payload.put("live", true)
            payload.put("liveId", ex.optString("liveId"))
            payload.put("expiresAt", ex.optLong("expiresAt", 0L))
        }
        m.addExtension(StandardExtensionElement.builder("weavechat", NS_WEAVE).setText(payload.toString()).build())
        if (s.isGroup()) joinMuc(s.peerId, false).sendMessage(m)
        else chatFor(s.peerId).sendMessage(m)
        return true
    }

    override fun sendLocation(s: Session, local: Msg) {
        io.execute {
            try {
                if (!sendLocationMessage(s, local)) {
                    // 坐标坏了就退回普通文本，至少不把消息吞掉。
                    sendText(s, local.body, local)
                } else {
                    core.db.updateState(acc.id, local.localId, local.localId, "ok")
                    core.dispatchMessages(acc.id, s.peerId)
                }
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("位置发送失败：" + shortMsg(e))
            }
        }
    }

    override fun sendLiveLocation(
        s: Session, liveId: String, lat: Double, lon: Double, accuracy: Double,
        active: Boolean, expiresAt: Long, cb: ChatBackend.Callback<String>
    ) {
        io.execute {
            try {
                val m = Message()
                m.type = if (s.isGroup()) Message.Type.groupchat else Message.Type.chat
                m.stanzaId = "live" + System.currentTimeMillis()
                val o = JSONObject()
                o.put("t", if (active) "live" else "livestop")
                o.put("liveId", liveId)
                o.put("lat", lat)
                o.put("lon", lon)
                o.put("accuracy", accuracy)
                o.put("expiresAt", expiresAt)
                m.addExtension(StandardExtensionElement.builder("weavechat", NS_WEAVE).setText(o.toString()).build())
                if (s.isGroup()) joinMuc(s.peerId, false).sendMessage(m)
                else chatFor(s.peerId).sendMessage(m)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    /**
     * 把本地消息的结构化类型带给对方。没有这些元数据，别的客户端只能看到
     * 一个 OOB 文件链接，于是动态贴纸变静态图、语音变普通文件、名片变一段文字。
     */
    private fun attachKindMeta(m: Message, local: Msg, url: String) {
        val ex = try { JSONObject(local.extra ?: "") } catch (_: Exception) { JSONObject() }
        val t = when (local.kind) {
            "image" -> when {
                ex.optBoolean("sticker", false) -> "sticker"
                ex.optBoolean("bubbleImage", false) -> "bubble"
                else -> ""
            }
            "audio" -> "audio"
            "file" -> "file"
            "card" -> "card"
            else -> ""
        }
        if (t.isEmpty()) return
        val o = JSONObject()
        o.put("t", t)
        o.put("url", url)
        o.put("name", local.body.ifEmpty { ex.optString("name") })
        o.put("size", local.mediaSize)
        when (t) {
            "bubble" -> {
                o.put("bubble", true)
                o.put("bubbleKey", ex.optString("bubbleKey"))
                o.put("text", ex.optString("text", local.body))
            }
            "sticker" -> {
                o.put("sticker", true)
                o.put("animated", ex.optBoolean("animated", false))
                o.put("mime", ex.optString("mime"))
                o.put("asset", ex.optString("asset"))
            }
            "audio" -> o.put("duration", ex.optLong("duration", 0L))
            "file" -> o.put("mime", ex.optString("mime"))
            "card" -> {
                o.put("card", true)
                o.put("cardType", ex.optString("cardType", "user"))
                o.put("cardId", ex.optString("cardId"))
                o.put("cardName", ex.optString("cardName"))
                o.put("cardAvatar", ex.optString("cardAvatar"))
            }
        }
        m.addExtension(StandardExtensionElement.builder("weavechat", NS_WEAVE).setText(o.toString()).build())
    }

    override fun sendImage(s: Session, file: File, local: Msg) {
        io.execute {
            try {
                val up = HttpFileUploadManager.getInstanceFor(con)
                if (!up.isUploadServiceDiscovered && !up.discoverUploadService()) {
                    throw IOException("该服务器未提供文件上传（XEP-0363）")
                }
                val url = up.uploadFile(file)
                val m = Message()
                m.type = if (s.isGroup()) Message.Type.groupchat else Message.Type.chat
                m.body = local.body.ifEmpty { url.toString() }
                m.stanzaId = local.localId
                val oob = StandardExtensionElement.builder("x", NS_OOB)
                    .addElement(StandardExtensionElement.builder("url", NS_OOB).setText(url.toString()).build())
                    .build()
                m.addExtension(oob)
                attachKindMeta(m, local, url.toString())
                if (s.isGroup()) {
                    joinMuc(s.peerId, false).sendMessage(m)
                } else {
                    chatFor(s.peerId).sendMessage(m)
                }
                core.db.updateState(acc.id, local.localId, local.localId, "ok")
                core.db.touchSession(acc.id, s.peerId, "[图片]", local.ts, false)
                core.dispatchMessages(acc.id, s.peerId)
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("图片发送失败：" + shortMsg(e))
            }
        }
    }

    override fun sendFile(s: Session, file: File, local: Msg) {
        io.execute {
            try {
                val up = HttpFileUploadManager.getInstanceFor(con)
                if (!up.isUploadServiceDiscovered && !up.discoverUploadService()) {
                    throw IOException("该服务器未提供文件上传（XEP-0363）")
                }
                val url = up.uploadFile(file)
                val m = Message()
                m.type = if (s.isGroup()) Message.Type.groupchat else Message.Type.chat
                m.body = local.body.ifEmpty { file.name }
                m.stanzaId = local.localId
                val oob = StandardExtensionElement.builder("x", NS_OOB)
                    .addElement(StandardExtensionElement.builder("url", NS_OOB).setText(url.toString()).build())
                    .build()
                m.addExtension(oob)
                attachKindMeta(m, local, url.toString())
                if (s.isGroup()) joinMuc(s.peerId, false).sendMessage(m)
                else chatFor(s.peerId).sendMessage(m)
                core.db.updateState(acc.id, local.localId, local.localId, "ok")
                core.dispatchMessages(acc.id, s.peerId)
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("文件发送失败：" + shortMsg(e))
            }
        }
    }

    override fun sendAudio(s: Session, file: File, local: Msg) {
        io.execute {
            try {
                val up = HttpFileUploadManager.getInstanceFor(con)
                if (!up.isUploadServiceDiscovered && !up.discoverUploadService()) {
                    throw IOException("该服务器未提供文件上传（XEP-0363）")
                }
                val url = up.uploadFile(file)
                val m = Message()
                m.type = if (s.isGroup()) Message.Type.groupchat else Message.Type.chat
                m.body = local.body.ifEmpty { file.name }
                m.stanzaId = local.localId
                val oob = StandardExtensionElement.builder("x", NS_OOB)
                    .addElement(StandardExtensionElement.builder("url", NS_OOB).setText(url.toString()).build())
                    .build()
                m.addExtension(oob)
                attachKindMeta(m, local, url.toString())
                if (s.isGroup()) joinMuc(s.peerId, false).sendMessage(m)
                else chatFor(s.peerId).sendMessage(m)
                core.db.updateState(acc.id, local.localId, local.localId, "ok")
                core.db.touchSession(acc.id, s.peerId, "🎙 语音", local.ts, false)
                core.dispatchMessages(acc.id, s.peerId)
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("语音发送失败：" + shortMsg(e))
            }
        }
    }

    override fun sendTyping(peerId: String, typing: Boolean) {
        val sess = core.db.session(acc.id, peerId) ?: return
        io.execute {
            try {
                val m = Message()
                m.addExtension(
                    StandardExtensionElement.builder(
                        if (typing) "composing" else "active", NS_CHATSTATES
                    ).build()
                )
                if (sess.isGroup()) {
                    // 群里的输入状态必须走 MUC 的 groupchat，私聊 Chat 会发到房间 JID 的
                    // 单聊会话上，房间里的人根本收不到。
                    m.type = Message.Type.groupchat
                    joinMuc(peerId, false).sendMessage(m)
                } else {
                    m.type = Message.Type.chat
                    chatFor(peerId).sendMessage(m)
                }
            } catch (_: Exception) {
            }
        }
    }

    override fun markRead(s: Session, eventId: String?) {
        // XMPP 标准里没有通用「已读」回执；XEP-0184 回执在收到消息时已自动回送
    }

    override fun loadHistory(s: Session, limit: Int) {
        io.execute {
            try {
                if (s.isGroup()) { loadMucHistory(s, limit, false); return@execute }
                val mam = MamManager.getInstanceFor(con)
                if (!mam.isSupported) return@execute
                val jid = JidCreate.entityBareFrom(s.peerId)
                val q = mam.queryMostRecentPage(jid, limit)
                for (m in q.messages) {
                    val id = stanzaId(m)
                    if (core.db.exists(acc.id, id)) continue
                    if (m.body == null) continue
                    val msg = Msg()
                    msg.accountId = acc.id
                    msg.peerId = s.peerId
                    msg.msgId = id
                    msg.senderId = if (m.from == null) s.peerId
                    else m.from.asEntityBareJidIfPossible().toString()
                    msg.outgoing = msg.senderId.equals(acc.userId, ignoreCase = true)
                    msg.senderName = if (msg.outgoing) acc.shortName() else displayFor(s.peerId)
                    // MAM 里的历史消息必须用服务器给的送达时间，否则全排到底部并显示“刚刚”。
                    msg.ts = DelayInformation.from(m)?.stamp?.time ?: System.currentTimeMillis()
                    // 用户清过记录后，服务器历史里早于清除时间点的消息不能再“长回来”。
                    if (msg.ts > 0 && msg.ts <= core.chatPrefs.clearedAt(acc.id, s.peerId)) continue
                    val body = m.body
                    if (isImage(body)) {
                        msg.kind = "image"
                        msg.mediaUrl = body.trim()
                    } else {
                        msg.kind = "text"
                    }
                    msg.body = body
                    msg.state = "ok"
                    core.db.insert(msg)
                }
                core.dispatchMessages(acc.id, s.peerId)
            } catch (_: Exception) {
            }
        }
    }

    override fun loadMoreHistory(s: Session, limit: Int) {
        if (!s.isGroup()) { loadHistory(s, limit); return }
        io.execute {
            try { loadMucHistory(s, limit, true) } catch (_: Exception) {}
        }
    }

    /** 群聊 MAM：先取最近一页，上滑时用同一个查询往前翻。 */
    private fun loadMucHistory(s: Session, limit: Int, older: Boolean) {
        val mam = MamManager.getInstanceFor(con)
        if (!mam.isSupported) return
        val jid = JidCreate.entityBareFrom(s.peerId)
        val q = mamQueries.getOrPut(s.peerId) { mam.queryMostRecentPage(jid, limit) }
        val list = if (older) q.pagePrevious(limit) else q.messages
        for (m in list) {
            if (m.body == null) continue
            val id = stanzaId(m)
            if (core.db.exists(acc.id, id)) continue
            val msg = Msg()
            msg.accountId = acc.id
            msg.peerId = s.peerId
            msg.msgId = id
            val nick = if (m.from == null) "" else m.from.getResourceOrEmpty().toString()
            msg.senderId = if (nick.isNotEmpty() && nick == mucNicks[s.peerId]) acc.userId
            else if (m.from == null) s.peerId else m.from.toString()
            msg.outgoing = msg.senderId.equals(acc.userId, ignoreCase = true)
            msg.senderName = if (nick.isNotEmpty()) nick else s.peerId
            msg.ts = DelayInformation.from(m)?.stamp?.time ?: System.currentTimeMillis()
            if (msg.ts > 0 && msg.ts <= core.chatPrefs.clearedAt(acc.id, s.peerId)) continue
            val body = m.body
            val media = oobUrl(m) ?: if (isMediaUrl(body)) body.trim() else null
            if (media != null) {
                msg.kind = mediaKind(media)
                msg.mediaUrl = media
                msg.body = body.replace(media, "").trim()
            } else {
                msg.kind = "text"
                msg.body = body
            }
            msg.state = "ok"
            core.db.insert(msg)
        }
        core.dispatchMessages(acc.id, s.peerId)
    }

    override fun createRoom(name: String, topic: String, public: Boolean, encrypted: Boolean, cb: ChatBackend.Callback<String>) {
        createRoomEx(name, topic, public, false, if (public) "public" else "invite", if (public) "shared" else "joined", "", cb)
    }

    override fun createRoom(name: String, topic: String, public: Boolean, encrypted: Boolean, joinRule: String, history: String, cb: ChatBackend.Callback<String>) {
        createRoomEx(name, topic, public, false, joinRule, history, "", cb)
    }

    override fun createRoomEx(
        name: String, topic: String, public: Boolean, encrypted: Boolean,
        joinRule: String, history: String, password: String, cb: ChatBackend.Callback<String>
    ) {
        io.execute {
            try {
                val domain = mucDomain() ?: throw IOException("服务器没有配置群组服务")
                val local = "weave" + System.currentTimeMillis().toString().takeLast(8)
                val roomJid = JidCreate.entityBareFrom(local + "@" + domain)
                val mgr = MultiUserChatManager.getInstanceFor(con)
                val muc = mgr.getMultiUserChat(roomJid)
                val nick = Resourcepart.from("owner" + (System.currentTimeMillis() % 10000))
                muc.createOrJoin(nick)
                val form = muc.getConfigurationForm()
                val fill = form.getFillableForm()
                setField(fill, "muc#roomconfig_roomname", name)
                setField(fill, "muc#roomconfig_roomdesc", topic)
                setField(fill, "muc#roomconfig_publicroom", public)
                setField(fill, "muc#roomconfig_persistentroom", true)
                setField(fill, "muc#roomconfig_membersonly", joinRule == "invite")
                setField(fill, "muc#roomconfig_passwordprotectedroom", password.isNotEmpty())
                if (password.isNotEmpty()) setField(fill, "muc#roomconfig_roomsecret", password)
                setField(fill, "muc#roomconfig_whois", if (joinRule == "invite") "moderators" else "anyone")
                setField(fill, "muc#roomconfig_historylength", if (history == "joined") "0" else "50")
                muc.sendConfigurationForm(fill)
                try { muc.leave() } catch (_: Exception) {}
                mucs.remove(roomJid.toString())
                mucNicks.remove(roomJid.toString())
                joinMuc(roomJid.toString(), false, password.ifEmpty { null })
                val s = core.ensureSession(acc.id, roomJid.toString(), name, "group")
                s.joined = true
                core.db.upsertSession(s)
                if (password.isNotEmpty()) saveRoomPassword(roomJid.toString(), password)
                saveRoomFlags(roomJid.toString(), joinRule == "invite", history)
                core.refreshSessions()
                cb.onOk(roomJid.toString())
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    private fun storedRoomPassword(room: String): String? {
        val s = core.db.session(acc.id, room) ?: return null
        for (part in s.extra.split(',')) {
            if (!part.startsWith("mucpwd:")) continue
            return try {
                String(Base64.decode(part.substring(7), Base64.NO_WRAP), Charsets.UTF_8)
            } catch (_: Exception) { null }
        }
        return null
    }

    private fun saveRoomPassword(room: String, password: String?) {
        val s = core.db.session(acc.id, room) ?: return
        val parts = s.extra.split(',').filter { it.isNotEmpty() && !it.startsWith("mucpwd:") }.toMutableList()
        if (!password.isNullOrEmpty()) {
            parts.add("mucpwd:" + Base64.encodeToString(password.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
        }
        val next = parts.joinToString(",")
        if (next != s.extra) {
            s.extra = next
            core.db.upsertSession(s)
        }
    }

    private fun saveRoomFlags(room: String, membersOnly: Boolean, history: String) {
        val s = core.db.session(acc.id, room) ?: return
        val parts = s.extra.split(',').filter {
            it.isNotEmpty() && it != "mucmembers" && !it.startsWith("muchist:")
        }.toMutableList()
        if (membersOnly) parts.add("mucmembers")
        parts.add("muchist:" + if (history == "joined") "joined" else "shared")
        val next = parts.joinToString(",")
        if (next != s.extra) {
            s.extra = next
            core.db.upsertSession(s)
        }
    }

    private fun setField(fill: FillableForm, field: String, value: Any) {
        try {
            if (fill.getField(field) == null) return
            when (value) {
                is Boolean -> fill.setAnswer(field, value)
                is String -> fill.setAnswer(field, value)
                else -> fill.setAnswer(field, value.toString())
            }
        } catch (_: Exception) {
        }
    }

    override fun inviteToRoom(roomId: String, userId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val muc = joinMuc(roomId, false)
                val jid = JidCreate.entityBareFrom(userId.trim())
                // 成员专属房必须先给成员身份，否则邀请也会被服务器拒绝。
                try { muc.grantMembership(jid) } catch (_: Exception) {}
                muc.invite(jid, "邀请你加入「" + roomName(roomId) + "」")
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun setRoomConfig(
        roomId: String, name: String, topic: String, membersOnly: Boolean,
        password: String, history: String, cb: ChatBackend.Callback<String>
    ) {
        io.execute {
            try {
                val muc = joinMuc(roomId, false)
                val form = muc.getConfigurationForm()
                val fill = form.getFillableForm()
                if (name.isNotEmpty()) setField(fill, "muc#roomconfig_roomname", name)
                setField(fill, "muc#roomconfig_roomdesc", topic)
                setField(fill, "muc#roomconfig_membersonly", membersOnly)
                setField(fill, "muc#roomconfig_passwordprotectedroom", password.isNotEmpty())
                if (password.isNotEmpty()) setField(fill, "muc#roomconfig_roomsecret", password)
                setField(fill, "muc#roomconfig_historylength", if (history == "joined") "0" else "50")
                muc.sendConfigurationForm(fill)
                saveRoomPassword(roomId, password)
                saveRoomFlags(roomId, membersOnly, history)
                val s = core.db.session(acc.id, roomId)
                if (s != null && name.isNotEmpty()) {
                    s.name = name
                    core.db.upsertSession(s)
                    core.refreshSessions()
                }
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun roomPassword(roomId: String): String = storedRoomPassword(roomId) ?: ""

    override fun roomMembersOnly(roomId: String): Boolean {
        val s = core.db.session(acc.id, roomId) ?: return false
        return s.extra.split(',').contains("mucmembers")
    }

    override fun roomHistory(roomId: String): String {
        val s = core.db.session(acc.id, roomId) ?: return ""
        return if (s.extra.split(',').contains("muchist:shared")) "shared" else "joined"
    }

    override fun joinRoom(idOrAlias: String, cb: ChatBackend.Callback<String>) {
        joinRoom(idOrAlias, "", cb)
    }

    override fun joinRoom(idOrAlias: String, password: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                var room = idOrAlias.trim()
                if (room.startsWith("@")) {
                    cb.onErr("请填写房间地址，如 room@conference.example.org")
                    return@execute
                }
                if (!room.contains("@")) {
                    val mucDomain = mucDomain() ?: run {
                        cb.onErr("服务器未提供群组服务（MUC）")
                        return@execute
                    }
                    room = "$room@$mucDomain"
                }
                joinMuc(room, true, password.ifEmpty { null })
                if (password.isNotEmpty()) saveRoomPassword(room, password)
                cb.onOk(room)
            } catch (e: Exception) {
                val m = shortMsg(e)
                cb.onErr(
                    if (m.contains("registration-required", true) || m.contains("forbidden", true) ||
                        m.contains("members only", true) || m.contains("not allowed", true)
                    ) "这个群只允许成员加入，需要群主或管理员邀请，不能直接申请"
                    else m
                )
            }
        }
    }

    private fun mucDomain(): String? {
        try {
            val domains = MultiUserChatManager.getInstanceFor(con).mucServiceDomains
            if (domains.isNotEmpty()) return domains[0].toString()
        } catch (_: Exception) {
        }
        var d = acc.server
        val c = d.indexOf(':')
        if (c > 0) d = d.substring(0, c)
        return "conference.$d"
    }

    /** 记录 MUC 成员名册，并把加入、退出、踢人、权限变化写成带操作者的通知。 */
    private fun noteMucPresence(room: String, nick: String, real: String, p: Presence) {
        if (nick.isEmpty()) return
        val now = System.currentTimeMillis()
        val initial = now - (mucJoinedAt[room] ?: now) < INITIAL_MUC_GRACE_MS
        val roster = mucRoster.computeIfAbsent(room) { Collections.synchronizedMap(HashMap()) }
        val roles = mucRoles.computeIfAbsent(room) { Collections.synchronizedMap(HashMap()) }
        val x = p.getExtension("x", NS_MUC_USER) as? StandardExtensionElement
        val item = x?.getFirstElement("item")
        val role = item?.getAttributeValue("role").orEmpty()
        val aff = item?.getAttributeValue("affiliation").orEmpty()
        val nowStatus = role + "|" + aff
        val actorEl = item?.getFirstElement("actor")
        val actorJid = actorEl?.getAttributeValue("jid").orEmpty()
        val actorNick = actorEl?.getAttributeValue("nick").orEmpty()
        val actor = actorNick.ifEmpty {
            if (actorJid.isNotEmpty()) localpart(actorJid) else ""
        }
        val selfNick = mucNicks[room]
        if (p.type == Presence.Type.unavailable) {
            val existed = roster.remove(nick) != null
            val oldStatus = roles.remove(nick)
            if (initial || !existed || nick == selfNick) return
            val code = x?.getElements("status")?.firstOrNull()?.getAttributeValue("code").orEmpty()
            when (code) {
                "301" -> mucNotice(room, actor.ifEmpty { "管理员" }, "将 " + nick + " 封禁并移出群聊", actorJid, real, nick)
                "307" -> mucNotice(room, actor.ifEmpty { "管理员" }, "将 " + nick + " 移出群聊", actorJid, real, nick)
                "321" -> mucNotice(room, actor.ifEmpty { "管理员" }, "因权限变更将 " + nick + " 移出群聊", actorJid, real, nick)
                else -> mucNotice(room, nick, "退出群聊", real, real, nick)
            }
            return
        }
        val isNew = roster.put(nick, real) == null
        val oldStatus = roles.put(nick, nowStatus)
        if (initial || nick == selfNick) return
        if (isNew) {
            mucNotice(room, nick, "加入群聊", real, real, nick)
        } else if (oldStatus != null && oldStatus != nowStatus) {
            val label = when {
                role == "moderator" -> "设为主持人"
                aff == "admin" -> "设为管理员"
                aff == "owner" -> "设为主人"
                role == "visitor" -> "取消发言权限"
                role == "participant" -> "恢复发言权限"
                aff == "member" -> "设为成员"
                aff == "outcast" -> "移出成员名单"
                else -> "调整了权限"
            }
            mucNotice(room, actor.ifEmpty { "管理员" }, "将 " + nick + " " + label, actorJid, real, nick)
        }
    }

    private fun mucNotice(
        room: String,
        actor: String,
        action: String,
        actorJid: String,
        targetJid: String = "",
        targetName: String = ""
    ) {
        val s = core.db.session(acc.id, room) ?: return
        if (!s.isGroup()) return
        val text = if (actor == "你") "你 " + action else actor + " " + action
        val m = Msg()
        m.accountId = acc.id
        m.peerId = room
        m.msgId = "muc-group:" + room + ":" + System.currentTimeMillis() + ":" + Math.abs(text.hashCode())
        m.body = text
        m.kind = "notice"
        m.ts = System.currentTimeMillis()
        m.senderId = actorJid
        m.senderName = actor
        val whoId = targetJid.ifEmpty { actorJid }
        val who = targetName.ifEmpty { if (whoId.isEmpty()) actor else localpart(whoId) }
        val extra = JSONObject().put("groupEvent", true)
        if (whoId.isNotEmpty()) {
            extra.put("eventUserId", whoId)
            extra.put("eventName", who)
            // XMPP 没有统一的群头像字段，能拿到真实 JID 时尝试对方 vCard 头像；
            // 没有 vCard 就继续显示名字首字母，不能伪装成已加载。
            extra.put("eventAvatar", "vcard:" + whoId)
        }
        m.extra = extra.toString()
        core.onIncoming(acc.id, room, m, null, null, true)
    }

    private fun joinMuc(room: String, force: Boolean, password: String? = null): MultiUserChat {        val pwd = password ?: storedRoomPassword(room)
        val existing = mucs[room]
        if (existing != null && existing.isJoined && !force) return existing
        val jid = JidCreate.entityBareFrom(room)
        val muc = MultiUserChatManager.getInstanceFor(con).getMultiUserChat(jid)
        if (mucBound[muc] == null) {
        muc.addParticipantListener { p ->
            try {
                val from = p.from ?: return@addParticipantListener
                val nick = from.resourceOrEmpty.toString()
                var real = from.asEntityBareJidIfPossible()?.toString().orEmpty()
                val occ = muc.getOccupant(from.asEntityFullJidIfPossible())
                if (occ?.jid != null) real = occ.jid.toString()
                if (real.isEmpty()) real = from.toString()
                core.onPresence(acc.id, room, real, xmppState(p), p.status ?: "")
                noteMucPresence(room, nick, real, p)
            } catch (_: Exception) {
            }
        }
        // 群名（XEP-0045 subject）变化：谁改的就写谁，不能只留一句“群名已更新”。
        muc.addSubjectUpdatedListener { subject, from ->
            try {
                val now = System.currentTimeMillis()
                val initial = now - (mucJoinedAt[room] ?: now) < INITIAL_MUC_GRACE_MS
                val nick = from?.resourceOrEmpty?.toString().orEmpty()
                val who = nick.ifEmpty { mucNicks[room] ?: "有人" }
                if (!initial && subject != null) {
                    val targetJid = mucRoster[room]?.get(nick).orEmpty()
                    mucNotice(room, who, "将群名改为「" + subject + "」", "", targetJid, nick)
                }
            } catch (_: Exception) {
            }
        }
        muc.addMessageListener { m ->
            val nick0 = if (m.from == null) "" else m.from.getResourceOrEmpty().toString()
            val full0 = if (m.from == null) room else m.from.toString()
            if (takeCallEvent(m, room, false, full0, nick0)) return@addMessageListener
            var eventSender = full0
            try {
                val ff = m.from?.asEntityFullJidIfPossible()
                if (ff != null) {
                    val occ = muc.getOccupant(ff)
                    if (occ?.jid != null) eventSender = occ.jid.toString()
                }
            } catch (_: Exception) {}
            if (takeWeaveEvent(m, room, false, eventSender, nick0, true)) return@addMessageListener
            if (m.body == null) return@addMessageListener
            val nick = if (m.from == null) "" else m.from.getResourceOrEmpty().toString()
            val full = if (m.from == null) room else m.from.toString()
            val self = con?.user?.toString() ?: ""
            if (full.equals(self, ignoreCase = true)) return@addMessageListener
            val myNick = mucNicks[room]
            if (myNick != null && myNick == nick) return@addMessageListener
            val sid = stanzaId(m)
            if (core.db.exists(acc.id, sid)) return@addMessageListener
            val msg = Msg()
            msg.accountId = acc.id
            msg.peerId = room
            msg.msgId = sid
            // 群消息必须用“具体成员”的 JID 或 room/nick 做 senderId。
            // 不能用房间 bare JID，否则全群消息都会变成同一个发送者，头像/分组/己方判断全会串。
            var senderId = full
            try {
                val ff = m.from?.asEntityFullJidIfPossible()
                if (ff != null) {
                    val occ = muc.getOccupant(ff)
                    if (occ != null && occ.jid != null) senderId = occ.jid.toString()
                }
            } catch (_: Exception) {
            }
            if (senderId.equals(acc.userId, ignoreCase = true)) return@addMessageListener
            msg.senderId = senderId
            msg.senderName = if (nick.isEmpty()) senderId else nick
            msg.ts = DelayInformation.from(m)?.stamp?.time ?: System.currentTimeMillis()
            msg.outgoing = false
            msg.state = "ok"
            val body = m.body
            val media = oobUrl(m) ?: if (isMediaUrl(body)) body.trim() else null
            if (media != null) {
                msg.kind = mediaKind(media)
                msg.mediaUrl = media
                msg.body = body.replace(media, "").trim()
            } else {
                msg.kind = "text"
                msg.body = body
            }
            applyRich(msg, m)
            parseQuote(msg)
            core.onIncoming(acc.id, room, msg, roomName(room), "group", !core.isOpen(acc.id, room))
        }
        mucBound[muc] = true
        }
        var nick = Resourcepart.from(acc.shortName().replace(Regex("[^\\w\\u4e00-\\u9fa5]"), ""))
        if (nick.length == 0) nick = Resourcepart.from("user" + (Math.random() * 1000).toInt())
        // 刚进房时服务器会把现有成员全部推一遍；这段宽限期只建名册，不刷“加入群聊”。
        mucJoinedAt[room] = System.currentTimeMillis()
        if (pwd.isNullOrEmpty()) muc.join(nick) else muc.join(nick, pwd)
        if (!pwd.isNullOrEmpty()) saveRoomPassword(room, pwd)
        mucs[room] = muc
        mucNicks[room] = nick.toString()
        core.ensureSession(acc.id, room, roomName(room), "group")
        return muc
    }

    /** XMPP 的投票、回应、编辑：同样是自定义扩展，真实写入对端数据库。 */
    private fun takeWeaveEvent(m: Message, peer: String, outgoing: Boolean, sender: String, nick: String = "", group: Boolean = false): Boolean {
        val el = m.getExtension("weavechat", NS_WEAVE) as? StandardExtensionElement ?: return false
        if (outgoing) return true
        if (group && nick.isNotEmpty() && nick == mucNicks[peer]) return true
        val raw = el.text ?: return true
        val o = try { JSONObject(raw) } catch (_: Exception) { return true }
        val t = o.optString("t")
        if (t.isEmpty()) return true
        val target = o.optString("target")
        when (t) {
            "location" -> {
                val sid = stanzaId(m)
                if (core.db.exists(acc.id, sid)) return true
                val msg = Msg()
                msg.accountId = acc.id
                msg.peerId = peer
                msg.msgId = sid
                msg.senderId = sender
                msg.senderName = if (nick.isNotEmpty()) nick else displayFor(sender)
                msg.ts = System.currentTimeMillis()
                msg.outgoing = false
                msg.state = "ok"
                msg.kind = "location"
                msg.body = o.optString("address", o.optString("name", "位置"))
                val ex = JSONObject()
                ex.put("location", true)
                ex.put("lat", o.optDouble("lat", 0.0))
                ex.put("lon", o.optDouble("lon", 0.0))
                ex.put("accuracy", o.optDouble("accuracy", 0.0))
                ex.put("name", o.optString("name"))
                ex.put("address", o.optString("address"))
                if (o.optBoolean("live", false)) {
                    ex.put("live", true)
                    ex.put("liveId", o.optString("liveId"))
                    ex.put("expiresAt", o.optLong("expiresAt", 0L))
                }
                msg.extra = ex.toString()
                core.onIncoming(acc.id, peer, msg, if (group) peer else displayFor(peer),
                    if (group) "group" else "dm", !core.isOpen(acc.id, peer))
            }
            "live", "livestop" -> {
                val liveId = o.optString("liveId")
                if (liveId.isNotEmpty()) {
                    core.onLiveLocation(
                        acc.id, peer, liveId, sender,
                        if (nick.isNotEmpty()) nick else displayFor(sender),
                        o.optDouble("lat", 0.0), o.optDouble("lon", 0.0),
                        o.optDouble("accuracy", 0.0), t == "live", o.optLong("expiresAt", 0L)
                    )
                }
            }
            "sticker", "bubble", "audio", "file" -> {
                val sid = stanzaId(m)
                if (core.db.exists(acc.id, sid)) return true
                val msg = Msg()
                msg.accountId = acc.id
                msg.peerId = peer
                msg.msgId = sid
                msg.senderId = sender
                msg.senderName = if (nick.isNotEmpty()) nick else displayFor(sender)
                msg.ts = System.currentTimeMillis()
                msg.outgoing = false
                msg.state = "ok"
                msg.mediaUrl = o.optString("url")
                msg.mediaSize = o.optLong("size", 0L)
                val ex = JSONObject()
                if (t == "sticker" || t == "bubble") {
                    msg.kind = "image"
                    msg.body = o.optString("name")
                    if (t == "sticker") {
                        ex.put("sticker", true)
                        ex.put("animated", o.optBoolean("animated", false))
                        ex.put("mime", o.optString("mime", "image/webp"))
                        ex.put("asset", o.optString("asset"))
                    } else {
                        // 对方收到的就是一张画好气泡的图，不能再套一层聊天气泡。
                        ex.put("bubbleImage", true)
                        ex.put("bubbleKey", o.optString("bubbleKey"))
                        ex.put("text", o.optString("text", msg.body))
                    }
                } else {
                    msg.kind = t
                    msg.body = o.optString("name")
                    if (t == "audio") ex.put("duration", o.optLong("duration", 0L))
                    ex.put("mime", o.optString("mime"))
                }
                msg.extra = ex.toString()
                core.onIncoming(acc.id, peer, msg, if (group) peer else displayFor(peer),
                    if (group) "group" else "dm", !core.isOpen(acc.id, peer))
            }
            "poll" -> {
                val sid = stanzaId(m)
                if (core.db.exists(acc.id, sid)) return true
                val ex = JSONObject()
                ex.put("question", o.optString("q"))
                ex.put("disclosed", o.optBoolean("disclosed", true))
                ex.put("max", o.optInt("max", 1))
                ex.put("closed", false)
                ex.put("votes", JSONObject())
                ex.put("options", o.optJSONArray("options") ?: JSONArray())
                val msg = Msg()
                msg.accountId = acc.id
                msg.peerId = peer
                msg.msgId = sid
                msg.senderId = sender
                msg.senderName = if (nick.isNotEmpty()) nick else displayFor(sender)
                msg.ts = System.currentTimeMillis()
                msg.outgoing = false
                msg.state = "ok"
                msg.kind = "poll"
                msg.body = o.optString("q")
                msg.extra = ex.toString()
                core.onIncoming(acc.id, peer, msg, if (group) peer else displayFor(peer), if (group) "group" else "dm", !core.isOpen(acc.id, peer))
            }
            "pollvote" -> {
                val targetMsg = core.db.byMsgId(acc.id, target) ?: return true
                val ex = try { JSONObject(targetMsg.extra) } catch (_: Exception) { JSONObject() }
                val votes = ex.optJSONObject("votes") ?: JSONObject()
                votes.put(sender, o.optJSONArray("answers") ?: JSONArray())
                ex.put("votes", votes)
                core.db.updateExtra(acc.id, target, ex.toString())
                core.dispatchMessages(acc.id, peer)
            }
            "pollend" -> {
                val targetMsg = core.db.byMsgId(acc.id, target) ?: return true
                val ex = try { JSONObject(targetMsg.extra) } catch (_: Exception) { JSONObject() }
                ex.put("closed", true)
                core.db.updateExtra(acc.id, target, ex.toString())
                core.dispatchMessages(acc.id, peer)
            }
            "reaction" -> {
                val targetMsg = core.db.byMsgId(acc.id, target) ?: return true
                val ex = try { JSONObject(targetMsg.extra) } catch (_: Exception) { JSONObject() }
                val reactions = ex.optJSONObject("reactions") ?: JSONObject()
                val key = o.optString("key")
                val users = reactions.optJSONArray(key) ?: JSONArray()
                val remove = o.optBoolean("remove", false)
                val next = JSONArray()
                for (i in 0 until users.length()) {
                    val u = users.optString(i)
                    if (u != sender) next.put(u)
                }
                if (!remove) next.put(sender)
                reactions.put(key, next)
                ex.put("reactions", reactions)
                core.db.updateExtra(acc.id, target, ex.toString())
                core.dispatchMessages(acc.id, peer)
            }
            "edit" -> {
                val targetMsg = core.db.byMsgId(acc.id, target) ?: return true
                val ex = try { JSONObject(targetMsg.extra) } catch (_: Exception) { JSONObject() }
                ex.put("edited", true)
                core.db.updateBody(acc.id, target, o.optString("body"), ex.toString())
                core.dispatchMessages(acc.id, peer)
            }
        }
        return true
    }

    private fun sendWeaveRaw(s: Session, json: JSONObject, body: String?, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                if (s.isGroup()) joinMuc(s.peerId, false)
                val jid = JidCreate.entityBareFrom(if (s.isGroup()) s.peerId else s.address())
                val mt = if (s.isGroup()) Message.Type.groupchat else Message.Type.chat
                val m = Message(jid, mt)
                if (!body.isNullOrEmpty()) m.body = body
                val el = StandardExtensionElement.builder("weavechat", NS_WEAVE).setText(json.toString()).build()
                m.addExtension(el)
                val id = "we" + System.currentTimeMillis() + (Math.random() * 100000).toInt()
                m.stanzaId = id
                val connection = con ?: throw IOException("未连接")
                connection.sendStanza(m)
                cb.onOk(id)
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun supportsPolls(): Boolean = true
    override fun supportsReactions(): Boolean = true
    override fun supportsEdits(): Boolean = true

    override fun sendPoll(s: Session, question: String, options: List<String>, maxSelections: Int, disclosed: Boolean, cb: ChatBackend.Callback<String>) {
        val o = JSONObject()
        o.put("t", "poll")
        o.put("q", question)
        o.put("max", maxSelections)
        o.put("disclosed", disclosed)
        val arr = JSONArray()
        for ((i, t) in options.withIndex()) arr.put(JSONObject().put("id", "opt" + (i + 1)).put("text", t))
        o.put("options", arr)
        // 不识别织语 poll 扩展的客户端至少能看到完整投票内容，而不是一片空白。
        val text = StringBuilder(question)
        for ((i, t) in options.withIndex()) text.append("\n").append(i + 1).append(". ").append(t)
        text.append("\n（在织语 WeaveChat 中可参与投票）")
        sendWeaveRaw(s, o, text.toString(), cb)
    }

    override fun votePoll(s: Session, pollEventId: String, optionIds: List<String>, cb: ChatBackend.Callback<String>) {
        val o = JSONObject()
        o.put("t", "pollvote")
        o.put("target", pollEventId)
        val arr = JSONArray()
        for (id in optionIds) arr.put(id)
        o.put("answers", arr)
        val target = core.db.byMsgId(acc.id, pollEventId)
        if (target != null) {
            val ex = try { JSONObject(target.extra) } catch (_: Exception) { JSONObject() }
            val votes = ex.optJSONObject("votes") ?: JSONObject()
            votes.put(acc.userId, arr)
            ex.put("votes", votes)
            core.db.updateExtra(acc.id, pollEventId, ex.toString())
            core.dispatchMessages(acc.id, s.peerId)
        }
        sendWeaveRaw(s, o, null, cb)
    }

    override fun endPoll(s: Session, pollEventId: String, cb: ChatBackend.Callback<String>) {
        val o = JSONObject()
        o.put("t", "pollend")
        o.put("target", pollEventId)
        val target = core.db.byMsgId(acc.id, pollEventId)
        if (target != null) {
            val ex = try { JSONObject(target.extra) } catch (_: Exception) { JSONObject() }
            ex.put("closed", true)
            core.db.updateExtra(acc.id, pollEventId, ex.toString())
            core.dispatchMessages(acc.id, s.peerId)
        }
        sendWeaveRaw(s, o, null, cb)
    }

    override fun sendReaction(s: Session, targetEventId: String, key: String, cb: ChatBackend.Callback<String>) {
        val target = core.db.byMsgId(acc.id, targetEventId)
        if (target != null) {
            val ex = try { JSONObject(target.extra) } catch (_: Exception) { JSONObject() }
            val reactions = ex.optJSONObject("reactions") ?: JSONObject()
            val users = reactions.optJSONArray(key) ?: JSONArray()
            var found = false
            for (i in 0 until users.length()) if (users.optString(i) == acc.userId) found = true
            if (!found) users.put(acc.userId)
            reactions.put(key, users)
            ex.put("reactions", reactions)
            core.db.updateExtra(acc.id, targetEventId, ex.toString())
            core.dispatchMessages(acc.id, s.peerId)
        }
        val o = JSONObject()
        o.put("t", "reaction")
        o.put("target", targetEventId)
        o.put("key", key)
        sendWeaveRaw(s, o, null, cb)
    }

    override fun removeReaction(s: Session, targetEventId: String, key: String, cb: ChatBackend.Callback<String>) {
        val target = core.db.byMsgId(acc.id, targetEventId)
        if (target != null) {
            val ex = try { JSONObject(target.extra) } catch (_: Exception) { JSONObject() }
            val reactions = ex.optJSONObject("reactions") ?: JSONObject()
            val users = reactions.optJSONArray(key) ?: JSONArray()
            val next = JSONArray()
            for (i in 0 until users.length()) {
                val u = users.optString(i)
                if (u != acc.userId) next.put(u)
            }
            reactions.put(key, next)
            ex.put("reactions", reactions)
            core.db.updateExtra(acc.id, targetEventId, ex.toString())
            core.dispatchMessages(acc.id, s.peerId)
        }
        val o = JSONObject()
        o.put("t", "reaction")
        o.put("target", targetEventId)
        o.put("key", key)
        o.put("remove", true)
        sendWeaveRaw(s, o, null, cb)
    }

    override fun sendEdit(s: Session, targetEventId: String, newBody: String, cb: ChatBackend.Callback<String>) {
        val target = core.db.byMsgId(acc.id, targetEventId)
        if (target != null) {
            val ex = try { JSONObject(target.extra) } catch (_: Exception) { JSONObject() }
            ex.put("edited", true)
            core.db.updateBody(acc.id, targetEventId, newBody, ex.toString())
            core.dispatchMessages(acc.id, s.peerId)
        }
        val o = JSONObject()
        o.put("t", "edit")
        o.put("target", targetEventId)
        o.put("body", newBody)
        sendWeaveRaw(s, o, null, cb)
    }

    /** 标准 Jingle 1:1 来电/接听/候选/结束，全部映射到现有 CallCenter。 */
    private fun handleJingleEl(from: Jid?, groupchat: Boolean, el: StandardExtensionElement) {
        val action = el.getAttributeValue("action").orEmpty()
        val sid = el.getAttributeValue("sid").orEmpty()
        if (action.isEmpty() || sid.isEmpty()) return
        if (groupchat) return
        val peer = directoryOf(from) ?: return
        if (peer.equals(acc.userId, ignoreCase = true)) return
        val call = JSONObject()
        call.put("call_id", sid)
        call.put("party_id", peer + ":" + sid)
        when (action) {
            "session-initiate" -> {
                val sdp = Jingle.toSdp(el) ?: return
                call.put("offer", JSONObject().put("type", "offer").put("sdp", sdp))
                call.put("video", jingleHasVideo(el))
                call.put("ts", System.currentTimeMillis())
                jingleSids.add(sid)
                val initiator = el.getAttributeValue("initiator").orEmpty().ifEmpty { peer }
                jingleInitiators[sid] = initiator
                CallCenter.onCallEvent(acc.id, peer, CallCenter.INVITE, call, peer)
            }
            "session-accept" -> {
                val sdp = Jingle.toSdp(el) ?: return
                jingleSids.add(sid)
                call.put("answer", JSONObject().put("type", "answer").put("sdp", sdp))
                CallCenter.onCallEvent(acc.id, peer, CallCenter.ANSWER, call, peer)
            }
            "transport-info" -> {
                val cs = Jingle.candidates(el)
                if (cs.length() > 0) {
                    call.put("candidates", cs)
                    CallCenter.onCallEvent(acc.id, peer, CallCenter.CANDIDATES, call, peer)
                }
            }
            "session-terminate" -> {
                val reasonEl = el.getFirstElement("reason", Jingle.NS_JINGLE) ?: el.getFirstElement("reason")
                val tag = reasonEl?.getElements()?.firstOrNull()?.elementName.orEmpty()
                val reason = when (tag) {
                    "decline", "declined" -> "declined"
                    "busy" -> "busy"
                    "timeout" -> "timeout"
                    "cancel" -> "hangup"
                    else -> "hangup"
                }
                call.put("reason", reason)
                jingleSids.remove(sid)
                jingleInitiators.remove(sid)
                CallCenter.onCallEvent(
                    acc.id, peer,
                    if (reason == "declined") CallCenter.REJECT else CallCenter.HANGUP,
                    call, peer
                )
            }
            "session-reject" -> {
                call.put("reason", "declined")
                jingleSids.remove(sid)
                jingleInitiators.remove(sid)
                CallCenter.onCallEvent(acc.id, peer, CallCenter.REJECT, call, peer)
            }
        }
    }

    private fun jingleHasVideo(el: StandardExtensionElement): Boolean {
        val contents = el.getElements("content", Jingle.NS_JINGLE).ifEmpty { el.getElements("content") }
        for (c in contents) {
            val d = c.getFirstElement("description", Jingle.NS_RTP) ?: c.getFirstElement("description")
            if (d?.getAttributeValue("media") == "video") return true
        }
        return false
    }

    /** 织语客户端之间的通话信令，放在普通 XMPP message 的自定义扩展里；不产生聊天消息。 */
    private fun takeCallEvent(m: Message, roomOrPeer: String, outgoing: Boolean, fullFrom: String = "", nick: String = ""): Boolean {
        val el = m.getExtension("call", NS_CALL) as? StandardExtensionElement ?: return false
        if (outgoing) return true
        if (m.type == Message.Type.groupchat && nick.isNotEmpty() && nick == mucNicks[roomOrPeer]) return true
        val raw = el.text ?: return true
        val payload = try { JSONObject(raw) } catch (_: Exception) { return true }
        val type = payload.optString("t")
        if (type.isEmpty()) return true
        var sender = roomOrPeer
        if (m.type == Message.Type.groupchat) {
            sender = fullFrom
            try {
                val ff = m.from?.asEntityFullJidIfPossible()
                if (ff != null) {
                    val occ = mucs[roomOrPeer]?.getOccupant(ff)
                    if (occ?.jid != null) sender = occ.jid.toString()
                }
            } catch (_: Exception) {}
        }
        if (sender.equals(acc.userId, ignoreCase = true)) return true
        val json = payload
        val callRoom = if (m.type == Message.Type.groupchat) roomOrPeer else roomOrPeer
        CallCenter.onCallEvent(acc.id, callRoom, type, json, sender)
        return true
    }

    override fun supportsCalls(): Boolean = true

    override fun supportsRoomCreation(): Boolean = true

    override fun sendCallEvent(s: Session, type: String, content: JSONObject, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                if (s.isGroup()) joinMuc(s.peerId, false)
                val jid = JidCreate.entityBareFrom(if (s.isGroup()) s.peerId else s.address())
                val mt = if (s.isGroup()) Message.Type.groupchat else Message.Type.chat
                val m = Message(jid, mt)
                val payload = JSONObject(content.toString())
                payload.put("t", type)
                val el = StandardExtensionElement.builder("call", NS_CALL)
                    .setText(payload.toString())
                    .build()
                m.addExtension(el)
                val id = "call-" + System.currentTimeMillis() + "-" + (Math.random() * 100000).toInt()
                m.stanzaId = id
                val connection = con ?: throw IOException("未连接")
                connection.sendStanza(m)
                // 同一份 SDP 再按标准 Jingle 发一份；Conversations 等客户端只认这个。
                sendJingleSide(connection, jid, s, type, content)
                cb.onOk(id)
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    private fun sendJingleSide(
        connection: org.jivesoftware.smack.XMPPConnection,
        jid: Jid,
        s: Session,
        type: String,
        content: JSONObject
    ) {
        if (s.isGroup()) return
        val sid = content.optString("call_id")
        if (sid.isEmpty()) return
        val mine = connection.user?.toString() ?: acc.userId
        val el: StandardExtensionElement? = when (type) {
            CallCenter.INVITE -> {
                val sdp = content.optJSONObject("offer")?.optString("sdp").orEmpty()
                if (sdp.isEmpty()) null else {
                    jingleSids.add(sid)
                    jingleInitiators[sid] = mine
                    Jingle.fromSdp("session-initiate", sid, mine, sdp, content.optBoolean("video"))
                }
            }
            CallCenter.ANSWER -> {
                if (!jingleSids.contains(sid)) null else {
                    val sdp = content.optJSONObject("answer")?.optString("sdp").orEmpty()
                    if (sdp.isEmpty()) null else {
                        // session-accept 的 initiator 必须还是最初发起方；写成自己会被对端拒绝。
                        val initiator = jingleInitiators[sid].orEmpty().ifEmpty { jid.asEntityBareJidIfPossible().toString() }
                        Jingle.fromSdp("session-accept", sid, initiator, sdp, content.optBoolean("video"))
                    }
                }
            }
            CallCenter.CANDIDATES -> {
                if (!jingleSids.contains(sid)) null else {
                    Jingle.transportInfo(sid, content.optJSONArray("candidates") ?: JSONArray())
                }
            }
            CallCenter.HANGUP, CallCenter.REJECT -> {
                if (!jingleSids.contains(sid)) null else {
                    val reason = content.optString("reason", if (type == CallCenter.REJECT) "declined" else "hangup")
                    jingleSids.remove(sid)
                    jingleInitiators.remove(sid)
                    Jingle.terminate(sid, reason)
                }
            }
            else -> null
        } ?: return
        val ext = el ?: return
        try {
            // XEP-0166 要求 jingle 放在 IQ set 中；Message 只是兼容旧版本，不能作为标准通道。
            val iq = JingleIq(ext)
            iq.to = jid
            iq.stanzaId = "jingle-" + System.currentTimeMillis() + "-" + (Math.random() * 100000).toInt()
            connection.sendStanza(iq)
        } catch (_: Exception) {
        }
    }

    /** 把已构造好的 <jingle> 作为 IQ 的子元素发出去，而不是再包一层同名元素。 */
    private class JingleIq(private val ext: StandardExtensionElement) : IQ("jingle", Jingle.NS_JINGLE) {
        init {
            setType(IQ.Type.set)
        }

        override fun getIQChildElementBuilder(
            xml: IQChildElementXmlStringBuilder
        ): IQChildElementXmlStringBuilder {
            for ((k, v) in ext.attributes) xml.attribute(k, v)
            xml.rightAngleBracket()
            ext.text?.let { xml.text(it) }
            for (child in ext.elements) xml.append(child.toXML(XmlEnvironment.EMPTY))
            return xml
        }
    }

    private fun roomName(room: String): String {
        try {
            val m = MultiUserChatManager.getInstanceFor(con)
            val info = m.getRoomInfo(JidCreate.entityBareFrom(room)).name
            if (!info.isNullOrEmpty()) return info
        } catch (_: Exception) {
        }
        return localpart(room)
    }

    override fun searchPublicRooms(q: String, cb: ChatBackend.Callback<List<RoomInfo>>) {
        io.execute {
            try {
                val out = ArrayList<RoomInfo>()
                val mgr = MultiUserChatManager.getInstanceFor(con)
                val domains = mgr.mucServiceDomains
                if (domains.isEmpty()) {
                    cb.onErr("该服务器没有配置群组服务")
                    return@execute
                }
                val query = q.lowercase()
                for (d in domains) {
                    if (out.size >= 60) break
                    try {
                        val rooms = mgr.getRoomsHostedBy(d)
                        for ((jidObj, hosted) in rooms) {
                            val name = hosted.name ?: ""
                            val jid = jidObj.toString()
                            if (query.isNotEmpty() && !(name.lowercase().contains(query) ||
                                        jid.lowercase().contains(query))
                            ) continue
                            val ri = RoomInfo()
                            ri.id = jid
                            ri.name = if (name.isEmpty()) localpart(jid) else name
                            out.add(ri)
                            if (out.size >= 60) break
                        }
                    } catch (_: Exception) {
                    }
                }
                cb.onOk(out)
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun searchUsers(q: String, cb: ChatBackend.Callback<List<UserInfo>>) {
        io.execute {
            try {
                val out = ArrayList<UserInfo>()
                val usm = UserSearchManager(con)
                var services: List<DomainBareJid> = ArrayList()
                try {
                    services = usm.searchServices
                } catch (_: Exception) {
                }
                if (services.isEmpty()) {
                    // 退化为本地花名册过滤
                    for (s in core.db.sessions(acc.id)) {
                        if (!s.isGroup() && s.name.lowercase().contains(q.lowercase())) {
                            val u = UserInfo()
                            u.id = s.peerId
                            u.name = s.name
                            u.avatar = "vcard:" + s.peerId
                            u.friend = true
                            out.add(u)
                        }
                    }
                    cb.onOk(out)
                    return@execute
                }
                val svc = services[0]
                val form = usm.getSearchForm(svc)
                val fill = FillableForm(form)
                for (field in arrayOf("nick", "first", "last", "email", "search", "user")) {
                    try {
                        if (fill.getField(field) != null) fill.setAnswer(field, q)
                    } catch (_: Exception) {
                    }
                }
                val data = usm.getSearchResults(fill.dataFormToSubmit, svc)
                for (row in data.rows) {
                    val jids = row.getValues("jid")
                    if (jids.isNullOrEmpty()) continue
                    val u = UserInfo()
                    u.id = jids[0].toString()
                    val nicks = row.getValues("nick")
                    u.name = if (nicks != null && nicks.isNotEmpty()) nicks[0].toString() else localpart(u.id)
                    u.avatar = "vcard:" + u.id
                    out.add(u)
                }
                cb.onOk(out)
            } catch (e: Exception) {
                cb.onErr("服务器用户搜索不可用：" + shortMsg(e))
            }
        }
    }

    override fun addContact(userId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val jid = JidCreate.entityBareFrom(userId.trim())
                Roster.getInstanceFor(con).createItemAndRequestSubscription(jid, localpart(userId), null)
                val peer = jid.toString()
                core.ensureSession(acc.id, peer, localpart(peer), "dm")
                // 必须回 peer id：调用方拿它开聊天，不能回一句提示语
                cb.onOk(peer)
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun removeContact(userId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val roster = Roster.getInstanceFor(con)
                val e = roster.getEntry(JidCreate.entityBareFrom(userId))
                if (e != null) roster.removeEntry(e)
                cb.onOk("已删除好友")
            } catch (ex: Exception) {
                cb.onErr(shortMsg(ex))
            }
        }
    }

    override fun acceptInvite(roomId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                joinMuc(roomId, true)
                val s = core.db.session(acc.id, roomId) ?: core.ensureSession(acc.id, roomId, roomName(roomId), "group")
                s.joined = true
                core.db.upsertSession(s)
                core.refreshSessions()
                cb.onOk(roomId)
            } catch (e: Exception) {
                val m = shortMsg(e)
                // XMPP 没有 Matrix 的 knock；members-only 群只能由群主/管理员邀请。
                cb.onErr(
                    if (m.contains("registration-required", true) || m.contains("forbidden", true) ||
                        m.contains("members only", true) || m.contains("not allowed", true)
                    ) "这个群只允许成员加入，需要群主或管理员邀请，不能直接申请"
                    else m
                )
            }
        }
    }

    override fun leaveRoom(peerId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val muc = mucs.remove(peerId)
                if (muc != null && muc.isJoined) muc.leave()
                core.db.deleteSession(acc.id, peerId)
                core.refreshSessions()
                cb.onOk(peerId)
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun updateProfile(displayName: String, avatar: File?, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val vm = VCardManager.getInstanceFor(vcardConnection())
                val vc = vm.loadVCard()
                if (displayName.isNotEmpty()) vc.nickName = displayName
                if (avatar != null && avatar.exists()) {
                    val bytes = ByteArray(avatar.length().toInt())
                    FileInputStream(avatar).use { input ->
                        var off = 0
                        while (off < bytes.size) {
                            val n = input.read(bytes, off, bytes.size - off)
                            if (n < 0) break
                            off += n
                        }
                    }
                    val mime = when (avatar.extension.lowercase()) {
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        "gif" -> "image/gif"
                        else -> "image/jpeg"
                    }
                    vc.setAvatar(bytes, mime)
                }
                vm.saveVCard(vc)
                if (displayName.isNotEmpty()) acc.displayName = displayName
                if (avatar != null) {
                    acc.avatarUrl = "vcard:" + acc.userId
                    com.luogen.weavechat.util.ImageCache.get(app).invalidate(acc.avatarUrl)
                }
                core.accounts.save(acc)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    /**
     * vCard 只能在已认证连接上读写。断线/重连的瞬间 con 可能为空，
     * Smack 的 VCardManager.getInstanceFor(null) 会抛 “XMPPConnection must not be null”。
     * 这里短暂等一下重连，等不到就返回可读的中文原因，不能把英文空指针丢给用户。
     */
    private fun vcardConnection(): AbstractXMPPConnection {
        for (i in 0 until 24) {
            val c = con
            if (c != null && c.isConnected && c.isAuthenticated) return c
            try {
                Thread.sleep(250)
            } catch (_: InterruptedException) {
                break
            }
        }
        val c = con
        if (c == null || !c.isConnected) throw IOException("当前没有连上服务器，请等连接恢复后再试")
        if (!c.isAuthenticated) throw IOException("账号还没有完成登录，请稍后再试")
        return c
    }

    /** 读取完整 XMPP vCard；传 jid 读别人，不传读自己。 */
    fun loadVCard(jid: String? = null): VCardInfo {
        val c = vcardConnection()
        val vc = if (jid.isNullOrBlank()) {
            VCardManager.getInstanceFor(c).loadVCard()
        } else {
            VCardManager.getInstanceFor(c).loadVCard(JidCreate.entityBareFrom(jid))
        }
        val v = VCardInfo()
        v.jid = jid ?: acc.userId
        v.nickname = vc.nickName.orEmpty()
        v.fullName = vc.getField("FN").orEmpty()
        v.firstName = vc.firstName.orEmpty()
        v.lastName = vc.lastName.orEmpty()
        v.middleName = vc.middleName.orEmpty()
        v.organization = vc.organization.orEmpty()
        v.organizationUnit = vc.organizationUnit.orEmpty()
        v.title = vc.getField("TITLE").orEmpty()
        v.role = vc.getField("ROLE").orEmpty()
        v.email = vc.emailHome.orEmpty()
        v.phone = vc.getPhoneHome("VOICE").orEmpty()
        v.url = vc.getField("URL").orEmpty()
        v.birthday = vc.getField("BDAY").orEmpty()
        v.note = vc.getField("NOTE").orEmpty()
        v.description = vc.getField("DESC").orEmpty()
        v.street = vc.getAddressFieldHome("STREET").orEmpty()
        v.locality = vc.getAddressFieldHome("LOCALITY").orEmpty()
        v.region = vc.getAddressFieldHome("REGION").orEmpty()
        v.pcode = vc.getAddressFieldHome("PCODE").orEmpty()
        v.country = vc.getAddressFieldHome("CTRY").orEmpty()
        return v
    }

    /** 保存完整 vCard；头像传 null 时保持原头像不变。 */
    fun saveVCard(info: VCardInfo, avatar: File?, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val vm = VCardManager.getInstanceFor(vcardConnection())
                val vc = vm.loadVCard()
                var fn = info.fullName.trim()
                if (fn.isEmpty()) {
                    fn = listOf(info.firstName, info.middleName, info.lastName)
                        .filter { it.isNotBlank() }.joinToString(" ").trim()
                }
                if (fn.isEmpty()) fn = info.nickname.trim().ifEmpty { acc.displayName }
                var nick = info.nickname.trim()
                if (nick.isEmpty()) nick = fn
                vc.nickName = nick
                vc.setField("FN", fn)
                vc.firstName = info.firstName
                vc.lastName = info.lastName
                vc.middleName = info.middleName
                vc.organization = info.organization
                vc.organizationUnit = info.organizationUnit
                vc.setField("TITLE", info.title)
                vc.setField("ROLE", info.role)
                vc.emailHome = info.email
                vc.setPhoneHome("VOICE", info.phone)
                vc.setField("URL", info.url)
                vc.setField("BDAY", info.birthday)
                vc.setField("NOTE", info.note)
                vc.setField("DESC", info.description)
                vc.setAddressFieldHome("STREET", info.street)
                vc.setAddressFieldHome("LOCALITY", info.locality)
                vc.setAddressFieldHome("REGION", info.region)
                vc.setAddressFieldHome("PCODE", info.pcode)
                vc.setAddressFieldHome("CTRY", info.country)
                if (avatar != null && avatar.exists()) {
                    val bytes = ByteArray(avatar.length().toInt())
                    FileInputStream(avatar).use { input ->
                        var off = 0
                        while (off < bytes.size) {
                            val n = input.read(bytes, off, bytes.size - off)
                            if (n < 0) break
                            off += n
                        }
                    }
                    val mime = when (avatar.extension.lowercase()) {
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        "gif" -> "image/gif"
                        else -> "image/jpeg"
                    }
                    vc.setAvatar(bytes, mime)
                }
                vm.saveVCard(vc)
                if (nick.isNotEmpty()) acc.displayName = nick
                if (avatar != null) {
                    acc.avatarUrl = "vcard:" + acc.userId
                    com.luogen.weavechat.util.ImageCache.get(app).invalidate(acc.avatarUrl)
                }
                core.accounts.save(acc)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun setRoomNickname(roomId: String, nickname: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val muc = mucs[roomId] ?: throw IllegalStateException("还没有加入这个群")
                val nn = nickname.trim()
                if (nn.isEmpty()) throw IllegalArgumentException("昵称不能为空")
                muc.changeNickname(Resourcepart.from(nn))
                // 改完必须同步本机记录的“我在这个群的昵称”，否则自己后面的群消息会被当成别人。
                mucNicks[roomId] = nn
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun clearAvatar(cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val vm = VCardManager.getInstanceFor(vcardConnection())
                val vc = vm.loadVCard()
                vc.removeAvatar()
                vm.saveVCard(vc)
                acc.avatarUrl = ""
                core.accounts.save(acc)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun members(peerId: String, cb: ChatBackend.Callback<List<UserInfo>>) {
        io.execute {
            try {
                val out = ArrayList<UserInfo>()
                val muc = mucs[peerId]
                if (muc != null && muc.isJoined) {
                    for (full in muc.occupants) {
                        val o = muc.getOccupant(full)
                        val u = UserInfo()
                        u.id = if (o == null || o.jid == null) full.toString() else o.jid.toString()
                        val nick = if (o == null || o.nick == null) full.getResourceOrEmpty().toString() else o.nick.toString()
                        u.name = nick
                        u.avatar = "vcard:" + u.id
                        if (o != null) {
                            val af = o.affiliation
                            val role = o.role
                            u.admin = af == MUCAffiliation.owner ||
                                af == MUCAffiliation.admin ||
                                role == MUCRole.moderator
                            u.creator = af == MUCAffiliation.owner
                        }
                        out.add(u)
                    }
                } else {
                    val u = UserInfo()
                    u.id = acc.userId
                    u.name = acc.shortName()
                    out.add(u)
                    val p = UserInfo()
                    p.id = peerId
                    p.name = displayFor(peerId)
                    p.avatar = "vcard:$peerId"
                    out.add(p)
                }
                cb.onOk(out)
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }
    }

    override fun deleteMessage(s: Session, m: Msg) {
        core.db.deleteMessage(acc.id, m.id)
        core.dispatchMessages(acc.id, s.peerId)
        core.toast("XMPP 不支持服务器撤回，已从本机删除")
    }

    override fun openMedia(url: String): InputStream {
        if (url.isEmpty()) throw IOException("空地址")
        if (url.startsWith("vcard:")) {
            val jid = url.substring(6)
            val vc = VCardManager.getInstanceFor(con).loadVCard(JidCreate.entityBareFrom(jid))
            val av = vc?.avatar
            if (av == null || av.isEmpty()) throw IOException("无头像")
            return ByteArrayInputStream(av)
        }
        val req = Request.Builder().url(url).build()
        val resp = http.newCall(req).execute()
        if (!resp.isSuccessful) {
            resp.close()
            throw IOException("下载失败 " + resp.code)
        }
        val b = resp.body ?: throw IOException("空响应")
        return b.byteStream()
    }

    /**
     * XMPP 私聊头像用对方的 vCard 头像（vcard:JID 由 ImageCache 通过 openMedia 读取）。
     * 不覆盖群聊：MUC 没有统一头像字段，乱塞会把群头像变成错误图片。
     */
    override fun enrichSession(s: Session, cb: ChatBackend.Callback<Session>) {
        if (s.avatar.isNotEmpty() || s.isGroup()) {
            cb.onOk(s)
            return
        }
        val jid = s.address().ifEmpty { s.peerId }
        if (jid.isNotEmpty()) {
            s.avatar = "vcard:$jid"
            core.db.upsertSession(s)
            cb.onOk(s)
        } else {
            cb.onErr("没有可用的 JID")
        }
    }

    /** 「我 → 加密诊断」里显示 XMPP 的真实 OMEMO 状态，而不是只写“支持”。 */
    fun omemoDiagnostics(): String {
        val om = omemo
        return "协议：XMPP OMEMO (eu.siacs.conversations.axolotl)\n" +
            "状态：" + (if (omemoReady) "已就绪" else "未就绪") + "\n" +
            (if (omemoInfo.isNotEmpty()) omemoInfo + "\n" else "") +
            (if (omemoLastError.isNotEmpty()) "最近错误：" + omemoLastError + "\n" else "") +
            "说明：设备 ID 必须稳定；对方只有在你的服务器设备列表里看到它，才会发加密消息。"
    }

    /** 手动重建：删掉本设备在服务器上的旧 bundle/设备列表，再重新发布。 */
    fun rebuildOmemo(): Boolean {
        val om = omemo ?: return false
        val c = con ?: return false
        if (!c.isConnected) return false
        Thread({
            try {
                om.purgeDeviceList()
                startOmemoManager(c, omemoDeviceId(), 1)
            } catch (e: Exception) {
                omemoLastError = shortMsg(e)
                core.toast("重建 OMEMO 失败：" + shortMsg(e))
            }
        }, "omemo-rebuild").start()
        return true
    }

    /**
     * XMPP 的设备管理：列出本账号在服务器 PEP 里的 OMEMO 设备。
     * 每行格式：[设备 ID, 指纹, 是否本机, 本机备注]。
     * 注意：OMEMO 没有“给单个设备改名”的服务器字段；备注只存在本机。
     */
    fun omemoDevices(cb: ChatBackend.Callback<List<Array<String>>>) {
        Thread({
            try {
                val om = omemo ?: run { cb.onErr("OMEMO 还没初始化好，请先连接账号"); return@Thread }
                if (!omemoReady) {
                    cb.onErr("OMEMO 尚未就绪" + (if (omemoLastError.isNotEmpty()) "：" + omemoLastError else ""))
                    return@Thread
                }
                val own = om.ownDevice
                val rows = ArrayList<Array<String>>()
                val devices = om.getDevicesOf(own.jid)
                for (d in devices) {
                    val fp = try { om.getFingerprint(d)?.toString().orEmpty() } catch (_: Exception) { "" }
                    rows.add(arrayOf(
                        d.deviceId.toString(),
                        fp,
                        if (d.deviceId == own.deviceId) "1" else "0",
                        omemoLabel(d.deviceId)
                    ))
                }
                rows.sortWith(compareByDescending<Array<String>> { it[2] == "1" }.thenBy { it[0].toIntOrNull() ?: 0 })
                cb.onOk(rows)
            } catch (e: Exception) {
                cb.onErr(shortMsg(e))
            }
        }, "omemo-devices").start()
    }

    fun setOmemoLabel(deviceId: Int, label: String) {
        app.getSharedPreferences("weavechat-omemo", android.content.Context.MODE_PRIVATE)
            .edit().putString("label:" + acc.id + ":" + deviceId, label).apply()
    }

    private fun omemoLabel(deviceId: Int): String =
        app.getSharedPreferences("weavechat-omemo", android.content.Context.MODE_PRIVATE)
            .getString("label:" + acc.id + ":" + deviceId, "").orEmpty()

    /**
     * 清空服务器上的 OMEMO 设备列表并只重新发布本机。OMEMO 标准没有“删除单台其他设备”的
     * 接口；这是唯一真实的清理方式，会让其他设备的旧 bundle 失效，所以必须在界面上明确警告。
     */
    fun purgeOtherOmemoDevices(): Boolean {
        val om = omemo ?: return false
        val c = con ?: return false
        if (!c.isConnected) return false
        Thread({
            try {
                om.purgeDeviceList()
                startOmemoManager(c, omemoDeviceId(), 1)
            } catch (e: Exception) {
                omemoLastError = shortMsg(e)
                core.toast("清理设备列表失败：" + shortMsg(e))
            }
        }, "omemo-purge").start()
        return true
    }

    override fun capabilityNote(): String =
        "XMPP：单聊/群聊、图片、输入状态、送达回执、MAM 历史、花名册、用户搜索、HTTP 上传。" +
            "服务端需支持 TLS；已读回执与语音视频通话需服务端额外支持。"

    // ---------------------------------------------------------------- 工具

    private fun chatFor(peer: String): Chat {
        val c = chats[peer]
        if (c != null) return c
        val cm = ChatManager.getInstanceFor(con)
        val created = cm.createChat(JidCreate.entityBareFrom(peer))
        created.addMessageListener { _, message -> onChatMessage(created, message) }
        chats[peer] = created
        return created
    }

    private fun onChatMessage(chat: Chat, message: Message) {
        val from = if (message.from == null) chat.participant.toString()
        else message.from.asEntityBareJidIfPossible().toString()
        // 通话邀请、投票、实时位置、编辑等织语事件没有正文，只带自定义扩展。
        // 以前这里遇到 body == null 就直接 return，导致 XMPP 单聊的来电永远收不到，
        // 对方挂断后才因为别的路径刷新出“已挂断”。所有消息都必须先交给统一处理。
        handleAnyMessage(message, from)
    }

    private fun directoryOf(jid: Jid?): String? {
        if (jid == null) return null
        return jid.asEntityBareJidIfPossible().toString()
    }

    companion object {
        private const val NS_CHATSTATES = "http://jabber.org/protocol/chatstates"
        private const val NS_CALL = "urn:weavechat:call"
        private const val NS_MUC_USER = "http://jabber.org/protocol/muc#user"
        /** 刚进房服务器会回推全部成员，这段时间只建名册不刷通知。 */
        private const val INITIAL_MUC_GRACE_MS = 12_000L
        private const val NS_WEAVE = "urn:weavechat:msg"
        private const val NS_OOB = "jabber:x:oob"

        private fun isMediaUrl(s: String?): Boolean {
            if (s == null) return false
            val t = s.trim().lowercase()
            if (!t.startsWith("http")) return false
            return isImage(t) || t.endsWith(".mp4") || t.endsWith(".webm") || t.endsWith(".mov") ||
                t.endsWith(".mkv") || t.endsWith(".3gp") || t.endsWith(".m4a") || t.endsWith(".mp3") ||
                t.endsWith(".ogg") || t.endsWith(".opus") || t.endsWith(".wav") || t.endsWith(".amr")
        }

        private fun mediaKind(s: String?): String {
            if (s == null) return "file"
            var t = s.trim().lowercase()
            val q = t.indexOf('?')
            if (q > 0) t = t.substring(0, q)
            if (isImage(t)) return "image"
            if (t.endsWith(".mp4") || t.endsWith(".webm") || t.endsWith(".mov") ||
                t.endsWith(".mkv") || t.endsWith(".3gp")) return "video"
            if (t.endsWith(".m4a") || t.endsWith(".mp3") || t.endsWith(".ogg") ||
                t.endsWith(".opus") || t.endsWith(".wav") || t.endsWith(".amr")) return "audio"
            return "file"
        }

        private fun isImage(s: String?): Boolean {
            if (s == null) return false
            var t = s.trim().lowercase()
            val q = t.indexOf('?')
            if (q > 0) t = t.substring(0, q)
            return t.startsWith("http") && (t.endsWith(".jpg") || t.endsWith(".jpeg") || t.endsWith(".png") ||
                t.endsWith(".gif") || t.endsWith(".webp") || t.endsWith(".bmp") || t.endsWith(".heic"))
        }

        private fun mentionIdsOf(local: Msg): List<String> {
            return try {
                val o = JSONObject(local.extra)
                val arr = o.optJSONArray("mentions") ?: return emptyList()
                val out = ArrayList<String>()
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i)
                    if (id.isNotEmpty()) out.add(id)
                }
                out
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun localpart(jid: String?): String {
            if (jid == null) return ""
            val at = jid.indexOf('@')
            var s = if (at > 0) jid.substring(0, at) else jid
            val slash = s.indexOf('/')
            return if (slash > 0) s.substring(0, slash) else s
        }

        private fun shortMsg(e: Exception): String {
            var m = e.message
            if (m == null) m = e.javaClass.simpleName
            return if (m.length > 140) m.substring(0, 140) else m
        }

        // ---------------------------------------------------------------- 静态：登录/注册

        /**
         * 统一连接参数。Smack 4.4.8 默认把系统 Locale 塞进 xml:lang，中文 ROM 会变成
         * zh_CN_#Hans 这种非法标签，Prosody 直接回 invalid-xml。这里固定 en-US。
         */
        @JvmStatic
        @Throws(Exception::class)
        fun builder(
            domain: String,
            username: String,
            password: String,
            resource: String
        ): XMPPTCPConnectionConfiguration.Builder {
            val ssl = javax.net.ssl.SSLContext.getInstance("TLS")
            val tmf = javax.net.ssl.TrustManagerFactory.getInstance(
                javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()
            )
            // null keystore = 只用 Android 系统 CA，不信任任意自签名证书。
            tmf.init(null as java.security.KeyStore?)
            ssl.init(null, tmf.trustManagers, null)
            return XMPPTCPConnectionConfiguration.builder()
                .setXmppDomain(domain)
                .setUsernameAndPassword(username, password)
                .setResource(resource)
                .setSecurityMode(ConnectionConfiguration.SecurityMode.required)
                .setCustomSSLContext(ssl)
                .setLanguage(Locale.US)
                .setConnectTimeout(20000)
        }

        @JvmStatic
        @Throws(Exception::class)
        fun login(server: String, user: String, password: String): Account {
            val host = server.trim()
            var username = user.trim()
            var domain = host
            var port = -1
            if (host.contains(":")) {
                val p = host.split(":")
                domain = p[0]
                try {
                    port = p[1].toInt()
                } catch (_: Exception) {
                }
            }
            if (username.contains("@")) {
                domain = username.substring(username.indexOf('@') + 1)
                username = username.substring(0, username.indexOf('@'))
            }
            val b = builder(domain, username, password, "weavechat-login")
            if (port > 0) {
                b.setHostAddressByNameOrIp(host.split(":")[0])
                b.setPort(port)
            }
            val c = XMPPTCPConnection(b.build())
            c.replyTimeout = 20000
            c.connect()
            c.login()
            val a = Account()
            a.protocol = Account.P_XMPP
            a.server = host
            a.username = username
            a.userId = c.user.asEntityBareJidString()
            a.password = password
            a.displayName = username
            a.id = "xm_" + System.currentTimeMillis()
            try {
                val vc = VCardManager.getInstanceFor(c).loadVCard()
                if (vc != null) {
                    val nick = vc.nickName
                    if (!nick.isNullOrEmpty()) a.displayName = nick
                }
            } catch (_: Exception) {
            }
            c.disconnect()
            return a
        }

        /** 客户端内注册（XEP-0077）。服务器关掉这个能力时会抛异常，交给界面引导去网页。 */
        @JvmStatic
        @Throws(Exception::class)
        fun register(server: String, user: String, password: String): Account {
            val host = server.trim()
            var username = user.trim()
            var domain = host
            var port = -1
            if (host.contains(":")) {
                val p = host.split(":")
                domain = p[0]
                try {
                    port = p[1].toInt()
                } catch (_: Exception) {
                }
            }
            if (username.contains("@")) {
                domain = username.substring(username.indexOf('@') + 1)
                username = username.substring(0, username.indexOf('@'))
            }
            val b = builder(domain, username, password, "weavechat-register")
            if (port > 0) {
                b.setHostAddressByNameOrIp(host.split(":")[0])
                b.setPort(port)
            }
            val c = XMPPTCPConnection(b.build())
            c.replyTimeout = 20000
            c.connect()
            try {
                val am = AccountManager.getInstance(c)
                try {
                    am.sensitiveOperationOverInsecureConnection(true)
                } catch (_: Exception) {
                }
                if (!am.supportsAccountCreation()) {
                    throw IOException("服务器不允许客户端注册（service-unavailable）")
                }
                am.createAccount(Localpart.from(username), password)
            } finally {
                try {
                    c.disconnect()
                } catch (_: Exception) {
                }
            }
            return login(server, user, password)
        }

        /** 常见 XMPP 服务器的网页注册入口。 */
        @JvmStatic
        fun webRegisterUrl(server: String): String {
            var host = server.trim()
            val c = host.indexOf(':')
            if (c > 0) host = host.substring(0, c)
            if (host.contains("@")) host = host.substring(host.indexOf('@') + 1)
            // 这些域名有官方网页注册
            if (host.endsWith("jabber.org")) return "https://register.jabber.org/"
            if (host.contains("xmpp.jp")) return "https://www.xmpp.jp/register"
            return "https://$host/register"
        }
    }
}
