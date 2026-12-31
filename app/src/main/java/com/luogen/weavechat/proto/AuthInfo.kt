package com.luogen.weavechat.proto

/** 一台服务器的登录 / 注册能力：客户端能不能收密码、要不要走网页、网页地址是什么。 */
class AuthInfo {
    @JvmField var protocol: String = ""
    @JvmField var server: String = ""
    @JvmField var baseUrl: String = ""

    /** 能不能在客户端里用账号密码登录 */
    @JvmField var password: Boolean = false

    /** 支持 SSO（浏览器授权 / MAS） */
    @JvmField var sso: Boolean = false

    /** 客户端可以直接注册 */
    @JvmField var registerClient: Boolean = false

    /** 注册需要邀请令牌 */
    @JvmField var registerToken: Boolean = false

    /** 注册被服务器关掉了，只能去网页 */
    @JvmField var registerNeedsWeb: Boolean = false

    /** 这个域名确实是该协议的服务器（探测 /versions 或 XMPP 端口） */
    @JvmField var isServer: Boolean = false

    @JvmField var issuer: String = ""
    @JvmField var loginUrl: String = ""
    @JvmField var registerUrl: String = ""

    /** 账号网页管理：改密码、看设备、注销账号的地址；没有网页管理时为空 */
    @JvmField var accountUrl: String = ""

    /** 重置密码 / 重置账户的地址；没有独立页面时为空 */
    @JvmField var resetUrl: String = ""

    /** 网页地址是探测确认过的；false 表示只是兜底猜测 */
    @JvmField var webVerified: Boolean = false

    @JvmField var note: String = ""
    @JvmField var error: String = ""

    fun hasWebLogin(): Boolean = loginUrl.isNotEmpty()

    fun hasWebRegister(): Boolean = registerUrl.isNotEmpty()
}
