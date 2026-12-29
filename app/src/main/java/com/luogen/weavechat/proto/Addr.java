package com.luogen.weavechat.proto;

import java.util.regex.Pattern;

/** 地址识别：Matrix 与 XMPP 是两套独立网络，先说清地址属于谁，再决定发不发请求。 */
public final class Addr {

    public static final int UNKNOWN = 0;
    public static final int MATRIX = 1;
    public static final int XMPP = 2;

    private static final Pattern MATRIX_ID = Pattern.compile("^@[^\\s:]+:[^\\s]+$");
    /** 新版不透明房间 ID：!opaque（没有冒号）；# 别名仍然必须带 :server。 */
    private static final Pattern MATRIX_ROOM = Pattern.compile("^![^\\s]+$");
    private static final Pattern MATRIX_ROOM_ALIAS = Pattern.compile("^#[^\\s:]+:[^\\s]+$");
    private static final Pattern XMPP_JID = Pattern.compile("^[^\\s@]+@[^\\s@]+$");
    // XMPP 的 localpart 由服务器按 PRECIS 规则决定，中文名在部分服务器上确实能注册成功；
    // 这里只挡空格/@ 这种结构错误，不再把非 ASCII 直接判死，最终以服务器返回为准。
    private static final Pattern XMPP_LOCAL = Pattern.compile("^[^\\s@]{1,64}$");
    private static final Pattern DOMAIN = Pattern.compile("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern URL = Pattern.compile("^https?://.+", Pattern.CASE_INSENSITIVE);

    private Addr() {
    }

    /** 判断一段输入看起来属于哪个网络。 */
    public static int of(String raw) {
        if (raw == null) return UNKNOWN;
        String s = raw.trim();
        if (s.isEmpty()) return UNKNOWN;
        if (MATRIX_ID.matcher(s).matches() || isMatrixRoom(s)) return MATRIX;
        if (s.startsWith("matrix:") || s.contains("matrix.to")) return MATRIX;
        if (s.startsWith("xmpp:")) return XMPP;
        if (XMPP_JID.matcher(s).matches()) return XMPP;
        return UNKNOWN;
    }

    /** XMPP 的 localpart 只能是 ASCII；中文、空格、全角字符服务器会直接拒绝。 */
    public static boolean validXmppJid(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        int at = s.indexOf('@');
        if (at <= 0 || at != s.lastIndexOf('@')) return false;
        if (!XMPP_LOCAL.matcher(s.substring(0, at)).matches()) return false;
        String dom = s.substring(at + 1);
        int slash = dom.indexOf('/');
        if (slash >= 0) dom = dom.substring(0, slash);
        return DOMAIN.matcher(dom).matches();
    }

    /**
     * 房间地址：老格式 #alias:server / !opaque:server，以及新版不透明房间 ID !opaque（没有冒号）。
     * 房间 ID 是服务器生成的，不能拿用户名校验去卡它。
     */
    public static boolean isMatrixRoom(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        return MATRIX_ROOM.matcher(s).matches() || MATRIX_ROOM_ALIAS.matcher(s).matches();
    }

    /** Matrix 的 user id 必须是 @local:server；房间见 isMatrixRoom。 */
    public static boolean validMatrixId(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        if (isMatrixRoom(s)) return true;
        if (!MATRIX_ID.matcher(s).matches()) return false;
        String dom = s.substring(s.indexOf(':') + 1);
        return dom.contains(".") && !dom.contains(" ");
    }

    /** 输入像人名而不是地址时给一句人能看懂的提示；没问题返回 null。 */
    public static String problem(String raw, boolean matrix) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return "先输入要搜的内容";
        if (matrix) {
            if (s.startsWith("#") || s.startsWith("!")) {
                return isMatrixRoom(s) ? null
                        : "这个房间地址里有空格或换行，复制完整一点再试";
            }
            if (s.startsWith("@")) {
                return validMatrixId(s) ? null
                        : "这个 Matrix 地址不完整：要写成 @名字:服务器，冒号后面是服务器域名";
            }
            return null; // 普通关键词，可以拿去搜公开资料
        }
        if (s.contains("@")) {
            if (validXmppJid(s)) return null;
            return "这个 XMPP 地址不完整：要写成 用户名@服务器，服务器要带点，例如 luogen@jabber.fr";
        }
        return null;
    }

    public static boolean isUrl(String s) {
        return s != null && URL.matcher(s.trim()).matches();
    }

    public static String host(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.startsWith("xmpp:")) s = s.substring(5);
        if (s.startsWith("http")) {
            try {
                return android.net.Uri.parse(s).getHost() == null ? s : android.net.Uri.parse(s).getHost();
            } catch (Exception ignored) {
                return s;
            }
        }
        int at = s.indexOf('@');
        if (at >= 0) s = s.substring(at + 1);
        int slash = s.indexOf('/');
        if (slash > 0) s = s.substring(0, slash);
        int colon = s.indexOf(':');
        if (colon > 0) s = s.substring(0, colon);
        return s;
    }

    public static String protocolName(int p) {
        return p == MATRIX ? "Matrix" : p == XMPP ? "XMPP" : "未知协议";
    }
}
