package com.luogen.weavechat.core;

/** 会话（对应一个 Matrix room 或一个 XMPP 联系人/群）。 */
public class Session {
    public String accountId = "";
    public String peerId = "";     // matrix: roomId；xmpp: bare jid 或 muc jid
    public String kind = "dm";     // dm | group
    public String name = "";
    public String avatar = "";
    public long lastTs = 0;
    public String lastText = "";
    public int unread = 0;
    public String presence = "";   // online / away / offline / ""
    public long peerReadTs = 0;    // 对方已读到的时间点
    public String extra = "";
    public boolean joined = true;  // 群是否已加入（邀请中为 false）

    public boolean isGroup() { return "group".equals(kind); }

    /** 私聊时 extra 里记的真实对方 ID；没有就退回 peerId（房间/联系人地址）。 */
    public String address() {
        if (!isGroup() && extra != null) {
            int i = extra.indexOf("peer:");
            if (i >= 0) {
                int end = extra.indexOf(',', i);
                String v = end > 0 ? extra.substring(i + 5, end) : extra.substring(i + 5);
                if (!v.isEmpty()) return v;
            }
        }
        return peerId;
    }
}
