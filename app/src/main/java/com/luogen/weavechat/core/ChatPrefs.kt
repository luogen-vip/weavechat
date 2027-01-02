package com.luogen.weavechat.core

import android.content.Context
import android.content.SharedPreferences
import com.luogen.weavechat.ui4.BuiltinBackgrounds
import org.json.JSONArray
import org.json.JSONObject

/**
 * 会话级本地设置：置顶、备注、聊天背景、清除记录时间点。
 *
 * 不塞进 Session.extra，是因为 extra 还要被协议层写入 peer/e2ee 标记；
 * 这里用独立的 SharedPreferences，升级数据库时不会影响旧会话。
 */
class ChatPrefs(ctx: Context) {
    private val sp: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("weavechat-chat", Context.MODE_PRIVATE)

    private fun key(accountId: String, peerId: String): String = accountId + "|" + peerId

    fun pinned(accountId: String, peerId: String): Boolean =
        sp.getBoolean("pin:" + key(accountId, peerId), false)

    fun setPinned(accountId: String, peerId: String, pinned: Boolean) {
        val k = key(accountId, peerId)
        if (pinned) {
            // 记录置顶时间：多个置顶聊天按“最近置顶”排在前面；
            // 取消后重新置顶也会拿到新时间，不会回到原来的位置。
            sp.edit()
                .putBoolean("pin:" + k, true)
                .putLong("pinat:" + k, System.currentTimeMillis())
                .apply()
        } else {
            sp.edit().remove("pin:" + k).remove("pinat:" + k).apply()
        }
    }

    /** 置顶时间；老版本只存了布尔值的置顶返回 0，用消息时间兜底排序。 */
    fun pinnedAt(accountId: String, peerId: String): Long =
        sp.getLong("pinat:" + key(accountId, peerId), 0L)

    fun remark(accountId: String, peerId: String): String =
        sp.getString("remark:" + key(accountId, peerId), "").orEmpty()

    fun setRemark(accountId: String, peerId: String, remark: String) {
        val k = "remark:" + key(accountId, peerId)
        if (remark.isBlank()) sp.edit().remove(k).apply()
        else sp.edit().putString(k, remark.trim()).apply()
    }

    /** 会话被清除本机记录的时间点；早于它的服务器回填消息不再入库。 */
    fun clearedAt(accountId: String, peerId: String): Long =
        sp.getLong("clear:" + key(accountId, peerId), 0L)

    fun setClearedAt(accountId: String, peerId: String, ts: Long) {
        sp.edit().putLong("clear:" + key(accountId, peerId), ts).apply()
    }

    /**
     * 会话被“删除会话”删除的时间点。删除不是退出聊天：列表不再显示，但对方之后发来
     * 新消息（时间晚于这个点）仍应重新建立会话；旧消息/回执/状态不能把它立刻拉回来。
     */
    fun deletedAt(accountId: String, peerId: String): Long =
        sp.getLong("deleted:" + key(accountId, peerId), 0L)

    fun setDeletedAt(accountId: String, peerId: String, ts: Long) {
        sp.edit().putLong("deleted:" + key(accountId, peerId), ts).apply()
    }

    fun clearDeletedAt(accountId: String, peerId: String) {
        sp.edit().remove("deleted:" + key(accountId, peerId)).apply()
    }

    /** 上次读到哪条消息（服务器 ID 或本地 ID），用于“一键定位未读”。 */
    fun readAnchor(accountId: String, peerId: String): String =
        sp.getString("readAnchor:" + key(accountId, peerId), "").orEmpty()

    fun setReadAnchor(accountId: String, peerId: String, msgKey: String) {
        val k = "readAnchor:" + key(accountId, peerId)
        if (msgKey.isEmpty()) sp.edit().remove(k).apply()
        else sp.edit().putString(k, msgKey).apply()
    }

    /** XMPP 会话加密偏好：auto（对方支持就加密）/ on（必须加密）/ off（明文）。 */
    fun encryptMode(accountId: String, peerId: String): String =
        sp.getString("enc:" + key(accountId, peerId), "auto") ?: "auto"

    fun setEncryptMode(accountId: String, peerId: String, mode: String) {
        sp.edit().putString("enc:" + key(accountId, peerId), mode).apply()
    }

    fun background(accountId: String, peerId: String): String =
        sp.getString("bg:" + key(accountId, peerId), "").orEmpty()

