package com.luogen.weavechat.proto

import android.util.Base64
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.Session
import org.json.JSONArray
import org.json.JSONObject
import org.matrix.rustcomponents.sdk.crypto.ConfirmVerificationResult
import org.matrix.rustcomponents.sdk.crypto.BackupRecoveryKey
import org.matrix.rustcomponents.sdk.crypto.DecryptionException
import org.matrix.rustcomponents.sdk.crypto.DeviceLists
import org.matrix.rustcomponents.sdk.crypto.EncryptionSettings
import org.matrix.rustcomponents.sdk.crypto.EventEncryptionAlgorithm
import org.matrix.rustcomponents.sdk.crypto.HistoryVisibility
import org.matrix.rustcomponents.sdk.crypto.MegolmV1BackupKey
import org.matrix.rustcomponents.sdk.crypto.OlmMachine
import org.matrix.rustcomponents.sdk.crypto.OutgoingVerificationRequest
import org.matrix.rustcomponents.sdk.crypto.Request
import org.matrix.rustcomponents.sdk.crypto.RequestType
import org.matrix.rustcomponents.sdk.crypto.RoomKeyCounts
import org.matrix.rustcomponents.sdk.crypto.RoomKeyInfo
import org.matrix.rustcomponents.sdk.crypto.Sas
import org.matrix.rustcomponents.sdk.crypto.SyncChangesResult
import org.matrix.rustcomponents.sdk.crypto.Verification
import org.matrix.rustcomponents.sdk.crypto.VerificationRequest
import uniffi.matrix_sdk_crypto.DecryptionSettings
import uniffi.matrix_sdk_crypto.TrustRequirement
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.LinkedHashMap

/**
 * 端到端加密：把网络层留给 MatrixBackend，Olm/Megolm、设备密钥、密钥分发、
 * 解密全部交给 Matrix 官方 Rust 加密核心（matrix-sdk-crypto）。
 *
 * 不做“自己写密码学”。本类只负责：
 * 1. 初始化 OlmMachine（本地加密库，口令由 Keystore 保护）；
 * 2. 把 /sync 里的 to-device、device_lists、one-time key 计数喂给它；
 * 3. 把它产生的请求（keys/upload、keys/query、keys/claim、sendToDevice、send）发出去；
 * 4. 发消息前加密，收消息后解密。
 */
