# 织语 WeaveChat 2.7.10

## 这次改了什么

### 1. 账号网页全部改用手机默认浏览器

- 登录、注册、忘记密码、重置账户、账号管理、恢复密钥相关跳转，统一改成系统 `ACTION_VIEW`，不再走内置 WebView。
- 原因：Element / MAS 会检测内置 WebView 并直接显示 “Unsupported browser / Your browser can't run Element”，同一链接换系统浏览器就正常。内置网页只保留给聊天里的普通链接快捷打开。
- 网页登录不会再谎称“令牌自动回传”；OAuth/MAS 登录仍由浏览器授权回环自动回到织语。直接网页登录只作为网页登录入口。
- 登录页点网页入口后，最近服务器记录的是用户填写的服务器域名，不再把 `account.knoten.chat` 这类账号站域名记成服务器。

### 2. 服务器网页入口逐条核对

已逐条核对并修正：

- `mozilla.modular.im` / `mozilla.org`：登录 `https://chat.mozilla.org/#/login`，注册 `https://chat.mozilla.org/#/register`，账号管理 `https://chat.mozilla.org/account/account/`，重置 `https://chat.mozilla.org/account/recover`。账号恢复页当前被 Mozilla 关闭（Account recovery is disabled），客户端无法绕过。
- `matrix.quassel.io`：登录 `https://auth.quassel.io/login`，注册 `https://auth.quassel.io/register`，账号管理 `https://auth.quassel.io/account/`，重置 `https://auth.quassel.io/recover`；账号管理未登录时会先要求登录，这是正常的。
- `tchncs.de` / `matrix.tchncs.de`：登录 `https://auth.matrix.tchncs.de/login`，注册 `/register`，账号管理 `/account/`，重置 `/recover`。该站有机器人验证，真实浏览器可正常通过。
- `matrix.knoten.chat`：全部改到 `https://account.knoten.chat/`，登录 `/login`、注册 `/register`、账号管理 `/account/`、重置 `/recover`。原先的 `app.knoten.chat/#/settings` 只是 Element 网页客户端，不是账号页，已删除。该服务器的账号恢复当前也显示 Account recovery is disabled。
- `matrix.org`：登录 `https://account.matrix.org/login`，注册 `/register`，账号管理 `/account/`，重置 `/recover`。本机执行环境多次 503，无法在线复核，按 MAS 公开约定保留。
- `envs.net`：纠正为 XMPP，不是 Matrix homeserver。聊天主网络是 XMPP，账号是 envs.net 的 shell 账号，用 shell 密码在 XMPP 客户端登录；没有独立的网页登录/注册/重置页。已从 Matrix 常用服务器里移除，并补了 XMPP 说明。
- `chat.mozilla.org`、`app.knoten.chat`、`account.knoten.chat` 这些网页地址，如果被当成服务器填写，会先换成真正的 homeserver 域再登录。
- `conversations.im`：登录 `https://account.conversations.im/login/`，账号管理 `https://account.conversations.im/`，密码恢复 `/password-recovery/`；网页注册改到 `https://web.conversations.im/#converse/register`。2.7.9 说它没有网页注册是错的，本版已修正。
- `xmpp.jp`：登录 `https://www.xmpp.jp/login`，注册 `https://www.xmpp.jp/signup?lang=zh-cn`，设置 `https://www.xmpp.jp/settings`，找回密码 `https://www.xmpp.jp/forgot_password?lang=zh-cn`。
- `jabber.fr`：只有 `https://jabber.fr/inscription/` 注册页；没有网页登录、账号管理、重置页，不再伪造首页入口。
- `jabber.org`：官方已停止公开注册，只保留注册说明。

自定义 / 自建服务器：

