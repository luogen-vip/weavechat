package com.luogen.weavechat.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

/** 账号列表与全局设置，存 SharedPreferences。 */
class AccountStore(ctx: Context) {
    private val sp: SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun accounts(): MutableList<Account> = synchronized(LOCK) {
        val list = ArrayList<Account>()
        val raw = sp.getString(K_ACCOUNTS, "[]")
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(Account.fromJson(arr.getJSONObject(i)))
            }
        } catch (_: Exception) {
        }
        list
    }

    fun get(id: String): Account? {
        for (a in accounts()) if (a.id == id) return a
        return null
    }

    fun save(acc: Account) = synchronized(LOCK) {
        val list = accounts()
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
                list[i] = acc
                replaced = true
                break
            }
        }
        if (!replaced) list.add(acc)
        write(list)
    }

    fun remove(id: String) = synchronized(LOCK) {
        val list = accounts()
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

    companion object {
        /** 所有 AccountStore 实例共用一把锁：保存是读-改-写，不能各写各的。 */
        private val LOCK = Any()
        private const val PREF = "weavechat"
        private const val K_ACCOUNTS = "accounts"
        private const val K_CURRENT = "current_account"

        const val S_STYLE = "ui_style"        // custom / native
        const val S_NOTIFY = "notify_enabled"
        const val S_READ_RECEIPT = "send_read_receipts"
        const val S_SEND_ON_ENTER = "send_on_enter"
        const val S_SHOW_TYPING = "send_typing"

        private fun sameIdentity(a: Account?, b: Account?): Boolean {
            if (a == null || b == null) return false
            if (a.protocol != b.protocol) return false
            val au = a.userId.trim()
            val bu = b.userId.trim()
            if (!au.equals(bu, ignoreCase = true)) return false
            val asHost = normHost(a)
            val bsHost = normHost(b)
            return asHost.isNotEmpty() && asHost.equals(bsHost, ignoreCase = true)
        }

        private fun normHost(a: Account): String {
            var s = a.server.trim()
            s = s.replaceFirst(Regex("^https?://"), "")
            val slash = s.indexOf('/')
            if (slash > 0) s = s.substring(0, slash)
            return s
        }
    }
}
