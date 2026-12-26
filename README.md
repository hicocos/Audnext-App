<p align="center"><img src="docs/icon.png" width="88" alt="Audnext"></p>
<h1 align="center">Audnext for Android</h1>
<p align="center">连接自己的 Audnext 站点，随时接着听。</p>
<p align="center">
  <a href="https://github.com/hicocos/Audnext-App/releases/latest">下载 APK</a> ·
  <a href="CHANGELOG.md">更新日志</a> ·
  <a href="https://github.com/hicocos/Audnext">服务端</a> ·
  <a href="https://github.com/hicocos/Audnext-App/issues">反馈</a>
</p>

## 开始收听

安装 Android 8.0 及以上版本的客户端，输入站点地址或扫描 HTTPS 站点二维码。省略协议时默认使用 HTTPS。书籍、封面和音频均来自你的站点，播放和下载按站点授权。

- **书架**　续听、收藏、书单、书签和跨设备同步。站点支持音频收藏时，可在播放器收藏单条音频，按专辑或全部连播。
- **书单选集**　在支持此功能的站点，先选专辑，再加整本或勾选单集。同一专辑按集序播放。在播放器的「更多」里点「加入书单」只保存当前单集。
- **收听足迹**　按账号显示与网页一致的近 30 天收听统计，日历可单独查看本机记录。
- **播放**　后台与锁屏控制、倍速、定时、字幕跟读和片段复听。可按专辑跳过片头片尾，支持与同站点、同账号的网页同步。
- **[音效](docs/sound-effects.md)**　内置超重低音、清澈人声、音量均衡等 13 种本地音效，可与跳过静音搭配。
- **消息中心**　从首页右上角的铃铛或「我的 → 消息中心」查看站内消息、反馈回复和站点公告。铃铛优先显示未读消息数，新公告用小红点提醒。站内消息支持只看未读、全部已读和删除。
- **界面**　液态玻璃与经典主题，适配手机、平板和折叠屏。可在「我的 → 应用设置 → 外观」降低透明度或减弱动效。

## 在局域网中使用 HTTP

建议优先使用 HTTPS。如果家庭 NAS 只提供 HTTP，请先确认站点已启用 HTTP 登录，在可信的 Wi-Fi 或有线网络下手动填写完整地址，例如 `http://192.168.1.20:8080`，核对地址并勾选风险提示。HTTP 会明文传输密码、登录凭据和收听记录，同一网络中的其他人可能截获或篡改这些内容。

- HTTP 仅接受私有 IPv4 地址（`10.0.0.0/8`、`172.16.0.0/12`、`192.168.0.0/16`）和 IPv6 本地唯一地址（`fc00::/7`）。IPv6 地址需加方括号，例如 `http://[fd12::20]:8080`。
- 每个地址和端口单独授权。切换网络或应用进程结束后需重新确认，期间暂停联网、同步和下载，仍可播放授权有效的本机副本。可在「我的 → 服务器与账号」手动暂停或恢复。
- HTTP 和 HTTPS 账号、登录凭据、缓存及进度隔离。证书异常不会触发协议降级。域名、公网地址和扫码登录继续使用 HTTPS。

## 系统播放岛

开始收听后回到桌面。Audnext 用同一条系统媒体通知提供封面、章节、进度和播放控制。显示位置由手机系统、系统版本和音源设置决定，无需悬浮窗权限。

| 手机 | 可检查的系统功能 |
| --- | --- |
| 小米、Redmi、POCO | 支持[小米超级岛](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2131)的版本通过[媒体通知](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2161)识别音频播放。 |
| vivo、iQOO | 在「设置 → 通知与状态栏 → 原子岛」检查原子随身听。若有「音源应用管理」，确认已启用 Audnext。 |
| OPPO、一加、realme | 检查流体云、实时提醒和应用通知。Android 16 及以上在系统允许时申请实时显示。 |
| 荣耀 | 检查灵动胶囊的音频播放选项。Android 16 及以上在系统允许时申请实时显示。 |
| 三星 | 在 One UI 7 及以上检查 Now Bar 的媒体播放器及实时通知选项。 |
| 华为及其他 Android 手机 | 可使用系统媒体中心、通知栏和锁屏控制。华为实况窗等需要单独准入的展示由厂商决定。 |

系统收到媒体卡片后仍可能不显示顶部胶囊。部分机型只支持指定音源。可在「关于 Audnext → 使用帮助 → 系统播放岛」查看本机提示。

## 更新

在「我的 → 关于 Audnext」检查新版本。登录前也可点右上角的信息图标。

「启动时检查更新」默认开启，可随时关闭。打开应用或从后台返回时，每 6 小时最多自动检查一次。手动检查随时可用。选择「稍后」，同一版本 24 小时内不再弹窗。发现更高版本时仍会提醒。

「更新日志」按版本从新到旧排列，离线也能查看。检查更新只请求 GitHub 的公开发行信息。下载由你发起，客户端校验安装包后交给系统确认。

## 开发

使用 Kotlin、Jetpack Compose 和 Media3。用 Android Studio 打开仓库根目录，或在 JDK 17、Android SDK 36 环境下执行以下命令。

```sh
./gradlew :mobile:assembleDebug
./gradlew :mobile:testDebugUnitTest
```

界面功能图标采用 [Kubai Icons](https://github.com/kubai087/kubai-icons) 的圆角线性和实心样式，随应用提供[许可说明](mobile/src/main/assets/licenses/kubai-icons.txt)。

[AGPL-3.0](LICENSE)
