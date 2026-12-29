package com.luogen.weavechat.proto;

import com.luogen.weavechat.core.Msg;
import com.luogen.weavechat.core.RoomInfo;
import com.luogen.weavechat.core.Session;
import com.luogen.weavechat.core.UserInfo;

import java.io.File;
import java.io.InputStream;
import java.util.List;

/** 协议适配层：Matrix 与 XMPP 各自实现一套，界面只依赖这个接口。 */
public interface ChatBackend {

    interface Callback<T> {
        void onOk(T value);

        void onErr(String message);
    }

    void connect();

    void disconnect();

    void logout();

    boolean isConnected();

    void sendText(Session s, String text, Msg local);

    void sendImage(Session s, File file, Msg local);

    void sendFile(Session s, File file, Msg local);

    void sendTyping(String peerId, boolean typing);

    /** eventId 是 Matrix 的消息事件 id；XMPP 传 null 表示「整个会话已读」。 */
    void markRead(Session s, String eventId);

    void loadHistory(Session s, int limit);

    /** 上滑继续往前翻；不支持分页的协议退回普通加载。 */
    default void loadMoreHistory(Session s, int limit) {
        loadHistory(s, limit);
    }

    void joinRoom(String idOrAlias, Callback<String> cb);

    void searchPublicRooms(String q, Callback<List<RoomInfo>> cb);

    void searchUsers(String q, Callback<List<UserInfo>> cb);

    void addContact(String userId, Callback<String> cb);

    void removeContact(String userId, Callback<String> cb);

    void acceptInvite(String roomId);

    void leaveRoom(String peerId);

    void updateProfile(String displayName, File avatar, Callback<String> cb);

    void members(String peerId, Callback<List<UserInfo>> cb);

    void deleteMessage(Session s, Msg m);

    InputStream openMedia(String url) throws Exception;

    /** 补全会话头像/类型等元数据；不支持的后端可以什么都不做。 */
    default void enrichSession(Session s, Callback<Session> cb) {
    }

    /** 会话能力描述，用于界面提示（只读）。 */
    String capabilityNote();
}
