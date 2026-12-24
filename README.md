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

安装 Android 8.0 及以上版本的客户端，输入站点 HTTPS 地址或扫码登录。书籍、封面和音频均来自你的站点，播放和下载按站点授权。

- **书架**　续听、收藏、书单、书签和跨设备同步。站点支持音频收藏时，可在播放器收藏单条音频，按专辑或全部连播。
- **书单选集**　在支持此功能的站点，先选专辑，再加整本或勾选单集。同一专辑按集序播放。在播放器的「更多」里点「加入书单」只保存当前单集。
- **收听足迹**　按账号显示与网页一致的近 30 天收听统计，日历可单独查看本机记录。
- **播放**　后台与锁屏控制、倍速、定时、字幕跟读和片段复听。可按专辑跳过片头片尾，支持与同站点、同账号的网页同步。
- **[音效](docs/sound-effects.md)**　内置超重低音、清澈人声、音量均衡等 13 种本地音效，可与跳过静音搭配。
- **界面**　液态玻璃与经典主题，适配手机、平板和折叠屏。可在「我的 → 应用设置 → 外观」降低透明度或减弱动效。

## 系统播放岛

开始收听后回到桌面。Audnext 通过 Android 媒体会话提供封面、章节、进度和播放控制，手机系统决定是否显示播放岛。无需悬浮窗权限。

在 vivo 或 iQOO 上，可在「设置 → 通知与状态栏 → 原子岛」检查原子随身听。如果系统提供「音源应用管理」，请确认已启用 Audnext。部分系统只为指定音源显示播放岛，仍可使用通知栏或锁屏的播放控件。

## 更新

在「我的 → 关于 Audnext」检查新版本。登录前也可点右上角的信息图标。

启动检查默认开启，可随时关闭。发现新版时，可在弹窗中点「下载更新」或「稍后」。下次启动仍有新版时会再次提醒。检查仅请求 GitHub 的公开发行信息。下载由你发起，客户端校验安装包后交给系统确认。

## 开发

使用 Kotlin、Jetpack Compose 和 Media3。用 Android Studio 打开仓库根目录，或在 JDK 17、Android SDK 36 环境下执行以下命令。

```sh
./gradlew :mobile:assembleDebug
./gradlew :mobile:testDebugUnitTest
```

界面功能图标采用 [Kubai Icons](https://github.com/kubai087/kubai-icons) 的圆角线性和实心样式，随应用提供[许可说明](mobile/src/main/assets/licenses/kubai-icons.txt)。

[开发参考](AGENTS.md) · [AGPL-3.0](LICENSE)
