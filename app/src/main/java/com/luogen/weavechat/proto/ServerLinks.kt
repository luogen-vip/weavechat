package com.luogen.weavechat.proto

/**
 * 各服务器的网页入口。
 *
 * 这里只放“已经核对过”的地址；不知道的服务器不硬拼 #/login 之类的路径，
 * 交给 AuthDiscovery 去探测服务器自己的 .well-known / 网页客户端。
 */
object ServerLinks {

    /** 一个服务器的网页登录、注册、账号管理、重置/注销入口。 */
    class Links {
        @JvmField var login: String = ""
        @JvmField var register: String = ""
        @JvmField var manage: String = ""
        @JvmField var reset: String = ""
        @JvmField var note: String = ""
        /** 地址是核对过的；false 表示探测到的兜底页。 */
        @JvmField var exact: Boolean = false
        fun isEmpty(): Boolean = login.isEmpty() && register.isEmpty() && manage.isEmpty() && reset.isEmpty()
    }

    private fun links(
        login: String = "",
        register: String = "",
        manage: String = "",
        reset: String = "",
        note: String = ""
    ) = Links().also {
        it.login = login
        it.register = register
        it.manage = manage
        it.reset = reset
        it.note = note
        it.exact = true
    }

    /** 已核对过的 Matrix 服务器。键是账号 host（可能带端口，调用方先归一化）。 */
    @JvmStatic
    fun knownMatrix(host: String): Links? {
        val h = host.lowercase().substringBefore(':')
        return when {
            h == "matrix.org" || h.endsWith(".matrix.org") -> links(
                login = "https://app.element.io/#/login",
                register = "https://account.matrix.org/",
                manage = "https://account.matrix.org/",
                reset = "https://account.matrix.org/",
                note = "matrix.org 的账号由 account.matrix.org 统一管理；改密码、看设备、注销都在这里。"
            )
            h == "mozilla.org" || h == "chat.mozilla.org" || h.endsWith(".mozilla.org") ||
                h == "mozilla.modular.im" || h.endsWith(".modular.im") -> links(
                login = "https://chat.mozilla.org/#/login",
                register = "https://chat.mozilla.org/#/register",
                manage = "https://chat.mozilla.org/account/account",
                reset = "https://chat.mozilla.org/account/account",
                note = "Mozilla 聊天账号由 chat.mozilla.org 的账号服务管理，登录会转到 Mozilla 的统一登录。"
            )
            h == "matrix.quassel.io" || h == "quassel.io" -> links(
                login = "https://auth.quassel.io/login",
                register = "https://auth.quassel.io/register?kind=manage_account",
                manage = "https://auth.quassel.io/account/",
                reset = "https://auth.quassel.io/recover",
                note = "quassel.io 使用自己的 MAS 账号服务；注册目前可能只接受邀请，以页面说明为准。"
            )
            h == "tchncs.de" || h == "matrix.tchncs.de" || h.endsWith(".tchncs.de") -> links(
                login = "https://chat.tchncs.de/#/login",
                register = "https://auth.matrix.tchncs.de/register",
                manage = "https://auth.matrix.tchncs.de/account",
                reset = "https://auth.matrix.tchncs.de/recover",
                note = "tchncs.de 的登录页是 chat.tchncs.de，账号管理在 auth.matrix.tchncs.de。"
            )
            h == "matrix.knoten.chat" || h == "knoten.chat" || h == "app.knoten.chat" ||
                h.endsWith(".knoten.chat") -> links(
                login = "https://app.knoten.chat/#/login",
                register = "https://app.knoten.chat/#/register",
                manage = "https://app.knoten.chat/#/settings",
                reset = "https://app.knoten.chat/#/forgot_password",
                note = "knoten.chat 的网页客户端在 app.knoten.chat；登录、注册、账号设置和重置都在这里。"
            )
            h == "envs.net" || h == "matrix.envs.net" || h.endsWith(".envs.net") -> links(
                login = "https://app.element.io/#/login",
                register = "https://account.matrix.org/",
                manage = "https://account.matrix.org/",
                reset = "https://account.matrix.org/",
                note = "envs.net 自己不是独立 Matrix homeserver；它的公开房间在 matrix.org，账号也按 matrix.org 管理。"
            )
            else -> null
        }
    }

    /** 已核对过的 XMPP 服务器。XMPP 没有统一的网页账号管理协议，没有页面的服务器会明确说明。 */
    @JvmStatic
    fun knownXmpp(host: String): Links? {
        val h = host.lowercase().substringBefore(':')
        return when {
            h == "conversations.im" -> links(
                login = "https://account.conversations.im/",
                register = "",
                manage = "https://account.conversations.im/",
                reset = "https://account.conversations.im/",
                note = "conversations.im 没有网页注册表单，注册要在 XMPP 客户端内完成；网页只用于登录和账号管理。"
            )
            h == "jabber.fr" || h == "jabberfr.org" -> links(
                login = "https://jabber.fr/",
                register = "https://jabber.fr/inscription/",
                manage = "https://jabber.fr/",
                reset = "https://jabber.fr/",
                note = "jabber.fr 有网页注册；它没有独立的网页账号管理，改密码要在 XMPP 客户端里做。"
            )
            h == "xmpp.jp" -> links(
                login = "https://www.xmpp.jp/",
                register = "https://www.xmpp.jp/signup?lang=zh-cn",
                manage = "https://www.xmpp.jp/",
                reset = "https://www.xmpp.jp/",
                note = "xmpp.jp 有中文网页注册页；账号管理和改密码以它的网页/客户端说明为准。"
            )
            h == "jabber.org" -> links(
                login = "https://jabber.org/",
                register = "https://register.jabber.org/",
                manage = "https://jabber.org/",
                reset = "https://jabber.org/",
                note = "jabber.org 已停止公开注册；已有账号请用客户端登录，注册页仅作说明。"
            )
            else -> null
        }
    }

    /** 未知服务器：只给服务器主页，不硬拼可能 404 的 #/login。 */
    @JvmStatic
    fun fallback(host: String): Links = Links().also {
        val h = host.trim().substringBefore(':')
        if (h.isNotEmpty()) {
            it.login = "https://$h/"
            it.register = "https://$h/"
            it.manage = "https://$h/"
            it.reset = "https://$h/"
            it.note = "没有探测到这台服务器自己的网页入口；先打开服务器主页，找登录 / 注册 / 账号管理。"
        }
    }
}
