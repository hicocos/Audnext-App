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

- **书架**　续听、收藏、书单、书签和跨设备同步。
- **收听足迹**　按账号显示与网页一致的近 30 天收听统计，日历可单独查看本机记录。
- **播放**　后台与锁屏控制、倍速、定时、字幕跟读和片段复听。
- **[音效](docs/sound-effects.md)**　内置超重低音、清澈人声、音量均衡等 13 种本地音效，可与跳过静音搭配。
- **界面**　液态玻璃与经典主题，适配手机、平板和折叠屏。

## 更新

在「我的 → 关于 Audnext」检查新版本。登录前也可点右上角的信息图标。

启动检查默认开启，可随时关闭。发现新版时，可在弹窗中点「下载更新」或「稍后」。下次启动仍有新版时会再次提醒。检查仅请求 GitHub 的公开发行信息。下载由你发起，客户端校验安装包后交给系统确认。

## 开发

使用 Kotlin、Jetpack Compose 和 Media3。用 Android Studio 打开仓库根目录，或在 JDK 17、Android SDK 36 环境下执行以下命令。

```sh
./gradlew :mobile:assembleDebug
./gradlew :mobile:testDebugUnitTest
```

界面图标采用 Google [Material Symbols Rounded](https://github.com/google/material-design-icons)，已调整着色与镜像属性，使用 [Apache 2.0 许可](mobile/src/main/assets/licenses/material-symbols.txt)。

[开发参考](AGENTS.md) · [AGPL-3.0](LICENSE)
