package com.luogen.weavechat.core

/** 某个会话里一个成员当前共享的实时位置。 */
class LiveLocation {
    @JvmField var accountId: String = ""
    @JvmField var peerId: String = ""
    @JvmField var liveId: String = ""
    @JvmField var userId: String = ""
    @JvmField var userName: String = ""
    @JvmField var lat: Double = 0.0
    @JvmField var lon: Double = 0.0
    @JvmField var accuracy: Double = 0.0
    @JvmField var updatedAt: Long = 0
    @JvmField var expiresAt: Long = 0
    @JvmField var active: Boolean = true

    fun fresh(): Boolean = active && expiresAt > System.currentTimeMillis()
}
