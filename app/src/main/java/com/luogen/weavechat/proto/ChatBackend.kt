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

    /** 语音消息：默认按普通文件发送，支持原生音频类型的后端会覆盖。 */
    fun sendAudio(s: Session, file: File, local: Msg) = sendFile(s, file, local)

    /** 视频：默认按普通文件发送，Matrix 会发成 m.video。 */
    fun sendVideo(s: Session, file: File, local: Msg) = sendFile(s, file, local)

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

    /** 真投票需要协议支持；支持的后端覆盖这些方法，界面据此决定是否显示入口。 */
    fun supportsPolls(): Boolean = false
    fun sendPoll(s: Session, question: String, options: List<String>, maxSelections: Int, disclosed: Boolean, cb: Callback<String>) {
        cb.onErr("当前协议或服务器不支持投票")
    }
    fun votePoll(s: Session, pollEventId: String, optionIds: List<String>, cb: Callback<String>) {
        cb.onErr("当前协议或服务器不支持投票")
    }

    /** 表情回应。 */
    fun endPoll(s: Session, pollEventId: String, cb: Callback<String>) {
        cb.onErr("当前协议或服务器不支持结束投票")
    }

    fun supportsReactions(): Boolean = false
    fun sendReaction(s: Session, targetEventId: String, key: String, cb: Callback<String>) {
        cb.onErr("当前协议或服务器不支持表情回应")
    }
    fun removeReaction(s: Session, targetEventId: String, key: String, cb: Callback<String>) {
        cb.onErr("当前协议或服务器不支持取消表情回应")
    }

    /** 编辑自己发过的消息。 */
    fun supportsEdits(): Boolean = false
    fun sendEdit(s: Session, targetEventId: String, newBody: String, cb: Callback<String>) {
        cb.onErr("当前协议或服务器不支持消息编辑")
    }

    @Throws(Exception::class)
    fun openMedia(url: String): InputStream

    /** 补全会话头像/类型等元数据；不支持的后端可以什么都不做。 */
    fun enrichSession(s: Session, cb: Callback<Session>) {
    }

    /** 是否能由本客户端创建群/房间。 */
    fun supportsRoomCreation(): Boolean = false
    fun createRoom(name: String, topic: String, public: Boolean, encrypted: Boolean, cb: Callback<String>) {
        createRoom(
            name, topic, public, encrypted,
            if (public) "public" else "invite",
            if (public) "shared" else "invited",
            cb
        )
    }

    /** joinRule: public / knock / invite；history: joined / shared / world_readable。 */
    open fun createRoom(
        name: String, topic: String, public: Boolean, encrypted: Boolean,
        joinRule: String, history: String, cb: Callback<String>
    ) {
        cb.onErr("当前协议或服务器不支持在客户端创建房间")
    }

    /** 群主题/简介；协议没有就返回空。 */
    fun topicOf(peerId: String): String = ""

    /** Matrix 的 join_rule：public / knock / invite；XMPP 返回空。 */
    fun joinRuleOf(peerId: String): String = ""

    /** Matrix 的 history_visibility：joined / shared / world_readable。 */
    fun historyVisibilityOf(peerId: String): String = ""

    /** 当前账号在 Matrix 房间里的 power level；XMPP 返回 -1。 */
    fun myPower(peerId: String): Int = -1

    fun kickUser(roomId: String, userId: String, reason: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持移出成员")
    }

    fun banUser(roomId: String, userId: String, reason: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持封禁成员")
    }

    fun unbanUser(roomId: String, userId: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持解除封禁")
    }

    fun setRoomMute(roomId: String, muted: Boolean, cb: Callback<String>) {
        cb.onErr("当前协议不支持全员禁言")
    }

    fun setRoomName(roomId: String, name: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持修改群名称")
    }

    fun setRoomTopic(roomId: String, topic: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持修改群简介")
    }

    /** 当前会话是否端到端加密。 */
    fun isEncrypted(peerId: String): Boolean = false

    /** 会话能力描述，用于界面提示（只读）。 */
    fun capabilityNote(): String
}