    fun setBackground(accountId: String, peerId: String, uri: String) {
        val k = "bg:" + key(accountId, peerId)
        if (uri.isBlank()) {
            sp.edit().remove(k).remove("bgAt:" + key(accountId, peerId)).apply()
        } else {
            sp.edit().putString(k, uri)
                .putLong("bgAt:" + key(accountId, peerId), System.currentTimeMillis())
                .apply()
            addBackgroundHistory(uri)
        }
    }

    /** 全局背景；和单会话背景按“最近一次设置”生效，不再让旧的单聊背景永远压住新的全局背景。 */
    fun globalBackground(): String = sp.getString("bg:global", "").orEmpty()

    fun setGlobalBackground(uri: String) {
        if (uri.isBlank()) sp.edit().remove("bg:global").remove("bgAt:global").apply()
        else {
            sp.edit().putString("bg:global", uri)
                .putLong("bgAt:global", System.currentTimeMillis())
                .apply()
            addBackgroundHistory(uri)
        }
    }

    /** 当前这个会话实际该用哪张背景。 */
    fun effectiveBackground(accountId: String, peerId: String): String {
        val per = background(accountId, peerId)
        val all = globalBackground()
        if (per.isEmpty()) return all
        if (all.isEmpty()) return per
        val perAt = sp.getLong("bgAt:" + key(accountId, peerId), 0L)
        val allAt = sp.getLong("bgAt:global", 0L)
        return if (allAt > perAt) all else per
    }

    // ---------------- 聊天背景自动轮换 ----------------

    /** off / open（每次打开聊天）/ interval（按分钟）。 */
    fun bgAutoMode(): String = sp.getString("bg:auto:mode", "off") ?: "off"

    fun setBgAutoMode(mode: String) {
        sp.edit().putString("bg:auto:mode", mode).apply()
        if (mode == "open") sp.edit().putLong("bg:auto:at", 0L).apply()
    }

    fun bgAutoEvery(): Int = sp.getInt("bg:auto:every", 30).coerceIn(1, 24 * 60)

    fun setBgAutoEvery(minutes: Int) {
        sp.edit().putInt("bg:auto:every", minutes.coerceIn(1, 24 * 60)).apply()
    }

    /** current（只换这个聊天）/ all（全部聊天）。 */
    fun bgAutoScope(): String = sp.getString("bg:auto:scope", "current") ?: "current"

    fun setBgAutoScope(scope: String) {
        sp.edit().putString("bg:auto:scope", scope).apply()
    }

    /** builtin / uploaded / both。 */
    fun bgAutoSource(): String = sp.getString("bg:auto:source", "both") ?: "both"

    fun setBgAutoSource(source: String) {
        sp.edit().putString("bg:auto:source", source).apply()
    }

    private fun autoKey(accountId: String, peerId: String): String =
        if (bgAutoScope() == "all") "all" else key(accountId, peerId)

    /** 可轮换的图片池；不包含当前会话固定背景以外的私密数据。 */
    fun bgAutoPool(accountId: String, peerId: String): List<String> {
        val source = bgAutoSource()
        val out = ArrayList<String>()
        if (source != "builtin") {
            for (u in backgroundHistory()) if (!u.startsWith("builtin:")) out.add(u)
            val per = background(accountId, peerId)
            if (per.isNotEmpty() && !per.startsWith("builtin:") && !out.contains(per)) out.add(per)
            val all = globalBackground()
            if (all.isNotEmpty() && !all.startsWith("builtin:") && !out.contains(all)) out.add(all)
        }
        if (source != "uploaded") {
            for (b in BuiltinBackgrounds.all()) {
                val u = "builtin:" + b.id
                if (!out.contains(u)) out.add(u)
            }
        }
        return out
    }

    /** 返回按间隔应该换上的背景；未到时间返回 null。 */
    fun autoBackgroundDue(accountId: String, peerId: String): String? {
        if (bgAutoMode() != "interval") return null
        val pool = bgAutoPool(accountId, peerId)
        if (pool.isEmpty()) return null
        val k = autoKey(accountId, peerId)
        val last = sp.getLong("bg:autoAt:" + k, 0L)
        val now = System.currentTimeMillis()
        if (last > 0 && now - last < bgAutoEvery() * 60_000L) return null
        val idx = (sp.getInt("bg:autoIdx:" + k, -1) + 1) % pool.size
        sp.edit().putInt("bg:autoIdx:" + k, idx).putLong("bg:autoAt:" + k, now).apply()
        return pool[idx]
    }

