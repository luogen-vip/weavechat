package com.luogen.weavechat.proto

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.call.CallCenter
import com.luogen.weavechat.core.Msg
import com.luogen.weavechat.core.RoomInfo
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.core.UserInfo
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Matrix 客户端：直接走 Client-Server API（/_matrix/client/v3）。
 * 长轮询 /sync 保持在线；支持文字、图片、已读回执、输入状态、在线状态、公开房间与用户搜索。
 */
class MatrixBackend(
    private val app: Context,
    private val core: Core,
    private val acc: Account
) : ChatBackend {

    private val io: ExecutorService = Executors.newFixedThreadPool(2)

    @Volatile
    private var crypto: MatrixCrypto? = null
    @Volatile
    private var cryptoError: String = ""
    /** 同一个进程只自动重建一次加密库，避免坏数据每次都把库删掉重来。 */
    @Volatile
    private var cryptoResetTried: Boolean = false
    /** 本机身份密钥与服务器上这台设备的密钥不一致时的说明；为空表示一致或尚未核对。 */
    @Volatile
    private var cryptoIdentityMismatch: String = ""
    /** 成功同步次数，用来决定什么时候向服务器核对身份。 */
    private var identityTicks: Int = 0

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val syncHttp = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(75, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val mediaHttp = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()
    /** 加入/申请房间不能等 45 秒：点按钮后必须尽快给结果。 */
    private val quickHttp = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    @Volatile
    private var running = false
    private var ownProfileTried = false
    private var syncThread: Thread? = null
    @Volatile
    private var syncGeneration = 0
    private var since: String = ""
    private var syncFailKey: String = ""
    private var syncFailCount = 0
    private var nextBatchSaved: String = ""

    /** 最近一次取到的成员名单原文：加密和界面共用，60 秒内不重复下载。 */
    private val joinedCache = HashMap<String, Pair<Long, JSONObject>>()
    private val joinedLock = Any()

    private val encryptedRooms: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /** roomId -> (userId -> [displayName, avatarUrl]) */
    private val members = ConcurrentHashMap<String, MutableMap<String, Array<String>>>()
    /** MSC3489 实时位置：房间 -> 用户 -> beacon_info 内容；以及对应的状态事件 ID。 */
    private val beaconInfos = ConcurrentHashMap<String, MutableMap<String, JSONObject>>()
    private val beaconInfoIds = ConcurrentHashMap<String, MutableMap<String, String>>()
    private val roomNames = ConcurrentHashMap<String, String>()
    /** roomId -> 往前翻页的 end token；拿到空 token 表示到底了 */
    private val historyEnd = ConcurrentHashMap<String, String>()
    private val historyDone = Collections.synchronizedSet(HashSet<String>())
    private val historyLoading = Collections.synchronizedSet(HashSet<String>())
    private val gapLoading = Collections.synchronizedSet(HashSet<String>())
    private val roomAvatars = ConcurrentHashMap<String, String>()
    /** 是否真的收到过 m.room.avatar。没收到时不能把已有头像当成“被删了”。 */
    private val roomAvatarKnown = ConcurrentHashMap<String, Boolean>()
    /** 只有真的收到“移除群头像”事件才允许清空已保存头像，避免增量同步缺成员表时把头像抹掉。 */
    private val roomAvatarRemoved = ConcurrentHashMap<String, Boolean>()
    private val roomTopics = ConcurrentHashMap<String, String>()
    private val roomJoinRules = ConcurrentHashMap<String, String>()
    private val roomHistory = ConcurrentHashMap<String, String>()
    private val roomAliases = ConcurrentHashMap<String, String>()
    private val roomGuestAccess = ConcurrentHashMap<String, String>()
    private val myPowers = ConcurrentHashMap<String, Int>()
    private val roomPowerUsers = ConcurrentHashMap<String, MutableMap<String, Int>>()
    private val roomCreators = ConcurrentHashMap<String, String>()
    // 真正由创建者标记为私聊的房间。仅凭“2 个成员”判断私聊会把两人群、
    // 未命名房间都误判成 dm，进而隐藏“看看成员”和群设置。
    private val directRooms = java.util.Collections.synchronizedSet(HashSet<String>())
    private val createDirectRooms = ConcurrentHashMap<String, Boolean>()
    @Volatile private var directLoaded = false
    @Volatile private var statusPushedAt = 0L
    @Volatile private var statusPushedOnce = false
    private val eventTs: MutableMap<String, Long> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Long>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 600
        }
    )

    init {
        since = if (acc.extra.startsWith("since:")) acc.extra.substring(6) else ""
    }

    fun baseUrl(): String {
        var s = acc.server?.trim() ?: ""
        if (s.isEmpty()) s = hostOf(acc.userId)
        if (!s.startsWith("http")) {
            s = "https://" + s
        }
        while (s.endsWith("/")) s = s.substring(0, s.length - 1)
        return s
    }

    // ---------------------------------------------------------------- 连接

    override fun connect() {
        if (running) return
        running = true
        statusPushedOnce = false
        val gen = ++syncGeneration
        core.setState(acc.id, Core.ST_CONNECTING, "正在连接 Matrix…")
        syncThread = Thread({ syncLoop(gen) }, "matrix-sync-" + acc.host())
        syncThread?.start()
    }

    override fun disconnect() {
        running = false
        syncGeneration++
        syncThread?.interrupt()
        core.setState(acc.id, Core.ST_OFFLINE, "已断开")
    }

    override fun logout() {
        running = false
        syncGeneration++
        syncThread?.interrupt()
        io.execute {
            try {
                call("POST", arrayOf("logout"), JSONObject(), true)
            } catch (_: Exception) {
            }
        }
        io.shutdown()
        core.setState(acc.id, Core.ST_OFFLINE, "已退出登录")
    }

    override fun isConnected(): Boolean = running && core.stateOf(acc.id) == Core.ST_ONLINE

    private fun syncLoop(gen: Int) {
        var backoff = 1
        var failures = 0
        var cryptoFailCount = 0
        while (running && gen == syncGeneration) {
            try {
                // 加密初始化失败不能把普通消息同步一起拖死：先照常 sync，
                // 把错误显示在界面上，用户至少还能收发未加密房间。
                try {
                    ensureCrypto()
                } catch (ce: Exception) {
                    cryptoError = ce.message ?: ce.toString()
                }
                // 订阅 presence：首页绿点和聊天页顶部状态要能跟着对方上线/下线立即变化。
                // 之前整段关掉是为了避免全表扫描；现在改成按 members 建一次索引再匹配，代价可控。
                val filter = "{\"room\":{\"timeline\":{\"limit\":30},\"state\":{\"lazy_load_members\":true}," +
                    "\"ephemeral\":{\"limit\":50}},\"presence\":{}}"
                val ub = (baseUrl() + "/_matrix/client/v3/sync").toHttpUrlOrNull()!!.newBuilder()
                    .addQueryParameter("timeout", "30000")
                    .addQueryParameter("set_presence", if (core.chatPrefs.statusVisibility(acc.id) == "none") "offline" else "online")
                    .addQueryParameter("filter", filter)
                if (since.isNotEmpty()) ub.addQueryParameter("since", since)
                val req = Request.Builder().url(ub.build()).get()
                    .header("Authorization", "Bearer " + token()).build()
                val resp = syncHttp.newCall(req).execute()
                val body = resp.body?.string() ?: ""
                if (resp.code == 401) {
                    running = false
                    core.setState(acc.id, Core.ST_ERROR, "登录已失效，请重新登录")
                    break
                }
                if (!resp.isSuccessful) throw IOException("sync http " + resp.code)
                if (gen != syncGeneration) break
                core.setState(acc.id, Core.ST_ONLINE, "已连接")
                backoff = 1
                failures = 0
                // 保存的自定义状态要在每次重连后重新广播；sync 的 set_presence 只带在线/离线，不带 status_msg。
                if (!statusPushedOnce) {
                    statusPushedOnce = true
                    try { pushStatus() } catch (_: Exception) {}
                }
                if (!ownProfileTried) {
                    ownProfileTried = true
                    try {
                        val p = raw("GET", "/_matrix/client/v3/profile/" + enc(acc.userId), null)
                        val av = p.optString("avatar_url")
                        val dn = p.optString("displayname")
                        var changed = false
                        if (av.isNotEmpty() && av != acc.avatarUrl) { acc.avatarUrl = av; changed = true }
                        if (dn.isNotEmpty() && dn != acc.displayName) { acc.displayName = dn; changed = true }
                        if (changed) {
                            core.accounts.save(acc)
                            core.refreshSessions()
                        }
                    } catch (_: Exception) {
                    }
                }
                val json = JSONObject(body)
                // 验证请求先于加密库处理弹出来：Rust 的 receiveSync 可能还在补密钥，
                // 不能让它把“有人正在验证这台设备”压后几分钟。
                try { notifyRawVerification(json) } catch (_: Exception) {}
                var cryptoFailed = false
                try {
                    ensureCrypto()
                    crypto?.receiveSync(json)
                    // 成功一次就清掉旧错误；否则提示条会永远停在历史上的一次失败。
                    cryptoError = ""
                } catch (ce: Exception) {
                    val text = ce.message ?: ce.toString()
                    // 不在后台自动删库重建。Matrix 的同一设备 ID 只能对应一套身份密钥，
                    // 自动重建会生成新身份，服务器仍记着旧密钥，旧房间密钥全部失效；
                    // 用户看到的就是“越重建越解不开”。这里把原库和错误都保留下来，
                    // 由诊断页判断是网络/JSON 形态问题，还是必须退出账号重新登录。
                    cryptoError = text
                    cryptoFailed = true
                    // 加密库处理这一步失败时，验证事件仍已经到达 to_device。不能因为
                    // 解密/密钥查询报错就把设备验证一起吞掉，至少要先弹出来让用户看到。
                    notifyRawVerification(json)
                }
                if (cryptoFailed) {
                    cryptoFailCount++
                    if (cryptoFailCount <= 3) {
                        core.toast("加密事件处理失败，正在重试…")
                        try {
                            Thread.sleep(700)
                        } catch (_: InterruptedException) {
                            break
                        }
                        // 不推进 since，也不处理这一批普通消息：to_device 里的房间密钥
                        // 一旦被跳过就永远不会重发，之后所有新消息都会变成“无法解密”。
                        continue
                    }
                    // 连续失败 3 次仍然不行，才跳过这一批，至少别让账号永远卡住。
                    core.toast("加密事件连续处理失败，已跳过这一批；请到“加密诊断”查看")
                    cryptoFailCount = 0
                } else {
                    cryptoFailCount = 0
                }
                val nb = json.optString("next_batch", "")
                val initialSync = since.isEmpty()
                // 处理这批消息期间用户可能已经退出登录；退出后不能再把账号写回账号列表
                if (!running || gen != syncGeneration) break
                try {
                    handleSync(json, initialSync)
                    // 重新连上以后旧的 end token 可能已经失效；清掉“已到底/页码”
                    // 标记，否则群历史翻页会以为没数据，永远不再请求。
                    if (syncFailCount > 0) {
                        historyDone.clear()
                        historyEnd.clear()
                    }
                    syncFailKey = ""
                    syncFailCount = 0
                    identityTicks++
                    if (identityTicks == 2 || identityTicks == 10 || identityTicks == 60) checkCryptoIdentity()
                } catch (he: Exception) {
                    // 处理失败绝不能推进 since：否则这批消息永远补不回来。
                    // 同一条坏数据重试多少次都一样；连续 5 次仍失败就跳过这一批，
                    // 否则整个账号会永远卡在这里，后面的消息全收不到。
                    if (syncFailKey == since) syncFailCount++ else { syncFailKey = since; syncFailCount = 1 }
                    if (syncFailCount >= 5) {
                        core.toast("有一批消息无法处理，已跳过：" + msg(he))
                        syncFailKey = ""
                        syncFailCount = 0
                        val skip = json.optString("next_batch", "")
                        if (skip.isNotEmpty() && skip != since) {
                            since = skip
                            saveSince(skip)
                        }
                    } else {
                        core.toast("同步中有数据没处理成功，正在重试：" + msg(he))
                    }
                    if (!running) break
                    try {
                        Thread.sleep(600)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }
                if (nb.isNotEmpty() && nb != since) {
                    since = nb
                    saveSince(nb)
                }
            } catch (e: Exception) {
                if (!running) break
                failures++
                // 长轮询被服务器/网络掐断很常见，前两次保持“在线”静默重试，
                // 连续三次失败才显示“重连中”，避免状态在在线/连接中之间跳。
                if (failures >= 3) {
                    core.setState(acc.id, Core.ST_CONNECTING, "网络波动，重连中…")
                }
                try {
                    Thread.sleep(if (failures >= 3) minOf(30000, 1000L * backoff) else 600L)
                } catch (_: InterruptedException) {
                    break
                }
                backoff = minOf(backoff * 2, 30)
            }
        }
    }

    /** OAuth 令牌默认只有几分钟，快过期时先续一次再发请求 */
    private fun token(): String {
        val before = acc.token
        val now = OAuth.token(acc)
        if (now != null && now != before) {
            try {
                core.accounts.save(acc)
            } catch (_: Exception) {
            }
        }
        return now ?: ""
    }

    private fun saveSince(token: String) {
        if (token == nextBatchSaved) return
        nextBatchSaved = token
        acc.extra = "since:" + token
        core.accounts.save(acc)
    }

    private val rawVerifyNotified = java.util.Collections.synchronizedSet(HashSet<String>())
    private val rawRecent = HashMap<String, Long>()

    /**
     * 加密库报错时的兜底：直接看这批 sync 的 to_device 里有没有验证请求。
     * 只负责通知，不伪造 SAS 状态；真正接受/确认仍然必须等加密库可用。
     */
    private fun notifyRawVerification(sync: JSONObject) {
        val td = sync.optJSONObject("to_device") ?: return
        val raw = td.opt("events") ?: return
        val events = ArrayList<JSONObject>()
        if (raw is org.json.JSONArray) {
            for (i in 0 until raw.length()) raw.optJSONObject(i)?.let { events.add(it) }
        } else if (raw is JSONObject) {
            val it = raw.keys()
            while (it.hasNext()) {
                val k = it.next()
                raw.optJSONObject(k)?.let { events.add(it) }
            }
        }
        for (ev in events) {
            val type = ev.optString("type")
            if (type != "m.key.verification.request" &&
                type != "org.matrix.msc3882.verification.request"
            ) continue
            val sender = ev.optString("sender")
            val c = ev.optJSONObject("content") ?: continue
            val from = c.optString("from_device")
            val txn = c.optString("transaction_id")
            val key = sender + "|" + from + "|" + txn
            if (!rawVerifyNotified.add(key)) continue
            val now = System.currentTimeMillis()
            rawRecent[sender + "|" + from] = now
            core.notifyVerification(acc.id, "raw:" + txn, sender, from)
        }
    }

    private fun handleSync(json: JSONObject, initialSync: Boolean) {
        val rooms = json.optJSONObject("rooms")
        val presence = json.optJSONArray("presence")
        if (presence != null && presence.length() > 0) {
            // 状态只对共同会话里的人可见；先按对方 userId 建一次 peer 索引，再逐条 presence 匹配。
            // 不能每条 presence 都把全部会话扫一遍，房间多时会把主线程/数据库拖住。
            val byUser = HashMap<String, MutableSet<String>>()
            for (s in core.db.sessions(acc.id)) {
                val m = members[s.peerId] ?: continue
                for (uid in m.keys) {
                    if (uid == acc.userId) continue
                    byUser.getOrPut(uid) { HashSet() }.add(s.peerId)
                }
            }
            var changed = false
            for (i in 0 until presence.length()) {
                val ev = presence.optJSONObject(i) ?: continue
                val p = ev.optString("presence")
                val st = when (p) {
                    "online" -> "online"
                    "unavailable" -> "away"
                    else -> "offline"
                }
                val uid = ev.optString("sender")
                val status = ev.optString("status_msg")
                for (peerId in byUser[uid].orEmpty()) {
                    core.onPresence(acc.id, peerId, uid, st, status, false)
                    changed = true
                }
            }
            if (changed) core.refreshSessions()
        }
        if (rooms == null) return
        val join = rooms.optJSONObject("join")
        if (join != null) {
            for (roomId in keys(join)) {
                handleRoom(roomId, join.optJSONObject(roomId), initialSync)
            }
        }
        val invite = rooms.optJSONObject("invite")
        if (invite != null) {
            for (roomId in keys(invite)) {
                val r = invite.optJSONObject(roomId)
                val s = core.ensureSession(acc.id, roomId, "邀请：" + shortId(roomId), "group")
                s.joined = false
                val invEvents = r?.optJSONArray("invite_state")
                applyStateEvents(roomId, invEvents, s)
                s.joined = false
                s.name = if (roomNames.containsKey(roomId) && roomNames[roomId]!!.isNotEmpty()) {
                    roomNames[roomId]!!
                } else {
                    s.name
                }
                s.avatar = roomAvatars[roomId] ?: ""
                core.db.upsertSession(s)
                core.refreshSessions()
            }
        }
        val leave = rooms.optJSONObject("leave")
        if (leave != null) {
            for (roomId in keys(leave)) {
                val s = core.db.session(acc.id, roomId)
                if (s != null) {
                    s.joined = false
                    core.db.upsertSession(s)
                }
            }
            core.refreshSessions()
        }
        maybeRefreshPresence()
    }

    @Volatile
    private var lastPresencePull: Long = 0L

    /**
     * Matrix 的 sync 只在用户状态变化时带 presence；刚登录/长期在线时可能一直收不到。
     * 首页要显示在线/离开/忙碌，就每 45 秒主动查一次单聊对方的 /presence 状态。
     */
    private fun maybeRefreshPresence() {
        val now = System.currentTimeMillis()
        if (now - lastPresencePull < 45_000L) return
        lastPresencePull = now
        val dms = core.db.sessions(acc.id).filter { !it.isGroup() || it.peer2Id.isNotEmpty() }.take(40)
        if (dms.isEmpty()) return
        io.execute {
            var changed = false
            for (s in dms) {
                val uid = if (s.peer2Id.isNotEmpty()) s.peer2Id else s.address()
                if (!uid.startsWith("@")) continue
                try {
                    val r = raw("GET", "/_matrix/client/v3/presence/" + enc(uid) + "/status", null)
                    val p = when (r.optString("presence")) {
                        "online" -> "online"
                        "unavailable" -> "away"
                        else -> "offline"
                    }
                    val st = r.optString("status_msg")
                    val old = s.presence
                    val oldStatus = s.status
                    core.onPresence(acc.id, s.peerId, uid, p, st, false)
                    if (old != p || oldStatus != st) changed = true
                } catch (_: Exception) {
                    // 服务器不允许查某个人的状态时，保留上一次已知状态，不把在线误判成离线。
                }
            }
            if (changed) core.refreshSessions()
        }
    }

    private fun handleRoom(roomId: String, room: JSONObject?, initialSync: Boolean = true) {
        if (room == null) return
        // “删除会话”后，sync 里这个房间的 state/旧 timeline 仍在。不能因为一次 state 更新
        // 就把删掉的会话立刻重建；只有删除时间点之后真正的新消息才允许它重新出现。
        val tomb = core.chatPrefs.deletedAt(acc.id, roomId)
        if (tomb > 0 && core.db.session(acc.id, roomId) == null) {
            val tl = room.optJSONObject("timeline")?.optJSONArray("events")
            var fresh = false
            if (tl != null) {
                for (i in 0 until tl.length()) {
                    val e = tl.optJSONObject(i) ?: continue
                    if (e.optLong("origin_server_ts", 0L) > tomb && isRenderable(e.optString("type"))) {
                        fresh = true
                        break
                    }
                }
            }
            if (!fresh) return
        }
        val state = room.optJSONObject("state")
        // 首次 sync 的 state 是完整快照，不是“刚刚发生的变化”；
        // 在快照上通知会把所有历史成员都当成新加入，直接刷屏。
        applyStateEvents(roomId, state?.optJSONArray("events"), null, !initialSync)

        val s = core.ensureSession(acc.id, roomId, displayName(roomId), kindOf(roomId))
        var changed = false
        val name = displayName(roomId)
        if (name != s.name) {
            s.name = name
            changed = true
        }
        // 只有“收到明确的空 m.room.avatar 变更事件”才算移除群头像。
        // 不能看到 roomAvatarKnown=true 且 map 为空就清：增量 sync 不带完整成员表时，
        // avatarOf() 会因为没有成员头像而返回空，这并不代表房间头像被删了。
        val explicitRemove = roomAvatarRemoved[roomId] == true
        val av = if (explicitRemove && s.isGroup()) "" else avatarOf(roomId)
        // 关键：增量 sync 不带完整成员表时 avatarOf() 会返回空；以前这里直接拿空串
        // 覆盖数据库里已经加载成功的头像，界面就退回 #，下次 force 刷新又恢复，
        // 表现为“明明有头像却时有时无”。空值只有在确实收到“移除群头像”事件时才清。
        if (av.isNotEmpty() && av != s.avatar) {
            s.avatar = av
            changed = true
        } else if (explicitRemove && s.isGroup() && s.avatar.isNotEmpty()) {
            s.avatar = ""
            changed = true
        }
        val kind = kindOf(roomId)
        if (kind != s.kind) {
            s.kind = kind
            changed = true
        }
        if (!s.joined) {
            s.joined = true
            changed = true
        }
        // 两人房间：记录对方 ID/昵称/头像，供“私聊样式”使用；房间本身仍是房间。
        // memberMap 是完整状态时才会恰好 2 人；增量 sync 缺成员表时不要清掉已记录的对方。
        val mm = memberMap(roomId)
        if (mm.size == 2) {
            val other = mm.keys.firstOrNull { it != acc.userId }
            if (other != null) {
                val v = mm[other]
                val n = v?.getOrNull(0).orEmpty().ifEmpty { localpart(other) }
                val a = v?.getOrNull(1).orEmpty()
                if (s.peer2Id != other || s.peer2Name != n || s.peer2Avatar != a) {
                    s.peer2Id = other
                    s.peer2Name = n
                    s.peer2Avatar = a
                    changed = true
                }
            }
        } else if (mm.isNotEmpty() && mm.size != 2 && s.peer2Id.isNotEmpty()) {
            // 成员表里有数据且已经不是两人，说明房间真的不是双人房了；清掉私聊样式缓存。
            s.peer2Id = ""
            s.peer2Name = ""
            s.peer2Avatar = ""
            changed = true
        }
        if (changed) core.db.upsertSession(s)
        rememberDmPeer(roomId)

        val timeline = room.optJSONObject("timeline")
        val events = timeline?.optJSONArray("events")
        if (events != null) {
            // limited=true 表示这一批和上一批之间被服务器截断了。首次同步不补，
            // 后续同步必须从 prev_batch 往回补到本地已有的消息，否则中间会静默丢消息。
            if (!initialSync && timeline.optBoolean("limited")) {
                val prev = timeline.optString("prev_batch")
                if (prev.isNotEmpty()) backfillGap(roomId, prev)
            }
            applyTimeline(roomId, events)
        }

        val unread = room.optJSONObject("unread_notifications")
        if (unread != null && unread.optInt("notification_count") > 0 && !core.isOpen(acc.id, roomId)) {
            // 只做提醒，实际未读数由逐条消息累加，避免与本地已读冲突
        }

        val ephemeral = room.optJSONObject("ephemeral")
        val eph = ephemeral?.optJSONArray("events")
        if (eph != null) {
            for (i in 0 until eph.length()) {
                val ev = eph.optJSONObject(i) ?: continue
                val type = ev.optString("type")
                val content = ev.optJSONObject("content") ?: continue
                if ("m.typing" == type) {
                    val ids = content.optJSONArray("user_ids")
                    val users = ArrayList<String>()
                    if (ids != null) {
                        for (k in 0 until ids.length()) {
                            val uid = ids.optString(k)
                            if (acc.userId != uid) users.add(uid)
                        }
                    }
                    core.dispatchTyping(acc.id, roomId, users.isNotEmpty())
                    core.dispatchTypingUsers(acc.id, roomId, users)
                } else if ("m.receipt" == type) {
                    var receiptChanged = false
                    for (eid in keys(content)) {
                        val read = content.optJSONObject(eid) ?: continue
                        val mr = read.optJSONObject("m.read") ?: continue
                        for (uid in keys(mr)) {
                            if (acc.userId == uid) continue
                            val ts = eventTs[roomId + "|" + eid]
                            val whenTs = ts ?: System.currentTimeMillis()
                            core.db.addReadReceipt(acc.id, roomId, eid, uid, whenTs)
                            // 群聊已读必须按 event_id + user_id 展示所有人；
                            // markReadByMsgId 只是单聊的兼容字段，群聊写它会把“多人已读”压成一个。
                            val sess = core.db.session(acc.id, roomId)
                            if (sess == null || !sess.isGroup()) core.db.markReadByMsgId(acc.id, eid)
                            if (ts != null) core.db.setPeerReadTs(acc.id, roomId, ts)
                            receiptChanged = true
                        }
                    }
                    if (receiptChanged) core.dispatchMessages(acc.id, roomId)
                }
            }
        }
    }

    private fun applyStateEvents(roomId: String, events: JSONArray?, session: Session?, notifyChanges: Boolean = false) {
        if (events != null && containsEncryption(events)) encryptedRooms.add(roomId)
        if (events == null) return
        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            val type = ev.optString("type")
            val content = ev.optJSONObject("content") ?: continue
            when (type) {
                "m.room.name" -> {
                    val old = roomNames[roomId]
                    val now = content.optString("name")
                    roomNames[roomId] = now
                    if (notifyChanges && old != null && old != now) {
                        groupNotice(roomId, ev.optString("sender"),
                            "将群名改为「" + now.ifEmpty { "未命名群聊" } + "」")
                    }
                }
                "m.room.avatar" -> {
                    val old = roomAvatars[roomId]
                    val now = content.optString("url")
                    roomAvatars[roomId] = now
                    roomAvatarKnown[roomId] = true
                    // 记录“确实被移除”：只有旧头像非空、新头像为空才是真的删头像。
                    // 首次 sync 里本来就没有头像的房间不能因此被当成“刚删掉”。
                    if (!old.isNullOrEmpty() && now.isEmpty()) {
                        roomAvatarRemoved[roomId] = true
                    } else if (now.isNotEmpty()) {
                        roomAvatarRemoved[roomId] = false
                    }
                    if (notifyChanges && old != null && old != now) {
                        groupNotice(roomId, ev.optString("sender"), "更新了群头像")
                    }
                }
                "m.room.topic" -> {
                    val old = roomTopics[roomId]
                    val now = content.optString("topic")
                    roomTopics[roomId] = now
                    if (notifyChanges && old != null && old != now) {
                        groupNotice(roomId, ev.optString("sender"), "更新了群公告")
                    }
                }
                "m.room.join_rules" -> {
                    val old = roomJoinRules[roomId]
                    val now = content.optString("join_rule")
                    roomJoinRules[roomId] = now
                    if (notifyChanges && old != null && old != now) {
                        groupNotice(roomId, ev.optString("sender"),
                            "将加入方式改为「" + joinRuleLabel(now) + "」")
                    }
                }
                "m.room.history_visibility" -> {
                    val old = roomHistory[roomId]
                    val now = content.optString("history_visibility")
                    roomHistory[roomId] = now
                    if (notifyChanges && old != null && old != now) {
                        groupNotice(roomId, ev.optString("sender"),
                            "将历史消息可见性改为「" + historyLabel(now) + "」")
                    }
                }
                "m.room.canonical_alias" -> {
                    val old = roomAliases[roomId]
                    val now = content.optString("alias")
                    roomAliases[roomId] = now
                    if (notifyChanges && old != null && old != now) {
                        groupNotice(roomId, ev.optString("sender"),
                            if (now.isEmpty()) "移除了群主地址" else "将群地址改为 " + now)
                    }
                }
                "m.room.guest_access" -> {
                    val old = roomGuestAccess[roomId]
                    val now = content.optString("guest_access")
                    roomGuestAccess[roomId] = now
                    if (notifyChanges && old != null && old != now) {
                        groupNotice(roomId, ev.optString("sender"),
                            "将访客访问改为「" + guestLabel(now) + "」")
                    }
                }
                "m.room.encryption" -> {
                    val old = encryptedRooms.contains(roomId)
                    encryptedRooms.add(roomId)
                    if (notifyChanges && !old) {
                        groupNotice(roomId, ev.optString("sender"), "开启了端到端加密")
                    }
                }
                "m.room.pinned_events" -> {
                    val n = content.optJSONArray("pinned")?.length() ?: 0
                    if (notifyChanges) groupNotice(roomId, ev.optString("sender"), "更新了置顶消息（" + n + " 条）")
                }
                "m.room.tombstone" -> {
                    val replacement = content.optString("replacement_room")
                    if (notifyChanges) {
                        groupNotice(roomId, ev.optString("sender"),
                            if (replacement.isEmpty()) "关闭了本群" else "将本群升级到新房间 " + replacement)
                    }
                }
                "m.room.server_acl" -> {
                    if (notifyChanges) groupNotice(roomId, ev.optString("sender"), "更新了服务器访问控制")
                }
                "m.room.retention" -> {
                    if (notifyChanges) groupNotice(roomId, ev.optString("sender"), "更新了消息保留策略")
                }
                "m.room.related_groups" -> {
                    if (notifyChanges) groupNotice(roomId, ev.optString("sender"), "更新了关联群组")
                }
                "m.room.third_party_invite" -> {
                    if (notifyChanges) groupNotice(roomId, ev.optString("sender"), "更新了第三方邀请")
                }
                "m.room.create" -> {
                    roomCreators[roomId] = content.optString("creator")
                    createDirectRooms[roomId] = content.optBoolean("is_direct", false)
                }
                "m.room.power_levels" -> {
                    val old = myPowers[roomId]
                    val oldUsers = roomPowerUsers[roomId]?.toMap()
                    val users = content.optJSONObject("users")
                    val nowUsers = HashMap<String, Int>()
                    if (users != null) {
                        val it = users.keys()
                        while (it.hasNext()) {
                            val uid = it.next()
                            nowUsers[uid] = users.optInt(uid, 0)
                        }
                    }
                    roomPowerUsers[roomId] = nowUsers
                    if (users != null && users.has(acc.userId)) myPowers[roomId] = users.optInt(acc.userId, 0)
                    if (notifyChanges && old != null && old != myPowers[roomId]) {
                        groupNotice(roomId, ev.optString("sender"),
                            "将你的权限改为「" + powerLabel(myPowers[roomId] ?: 0) + "」")
                    }
                    // 其他成员的管理员/协管员变化也告诉用户，不只盯自己。
                    if (notifyChanges && oldUsers != null) {
                        for ((uid, p) in nowUsers) {
                            if (uid == acc.userId) continue
                            if (oldUsers[uid] != p) {
                                val who = memberMap(roomId)[uid]?.firstOrNull() ?: localpart(uid)
                                val whoAv = memberMap(roomId)[uid]?.getOrNull(1).orEmpty()
                                groupNotice(roomId, ev.optString("sender"),
                                    "将 " + who + " 的权限改为「" + powerLabel(p) + "」",
                                    uid, who, whoAv)
                            }
                        }
                        for (uid in oldUsers.keys) {
                            if (uid == acc.userId || nowUsers.containsKey(uid)) continue
                            val who = memberMap(roomId)[uid]?.firstOrNull() ?: localpart(uid)
                            val whoAv = memberMap(roomId)[uid]?.getOrNull(1).orEmpty()
                            groupNotice(roomId, ev.optString("sender"),
                                "移除了 " + who + " 的管理权限",
                                uid, who, whoAv)
                        }
                    }
                }
                "m.room.member" -> {
                    val uid = ev.optString("state_key")
                    // 邀请/精简同步里可能没有 state_key；空 ID 不能当成一个成员，
                    // 否则房间会被多算一个人，名字和私聊判断都会错。
                    if (uid.isEmpty()) continue
                    if (content.optBoolean("is_direct", false)) directRooms.add(roomId)
                    val membership = content.optString("membership")
                    val oldMember = memberMap(roomId)[uid]
                    val display = content.optString("displayname", localpart(uid)).ifEmpty { localpart(uid) }
                    if ("join" == membership) {
                        val oldDisplay = oldMember?.getOrNull(0).orEmpty()
                        val oldAvatar = oldMember?.getOrNull(1).orEmpty()
                        val nowAvatar = content.optString("avatar_url", "")
                        val nowDisplay = display
                        memberMap(roomId)[uid] = arrayOf(display, nowAvatar)
                        if (notifyChanges && oldMember != null) {
                            // 同一个人改群昵称/头像，也是房间变化；必须写清是谁改的。
                            if (oldDisplay.isNotEmpty() && oldDisplay != display) {
                                groupNotice(roomId, uid,
                                    "将群昵称从「" + oldDisplay + "」改为「" + display + "」",
                                    uid, nowDisplay, nowAvatar)
                            }
                            if (oldAvatar != nowAvatar) {
                                groupNotice(roomId, uid,
                                    if (nowAvatar.isEmpty()) "移除了群头像" else "更换了群头像",
                                    uid, nowDisplay, nowAvatar)
                            }
                        }
                        if (notifyChanges && oldMember == null && memberMap(roomId).size > 1) {
                            val actor = ev.optString("sender")
                            if (actor == uid || actor.isEmpty()) {
                                groupNotice(roomId, uid, "加入群聊", uid, nowDisplay, nowAvatar)
                            } else {
                                groupNotice(roomId, actor, "邀请 " + display + " 加入群聊",
                                    uid, nowDisplay, nowAvatar)
                            }
                        }
                    } else {
                        memberMap(roomId).remove(uid)
                        if (notifyChanges) {
                            val actor = ev.optString("sender")
                            when {
                                membership == "invite" -> groupNotice(
                                    roomId, actor,
                                    if (actor == uid) "邀请自己加入群聊" else "邀请 " + display + " 加入群聊",
                                    uid, display, content.optString("avatar_url", "")
                                )
                                membership == "knock" -> groupNotice(
                                    roomId, uid, "申请加入群聊",
                                    uid, display, content.optString("avatar_url", "")
                                )
                                oldMember != null -> {
                                    if (actor == uid || actor.isEmpty()) {
                                        groupNotice(roomId, uid, "退出群聊",
                                            uid, oldMember.getOrNull(0).orEmpty(), oldMember.getOrNull(1).orEmpty())
                                    } else if (membership == "ban") {
                                        groupNotice(roomId, actor, "将 " + display + " 封禁并移出群聊",
                                            uid, display, oldMember.getOrNull(1).orEmpty())
                                    } else {
                                        groupNotice(roomId, actor, "将 " + display + " 移出群聊",
                                            uid, display, oldMember.getOrNull(1).orEmpty())
                                    }
                                }
                                // 封禁/撤回邀请一个还没进来的人，以前因为没有 oldMember 直接吞掉。
                                membership == "ban" -> groupNotice(
                                    roomId, actor.ifEmpty { "管理员" }, "将 " + display + " 封禁",
                                    uid, display, content.optString("avatar_url", "")
                                )
                                membership == "leave" && actor.isNotEmpty() && actor != uid ->
                                    groupNotice(roomId, actor, "撤回了对 " + display + " 的邀请",
                                        uid, display, content.optString("avatar_url", ""))
                            }
                        }
                    }
                }
                "m.beacon_info", "org.matrix.msc3672.beacon_info" -> {
                    val uid = ev.optString("state_key").ifEmpty { ev.optString("sender") }
                    if (uid.isEmpty()) continue
                    val eid = ev.optString("event_id")
                    val map = beaconInfos.computeIfAbsent(roomId) { ConcurrentHashMap() }
                    val ids = beaconInfoIds.computeIfAbsent(roomId) { ConcurrentHashMap() }
                    map[uid] = content
                    if (eid.isNotEmpty()) ids[uid] = eid
                    // live=false 是标准停止事件；即使没有后续 m.beacon，也要立刻收掉共享。
                    if (!content.optBoolean("live", false)) {
                        val liveId = ids[uid]?.takeIf { it.isNotEmpty() } ?: ("beacon:" + uid)
                        stopBeacon(roomId, uid, liveId)
                    }
                }
            }
        }
    }

    /** 群名/公告/成员/权限变化写成一条真正的时间线通知，不伪装成某个人说的话。 */
    private fun groupNotice(
        roomId: String,
        actorId: String,
        action: String,
        targetId: String? = null,
        targetName: String? = null,
        targetAvatar: String? = null
    ) {
        val s = core.db.session(acc.id, roomId) ?: return
        if (!s.isGroup()) return
        val actor = memberName(roomId, actorId)
        val text = if (actor == "你") "你 " + action else actor + " " + action
        val m = Msg()
        m.accountId = acc.id
        m.peerId = roomId
        m.msgId = "group:" + roomId + ":" + System.currentTimeMillis() + ":" + Math.abs(text.hashCode())
        m.body = text
        m.kind = "notice"
        m.ts = System.currentTimeMillis()
        m.senderId = actorId
        m.senderName = actor
        // 房间变化也必须能点人：默认点“动手的人”，成员加入/退出/被移除时点“被操作的人”。
        // 目标头像既可以在通知气泡左侧显示，也能在资料卡里继续读取完整名片。
        val whoId = targetId?.takeIf { it.isNotEmpty() } ?: actorId
        val who = targetName?.takeIf { it.isNotEmpty() } ?: memberName(roomId, whoId)
        val whoAvatar = targetAvatar?.takeIf { it.isNotEmpty() }
            ?: memberMap(roomId)[whoId]?.getOrNull(1).orEmpty()
        val extra = JSONObject().put("groupEvent", true)
        if (whoId.isNotEmpty()) {
            extra.put("eventUserId", whoId)
            extra.put("eventName", who)
            extra.put("eventAvatar", whoAvatar)
        }
        m.extra = extra.toString()
        core.onIncoming(acc.id, roomId, m, null, null, true)
    }

    /** 变更事件里必须写清“谁改的”，不能用“系统”糊过去。 */
    private fun memberName(roomId: String, userId: String): String {
        if (userId.isEmpty()) return "有人"
        if (userId == acc.userId) return "你"
        val n = memberMap(roomId)[userId]?.firstOrNull()?.trim().orEmpty()
        return if (n.isNotEmpty()) n else localpart(userId)
    }

    private fun historyLabel(v: String): String = when (v) {
        "world_readable" -> "任何人可看"
        "shared" -> "成员可看历史"
        "invited" -> "被邀请后可看"
        "joined" -> "加入后开始看"
        else -> v.ifEmpty { "未知" }
    }

    private fun guestLabel(v: String): String = when (v) {
        "can_join" -> "允许访客加入"
        "forbidden" -> "禁止访客"
        else -> v.ifEmpty { "未知" }
    }

    private fun joinRuleLabel(rule: String): String = when (rule) {
        "public" -> "公开"
        "invite" -> "仅邀请"
        "knock" -> "申请加入"
        "restricted" -> "受限"
        "knock_restricted" -> "受限+申请"
        else -> rule.ifEmpty { "未知" }
    }

    private fun powerLabel(power: Int): String = when {
        power >= 100 -> "创建者"
        power >= 50 -> "管理员"
        power >= 25 -> "协管员"
        else -> "成员"
    }

    /** 把 Matrix 的各种 msgtype 落到本地消息模型上；加密附件把密钥拼进 mediaUrl 供下载时解密。 */
    private fun isRenderable(type: String): Boolean =
        "m.room.message" == type || "m.room.encrypted" == type ||
            "m.sticker" == type || "m.location" == type ||
            "m.beacon" == type || "org.matrix.msc3488.beacon" == type ||
            "org.matrix.msc3672.beacon" == type ||
            "m.poll.start" == type || "org.matrix.msc3381.poll.start" == type
            // 不把 m.poll.response / m.poll.end 当独立消息：
            // 它们是修改投票的关系事件，若也渲染，一个投票会被拆成“问题 + 每个回答”好几条。

    /** 投票：保留完整的选项、票数、是否公开，让界面可以真正投票，而不是只显示一段文字。 */
    private fun fillPoll(m: Msg, type: String, c: JSONObject): Boolean {
        var q = textOf(c.opt("question"))
        if (q.isEmpty()) q = c.optString("org.matrix.msc1767.text")
        if (q.isEmpty()) q = c.optString("body")
        if (q.isEmpty()) q = c.optString("topic")
        if (q.isEmpty()) q = "投票"
        val ex = JSONObject()
        ex.put("question", q)
        val kind = c.optString("kind", "m.poll.disclosed")
        ex.put("disclosed", !kind.endsWith("undisclosed"))
        ex.put("max", c.optInt("max_selections", c.optInt("maxSelections", 1)).coerceAtLeast(1))
        val opts = JSONArray()
        val answers = c.optJSONArray("answers") ?: c.optJSONArray("options")
        if (answers != null) {
            for (i in 0 until answers.length()) {
                val raw = answers.opt(i)
                var t = ""
                var id = (i + 1).toString()
                if (raw is JSONObject) {
                    t = textOf(raw.opt("text"))
                    if (t.isEmpty()) t = raw.optString("org.matrix.msc1767.text", raw.optString("body", raw.optString("value", "")))
                    id = raw.optString("id", id)
                } else if (raw != null) {
                    t = raw.toString()
                }
                if (t.isBlank()) continue
                val o = JSONObject()
                o.put("id", id)
                o.put("text", t)
                opts.put(o)
            }
        } else {
            // 兼容把 answers 写成 {id: text} 对象的客户端。
            val obj = c.optJSONObject("answers") ?: c.optJSONObject("options")
            if (obj != null) {
                val it = obj.keys()
                while (it.hasNext()) {
                    val id = it.next()
                    val t = textOf(obj.opt(id))
                    if (t.isBlank()) continue
                    val o = JSONObject()
                    o.put("id", id)
                    o.put("text", t)
                    opts.put(o)
                }
            }
        }
        // 没有选项的 poll.* 不是投票（常见于只带 m.text 的结束/回显事件），不要画成空卡。
        if (opts.length() == 0) return false
        ex.put("options", opts)
        ex.put("votes", JSONObject())
        ex.put("closed", false)
        m.kind = "poll"
        m.body = q
        m.extra = ex.toString()
        return true
    }

    private fun parseGeo(raw: String, ex: JSONObject) {
        val r = Regex("geo:(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)")
        val hit = r.find(raw) ?: return
        ex.put("lat", hit.groupValues[1].toDoubleOrNull() ?: 0.0)
        ex.put("lon", hit.groupValues[2].toDoubleOrNull() ?: 0.0)
        ex.put("location", true)
    }

    /** MSC3489 的位置可能叫 m.location，也可能还是 MSC3488 的 org.matrix.msc3488.location。 */
    private fun beaconLocation(c: JSONObject): JSONObject? =
        c.optJSONObject("m.location")
            ?: c.optJSONObject("location")
            ?: c.optJSONObject("org.matrix.msc3488.location")

    private fun beaconLatLon(c: JSONObject): DoubleArray? {
        val loc = beaconLocation(c)
        val ex = JSONObject()
        var uri = loc?.optString("uri").orEmpty()
        if (uri.isEmpty()) uri = c.optString("geo_uri")
        if (uri.isEmpty() && loc != null && loc.has("latitude") && loc.has("longitude")) {
            return doubleArrayOf(loc.optDouble("latitude"), loc.optDouble("longitude"))
        }
        parseGeo(uri, ex)
        if (!ex.optBoolean("location", false)) return null
        return doubleArrayOf(ex.optDouble("lat", 0.0), ex.optDouble("lon", 0.0))
    }

    /**
     * 收到一条 m.beacon 位置更新：
     * - 写入 live 表让地图/共享状态移动；
     * - 如果这个 liveId 还没有聊天卡片，插一张「实时位置」；之后只更新卡片坐标，不再刷屏。
     */
    private fun ingestBeacon(roomId: String, sender: String, ts: Long, c: JSONObject) {
        val ll = beaconLatLon(c) ?: return
        val rel = c.optJSONObject("m.relates_to")
        val relId = rel?.optString("event_id").orEmpty()
        val info = beaconInfos[roomId]?.get(sender)
        val infoId = beaconInfoIds[roomId]?.get(sender).orEmpty()
        val liveId = relId.ifEmpty { infoId.ifEmpty { "beacon:" + sender } }
        val start = info?.optLong("m.ts", ts) ?: ts
        val timeout = (info?.optLong("timeout", 300_000L) ?: 300_000L).coerceIn(60_000L, 3_600_000L)
        val expires = if (start > 0) start + timeout else System.currentTimeMillis() + timeout
        val name = info?.optString("description").orEmpty().ifEmpty {
            beaconLocation(c)?.optString("description").orEmpty()
        }
        val accuracy = beaconLocation(c)?.optDouble("accuracy", 0.0) ?: 0.0
        val writer = senderName(roomId, sender)
        core.onLiveLocation(acc.id, roomId, liveId, sender, writer, ll[0], ll[1], accuracy, true, expires)

        val cardId = "beacon:" + liveId
        val old = core.db.byMsgId(acc.id, cardId)
        val ex = try { JSONObject(old?.extra ?: "{}") } catch (_: Exception) { JSONObject() }
        ex.put("location", true)
        ex.put("live", true)
        ex.put("liveId", liveId)
        ex.put("lat", ll[0])
        ex.put("lon", ll[1])
        ex.put("accuracy", accuracy)
        ex.put("expiresAt", expires)
        if (name.isNotEmpty()) ex.put("name", name)
        if (old == null) {
            // 先留一条明确的“开始共享实时位置”：系统通知的正文就是这句话，
            // 而不是只有一张位置卡，用户不需要点进来猜这是单次位置还是实时共享。
            val start = Msg()
            start.accountId = acc.id
            start.peerId = roomId
            start.msgId = "beacon-start:" + liveId
            start.senderId = sender
            start.senderName = writer
            start.ts = ts
            start.kind = "notice"
            start.body = writer + " 开始共享实时位置"
            start.state = "ok"
            core.onIncoming(acc.id, roomId, start, displayName(roomId), kindOf(roomId), true)

            val m = Msg()
            m.accountId = acc.id
            m.peerId = roomId
            m.msgId = cardId
            m.senderId = sender
            m.senderName = writer
            m.ts = ts
            m.kind = "location"
            m.body = name.ifEmpty { "实时位置" }
            m.extra = ex.toString()
            m.state = "ok"
            // 通知已经由上面那条“开始共享”负责；位置卡只入库，避免同一秒两条通知。
            core.onIncoming(acc.id, roomId, m, displayName(roomId), kindOf(roomId), false)
        } else {
            // 卡片本身只保留最新坐标；地图页会直接读 live 表，所以两边同步。
            core.db.updateExtra(acc.id, cardId, ex.toString())
            if (name.isNotEmpty() && old.body != name) core.db.updateBody(acc.id, cardId, name, ex.toString())
            core.dispatchMessages(acc.id, roomId)
        }
    }

    private fun stopBeacon(roomId: String, sender: String, liveId: String) {
        core.onLiveLocation(
            acc.id, roomId, liveId, sender, senderName(roomId, sender),
            0.0, 0.0, 0.0, false, 0L
        )
        val cardId = "beacon:" + liveId
        val old = core.db.byMsgId(acc.id, cardId) ?: return
        val ex = try { JSONObject(old.extra) } catch (_: Exception) { JSONObject() }
        ex.put("live", false)
        core.db.updateExtra(acc.id, cardId, ex.toString())
        // 只在对方停止共享时留一条明确的聊天记录；自己停止共享由本机操作反馈，
        // 不能因为服务器回显又给自己弹一次“你停止了共享”。
        if (sender != acc.userId) {
            val name = displayName(roomId)
            val n = Msg()
            n.accountId = acc.id
            n.peerId = roomId
            n.msgId = "beacon-stop:" + liveId
            n.senderId = sender
            n.senderName = name
            n.ts = System.currentTimeMillis()
            n.outgoing = false
            n.kind = "notice"
            n.body = name + " 停止了实时位置共享"
            n.state = "ok"
            core.onIncoming(acc.id, roomId, n, name, kindOf(roomId), true)
        }
        core.dispatchMessages(acc.id, roomId)
    }

    private fun fillFromContent(m: Msg, msgtype: String, c: JSONObject, senderName: String) {
        val body = c.optString("body")
        val info = c.optJSONObject("info")
        val file = c.optJSONObject("file")
        var url = c.optString("url")
        var key = ""
        var iv = ""
        var sha = ""
        if (file != null) {
            if (url.isEmpty()) url = file.optString("url")
            val k = file.optJSONObject("key")
            if (k != null) key = k.optString("k")
            iv = file.optString("iv")
            val h = file.optJSONObject("hashes")
            if (h != null) sha = h.optString("sha256")
        }
        if (key.isNotEmpty() && iv.isNotEmpty()) {
            url = "$url|k=$key|iv=$iv|sha=$sha"
        }
        if (url.isEmpty()) url = info?.optString("thumbnail_url").orEmpty()
        m.mediaUrl = url
        m.mediaSize = info?.optLong("size") ?: 0
        val ex = JSONObject()
        val html = c.optString("formatted_body")
        if (html.isNotEmpty()) ex.put("html", html)
        val bubbleMeta = c.optJSONObject("org.weavechat.bubble")
        if (bubbleMeta != null) {
            ex.put("bubbleImage", true)
            ex.put("bubbleKey", bubbleMeta.optString("key"))
            ex.put("text", bubbleMeta.optString("text", body))
        }
        val stickerMeta = c.optJSONObject("org.weavechat.sticker")
        if (stickerMeta != null) {
            ex.put("sticker", true)
            ex.put("animated", stickerMeta.optBoolean("animated", false))
            if (stickerMeta.has("asset")) ex.put("asset", stickerMeta.optString("asset"))
        }
        val cardMeta = c.optJSONObject("org.weavechat.card")
        if (cardMeta != null) {
            ex.put("card", true)
            ex.put("cardName", cardMeta.optString("name"))
            ex.put("cardId", cardMeta.optString("id"))
            ex.put("cardAvatar", cardMeta.optString("avatar"))
        }
        val filename = c.optString("filename")
        if (filename.isNotEmpty()) ex.put("filename", filename)
        val mime = c.optString("mimetype", info?.optString("mimetype").orEmpty())
        if (mime.isNotEmpty()) ex.put("mime", mime)
        if (info != null) {
            if (info.optInt("w") > 0) ex.put("w", info.optInt("w"))
            if (info.optInt("h") > 0) ex.put("h", info.optInt("h"))
            if (info.optLong("duration") > 0) ex.put("duration", info.optLong("duration"))
            val thumb = info.optString("thumbnail_url")
            if (thumb.isNotEmpty()) ex.put("thumb", thumb)
        }
        m.extra = ex.toString()
        when (msgtype) {
            "m.image" -> {
                m.kind = "image"
                val fn = c.optString("filename")
                m.body = if (body == fn || body.matches(Regex("(?i).*\\.(jpg|jpeg|png|gif|webp|heic|bmp)$"))) "" else body
            }
            "m.sticker" -> {
                m.kind = "image"
                m.body = if (body.matches(Regex("(?i).*\\.(jpg|jpeg|png|gif|webp|heic|bmp)$"))) "" else body
                // 动态贴纸在 Matrix 里是 image/webp，必须记住 animated，收到后才能继续播放。
                val sx = JSONObject(m.extra ?: "{}")
                sx.put("sticker", true)
                sx.put("animated", mime.contains("webp", true) || filename.endsWith(".webp", true))
                m.extra = sx.toString()
            }
            "m.file" -> {
                m.kind = "file"
                m.body = body
            }
            "m.audio" -> {
                m.kind = "audio"
                m.body = body
            }
            "m.video" -> {
                m.kind = "video"
                m.body = body
            }
            "m.location" -> {
                m.kind = "location"
                val loc = c.optJSONObject("org.weavechat.location")
                val sx = JSONObject(m.extra ?: "{}")
                sx.put("location", true)
                if (loc != null) {
                    sx.put("lat", loc.optDouble("lat", 0.0))
                    sx.put("lon", loc.optDouble("lon", 0.0))
                    sx.put("accuracy", loc.optDouble("accuracy", 0.0))
                    sx.put("name", loc.optString("name"))
                    sx.put("address", loc.optString("address"))
                    if (loc.optBoolean("live", false)) {
                        sx.put("live", true)
                        sx.put("liveId", loc.optString("liveId"))
                        sx.put("expiresAt", loc.optLong("expiresAt", 0L))
                    }
                    m.body = loc.optString("address", loc.optString("name", body))
                } else {
                    // 标准 m.location 的 body 常为空，只带 uri；
                    // 兼容 MSC3488（org.matrix.msc3488.location）和 MSC3489（m.location）。
                    val msc = c.optJSONObject("org.matrix.msc3488.location")
                    val beacon = c.optJSONObject("m.location") ?: c.optJSONObject("location")
                    val geoText = body.ifEmpty {
                        c.optString("geo_uri").ifEmpty {
                            msc?.optString("uri").orEmpty().ifEmpty { beacon?.optString("uri").orEmpty() }
                        }
                    }
                    parseGeo(geoText, sx)
                    if (msc != null) {
                        msc.optString("description").takeIf { it.isNotEmpty() }?.let { sx.put("name", it) }
                    }
                    if (beacon != null) {
                        beacon.optString("description").takeIf { it.isNotEmpty() }?.let { sx.put("name", it) }
                        if (beacon.has("latitude") && beacon.has("longitude")) {
                            sx.put("lat", beacon.optDouble("latitude", 0.0))
                            sx.put("lon", beacon.optDouble("longitude", 0.0))
                        }
                        // 普通 m.location 是单次位置，不能因为字段长得像 beacon 就画成“共享中”。
                        if (beacon.optBoolean("live", false)) sx.put("live", true)
                    }
                    sx.put("location", true)
                    m.body = geoText.ifEmpty { "位置" }
                }
                m.extra = sx.toString()
            }
            "m.emote" -> {
                m.kind = "text"
                m.body = "* $senderName $body"
            }
            "m.notice" -> {
                m.kind = "notice"
                m.body = body
            }
            else -> {
                // 其他客户端/服务器扩展可能发来没有 msgtype、也没有正文的 m.room.message。
                // 以前会拼成字面量“[]”插进聊天，看起来像用户发了空方框；这类事件不是消息，直接跳过。
                if (body.isBlank() && msgtype.isBlank()) {
                    m.kind = "skip"
                    return
                }
                m.kind = "text"
                m.body = body.ifBlank { "不支持的消息类型" }
            }
        }
        if (m.kind == "text" && (m.extra ?: "").contains("\"card\":true")) {
            m.kind = "card"
        }
        val rel = c.optJSONObject("m.relates_to")
        val inReply = rel?.optJSONObject("m.in_reply_to")
        if (inReply != null) {
            m.replyTo = inReply.optString("event_id")
            var raw = m.body
            var quote = ""
            if (raw.startsWith(">")) {
                val lines = raw.split("\n")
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
                quote = q.toString().trim()
                if (rest.isNotEmpty()) raw = rest.toString()
            }
            if (quote.isNotEmpty()) {
                val lt = quote.indexOf('<')
                val gt = quote.indexOf('>', lt + 1)
                if (lt >= 0 && gt > lt) {
                    m.replySender = quote.substring(lt + 1, gt)
                    quote = quote.substring(gt + 1).trim()
                }
                m.replyBody = quote
            }
            m.body = raw
        }
    }


    /** 表情回应、编辑、投票回应/结束都不是独立聊天消息，而是修改原消息。 */
    private fun handleRelation(roomId: String, type: String, c: JSONObject, sender: String, eid: String): Boolean {
        val rel = c.optJSONObject("m.relates_to") ?: return false
        val relType = rel.optString("rel_type")
        val targetId = rel.optString("event_id")
        if (targetId.isEmpty()) return false
        if ("m.annotation" == relType) {
            val key = rel.optString("key")
            if (key.isEmpty()) return false
            val target = core.db.byMsgId(acc.id, targetId) ?: return true
            val ex = try { JSONObject(target.extra) } catch (_: Exception) { JSONObject() }
            val reactions = ex.optJSONObject("reactions") ?: JSONObject()
            val users = reactions.optJSONArray(key) ?: JSONArray()
            var found = false
            for (i in 0 until users.length()) if (users.optString(i) == sender) found = true
            if (!found) users.put(sender)
            reactions.put(key, users)
            ex.put("reactions", reactions)
            val reactionEvents = ex.optJSONObject("reaction_events") ?: JSONObject()
            val keyEvents = reactionEvents.optJSONObject(key) ?: JSONObject()
            keyEvents.put(sender, eid)
            reactionEvents.put(key, keyEvents)
            ex.put("reaction_events", reactionEvents)
            core.db.updateExtra(acc.id, targetId, ex.toString())
            core.dispatchMessages(acc.id, roomId)
            return true
        }
        if ("m.replace" == relType) {
            val newContent = c.optJSONObject("m.new_content") ?: c
            val body = newContent.optString("body")
            val target = core.db.byMsgId(acc.id, targetId) ?: return true
            val ex = try { JSONObject(target.extra) } catch (_: Exception) { JSONObject() }
            ex.put("edited", true)
            val html = newContent.optString("formatted_body")
            if (html.isNotEmpty()) ex.put("html", html) else ex.remove("html")
            core.db.updateBody(acc.id, targetId, body, ex.toString())
            core.dispatchMessages(acc.id, roomId)
            return true
        }
        if (type.contains("poll.response")) {
            val target = core.db.byMsgId(acc.id, targetId) ?: return true
            val ex = try { JSONObject(target.extra) } catch (_: Exception) { JSONObject() }
            val votes = ex.optJSONObject("votes") ?: JSONObject()
            val answers = c.optJSONArray("answers") ?: JSONArray()
            votes.put(sender, answers)
            ex.put("votes", votes)
            core.db.updateExtra(acc.id, targetId, ex.toString())
            core.dispatchMessages(acc.id, roomId)
            return true
        }
        if (type.contains("poll.end")) {
            val target = core.db.byMsgId(acc.id, targetId) ?: return true
            val ex = try { JSONObject(target.extra) } catch (_: Exception) { JSONObject() }
            ex.put("closed", true)
            core.db.updateExtra(acc.id, targetId, ex.toString())
            core.dispatchMessages(acc.id, roomId)
            return true
        }
        return false
    }

    private fun applyTimeline(roomId: String, events: JSONArray) {
        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            var type = ev.optString("type")
            val sender = ev.optString("sender")
            val eid = ev.optString("event_id")
            val ts = ev.optLong("origin_server_ts", System.currentTimeMillis())
            var content = ev.optJSONObject("content")
            val wasEncrypted = "m.room.encrypted" == type
            var clear: JSONObject? = null
            if (wasEncrypted) {
                if (crypto != null) clear = crypto?.decrypt(ev, roomId)
                if (clear != null) {
                    type = clear.optString("type")
                    content = clear.optJSONObject("content")
                }
                if (content == null) continue
            }
            if (content == null) continue

            if ("m.room.member" == type) {
                applyStateEvents(roomId, JSONArray().put(ev), null, false)
                continue
            }
            if ("m.room.redaction" == type) {
                // Matrix 1.7+ 允许在 redaction 的 content.reason 里说明移除原因；
                // 不少客户端也会把原因放在 m.relates_to 里。两个位置都要认。
                val rid = content.optString("redacts").ifEmpty {
                    content.optJSONObject("m.relates_to")?.optString("event_id").orEmpty()
                }
                val reason = content.optString("reason").ifEmpty {
                    content.optJSONObject("m.relates_to")?.optString("reason").orEmpty()
                }
                core.db.markRedacted(acc.id, rid, reason, sender)
                core.dispatchMessages(acc.id, roomId)
                continue
            }
            if ("org.weavechat.live_location" == type) {
                val live = content
                val liveId = live.optString("live_id")
                if (liveId.isNotEmpty() && sender != acc.userId) {
                    core.onLiveLocation(
                        acc.id, roomId, liveId, sender, senderName(roomId, sender),
                        live.optDouble("lat", 0.0), live.optDouble("lon", 0.0),
                        live.optDouble("accuracy", 0.0), live.optBoolean("active", true),
                        live.optLong("expires_at", 0L)
                    )
                }
                continue
            }
            // MSC3489 / MSC3672：其他客户端（Element 等）的实时位置共享。beacon 事件不是
            // 普通聊天消息，每一秒都会来一条；不能每条都插一张卡片，只更新同一张实时卡片。
            if ("m.beacon" == type || "org.matrix.msc3672.beacon" == type) {
                ingestBeacon(roomId, sender, ts, content)
                continue
            }
            if (type.startsWith("m.call.")) {
                if (sender != acc.userId) {
                    try { CallCenter.onCallEvent(acc.id, roomId, type, content, sender) } catch (_: Exception) {}
                }
                continue
            }
            if (handleRelation(roomId, type, content, sender, eid)) continue
            if (!isRenderable(type)) continue
            if (core.db.exists(acc.id, eid)) continue

            val m = Msg()
            m.accountId = acc.id
            m.peerId = roomId
            m.msgId = eid
            m.senderId = sender
            m.senderName = senderName(roomId, sender)
            m.ts = ts
            m.outgoing = sender == acc.userId
            m.state = "ok"
            if (wasEncrypted && clear == null) {
                m.kind = "notice"
                m.body = undecryptableText()
            } else if (type.contains("poll.")) {
                if (!fillPoll(m, type, content)) continue
            } else if ("m.sticker" == type) {
                fillFromContent(m, "m.image", content, m.senderName)
                // 标准 m.sticker 不一定带 org.weavechat.sticker；按 MIME/文件名补动画标记，
                // 否则其他客户端发来的动态 WebP 又会被当成静态图片。
                val sx = try { JSONObject(m.extra ?: "{}") } catch (_: Exception) { JSONObject() }
                val info = content.optJSONObject("info")
                val mime = content.optString("mimetype", info?.optString("mimetype").orEmpty())
                val fn = content.optString("filename")
                sx.put("sticker", true)
                sx.put("animated", mime.contains("webp", true) || fn.endsWith(".webp", true) ||
                    m.mediaUrl.contains(".webp", true))
                m.extra = sx.toString()
                if (m.body.isEmpty()) m.body = "贴纸"
            } else if ("m.location" == type || "m.beacon" == type ||
                "org.matrix.msc3488.beacon" == type) {
                fillFromContent(m, "m.location", content, m.senderName)
            } else {
                fillFromContent(m, content.optString("msgtype"), content, m.senderName)
            }
            if (m.kind == "skip") continue
            if (m.outgoing) {
                // 本机刚发的投票回显可能比 send 回调先到：先按“同问题、同发送者”的本地卡片绑定，
                // 否则服务器回显会被当成第二条投票，界面上就出现一张有选项、一张空白的“投票”。
                if (m.kind == "poll") {
                    val localPoll = core.db.recentMessage(acc.id, roomId, "poll", m.body, 180_000L)
                    if (localPoll != null && localPoll.msgId.isEmpty()) {
                        core.db.updateState(acc.id, localPoll.localId, eid, "ok")
                        eventTs[roomId + "|" + eid] = ts
                        continue
                    }
                }
                // 同一账号在另一台设备/另一个客户端发的消息也要显示。
                // 如果是本机刚发的回显，则绑定到本地那条记录，不能插成第二条。
                val local = core.db.findOutgoingEcho(acc.id, roomId, m.body, ts)
                if (local != null) {
                    if (local.msgId.isEmpty()) core.db.updateState(acc.id, local.localId, eid, "ok")
                    eventTs[roomId + "|" + eid] = ts
                    continue
                }
            }
            val display = displayName(roomId)
            val kind = kindOf(roomId)
            core.onIncoming(acc.id, roomId, m, display, kind, !m.outgoing && !core.isOpen(acc.id, roomId))
        }
        core.refreshSessions()
    }

    private fun memberMap(roomId: String): MutableMap<String, Array<String>> {
        return members.computeIfAbsent(roomId) { ConcurrentHashMap() }
    }

    /** 读取账号级 m.direct。服务器不返回时不影响普通消息，只是私聊判定更保守。 */
    private fun loadDirectRooms() {
        if (directLoaded) return
        directLoaded = true
        try {
            val r = raw(
                "GET",
                "/_matrix/client/v3/user/" + enc(acc.userId) + "/account_data/m.direct",
                null
            )
            val it = r.keys()
            while (it.hasNext()) {
                val room = it.next()
                if (room.isEmpty()) continue
                directRooms.add(room)
            }
        } catch (_: Exception) {
        }
    }

    private fun kindOf(roomId: String): String {
        // 1) m.direct / m.room.create.is_direct 是唯一可靠的私聊标记。
        if (directRooms.contains(roomId) || createDirectRooms[roomId] == true) return "dm"
        val m = members[roomId]
        // 2) 没有私聊标记时，默认是群/房间。哪怕只有 2 个人、没有名字，
        //    也可能是两人群；不能靠人数猜成私聊。
        if (m == null) return "group"
        return "group"
    }

    /** 私聊房间里的对方用户 ID；群聊/找不到返回 null。 */
    private fun dmPeer(roomId: String): String? {
        if (!directRooms.contains(roomId) && createDirectRooms[roomId] != true) return null
        val m = members[roomId]
        if (m == null || m.size > 2) return null
        for (uid in m.keys) {
            if (uid != acc.userId) return uid
        }
        return null
    }

    private fun rememberDmPeer(roomId: String) {
        val peer = dmPeer(roomId)
        if (peer.isNullOrEmpty()) return
        val s = core.db.session(acc.id, roomId)
        if (s == null || s.isGroup()) return
        val tag = "peer:$peer"
        if (!s.extra.contains(tag)) {
            s.extra = if (s.extra.isEmpty()) tag else s.extra + "," + tag
            core.db.upsertSession(s)
        }
    }

    private fun displayName(roomId: String): String {
        val name = roomNames[roomId]
        if (!name.isNullOrEmpty()) return name
        val m = members[roomId]
        if (m != null) {
            for ((uid, v) in m) {
                if (uid != acc.userId) {
                    val n = v[0]
                    if (n.isNotEmpty()) return n
                    return localpart(uid)
                }
            }
        }
        return shortId(roomId)
    }

    private fun avatarOf(roomId: String): String {
        val av = roomAvatars[roomId]
        if (!av.isNullOrEmpty()) return av
        val m = members[roomId]
        if (m != null) {
            for ((uid, v) in m) {
                if (uid != acc.userId && v[1].isNotEmpty()) {
                    return v[1]
                }
            }
        }
        return ""
    }

    private fun senderName(roomId: String, userId: String): String {
        val m = members[roomId]
        if (m != null) {
            val v = m[userId]
            if (v != null && v[0].isNotEmpty()) return v[0]
        }
        return localpart(userId)
    }

    // ---------------------------------------------------------------- 发送

    /** 加密房间：先用 Olm/Megolm 加密 content，再以 m.room.encrypted 发送；普通房间原样发。 */
    private fun sendRoomContent(s: Session, content: JSONObject, local: Msg, msgtype: String) {
        var type = "m.room.message"
        var out = content
        if (isEncryptedRoom(s.peerId)) {
            val c = crypto ?: throw IOException("加密还没准备好，请等连接完成后重试")
            out = c.encryptForRoom(s.peerId, content)
            type = "m.room.encrypted"
        }
        val path = "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/send/" + enc(type) + "/" + enc(local.localId)
        val r = raw("PUT", path, out)
        val eid = r.optString("event_id")
        core.db.updateState(acc.id, local.localId, eid, "ok")
        eventTs[s.peerId + "|" + eid] = local.ts
        // 同步把会话预览换成本地明文，别让列表显示密文
        core.db.touchSession(acc.id, s.peerId, previewFor(msgtype, content), local.ts, false)
        core.dispatchMessages(acc.id, s.peerId)
    }

    fun isEncryptedRoom(roomId: String): Boolean {
        if (encryptedRooms.contains(roomId)) return true
        val s = core.db.session(acc.id, roomId)
        return s != null && s.extra.contains("e2ee")
    }

    /** 未加密房间可以由管理员开启；Matrix 一旦开启就不能再关闭。 */
    fun enableRoomEncryption(roomId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject().put("algorithm", "m.megolm.v1.aes-sha2")
                raw(
                    "PUT",
                    "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.encryption/",
                    b
                )
                encryptedRooms.add(roomId)
                val s = core.db.session(acc.id, roomId)
                if (s != null) {
                    if (!s.extra.contains("e2ee")) s.extra = (s.extra + ",e2ee").trim(',')
                    core.db.upsertSession(s)
                }
                core.refreshSessions()
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun sendText(s: Session, text: String, local: Msg) {
        io.execute {
            try {
                val body = JSONObject()
                body.put("msgtype", "m.text")
                var sendBody = text
                if (local.replyTo.isNotEmpty()) {
                    val who = local.replySender
                    var prev = local.replyBody
                    if (prev.length > 160) prev = prev.substring(0, 160) + "…"
                    sendBody = "> <" + who + "> " + prev.replace("\n", "\n> ") + "\n\n" + text
                    val rel = JSONObject()
                    val inReply = JSONObject()
                    inReply.put("event_id", local.replyTo)
                    rel.put("m.in_reply_to", inReply)
                    body.put("m.relates_to", rel)
                }
                body.put("body", sendBody)
                // 结构化提及：Element/FluffyChat 等客户端会据此高亮 @人、@room，
                // 不能只发一段“@昵称”的普通文字。@所有人 用 Matrix 规范的 room=true。
                val mentionIds = mentionIdsOf(local)
                if (mentionIds.isNotEmpty()) {
                    val ids = JSONArray()
                    val men = JSONObject()
                    var room = false
                    for (id in mentionIds) {
                        if (id == "@all" || id == "@room") room = true else ids.put(id)
                    }
                    if (ids.length() > 0) men.put("user_ids", ids)
                    if (room) men.put("room", true)
                    body.put("m.mentions", men)
                }
                sendRoomContent(s, body, local, "m.text")
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("发送失败：" + msg(e))
            }
        }
    }

    override fun supportsPolls(): Boolean = true
    override fun supportsReactions(): Boolean = true
    override fun supportsEdits(): Boolean = true
    override fun supportsCalls(): Boolean = true
    override fun sendCallEvent(s: Session, type: String, content: JSONObject, cb: ChatBackend.Callback<String>) {
        // Matrix VoIP 规范要求 m.call.* 作为普通房间事件发送，即使房间开了端到端加密
        // 也不把通话信令塞进 m.room.encrypted。Element 等第三方客户端只在这个类型上
        // 接来电；以前这里复用 sendRelationEvent() 会加密，外部客户端完全收不到。
        io.execute {
            try {
                // Element 只认标准 reason 字符串；内部沿用 hangup/declined 会显示成
                // 原始英文。发送前转成规范值，接收端再统一翻译成中文。
                val out = JSONObject(content.toString())
                if (type == CallCenter.HANGUP || type == CallCenter.REJECT) {
                    val reason = content.optString("reason")
                    val standard = when (reason) {
                        "hangup", "user_hangup" -> if (type == CallCenter.REJECT) "user_rejected" else "user_hangup"
                        "declined", "decline", "user_rejected" -> "user_rejected"
                        "timeout" -> "invite_timeout"
                        "busy" -> "busy"
                        else -> reason
                    }
                    if (standard.isNotEmpty()) out.put("reason", standard)
                }
                val txn = "w" + System.currentTimeMillis() + (Math.random() * 100000).toInt()
                val r = raw(
                    "PUT",
                    "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/send/" + enc(type) + "/" + enc(txn),
                    out
                )
                cb.onOk(r.optString("event_id"))
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    private fun sendRelationEvent(s: Session, type: String, content: JSONObject, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                var out = content
                var wireType = type
                if (isEncryptedRoom(s.peerId)) {
                    val c = crypto ?: throw IOException("加密还没准备好，请等连接完成后重试")
                    out = c.encryptForRoom(s.peerId, content, type)
                    wireType = "m.room.encrypted"
                }
                val txn = "w" + System.currentTimeMillis() + (Math.random() * 100000).toInt()
                val r = raw(
                    "PUT",
                    "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/send/" + enc(wireType) + "/" + enc(txn),
                    out
                )
                cb.onOk(r.optString("event_id"))
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun sendPoll(
        s: Session,
        question: String,
        options: List<String>,
        maxSelections: Int,
        disclosed: Boolean,
        cb: ChatBackend.Callback<String>
    ) {
        val c = JSONObject()
        val q = JSONObject()
        q.put("text", question)
        c.put("question", q)
        val arr = JSONArray()
        for ((i, t) in options.withIndex()) {
            val o = JSONObject()
            o.put("id", "opt" + (i + 1))
            val tx = JSONObject()
            tx.put("text", t)
            o.put("text", tx)
            arr.put(o)
        }
        c.put("answers", arr)
        c.put("kind", if (disclosed) "m.poll.disclosed" else "m.poll.undisclosed")
        c.put("max_selections", maxSelections.coerceAtLeast(1))
        sendRelationEvent(s, "m.poll.start", c, cb)
    }

    override fun votePoll(
        s: Session,
        pollEventId: String,
        optionIds: List<String>,
        cb: ChatBackend.Callback<String>
    ) {
        val c = JSONObject()
        val rel = JSONObject()
        rel.put("rel_type", "m.reference")
        rel.put("event_id", pollEventId)
        c.put("m.relates_to", rel)
        val arr = JSONArray()
        for (id in optionIds) arr.put(id)
        c.put("answers", arr)
        sendRelationEvent(s, "m.poll.response", c, cb)
    }

    override fun endPoll(s: Session, pollEventId: String, cb: ChatBackend.Callback<String>) {
        val c = JSONObject()
        c.put("m.text", "投票已结束")
        val rel = JSONObject()
        rel.put("rel_type", "m.reference")
        rel.put("event_id", pollEventId)
        c.put("m.relates_to", rel)
        sendRelationEvent(s, "m.poll.end", c, cb)
        val target = core.db.byMsgId(acc.id, pollEventId)
        if (target != null) {
            try {
                val ex = JSONObject(target.extra)
                ex.put("closed", true)
                core.db.updateExtra(acc.id, pollEventId, ex.toString())
            } catch (_: Exception) {
            }
        }
    }

    override fun sendReaction(s: Session, targetEventId: String, key: String, cb: ChatBackend.Callback<String>) {
        val c = JSONObject()
        val rel = JSONObject()
        rel.put("rel_type", "m.annotation")
        rel.put("event_id", targetEventId)
        rel.put("key", key)
        c.put("m.relates_to", rel)
        val target = core.db.byMsgId(acc.id, targetEventId)
        if (target != null) {
            try {
                val ex = JSONObject(target.extra)
                val reactions = ex.optJSONObject("reactions") ?: JSONObject()
                val users = reactions.optJSONArray(key) ?: JSONArray()
                var has = false
                for (i in 0 until users.length()) if (users.optString(i) == acc.userId) has = true
                if (!has) users.put(acc.userId)
                reactions.put(key, users)
                ex.put("reactions", reactions)
                core.db.updateExtra(acc.id, targetEventId, ex.toString())
                core.dispatchMessages(acc.id, s.peerId)
            } catch (_: Exception) {
            }
        }
        sendRelationEvent(s, "m.reaction", c, object : ChatBackend.Callback<String> {
            override fun onOk(value: String) {
                if (target != null && value.isNotEmpty()) {
                    try {
                        val ex = JSONObject(target.extra)
                        val reactionEvents = ex.optJSONObject("reaction_events") ?: JSONObject()
                        val keyEvents = reactionEvents.optJSONObject(key) ?: JSONObject()
                        keyEvents.put(acc.userId, value)
                        reactionEvents.put(key, keyEvents)
                        ex.put("reaction_events", reactionEvents)
                        core.db.updateExtra(acc.id, targetEventId, ex.toString())
                    } catch (_: Exception) {
                    }
                }
                cb.onOk(value)
            }
            override fun onErr(message: String) { cb.onErr(message) }
        })
    }

    override fun removeReaction(s: Session, targetEventId: String, key: String, cb: ChatBackend.Callback<String>) {
        val target = core.db.byMsgId(acc.id, targetEventId)
        if (target == null) {
            cb.onErr("找不到要取消的消息")
            return
        }
        try {
            val ex = JSONObject(target.extra)
            val reactionEvents = ex.optJSONObject("reaction_events")
            val keyEvents = reactionEvents?.optJSONObject(key)
            val eventId = keyEvents?.optString(acc.userId).orEmpty()
            if (eventId.isEmpty()) {
                cb.onErr("没有找到自己的回应")
                return
            }
            io.execute {
                try {
                    val txn = "x" + System.currentTimeMillis()
                    raw("PUT", "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/redact/" + enc(eventId) + "/" + txn, JSONObject())
                    val reactions = ex.optJSONObject("reactions")
                    val users = reactions?.optJSONArray(key)
                    if (reactions != null && users != null) {
                        val out = JSONArray()
                        for (i in 0 until users.length()) {
                            val u = users.optString(i)
                            if (u != acc.userId) out.put(u)
                        }
                        if (out.length() == 0) reactions.remove(key) else reactions.put(key, out)
                        ex.put("reactions", reactions)
                    }
                    keyEvents?.remove(acc.userId)
                    ex.put("reaction_events", reactionEvents)
                    core.db.updateExtra(acc.id, targetEventId, ex.toString())
                    core.dispatchMessages(acc.id, s.peerId)
                    cb.onOk("")
                } catch (e: Exception) {
                    cb.onErr(msg(e))
                }
            }
        } catch (e: Exception) {
            cb.onErr("取消回应失败")
        }
    }

    /** 把「我」页保存的状态推给 Matrix；服务器只允许向共同房间的人暴露。 */
    private fun pushStatus(strict: Boolean = false) {
        val visibility = core.chatPrefs.statusVisibility(acc.id)
        val presence = core.chatPrefs.myPresence(acc.id)
        val text = core.chatPrefs.myStatus(acc.id)
        try {
            val body = JSONObject()
            // Matrix 只有 online/unavailable/offline 三种 presence，没有 XMPP 的 dnd。
            // 忙碌至少发 unavailable，不能继续发 online 让所有人以为你空闲。
            body.put(
                "presence",
                if (visibility == "none") "offline"
                else if (presence == "away" || presence == "busy" || presence == "dnd") "unavailable"
                else "online"
            )
            if (visibility != "none" && text.isNotEmpty()) body.put("status_msg", text)
            raw("PUT", "/_matrix/client/v3/presence/" + enc(acc.userId) + "/status", body)
            statusPushedAt = System.currentTimeMillis()
        } catch (e: Exception) {
            // 同步线程里失败不能影响收发消息；用户主动设置时把真实错误交回界面。
            if (strict) throw e
        }
    }

    override fun setStatus(presence: String, text: String, visibility: String, cb: ChatBackend.Callback<String>) {
        core.chatPrefs.setMyStatus(acc.id, presence, text, visibility)
        io.execute {
            try {
                pushStatus(true)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun fetchPresence(userId: String, peerId: String, cb: ChatBackend.Callback<Array<String>>) {
        io.execute {
            try {
                val r = raw("GET", "/_matrix/client/v3/presence/" + enc(userId) + "/status", null)
                val p = r.optString("presence")
                val st = when (p) {
                    "online" -> "online"
                    "unavailable" -> "away"
                    else -> "offline"
                }
                cb.onOk(arrayOf(st, r.optString("status_msg")))
            } catch (e: Exception) {
                val cached = core.db.memberPresence(acc.id, peerId, userId)
                if (cached != null) cb.onOk(cached) else cb.onErr("对方没有公开状态")
            }
        }
    }

    override fun sendLocation(s: Session, local: Msg) {
        io.execute {
            try {
                val ex = try { JSONObject(local.extra) } catch (_: Exception) { JSONObject() }
                val lat = ex.optDouble("lat", Double.NaN)
                val lon = ex.optDouble("lon", Double.NaN)
                if (lat.isNaN() || lon.isNaN()) {
                    core.db.markFailed(acc.id, local.localId)
                    core.dispatchMessages(acc.id, s.peerId)
                    return@execute
                }
                val body = JSONObject()
                body.put("msgtype", "m.location")
                body.put("body", (if (local.body.isEmpty()) ex.optString("name", "位置") else local.body) + "\ngeo:$lat,$lon")
                body.put("geo_uri", "geo:$lat,$lon")
                val meta = JSONObject()
                // Matrix 事件走 canonical JSON，浮点数会被 Synapse 直接拒绝：
                // “Bad JSON value: float (M_BAD_JSON)”。经纬度/精度必须用字符串，
                // 接收端 optDouble 能同时读字符串和数字。
                meta.put("lat", lat.toString())
                meta.put("lon", lon.toString())
                meta.put("name", ex.optString("name")); meta.put("address", ex.optString("address"))
                meta.put("accuracy", ex.optDouble("accuracy", 0.0).toString())
                if (ex.optBoolean("live", false)) {
                    meta.put("live", true); meta.put("liveId", ex.optString("liveId"))
                    meta.put("expiresAt", ex.optLong("expiresAt", 0L))
                }
                body.put("org.weavechat.location", meta)
                sendRoomContent(s, body, local, "m.location")
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("位置发送失败：" + msg(e))
            }
        }
    }

    override fun sendLiveLocation(
        s: Session, liveId: String, lat: Double, lon: Double, accuracy: Double,
        active: Boolean, expiresAt: Long, cb: ChatBackend.Callback<String>
    ) {
        io.execute {
            try {
                val content = JSONObject()
                content.put("live_id", liveId)
                content.put("active", active)
                // 同上：Matrix canonical JSON 不接受 float，必须序列化成字符串。
                content.put("lat", lat.toString())
                content.put("lon", lon.toString())
                content.put("accuracy", accuracy.toString())
                content.put("expires_at", expiresAt)
                var type = "org.weavechat.live_location"
                var send = content
                if (isEncryptedRoom(s.peerId)) {
                    val c = crypto ?: throw IOException("加密还没准备好")
                    send = c.encryptForRoom(s.peerId, content, type)
                    type = "m.room.encrypted"
                }
                val path = "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/send/" + enc(type) + "/" +
                    enc("live" + System.currentTimeMillis())
                raw("PUT", path, send)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun sendCard(s: Session, local: Msg) {
        io.execute {
            try {
                val body = JSONObject()
                body.put("msgtype", "m.text")
                body.put("body", local.body)
                val ex = try { JSONObject(local.extra) } catch (_: Exception) { JSONObject() }
                if (ex.optBoolean("card", false)) {
                    val card = JSONObject()
                    card.put("name", ex.optString("cardName"))
                    card.put("id", ex.optString("cardId"))
                    card.put("avatar", ex.optString("cardAvatar"))
                    body.put("org.weavechat.card", card)
                }
                sendRoomContent(s, body, local, "m.text")
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("名片发送失败：" + msg(e))
            }
        }
    }

    override fun sendEdit(s: Session, targetEventId: String, newBody: String, cb: ChatBackend.Callback<String>) {
        val c = JSONObject()
        c.put("msgtype", "m.text")
        c.put("body", "* " + newBody)
        val nc = JSONObject()
        nc.put("msgtype", "m.text")
        nc.put("body", newBody)
        c.put("m.new_content", nc)
        val rel = JSONObject()
        rel.put("rel_type", "m.replace")
        rel.put("event_id", targetEventId)
        c.put("m.relates_to", rel)
        val target = core.db.byMsgId(acc.id, targetEventId)
        if (target != null) {
            try {
                val ex = JSONObject(target.extra)
                ex.put("edited", true)
                ex.remove("html")
                core.db.updateBody(acc.id, targetEventId, newBody, ex.toString())
                core.dispatchMessages(acc.id, s.peerId)
            } catch (_: Exception) {
            }
        }
        sendRelationEvent(s, "m.room.message", c, cb)
    }

    override fun sendImage(s: Session, file: File, local: Msg) {
        io.execute {
            try {
                val bytes = readAllChecked(file)
                var mime = java.net.URLConnection.guessContentTypeFromName(file.name)
                if (mime == null || !mime.startsWith("image/")) mime = "image/jpeg"
                val o = BitmapFactory.Options()
                o.inJustDecodeBounds = true
                BitmapFactory.decodeFile(file.absolutePath, o)
                val info = JSONObject()
                info.put("mimetype", mime)
                info.put("size", bytes.size)
                if (o.outWidth > 0) {
                    info.put("w", o.outWidth)
                    info.put("h", o.outHeight)
                }
                val body = JSONObject()
                body.put("msgtype", "m.image")
                body.put("body", local.body.ifEmpty { file.name })
                body.put("filename", file.name)
                body.put("info", info)
                val ex = try { JSONObject(local.extra ?: "") } catch (_: Exception) { JSONObject() }
                if (ex.optBoolean("sticker", false)) {
                    // 动态贴纸必须随事件带上 animated/mime，否则对方只能解出 WebP 第一帧。
                    val st = JSONObject()
                    st.put("sticker", true)
                    st.put("animated", ex.optBoolean("animated", false))
                    st.put("asset", ex.optString("asset"))
                    st.put("mime", mime)
                    body.put("org.weavechat.sticker", st)
                }
                if (ex.optBoolean("bubbleImage", false)) {
                    // 气泡图片已经在图片本体里画好气泡和尾巴，接收端只按“裸图”显示。
                    val bb = JSONObject()
                    bb.put("key", ex.optString("bubbleKey"))
                    bb.put("text", ex.optString("text", local.body))
                    body.put("org.weavechat.bubble", bb)
                }
                val upload = "/_matrix/media/v3/upload?filename=" + Uri.encode(file.name)
                if (isEncryptedRoom(s.peerId)) {
                    // 加密房间：附件本体也用 AES-CTR 加密后再上传，密钥随事件一起被 Megolm 加密
                    val key = ByteArray(32)
                    val iv = ByteArray(16)
                    SecureRandom().nextBytes(key)
                    SecureRandom().nextBytes(iv)
                    val cipher = aesCtr(bytes, key, iv, Cipher.ENCRYPT_MODE)
                    val up = rawUpload(upload, cipher, "application/octet-stream").optString("content_uri")
                    val f = JSONObject()
                    f.put("url", up)
                    f.put("v", "v2")
                    f.put("iv", b64(iv))
                    val k = JSONObject()
                    k.put("alg", "AES-CTR")
                    k.put("kty", "oct")
                    k.put("key_ops", JSONArray().put("encrypt").put("decrypt"))
                    k.put("k", b64u(key))
                    k.put("ext", true)
                    f.put("key", k)
                    val h = JSONObject()
                    h.put("sha256", b64(MessageDigest.getInstance("SHA-256").digest(bytes)))
                    f.put("hashes", h)
                    body.put("file", f)
                } else {
                    val mxc = rawUpload(upload, bytes, mime).optString("content_uri")
                    body.put("url", mxc)
                }
                sendRoomContent(s, body, local, "m.image")
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("图片发送失败：" + msg(e))
            }
        }
    }

    override fun sendFile(s: Session, file: File, local: Msg) {
        io.execute {
            try {
                val bytes = readAllChecked(file)
                var mime = java.net.URLConnection.guessContentTypeFromName(file.name)
                if (mime == null) mime = "application/octet-stream"
                val info = JSONObject()
                info.put("mimetype", mime)
                info.put("size", bytes.size)
                val body = JSONObject()
                body.put("msgtype", "m.file")
                body.put("body", local.body.ifEmpty { file.name })
                body.put("filename", file.name)
                body.put("info", info)
                val upload = "/_matrix/media/v3/upload?filename=" + Uri.encode(file.name)
                if (isEncryptedRoom(s.peerId)) {
                    val key = ByteArray(32)
                    val iv = ByteArray(16)
                    SecureRandom().nextBytes(key)
                    SecureRandom().nextBytes(iv)
                    val cipher = aesCtr(bytes, key, iv, Cipher.ENCRYPT_MODE)
                    val up = rawUpload(upload, cipher, "application/octet-stream").optString("content_uri")
                    body.put("file", fileObj(up, bytes, key, iv))
                } else {
                    val mxc = rawUpload(upload, bytes, mime).optString("content_uri")
                    body.put("url", mxc)
                }
                sendRoomContent(s, body, local, "m.file")
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("文件发送失败：" + msg(e))
            }
        }
    }

    override fun sendVideo(s: Session, file: File, local: Msg) {
        io.execute {
            try {
                val bytes = readAllChecked(file)
                var mime = java.net.URLConnection.guessContentTypeFromName(file.name)
                if (mime == null || !mime.startsWith("video/")) mime = "video/mp4"
                val info = JSONObject()
                info.put("mimetype", mime)
                info.put("size", bytes.size)
                val body = JSONObject()
                body.put("msgtype", "m.video")
                body.put("body", local.body.ifEmpty { file.name })
                body.put("filename", file.name)
                body.put("info", info)
                val upload = "/_matrix/media/v3/upload?filename=" + Uri.encode(file.name)
                if (isEncryptedRoom(s.peerId)) {
                    val key = ByteArray(32)
                    val iv = ByteArray(16)
                    SecureRandom().nextBytes(key)
                    SecureRandom().nextBytes(iv)
                    val cipher = aesCtr(bytes, key, iv, Cipher.ENCRYPT_MODE)
                    val up = rawUpload(upload, cipher, "application/octet-stream").optString("content_uri")
                    body.put("file", fileObj(up, bytes, key, iv))
                } else {
                    val mxc = rawUpload(upload, bytes, mime).optString("content_uri")
                    body.put("url", mxc)
                }
                sendRoomContent(s, body, local, "m.video")
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("视频发送失败：" + msg(e))
            }
        }
    }

    override fun sendAudio(s: Session, file: File, local: Msg) {
        io.execute {
            try {
                val bytes = readAllChecked(file)
                var mime = java.net.URLConnection.guessContentTypeFromName(file.name)
                if (mime == null || !mime.startsWith("audio/")) mime = "audio/mp4"
                val info = JSONObject()
                info.put("mimetype", mime)
                info.put("size", bytes.size)
                val body = JSONObject()
                body.put("msgtype", "m.audio")
                body.put("body", local.body.ifEmpty { file.name })
                body.put("filename", file.name)
                val aex = try { JSONObject(local.extra ?: "") } catch (_: Exception) { JSONObject() }
                if (aex.optLong("duration", 0L) > 0) info.put("duration", aex.optLong("duration", 0L))
                body.put("info", info)
                val upload = "/_matrix/media/v3/upload?filename=" + Uri.encode(file.name)
                if (isEncryptedRoom(s.peerId)) {
                    val key = ByteArray(32)
                    val iv = ByteArray(16)
                    SecureRandom().nextBytes(key)
                    SecureRandom().nextBytes(iv)
                    val cipher = aesCtr(bytes, key, iv, Cipher.ENCRYPT_MODE)
                    val up = rawUpload(upload, cipher, "application/octet-stream").optString("content_uri")
                    body.put("file", fileObj(up, bytes, key, iv))
                } else {
                    val mxc = rawUpload(upload, bytes, mime).optString("content_uri")
                    body.put("url", mxc)
                }
                sendRoomContent(s, body, local, "m.audio")
            } catch (e: Exception) {
                core.db.markFailed(acc.id, local.localId)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("语音发送失败：" + msg(e))
            }
        }
    }

    override fun sendTyping(peerId: String, typing: Boolean) {
        io.execute {
            try {
                val b = JSONObject()
                b.put("typing", typing)
                b.put("timeout", 10000)
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(peerId) + "/typing/" + enc(acc.userId), b)
            } catch (_: Exception) {
            }
        }
    }

    override fun markRead(s: Session, eventId: String?) {
        if (!core.accounts.sendReadReceipts()) return
        io.execute {
            try {
                var eid = eventId
                if (eid.isNullOrEmpty()) {
                    val last = core.db.lastMessage(acc.id, s.peerId)
                    if (last == null || last.msgId.isEmpty()) return@execute
                    eid = last.msgId
                }
                val path = "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/receipt/m.read/" + enc(eid)
                raw("POST", path, JSONObject())
            } catch (_: Exception) {
            }
        }
    }

    override fun deleteMessage(s: Session, m: Msg) {
        io.execute {
            try {
                val eid = m.msgId
                if (eid.isEmpty()) {
                    core.db.deleteMessage(acc.id, m.id)
                    core.dispatchMessages(acc.id, s.peerId)
                    return@execute
                }
                val txn = "r" + System.currentTimeMillis()
                val body = JSONObject()
                body.put("reason", "")
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/redact/" + enc(eid) + "/" + txn, body)
                core.db.markRedacted(acc.id, eid)
                core.dispatchMessages(acc.id, s.peerId)
                core.toast("服务器已确认撤回")
            } catch (e: Exception) {
                core.toast("撤回失败：" + msg(e))
            }
        }
    }

    // ---------------- 设备验证（供 UI 调用） ----------------

    fun hasCrypto(): Boolean = crypto != null

    /** 所有登录设备（含其他客户端）。服务器需要有效的 access token。 */
    fun devices(cb: ChatBackend.Callback<JSONArray>) {
        io.execute {
            try {
                val r = raw("GET", "/_matrix/client/v3/devices", null)
                cb.onOk(r.optJSONArray("devices") ?: JSONArray())
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    /** MatrixRTC：服务器声明的通话传输（MSC4143）。 */
    fun rtcTransports(): JSONArray {
        val o = raw("GET", "/_matrix/client/unstable/org.matrix.msc4143/rtc/transports", null)
        return o.optJSONArray("rtc_transports") ?: JSONArray()
    }

    /** MatrixRTC：把自己的 OpenID token 交给 lk-jwt-service 换 LiveKit JWT。 */
    fun rtcOpenIdToken(): JSONObject =
        raw("POST", "/_matrix/client/v3/user/" + enc(acc.userId) + "/openid/request_token", JSONObject())

    private fun rtcStateKey(): String =
        "_" + acc.userId + "_" + acc.deviceId + "_m.call"

    fun rtcJoin(roomId: String, serviceUrl: String, cb: ChatBackend.Callback<String>) {
        Thread {
            try {
                val now = System.currentTimeMillis()
                val body = JSONObject()
                    .put("application", "m.call")
                    .put("call_id", "")
                    .put("device_id", acc.deviceId)
                    .put("scope", "m.room")
                    .put("created_ts", now)
                    .put("expires", 2 * 60 * 60 * 1000L)
                    .put("focus_active", JSONObject().put("type", "livekit").put("focus_selection", "multi_sfu"))
                    .put("foci_preferred", JSONArray().put(
                        JSONObject().put("type", "livekit").put("livekit_service_url", serviceUrl)
                    ))
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/" +
                    enc("org.matrix.msc3401.call.member") + "/" + enc(rtcStateKey()), body)
                cb.onOk("")
            } catch (e: Exception) { cb.onErr(e.message ?: "加入通话失败") }
        }.start()
    }

    fun rtcLeave(roomId: String, cb: ChatBackend.Callback<String>? = null) {
        Thread {
            try {
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/" +
                    enc("org.matrix.msc3401.call.member") + "/" + enc(rtcStateKey()), JSONObject())
                cb?.onOk("")
            } catch (e: Exception) { cb?.onErr(e.message ?: "离开通话失败") }
        }.start()
    }

    fun renameDevice(deviceId: String, displayName: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject().put("display_name", displayName.trim())
                raw("PUT", "/_matrix/client/v3/devices/" + enc(deviceId), b)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    /**
     * 删除另一台设备。Matrix 对删除设备要求 UIA；没有密码的 SSO 账号服务器会拒绝，
     * 这里把服务器的原始原因交回界面，不伪装成功。
     */
    fun deleteDevice(deviceId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject().put("auth", JSONObject().put("type", "m.login.dummy"))
                raw("DELETE", "/_matrix/client/v3/devices/" + enc(deviceId), b)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    fun requestDeviceVerification(userId: String, deviceId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val c = crypto ?: throw IOException("加密核心还没加载")
                val flow = c.requestVerification(userId, deviceId)
                cb.onOk(flow)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    /** 读取本机已保存的恢复密钥；null 表示还没创建。 */
    fun importRecoveryKey(raw: String, cb: ChatBackend.Callback<Array<String>>) {
        io.execute {
            try {
                val c = crypto ?: throw IOException("加密模块还没有初始化")
                cb.onOk(c.importRecoveryKey(raw))
            } catch (e: Exception) {
                cb.onErr(e.message ?: "导入失败")
            }
        }
    }

    fun recoveryInfo(cb: ChatBackend.Callback<Array<String>>) {        io.execute {
            try {
                val c = crypto ?: throw IOException("加密核心还没加载")
                val info = c.recoveryInfo()
                if (info == null) cb.onOk(emptyArray<String>()) else cb.onOk(info)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    /** 创建恢复密钥并启用服务器密钥备份。返回 [恢复密钥, 备份版本]。 */
    fun createRecoveryKey(cb: ChatBackend.Callback<Array<String>>) {
        io.execute {
            try {
                val c = crypto ?: throw IOException("加密核心还没加载")
                cb.onOk(c.createRecoveryKey())
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    /** 手动把房间密钥备份到服务器；返回是否已上传。 */
    fun backupNow(cb: ChatBackend.Callback<Boolean>) {
        io.execute {
            try {
                val c = crypto ?: throw IOException("加密核心还没加载")
                cb.onOk(c.backupNow())
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    /** 账号网页管理入口：优先已核对的服务器地址；未知服务器打开服务器主页，不跳到 Element 公共页。 */
    fun accountManagementUrl(): String {
        val known = ServerLinks.knownMatrix(acc.host())
        if (known != null && known.manage.isNotEmpty()) return known.manage
        // 未列出的服务器交给 webLinks() 在后台线程探测；绝不把官网首页冒充账号管理页。
        return ""
    }

    /** 已核对服务器的重置密码 / 重置账户入口；自定义服务器用 webLinks() 异步探测。 */
    fun resetAccountUrl(): String {
        val known = ServerLinks.knownMatrix(acc.host())
        if (known != null) {
            if (known.reset.isNotEmpty()) return known.reset
            if (known.manage.isNotEmpty()) return known.manage
        }
        // 自定义服务器的重置页要用 webLinks() 在后台线程探测；这里只返回已核对值，
        // 避免任何调用方在主线程直接发网络请求。
        return ""
    }

    /**
     * 探测这台服务器真正的网页登录 / 注册 / 账号管理 / 重置地址。
     * 已知服务器直接返回核对过的地址；未知服务器走 .well-known + MAS issuer + Element 探测。
     */
    fun webLinks(cb: ChatBackend.Callback<Array<String>>) {
        io.execute {
            try {
                val host = acc.host()
                val known = ServerLinks.knownMatrix(host)
                if (known != null) {
                    cb.onOk(arrayOf(known.login, known.register, known.manage, known.reset, known.note))
                    return@execute
                }
                val info = AuthDiscovery.matrix(acc.server)
                val note = if (info.accountUrl.isEmpty() && info.loginUrl.isEmpty()) {
                    if (info.note.isNotEmpty()) info.note
                    else "没有探测到这台服务器自己的网页入口"
                } else info.note
                cb.onOk(
                    arrayOf(
                        info.loginUrl,
                        info.registerUrl,
                        info.accountUrl,
                        info.resetUrl,
                        note
                    )
                )
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    /** 设备列表的验证标记。服务器 /devices 本身不带信任状态，要从加密库按用户查。 */
    fun deviceTrust(userId: String): Map<String, Boolean> = crypto?.deviceTrust(userId) ?: HashMap()

    fun verificationRequests(): List<Array<String>> = crypto?.verificationRequests() ?: ArrayList()

    fun acceptVerification(flowId: String): List<Int> = crypto?.acceptVerification(flowId) ?: ArrayList()

    fun sasDecimals(flowId: String): List<Int> = crypto?.sasDecimals(flowId) ?: ArrayList()

    fun confirmSas(flowId: String) {
        crypto?.confirmSas(flowId)
    }

    fun cancelVerification(flowId: String) {
        crypto?.cancelVerification(flowId)
    }

    override fun loadHistory(s: Session, limit: Int) {
        historyDone.remove(s.peerId)
        historyEnd.remove(s.peerId)
        fetchHistory(s, limit, null)
    }

    override fun loadMoreHistory(s: Session, limit: Int) {
        // 已经到底就不再重复请求，也不允许同一房间同时发两个翻页请求。
        if (historyDone.contains(s.peerId)) return
        fetchHistory(s, limit, historyEnd[s.peerId])
    }

    private fun fetchHistory(s: Session, limit: Int, from: String?) {
        if (!historyLoading.add(s.peerId)) return
        io.execute {
            loadRoomMeta(s)
            try {
                var path = "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/messages?dir=b&limit=" + limit
                if (!from.isNullOrEmpty()) path += "&from=" + enc(from)
                val r = raw("GET", path, null)
                val next = r.optString("end", "")
                if (next.isEmpty() || next == from) historyDone.add(s.peerId) else historyEnd[s.peerId] = next
                val chunk = r.optJSONArray("chunk") ?: return@execute
                val redacted = redactions(chunk)
                for (i in chunk.length() - 1 downTo 0) {
                    insertHistoryEvent(s, chunk.optJSONObject(i) ?: continue, redacted)
                }
                for ((id, r) in redacted) core.db.markRedacted(acc.id, id, r.reason, r.by)
                core.dispatchMessages(acc.id, s.peerId)
            } catch (_: Exception) {
            } finally {
                historyLoading.remove(s.peerId)
            }
        }
    }

    /** limited 同步缺口：从 prev_batch 往回翻，直到碰到本地已有的消息（最多 10 页）。 */
    private fun backfillGap(roomId: String, prevBatch: String) {
        if (!gapLoading.add(roomId)) return
        try {
            val s = core.db.session(acc.id, roomId) ?: return
            var from = prevBatch
            var pages = 0
            while (from.isNotEmpty() && pages < 10) {
                val path = "/_matrix/client/v3/rooms/" + enc(roomId) +
                    "/messages?dir=b&limit=50&from=" + enc(from)
                val r = raw("GET", path, null)
                val chunk = r.optJSONArray("chunk") ?: break
                val redacted = redactions(chunk)
                var reachedKnown = false
                for (i in 0 until chunk.length()) {
                    val ev = chunk.optJSONObject(i) ?: continue
                    val eid = ev.optString("event_id")
                    if (eid.isNotEmpty() && core.db.exists(acc.id, eid)) {
                        reachedKnown = true
                        continue
                    }
                    insertHistoryEvent(s, ev, redacted)
                }
                for ((id, r) in redacted) core.db.markRedacted(acc.id, id, r.reason, r.by)
                if (reachedKnown) break
                val next = r.optString("end", "")
                if (next.isEmpty() || next == from) break
                from = next
                pages++
            }
            core.dispatchMessages(acc.id, roomId)
        } catch (e: Exception) {
            throw IOException("补齐同步缺口失败：" + msg(e), e)
        } finally {
            gapLoading.remove(roomId)
        }
    }

    private data class Redaction(val reason: String, val by: String)

    private fun redactions(chunk: JSONArray): MutableMap<String, Redaction> {
        val out = HashMap<String, Redaction>()
        for (i in 0 until chunk.length()) {
            val ev = chunk.optJSONObject(i) ?: continue
            if ("m.room.redaction" != ev.optString("type")) continue
            val c = ev.optJSONObject("content") ?: continue
            val id = c.optString("redacts").ifEmpty {
                c.optJSONObject("m.relates_to")?.optString("event_id").orEmpty()
            }
            if (id.isEmpty()) continue
            val reason = c.optString("reason").ifEmpty {
                c.optJSONObject("m.relates_to")?.optString("reason").orEmpty()
            }
            out[id] = Redaction(reason, ev.optString("sender"))
        }
        return out
    }

    /** 历史消息入库：不通知、不改会话预览，只补本地记录。 */
    private fun insertHistoryEvent(s: Session, ev: JSONObject, redacted: Map<String, Redaction>) {
        var et = ev.optString("type")
        val eid = ev.optString("event_id")
        if (eid.isEmpty() || redacted.containsKey(eid)) return
        if (!isRenderable(et)) return
        if (core.db.exists(acc.id, eid)) return
        val evTs = ev.optLong("origin_server_ts")
        // 清除本机记录后重新打开房间会补拉历史；必须挡掉清除时间点之前的消息，
        // 否则用户会看到“清了又回来”，尤其是旧的未加密/无法解密提示。
        if (evTs > 0 && evTs <= core.chatPrefs.clearedAt(acc.id, s.peerId)) return
        var c = ev.optJSONObject("content") ?: return
        val wasEnc = "m.room.encrypted" == et
        if (wasEnc) {
            val clear = crypto?.decrypt(ev, s.peerId)
            if (clear != null) {
                et = clear.optString("type")
                c = clear.optJSONObject("content") ?: return
            } else {
                et = ""
            }
        }
        val sender = ev.optString("sender")
        val m = Msg()
        m.accountId = acc.id
        m.peerId = s.peerId
        m.msgId = eid
        m.senderId = sender
        m.senderName = senderName(s.peerId, sender)
        m.ts = ev.optLong("origin_server_ts")
        m.outgoing = sender == acc.userId
        val mt = c.optString("msgtype")
        if (wasEnc && "" == et) {
            m.kind = "notice"
            m.body = undecryptableText()
        } else if (et.contains("poll.")) {
            if (!fillPoll(m, et, c)) return
        } else if ("m.sticker" == et) {
            fillFromContent(m, "m.image", c, m.senderName)
            if (m.body.isEmpty()) m.body = "贴纸"
        } else if ("m.location" == et || "m.beacon" == et || "org.matrix.msc3488.beacon" == et) {
            fillFromContent(m, "m.location", c, m.senderName)
        } else {
            fillFromContent(m, mt, c, m.senderName)
        }
        if (m.kind == "skip") return
        core.db.insert(m)
        eventTs[s.peerId + "|" + eid] = m.ts
    }

    /** 打开房间时补一次状态：名字、头像、成员、是否加密。懒加载成员时 sync 里可能没有这些。 */
    private fun loadRoomMeta(s: Session?) {
        if (s == null) return
        loadDirectRooms()
        try {
            val st = rawArray("GET", "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/state", null) ?: return
            applyStateEvents(s.peerId, st, s)
            var changed = false
            val nm = displayName(s.peerId)
            if (nm.isNotEmpty() && nm != s.name) {
                s.name = nm
                changed = true
            }
            val av = avatarOf(s.peerId)
            if (av != null && av != s.avatar) {
                s.avatar = av
                changed = true
            }
            val kd = kindOf(s.peerId)
            // 已判为 dm 的房间允许纠正成 group；已判为 group 的房间也允许
            // 在发现 m.direct/is_direct 后纠正成 dm，但必须两个方向都写回。
            if (kd.isNotEmpty() && kd != s.kind) {
                s.kind = kd
                changed = true
            }
            if (encryptedRooms.contains(s.peerId) && !s.extra.contains("e2ee")) {
                s.extra = if (s.extra.isEmpty()) "e2ee" else s.extra + ",e2ee"
                changed = true
            }
            if (changed) {
                core.db.upsertSession(s)
                core.refreshSessions()
            }
            rememberDmPeer(s.peerId)
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- 房间与搜索

    override fun joinRoom(idOrAlias: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val id = idOrAlias.trim()
                val path: String
                if (id.startsWith("#") || id.startsWith("!")) {
                    val alias = enc(id)
                    val domain = id.substringAfter(':', "").substringBefore(':').ifEmpty { acc.host() }
                    path = "/_matrix/client/v3/join/" + alias + "?server_name=" + enc(domain)
                } else if (id.contains(":") && !id.startsWith("@")) {
                    path = "/_matrix/client/v3/join/" + enc("#" + id)
                } else {
                    cb.onErr("请输入房间地址，如 #room:server.org 或 !id:server.org")
                    return@execute
                }
                val r = try {
                    raw("POST", path, JSONObject())
                } catch (joinError: Exception) {
                    // 公开房间直接加入；knock / restricted 房间会 403，改走 /knock 提交申请。
                    // 不能一律当成“进不去”，也不能把申请当成已加入。
                    try {
                        // /rooms/{roomId}/knock 只认房间 ID；用户搜的是别名时先解析。
                        var knockId = id
                        if (id.startsWith("#")) {
                            try {
                                val dir = raw("GET", "/_matrix/client/v3/directory/room/" + enc(id), null)
                                val rid = dir.optString("room_id", "")
                                if (rid.isNotEmpty()) knockId = rid
                            } catch (_: Exception) {
                            }
                        }
                        raw(
                            "POST",
                            "/_matrix/client/v3/rooms/" + enc(knockId) + "/knock",
                            JSONObject()
                        )
                        cb.onOk("knock:" + id)
                        return@execute
                    } catch (_: Exception) {
                        throw joinError
                    }
                }
                val roomId = r.optString("room_id")
                core.ensureSession(acc.id, roomId, shortId(roomId), "group")
                cb.onOk(roomId)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun searchPublicRooms(q: String, cb: ChatBackend.Callback<List<RoomInfo>>) {
        io.execute {
            try {
                val body = JSONObject()
                body.put("limit", 30)
                val filter = JSONObject()
                filter.put("generic_search_term", q)
                body.put("filter", filter)
                val r = raw("POST", "/_matrix/client/v3/publicRooms", body)
                val list = ArrayList<RoomInfo>()
                val chunk = r.optJSONArray("chunk")
                if (chunk != null) {
                    for (i in 0 until chunk.length()) {
                        val o = chunk.optJSONObject(i) ?: continue
                        val ri = RoomInfo()
                        ri.id = o.optString("room_id")
                        ri.name = o.optString("name", o.optString("canonical_alias", ri.id))
                        ri.topic = o.optString("topic")
                        ri.avatar = o.optString("avatar_url")
                        ri.members = o.optInt("num_joined_members")
                        // 公共目录里有的房间是 public，有的要 knock 申请，有的是 restricted/invite。
                        // 不读 join_rule 就会把“需要批准”的房间当成直接可进。
                        ri.joinRule = o.optString("join_rule", "")
                        list.add(ri)
                    }
                }
                cb.onOk(list)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun searchUsers(q: String, cb: ChatBackend.Callback<List<UserInfo>>) {
        io.execute {
            try {
                val body = JSONObject()
                body.put("search_term", q)
                body.put("limit", 20)
                val r = raw("POST", "/_matrix/client/v3/user_directory/search", body)
                val list = ArrayList<UserInfo>()
                val results = r.optJSONArray("results")
                if (results != null) {
                    for (i in 0 until results.length()) {
                        val o = results.optJSONObject(i) ?: continue
                        val u = UserInfo()
                        u.id = o.optString("user_id")
                        u.name = o.optString("display_name", localpart(u.id))
                        u.avatar = o.optString("avatar_url")
                        list.add(u)
                    }
                }
                if (list.isEmpty() && Addr.validMatrixId(q)) {
                    // 服务器目录搜不到中文显示名时，只要用户输的是完整合法 ID，也允许直接开会话
                    val u = UserInfo()
                    u.id = q
                    u.name = localpart(q)
                    list.add(u)
                }
                cb.onOk(list)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun addContact(userId: String, cb: ChatBackend.Callback<String>) {
        val peer = userId.trim()
        // 先复用已经存在的私聊房间。之前每次都 createRoom，搜索结果点一次就多一个
        // 同用户的会话；两条都能聊，但列表里看起来像两个不同的人。
        val existing = core.findDmSession(acc.id, peer)
        if (existing != null && existing.joined) {
            cb.onOk(existing.peerId)
            return
        }
        io.execute {
            try {
                val body = JSONObject()
                body.put("preset", "trusted_private_chat")
                body.put("is_direct", true)
                val invite = JSONArray()
                invite.put(peer)
                body.put("invite", invite)
                val r = raw("POST", "/_matrix/client/v3/createRoom", body)
                val roomId = r.optString("room_id")
                directRooms.add(roomId)
                val s = core.ensureSession(acc.id, roomId, localpart(peer), "dm")
                // 把真实对端 ID 记进 extra，列表刷新/重启后还能按 @user:server 找回这条私聊。
                val tag = "peer:" + peer
                if (!s.extra.contains(tag)) {
                    s.extra = if (s.extra.isEmpty()) tag else s.extra + "," + tag
                }
                memberMap(roomId)[peer] = arrayOf(localpart(peer), "")
                memberMap(roomId)[acc.userId] = arrayOf(acc.shortName(), "")
                core.db.upsertSession(s)
                cb.onOk(roomId)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun inviteToRoom(roomId: String, userId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val body = JSONObject()
                body.put("user_id", userId)
                raw("POST", "/_matrix/client/v3/rooms/" + enc(roomId) + "/invite", body)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun removeContact(userId: String, cb: ChatBackend.Callback<String>) {
        cb.onOk("")
    }

    override fun acceptInvite(roomId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            // 邀请里的房间 ID 有时只有本地部分/域名解析不到；/join/{roomIdOrAlias}
            // 允许带 server_name，比 /rooms/{id}/join 更容易救回跨服务器房间。
            val domain = roomId.substringAfter(':', "").substringBefore(':').ifEmpty { acc.host() }
            val joinPath = "/_matrix/client/v3/join/" + enc(roomId) +
                "?server_name=" + enc(domain)
            var joinError: Exception? = null
            try {
                // 直接 join 成功：立刻落库并让界面消失，不依赖下一次 sync。
                val r = quick("POST", joinPath, JSONObject())
                val realId = r.optString("room_id").ifEmpty { roomId }
                var s = core.db.session(acc.id, realId) ?: core.db.session(acc.id, roomId)
                if (s == null) s = core.ensureSession(acc.id, realId, displayName(realId), "group")
                s.joined = true
                core.db.upsertSession(s)
                core.refreshSessions()
                cb.onOk(realId)
                return@execute
            } catch (e: Exception) {
                joinError = e
            }
            // join 失败不一定是“不能进”：申请制房间会返回 403，需要再试 knock。
            // 只有 knock 也失败才把 join 的原始错误交给界面，错误文案才不会误导。
            try {
                quick("POST", "/_matrix/client/v3/rooms/" + enc(roomId) + "/knock", JSONObject())
                var s = core.db.session(acc.id, roomId)
                if (s == null) s = core.ensureSession(acc.id, roomId, displayName(roomId), "group")
                // knock 只是提交申请，不能把 joined 设成 true，否则会假装已经进群。
                s.joined = false
                core.db.upsertSession(s)
                core.refreshSessions()
                cb.onOk("knock:" + roomId)
            } catch (knockError: Exception) {
                val je = joinError
                val joinText = je?.message.orEmpty()
                val knockText = knockError.message.orEmpty()
                cb.onErr(
                    if (joinText.contains("403") || joinText.contains("不允许") || joinText.contains("forbidden")) {
                        "服务器不允许直接加入，申请也被拒绝：$knockText"
                    } else {
                        "$joinText；申请加入也失败：$knockText"
                    }
                )
            }
        }
    }

    /** 加入房间专用：最多等 15 秒，超时明确报错，不会让按钮看起来“没反应”。 */
    private fun quick(method: String, pathAndQuery: String, body: JSONObject?): JSONObject {
        val url = (baseUrl() + pathAndQuery).toHttpUrlOrNull() ?: throw IOException("服务器地址无效")
        val rb = Request.Builder().url(url).header("Authorization", "Bearer " + token())
        val reqBody = body?.toString()?.toRequestBody(JSON)
        when (method) {
            "GET" -> rb.get()
            "PUT" -> rb.put(reqBody ?: "{}".toRequestBody(JSON))
            "POST" -> rb.post(reqBody ?: "{}".toRequestBody(JSON))
            else -> rb.method(method, reqBody)
        }
        val resp = quickHttp.newCall(rb.build()).execute()
        val text = resp.body?.string() ?: ""
        if (!resp.isSuccessful) throw IOException(errText(resp.code, text))
        return if (text.isEmpty()) JSONObject() else JSONObject(text)
    }

    override fun myPower(peerId: String): Int {
        val direct = myPowers[peerId]
        if (direct != null) return direct
        return if (roomCreators[peerId] == acc.userId) 100 else 0
    }

    override fun kickUser(roomId: String, userId: String, reason: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject()
                b.put("user_id", userId)
                if (reason.isNotEmpty()) b.put("reason", reason)
                raw("POST", "/_matrix/client/v3/rooms/" + enc(roomId) + "/kick", b)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun banUser(roomId: String, userId: String, reason: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject()
                b.put("user_id", userId)
                if (reason.isNotEmpty()) b.put("reason", reason)
                raw("POST", "/_matrix/client/v3/rooms/" + enc(roomId) + "/ban", b)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun unbanUser(roomId: String, userId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject()
                b.put("user_id", userId)
                raw("POST", "/_matrix/client/v3/rooms/" + enc(roomId) + "/unban", b)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun setRoomMute(roomId: String, muted: Boolean, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val pl = raw("GET", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.power_levels/", null)
                val events = pl.optJSONObject("events") ?: JSONObject()
                events.put("m.room.message", if (muted) 50 else 0)
                pl.put("events", events)
                if (muted) pl.put("events_default", 50) else pl.put("events_default", 0)
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.power_levels/", pl)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun setRoomName(roomId: String, name: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject().put("name", name)
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.name/", b)
                roomNames[roomId] = name
                val s = core.db.session(acc.id, roomId)
                if (s != null) {
                    s.name = name
                    core.db.upsertSession(s)
                }
                core.refreshSessions()
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun setRoomTopic(roomId: String, topic: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject().put("topic", topic)
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.topic/", b)
                roomTopics[roomId] = topic
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun upgradeRoom(roomId: String, newVersion: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject().put("new_version", newVersion)
                val r = raw("POST", "/_matrix/client/v3/rooms/" + enc(roomId) + "/upgrade", b)
                val replacement = r.optString("replacement_room")
                if (replacement.isEmpty()) {
                    cb.onErr("服务器没有返回新房间")
                    return@execute
                }
                try { raw("POST", "/_matrix/client/v3/rooms/" + enc(replacement) + "/join", JSONObject()) } catch (_: Exception) {}
                val old = core.db.session(acc.id, roomId)
                if (old != null) {
                    val ns = core.ensureSession(acc.id, replacement, old.name, "group")
                    ns.joined = true
                    core.db.upsertSession(ns)
                }
                core.refreshSessions()
                cb.onOk(replacement)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun setRoomAvatar(roomId: String, file: File, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val bytes = readAllChecked(file)
                val mime = java.net.URLConnection.guessContentTypeFromName(file.name) ?: "image/jpeg"
                val mxc = rawUpload(
                    "/_matrix/media/v3/upload?filename=" + Uri.encode(file.name),
                    bytes, mime
                ).optString("content_uri")
                val b = JSONObject().put("url", mxc)
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.avatar/", b)
                val s = core.db.session(acc.id, roomId)
                if (s != null) {
                    s.avatar = mxc
                    core.db.upsertSession(s)
                    core.refreshSessions()
                }
                cb.onOk(mxc)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun setRoomAcl(roomId: String, allow: List<String>, deny: List<String>, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject()
                val a = JSONArray()
                for (v in allow) if (v.isNotBlank()) a.put(v.trim())
                val d = JSONArray()
                for (v in deny) if (v.isNotBlank()) d.put(v.trim())
                b.put("allow", a)
                b.put("deny", d)
                b.put("allow_ip_literals", false)
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.server_acl/", b)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun pinnedEvents(roomId: String, cb: ChatBackend.Callback<List<String>>) {
        io.execute {
            try {
                val r = raw("GET", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.pinned_events/", null)
                val arr = r.optJSONArray("events") ?: JSONArray()
                val out = ArrayList<String>()
                for (i in 0 until arr.length()) out.add(arr.optString(i))
                cb.onOk(out)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun setPinned(roomId: String, eventId: String, pin: Boolean, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val r = try {
                    raw("GET", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.pinned_events/", null)
                } catch (_: Exception) {
                    JSONObject()
                }
                val arr = r.optJSONArray("events") ?: JSONArray()
                val out = JSONArray()
                var found = false
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i)
                    if (id == eventId) { found = true; if (pin) out.put(id) } else out.put(id)
                }
                if (pin && !found) out.put(eventId)
                val b = JSONObject().put("events", out)
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.pinned_events/", b)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun setRoomJoinRule(roomId: String, rule: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject().put("join_rule", rule)
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.join_rules/", b)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun setRoomHistory(roomId: String, visibility: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject().put("history_visibility", visibility)
                raw("PUT", "/_matrix/client/v3/rooms/" + enc(roomId) + "/state/m.room.history_visibility/", b)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun leaveRoom(peerId: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                raw("POST", "/_matrix/client/v3/rooms/" + enc(peerId) + "/leave", JSONObject())
                core.db.deleteSession(acc.id, peerId)
                core.refreshSessions()
                cb.onOk(peerId)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun updateProfile(displayName: String, avatar: File?, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                if (displayName.isNotEmpty()) {
                    val b = JSONObject()
                    b.put("displayname", displayName)
                    raw("PUT", "/_matrix/client/v3/profile/" + enc(acc.userId) + "/displayname", b)
                    acc.displayName = displayName
                }
                if (avatar != null && avatar.exists()) {
                    val bytes = readAllChecked(avatar)
                    val mime = java.net.URLConnection.guessContentTypeFromName(avatar.name) ?: "image/jpeg"
                    val mxc = rawUpload(
                        "/_matrix/media/v3/upload?filename=" + Uri.encode(avatar.name),
                        bytes, mime
                    ).optString("content_uri")
                    val b = JSONObject()
                    b.put("avatar_url", mxc)
                    raw("PUT", "/_matrix/client/v3/profile/" + enc(acc.userId) + "/avatar_url", b)
                    acc.avatarUrl = mxc
                }
                core.accounts.save(acc)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    /**
     * Matrix 没有“群昵称”这个独立字段；房间内显示名就是本账号在这个房间的
     * m.room.member 状态事件里的 displayname，和账号全局资料分开。
     */
    override fun setRoomNickname(roomId: String, nickname: String, cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val path = "/_matrix/client/v3/rooms/" + enc(roomId) +
                    "/state/m.room.member/" + enc(acc.userId)
                // 先取当前成员事件再改：只 PUT displayname 会把头像、成员状态等字段覆盖掉。
                val b = try { raw("GET", path, null) } catch (_: Exception) { JSONObject() }
                if (b.optString("membership").isEmpty()) b.put("membership", "join")
                b.put("displayname", nickname.trim())
                raw("PUT", path, b)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun clearAvatar(cb: ChatBackend.Callback<String>) {
        io.execute {
            try {
                val b = JSONObject()
                b.put("avatar_url", "")
                raw("PUT", "/_matrix/client/v3/profile/" + enc(acc.userId) + "/avatar_url", b)
                acc.avatarUrl = ""
                core.accounts.save(acc)
                cb.onOk("")
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    /**
     * 取房间成员。三件事一起改：
     * 1. joined_members 只请求一次并缓存 60 秒，加密和界面共用；
     * 2. 创建者、权限表并行请求，且最多等 1.5 秒，不再让名单被这两个附属请求拖住；
     * 3. 先拿到成员就回调，界面立刻能显示，不再等三个接口串行跑完。
     */
    private fun fetchJoined(roomId: String): JSONObject? {
        synchronized(joinedLock) {
            val c = joinedCache[roomId]
            if (c != null && System.currentTimeMillis() - c.first < 60_000L) return c.second
        }
        val r = raw("GET", "/_matrix/client/v3/rooms/" + enc(roomId) + "/joined_members", null)
        val joined = r.optJSONObject("joined") ?: return null
        synchronized(joinedLock) { joinedCache[roomId] = System.currentTimeMillis() to joined }
        return joined
    }

    override fun members(peerId: String, cb: ChatBackend.Callback<List<UserInfo>>) {
        io.execute {
            try {
                val creatorRef = java.util.concurrent.atomic.AtomicReference("")
                val powerRef = java.util.concurrent.atomic.AtomicReference(HashMap<String, Int>())
                val createThread = Thread {
                    try {
                        val create = raw(
                            "GET", "/_matrix/client/v3/rooms/" + enc(peerId) + "/state/m.room.create", null
                        )
                        creatorRef.set(create.optString("creator", ""))
                    } catch (_: Exception) {
                    }
                }
                val powerThread = Thread {
                    try {
                        val pl = raw(
                            "GET", "/_matrix/client/v3/rooms/" + enc(peerId) + "/state/m.room.power_levels", null
                        )
                        val users = pl.optJSONObject("users")
                        val out = HashMap<String, Int>()
                        if (users != null) for (uid in keys(users)) out[uid] = users.optInt(uid, 0)
                        powerRef.set(out)
                    } catch (_: Exception) {
                    }
                }
                createThread.isDaemon = true
                powerThread.isDaemon = true
                createThread.start()
                powerThread.start()

                val joined = fetchJoined(peerId) ?: throw IOException("没有取到成员名单")
                // 附属信息慢就先用空角色显示，不能为了“创建者/管理员”标签让整张名单等几秒。
                try { createThread.join(1500) } catch (_: InterruptedException) {}
                try { powerThread.join(1500) } catch (_: InterruptedException) {}
                val creator = creatorRef.get()
                val power = powerRef.get()
                val list = ArrayList<UserInfo>()
                val dm = core.db.session(acc.id, peerId)
                for (uid in keys(joined)) {
                    val o = joined.optJSONObject(uid)
                    val u = UserInfo()
                    u.id = uid
                    u.name = if (o == null) localpart(uid) else o.optString("display_name", localpart(uid))
                    u.avatar = if (o == null) "" else o.optString("avatar_url")
                    u.friend = uid == acc.userId
                    u.power = power[uid] ?: 0
                    u.creator = creator.isNotEmpty() && creator == uid
                    u.admin = u.creator || u.power >= 50
                    list.add(u)
                    if (dm != null && !dm.isGroup() && uid != acc.userId) {
                        val tag = "peer:$uid"
                        if (!dm.extra.contains(tag)) {
                            dm.extra = if (dm.extra.isEmpty()) tag else dm.extra + "," + tag
                            core.db.upsertSession(dm)
                            core.refreshSessions()
                        }
                    }
                }
                cb.onOk(list)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    /** 只把 token 发给自己配置的 homeserver；第三方图片/文件地址一律不带。 */
    private fun sameServer(raw: String): Boolean {
        val u = raw.toHttpUrlOrNull() ?: return false
        val b = baseUrl().toHttpUrlOrNull() ?: return false
        return u.scheme == b.scheme && u.host == b.host && u.port == b.port
    }

    override fun openMedia(url: String): InputStream {
        if (url.isEmpty()) throw IOException("空地址")
        var key = ""
        var iv = ""
        var sha = ""
        var mediaUrl = url
        val bar = mediaUrl.indexOf('|')
        if (bar > 0) {
            val meta = mediaUrl.substring(bar + 1)
            mediaUrl = mediaUrl.substring(0, bar)
            for (kv in meta.split("\\|")) {
                val eq = kv.indexOf('=')
                if (eq <= 0) continue
                val k = kv.substring(0, eq)
                val v = kv.substring(eq + 1)
                if ("k" == k) key = v
                else if ("iv" == k) iv = v
                else if ("sha" == k) sha = v
            }
        }
        val candidates = ArrayList<String>()
        if (mediaUrl.startsWith("mxc://")) {
            val rest = mediaUrl.substring(6)
            val slash = rest.indexOf('/')
            if (slash < 0) throw IOException("bad mxc")
            val server = rest.substring(0, slash)
            val id = rest.substring(slash + 1)
            // Matrix 1.11 起很多服务器只接受认证媒体接口；旧服务器只有 media/v3/r0。
            // 三个都试，避免同样一张图在 Element 能看、织语却 404。
            candidates.add(baseUrl() + "/_matrix/client/v1/media/download/" + server + "/" + id)
            candidates.add(baseUrl() + "/_matrix/media/v3/download/" + server + "/" + id + "?allow_redirect=true")
            candidates.add(baseUrl() + "/_matrix/media/r0/download/" + server + "/" + id + "?allow_redirect=true")
        } else {
            candidates.add(mediaUrl)
        }
        var resp: okhttp3.Response? = null
        var lastCode = 0
        for (u in candidates) {
            // 登录凭证只发给自己的 homeserver。聊天里的普通网址可能指向任何网站，
            // 以前对它们也带 Authorization，等于把 token 泄露给第三方。
            val own = sameServer(u)
            val rb = Request.Builder().url(u).header("User-Agent", "WeaveChat/2.5.6")
            if (own) rb.header("Authorization", "Bearer " + token())
            val req = rb.build()
            val r = mediaHttp.newCall(req).execute()
            if (r.isSuccessful) {
                resp = r
                break
            }
            lastCode = r.code
            r.close()
        }
        val response = resp ?: throw IOException("附件下载失败 " + lastCode)
        val b = response.body ?: run {
            response.close()
            throw IOException("服务器返回了空内容")
        }
        if (b.contentLength() == 0L) {
            response.close()
            throw IOException("服务器返回了空内容")
        }
        if (key.isEmpty() || iv.isEmpty()) return b.byteStream()
        // 大附件不能先整体读进 byte[] 再解密，否则几十 MB 的文件会直接 OOM。
        // 超过 8 MB 改成流式 AES-CTR；这种情况不再做整文件 SHA 校验。
        if (b.contentLength() > 8L * 1024 * 1024) {
            val c = Cipher.getInstance("AES/CTR/NoPadding")
            c.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(b64d(key), "AES"),
                IvParameterSpec(b64d(iv))
            )
            return CipherInputStream(b.byteStream(), c)
        }
        try {
            val cipher = b.bytes()
            val plain = aesCtr(cipher, b64d(key), b64d(iv))
            if (sha.isNotEmpty()) {
                val got = b64(MessageDigest.getInstance("SHA-256").digest(plain))
                if (got != sha) throw IOException("附件校验失败")
            }
            return ByteArrayInputStream(plain)
        } finally {
            resp.close()
        }
    }

    override fun supportsRoomCreation(): Boolean = true

    override fun createRoom(
        name: String,
        topic: String,
        public: Boolean,
        encrypted: Boolean,
        joinRule: String,
        history: String,
        cb: ChatBackend.Callback<String>
    ) {
        io.execute {
            try {
                val b = JSONObject()
                b.put("name", name)
                if (topic.isNotEmpty()) b.put("topic", topic)
                b.put("preset", if (public) "public_chat" else "private_chat")
                b.put("visibility", if (public) "public" else "private")
                if (public) {
                    val alias = "weave-" + System.currentTimeMillis().toString(36)
                    b.put("room_alias_name", alias)
                }
                val init = JSONArray()
                val jr = JSONObject()
                jr.put("type", "m.room.join_rules")
                jr.put("state_key", "")
                val jrc = JSONObject()
                jrc.put("join_rule", joinRule)
                jr.put("content", jrc)
                init.put(jr)
                val hv = JSONObject()
                hv.put("type", "m.room.history_visibility")
                hv.put("state_key", "")
                val hvc = JSONObject()
                hvc.put("history_visibility", history)
                hv.put("content", hvc)
                init.put(hv)
                if (encrypted) {
                    val enc = JSONObject()
                    enc.put("type", "m.room.encryption")
                    enc.put("state_key", "")
                    val ec = JSONObject()
                    ec.put("algorithm", "m.megolm.v1.aes-sha2")
                    enc.put("content", ec)
                    init.put(enc)
                }
                b.put("initial_state", init)
                val r = raw("POST", "/_matrix/client/v3/createRoom", b)
                val roomId = r.optString("room_id")
                if (roomId.isEmpty()) throw IOException("服务器没有返回房间 ID")
                if (encrypted) encryptedRooms.add(roomId)
                core.ensureSession(acc.id, roomId, name, "group")
                core.refreshSessions()
                cb.onOk(roomId)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    override fun topicOf(peerId: String): String = roomTopics[peerId].orEmpty()
    override fun joinRuleOf(peerId: String): String = roomJoinRules[peerId].orEmpty()
    override fun historyVisibilityOf(peerId: String): String = roomHistory[peerId].orEmpty()
    override fun isEncrypted(peerId: String): Boolean = isEncryptedRoom(peerId)

    override fun enrichSession(s: Session, cb: ChatBackend.Callback<Session>) {
        enrichSessionNow(s, cb, false)
    }

    /** 头像地址在但图片一直加载失败时强制重新查一次房间/成员头像，修掉永远停在 # 的情况。 */
    fun refreshSessionAvatar(s: Session, cb: ChatBackend.Callback<Session>) {
        enrichSessionNow(s, cb, true)
    }

    private fun enrichSessionNow(s: Session, cb: ChatBackend.Callback<Session>, force: Boolean) {
        io.execute {
            loadRoomMeta(s)
            if (!force && s.avatar.isNotEmpty()) {
                cb.onOk(s)
                return@execute
            }
            try {
                // 先看房间自己的头像（群/频道），没有再退到成员头像（私聊）
                try {
                    val ra = raw(
                        "GET", "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/state/m.room.avatar", null
                    )
                    val ru = ra.optString("url")
                    if (ru.isNotEmpty()) {
                        s.avatar = ru
                        core.db.upsertSession(s)
                        cb.onOk(s)
                        return@execute
                    }
                } catch (_: Exception) {
                }
                val r = raw("GET", "/_matrix/client/v3/rooms/" + enc(s.peerId) + "/joined_members", null)
                val joined = r.optJSONObject("joined") ?: return@execute
                var av = ""
                var n = 0
                val it = joined.keys()
                while (it.hasNext()) {
                    val uid = it.next()
                    val m = joined.optJSONObject(uid) ?: continue
                    n++
                    val a = m.optString("avatar_url")
                    if (uid == acc.userId) continue
                    if (av.isEmpty() && a.isNotEmpty()) av = a
                    if (s.name.isEmpty() || s.name == s.peerId) {
                        val dn = m.optString("display_name")
                        if (dn.isNotEmpty()) s.name = dn
                    }
                }
                if (n > 2) s.kind = "group"
                if (av.isNotEmpty()) s.avatar = av
                core.db.upsertSession(s)
                cb.onOk(s)
            } catch (e: Exception) {
                cb.onErr(msg(e))
            }
        }
    }

    internal fun crypto(): MatrixCrypto? = crypto

    /** 房间成员（含自己），用于把 Megolm 会话分发给每个人的设备。 */
    fun memberIds(roomId: String): MutableList<String> {
        var m: MutableMap<String, Array<String>>? = null
        // 加密必须发给房间里的每一个人；这里不省这次请求，避免懒加载成员不全导致别人解不开
        try {
            val joined = fetchJoined(roomId)
            if (joined != null) {
                val fresh = HashMap<String, Array<String>>()
                val it = joined.keys()
                while (it.hasNext()) {
                    val uid = it.next()
                    val u = joined.optJSONObject(uid)
                    fresh[uid] = arrayOf(
                        u?.optString("display_name") ?: "",
                        u?.optString("avatar_url") ?: ""
                    )
                }
                members[roomId] = fresh
                m = fresh
            }
        } catch (_: Exception) {
            m = members[roomId]
        }
        val out = ArrayList<String>()
        if (m != null) out.addAll(m.keys)
        return out
    }

    fun cryptoError(): String = cryptoError

    /** 密钥上传/请求错误；为空表示链路没有报错。 */
    fun cryptoWarning(): String = crypto?.requestError() ?: ""

    /** 加密机当前状态（含最近一次密钥请求/解密错误），给界面和诊断页用。 */
    fun cryptoStatus(): String {
        val c = crypto ?: return cryptoError
        return try {
            c.status()
        } catch (t: Throwable) {
            t.message ?: ""
        }
    }

    /** 加密机按账号初始化一次；device_id 必须是当前 access token 绑定的那个。 */
    /** 给“加密诊断”里的手动重建按钮用。 */
    fun resetCryptoNow(): Boolean {
        cryptoResetTried = true
        return resetCryptoStore()
    }

    /**
     * 向服务器核对本机身份：服务器上这台设备已经有一份设备密钥时，它的 curve25519 必须和本机一致。
     * 不一致说明本地加密库被重建过（或口令丢失后重建），同一设备 ID 的密钥不能替换，
     * 这台设备从此收不到任何房间密钥，只能重新登录换一个新设备 ID。
     * 返回空字符串表示正常。
     */
    fun checkCryptoIdentity(): String {
        val c = crypto ?: return ""
        return try {
            val q = raw("POST", "/_matrix/client/v3/keys/query",
                JSONObject().put("device_keys", JSONObject().put(acc.userId, JSONArray().put(acc.deviceId))))
            val remote = q.optJSONObject("device_keys")?.optJSONObject(acc.userId)?.optJSONObject(acc.deviceId)
            val local = try { c.identity()["curve25519"] } catch (_: Exception) { null }
            if (remote == null || local.isNullOrEmpty()) {
                // 服务器还没有这台设备的密钥（首次上传尚未完成），不算不一致
                ""
            } else {
                val theirs = remote.optString("curve25519")
                if (theirs.isNotEmpty() && theirs != local) {
                    val msg = "本机设备密钥与服务器上的不一致"
                    if (cryptoIdentityMismatch.isEmpty()) {
                        android.util.Log.e("WeaveCrypto", msg + " server=" + theirs + " local=" + local)
                    }
                    cryptoIdentityMismatch = msg
                    msg
                } else ""
            }
        } catch (_: Exception) {
            // 网络失败下次再核对
            cryptoIdentityMismatch
        }
    }

    /** 加密核心报告服务器拒绝了设备密钥上传：本机身份已失效。 */
    fun onDeviceKeyRejected(detail: String) {
        if (cryptoIdentityMismatch.isEmpty()) {
            cryptoIdentityMismatch = "服务器拒绝上传设备密钥（" + detail + "）"
            android.util.Log.e("WeaveCrypto", cryptoIdentityMismatch)
        }
    }

    /** 身份失效时给用户的处理建议；正常时返回空。 */
    fun cryptoRepairHint(): String =
        if (cryptoIdentityMismatch.isEmpty()) "" else
            "本机的加密身份已经失效，所以所有加密消息都显示“缺少房间密钥”，重建加密库也解决不了。" +
                "请在“我的账号”里退出这个账号，然后重新登录（登录会创建新的设备身份），之后的新消息就能正常加解密。" +
                "登录之前的历史加密消息需要从其他已登录设备导入密钥才能查看。"

    /** “无法解密”占位消息的文字：如实说明原因，而不是一律说缺少房间密钥。 */
    private fun undecryptableText(): String {
        if (cryptoIdentityMismatch.isNotEmpty()) return "🔒 无法解密：本机加密身份已失效，需要重新登录（见“我 → 加密诊断”）"
        val c = crypto ?: return "🔒 无法解密：加密核心没有启动" + (if (cryptoError.isEmpty()) "" else "（" + cryptoError + "）")
        val err = c.lastDecryptError()
        return if (err.isEmpty()) "🔒 这条消息暂时无法解密（缺少房间密钥）"
        else "🔒 这条消息无法解密：" + err
    }

    private fun looksLikeBrokenStore(text: String): Boolean {
        val s = text.lowercase()
        // 只把明确的“本地数据库坏了”当成可自动重建。
        // "invalid type / expected a sequence" 经常是服务器 sync JSON 的形态差异
        // （例如 to_device.events 被包成对象），不是本地加密库损坏；以前把它们
        // 也当坏库，一遇到就删库重建，设备身份跟着变，所有旧房间密钥立刻失效。
        return s.contains("sqlite") && (s.contains("corrupt") || s.contains("malformed")) ||
            s.contains("database disk image is malformed") || s.contains("store is corrupted") ||
            s.contains("corrupted store") || s.contains("failed to open the store") ||
            s.contains("migration failed")
    }

    /** 关闭并备份损坏的本地加密库，再用同一设备 ID 建一套新的。真机上的“invalid type”靠这里恢复。 */
    @Synchronized
    private fun resetCryptoStore(): Boolean {
        return try {
            crypto?.close()
            crypto = null
            val dir = MatrixCrypto.storeDir(core, acc)
            if (dir.exists()) {
                val backup = java.io.File(dir.parentFile, dir.name + "-reset-" + System.currentTimeMillis())
                dir.renameTo(backup)
            }
            cryptoError = ""
            ensureCrypto()
            identityTicks = 0
            cryptoIdentityMismatch = ""
            core.toast("本机加密库已重建。重建后本机会生成新的设备身份，如果提示需要重新登录，请退出账号后重新登录")
            true
        } catch (e: Exception) {
            cryptoError = "重建加密库失败：" + (e.message ?: e.toString())
            false
        }
    }

    private fun ensureCrypto() {
        if (crypto != null) return
        // 本地可能留着一个和当前 token 不一致的旧 ID。密钥上传到错误设备上，
        // 表现就是“加密已开启、但所有消息都缺房间密钥”。这里每次都向服务器核对。
        try {
            val who = raw("GET", "/_matrix/client/v3/account/whoami", null)
            val did = who.optString("device_id")
            if (did.isNotEmpty() && did != acc.deviceId) {
                acc.deviceId = did
                core.accounts.save(acc)
                // 设备身份变了，旧的加密库不能继续用；MatrixCrypto 的存储路径按设备 ID 隔离。
                crypto = null
            }
        } catch (_: Exception) {
            // whoami 失败不阻塞普通 sync，后面真要用加密再报错
        }
        if (acc.deviceId.isEmpty()) {
            throw IOException("服务器没有返回 device_id，无法启用端到端加密")
        }
        loadDirectRooms()
        try {
            crypto = MatrixCrypto.create(this, acc, core)
            cryptoError = ""
        } catch (t: Throwable) {
            crypto = null
            cryptoError = t.message ?: t.toString()
            throw IOException("加密初始化失败：" + cryptoError, t)
        }
    }

    fun cryptoDiagnostics(): String {
        val sb = StringBuilder()
        sb.append("加密核心：").append(if (crypto == null) "未就绪" else "已加载").append("\n")
        if (cryptoError.isNotEmpty()) {
            sb.append("最近错误：").append(cryptoError).append("\n")
        }
        val c = crypto
        if (c != null) {
            sb.append(c.status()).append("\n")
            val id = c.identity()
            if (id.isNotEmpty()) {
                for ((k, value) in id) {
                    val v = value
                    sb.append(k).append("：")
                        .append(if (v.length > 24) v.substring(0, 24) + "…" else v).append("\n")
                }
            }
        }
        sb.append("设备 ID：").append(if (acc.deviceId.isEmpty()) "—" else acc.deviceId)
        if (cryptoIdentityMismatch.isEmpty() && crypto != null) {
            val r = checkCryptoIdentity()
            if (r.isNotEmpty()) sb.append("身份核对：").append(r).append("\n")
        }
        if (cryptoIdentityMismatch.isNotEmpty()) {
            sb.append("身份核对：").append(cryptoIdentityMismatch).append("\n\n")
            sb.append(cryptoRepairHint())
        }
        return sb.toString()
    }

    override fun capabilityNote(): String =
        "Matrix：文字/图片/文件/语音/位置等消息、已读回执、正在输入、在线状态、" +
            "公开房间与用户搜索；端到端加密（Megolm）收发与加密附件。"

    // ---------------------------------------------------------------- 底层请求

    fun api(method: String, path: String, body: JSONObject?): JSONObject = raw(method, path, body)

    private fun enc(seg: String): String = Uri.encode(seg)

    /** 直接按绝对路径发请求（路径里已经自行编码）。 */
    private fun raw(method: String, pathAndQuery: String, body: JSONObject?): JSONObject {
        val url = (baseUrl() + pathAndQuery).toHttpUrlOrNull() ?: throw IOException("服务器地址无效")
        val rb = Request.Builder().url(url).header("Authorization", "Bearer " + token())
        val reqBody = body?.toString()?.toRequestBody(JSON)
        when (method) {
            "GET" -> rb.get()
            "PUT" -> rb.put(reqBody ?: "{}".toRequestBody(JSON))
            "POST" -> rb.post(reqBody ?: "{}".toRequestBody(JSON))
            else -> rb.method(method, reqBody)
        }
        val resp = http.newCall(rb.build()).execute()
        val text = resp.body?.string() ?: ""
        if (!resp.isSuccessful) throw IOException(errText(resp.code, text))
        return if (text.isEmpty()) JSONObject() else JSONObject(text)
    }

    private fun rawArray(method: String, pathAndQuery: String, body: JSONObject?): JSONArray? {
        val url = (baseUrl() + pathAndQuery).toHttpUrlOrNull() ?: throw IOException("服务器地址无效")
        val rb = Request.Builder().url(url).header("Authorization", "Bearer " + token())
        if ("GET" == method) rb.get()
        else rb.method(method, body?.toString()?.toRequestBody(JSON))
        val resp = http.newCall(rb.build()).execute()
        val text = resp.body?.string() ?: ""
        if (!resp.isSuccessful) throw IOException(errText(resp.code, text))
        return if (text.isEmpty()) JSONArray() else JSONArray(text)
    }

    private fun rawUpload(pathAndQuery: String, bytes: ByteArray, mime: String): JSONObject {
        val url = (baseUrl() + pathAndQuery).toHttpUrlOrNull() ?: throw IOException("服务器地址无效")
        val req = Request.Builder().url(url)
            .header("Authorization", "Bearer " + token())
            .post(bytes.toRequestBody(mime.toMediaType()))
            .build()
        val resp = http.newCall(req).execute()
        val text = resp.body?.string() ?: ""
        if (!resp.isSuccessful) throw IOException(errText(resp.code, text))
        return JSONObject(text)
    }

    private fun call(method: String, segments: Array<String>, body: JSONObject?, auth: Boolean): JSONObject {
        val ub = (baseUrl() + "/").toHttpUrlOrNull()!!.newBuilder()
        for (s in segments) ub.addPathSegment(s)
        val rb = Request.Builder().url(ub.build())
        if (auth) rb.header("Authorization", "Bearer " + token())
        val reqBody = (body?.toString() ?: "{}").toRequestBody(JSON)
        when (method) {
            "GET" -> rb.get()
            "POST" -> rb.post(reqBody)
            else -> rb.method(method, reqBody)
        }
        val resp = http.newCall(rb.build()).execute()
        val text = resp.body?.string() ?: ""
        if (!resp.isSuccessful) throw IOException(errText(resp.code, text))
        return if (text.isEmpty()) JSONObject() else JSONObject(text)
    }

    /** 原生注册；服务器要求 recaptcha/邮箱/令牌时抛 RegistrationNeedsWeb。 */
    class RegistrationNeedsWeb(val flows: String) : Exception("需要网页注册：$flows")

    companion object {
        private val JSON: MediaType = "application/json; charset=utf-8".toMediaType()

        private fun hostOf(userId: String?): String {
            if (userId == null) return ""
            val c = userId.indexOf(':')
            return if (c > 0) userId.substring(c + 1) else ""
        }

        private fun localpart(uid: String?): String {
            if (uid == null) return ""
            if (uid.startsWith("@")) {
                val c = uid.indexOf(':')
                return if (c > 0) uid.substring(1, c) else uid.substring(1)
            }
            val at = uid.indexOf('@')
            return if (at > 0) uid.substring(0, at) else uid
        }

        private fun shortId(roomId: String): String {
            val s = if (roomId.startsWith("!")) roomId.substring(1) else roomId
            val c = s.indexOf(':')
            return if (c > 0) s.substring(0, c) else s
        }

        private fun keys(o: JSONObject): MutableList<String> {
            val out = ArrayList<String>()
            val it = o.keys()
            while (it.hasNext()) out.add(it.next())
            return out
        }

        /** 从本地消息 extra 里取结构化提及；旧消息没有这个字段就返回空。 */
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

        private fun textOf(o: Any?): String {
            if (o == null) return ""
            if (o is String) return o
            if (o is JSONObject) {
                val t = o.optString("org.matrix.msc1767.text", "")
                if (t.isNotEmpty()) return t
                return o.optString("body", o.optString("text", ""))
            }
            return o.toString()
        }

        private fun containsEncryption(events: JSONArray): Boolean {
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i)
                if (ev != null && "m.room.encryption" == ev.optString("type")) return true
            }
            return false
        }

        private fun previewFor(msgtype: String, content: JSONObject): String {
            if ("m.image" == msgtype) return "[图片]"
            return content.optString("body", "[消息]")
        }

        private fun fileObj(mxc: String, plain: ByteArray, key: ByteArray, iv: ByteArray): JSONObject {
            val f = JSONObject()
            f.put("url", mxc)
            f.put("v", "v2")
            f.put("iv", b64(iv))
            val k = JSONObject()
            k.put("alg", "AES-CTR")
            k.put("kty", "oct")
            k.put("key_ops", JSONArray().put("encrypt").put("decrypt"))
            k.put("k", b64u(key))
            k.put("ext", true)
            f.put("key", k)
            val h = JSONObject()
            h.put("sha256", b64(MessageDigest.getInstance("SHA-256").digest(plain)))
            f.put("hashes", h)
            return f
        }

        @JvmStatic
        @Throws(Exception::class)
        fun aesCtr(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
            aesCtr(input, key, iv, Cipher.DECRYPT_MODE)

        @JvmStatic
        @Throws(Exception::class)
        fun aesCtr(input: ByteArray, key: ByteArray, iv: ByteArray, mode: Int): ByteArray {
            val c = Cipher.getInstance("AES/CTR/NoPadding")
            c.init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            return c.doFinal(input)
        }

        @JvmStatic
        fun b64(b: ByteArray): String = Base64.getEncoder().withoutPadding().encodeToString(b)

        @JvmStatic
        fun b64u(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

        @JvmStatic
        fun b64d(s: String): ByteArray = try {
            Base64.getUrlDecoder().decode(s)
        } catch (_: Exception) {
            Base64.getDecoder().decode(s)
        }

        private fun errText(code: Int, body: String): String {
            try {
                val o = JSONObject(body)
                val e = o.optString("error")
                val c = o.optString("errcode")
                if (e.isNotEmpty()) return e + (if (c.isEmpty()) "" else " ($c)")
            } catch (_: Exception) {
            }
            return "HTTP $code"
        }

        private fun msg(e: Exception): String {
            val m = e.message
            return if (m.isNullOrEmpty()) e.javaClass.simpleName else m
        }

        /** 单个上传文件最大 150MB；再大整体读进内存会把应用撑爆。 */
        private const val MAX_UPLOAD = 150L * 1024 * 1024

        private fun readAllChecked(f: File): ByteArray {
            if (f.length() > MAX_UPLOAD) throw IOException("文件超过 150MB，无法发送")
            return try {
                readAll(f)
            } catch (e: OutOfMemoryError) {
                throw IOException("文件太大，手机内存不够")
            }
        }

        private fun readAll(f: File): ByteArray {
            val bos = ByteArrayOutputStream()
            FileInputStream(f).use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    bos.write(buf, 0, n)
                }
            }
            return bos.toByteArray()
        }

        @JvmStatic
        fun encSeg(seg: String): String = Uri.encode(seg)

        /** 新登录设备带上类型和机型，其他客户端/织语设备管理都能看出是手机还是电脑。 */
        @JvmStatic
        private fun deviceDisplayName(): String {
            val cfg = android.content.res.Resources.getSystem().configuration
            val type = if (cfg.smallestScreenWidthDp >= 600) "平板" else "手机"
            val maker = android.os.Build.MANUFACTURER.orEmpty().trim()
            val model = android.os.Build.MODEL.orEmpty().trim()
            val hw = listOf(maker, model).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { "Android" }
            return "织语 · $type · $hw"
        }

        // ---------------------------------------------------------------- 静态：登录/注册

        /** 用域名或 URL 解析真实 homeserver 地址（支持 .well-known）。 */
        @JvmStatic
        fun discover(input: String): String {
            var s = input.trim()
            if (s.isEmpty()) return ""
            if (s.startsWith("http")) {
                while (s.endsWith("/")) s = s.substring(0, s.length - 1)
                return s
            }
            // 用户可能把 Element 网页地址当服务器填。它们不是 homeserver，
            // 这里换成真正的 Matrix 域，避免连到网页前端后一直登录失败。
            if (s.equals("chat.mozilla.org", true)) s = "mozilla.org"
            if (s.equals("app.knoten.chat", true) || s.equals("account.knoten.chat", true)) {
                s = "matrix.knoten.chat"
            }
            // 有些域名的裸域会 301 到 www，手机网络/IPv6 下这一跳偶尔失败，直接两个都试
            val hosts = if (s.startsWith("www.")) arrayOf(s) else arrayOf(s, "www.$s")
            val c = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS).build()
            for (h in hosts) {
                try {
                    val r = c.newCall(
                        Request.Builder().url("https://$h/.well-known/matrix/client").build()
                    ).execute()
                    val rb = r.body
                    if (r.isSuccessful && rb != null) {
                        val o = JSONObject(rb.string())
                        val hs = o.optJSONObject("m.homeserver")
                        if (hs != null && hs.optString("base_url").isNotEmpty()) {
                            var base = hs.optString("base_url")
                            while (base.endsWith("/")) base = base.substring(0, base.length - 1)
                            return base
                        }
                    }
                } catch (_: Exception) {
                }
            }
            return "https://$s"
        }

        @JvmStatic
        @Throws(Exception::class)
        fun login(serverInput: String, user: String, password: String): Account {
            val base = discover(serverInput)
            val body = JSONObject()
            body.put("type", "m.login.password")
            val ident = JSONObject()
            ident.put("type", "m.id.user")
            ident.put("user", user)
            body.put("identifier", ident)
            body.put("password", password)
            body.put("initial_device_display_name", deviceDisplayName())
            val c = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS).build()
            val req = Request.Builder()
                .url("$base/_matrix/client/v3/login")
                .post(body.toString().toRequestBody(JSON))
                .build()
            val resp = c.newCall(req).execute()
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw IOException(errText(resp.code, text))
            val o = JSONObject(text)
            val a = Account()
            a.protocol = Account.P_MATRIX
            a.server = base
            a.token = o.optString("access_token")
            a.userId = o.optString("user_id")
            a.deviceId = o.optString("device_id")
            a.username = user
            a.displayName = localpart(a.userId)
            a.id = "mx_" + System.currentTimeMillis()
            return a
        }

        @JvmStatic
        @Throws(Exception::class)
        fun register(serverInput: String, user: String, password: String, token: String?): Account {
            val base = discover(serverInput)
            val c = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS).build()
            val body = JSONObject()
            body.put("username", user)
            body.put("password", password)
            body.put("initial_device_display_name", deviceDisplayName())
            if ("__dummy__" == token || token.isNullOrEmpty()) {
                val auth = JSONObject()
                auth.put("type", "m.login.dummy")
                body.put("auth", auth)
            } else {
                val auth = JSONObject()
                auth.put("type", "m.login.registration_token")
                auth.put("token", token)
                body.put("auth", auth)
            }
            val req = Request.Builder()
                .url("$base/_matrix/client/v3/register?kind=user")
                .post(body.toString().toRequestBody(JSON)).build()
            val resp = c.newCall(req).execute()
            val text = resp.body?.string() ?: ""
            if (resp.code == 401) {
                val o = JSONObject(text)
                val flows = o.optJSONArray("flows")
                val sb = StringBuilder()
                var dummy = false
                if (flows != null) {
                    for (i in 0 until flows.length()) {
                        val t = flows.optJSONObject(i)?.optString("type") ?: ""
                        if ("m.login.dummy" == t) dummy = true
                        sb.append(t).append(" ")
                    }
                }
                if (dummy && token.isNullOrEmpty()) {
                    // 服务器支持 dummy，直接重试一次
                    return register(serverInput, user, password, "__dummy__")
                }
                throw RegistrationNeedsWeb(sb.toString().trim())
            }
            if (!resp.isSuccessful) throw IOException(errText(resp.code, text))
            val o = JSONObject(text)
            val a = Account()
            a.protocol = Account.P_MATRIX
            a.server = base
            a.token = o.optString("access_token")
            a.userId = o.optString("user_id")
            a.deviceId = o.optString("device_id")
            a.username = user
            a.displayName = user
            a.id = "mx_" + System.currentTimeMillis()
            return a
        }

        /** 网页登录回来的一次性令牌换取 access token。 */
        @JvmStatic
        @Throws(Exception::class)
        fun loginWithToken(serverInput: String, token: String): Account {
            val base = discover(serverInput)
            val body = JSONObject()
            body.put("type", "m.login.token")
            body.put("token", token)
            body.put("initial_device_display_name", deviceDisplayName())
            val c = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS).build()
            val req = Request.Builder()
                .url("$base/_matrix/client/v3/login")
                .post(body.toString().toRequestBody(JSON)).build()
            val resp = c.newCall(req).execute()
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw IOException(errText(resp.code, text))
            val o = JSONObject(text)
            val a = Account()
            a.protocol = Account.P_MATRIX
            a.server = base
            a.token = o.optString("access_token")
            a.userId = o.optString("user_id")
            a.deviceId = o.optString("device_id")
            a.username = localpart(a.userId)
            a.displayName = localpart(a.userId)
            a.id = "mx_" + System.currentTimeMillis()
            return a
        }

        /** 探测服务器的网页注册/登录入口，优先返回 Element Web 常见路径。 */
        @JvmStatic
        fun webAuthUrl(serverInput: String, register: Boolean): String {
            val base = discover(serverInput)
            val candidates = if (register) {
                arrayOf("/#/register", "/element/#/register", "/app/#/register", "/")
            } else {
                arrayOf("/#/login", "/element/#/login", "/app/#/login", "/")
            }
            val c = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS).build()
            for (path in candidates) {
                try {
                    val r = c.newCall(Request.Builder().url(base + path).get().build()).execute()
                    val ct = r.header("Content-Type", "") ?: ""
                    val ok = r.isSuccessful
                    r.close()
                    if (ok && ct.contains("text/html")) return base + path
                } catch (_: Exception) {
                }
            }
            return base + (if (register) "/#/register" else "/#/login")
        }
    }
}
