# Audnext Android 开发参考

本工作区与本机 `/opt/audnext` 属于同一个 Audnext 项目。这里维护 Android 客户端，`/opt/audnext` 维护配套的[服务端与网页](https://github.com/hicocos/Audnext)。开发和排查跨端问题时，可以直接查阅该目录下的接口定义（`api/`）、服务端实现（`crates/platform/`）、网页实现（`web/`）和文档（`docs/`），核对请求格式、权限规则和交互流程。两边的改动分别在各自仓库提交和发布。

## 工程

工程根目录直接包含 Gradle Wrapper 和 `:mobile` 模块。JDK 17、Gradle 8.14.3、Kotlin 2.2.20、AGP 8.11.2，最低 API 26，编译和目标 API 36。应用 ID 为 `com.audnext.reader`。

源码位于 `mobile/src/main/java/com/audnext/reader/`。

| 目录 | 职责 |
| --- | --- |
| `feature/` | Compose 页面、导航、玻璃材质、手势和播放控件 |
| `data/`、`domain/` | HTTPS 站点会话、接口、Room、偏好与整书时间轴 |
| `playback/`、`widget/` | Media3 播放服务、系统媒体控制、Android Auto 与桌面组件 |
| `sync/`、`download/` | 进度回执、冲突、书签与离线授权 |
| `update/` | GitHub Releases 检查、下载和安装包验证 |
| `mobile/src/test/`、`mobile/schemas/` | 单元测试和 Room 历史结构 |

## 产品约定

- 首页、发现、播放、书架、我的依次排列。搜索在页头。轻点底栏中央封面时展开播放器，暂停时续播，播放中保持播放，上滑或长按只展开播放器。
- 专辑头图和列表分层。点头图查看封面、完整书名与演职人员。简介默认收起，目录、书签、相关作品分别记住位置。
- Android 13 及以上首次启动时按需申请通知权限。拒绝后仍可收听，可在「我的 → 通知设置」重新开启。
- 页面优先保留操作、状态和必要风险提示。操作说明放在「使用帮助」。兼顾系统字体、深色、降低透明度和减弱动效。
- 新安装不带站点、账号、书目、音频、字幕或书库数据库。站点内容、缓存和待同步记录按身份隔离。
- 使用站点支持的同源会话。登录和写入带正确的 Origin，访问与续期 Cookie 分开使用，凭据由 Android Keystore 保护。遵守站点播放策略，仅允许同源 API 资源。
- 下载以站点策略、书籍可用状态、媒体版本和 `permissions.download` 为准。未知或无权时隐藏新增下载操作，保留本机副本清理。
- 自动播放优先直放，按服务端返回的资源逐轨切换。当前窗口完整缓冲后再预取下一段，切换前不推进进度。旧站点未声明 `track_selection` 时只发送原有的位置字段。
- 播放以整书毫秒为坐标。同步事件先写入本机，收到回执后清理。更换账号、设备、书籍或媒体版本时不得串用旧进度。
- `ScreenData.kt` 把资源身份和刷新信号分开。同一查询保留已加载内容，换身份、换查询或失去权限时清除。收藏即时更新，失败回滚，书单和进度分别刷新。

## 构建

```sh
./scripts/build.sh debug
./gradlew :mobile:testDebugUnitTest :mobile:lintDebug
./scripts/build.sh release
```

未提供签名材料时，release 构建产出未签名 APK。签名材料、凭据、本地 SDK、缓存和构建输出均不提交。涉及数据库结构变更时保留历史版本与迁移。

## 版本与更新

1. 在 `mobile/build.gradle.kts` 设置三段数字版本名和递增的 Android 构建号，同步更新 `CHANGELOG.md`。
2. 发布脚本为 `scripts/package_release.sh`。沿用原有签名与轮换谱系，将本机私有文件与源码隔离。发布前检查 APK、签名和校验文件。
3. 在本仓库创建同名 Git 标签与正式 Release。使用纯数字版本号，如 `0.0.1`，APK 使用 `Audnext-0.0.1.apk`，附上 SHA-256 文件和对应源码。
4. 更新组件只接受本仓库公开正式版。启动时检查新版，六小时内可用 ETag 核对缓存，手动检查立即刷新。下载前显示版本和大小，安装前核对 SHA-256、包名、版本、构建号和签名，最后由系统确认。
5. 当前版本为 `0.0.13`，构建号 24。沿用应用 ID，支持从首发版和早期预览版升级。

[OpenAPI](https://github.com/hicocos/Audnext/blob/main/api/openapi.json) · [播放与同步](https://github.com/hicocos/Audnext/blob/main/docs/develop/playback.md) · [站点会话](https://github.com/hicocos/Audnext/blob/main/docs/develop/api.md)
