# 织语 WeaveChat

织语是一个同时支持 **Matrix** 与 **XMPP** 的安卓聊天客户端。界面自己绘制，不套用系统原生控件；目标是把跨协议聊天做得直接、克制、能长期用。

- 包名：`com.luogen.weavechat`
- 作者：罗根（[@luogen-vip](https://github.com/luogen-vip)）
- 当前版本：`2.2.0`

## 能做什么

- **双协议**：Matrix 与 XMPP 账号可以同时留在本机，随时切换。
- **Matrix 端到端加密**：接入 Matrix 官方 Rust 加密核心，支持加密房间的收发与解密。
- **群聊**：群成员真实头像、群主/管理员标识；点成员可看资料、私聊、邀请进群。
- **已读回执**：私聊显示已读；群聊显示读过的人数和头像，点开可看完整名单。
- **回复**：长按任意文字、图片、文件消息即可回复；引用会带上原发送者和摘要，图片不会按原图大小塞进引用；点引用可跳回原消息。
- **输入状态**：群聊里显示具体是谁正在输入。
- **链接**：消息里的 http/https、裸域名自动高亮，点击用内置 WebView 打开，不跳出 App。
- **历史消息**：上滑到顶部会显示“正在加载更早的消息”，并自动继续拉取。
- **发现**：按用户/房间地址搜索，加入后立即更新状态，不会一直停在“正在加入”。

## 构建

源码全部为 Kotlin（Kotlin 2.2.0）。构建需要 JDK 17 与 Android SDK（compileSdk 34）。在项目根目录执行：

```bash
./gw.sh :app:assembleRelease --max-workers=1
```

产物在 `app/build/outputs/apk/release/app-release.apk`。仓库不包含签名密钥；正式发版请使用你自己的 keystore。

签名密码从项目根目录的 `local.properties` 读取，该文件已被 `.gitignore` 忽略，不要提交：

```properties
weavechat.storePassword=你的 store 密码
weavechat.keyPassword=你的 key 密码
```

也可以改用环境变量 `WEAVECHAT_STORE_PASSWORD` / `WEAVECHAT_KEY_PASSWORD`。keystore 默认放在 `keystore/weavechat.jks`，alias 为 `weavechat`。

跑单元测试和界面渲染测试：

```bash
./gw.sh :app:testReleaseUnitTest --tests '*Ui4Test*' --tests '*OAuthTest*' --max-workers=1
```

## 安全说明

- Matrix 加密消息依赖本机加密库和房间密钥。换设备、清数据或没有恢复密钥时，旧消息可能无法解密，这是端到端加密的正常结果。
- XMPP 目前使用 TLS 传输，**没有实现 OMEMO**；不要把 XMPP 会话宣称为端到端加密。
- 客户端不会把消息上传到第三方服务器；消息只经过你登录的 Matrix/XMPP 服务器。

## 许可

代码用于学习与个人使用。第三方依赖遵循其各自许可证。
