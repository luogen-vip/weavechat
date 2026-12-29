package com.luogen.weavechat.proto;

import android.content.Context;
import android.util.Base64;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.core.Session;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.matrix.rustcomponents.sdk.crypto.DecryptionException;
import org.matrix.rustcomponents.sdk.crypto.DeviceLists;
import org.matrix.rustcomponents.sdk.crypto.EncryptionSettings;
import org.matrix.rustcomponents.sdk.crypto.EventEncryptionAlgorithm;
import org.matrix.rustcomponents.sdk.crypto.HistoryVisibility;
import org.matrix.rustcomponents.sdk.crypto.OlmMachine;
import org.matrix.rustcomponents.sdk.crypto.OutgoingVerificationRequest;
import org.matrix.rustcomponents.sdk.crypto.Sas;
import org.matrix.rustcomponents.sdk.crypto.Request;
import org.matrix.rustcomponents.sdk.crypto.RequestType;
import org.matrix.rustcomponents.sdk.crypto.RoomKeyCounts;
import org.matrix.rustcomponents.sdk.crypto.RoomKeyInfo;
import org.matrix.rustcomponents.sdk.crypto.SyncChangesResult;
import uniffi.matrix_sdk_crypto.DecryptionSettings;
import uniffi.matrix_sdk_crypto.TrustRequirement;

/**
 * 端到端加密：把网络层留给 MatrixBackend，Olm/Megolm、设备密钥、密钥分发、
 * 解密全部交给 Matrix 官方 Rust 加密核心（matrix-sdk-crypto）。
 *
 * 不做“自己写密码学”。本类只负责：
 * 1. 初始化 OlmMachine（本地加密库，口令由 Keystore 保护）；
 * 2. 把 /sync 里的 to-device、device_lists、one-time key 计数喂给它；
 * 3. 把它产生的请求（keys/upload、keys/query、keys/claim、sendToDevice、send）发出去；
 * 4. 发消息前加密，收消息后解密。
 */
final class MatrixCrypto {

    private static final String ALG = "m.megolm.v1.aes-sha2";

    private final MatrixBackend backend;
    private final Account acc;
    private final Core core;
    private final OlmMachine machine;
    private final DecryptionSettings decryptSettings =
            new DecryptionSettings(TrustRequirement.UNTRUSTED);
    private final long[] lastKeyRequest = new long[1];
    private long lastRequestAt = 0;
    private volatile String lastError = "";
    private volatile String lastDecryptError = "";
    private volatile boolean warnedKeyUpload = false;
    private final Map<String, org.matrix.rustcomponents.sdk.crypto.VerificationRequest> vreqs = new LinkedHashMap<>();
    private final Map<String, Sas> sasMap = new LinkedHashMap<>();

    static MatrixCrypto create(MatrixBackend backend, Account acc, Core core) throws Exception {
        String pass = acc.cryptoPass;
        if (pass == null || pass.isEmpty()) {
            byte[] raw = new byte[32];
            new SecureRandom().nextBytes(raw);
            pass = Base64.encodeToString(raw, Base64.NO_WRAP);
            acc.cryptoPass = pass;
            core.accounts.save(acc);
        }
        // 目录带上真实 deviceId：设备身份换了就换一套全新加密库，
        // 避免旧 deviceId 的密钥、会话和账户状态互相污染。
        File dir = new File(core.context().getFilesDir(),
                "crypto/" + safe(acc.userId) + "-" + acc.id + "-" + safe(acc.deviceId));
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建加密存储目录");
        OlmMachine m = new OlmMachine(acc.userId, acc.deviceId, dir.getAbsolutePath(), pass);
        MatrixCrypto c = new MatrixCrypto(backend, acc, core, m);
        c.pump();
        return c;
    }

    private MatrixCrypto(MatrixBackend backend, Account acc, Core core, OlmMachine machine) {
        this.backend = backend;
        this.acc = acc;
        this.core = core;
        this.machine = machine;
    }

