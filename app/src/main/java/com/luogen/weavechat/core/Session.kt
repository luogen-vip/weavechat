package com.luogen.weavechat.core

/** 会话（对应一个 Matrix room 或一个 XMPP 联系人/群）。 */
class Session {
    @JvmField var accountId: String = ""
    @JvmField var peerId: String = ""     // matrix: roomId；xmpp: bare jid 或 muc jid
    @JvmField var kind: String = "dm"     // dm | group
    @JvmField var name: String = ""
    @JvmField var avatar: String = ""
    @JvmField var lastTs: Long = 0
    @JvmField var lastText: String = ""
    @JvmField var unread: Int = 0
    @JvmField var presence: String = ""   // online / away / busy / offline / ""
    /** 对方公开的自定义状态，例如「在开会」「路上」。 */
    @JvmField var status: String = ""
    @JvmField var peerReadTs: Long = 0    // 对方已读到的时间点
    @JvmField var extra: String = ""
    @JvmField var joined: Boolean = true  // 群是否已加入（邀请中为 false）
    /**
     * 两人 Matrix 房间里的另一方。不是把房间改成私聊：房间仍是房间，成员/权限/加密
     * 全部保留；这两个字段只用于“按私聊样式显示”的头像、名字和状态查询。
     */
    @JvmField var peer2Id: String = ""
    @JvmField var peer2Name: String = ""
    @JvmField var peer2Avatar: String = ""

    fun isGroup(): Boolean = "group" == kind

    /** 私聊时 extra 里记的真实对方 ID；没有就退回 peerId（房间/联系人地址）。 */
    fun address(): String {
        if (!isGroup()) {
            val i = extra.indexOf("peer:")
            if (i >= 0) {
                val end = extra.indexOf(',', i)
                val v = if (end > 0) extra.substring(i + 5, end) else extra.substring(i + 5)
                if (v.isNotEmpty()) return v
            }
        }
        return peerId
    }
}
