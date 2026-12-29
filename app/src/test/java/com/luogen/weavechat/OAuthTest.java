package com.luogen.weavechat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.proto.OAuth;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** 用本地假 MAS 验证：发现 → 动态注册 → 授权 URL → 换令牌 → whoami → 续期 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class OAuthTest {

    private ServerSocket server;
    private String base;
    private Thread loop;

    @Before
    public void up() throws Exception {
        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + server.getLocalPort();
        loop = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket s = server.accept()) {
                    s.setSoTimeout(5000);
                    handle(s);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }, "fake-mas");
        loop.start();
    }

    @After
    public void down() {
        try {
            server.close();
        } catch (Exception ignored) {
        }
    }

    private void handle(Socket s) throws Exception {

        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
        String request = in.readLine();
        if (request == null) return;
        String path = request.split(" ")[1];
        int len = 0;
        String line;
        while ((line = in.readLine()) != null && !line.isEmpty()) {
            if (line.toLowerCase().startsWith("content-length:")) {
                len = Integer.parseInt(line.substring(15).trim());
            }
        }
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < len; i++) body.append((char) in.read());
        String json;
        int code = 200;
        if (path.startsWith("/.well-known/openid-configuration")) {
            json = "{\"issuer\":\"" + base + "/\",\"authorization_endpoint\":\"" + base + "/authorize\","
                    + "\"token_endpoint\":\"" + base + "/token\","
                    + "\"registration_endpoint\":\"" + base + "/registration\"}";
        } else if (path.startsWith("/_matrix/client/v1/auth_metadata")) {
            json = "{\"issuer\":\"" + base + "/\",\"authorization_endpoint\":\"" + base + "/authorize\","
                    + "\"token_endpoint\":\"" + base + "/token\","
                    + "\"registration_endpoint\":\"" + base + "/registration\"}";
        } else if (path.startsWith("/registration")) {
            code = 201;
            json = "{\"client_id\":\"client-1\"}";
        } else if (path.startsWith("/token")) {
            if (body.toString().contains("grant_type=refresh_token")) {
                json = "{\"access_token\":\"fresh\",\"refresh_token\":\"r2\",\"expires_in\":300}";
            } else {
                json = "{\"access_token\":\"access-1\",\"refresh_token\":\"r1\",\"expires_in\":300}";
            }
        } else if (path.startsWith("/_matrix/client/v3/account/whoami")) {
            json = "{\"user_id\":\"@luogen:test\",\"device_id\":\"WVCABC\"}";
        } else {
            code = 404;
            json = "{\"error\":\"not found\"}";
        }
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        OutputStream out = s.getOutputStream();
        out.write(("HTTP/1.1 " + code + " OK\r\nContent-Type: application/json\r\nContent-Length: "
                + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(b);
        out.flush();
    }

    @Test
    public void issuerFallbackWhenHomeserverMetadataMissing() throws Exception {
        OAuth.Meta m = OAuth.discoverAny("127.0.0.1:1", "", base);
        assertNotNull(m);
        assertEquals(base + "/authorize", m.authorization);
    }

    @Test
    public void fullFlow() throws Exception {
        OAuth.Meta m = OAuth.discover(base);
        assertNotNull(m);
        assertEquals(base + "/authorize", m.authorization);

        String redirect = "http://127.0.0.1:53211/callback";
        String client = OAuth.register(m, redirect);
        assertEquals("client-1", client);

        String verifier = OAuth.verifier();
        String url = OAuth.authorizeUrl(m, client, redirect, OAuth.scope("WVCABC"),
                "st", OAuth.challenge(verifier));
        assertTrue(url.contains("code_challenge_method=S256"));
        assertTrue(url.contains("urn%3Amatrix%3Aclient%3Aapi%3A*"));
        assertTrue(url.contains("response_type=code"));

        JSONObject tok = OAuth.exchange(m, client, "code-1", redirect, verifier);
        Account a = OAuth.account(base, m, client, tok);
        assertEquals("@luogen:test", a.userId);
        assertEquals("luogen", a.username);
        assertEquals("access-1", a.token);
        assertEquals("r1", a.refreshToken);

        a.tokenExpiry = System.currentTimeMillis() - 1000;
        assertEquals("fresh", OAuth.token(a));
        assertEquals("r2", a.refreshToken);
    }
}
