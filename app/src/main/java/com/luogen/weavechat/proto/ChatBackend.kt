package com.luogen.weavechat.proto

import com.luogen.weavechat.core.Msg
import com.luogen.weavechat.core.RoomInfo
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.core.UserInfo
import java.io.File
import java.io.InputStream
import org.json.JSONObject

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

    /** 名片用普通文本 + 自定义元数据发送，其他客户端至少能看到 ID 和链接。 */
    fun sendCard(s: Session, local: Msg) {
        sendText(s, local.body, local)
    }

    /**
     * 设置自己的在线状态和自定义状态。
     * visibility: all（所有人可见）/ contacts（联系人/共同房间可见）/ none（不公开，仍可收发消息）。
     * 协议没有对应能力时返回明确错误，界面不假装成功。
     */
    fun setStatus(presence: String, text: String, visibility: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持设置在线状态")
    }

    /** 主动查询某个用户公开的状态；对方不公开或服务器不允许时返回错误。 */
    fun fetchPresence(userId: String, peerId: String, cb: Callback<Array<String>>) {
        cb.onErr("当前协议不支持查看对方状态")
    }

    /**
     * 位置消息：local.extra 里带 lat/lon/name/liveId 等结构化字段。
     * 默认退回普通文本 geo:，支持原生位置消息的后端会覆盖。
     */
    fun sendLocation(s: Session, local: Msg) {
        val ex = try { JSONObject(local.extra) } catch (_: Exception) { JSONObject() }
        val lat = ex.optDouble("lat", Double.NaN)
        val lon = ex.optDouble("lon", Double.NaN)
        val geo = if (lat.isNaN() || lon.isNaN()) local.body else "geo:$lat,$lon?q=$lat,$lon"
        sendText(s, geo, local)
    }

    /** 实时位置更新：active=false 表示停止共享。默认协议不支持时明确报错。 */
    fun sendLiveLocation(
        s: Session, liveId: String, lat: Double, lon: Double, accuracy: Double,
        active: Boolean, expiresAt: Long, cb: Callback<String>
    ) {
        cb.onErr("当前协议不支持实时位置共享")
    }

    fun supportsLiveLocation(): Boolean = true

    /** eventId 是 Matrix 的消息事件 id；XMPP 传 null 表示「整个会话已读」。 */
    fun markRead(s: Session, eventId: String?)
    fun loadHistory(s: Session, limit: Int)

    /** 上滑继续往前翻；不支持分页的协议退回普通加载。 */
    fun loadMoreHistory(s: Session, limit: Int) {
        loadHistory(s, limit)
    }

    fun joinRoom(idOrAlias: String, cb: Callback<String>)
    /** XMPP 密码房需要密码；Matrix 会忽略这个参数。 */
    fun joinRoom(idOrAlias: String, password: String, cb: Callback<String>) {
        joinRoom(idOrAlias, cb)
    }
    fun searchPublicRooms(q: String, cb: Callback<List<RoomInfo>>)
    fun searchUsers(q: String, cb: Callback<List<UserInfo>>)
    fun addContact(userId: String, cb: Callback<String>)
    fun removeContact(userId: String, cb: Callback<String>)
    fun acceptInvite(roomId: String, cb: Callback<String>)
    fun leaveRoom(peerId: String, cb: Callback<String>)
    fun updateProfile(displayName: String, avatar: File?, cb: Callback<String>)
    /** 只在这个房间/群里显示的名字，不改账号总昵称。 */
    fun setRoomNickname(roomId: String, nickname: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持设置群内昵称")
    }
    /** 恢复默认头像：清空服务器头像并回退到首字母/默认样式。 */
    fun clearAvatar(cb: Callback<String>) {
        cb.onErr("当前协议不支持恢复默认头像")
    }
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

    /** 音视频通话：Matrix 走房间事件，XMPP 走自定义 call 扩展。 */
    fun supportsCalls(): Boolean = false
    fun sendCallEvent(s: Session, type: String, content: JSONObject, cb: Callback<String>) {
        cb.onErr("当前协议或服务器不支持通话")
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

    /** XMPP 额外需要房间密码；Matrix 忽略 password。 */
    fun createRoomEx(
        name: String, topic: String, public: Boolean, encrypted: Boolean,
        joinRule: String, history: String, password: String, cb: Callback<String>
    ) {
        createRoom(name, topic, public, encrypted, joinRule, history, cb)
    }

    /** XMPP MUC 配置；Matrix 用单独的电源/状态接口。 */
    fun setRoomConfig(
        roomId: String, name: String, topic: String, membersOnly: Boolean,
        password: String, history: String, cb: Callback<String>
    ) {
        cb.onErr("当前协议不支持修改群配置")
    }

    /** 邀请某个账号进群；Matrix 是 invite，XMPP 是 MUC 邀请（成员房会先授权成员）。 */
    fun inviteToRoom(roomId: String, userId: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持邀请成员")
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
    /** XMPP 密码房当前保存的密码；Matrix 返回空。 */
    fun roomPassword(roomId: String): String = ""
    fun roomMembersOnly(roomId: String): Boolean = false
    fun roomHistory(roomId: String): String = ""

    /** Matrix 的 join_rule：public / knock / invite；XMPP 返回空。 */
    fun joinRuleOf(peerId: String): String = ""

    /** Matrix 的 history_visibility：joined / shared / world_readable。 */
    fun historyVisibilityOf(peerId: String): String = ""

    /** 当前账号在 Matrix 房间里的 power level；XMPP 返回 -1。 */
    fun myPower(peerId: String): Int = -1

    /** Matrix 房间升级 / 服务器 ACL / 固定消息 / 群头像。 */
    fun upgradeRoom(roomId: String, newVersion: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持房间升级")
    }
    fun setRoomAvatar(roomId: String, file: File, cb: Callback<String>) {
        cb.onErr("当前协议不支持修改群头像")
    }
    fun setRoomAcl(roomId: String, allow: List<String>, deny: List<String>, cb: Callback<String>) {
        cb.onErr("当前协议不支持服务器 ACL")
    }
    fun pinnedEvents(roomId: String, cb: Callback<List<String>>) {
        cb.onErr("当前协议不支持固定消息")
    }
    fun setPinned(roomId: String, eventId: String, pin: Boolean, cb: Callback<String>) {
        cb.onErr("当前协议不支持固定消息")
    }
    fun setRoomJoinRule(roomId: String, rule: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持修改加入方式")
    }
    fun setRoomHistory(roomId: String, visibility: String, cb: Callback<String>) {
        cb.onErr("当前协议不支持修改历史可见性")
    }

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
