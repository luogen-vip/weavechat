# 织语 WeaveChat 2.7.12

2.7.12 集中修复真机反馈的登录、会话列表、在线状态、设备验证、删除会话和第三方实时位置问题。这一版不是只改提示文字：XMPP 用户名校验、完整 JID 拆分、深链入口、会话排序、在线状态订阅、验证历史、删除会话重建和 Matrix 实时位置都改了实际逻辑。

## 登录与注册

- 删除了“XMPP 用户名只能是 ASCII”的本地正则。XMPP 地址本身允许中文、日文等 Unicode 字符，是否接受由服务器决定，客户端不再把 `罗根` 直接判成显示名并拦住。
- 本地只拦协议明确不允许的字符：空格、控制字符和 `" & ' / : < > @ \`，以及以点开头或结尾；报错会说明是服务器字符限制，不再说“这是显示名，不能登录”。
- 用户名栏填完整 JID（例如 `罗根@conversations.im`）会自动拆成用户名 `罗根` 和服务器 `conversations.im`，不会再整串丢给 Smack。
- 只填服务器、没填用户名或密码就点“注册账号”时，不再拿空用户名去注册，也不会报“用户名不能登录”：
  - 已知网页注册页的服务器直接引导到网页注册；
  - 没有已知入口的服务器提示需要用户名和密码，或向管理员要邀请。
- 注册页、登录页、找回密码页改为“探测结果优先，失败时回退到已核对的服务器入口”，不会再因为一次探测失败把本来存在的页面判死。
- 新增 `weavechat://login`、`weavechat://register`、`weavechat://add` 深链，可带 `server`、`user`、`protocol` 参数；从其他 App 或网页点开可直接进入织语登录/注册页。
- 注册弹层和服务器列表新增“复制织语注册链接”，例如 `weavechat://register?server=conversations.im&protocol=xmpp`。
- 已登录状态下打开登录/注册深链按“添加账号”处理，不会把当前账号踢下线。

### 已核对的网页入口

| 服务器 | 协议 | 注册入口 | 说明 |
| --- | --- | --- | --- |
| conversations.im | XMPP | https://web.conversations.im/#/converse/register | 登录、改密、账号管理在 account.conversations.im；是否接受中文/下划线由服务器注册页实际校验决定 |
| xmpp.jp | XMPP | https://www.xmpp.jp/signup?lang=zh-cn | 有中文注册、登录、设置、找回密码页 |
| jabber.fr | XMPP | https://jabber.fr/inscription/ | 只有网页注册，没有网页登录 |
| jabber.org | XMPP | https://register.jabber.org/ | 已停止公开注册，已有账号仍可用客户端登录 |
| matrix.org | Matrix | https://account.matrix.org/register | 登录、注册、设备、注销、恢复都在 MAS 账号站 |
| tchncs.de | Matrix | https://auth.matrix.tchncs.de/register | 使用自己的 MAS 账号服务 |
| matrix.knoten.chat | Matrix | https://account.knoten.chat/register | app.knoten.chat 只是 Element 网页客户端 |
| matrix.quassel.io | Matrix | https://auth.quassel.io/register | 是否开放以注册页说明为准 |

## 会话列表与在线状态

- 修复取消置顶后残留的 `pinnedAt` 仍参与排序的问题：置顶区永远在最上面；普通区只看最后消息时间。新建并打开的私聊/群聊会立即排到普通区最上面。
- Matrix `/sync` 重新订阅 `presence`，并按房间成员建立 `userId -> 会话` 索引后再匹配，避免之前每条状态都全表扫会话。
- 首页头像圆点改为真实在线状态：在线绿、离开黄、忙碌/请勿打扰红、离线不画点；离线时绿点会立即消失。
- 会话名支持“离开”“忙碌/请勿打扰”和自定义状态；长状态不会撑乱列表，点名字可查看完整“当前状态 + 自定义状态”。
- 聊天页顶部状态每 12 秒轻量刷新，进入页面立即刷新一次；Matrix 私聊改为用对方 `@user:server` 查询 `/presence`，不再错把房间 ID 当用户 ID。

