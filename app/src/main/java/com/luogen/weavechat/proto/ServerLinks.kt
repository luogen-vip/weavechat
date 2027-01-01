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
                login = "https://account.matrix.org/login",
                register = "https://account.matrix.org/register",
                manage = "https://account.matrix.org/account/",
                reset = "https://account.matrix.org/recover",
                note = "matrix.org 的账号由 account.matrix.org 的 MAS 统一管理；登录、注册、设备、注销和密码恢复都在这里。"
            )
            h == "mozilla.org" || h == "chat.mozilla.org" || h.endsWith(".mozilla.org") ||
                h == "mozilla.modular.im" || h.endsWith(".modular.im") -> links(
                login = "https://chat.mozilla.org/#/login",
                register = "https://chat.mozilla.org/#/register",
                manage = "https://chat.mozilla.org/account/account/",
                reset = "https://chat.mozilla.org/account/recover",
                note = "Mozilla 聊天账号由 chat.mozilla.org 的账号服务管理，登录会转到 Mozilla 的统一登录。其账号恢复页当前显示 Account recovery is disabled；需要重置时只能走 Mozilla 账号支持，客户端无法绕过。"
            )
            h == "matrix.quassel.io" || h == "quassel.io" -> links(
                login = "https://auth.quassel.io/login",
                register = "https://auth.quassel.io/register",
                manage = "https://auth.quassel.io/account/",
                reset = "https://auth.quassel.io/recover",
                note = "quassel.io 使用自己的 MAS 账号服务；注册是否开放以注册页说明为准。"
            )
            h == "tchncs.de" || h == "matrix.tchncs.de" || h.endsWith(".tchncs.de") -> links(
                login = "https://auth.matrix.tchncs.de/login",
                register = "https://auth.matrix.tchncs.de/register",
                manage = "https://auth.matrix.tchncs.de/account/",
                reset = "https://auth.matrix.tchncs.de/recover",
                note = "tchncs.de 的账号登录、注册、管理和重置都在 auth.matrix.tchncs.de。"
            )
            h == "matrix.knoten.chat" || h == "knoten.chat" || h == "app.knoten.chat" ||
                h.endsWith(".knoten.chat") -> links(
                login = "https://account.knoten.chat/login",
                register = "https://account.knoten.chat/register",
                manage = "https://account.knoten.chat/account/",
                reset = "https://account.knoten.chat/recover",
                note = "knoten.chat 的账号服务是 account.knoten.chat；app.knoten.chat 只是 Element 网页客户端。该服务器的账号恢复当前显示 Account recovery is disabled。"
            )
            h == "envs.net" -> links(
                note = "envs.net 不是 Matrix homeserver；它的聊天主网络是 XMPP，账号是 shell 账号。请在 XMPP 登录页选择它，不要按 Matrix 登录。"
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
                login = "https://account.conversations.im/login/",
                register = "https://web.conversations.im/#converse/register",
                manage = "https://account.conversations.im/",
                reset = "https://account.conversations.im/password-recovery/",
                note = "conversations.im 的登录和密码恢复在自己的账号站；账号页登录后管理资料。网页注册由 web.conversations.im 的注册页完成。"
            )
            h == "jabber.fr" || h == "jabberfr.org" -> links(
                register = "https://jabber.fr/inscription/",
                note = "jabber.fr 只有网页注册入口；它没有网页登录和网页账号管理，登录和改密码请在 XMPP 客户端里做。"
            )
            h == "xmpp.jp" -> links(
                login = "https://www.xmpp.jp/login",
                register = "https://www.xmpp.jp/signup?lang=zh-cn",
                manage = "https://www.xmpp.jp/settings",
                reset = "https://www.xmpp.jp/forgot_password?lang=zh-cn",
                note = "xmpp.jp 有中文网页登录、注册、设置和找回密码页。"
            )
            h == "jabber.org" -> links(
                register = "https://register.jabber.org/",
                note = "jabber.org 已停止公开注册，也没有网页登录和账号管理；已有账号请用 XMPP 客户端登录。"
            )
            h == "envs.net" || h == "xmpp.envs.net" -> links(
                note = "envs.net 的聊天主网络是 XMPP，不是 Matrix；账号就是 envs.net 的 shell 账号，用 shell 密码在 XMPP 客户端登录。它没有独立的网页登录、注册或重置页，改密码请走 envs.net 的 shell 账号管理。"
            )
            else -> null
        }
    }

    /** 未知服务器：不提供任何“看起来像账号页”的首页兜底，只在说明里提示去服务器官网确认。 */
    @JvmStatic
    fun fallback(host: String): Links = Links().also {
        val h = host.trim().substringBefore(':')
        if (h.isNotEmpty()) {
            it.note = "没有探测到这台服务器自己的网页登录、注册、账号管理或重置页；请打开 $h 的官网按说明操作，不要把官网首页当成账号页。"
        }
    }
}
