package com.luogen.weavechat

import com.luogen.weavechat.proto.Jingle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JingleTest {
    private val offer = """
        v=0
        o=- 1 2 IN IP4 127.0.0.1
        s=-
        t=0 0
        a=group:BUNDLE audio
        m=audio 9 RTP/SAVPF 111
        c=IN IP4 0.0.0.0
        a=mid:audio
        a=sendrecv
        a=rtcp-mux
        a=ice-ufrag:abcd
        a=ice-pwd:secret
        a=fingerprint:sha-256 AA:BB:CC
        a=setup:actpass
        a=rtpmap:111 opus/48000/2
        a=fmtp:111 minptime=10;useinbandfec=1
        a=candidate:1 1 UDP 2122260223 192.168.1.2 54321 typ host
    """.trimIndent()

    @Test
    fun convertsSdpToJingleAndBack() {
        val j = Jingle.fromSdp("session-initiate", "call1", "a@b/c", offer, false)
        assertNotNull(j)
        assertEquals("session-initiate", j!!.getAttributeValue("action"))
        assertEquals("call1", j.getAttributeValue("sid"))
        val content = j.getFirstElement("content", Jingle.NS_JINGLE)
        assertNotNull(content)
        val desc = content!!.getFirstElement("description", Jingle.NS_RTP)
        assertNotNull(desc)
        assertEquals("audio", desc!!.getAttributeValue("media"))
        val tr = content.getFirstElement("transport", Jingle.NS_ICE)
        assertNotNull(tr)
        assertEquals("abcd", tr!!.getAttributeValue("ufrag"))
        assertEquals(1, tr.getElements("candidate", Jingle.NS_ICE).size)
        val sdp = Jingle.toSdp(j)
        assertNotNull(sdp)
        assertTrue(sdp!!.contains("m=audio 9 RTP/SAVPF 111"))
        assertTrue(sdp, sdp.contains("a=rtpmap:111 opus/48000/2"))
        assertTrue(sdp.contains("a=ice-ufrag:abcd"))
        assertTrue(sdp.contains("a=fingerprint:sha-256 AA:BB:CC"))
        // DTLS 角色必须原样带回；以前固定成 active，和 Conversations 的 passive
        // 撞在一起会握手失败，表现是能接通但一直没有声音。
        assertTrue(sdp, sdp.contains("a=setup:actpass"))
        assertTrue(sdp.contains("a=candidate:1 1 UDP 2122260223 192.168.1.2 54321 typ host"))
    }
}
