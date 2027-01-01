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
        assertEquals("https://chat.mozilla.org/account/account/", mozilla!!.manage)

        val knoten = ServerLinks.knownMatrix("matrix.knoten.chat")
        assertNotNull(knoten)
        // 不能把 knoten.chat 的营销首页或 Element 设置页当账号管理页；
        // 它的 MAS 账号管理实际在 account.knoten.chat。
        assertEquals("https://account.knoten.chat/account/", knoten!!.manage)
        assertEquals("https://account.knoten.chat/login", knoten.login)
        assertEquals("https://account.knoten.chat/recover", knoten.reset)

        val matrix = ServerLinks.knownMatrix("matrix.org")
        assertEquals("https://account.matrix.org/account/", matrix!!.manage)
        assertEquals("https://account.matrix.org/login", matrix.login)
        assertEquals("https://account.matrix.org/recover", matrix.reset)

        val quassel = ServerLinks.knownMatrix("matrix.quassel.io")
        assertEquals("https://auth.quassel.io/account/", quassel!!.manage)
        assertEquals("https://auth.quassel.io/recover", quassel.reset)

        val tchncs = ServerLinks.knownMatrix("tchncs.de")
        assertEquals("https://auth.matrix.tchncs.de/account/", tchncs!!.manage)
        assertEquals("https://auth.matrix.tchncs.de/login", tchncs.login)
    }

    @Test
    fun knownXmppLinksUseRealRegistrationPages() {
        val xmppJp = ServerLinks.knownXmpp("xmpp.jp")
        assertEquals("https://www.xmpp.jp/login", xmppJp!!.login)
        assertEquals("https://www.xmpp.jp/signup?lang=zh-cn", xmppJp.register)
        assertEquals("https://www.xmpp.jp/settings", xmppJp.manage)
        assertEquals("https://www.xmpp.jp/forgot_password?lang=zh-cn", xmppJp.reset)

        val jabberFr = ServerLinks.knownXmpp("jabber.fr")
        assertEquals("https://jabber.fr/inscription/", jabberFr!!.register)
        // 没有网页登录/账号管理页，不能把官网首页伪装成入口。
        assertTrue(jabberFr.login.isEmpty())
        assertTrue(jabberFr.manage.isEmpty())

        val conversations = ServerLinks.knownXmpp("conversations.im")
        assertEquals("https://account.conversations.im/login/", conversations!!.login)
        assertEquals("https://account.conversations.im/", conversations.manage)
        assertEquals("https://account.conversations.im/password-recovery/", conversations.reset)
        assertEquals("https://web.conversations.im/#converse/register", conversations.register)
    }

    @Test
    fun unknownServerDoesNotPretendToHaveElementPages() {
        val links = ServerLinks.fallback("chat.example.org")
        // 未知服务器不提供任何网页入口，尤其是不能把官网首页当成账号管理页。
        assertTrue(links.manage.isEmpty())
        assertTrue(links.login.isEmpty())
        assertTrue(links.register.isEmpty())
        assertTrue(links.reset.isEmpty())
        assertTrue(links.note.contains("官网"))
    }

    @Test
    fun envsNetIsXmppNotMatrix() {
        val m = ServerLinks.knownMatrix("envs.net")
        assertNotNull(m)
        assertTrue(m!!.login.isEmpty())
        assertTrue(m.manage.isEmpty())
        assertTrue(m.note.contains("不是 Matrix"))

        val x = ServerLinks.knownXmpp("envs.net")
        assertNotNull(x)
        assertTrue(x!!.login.isEmpty())
        assertTrue(x.note.contains("XMPP"))
    }
}
