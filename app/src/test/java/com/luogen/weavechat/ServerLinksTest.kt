package com.luogen.weavechat

import com.luogen.weavechat.proto.ServerLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerLinksTest {

    @Test
    fun knownMatrixLinksAreSpecific() {
        val mozilla = ServerLinks.knownMatrix("mozilla.modular.im")
        assertNotNull(mozilla)
        assertEquals("https://chat.mozilla.org/account/account", mozilla!!.manage)

        val knoten = ServerLinks.knownMatrix("matrix.knoten.chat")
        assertNotNull(knoten)
        // 不能把 knoten.chat 的营销首页当账号管理页；它的 Element 在 app.knoten.chat。
        assertEquals("https://app.knoten.chat/#/settings", knoten!!.manage)
        assertEquals("https://app.knoten.chat/#/forgot_password", knoten.reset)

        val matrix = ServerLinks.knownMatrix("matrix.org")
        assertEquals("https://account.matrix.org/", matrix!!.manage)
        assertEquals("https://app.element.io/#/login", matrix.login)

        val quassel = ServerLinks.knownMatrix("matrix.quassel.io")
        assertEquals("https://auth.quassel.io/account/", quassel!!.manage)
        assertEquals("https://auth.quassel.io/recover", quassel.reset)

        val tchncs = ServerLinks.knownMatrix("tchncs.de")
        assertEquals("https://auth.matrix.tchncs.de/account", tchncs!!.manage)
        assertEquals("https://chat.tchncs.de/#/login", tchncs.login)
    }

    @Test
    fun knownXmppLinksUseRealRegistrationPages() {
        val xmppJp = ServerLinks.knownXmpp("xmpp.jp")
        assertEquals("https://www.xmpp.jp/signup?lang=zh-cn", xmppJp!!.register)

        val jabberFr = ServerLinks.knownXmpp("jabber.fr")
        assertEquals("https://jabber.fr/inscription/", jabberFr!!.register)
        // 没有网页登录/账号管理页，不能把官网首页伪装成入口。
        assertTrue(jabberFr.login.isEmpty())
        assertTrue(jabberFr.manage.isEmpty())

        val conversations = ServerLinks.knownXmpp("conversations.im")
        assertEquals("https://account.conversations.im/", conversations!!.manage)
        // 这个服务器没有网页注册表单，不能把账号页当成注册页。
        assertTrue(conversations.register.isEmpty())
    }

    @Test
    fun unknownServerDoesNotPretendToHaveElementPages() {
        val links = ServerLinks.fallback("chat.example.org")
        assertEquals("https://chat.example.org/", links.manage)
        assertTrue(links.login.isEmpty())
        assertTrue(links.register.isEmpty())
        assertTrue(links.note.contains("主页"))
    }
}
