package com.luogen.weavechat.core

/** 可加入的公开房间/群。 */
class RoomInfo {
    @JvmField var id: String = ""
    @JvmField var name: String = ""
    @JvmField var topic: String = ""
    @JvmField var avatar: String = ""
    @JvmField var members: Int = 0
    @JvmField var joined: Boolean = false

    /** Matrix join_rule：public / knock / invite / restricted；目录没给时为空。 */
    @JvmField var joinRule: String = ""
}