- Matrix 先读 `.well-known`，再读正式 `GET /_matrix/client/v1/auth_metadata`（兼容 unstable 路径），直接取 `account_management_uri`、`issuer`、`authorization_endpoint`、`registration_endpoint`。
- 不再把 issuer 根页当账号管理页；会继续探测 `/account`、`/account/account`、`/settings`、`/recover`、`/reset`、`/forgot_password`。
- Element + 同域 MAS 的服务器，重置地址从账号管理地址推导到 `/account/recover`，不会错误套用 Element 的 `#/forgot_password`。
- 未知服务器的重置探测放到后台线程；探测不到时明确提示，不再拿官网首页冒充重置页。
- 自定义 XMPP 会探测 `/login`、`/signin`、`/register`、`/signup`、`/inscription`、`/settings`、`/account`、`/manage`、`/forgot_password`、`/recover` 等，并按标题/路径确认页面类型，避免把营销首页当入口。

### 3. 恢复密钥与重置账户

- 已支持创建 Matrix 恢复密钥：真实生成 `BackupRecoveryKey`，派生 Megolm v1 公钥，给 `auth_data` 签名，创建 `POST /room_keys/version` 备份版本，启用并保存恢复密钥。
- 支持一键复制恢复密钥、保存到文件、立即备份当前聊天密钥。
- 恢复密钥弹层和“还没有恢复密钥”弹层都新增“重置账户 / 重设密码”，走系统浏览器打开对应服务器的重置页。
- 当前不实现“导入旧恢复密钥 / 从旧备份恢复”；换设备恢复仍需后续补。恢复密钥丢失时只能走服务器重置，这是 Matrix 的客观限制。

### 4. 私有房间 / 需要审批的房间

- 发现页显示“需申请 / 仅邀请 / 仅空间成员”状态。
- `knock` 和 `restricted` 房间显示“申请加入”：先尝试 join，失败自动走 `/rooms/{roomId}/knock`；申请成功只显示“已申请，等批准”，不会把房间标成已加入，也不会打开空房间。
- `invite` 房间只提示管理员邀请，不假装能直接申请。
- 已知限制：部分服务器会关闭 knock，或 restricted 房间要求先加入空间；这时会明确显示服务器返回的拒绝原因。

### 5. 表情与贴纸继续扩充

- 新增第 8 批 70 组静态 PNG 贴纸和 70 组对应动态 WebP 贴纸：安全、帮助、抱抱、抱歉、成功、吃饭、出门、等你、发财、放心、感谢、工作、国庆、好运、喝水、合作、回来、健康、加油、结束、继续、开心、可爱、买买、忙、美食、萌、明白、难过、平安、起床、加油、上班、圣诞、胜利、生气、省钱、生日、失败、收到、帅、睡觉、调皮、停止等。
- 表情目录再增加约 400 个跨分类条目，覆盖人脸、手势、符号、动物、美食、活动、物品、自然、出行、天气、节日、音乐、运动。
- 当前目录：静态贴纸 509 组，动态贴纸 517 组；APK 内实际包含 70 张 `n8-*.png` 和 70 张 `anim-n8-*.webp`。

## 验证结果

- `:app:compileReleaseKotlin`：通过
- `:app:testReleaseUnitTest`：64 个测试全部通过（含服务器入口、envs.net 归属、贴纸资源完整性）
- `:app:lintRelease`：通过
- `:app:assembleRelease`：通过
- 包名：`com.luogen.weavechat`
- versionCode：43
- versionName：2.7.10
- APK 大小：170,177,820 字节
- APK SHA-256：`359ccc69c5cd6b069bd1fda9ec793bceb323427e2f4c141217d7451040087a15`
- 签名证书 SHA-256：`eec7728ad8a6ba1277be59013472e1af05a708f5e229a0dbfd1447bfcb781795`

## 还需要真机确认

- 逐台打开已列服务器和自建服务器的网页登录、注册、账号管理、重置，确认没有被服务器重定向到官网或营销页。
- `matrix.org` 的 `account.matrix.org` 四条路径在本机环境 503，未在线复核；需要真机网络确认。
- Mozilla / knoten 的账号恢复被服务器关闭，只能确认跳转页面正确，无法在 App 内绕过。
- 在真实 Matrix 账号上创建恢复密钥，确认服务器接受 `auth_data` 签名并返回备份版本；换设备恢复尚未实现。
- 对 restricted / knock 房间实际提交申请，确认管理员端能收到。
- 2.7.8、2.7.9 的既有功能仍需要真机复测。
