package com.luogen.weavechat.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

/** 账号列表与全局设置，存 SharedPreferences。 */
class AccountStore(ctx: Context) {
    private val sp: SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /**
     * 解密后的账号只读一次、常驻内存。
     *
     * 以前每次 accounts() 都要把所有账号的 token / 密码 / 刷新凭证 / 加密口令逐个送进系统密钥库解密。
     * 打开收件箱、进入会话、切回前台、每条新消息都会触发，主线程上的解密还要和同步线程的加密排队，
     * 表现就是“点一下要等一两秒，甚至黑一下”。
     */
    private var cache: MutableList<Account>? = null

    private fun loadLocked(): MutableList<Account> {
        cache?.let { return it }
        val rawList = ArrayList<Account>()
        val raw = sp.getString(K_ACCOUNTS, "[]")
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                // 一条账号数据坏了，不能把其余账号一起丢掉。
                try {
                    val a = Account.fromJson(arr.getJSONObject(i))
                    if (a.id.isNotEmpty()) rawList.add(a)
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        val list = dedupe(rawList)
        // 旧版本已经写进存储的重复账号，在加载时顺手合并掉；下一次保存会落盘。
        if (list.size != rawList.size) write(list)
        cache = list
        return list
    }

    /**
     * 同一个协议 + 同一个账号 ID + 同一个服务器只保留一条。
     *
     * 之前只在 save() 时按身份覆盖，已经存在的重复记录不会被清掉；而且服务器地址为空、
     * 带端口、带路径时会被当成不同账号，于是“添加同一个账号”看起来像新增了一条。
     */
    private fun dedupe(src: List<Account>): MutableList<Account> {
        val out = ArrayList<Account>()
        for (a in src) {
            var found: Account? = null
            for (x in out) {
                if (x.id == a.id || sameIdentity(x, a)) {
                    found = x
                    break
                }
            }
            if (found == null) {
                out.add(a)
                continue
            }
            // 保留旧 id，补齐新读到的资料和凭证；绝不能因为解密失败用空串覆盖。
            if (found.token.isEmpty()) found.token = a.token
            if (found.password.isEmpty()) found.password = a.password
            if (found.refreshToken.isEmpty()) found.refreshToken = a.refreshToken
            if (found.cryptoPass.isEmpty()) found.cryptoPass = a.cryptoPass
            if (found.deviceId.isEmpty()) found.deviceId = a.deviceId
            if (found.displayName.isEmpty()) found.displayName = a.displayName
            if (found.avatarUrl.isEmpty()) found.avatarUrl = a.avatarUrl
            if (found.userId.isEmpty()) found.userId = a.userId
            if (found.server.isEmpty()) found.server = a.server
            found.autoConnect = found.autoConnect || a.autoConnect
        }
        return out
    }

    fun accounts(): MutableList<Account> = synchronized(LOCK) {
        ArrayList(loadLocked())
    }

    fun get(id: String): Account? = synchronized(LOCK) {
        loadLocked().firstOrNull { it.id == id }
    }

    fun save(acc: Account) = synchronized(LOCK) {
        val list = loadLocked()
        var replaced = false
        for (i in list.indices) {
            val old = list[i]
            if (old.id == acc.id || sameIdentity(old, acc)) {
                if (sameIdentity(old, acc)) acc.id = old.id
                // 解密失败时 Account.fromJson 会把 token/password 解成空串。
                // 这时保存不能拿空串覆盖掉原来还能用的凭证。
                if (acc.token.isEmpty()) acc.token = old.token
                if (acc.password.isEmpty()) acc.password = old.password
                if (acc.refreshToken.isEmpty()) acc.refreshToken = old.refreshToken
                if (acc.cryptoPass.isEmpty()) acc.cryptoPass = old.cryptoPass
                if (acc.deviceId.isEmpty()) acc.deviceId = old.deviceId
                if (acc.lastUsed <= 0L) acc.lastUsed = old.lastUsed
                list[i] = acc
                replaced = true
                break
            }
        }
        if (!replaced) list.add(acc)
        write(dedupe(list))
    }

    /**
     * 账号列表顺序：当前账号第一，上一次使用过的账号第二，其余按最近使用时间倒序。
     * 不能只按存储顺序，否则切到另一个账号后，上一次用的那个会被压到列表中间。
     */
    fun ordered(currentId: String?): MutableList<Account> = synchronized(LOCK) {
        val list = loadLocked().sortedByDescending { it.lastUsed }.toMutableList()
        val current = currentId?.let { cid -> list.firstOrNull { it.id == cid } }
        if (current != null) {
            list.remove(current)
            list.add(0, current)
        }
        list
    }

    fun remove(id: String) = synchronized(LOCK) {
        val list = loadLocked()
        list.removeAll { it.id == id }
        write(list)
        if (id == currentId()) setCurrent(if (list.isEmpty()) "" else list[0].id)
    }

    private fun write(list: List<Account>) {
        val arr = JSONArray()
        for (a in list) arr.put(a.toJson())
        sp.edit().putString(K_ACCOUNTS, arr.toString()).apply()
    }

    fun currentId(): String = sp.getString(K_CURRENT, "") ?: ""

    fun setCurrent(id: String) {
        sp.edit().putString(K_CURRENT, id).apply()
        if (id.isEmpty()) return
        synchronized(LOCK) {
            val list = loadLocked()
            val a = list.firstOrNull { it.id == id }
            if (a != null) {
                a.lastUsed = System.currentTimeMillis()
                write(list)
            }
        }
    }

    fun current(): Account? {
        val id = currentId()
        if (id.isEmpty()) {
            val all = accounts()
            return if (all.isEmpty()) null else all[0]
        }
        return get(id) ?: accounts().firstOrNull()
    }

    fun styleCustom(): Boolean = "custom" == sp.getString(S_STYLE, "custom")

    fun setStyleCustom(custom: Boolean) {
        sp.edit().putString(S_STYLE, if (custom) "custom" else "native").apply()
    }

    fun notifyEnabled(): Boolean = sp.getBoolean(S_NOTIFY, true)

    fun setNotifyEnabled(v: Boolean) {
        sp.edit().putBoolean(S_NOTIFY, v).apply()
    }

    fun sendReadReceipts(): Boolean = sp.getBoolean(S_READ_RECEIPT, true)

    fun setSendReadReceipts(v: Boolean) {
        sp.edit().putBoolean(S_READ_RECEIPT, v).apply()
    }

    fun sendTyping(): Boolean = sp.getBoolean(S_SHOW_TYPING, true)

    fun setSendTyping(v: Boolean) {
        sp.edit().putBoolean(S_SHOW_TYPING, v).apply()
    }

    fun sendOnEnter(): Boolean = sp.getBoolean(S_SEND_ON_ENTER, false)

    fun setSendOnEnter(v: Boolean) {
        sp.edit().putBoolean(S_SEND_ON_ENTER, v).apply()
    }

    /**
     * 添加过、但不是当前正在使用的账号，收到新消息时是否也弹通知。
     *
     * 默认开启：多账号本来就是希望都能收到。关掉后消息仍然同步入库，只是不弹通知，
     * 避免用户以为是当前账号的消息。通知标题会写明账号，点开后聊天页也会提示账号。
     */
    fun notifyOtherAccounts(): Boolean = sp.getBoolean(S_NOTIFY_OTHER, true)

    fun setNotifyOtherAccounts(v: Boolean) {
        sp.edit().putBoolean(S_NOTIFY_OTHER, v).apply()
    }

    /** 桌面图标数字角标；关掉后通知不再带 number，并清掉厂商角标。 */
    fun badgeEnabled(): Boolean = sp.getBoolean(S_BADGE, true)

    fun setBadgeEnabled(v: Boolean) {
        sp.edit().putBoolean(S_BADGE, v).apply()
    }

    companion object {
        /** 所有 AccountStore 实例共用一把锁：保存是读-改-写，不能各写各的。 */
        private val LOCK = Any()
        private const val PREF = "weavechat"
        private const val K_ACCOUNTS = "accounts"
        private const val K_CURRENT = "current_account"

        const val S_STYLE = "ui_style"        // custom / native
        const val S_NOTIFY = "notify_enabled"
        const val S_NOTIFY_OTHER = "notify_other_accounts"
        const val S_BADGE = "launcher_badge_enabled"
        const val S_READ_RECEIPT = "send_read_receipts"
        const val S_SEND_ON_ENTER = "send_on_enter"
        const val S_SHOW_TYPING = "send_typing"

        private fun sameIdentity(a: Account?, b: Account?): Boolean {
            if (a == null || b == null) return false
            if (a.protocol != b.protocol) return false
            val au = normUser(a)
            val bu = normUser(b)
            if (au.isEmpty() || bu.isEmpty()) return false
            if (!au.equals(bu, ignoreCase = true)) return false
            val asHost = normHost(a)
            val bsHost = normHost(b)
            // 服务器字段偶尔为空（旧版本/导入数据），此时用账号 ID 里的域名兜底。
            val ah = if (asHost.isNotEmpty()) asHost else hostFromUser(a)
            val bh = if (bsHost.isNotEmpty()) bsHost else hostFromUser(b)
            return ah.isEmpty() || bh.isEmpty() || ah.equals(bh, ignoreCase = true)
        }

        private fun normUser(a: Account): String {
            var u = a.userId.trim()
            if (u.isEmpty()) u = a.username.trim()
            if (u.isEmpty()) return ""
            // XMPP 的 resource（/手机）不是账号身份；Matrix 的 @ 前缀保留。
            val slash = u.indexOf('/')
            if (slash > 0 && !u.startsWith("@")) u = u.substring(0, slash)
            return u.lowercase()
        }

        private fun hostFromUser(a: Account): String {
            val u = normUser(a)
            val at = u.lastIndexOf('@')
            if (at < 0) return ""
            var h = u.substring(at + 1)
            val slash = h.indexOf('/')
            if (slash > 0) h = h.substring(0, slash)
            val colon = h.indexOf(':')
            if (colon > 0) h = h.substring(0, colon)
            return h
        }

        private fun normHost(a: Account): String {
            var s = a.server.trim()
            s = s.replaceFirst(Regex("^https?://"), "")
            val slash = s.indexOf('/')
            if (slash > 0) s = s.substring(0, slash)
            val colon = s.indexOf(':')
            if (colon > 0 && !s.startsWith("[")) s = s.substring(0, colon)
            return s.trim().lowercase()
        }
    }
}
