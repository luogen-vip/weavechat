package com.luogen.weavechat.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 设备验证请求的本地历史。
 *
 * Matrix SDK 只保留“当前还有效”的请求；对方取消、超时或已经完成之后，请求会从列表里消失。
 * 用户需要能看到“谁在什么时候从哪台设备发起过、现在还能不能继续验证”，所以这里单独留一份
 * 只读历史；真正的验证状态仍以 SDK 当前请求为准，不用这份记录伪造流程。
 */
class VerifyLog(app: Context) {

    class Entry {
        @JvmField var flowId: String = ""
        @JvmField var userId: String = ""
        @JvmField var deviceId: String = ""
        @JvmField var state: String = ""
        @JvmField var status: String = "pending"
        @JvmField var weStarted: Boolean = false
        @JvmField var firstSeen: Long = 0L
        @JvmField var updated: Long = 0L
    }

    private val sp = app.getSharedPreferences("weavechat_verify", Context.MODE_PRIVATE)

    @Synchronized
    fun upsert(
        accountId: String,
        flowId: String,
        userId: String,
        deviceId: String,
        state: String,
        status: String,
        weStarted: Boolean
    ) {
        if (accountId.isEmpty() || flowId.isEmpty()) return
        val now = System.currentTimeMillis()
        val list = read(accountId)
        var e = list.firstOrNull { it.flowId == flowId }
        if (e == null) {
            e = Entry()
            e.flowId = flowId
            e.firstSeen = now
            list.add(e)
        }
        // 只在新信息到达时更新时间；轮询同一状态不反复刷新“最近活动”。
        val changed = e.userId != userId || e.deviceId != deviceId || e.state != state ||
            e.status != status || e.weStarted != weStarted
        e.userId = userId
        e.deviceId = deviceId
        e.state = state
        e.status = status
        e.weStarted = weStarted
        if (changed || e.updated == 0L) e.updated = now
        if (list.size > 100) {
            list.sortByDescending { it.updated }
            while (list.size > 100) list.removeAt(list.size - 1)
        }
        write(accountId, list)
    }

    @Synchronized
    fun history(accountId: String): MutableList<Entry> {
        val list = read(accountId)
        val now = System.currentTimeMillis()
        for (e in list) {
            // 规范里验证请求大约 10 分钟过期；本地没再收到更新时不要永远显示“可以验证”。
            if (e.status == "pending" && now - e.updated > 10 * 60_000L) e.status = "expired"
        }
        list.sortByDescending { it.updated }
        return list
    }

    private fun read(accountId: String): MutableList<Entry> {
        val out = ArrayList<Entry>()
        val raw = sp.getString(accountId, "") ?: return out
        if (raw.isEmpty()) return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val e = Entry()
                e.flowId = o.optString("flow")
                if (e.flowId.isEmpty()) continue
                e.userId = o.optString("user")
                e.deviceId = o.optString("device")
                e.state = o.optString("state")
                e.status = o.optString("status", "pending")
                e.weStarted = o.optBoolean("we")
                e.firstSeen = o.optLong("first")
                e.updated = o.optLong("updated")
                out.add(e)
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun write(accountId: String, list: List<Entry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(JSONObject().apply {
                put("flow", e.flowId)
                put("user", e.userId)
                put("device", e.deviceId)
                put("state", e.state)
                put("status", e.status)
                put("we", e.weStarted)
                put("first", e.firstSeen)
                put("updated", e.updated)
            })
        }
        sp.edit().putString(accountId, arr.toString()).apply()
    }
}
