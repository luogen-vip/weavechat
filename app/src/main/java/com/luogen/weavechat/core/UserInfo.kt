package com.luogen.weavechat.core

/** 搜索到的用户 / 联系人。 */
class UserInfo {
    @JvmField var id: String = ""
    @JvmField var name: String = ""
    @JvmField var avatar: String = ""
    @JvmField var presence: String = ""
    /** 对方公开的自定义状态。 */
    @JvmField var status: String = ""
    @JvmField var friend: Boolean = false

    /** 群成员权限：创建者 / 管理员 / 普通成员 */
    @JvmField var creator: Boolean = false
    @JvmField var admin: Boolean = false
    @JvmField var power: Int = 0
}
