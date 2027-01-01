package com.luogen.weavechat.core

/** 一条消息。 */
class Msg {
    @JvmField var id: Long = 0
    @JvmField var accountId: String = ""
    @JvmField var peerId: String = ""
    @JvmField var msgId: String = ""       // 服务器事件 id / stanza id
    @JvmField var localId: String = ""     // 本地事务 id
    @JvmField var senderId: String = ""
    @JvmField var senderName: String = ""
    @JvmField var body: String = ""
    @JvmField var ts: Long = 0
    @JvmField var outgoing: Boolean = false
    @JvmField var kind: String = "text"    // text | image | file | notice | encrypted
    @JvmField var mediaUrl: String = ""
    @JvmField var localPath: String = ""
    @JvmField var mediaSize: Long = 0
    /** 额外的结构化数据（JSON）：投票、回应表情、富文本、编辑标记、宽高等。 */
    @JvmField var extra: String = ""
    @JvmField var state: String = "ok"     // ok | sending | failed | redacted
    @JvmField var readByPeer: Boolean = false
    /** XEP-0184 只证明“对方设备收到了”，不等于“对方看了”。 */
    @JvmField var delivered: Boolean = false

    /** 回复：目标消息的事件 id / 本地 id，以及引用摘要 */
    @JvmField var replyTo: String = ""
    @JvmField var replySender: String = ""
    @JvmField var replyBody: String = ""
    @JvmField var replyKind: String = ""
    @JvmField var replyMedia: String = ""
}