    private static String safe(String s) {
        return s == null ? "account" : s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    synchronized void receiveSync(JSONObject sync) throws Exception {
        JSONObject td = sync.optJSONObject("to_device");
        JSONArray events = td == null ? null : td.optJSONArray("events");
        String toDevice = events == null ? "[]" : events.toString();

        JSONObject dl = sync.optJSONObject("device_lists");
        List<String> changed = strList(dl == null ? null : dl.optJSONArray("changed"));
        List<String> left = strList(dl == null ? null : dl.optJSONArray("left"));
        DeviceLists lists = new DeviceLists(changed, left);

        Map<String, Integer> counts = new HashMap<>();
        JSONObject kc = sync.optJSONObject("device_one_time_keys_count");
        if (kc != null) {
            java.util.Iterator<String> it = kc.keys();
            while (it.hasNext()) {
                String k = it.next();
                counts.put(k, kc.optInt(k));
            }
        }
        List<String> fallback = strList(sync.optJSONArray("device_unused_fallback_key_types"));
        String next = sync.optString("next_batch", "");

        SyncChangesResult res = machine.receiveSyncChanges(toDevice, lists, counts,
                fallback, next, decryptSettings);
        if (res.getRoomKeyInfos() != null) {
            for (RoomKeyInfo info : res.getRoomKeyInfos()) {
                if (info.getRoomId() == null) continue;
                String rid = info.getRoomId();
                // 新收到的房间密钥可能正好能解开之前的占位消息：删占位、拉历史、刷界面
                core.db.deleteUndecryptable(acc.id, rid);
                Session s = core.db.session(acc.id, rid);
                if (s != null) backend.loadHistory(s, 100);
                core.dispatchMessages(acc.id, rid);
            }
        }
        pump();
    }

    /** 发消息前调用：确保房间密钥已分发给所有成员设备，然后返回 m.room.encrypted 的 content。 */
    synchronized JSONObject encryptForRoom(String roomId, JSONObject clear) throws Exception {
        List<String> users = backend.memberIds(roomId);
        if (users.isEmpty()) users.add(acc.userId);
        // 设备密钥查询/一次性密钥认领可能要来回几轮，别只发一次就急着加密
        for (int i = 0; i < 4; i++) {
            Request missing = machine.getMissingSessions(users);
            if (missing == null) break;
            sendOne(missing);
        }
        List<Request> share = machine.shareRoomKey(roomId, users, settings());
        if (share != null) for (Request r : share) sendOne(r);
        String enc = machine.encrypt(roomId, "m.room.message", clear.toString());
        return new JSONObject(enc);
    }

    /**
     * 解密一条 m.room.encrypted 事件；成功返回明文事件（含 type/content），
     * 缺密钥返回 null，并顺带向自己的其它设备请求房间密钥。
     */
    synchronized JSONObject decrypt(JSONObject event, String roomId) {
        try {
            String clear = machine.decryptRoomEvent(event.toString(), roomId, false, false, decryptSettings)
                    .getClearEvent();
            JSONObject o = new JSONObject(clear);
            return o;
        } catch (Exception e) {
            String m = e.getMessage();
            lastDecryptError = "解密失败：" + (m == null ? e.toString() : m);
            maybeRequestKey(event, roomId);
            return null;
        }
    }

    private void maybeRequestKey(JSONObject event, String roomId) {
        long now = System.currentTimeMillis();
        if (now - lastRequestAt < 15000) return;
        lastRequestAt = now;
        try {
            if (machine.requestRoomKey(event.toString(), roomId) != null) pump();
        } catch (Exception ignored) {
        }
    }

    synchronized String status() {
        try {
            RoomKeyCounts c = machine.roomKeyCounts();
            return "设备 " + acc.deviceId + " · 本机密钥 " + c.getTotal() + " 条"
                    + (lastError.isEmpty() ? "" : " · " + lastError)
                    + (lastDecryptError.isEmpty() ? "" : " · " + lastDecryptError);
        } catch (Exception e) {
            return "设备 " + acc.deviceId;
        }
    }

    /** 只返回密钥请求错误；解密失败不算“密钥上传失败”，避免提示条永远红着。 */
    String requestError() {
        return lastError == null ? "" : lastError;
    }

    synchronized Map<String, String> identity() {
        try {
            return machine.identityKeys();
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    private static List<String> strList(JSONArray a) {
        List<String> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i);
            if (s != null && !s.isEmpty()) out.add(s);
        }
        return out;
    }

    private static EncryptionSettings settings() {
        // Kotlin 的 ULong 把构造函数标成 private，这里通过反射拿标准默认值：
        // Megolm、7 天 / 100 条轮换、共享历史、只发给所有设备（尚未做交叉签名验证）。
        try {
            java.lang.reflect.Constructor<EncryptionSettings> c = EncryptionSettings.class
                    .getDeclaredConstructor(EventEncryptionAlgorithm.class, long.class, long.class,
                            HistoryVisibility.class, boolean.class, boolean.class);
            c.setAccessible(true);
            return c.newInstance(EventEncryptionAlgorithm.MEGOLM_V1_AES_SHA2,
                    604800L, 100L, HistoryVisibility.SHARED, false, false);
        } catch (Exception e) {
            throw new IllegalStateException("无法创建加密参数", e);
        }
    }

    private synchronized void pump() {
        if (System.currentTimeMillis() - lastRequestAt < 0) return;
        for (int guard = 0; guard < 30; guard++) {
            List<Request> list;
            try {
                list = machine.outgoingRequests();
            } catch (Exception e) {
                return;
            }
            if (list == null || list.isEmpty()) return;
            boolean progress = false;
            for (Request r : list) {
                try {
                    progress |= sendOne(r);
                } catch (Exception e) {
                    // 网络失败就留着，下次 sync 再发；把错误留下来给诊断页
                    lastError = "密钥请求 " + r.getClass().getSimpleName() + " 失败：" + e.getMessage();
                    android.util.Log.e("WeaveCrypto", lastError, e);
                    if (r instanceof Request.KeysUpload && !warnedKeyUpload) {
                        warnedKeyUpload = true;
                        core.toast("设备密钥上传失败：" + e.getMessage());
                    }
                }
            }
            if (!progress) return;
        }
    }

    /** 发送一个加密机请求；成功交给 markRequestAsSent。返回是否处理成功。 */
    private boolean sendOne(Request r) throws Exception {
        JSONObject body = null;
        String method;
        String path;
        RequestType type;
        if (r instanceof Request.KeysUpload) {
            Request.KeysUpload q = (Request.KeysUpload) r;
            // Matrix 规范：/keys/upload 是 POST。之前写成 PUT，服务器直接 404/405，
            // 设备公钥和一次性密钥从没真正上传，结果就是所有加密消息都缺房间密钥。
            method = "POST";
            path = "/_matrix/client/v3/keys/upload";
            body = new JSONObject(q.getBody());
            type = RequestType.KEYS_UPLOAD;
        } else if (r instanceof Request.KeysQuery) {
            Request.KeysQuery q = (Request.KeysQuery) r;
            method = "POST";
            path = "/_matrix/client/v3/keys/query";
            JSONObject dk = new JSONObject();
            for (String u : q.getUsers()) dk.put(u, new JSONObject());
            body = new JSONObject();
            body.put("device_keys", dk);
            type = RequestType.KEYS_QUERY;
        } else if (r instanceof Request.KeysClaim) {
            Request.KeysClaim q = (Request.KeysClaim) r;
            method = "POST";
            path = "/_matrix/client/v3/keys/claim";
            JSONObject otk = new JSONObject();
            for (Map.Entry<String, Map<String, String>> e : q.getOneTimeKeys().entrySet()) {
                JSONObject dev = new JSONObject();
                for (Map.Entry<String, String> d : e.getValue().entrySet()) dev.put(d.getKey(), d.getValue());
                otk.put(e.getKey(), dev);
            }
            body = new JSONObject();
            body.put("one_time_keys", otk);
            type = RequestType.KEYS_CLAIM;
        } else if (r instanceof Request.ToDevice) {
            Request.ToDevice q = (Request.ToDevice) r;
            method = "PUT";
            path = "/_matrix/client/v3/sendToDevice/" + MatrixBackend.encSeg(q.getEventType())
                    + "/" + MatrixBackend.encSeg(q.getRequestId());
            // 规范要求 {"messages": {用户: {设备: 内容}}}；
            // 加密核心给的是里面的 messages 映射，直接发会报 M_MISSING_PARAM: ['messages']。
            JSONObject rawBody = new JSONObject(q.getBody());
            body = new JSONObject();
            body.put("messages", rawBody.has("messages") ? rawBody.opt("messages") : rawBody);
            type = RequestType.TO_DEVICE;
        } else if (r instanceof Request.RoomMessage) {
            Request.RoomMessage q = (Request.RoomMessage) r;
            method = "PUT";
            path = "/_matrix/client/v3/rooms/" + MatrixBackend.encSeg(q.getRoomId())
                    + "/send/" + MatrixBackend.encSeg(q.getEventType())
                    + "/" + MatrixBackend.encSeg(q.getRequestId());
            body = new JSONObject(q.getContent());
            type = RequestType.ROOM_MESSAGE;
        } else if (r instanceof Request.SignatureUpload) {
            Request.SignatureUpload q = (Request.SignatureUpload) r;
            method = "POST";
            path = "/_matrix/client/v3/keys/signatures/upload";
            body = new JSONObject(q.getBody());
            type = RequestType.SIGNATURE_UPLOAD;
        } else {
            return false;
        }
        JSONObject resp = backend.api(method, path, body);
        machine.markRequestAsSent(requestId(r), type, resp.toString());
        // 任意一个密钥/房间密钥请求成功，就说明链路已经恢复，别让旧错误一直挂在提示条上。
        lastError = "";
        if (type == RequestType.KEYS_UPLOAD) warnedKeyUpload = false;
        return true;
    }

    private static String requestId(Request r) {
        if (r instanceof Request.KeysUpload) return ((Request.KeysUpload) r).getRequestId();
        if (r instanceof Request.KeysQuery) return ((Request.KeysQuery) r).getRequestId();
        if (r instanceof Request.KeysClaim) return ((Request.KeysClaim) r).getRequestId();
        if (r instanceof Request.ToDevice) return ((Request.ToDevice) r).getRequestId();
        if (r instanceof Request.RoomMessage) return ((Request.RoomMessage) r).getRequestId();
        if (r instanceof Request.SignatureUpload) return ((Request.SignatureUpload) r).getRequestId();
        return "";
    }

    // ---------------- 设备验证（SAS） ----------------

    synchronized List<String[]> verificationRequests() {
        List<String[]> out = new ArrayList<>();
        try {
            List<org.matrix.rustcomponents.sdk.crypto.VerificationRequest> rs =
                    machine.getVerificationRequests(acc.userId);
            if (rs == null) return out;
            for (org.matrix.rustcomponents.sdk.crypto.VerificationRequest r : rs) {
                if (r == null) continue;
                String id = r.flowId();
                if (r.isDone() || r.isCancelled()) {
                    vreqs.remove(id);
                    sasMap.remove(id);
                    continue;
                }
                vreqs.put(id, r);
                String[] row = new String[5];
                row[0] = id;
                row[1] = r.otherUserId() == null ? "" : r.otherUserId();
                row[2] = r.otherDeviceId() == null ? "" : r.otherDeviceId();
                row[3] = String.valueOf(r.state());
                row[4] = r.isReady() ? "1" : "0";
                out.add(row);
            }
        } catch (Exception e) {
            core.toast("读取设备验证请求失败：" + e.getMessage());
        }
        return out;
    }

    /** 接受一个验证请求并启动 SAS；返回三位数字（未就绪时为空）。调用方负责在后台线程跑。 */
    synchronized List<Integer> acceptVerification(String flowId) {
        List<Integer> out = new ArrayList<>();
        try {
            org.matrix.rustcomponents.sdk.crypto.VerificationRequest r = findRequest(flowId);
            if (r == null) throw new IllegalStateException("这个验证请求已经失效");
            if (!r.isReady()) throw new IllegalStateException("对方还没准备好，过几秒再试");
            sendOutgoing(r.accept(java.util.Arrays.asList("m.sas.v1")));
            org.matrix.rustcomponents.sdk.crypto.StartSasResult st = r.startSasVerification();
            if (st != null) {
                if (st.getSas() != null) sasMap.put(flowId, st.getSas());
                sendOutgoing(st.getRequest());
            }
            Sas sas = sasMap.get(flowId);
            if (sas != null) {
                List<Integer> d = sas.getDecimals();
                if (d != null) out.addAll(d);
            }
        } catch (Exception e) {
            core.toast("接受验证失败：" + e.getMessage());
        }
        return out;
    }

    synchronized List<Integer> sasDecimals(String flowId) {
        List<Integer> out = new ArrayList<>();
        try {
            Sas sas = sasMap.get(flowId);
            if (sas == null) {
                org.matrix.rustcomponents.sdk.crypto.VerificationRequest r = findRequest(flowId);
                if (r != null) {
                    // 对方主动发起并已进入 SAS 时，从机器里取现有的 SAS 请求
                    org.matrix.rustcomponents.sdk.crypto.Verification v = machine.getVerification(acc.userId, flowId);
                    if (v != null) {
                        sas = v.asSas();
                        if (sas != null) sasMap.put(flowId, sas);
                    }
                }
            }
            if (sas != null) {
                List<Integer> d = sas.getDecimals();
                if (d != null) out.addAll(d);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    synchronized void confirmSas(String flowId) {
        try {
            Sas sas = sasMap.get(flowId);
            if (sas == null) throw new IllegalStateException("验证还没进入 SAS 阶段");
            org.matrix.rustcomponents.sdk.crypto.ConfirmVerificationResult res = sas.confirm();
            if (res != null) {
                if (res.getRequests() != null) for (OutgoingVerificationRequest q : res.getRequests()) sendOutgoing(q);
                if (res.getSignatureRequest() != null) {
                    JSONObject body = new JSONObject(res.getSignatureRequest().getBody());
                    backend.api("POST", "/_matrix/client/v3/keys/signatures/upload", body);
                }
            }
            core.toast("设备验证已确认");
        } catch (Exception e) {
            core.toast("确认验证失败：" + e.getMessage());
        }
    }

    synchronized void cancelVerification(String flowId) {
        try {
            Sas sas = sasMap.get(flowId);
            if (sas != null) sendOutgoing(sas.cancel("用户取消"));
            else {
                org.matrix.rustcomponents.sdk.crypto.VerificationRequest r = findRequest(flowId);
                if (r != null) sendOutgoing(r.cancel());
            }
        } catch (Exception e) {
            core.toast("取消失败：" + e.getMessage());
        }
    }

    private org.matrix.rustcomponents.sdk.crypto.VerificationRequest findRequest(String flowId) {
        org.matrix.rustcomponents.sdk.crypto.VerificationRequest r = vreqs.get(flowId);
        if (r != null) return r;
        try {
            r = machine.getVerificationRequest(acc.userId, flowId);
            if (r != null) vreqs.put(flowId, r);
        } catch (Exception ignored) {
        }
        return r;
    }

    private void sendOutgoing(OutgoingVerificationRequest r) {
        if (r == null) return;
        try {
            if (r instanceof OutgoingVerificationRequest.ToDevice) {
                OutgoingVerificationRequest.ToDevice q = (OutgoingVerificationRequest.ToDevice) r;
                // 与 Request.ToDevice 一样：规范要求最外层必须有 messages
                JSONObject raw = new JSONObject(q.getBody());
                JSONObject body = new JSONObject();
                body.put("messages", raw.has("messages") ? raw.opt("messages") : raw);
                backend.api("PUT", "/_matrix/client/v3/sendToDevice/" + MatrixBackend.encSeg(q.getEventType())
                        + "/" + MatrixBackend.encSeg(q.getRequestId()), body);
            } else if (r instanceof OutgoingVerificationRequest.InRoom) {
                OutgoingVerificationRequest.InRoom q = (OutgoingVerificationRequest.InRoom) r;
                backend.api("PUT", "/_matrix/client/v3/rooms/" + MatrixBackend.encSeg(q.getRoomId())
                        + "/send/" + MatrixBackend.encSeg(q.getEventType())
                        + "/" + MatrixBackend.encSeg(q.getRequestId()), new JSONObject(q.getContent()));
            }
        } catch (Exception e) {
            core.toast("发送验证事件失败：" + e.getMessage());
        }
    }
}