## 设备验证

- 验证通知改为高优先级、响铃/震动、锁屏可见，并带真实时间。
- 加密库处理 sync 失败时增加兜底：仍扫描 `to_device` 里的 `m.key.verification.request` / MSC3882 请求并弹通知，不再因为解密报错把验证请求一起吞掉。
- 发起方在对方接受、请求进入 ready 后自动启动 SAS 并发送 start；接收方仍走“接受验证 → 比对三组数字 → 确认”。修复双方一直停在“等待对方”的核心流程问题。
- 新增本机验证历史：记录发起方/对方、用户、来源设备、协议状态、首次出现时间、最近更新时间和状态（已完成/已取消/已过期/待处理/已失效），最多 100 条。
- 对方取消、超时或完成后，请求不会从页面上凭空消失；未过期的请求仍可继续验证。

## 删除会话

- “删除会话”现在会记录删除时间点，再从本机列表移除；删除不再等于退出聊天。
- 删除时间点之前的旧消息、回执、Matrix 房间 state 不会把会话立刻重建。
- 对方在删除之后发来新消息，会重新建立会话并正常提示；自己重新打开或再次私聊对方，也会重新形成会话条目。

## 第三方实时位置

- Matrix 支持 MSC3489 / MSC3672 实时位置：
  - 读取房间 state 里的 `m.beacon_info` / `org.matrix.msc3672.beacon_info`，识别谁在共享、开始时间、超时和描述；
  - 读取 timeline 里的 `m.beacon` / `org.matrix.msc3672.beacon`，更新同一张“实时位置”卡片和地图上的移动标记，不再每来一条坐标就插一条聊天消息；
  - `live:false` 或超时会停止共享并更新卡片状态；
  - 兼容 `m.location`、`location`、`org.matrix.msc3488.location` 和 `geo_uri` 写法。
- 普通单次 `m.location` 不再被误标成“正在共享”，只有真正的 beacon 才显示实时状态。
- XMPP OMEMO 解密后会把明文以外的扩展原样带回，修复加密聊天里 XEP-0080 位置、XEP-0071 富文本、回复引用等扩展被丢弃的问题；第三方客户端持续发送的位置更新现在能进入位置解析，而不是“没有任何反应”。
- 删除会话后，删除时间点之后的新 beacon 仍能重新建立会话。

## 构建验证

- `:app:testReleaseUnitTest`：按测试类分别执行，66 项全部通过，0 失败：
  - `Ui4Test` 58 项；
  - `ServerLinksTest` 4 项；
  - `XmppLocalpartTest` 2 项（中文 `罗根`、`luogen_罗根` 均被 Smack `Localpart.from` 接受）；
  - `OAuthTest` 2 项。
- `:app:lintRelease`：通过。
- `:app:assembleRelease`：通过，versionCode 45 / versionName 2.7.12。
- APK：175,083,192 字节，SHA-256 `c6683b209462fc55b66c8a46b54e5e6ecfb13d53931fd4c8ff6a968c39987366`。
- 签名证书 SHA-256 仍为 `eec7728ad8a6ba1277be59013472e1af05a708f5e229a0dbfd1447bfcb781795`。
- 已在 APK 内核对 `weavechat://login|register|add` 的 VIEW/BROWSABLE intent-filter 与 `singleTop` 启动模式确实写入清单。

## 仍需真机确认

- `conversations.im` 是否真的接受中文用户名，最终以服务器注册/登录返回为准；本版已不再由客户端提前拦截，并会把服务器的真实错误显示出来。
- 设备验证的发起方 SAS 自动启动、验证历史、删除会话重建和 Element 实时位置，需要安装 2.7.12 后与真实服务器/客户端复测；本机没有 adb 设备，不能代替真机验收。
