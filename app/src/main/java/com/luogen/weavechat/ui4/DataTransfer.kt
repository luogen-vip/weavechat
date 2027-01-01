package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.Msg
import com.luogen.weavechat.core.Session
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 聊天记录导出/导入：一个可读的 JSON，包含会话列表和全部消息文本/媒体引用。
 * 媒体文件本身在缓存里，导出的是引用；换机后能恢复文字、时间和会话结构。
 */
object DataTransfer {

    fun export(activity: Activity, core: Core, account: Account) {
        try {
            val root = JSONObject()
            root.put("app", "WeaveChat")
            root.put("version", 1)
            root.put("exportedAt", System.currentTimeMillis())
            root.put("userId", account.userId)
            root.put("protocol", account.protocol)
            val ss = JSONArray()
            for (s in core.db.sessions(account.id)) {
                ss.put(JSONObject().apply {
                    put("peerId", s.peerId)
                    put("kind", s.kind)
                    put("name", s.name)
                    put("avatar", s.avatar)
                    put("lastTs", s.lastTs)
                    put("lastText", s.lastText)
                    put("unread", s.unread)
                    put("presence", s.presence)
                    put("status", s.status)
                    put("extra", s.extra)
                    put("joined", s.joined)
                })
            }
            root.put("sessions", ss)
            val ms = JSONArray()
            for (m in core.db.allMessages(account.id)) {
                ms.put(JSONObject().apply {
                    put("peerId", m.peerId)
                    put("msgId", m.msgId)
                    put("localId", m.localId)
                    put("senderId", m.senderId)
                    put("senderName", m.senderName)
                    put("body", m.body)
                    put("ts", m.ts)
                    put("outgoing", m.outgoing)
                    put("kind", m.kind)
                    put("mediaUrl", m.mediaUrl)
                    put("localPath", m.localPath)
                    put("mediaSize", m.mediaSize)
                    put("extra", m.extra)
                    put("state", m.state)
                    put("readByPeer", m.readByPeer)
                    put("delivered", m.delivered)
                    put("replyTo", m.replyTo)
                    put("replySender", m.replySender)
                    put("replyBody", m.replyBody)
                    put("replyKind", m.replyKind)
                    put("replyMedia", m.replyMedia)
                })
            }
            root.put("messages", ms)
            val dir = File(activity.cacheDir, "export")
            if (!dir.exists()) dir.mkdirs()
            val f = File(dir, "WeaveChat-" + account.shortName().replace(Regex("[^A-Za-z0-9\\u4e00-\\u9fa5]"), "_") +
                "-" + System.currentTimeMillis() + ".json")
            f.writeText(root.toString())
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", f)
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(i, "导出聊天记录"))
        } catch (e: Exception) {
            Ui.notice(activity, "导出失败：" + (e.message ?: "写文件出错"))
        }
    }

    fun import(activity: Activity, core: Core, account: Account, uri: Uri, done: (Int, Int) -> Unit) {
        Thread {
            try {
                val text = activity.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: throw IllegalStateException("文件读不出来")
                val root = JSONObject(text)
                val sessions = root.optJSONArray("sessions") ?: JSONArray()
                val messages = root.optJSONArray("messages") ?: JSONArray()
                var ns = 0
                for (i in 0 until sessions.length()) {
                    val o = sessions.optJSONObject(i) ?: continue
                    val peer = o.optString("peerId")
                    if (peer.isEmpty()) continue
                    val s = Session()
                    s.accountId = account.id
                    s.peerId = peer
                    s.kind = o.optString("kind", "chat")
                    s.name = o.optString("name")
                    s.avatar = o.optString("avatar")
                    s.lastTs = o.optLong("lastTs")
                    s.lastText = o.optString("lastText")
                    s.unread = 0
                    s.presence = o.optString("presence")
                    s.status = o.optString("status")
                    s.extra = o.optString("extra")
                    s.joined = o.optBoolean("joined", true)
                    core.db.upsertSession(s)
                    ns++
                }
                var nm = 0
                for (i in 0 until messages.length()) {
                    val o = messages.optJSONObject(i) ?: continue
                    val m = Msg()
                    m.accountId = account.id
                    m.peerId = o.optString("peerId")
                    m.msgId = o.optString("msgId")
                    m.localId = o.optString("localId")
                    m.senderId = o.optString("senderId")
                    m.senderName = o.optString("senderName")
                    m.body = o.optString("body")
                    m.ts = o.optLong("ts")
                    m.outgoing = o.optBoolean("outgoing")
                    m.kind = o.optString("kind", "text")
                    m.mediaUrl = o.optString("mediaUrl")
                    m.localPath = o.optString("localPath")
                    m.mediaSize = o.optLong("mediaSize")
                    m.extra = o.optString("extra")
                    m.state = o.optString("state", "ok")
                    m.readByPeer = o.optBoolean("readByPeer")
                    m.delivered = o.optBoolean("delivered") || m.readByPeer
                    m.replyTo = o.optString("replyTo")
                    m.replySender = o.optString("replySender")
                    m.replyBody = o.optString("replyBody")
                    m.replyKind = o.optString("replyKind")
                    m.replyMedia = o.optString("replyMedia")
                    if (m.peerId.isNotEmpty()) {
                        core.db.insert(m)
                        nm++
                    }
                }
                core.refreshSessions()
                activity.runOnUiThread { done(ns, nm) }
            } catch (e: Exception) {
                activity.runOnUiThread { Ui.notice(activity, "导入失败：" + (e.message ?: "文件格式不对")) }
            }
        }.start()
    }
}
