package com.luogen.weavechat.proto;

/** 一台服务器的登录 / 注册能力：客户端能不能收密码、要不要走网页、网页地址是什么。 */
public class AuthInfo {
    public String protocol = "";
    public String server = "";
    public String baseUrl = "";

    /** 能不能在客户端里用账号密码登录 */
    public boolean password = false;
    /** 支持 SSO（浏览器授权 / MAS） */
    public boolean sso = false;
    /** 客户端可以直接注册 */
    public boolean registerClient = false;
    /** 注册需要邀请令牌 */
    public boolean registerToken = false;
    /** 注册被服务器关掉了，只能去网页 */
    public boolean registerNeedsWeb = false;

    /** 这个域名确实是该协议的服务器（探测 /versions 或 XMPP 端口） */
    public boolean isServer = false;

    public String issuer = "";
    public String loginUrl = "";
    public String registerUrl = "";
    /** 网页地址是探测确认过的；false 表示只是兜底猜测 */
    public boolean webVerified = false;

    public String note = "";
    public String error = "";

    public boolean hasWebLogin() {
        return loginUrl != null && !loginUrl.isEmpty();
    }

    public boolean hasWebRegister() {
        return registerUrl != null && !registerUrl.isEmpty();
    }
}