    /** 每次打开聊天换一张；同一会话在一个 Activity 生命周期里只调用一次。 */
    fun autoBackgroundOnOpen(accountId: String, peerId: String): String? {
        if (bgAutoMode() != "open") return null
        val pool = bgAutoPool(accountId, peerId)
        if (pool.isEmpty()) return null
        val k = autoKey(accountId, peerId)
        val idx = (sp.getInt("bg:autoIdx:" + k, -1) + 1) % pool.size
        sp.edit().putInt("bg:autoIdx:" + k, idx).putLong("bg:autoAt:" + k, System.currentTimeMillis()).apply()
        return pool[idx]
    }

    /** 手动“换一张”。 */
    fun rotateBackgroundNow(accountId: String, peerId: String): String? {
        val pool = bgAutoPool(accountId, peerId)
        if (pool.isEmpty()) return null
        val k = autoKey(accountId, peerId)
        val idx = (sp.getInt("bg:autoIdx:" + k, -1) + 1) % pool.size
        sp.edit().putInt("bg:autoIdx:" + k, idx).putLong("bg:autoAt:" + k, System.currentTimeMillis()).apply()
        return pool[idx]
    }

    /** 单聊气泡样式；空字符串表示没有单独设置，BUBBLE_FOLLOW 表示只跟随界面。 */
    fun bubble(accountId: String, peerId: String): String =
        sp.getString("bubble:" + key(accountId, peerId), "").orEmpty()

    fun setBubble(accountId: String, peerId: String, styleKey: String) {
        val k = "bubble:" + key(accountId, peerId)
        if (styleKey.isBlank()) sp.edit().remove(k).apply()
        else sp.edit().putString(k, styleKey.trim()).apply()
    }

    fun clearBubble(accountId: String, peerId: String) {
        sp.edit().remove("bubble:" + key(accountId, peerId)).apply()
    }

    /** 有多少个会话单独设过气泡（包括明确选择“跟随界面”的会话）。 */
    fun bubbleOverrideCount(accountId: String): Int =
        sp.all.keys.count { it.startsWith("bubble:$accountId|") }

    /** 全部聊天统一气泡；空字符串表示全部跟随当前界面。 */
    fun globalBubble(): String = sp.getString("bubble:global", "").orEmpty()

    /**
     * Matrix 双人房间的显示方式：
     * auto  = 两人房按私聊样式显示（仍保留房间能力，可随时切回）
     * group = 强制按群聊/房间样式显示
     * 普通私聊不受影响；这个设置只改显示，不改变服务器上的房间类型。
     */
    fun roomStyle(accountId: String, peerId: String): String =
        sp.getString("roomstyle:" + key(accountId, peerId), "auto").orEmpty().ifEmpty { "auto" }

    fun setRoomStyle(accountId: String, peerId: String, style: String) {
        val v = if (style == "group" || style == "auto") style else "auto"
        sp.edit().putString("roomstyle:" + key(accountId, peerId), v).apply()
    }

    fun setGlobalBubble(styleKey: String) {
        if (styleKey.isBlank()) sp.edit().remove("bubble:global").apply()
        else sp.edit().putString("bubble:global", styleKey.trim()).apply()
    }

    /** 单聊覆盖优先，其次全部设置，最后跟随界面。 */
    fun effectiveBubble(accountId: String, peerId: String): String {
        val per = bubble(accountId, peerId)
        if (per.isNotEmpty()) return if (per == BUBBLE_FOLLOW) "" else per
        return globalBubble()
    }

    /** 全部聊天恢复跟随界面：清掉所有账号的单聊气泡和全局气泡。 */
    fun clearAllBubbles(accountId: String) {
        // “全部聊天”跨账号也要一致：清掉所有账号的单聊覆盖和全局覆盖，之后全部跟随界面。
        val ed = sp.edit()
        for ((k, _) in sp.all) {
            if (k.startsWith("bubble:")) ed.remove(k)
        }
        ed.apply()
    }

    companion object {
        /** 单聊里显式选择“跟随界面”，用于压过全局气泡，但只影响这个聊天。 */
        const val BUBBLE_FOLLOW = "__ui__"
    }