internal class MatrixCrypto private constructor(
    private val backend: MatrixBackend,
    private val acc: Account,
    private val core: Core,
    private val machine: OlmMachine
) {

    private val decryptSettings = DecryptionSettings(TrustRequirement.UNTRUSTED)
    private var lastRequestAt: Long = 0
    @Volatile
    private var lastError: String = ""
    @Volatile
    private var lastDecryptError: String = ""
    @Volatile
    private var warnedKeyUpload: Boolean = false
    /** 服务器一次性密钥已满时，后续上传只补设备/回退密钥，避免每轮 sync 都撞 400。 */
    @Volatile
    private var keyUploadLimited: Boolean = false
    private val vreqs = LinkedHashMap<String, VerificationRequest>()
    private val sasMap = LinkedHashMap<String, Sas>()
    private val verifiedNotice = HashSet<String>()
    private val readyNotice = HashSet<String>()
    private val outgoingFlows = HashSet<String>()

    /** 把 JSONArray / JSONObject（取 value 或 key）/ null 统一成数组。 */
    private fun jsonArrayOf(v: Any?): JSONArray {
        if (v is JSONArray) return v
        val out = JSONArray()
        if (v is JSONObject) {
            val it = v.keys()
            while (it.hasNext()) {
                val k = it.next()
                val x = v.opt(k)
                if (x is JSONObject || x is JSONArray) out.put(x) else out.put(k)
            }
        }
        return out
    }

    @Synchronized
    @Throws(Exception::class)
    fun receiveSync(sync: JSONObject) {
        val td = sync.optJSONObject("to_device")
        // 个别服务器/代理会把 events 包成对象（{ "0": {...} }）而不是数组。
        // 直接把 map 交给 Rust 会在第 1 行第 1 列报 “invalid type: map, expected a sequence”，
        // 整批 sync 都被判失败，房间密钥永远收不到。这里先统一转成数组。
        val events = jsonArrayOf(td?.opt("events"))
        // 再丢掉 null / 非对象事件。to_device 里只要夹一个坏元素，Rust 会整批拒绝，
        // 结果就是一条坏事件让这一批房间密钥全部丢失，之后消息全部无法解密。
        val cleanEvents = JSONArray()
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            if (e.optString("type").isEmpty()) continue
            cleanEvents.put(e)
        }
        // 先把 to_device 的发送者登记为跟踪用户。验证请求/房间密钥都从这些
        // 设备来；不登记的话，加密库不会主动查询它们的设备，回执/验证会一直排队。
        val tdSenders = ArrayList<String>()
        for (i in 0 until cleanEvents.length()) {
            val e = cleanEvents.optJSONObject(i) ?: continue
            val s = e.optString("sender")
            if (s.isNotEmpty() && s != acc.userId) tdSenders.add(s)
        }
        if (tdSenders.isNotEmpty()) trackUsers(tdSenders)
        val toDevice = cleanEvents.toString()

        val dl = sync.optJSONObject("device_lists")
        val changed = strList(jsonArrayOf(dl?.opt("changed")))
        val left = strList(jsonArrayOf(dl?.opt("left")))
        val lists = DeviceLists(changed, left)

        val counts = HashMap<String, Int>()
        val kc = sync.optJSONObject("device_one_time_keys_count")
        if (kc != null) {
            val it = kc.keys()
            while (it.hasNext()) {
                val k = it.next()
                counts[k] = kc.optInt(k)
            }
        }
        val fallback = strList(jsonArrayOf(sync.opt("device_unused_fallback_key_types")))
        val next = sync.optString("next_batch", "")

        val res = machine.receiveSyncChanges(toDevice, lists, counts, fallback, next, decryptSettings)
        lastError = ""
        if (res.roomKeyInfos != null) {
            for (info in res.roomKeyInfos) {
                if (info.roomId == null) continue
                val rid = info.roomId
                // 新收到的房间密钥可能正好能解开之前的占位消息：删占位、拉历史、刷界面
                core.db.deleteUndecryptable(acc.id, rid)
                val s = core.db.session(acc.id, rid)
                if (s != null) backend.loadHistory(s, 100)
                core.dispatchMessages(acc.id, rid)
            }
        }
        try {
            for (r in verificationRequests()) {
                val id = r[0]
                if (verifiedNotice.add(id)) {
                    core.notifyVerification(acc.id, id, r[1], r[2])
                }
            }
        } catch (_: Exception) {
        }
        pump()
        maybeBackup()
    }

    /// 备份启用后，定期把新产生的房间密钥补传到服务器；不能只靠用户手动点一次。
    private var lastBackupTry = 0L
    private fun maybeBackup() {
        if (System.currentTimeMillis() - lastBackupTry < 15_000L) return
        lastBackupTry = System.currentTimeMillis()
        try {
            if (!machine.backupEnabled()) return
            val req = machine.backupRoomKeys() ?: return
            sendOne(req)
        } catch (e: Exception) {
            lastError = "房间密钥备份失败：" + e.message
        }
    }

    /** 发消息前调用：确保房间密钥已分发给所有成员设备，然后返回 m.room.encrypted 的 content。 */
    @Synchronized
    @Throws(Exception::class)
    fun encryptForRoom(roomId: String, clear: JSONObject, eventType: String = "m.room.message"): JSONObject {
        val users = backend.memberIds(roomId)
        if (users.isEmpty()) users.add(acc.userId)
        // 关键：先把房间成员登记为“需要跟踪的用户”。加密库不会自动从 /sync
        // 的成员事件里知道该给谁查询设备；不调用它，getMissingSessions 永远返回空，
        // shareRoomKey 也不会给成员发房间密钥，对方只能看到“无法解密”。
        trackUsers(users)
        // 设备密钥查询/一次性密钥认领可能要来回几轮，别只发一次就急着加密。
        // 每一轮都重新登记，成员刚加入/刚换设备时也能被覆盖。
        for (i in 0 until 4) {
            trackUsers(users)
            val missing = machine.getMissingSessions(users) ?: break
            if (missing == null) break
            sendOne(missing)
            // 让本轮 to-device 回执有机会推进；下一轮 getMissingSessions 才会反映新设备。
            try { Thread.sleep(120L) } catch (_: InterruptedException) { }
        }
        val share = machine.shareRoomKey(roomId, users, settings())
        if (share != null) for (r in share) sendOne(r)
        val enc = machine.encrypt(roomId, eventType, clear.toString())
        return JSONObject(enc)
    }

    /** 把用户登记进加密库的设备跟踪列表；失败不能让整条发送链路直接崩。 */
    @Synchronized
    fun trackUsers(ids: Collection<String>) {
        val clean = ids.mapNotNull { it.trim().takeIf { v -> v.isNotEmpty() } }.distinct()
        if (clean.isEmpty()) return
        try {
            machine.updateTrackedUsers(clean)
        } catch (e: Exception) {
            // 记录但不抛出：网络稍好后下一轮还会再登记，不能让一次失败把消息卡死。
            lastError = "登记加密设备失败：" + (e.message ?: e.toString())
        }
    }

    /**
     * 解密一条 m.room.encrypted 事件；成功返回明文事件（含 type/content），
     * 缺密钥返回 null，并顺带向自己的其它设备请求房间密钥。
     */
    @Synchronized
    fun decrypt(event: JSONObject, roomId: String): JSONObject? {
        return try {
            // 收到谁的消息，就把谁登记为被跟踪用户：对方发来消息说明双方已经有
            // 加密会话，后续房间密钥轮换/设备变更必须继续包含对方。
            event.optString("sender").takeIf { it.isNotEmpty() }?.let {
                if (it != acc.userId) trackUsers(listOf(it))
            }
            val clear = machine.decryptRoomEvent(event.toString(), roomId, false, false, decryptSettings)
                .clearEvent
            JSONObject(clear)
        } catch (e: Exception) {
            val m = e.message
            lastDecryptError = "解密失败：" + (m ?: e.toString())
            maybeRequestKey(event, roomId)
            null
        }
    }

    private fun maybeRequestKey(event: JSONObject, roomId: String) {
        val now = System.currentTimeMillis()
        if (now - lastRequestAt < 15000) return
        lastRequestAt = now
        try {
            if (machine.requestRoomKey(event.toString(), roomId) != null) pump()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun status(): String {
        return try {
            val c = machine.roomKeyCounts()
            "设备 " + acc.deviceId + " · 本机密钥 " + c.total + " 条" +
                (if (keyUploadLimited) " · 服务器旧一次性密钥已满，已改用回退密钥" else "") +
                (if (lastError.isEmpty()) "" else " · " + lastError) +
                (if (lastDecryptError.isEmpty()) "" else " · " + lastDecryptError)
        } catch (_: Exception) {
            "设备 " + acc.deviceId
        }
    }

    /** 最近一次解密失败的原因；为空表示没有失败过。 */
    fun lastDecryptError(): String = lastDecryptError

    // ---------------- 恢复密钥 / 密钥备份 ----------------

    /**
     * 当前本机保存的恢复密钥；没有返回 null。
     * 这里只读取加密库里已经保存的 key，不凭空生成随机字符串冒充恢复密钥。
     */
    @Synchronized
    fun recoveryInfo(): Array<String>? {
        val b = machine.getBackupKeys() ?: return null
        return arrayOf(b.recoveryKey().toBase58(), b.backupVersion(), if (machine.backupEnabled()) "1" else "0")
    }

    /**
     * 创建恢复密钥并真正启用服务器 key backup：
     * 1. 生成新的 BackupRecoveryKey；
     * 2. 用它派生 megolm v1 公钥，并用本机设备密钥给 auth_data 签名；
     * 3. POST /room_keys/version 在服务器建一个备份版本；
     * 4. enableBackupV1 + saveRecoveryKey，之后把本机已有的房间密钥上传。
     *
     * 返回 [恢复密钥(base58), 备份版本]。
     */
    @Synchronized
    @Throws(Exception::class)
    fun createRecoveryKey(): Array<String> {
        val existing = machine.getBackupKeys()
        if (existing != null) {
            // 已经有恢复密钥就不再覆盖——覆盖会让旧备份永远解不开。
            return arrayOf(existing.recoveryKey().toBase58(), existing.backupVersion())
        }

        val key = BackupRecoveryKey()
        val pubKey: MegolmV1BackupKey = key.megolmV1PublicKey()

        // auth_data 的签名对象是 {"public_key": ...}。Matrix 要求 canonical JSON；
        // 这里只有一个字段，toString() 的顺序就是确定的。
        val auth = JSONObject().put("public_key", pubKey.publicKey)
        val signatures = machine.sign(auth.toString())
        if (signatures != null && signatures.isNotEmpty()) {
            val sigJson = JSONObject()
            for ((user, byKey) in signatures) {
                val one = JSONObject()
                for ((keyId, sig) in byKey) one.put(keyId, sig)
                sigJson.put(user, one)
            }
            auth.put("signatures", sigJson)
        }

        val body = JSONObject()
            .put("algorithm", "m.megolm_backup.v1.curve25519-aes-sha2")
            .put("auth_data", auth)
        val resp = backend.api("POST", "/_matrix/client/v3/room_keys/version", body)
        val version = resp.optString("version", "")
        if (version.isEmpty()) throw IOException("服务器没有返回备份版本号")

        machine.enableBackupV1(pubKey, version)
        machine.saveRecoveryKey(key, version)
        // 立刻把本机已有的房间密钥传上去；传不完的留到下次 sync 再补。
        try {
            val req = machine.backupRoomKeys()
            if (req != null) {
                sendOne(req)
                pump()
            }
        } catch (_: Exception) {
            // 版本已经建好、key 已保存；上传失败不该让用户以为恢复密钥没创建。
        }
        return arrayOf(key.toBase58(), version)
    }

    /** 手动把当前房间密钥备份到服务器；返回是否发出了上传请求。 */
    @Synchronized
    fun backupNow(): Boolean {
        val req = machine.backupRoomKeys() ?: return false
        val ok = sendOne(req)
        pump()
        return ok
    }

    /** 导入已有的恢复密钥：校验 base58、从服务器取当前备份版本，再启用并保存。 */
    @Synchronized
    @Throws(Exception::class)
    fun importRecoveryKey(raw: String): Array<String> {
        val text = raw.trim().replace(" ", "").replace("\n", "")
        if (text.isEmpty()) throw IOException("恢复密钥不能为空")
        val key = BackupRecoveryKey.fromBase58(text)
        val pub = key.megolmV1PublicKey()
        val resp = backend.api("GET", "/_matrix/client/v3/room_keys/version", null)
        val version = resp.optString("version", "")
        if (version.isEmpty()) throw IOException("服务器上没有可用的密钥备份版本")
        machine.enableBackupV1(pub, version)
        machine.saveRecoveryKey(key, version)
        try {
            val req = machine.backupRoomKeys()
            if (req != null) {
                sendOne(req)
                pump()
            }
        } catch (_: Exception) {
        }
        return arrayOf(key.toBase58(), version, if (machine.backupEnabled()) "1" else "0")
    }

    /** 释放 Rust 加密核心；重建本地 store 前必须先调用，否则文件仍被打开。 */
    fun close() {
        try { machine.close() } catch (_: Exception) {}
    }

    /** 只返回密钥请求错误；解密失败不算“密钥上传失败”，避免提示条永远红着。 */
    fun requestError(): String = lastError

    @Synchronized
    fun identity(): Map<String, String> {
        return try {
            machine.identityKeys()
        } catch (_: Exception) {
            HashMap()
        }
    }

    @Synchronized
    fun pump() {
        if (System.currentTimeMillis() - lastRequestAt < 0) return
        for (guard in 0 until 30) {
            val list = try {
                machine.outgoingRequests()
            } catch (_: Exception) {
                return
            }
            if (list == null || list.isEmpty()) return
            var progress = false
            for (r in list) {
                try {
                    progress = sendOne(r) || progress
                } catch (e: Exception) {
                    // 网络失败就留着，下次 sync 再发；把错误留下来给诊断页
                    lastError = "密钥请求 " + r.javaClass.simpleName + " 失败：" + e.message
                    android.util.Log.e("WeaveCrypto", lastError, e)
                    if (r is Request.KeysUpload && !warnedKeyUpload) {
                        warnedKeyUpload = true
                        core.toast("设备密钥上传失败：" + e.message)
                    }
                }
            }
            if (!progress) return
        }
    }

    /** 发送一个加密机请求；成功交给 markRequestAsSent。返回是否处理成功。 */
    private fun isOneTimeKeyLimit(msg: String): Boolean {
        val m = msg.lowercase()
        return (m.contains("one-time key") || m.contains("one_time_key") || m.contains("signed_curve25519")) &&
            (m.contains("over the limit") || m.contains("would leave the device holding") ||
                (m.contains("uploading") && m.contains("more ")))
    }

    private fun sendOne(r: Request): Boolean {
        var body: JSONObject? = null
        val method: String
        val path: String
        val type: RequestType
        when (r) {
            is Request.KeysUpload -> {
                method = "POST"
                path = "/_matrix/client/v3/keys/upload"
                // Rust 加密核心这里的 body 是 DeviceKeys 本体；Matrix /keys/upload
                // 要求外层再包一层 {"device_keys": ...}。直接原样发会得到
                // “device_keys must not be null (M_INVALID_PARAM)”。
                val raw = JSONObject(r.body)
                body = when {
                    raw.has("device_keys") -> {
                        if (raw.isNull("device_keys")) raw.remove("device_keys")
                        raw
                    }
                    raw.has("one_time_keys") || raw.has("fallback_keys") -> raw
                    else -> JSONObject().put("device_keys", raw)
                }
                if (body != null && !body.has("device_keys") && !body.has("one_time_keys") && !body.has("fallback_keys")) {
                    // 空请求没有任何意义，还会让服务端再次报 device_keys 为空。
                    return false
                }
                type = RequestType.KEYS_UPLOAD
            }
            is Request.KeysQuery -> {
                method = "POST"
                path = "/_matrix/client/v3/keys/query"
                // Matrix /keys/query 的 device_keys 是 { userId: [deviceId, ...] }。
                // 这里以前填的是 {}（JSONObject），服务器会报
                // “'device_keys' values must be a list of strings (M_BAD_JSON)”。
                // 空数组表示“这个用户的全部设备”，不是空对象。
                val dk = JSONObject()
                for (u in r.users) dk.put(u, JSONArray())
                body = JSONObject().put("device_keys", dk)
                type = RequestType.KEYS_QUERY
            }
            is Request.KeysClaim -> {
                method = "POST"
                path = "/_matrix/client/v3/keys/claim"
                val otk = JSONObject()
                for ((user, devs) in r.oneTimeKeys) {
                    val dev = JSONObject()
                    for ((k, v) in devs) dev.put(k, v)
                    otk.put(user, dev)
                }
                body = JSONObject().put("one_time_keys", otk)
                type = RequestType.KEYS_CLAIM
            }
            is Request.ToDevice -> {
                method = "PUT"
                path = "/_matrix/client/v3/sendToDevice/" + MatrixBackend.encSeg(r.eventType) +
                    "/" + MatrixBackend.encSeg(r.requestId)
                // 规范要求 {"messages": {用户: {设备: 内容}}}；
                // 加密核心给的是里面的 messages 映射，直接发会报 M_MISSING_PARAM: ['messages']。
                val rawBody = JSONObject(r.body)
                body = JSONObject().put("messages", if (rawBody.has("messages")) rawBody.opt("messages") else rawBody)
                type = RequestType.TO_DEVICE
            }
            is Request.RoomMessage -> {
                method = "PUT"
                path = "/_matrix/client/v3/rooms/" + MatrixBackend.encSeg(r.roomId) +
                    "/send/" + MatrixBackend.encSeg(r.eventType) +
                    "/" + MatrixBackend.encSeg(r.requestId)
                body = JSONObject(r.content)
                type = RequestType.ROOM_MESSAGE
            }
            is Request.KeysBackup -> {
                method = "PUT"
                path = "/_matrix/client/v3/room_keys/keys?version=" + MatrixBackend.encSeg(r.version)
                // KeysBackup.rooms 是 {roomId: {sessions: ...}}；/room_keys/keys
                // 的外层必须是 {"rooms": ...}，直接发 rooms 会 M_MISSING_PARAM。
                body = JSONObject().put("rooms", JSONObject(r.rooms))
                type = RequestType.KEYS_BACKUP
            }
            is Request.SignatureUpload -> {
                method = "POST"
                path = "/_matrix/client/v3/keys/signatures/upload"
                body = JSONObject(r.body)
                type = RequestType.SIGNATURE_UPLOAD
            }
            else -> return false
        }
        val resp = try {
            backend.api(method, path, body)
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            // Synapse 对同一设备的一次性密钥有 500 个上限。旧版本反复上传后，
            // 服务器已经存满，但本机加密库还认为“只有 0 个”，于是每轮 sync 都拿
            // 50 个新 OTK 去撞 400，报 “Uploading 50 more signed_curve25519 ... over the limit”。
            // 这时不能把整包丢掉：device_keys 和 fallback_keys 仍要上传，否则别的客户端
            // 拿到的是旧设备密钥/旧 OTK，房间密钥永远发不过来，表现就是“已加密但无法解密”。
            if (type == RequestType.KEYS_UPLOAD && body != null && isOneTimeKeyLimit(msg)) {
                keyUploadLimited = true
                val fallbackOnly = JSONObject(body.toString())
                fallbackOnly.remove("one_time_keys")
                if (fallbackOnly.has("device_keys") || fallbackOnly.has("fallback_keys")) {
                    try {
                        backend.api(method, path, fallbackOnly)
                    } catch (e2: Exception) {
                        // 设备密钥本身也冲突时不能直接判身份失效：这里只是剥离
                        // one_time_keys 后的重试，already exists 可能代表同一套密钥
                        // 已经在服务器上。把空计数交回加密库，让下一轮继续。
                        if (!e2.message.orEmpty().contains("already exists", true)) throw e2
                        android.util.Log.w("WeaveCrypto", "设备密钥已存在，跳过本次上传：" + e2.message)
                    }
                }
                // 拿一次服务器真实计数。markRequestAsSent 会把 500 写回本机，
                // 下一轮 sync 就不会再生成 50 个 OTK 来撞上限。
                // 若服务器连空请求也拒绝，至少用空计数让这批 key 结束，不能无限重试。
                try {
                    backend.api("POST", path, JSONObject())
                } catch (_: Exception) {
                    JSONObject().put("one_time_key_counts", JSONObject())
                }
            } else if (type == RequestType.KEYS_UPLOAD && body != null &&
                msg.contains("already exists", true)) {
                // matrix-rust-sdk 的已知 OTK ID 冲突：旧安装/旧加密库已经在服务器
                // 留下 signed_curve25519:<id>，重建 store 后又生成了同一个 ID。
                // 直接重试会永远 400。按上游 workaround：先把 device_keys 单独上传，
                // 再用空的 one_time_key_counts 告诉 OlmMachine 这批 key 已处理，
                // 它下一轮会生成新的 OTK ID；不能把整包错误吞掉。
                val deviceOnly = JSONObject(body.toString())
                deviceOnly.remove("one_time_keys")
                deviceOnly.remove("fallback_keys")
                if (deviceOnly.has("device_keys")) backend.api(method, path, deviceOnly)
                JSONObject().put("one_time_key_counts", JSONObject())
            } else {
                // 不再凭一次上传错误就判定“设备身份失效”。M_UNKNOWN 可能只是
                // 服务器临时拒绝/一次性密钥冲突；真正的身份不一致由
                // MatrixBackend.checkCryptoIdentity 直接比对服务器与本机密钥后确认。
                throw e
            }
        }
        machine.markRequestAsSent(requestId(r), type, resp.toString())
        // 任意一个密钥/房间密钥请求成功，就说明链路已经恢复，别让旧错误一直挂在提示条上。
        lastError = ""
        if (type == RequestType.KEYS_UPLOAD) warnedKeyUpload = false
        return true
    }

    /** 主动向另一台设备发起验证；返回 flowId，调用方把请求发出去。 */
    @Synchronized
    @Throws(Exception::class)
    fun requestVerification(userId: String, deviceId: String): String {
        val res = machine.requestVerificationWithDevice(userId, deviceId, listOf("m.sas.v1"))
            ?: throw IllegalStateException("对方设备不支持验证")
        val req = res.verification
        val id = req.flowId()
        vreqs[id] = req
        sendOutgoing(res.request)
        return id
    }

    // ---------------- 设备验证（SAS） ----------------

    @Synchronized
    fun verificationRequests(): MutableList<Array<String>> {
        val out = ArrayList<Array<String>>()
        try {
            val rs = machine.getVerificationRequests(acc.userId)
            for (r in rs) {
                val id = r.flowId()
                val state = r.state().toString()
                val done = r.isDone()
                val cancelled = r.isCancelled()
                val status = when {
                    done -> "done"
                    cancelled -> "cancelled"
                    else -> "pending"
                }
                try {
                    core.verifyLog.upsert(
                        acc.id, id, r.otherUserId() ?: "", r.otherDeviceId() ?: "",
                        state, status, r.weStarted()
                    )
                } catch (_: Exception) {
                }
                if (done || cancelled) {
                    vreqs.remove(id)
                    sasMap.remove(id)
                    continue
                }
                vreqs[id] = r
                // 发起方在对方接受后也必须启动 SAS。之前只在接收方 acceptVerification 里调用
                // startSasVerification，发起方永远停在“等待对方”，双方都以为对方没动。
                if (r.weStarted() && r.isReady() && !sasMap.containsKey(id)) {
                    try {
                        val st = r.startSasVerification()
                        if (st != null) {
                            if (st.sas != null) sasMap[id] = st.sas
                            sendOutgoing(st.request)
                        }
                    } catch (_: Exception) {
                        // 已经启动过/时序还没到，保留请求，下一次轮询再试。
                    }
                }
                val row = arrayOf(
                    id,
                    r.otherUserId() ?: "",
                    r.otherDeviceId() ?: "",
                    r.state().toString(),
                    if (r.isReady()) "1" else "0",
                    if (r.weStarted()) "1" else "0"
                )
                out.add(row)
                // 我们主动发起的验证，对方接受/进入 SAS 后要主动提示；
                // 只有请求方需要这一步，接收方是点“接受验证”之后自己看数字。
                try {
                    if (r.weStarted() && r.isReady() && readyNotice.add(id)) {
                        core.notifyVerificationReady(acc.id, id, r.otherUserId() ?: "", r.otherDeviceId() ?: "")
                    }
                } catch (_: Exception) {
                }
            }
        } catch (e: Exception) {
            core.toast("读取设备验证请求失败：" + e.message)
        }
        return out
    }

    /** 接受一个验证请求；SAS 由发起方启动，接收方只等待 start。返回已有三位数字（未就绪时为空）。 */
    @Synchronized
    /** 本机加密库里记录的设备信任状态：true=已验证（交叉签名或本机信任）。 */
    fun deviceTrust(userId: String): Map<String, Boolean> {
        val out = HashMap<String, Boolean>()
        try {
            for (d in machine.getUserDevices(userId, 0u)) {
                out[d.deviceId] = d.crossSigningTrusted || d.locallyTrusted
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun acceptVerification(flowId: String): MutableList<Int> {
        val out = ArrayList<Int>()
        try {
            val r = findRequest(flowId) ?: throw IllegalStateException("这个验证请求已经失效")
            // 不要在“接受”前检查 isReady：isReady 表示对方已经进入 SAS，
            // 而对方只有收到我们的 accept 后才会进入 SAS。先检查会把所有验证
            // 永久卡在“对方还没准备好”，双方互相等待。
            // Matrix SAS 规范：接收方只发 accept；m.key.verification.start 必须由
            // 发起方发送。以前接收方 accept 后也 start，双方各自开一套 SAS，
            // 结果就是界面一直停在“等待对方”，永远对不上数字。
            sendOutgoing(r.accept(listOf("m.sas.v1")))
            // 有些客户端（包括织语自己）会在 accept 回执到达前就发 start；
            // 这里只读取已经存在的 SAS，不主动再开一套。
            val v = machine.getVerification(acc.userId, flowId)
            val sas = v?.asSas()
            if (sas != null) {
                sasMap[flowId] = sas
                val d = sas.getDecimals()
                if (d != null) out.addAll(d)
            }
        } catch (e: Exception) {
            core.toast("接受验证失败：" + e.message)
        }
        return out
    }

    @Synchronized
    fun sasDecimals(flowId: String): MutableList<Int> {
        val out = ArrayList<Int>()
        try {
            var sas = sasMap[flowId]
            if (sas == null) {
                val r = findRequest(flowId)
                if (r != null) {
                    // 对方主动发起并已进入 SAS 时，从机器里取现有的 SAS 请求
                    val v = machine.getVerification(acc.userId, flowId)
                    if (v != null) {
                        sas = v.asSas()
                        if (sas != null) sasMap[flowId] = sas
                    }
                }
            }
            if (sas != null) {
                val d = sas.getDecimals()
                if (d != null) out.addAll(d)
            }
        } catch (_: Exception) {
        }
        return out
    }

    @Synchronized
    fun confirmSas(flowId: String) {
        try {
            val sas = sasMap[flowId] ?: throw IllegalStateException("验证还没进入 SAS 阶段")
            val res = sas.confirm()
            if (res != null) {
                if (res.requests != null) for (q in res.requests) sendOutgoing(q)
                val sig = res.signatureRequest
                if (sig != null) {
                    val body = JSONObject(sig.body)
                    backend.api("POST", "/_matrix/client/v3/keys/signatures/upload", body)
                }
            }
            core.toast("设备验证已确认")
        } catch (e: Exception) {
            core.toast("确认验证失败：" + e.message)
        }
    }

    @Synchronized
    fun cancelVerification(flowId: String) {
        try {
            val sas = sasMap[flowId]
            if (sas != null) {
                sendOutgoing(sas.cancel("用户取消"))
            } else {
                val r = findRequest(flowId)
                if (r != null) sendOutgoing(r.cancel())
            }
        } catch (e: Exception) {
            core.toast("取消失败：" + e.message)
        }
    }

    private fun findRequest(flowId: String): VerificationRequest? {
        var r = vreqs[flowId]
        if (r != null) return r
        try {
            r = machine.getVerificationRequest(acc.userId, flowId)
            if (r != null) vreqs[flowId] = r
        } catch (_: Exception) {
        }
        return r
    }

    private fun sendOutgoing(r: OutgoingVerificationRequest?) {
        if (r == null) return
        try {
            when (r) {
                is OutgoingVerificationRequest.ToDevice -> {
                    // 与 Request.ToDevice 一样：规范要求最外层必须有 messages
                    val raw = JSONObject(r.body)
                    val body = JSONObject().put("messages", if (raw.has("messages")) raw.opt("messages") else raw)
                    backend.api(
                        "PUT",
                        "/_matrix/client/v3/sendToDevice/" + MatrixBackend.encSeg(r.eventType) +
                            "/" + MatrixBackend.encSeg(r.requestId),
                        body
                    )
                }
                is OutgoingVerificationRequest.InRoom -> {
                    backend.api(
                        "PUT",
                        "/_matrix/client/v3/rooms/" + MatrixBackend.encSeg(r.roomId) +
                            "/send/" + MatrixBackend.encSeg(r.eventType) +
                            "/" + MatrixBackend.encSeg(r.requestId),
                        JSONObject(r.content)
                    )
                }
            }
        } catch (e: Exception) {
            core.toast("发送验证事件失败：" + e.message)
        }
    }

    companion object {
        private const val ALG = "m.megolm.v1.aes-sha2"

        @JvmStatic
        @Throws(Exception::class)
        fun create(backend: MatrixBackend, acc: Account, core: Core): MatrixCrypto {
            // 目录带上真实 deviceId：设备身份换了就换一套全新加密库，
            // 避免旧 deviceId 的密钥、会话和账户状态互相污染。
            val dir = storeDir(core, acc)
            if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建加密存储目录")
            val hadStore = dir.exists() && (dir.listFiles()?.isNotEmpty() == true)
            var pass = acc.cryptoPass
            if (pass == null || pass.isEmpty()) {
                // 已经有加密库却读不出口令，几乎都是系统密钥库临时故障。
                // 这时绝不能生成新口令：旧库永远打不开，而且保存的旧口令密文会被新口令覆盖，
                // 下一次启动就只能“重建”，设备身份从此和服务器对不上。
                if (hadStore) {
                    throw IOException("本机加密库的口令暂时读不出来（系统密钥库异常）。请不要清除应用数据，稍后重新打开应用再试")
                }
                val raw = ByteArray(32)
                SecureRandom().nextBytes(raw)
                pass = Base64.encodeToString(raw, Base64.NO_WRAP)
                acc.cryptoPass = pass
                core.accounts.save(acc)
            }
            val probe = DecryptionSettings(TrustRequirement.UNTRUSTED)
            fun open(): OlmMachine = OlmMachine(acc.userId, acc.deviceId, dir.absolutePath, pass)
            fun probeStore(m: OlmMachine) {
                // 构造函数不一定会立刻反序列化账户/会话；损坏的 store 往往要到
                // 第一次 receiveSyncChanges 才报 “invalid type: map, expected a sequence”。
                // 这里用一次空 sync 做启动自检，坏库在启动时就重建，而不是等用户发消息才失败。
                m.receiveSyncChanges(
                    "[]", DeviceLists(ArrayList(), ArrayList()),
                    HashMap<String, Int>(), ArrayList(), "", probe
                )
            }
            fun looksBroken(e: Throwable): Boolean {
                val s = (e.message ?: e.toString()).lowercase()
                return s.contains("invalid type") || s.contains("expected a sequence") ||
                    s.contains("expected a map") || s.contains("bad json") || s.contains("serialization")
            }
            fun rebuildDir(why: String) {
                android.util.Log.e("WeaveCrypto", "加密库不可用，重建：" + why)
                val backup = File(dir.parentFile, dir.name + "-broken-" + System.currentTimeMillis())
                try {
                    if (dir.exists()) dir.renameTo(backup)
                } catch (_: Exception) {
                }
                if (!dir.exists() && !dir.mkdirs()) throw IOException("无法重建加密存储目录")
            }
            fun rebuild(old: OlmMachine?, why: String): OlmMachine {
                try { old?.close() } catch (_: Exception) {}
                rebuildDir(why)
                return open()
            }
            var m = try {
                open()
            } catch (first: Exception) {
                // 已有的库打不开（口令不对、文件损坏）时不能悄悄删掉重建：
                // 同一设备 ID 下重建出来的身份密钥和服务器上的对不上，这台设备会永久收不到房间密钥。
                // 交给用户在“加密诊断”里手动重建，并由 MatrixBackend 核对服务器身份后引导重新登录。
                if (hadStore) {
                    try { first.addSuppressed(IOException("本机加密库无法打开")) } catch (_: Exception) {}
                    throw IOException("本机加密库无法打开：" + (first.message ?: first.toString()) +
                        "。可以在“我 → 加密诊断”里重建；重建后需要退出并重新登录，才能恢复收发加密消息", first)
                }
                rebuild(null, first.message.orEmpty())
            }
            // 不再用一次“空 sync”做启动自检。空 sync 的 JSON 形态和真实 sync 不同，
            // 健康库也可能在这里报 invalid type；一旦据此删库，设备身份就变了。
            // 真正的坏库由 MatrixBackend 在处理真实 sync 时按 SQLite 损坏错误判断，
            // 并且只提示、不自动重建。
            val c = MatrixCrypto(backend, acc, core, m)
            c.pump()
            return c
        }

        private fun safe(s: String?): String =
            s?.replace(Regex("[^A-Za-z0-9._-]"), "_") ?: "account"

        /** 这台账号+设备对应的加密库目录。重建/重置时也要用同一条路径。 */
        @JvmStatic
        fun storeDir(core: Core, acc: Account): File = File(
            core.context().filesDir,
            "crypto/" + safe(acc.userId) + "-" + acc.id + "-" + safe(acc.deviceId)
        )

        private fun strList(a: JSONArray?): MutableList<String> {
            val out = ArrayList<String>()
            if (a != null) for (i in 0 until a.length()) {
                val s = a.optString(i)
                if (s.isNotEmpty()) out.add(s)
            }
            return out
        }

        private fun settings(): EncryptionSettings {
            // Kotlin 的 ULong 把构造函数标成 private，这里通过反射拿标准默认值：
            // Megolm、7 天 / 100 条轮换、共享历史、只发给所有设备（尚未做交叉签名验证）。
            try {
                val c = EncryptionSettings::class.java.getDeclaredConstructor(
                    EventEncryptionAlgorithm::class.java, Long::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType, HistoryVisibility::class.java,
                    Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType
                )
                c.isAccessible = true
                return c.newInstance(
                    EventEncryptionAlgorithm.MEGOLM_V1_AES_SHA2,
                    604800L, 100L, HistoryVisibility.SHARED, false, false
                )
            } catch (e: Exception) {
                throw IllegalStateException("无法创建加密参数", e)
            }
        }

        private fun requestId(r: Request): String = when (r) {
            is Request.KeysUpload -> r.requestId
            is Request.KeysQuery -> r.requestId
            is Request.KeysClaim -> r.requestId
            is Request.ToDevice -> r.requestId
            is Request.RoomMessage -> r.requestId
            is Request.SignatureUpload -> r.requestId
            else -> ""
        }
    }
}
