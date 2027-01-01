package com.luogen.weavechat

import org.jxmpp.jid.parts.Localpart
import org.junit.Assert.assertEquals
import org.junit.Test

/** XMPP 的 localpart 是 UTF-8；中文不能在本机被当成“显示名”拦掉。 */
class XmppLocalpartTest {

    @Test
    fun chineseLocalpartIsValid() {
        assertEquals("罗根", Localpart.from("罗根").toString())
    }

    @Test
    fun underscoreAndCjkAreValid() {
        assertEquals("luogen_罗根", Localpart.from("luogen_罗根").toString())
    }
}