    /** 全部聊天恢复默认：清掉这个账号下所有单聊背景和全局背景。 */
    fun clearAllBackgrounds(accountId: String) {
        val ed = sp.edit()
        val prefix = "bg:" + accountId + "|"
        for ((k, _) in sp.all) {
            if (k.startsWith(prefix) || "bg:global" == k) ed.remove(k)
            if (k.startsWith("bgAt:" + accountId + "|") || "bgAt:global" == k) ed.remove(k)
        }
        ed.apply()
    }

    fun backgroundHistory(): List<String> {
        val raw = sp.getString("bg:history", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val u = arr.optString(i)
                if (u.isNotEmpty() && !out.contains(u)) out.add(u)
            }
            out
        } catch (_: Exception) {
            ArrayList()
        }
    }

    private fun addBackgroundHistory(uri: String) {
        val list = ArrayList(backgroundHistory())
        list.remove(uri)
        list.add(0, uri)
        while (list.size > 30) list.removeAt(list.size - 1)
        val arr = JSONArray()
        for (u in list) arr.put(u)
        sp.edit().putString("bg:history", arr.toString()).apply()
    }

    fun deleteBackgroundHistory(uri: String) {
        val list = ArrayList(backgroundHistory())
        list.remove(uri)
        val arr = JSONArray()
        for (u in list) arr.put(u)
        sp.edit().putString("bg:history", arr.toString()).apply()
    }


    // ---------------- 我的状态 ----------------

    /** online / away / busy / invisible。默认在线。 */
    fun myPresence(accountId: String): String =
        sp.getString("me:presence:" + accountId, "online").orEmpty().ifEmpty { "online" }

    fun myStatus(accountId: String): String = sp.getString("me:status:" + accountId, "").orEmpty()

    /**
     * 状态可见范围：all / contacts / none。
     * Matrix 没有“仅联系人”这个服务器概念，实际按“共同房间可见”处理；XMPP 按花名册广播。
     */
    fun statusVisibility(accountId: String): String =
        sp.getString("me:vis:" + accountId, "all").orEmpty().ifEmpty { "all" }

    fun setMyStatus(accountId: String, presence: String, status: String, visibility: String) {
        sp.edit()
            .putString("me:presence:" + accountId, presence)
            .putString("me:status:" + accountId, status.trim())
            .putString("me:vis:" + accountId, visibility)
            .apply()
    }

    /** 共享实时位置时使用的时间长度，0 表示不共享。 */
    fun liveLocationMinutes(): Int = sp.getInt("live:minutes", 60)

    fun setLiveLocationMinutes(v: Int) {
        sp.edit().putInt("live:minutes", v.coerceIn(5, 480)).apply()
    }

    fun callRingtone(): String = sp.getString("ring:call", "").orEmpty()
    fun setCallRingtone(uri: String) {
        if (uri.isBlank()) sp.edit().remove("ring:call").apply()
        else sp.edit().putString("ring:call", uri).apply()
    }

    /** 视频通话可以单独设铃声；为空就跟随语音来电的默认/自定义铃声。 */
    fun videoCallRingtone(): String = sp.getString("ring:video", "").orEmpty()
    fun setVideoCallRingtone(uri: String) {
        if (uri.isBlank()) sp.edit().remove("ring:video").apply()
        else sp.edit().putString("ring:video", uri).apply()
    }

    fun callToneFor(video: Boolean): String {
        if (video) {
            val v = videoCallRingtone()
            if (v.isNotEmpty()) return v
        }
        return callRingtone()
    }

    fun messageTone(): String = sp.getString("ring:msg", "").orEmpty()
    fun setMessageTone(uri: String) {
        if (uri.isBlank()) sp.edit().remove("ring:msg").apply()
        else sp.edit().putString("ring:msg", uri).apply()
    }

    /** 给通知/调试用的可读数据，不包含任何凭证。 */
    fun dump(accountId: String, peerId: String): JSONObject {
        val o = JSONObject()
        o.put("pinned", pinned(accountId, peerId))
        o.put("remark", remark(accountId, peerId))
        o.put("clearedAt", clearedAt(accountId, peerId))
        o.put("background", background(accountId, peerId))
        o.put("bubble", effectiveBubble(accountId, peerId))
        return o
    }
}
