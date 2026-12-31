# 织语 WeaveChat 协议规范核对（2.7.8）

核对范围：`proto/XmppBackend.kt`、`proto/MatrixBackend.kt`、`proto/MatrixCrypto.kt` 以及相关 vCard / 群昵称 / 表情实现。结论按“标准实现”“织语私有扩展”“本次已修问题”“仍需专门重写”分开写，避免把私有扩展说成国际标准。

## 一句话结论

- 登录、单聊、群聊、加密、回执、历史、文件上传、vCard、群内昵称：走的是标准协议。
- 投票、表情回应、编辑、撤回、通话、部分富媒体：XMPP 侧仍是 `urn:weavechat:*` 私有扩展，只有织语之间能完整识别，**不能算全部标准化**。
- Matrix 侧的表情回应、编辑、成员显示名、加密都使用 Matrix 标准事件和官方 Rust 加密核心。
- 本次修掉了 4 个确实不规范的细节（见下文），但没有把私有扩展伪装成标准。

## 1. 已按标准实现的部分

### XMPP

| 功能 | 使用的标准 | 状态 |
|---|---|---|
| 连接、TLS、SASL、资源绑定 | RFC 6120 / RFC 6121，Smack 4.4，`SecurityMode.required` | 标准 |
| 好友/花名册 | RFC 6121 Roster | 标准 |
| 单聊文字 | `<message type="chat"><body>` | 标准 |
| 群聊 | XEP-0045 MUC（加入、成员、角色、群消息） | 标准 |
| 群内昵称 | XEP-0045 occupant nickname，`MultiUserChat.changeNickname` | 标准 |
| 已读回执 | XEP-0184 | 标准 |
| 多端同步 | XEP-0280 Message Carbons | 标准 |
| 历史消息 | XEP-0313 MAM | 标准 |
| 文件上传 | XEP-0363 HTTP File Upload | 标准 |
| 输入状态 | XEP-0085 Chat States | 标准 |
| 连接保活 | XEP-0199 Ping | 标准 |
| 流管理 | XEP-0198 Stream Management | 标准 |
| 端到端加密 | XEP-0384 OMEMO（Smack OMEMO） | 标准 |
| 个人名片 | XEP-0054 vcard-temp | 标准（服务器需支持） |

vCard 字段对应关系：

- `NICKNAME`：昵称
- `FN`：全名
- `N` 的 `GIVEN` / `MIDDLE` / `FAMILY`：名 / 中间名 / 姓
- `ORG` / `ORGUNIT`：公司 / 部门
- `TITLE` / `ROLE`：职位 / 角色
- `EMAIL`：邮箱
- `TEL`：电话
- `URL`：网站
- `BDAY`：生日
- `DESC`：个人简介
- `NOTE`：签名 / 备注
- `ADR` 的 `CTRY` / `REGION` / `LOCALITY` / `PCODE` / `STREET`：国家 / 省州 / 城市 / 邮编 / 街道

这些都属于 vCard 3.0 / XEP-0054 的标准字段，不是织语自造字段。

### Matrix

| 功能 | 使用的标准 | 状态 |
|---|---|---|
| 登录、同步 | Client-Server API v3 `/sync` | 标准 |
| 发消息、编辑、撤回 | `/rooms/{roomId}/send/{type}/{txnId}`、`m.replace`、`/redact` | 标准 |
| 表情回应 | `m.reaction` + `m.relates_to`（`rel_type=m.annotation`） | 标准 |
| 房间内显示名 | `m.room.member` 状态事件的 `displayname` | 标准 |
| 已读回执 | `/receipt/m.read/{eventId}` | 标准 |
| 输入状态 | `/typing/{userId}` | 标准 |
| 成员、邀请、踢人、封禁 | `m.room.member`、`/invite`、`/kick`、`/ban` | 标准 |
| 加密 | Matrix 官方 Rust `matrix-sdk-crypto`，Olm/Megolm | 标准 |
| 媒体上传 | `/_matrix/media/v3/upload` | 标准 |

