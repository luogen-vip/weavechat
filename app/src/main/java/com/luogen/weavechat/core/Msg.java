package com.luogen.weavechat.core;

/** 一条消息。 */
public class Msg {
    public long id = 0;
    public String accountId = "";
    public String peerId = "";
    public String msgId = "";       // 服务器事件 id / stanza id
    public String localId = "";     // 本地事务 id
    public String senderId = "";
    public String senderName = "";
    public String body = "";
    public long ts = 0;
    public boolean outgoing = false;
    public String kind = "text";    // text | image | file | notice | encrypted
    public String mediaUrl = "";
    public String localPath = "";
    public long mediaSize = 0;
    public String state = "ok";     // ok | sending | failed | redacted
    public boolean readByPeer = false;
    /** 回复：目标消息的事件 id / 本地 id，以及引用摘要 */
    public String replyTo = "";
    public String replySender = "";
    public String replyBody = "";
    public String replyKind = "";
    public String replyMedia = "";
}
