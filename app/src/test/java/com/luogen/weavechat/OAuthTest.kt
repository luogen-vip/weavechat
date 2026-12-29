package com.luogen.weavechat

import com.luogen.weavechat.proto.OAuth
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

/** 用本地假 MAS 验证：发现 → 动态注册 → 授权 URL → 换令牌 → whoami → 续期 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OAuthTest {

    private lateinit var server: ServerSocket
    private lateinit var base: String
    private lateinit var loop: Thread

    @Before
    fun up() {
        server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        base = "http://127.0.0.1:" + server.localPort
        loop = Thread({
            while (!server.isClosed) {
                try {
                    server.accept().use { s ->
                        s.soTimeout = 5000
                        handle(s)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }, "fake-mas")
        loop.start()
    }

    @After
    fun down() {
        try {
            server.close()
        } catch (_: Exception) {
        }
    }

    private fun handle(s: Socket) {
        val input = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1))
        val request = input.readLine() ?: return
        val path = request.split(" ")[1]
        var len = 0
        while (true) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            if (line.lowercase().startsWith("content-length:")) {
                len = line.substring(15).trim().toInt()
            }
        }
        val body = StringBuilder()
        for (i in 0 until len) body.append(input.read().toChar())
        val json: String
        var code = 200
        if (path.startsWith("/.well-known/openid-configuration")) {
            json = "{\"issuer\":\"$base/\",\"authorization_endpoint\":\"$base/authorize\"," +
                "\"token_endpoint\":\"$base/token\"," +
                "\"registration_endpoint\":\"$base/registration\"}"
        } else if (path.startsWith("/_matrix/client/v1/auth_metadata")) {
            json = "{\"issuer\":\"$base/\",\"authorization_endpoint\":\"$base/authorize\"," +
                "\"token_endpoint\":\"$base/token\"," +
                "\"registration_endpoint\":\"$base/registration\"}"
        } else if (path.startsWith("/registration")) {
            code = 201
            json = "{\"client_id\":\"client-1\"}"
        } else if (path.startsWith("/token")) {
            json = if (body.contains("grant_type=refresh_token")) {
                "{\"access_token\":\"fresh\",\"refresh_token\":\"r2\",\"expires_in\":300}"
            } else {
                "{\"access_token\":\"access-1\",\"refresh_token\":\"r1\",\"expires_in\":300}"
            }
        } else if (path.startsWith("/_matrix/client/v3/account/whoami")) {
            json = "{\"user_id\":\"@luogen:test\",\"device_id\":\"WVCABC\"}"
        } else {
            code = 404
            json = "{\"error\":\"not found\"}"
        }
        val b = json.toByteArray(StandardCharsets.UTF_8)
        val out = s.getOutputStream()
        out.write(
            ("HTTP/1.1 $code OK\r\nContent-Type: application/json\r\nContent-Length: " +
                b.size + "\r\nConnection: close\r\n\r\n").toByteArray(StandardCharsets.UTF_8)
        )
        out.write(b)
        out.flush()
    }

    @Test
    fun issuerFallbackWhenHomeserverMetadataMissing() {
        val m = OAuth.discoverAny("127.0.0.1:1", "", base)
        assertNotNull(m)
        assertEquals("$base/authorize", m!!.authorization)
    }

    @Test
    fun fullFlow() {
        val m = OAuth.discover(base)
        assertNotNull(m)
        assertEquals("$base/authorize", m!!.authorization)

        val redirect = "http://127.0.0.1:53211/callback"
        val client = OAuth.register(m, redirect)
        assertEquals("client-1", client)

        val verifier = OAuth.verifier()
        val url = OAuth.authorizeUrl(
            m, client, redirect, OAuth.scope("WVCABC"),
            "st", OAuth.challenge(verifier)
        )
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("urn%3Amatrix%3Aclient%3Aapi%3A*"))
        assertTrue(url.contains("response_type=code"))

        val tok: JSONObject = OAuth.exchange(m, client, "code-1", redirect, verifier)
        val a = OAuth.account(base, m, client, tok)
        assertEquals("@luogen:test", a.userId)
        assertEquals("luogen", a.username)
        assertEquals("access-1", a.token)
        assertEquals("r1", a.refreshToken)

        a.tokenExpiry = System.currentTimeMillis() - 1000
        assertEquals("fresh", OAuth.token(a))
        assertEquals("r2", a.refreshToken)
    }
}