Matrix 的全局资料只有 `displayname` 和 `avatar_url`，没有 XMPP vCard 那种电话、地址、组织字段；房间内 `displayname` 是独立于全局资料的，所以“每个群单独昵称”在 Matrix 侧是标准能力。

## 2. 织语私有扩展（功能可用，但不是标准）

XMPP 侧以下能力使用 `urn:weavechat:msg` / `urn:weavechat:call` 扩展：

- 投票、投票结果、结束投票
- 表情回应（`t=reaction`）
- 消息编辑（`t=edit`）
- 消息撤回（`t=revoke`）
- 实时位置共享
- 部分贴纸、气泡图片、语音、文件的富消息元数据
- 通话信令

这部分的准确说法是：**织语客户端之间能正确工作，第三方 XMPP 客户端不会识别**。它们不是“实现错了”，而是“私有协议，不是标准协议”。如果要做到跨客户端标准化，需要改成：

- 表情回应：XEP-0444 Message Reactions
- 消息编辑：XEP-0308 Last Message Correction
- 消息撤回：XEP-0424 Message Retraction
- 通话：对应的标准 Jingle / MatrixRTC 路线，而不是私有信令

本次没有把这几项强行改掉，因为会牵动消息 ID、MUC 消息回显、历史同步和旧版本兼容，不能靠改一个字段假装标准。

## 3. 本次核对中发现并修掉的问题

1. **vCard `FN` 可能为空**：只填名/姓或只填昵称时，原实现会把空 `FN` 写回服务器。现在会自动用“名+中间名+姓”补全，再退到昵称。
2. **vCard 头像 MIME 固定写 `image/jpeg`**：选 PNG/WebP 头像时会标错类型。现在按文件扩展名写 `image/png`、`image/webp`、`image/gif` 或 `image/jpeg`。
3. **XMPP 改群昵称后本机记录没更新**：改完群昵称，本机还记着旧昵称，自己后面的群消息可能被当成别人。现在 `changeNickname` 成功后同步 `mucNicks[roomId]`。
4. **Matrix 改群昵称会覆盖成员事件其他字段**：原实现只 PUT `membership` + `displayname`，会把房间内头像 `avatar_url` 等字段冲掉。现在先 GET 当前 `m.room.member`，合并后再 PUT。
5. **匿名群里点成员误读房间 vCard**：匿名 MUC 拿不到成员真实 JID 时，原实现会把 `room@server/nick` 当 bare JID 去读房间名片。现在只在拿到真实 bare JID 时才读个人 vCard。
6. **多个表情回应最后被压成竖条**：回应行从 `LinearLayout` 改为自动换行 `FlowRow`，超过一行自动换行，不再挤压最后一个胶囊。

## 4. 仍需明确的边界

- XMPP 服务器对 vCard 的支持参差不齐：有的服务器只允许写自己的名片，有的不返回其他用户名片；App 会提示读取失败，但不能强制服务器支持。
- XMPP 群昵称是否允许修改，取决于房间的 affiliation / role 和服务器实现；没有权限时服务器会拒绝，App 会显示错误。
- Matrix 房间内改显示名需要房间权限；权限不足时会返回 M_FORBIDDEN。
- 私有扩展不做跨客户端兼容承诺；对外只说“织语之间可用”。

## 5. 验收建议

1. XMPP 账号：编辑完整名片，填简介、电话、国家、省、城市、邮编、街道，保存后重新进入确认回显。
2. 用另一个 XMPP 账号点开该联系人资料卡，确认能看到这些字段；若服务器不返回，会显示读取失败。
3. 在 XMPP 群和 Matrix 房间分别设置“本群昵称”，发一条消息确认显示新昵称，且账号总昵称不变。
4. 找一条已有 4 个以上表情回应的消息，确认回应自动换行、最后一个不再变竖条。
5. 打开表情面板各分类，确认新增表情和新增静态/动态贴纸能显示、能发送。
