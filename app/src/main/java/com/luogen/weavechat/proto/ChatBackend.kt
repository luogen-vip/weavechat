package com.luogen.weavechat.proto

import com.luogen.weavechat.core.Msg
import com.luogen.weavechat.core.RoomInfo
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.core.UserInfo
import java.io.File
import java.io.InputStream

/** 协议适配层：Matrix 与 XMPP 各自实现一套，界面只依赖这个接口。 */
interface ChatBackend {

    interface Callback<T> {
        fun onOk(value: T)
        fun onErr(message: String)
    }

    fun connect()
    fun disconnect()
    fun logout()
    fun isConnected(): Boolean

    fun sendText(s: Session, text: String, local: Msg)
    fun sendImage(s: Session, file: File, local: Msg)
    fun sendFile(s: Session, file: File, local: Msg)
    fun sendTyping(peerId: String, typing: Boolean)

    /** eventId 是 Matrix 的消息事件 id；XMPP 传 null 表示「整个会话已读」。 */
    fun markRead(s: Session, eventId: String?)
    fun loadHistory(s: Session, limit: Int)

    /** 上滑继续往前翻；不支持分页的协议退回普通加载。 */
    fun loadMoreHistory(s: Session, limit: Int) {
        loadHistory(s, limit)
    }

    fun joinRoom(idOrAlias: String, cb: Callback<String>)
    fun searchPublicRooms(q: String, cb: Callback<List<RoomInfo>>)
    fun searchUsers(q: String, cb: Callback<List<UserInfo>>)
    fun addContact(userId: String, cb: Callback<String>)
    fun removeContact(userId: String, cb: Callback<String>)
    fun acceptInvite(roomId: String, cb: Callback<String>)
    fun leaveRoom(peerId: String, cb: Callback<String>)
    fun updateProfile(displayName: String, avatar: File?, cb: Callback<String>)
    fun members(peerId: String, cb: Callback<List<UserInfo>>)
    fun deleteMessage(s: Session, m: Msg)

    @Throws(Exception::class)
    fun openMedia(url: String): InputStream

    /** 补全会话头像/类型等元数据；不支持的后端可以什么都不做。 */
    fun enrichSession(s: Session, cb: Callback<Session>) {
    }

    /** 会话能力描述，用于界面提示（只读）。 */
    fun capabilityNote(): String
}
