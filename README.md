# VKeys Music 2.0（Android）

原生 Java 音乐播放器，2.0 重构版。纯色深色界面、双源自动故障转移、本地歌单持久化、真实网络封面。

项目目录：

```text
C:\Users\user\Documents\deepseek-harness\default-workspace\VKeysMusic
```

![首页收藏歌单](docs/screenshots-v2/home.png)

## 2.0 核心改动

### 1. 双源自动故障转移

播放顺序固定为：

1. **GDStudio 跨平台匹配**：按歌名 + 歌手在网易云匹配，只有标题一致并且歌手匹配才接受，避免误播同名翻唱。
2. **VKeys 兜底**：保留原有 QQ 音源直链接口，免费歌完整播放，受限歌曲可能是试听。

保护机制：

- 解析阶段使用 `Future.get(5, TimeUnit.SECONDS)`，每个源 **5 秒熔断**；
- `MediaPlayer.prepareAsync()` 前启动 **5 秒看门狗**，超时强制 `reset/release` 并切换源；
- 从点歌开始还有 **5 秒硬截止**：即使正在尝试第二个源，也会在 5 秒时结束 loading，避免任何无限等待；
- 主源返回时长明显短于歌曲元数据（例如 1 分钟试听）时自动判定为截断并切换；
- `setDataSource` 注入 `User-Agent` 与 `Referer: https://y.qq.com/`；
- 两个源都失败：界面显示红色错误并弹 Toast：**“版权受限，无法播放完整版”**，同时可继续搜索别的歌；
- 自定义 JS 插件：设置页已有编辑器与本地保存，当前版本**只保存、不执行**，不引入任意代码执行风险。

### 2. 歌单持久化与首页重构

- 导入的 QQ 歌单会保存到 SharedPreferences 的 JSON（`saved_playlists/items`），包含名称、真实封面、歌曲列表、保存时间；
- 写入使用 `commit()`，`adb shell am force-stop` 后重开仍然存在；
- 首页新增“我的收藏歌单”卡片区，点击卡片进入详情页；
- 长按卡片删除收藏，详情页也提供删除按钮；
- 详情页支持“播放全部”和单曲播放，列表封面来自真实网络图片。

### 3. UI 重做

- 全部页面使用 `ConstraintLayout` 严格对齐，没有渐变、磨砂玻璃或大面积半透明；
- 纯黑 `#0A0A0B` 背景，深灰卡片 `#151517`，Apple Music 克制的红色强调 `#FA2D48`；
- 手写 Vector Drawable：播放、暂停、上一首、下一首、搜索、设置、歌单、桌面歌词、删除、添加等；
- 真实封面通过轻量 `ImageLoader` 下载，LruCache 缓存，圆角裁剪；
- 迷你播放器固定底部；完整播放页包含方形封面、进度、控制、歌词、桌面歌词开关；
- 播放页歌词当前行使用红色高亮，其余行灰阶渐隐。

## 真机验收（2026-11-15）

设备：**Honor SER-AN00 / Android 16（API 36）**，USB 安装，全部截图来自真机。

| 验证项 | 结果 |
|---|---|
| GDStudio 跨平台匹配 | 《起风了》买辣椒也用券匹配成功，完整时长 05:25 |
| 源状态反馈 | 播放页显示“源「VKeys 兜底」缓冲中…”等实时状态 |
| 卡死保护 | 《First Love》两个源都不可用；日志时间戳 `10:08:53.160 begin` → `10:08:58.163 overall load deadline 5s reached`，精确 5.003 秒结束 loading，无 ANR |
| 失败提示 | 红色“版权受限，无法播放完整版”，同时弹 Toast |
| 歌单持久化 | 导入 27 首歌单 → `am force-stop` → 冷启动，首页卡片和封面仍在 |
| 真实封面 | 搜索结果、收藏卡片、歌单详情、播放页均加载网络封面 |
| 桌面歌词 | 纯黑悬浮卡片、红色强调条、文字描边、双行同步 |

截图目录：`docs/screenshots-v2/`

- [首页 / 收藏歌单](docs/screenshots-v2/home.png)
- [搜索结果](docs/screenshots-v2/search-results.png)
- [播放页与红色歌词高亮](docs/screenshots-v2/player-lyrics.png)
- [桌面歌词](docs/screenshots-v2/desktop-lyrics.png)
- [歌单详情](docs/screenshots-v2/playlist-detail.png)
- [设置页](docs/screenshots-v2/settings.png)
- [源切换状态](docs/screenshots-v2/source-failover.png)
- [5 秒超时后的失败提示](docs/screenshots-v2/timeout-and-fallback.png)

## 编译 APK

本机已放好便携版 JDK 17 和 Gradle 8.7，依赖缓存位于 `.gradle-home/`：

```powershell
cd C:\Users\user\Documents\deepseek-harness\default-workspace\VKeysMusic
.\build-apk.bat
```

产物：

```text
C:\Users\user\Documents\deepseek-harness\default-workspace\VKeysMusic\app-debug.apk
```

安装：

```powershell
.\install-apk.bat
```

或：

```powershell
adb install -r app-debug.apk
```

## 使用

1. 打开 App，搜索歌曲，或点击首页快捷搜索。
2. 点击结果卡片播放；播放页展示封面、进度、歌词，并实时显示当前音源状态。
3. 右上角屏幕图标 / “桌面歌词”按钮开启悬浮歌词；首次需要系统“显示在其他应用上层”权限。
4. 首页点击“导入”，粘贴 QQ 歌单链接/ID；私有歌单可附加 Cookie。导入后长按卡片可删除。
5. 设置页可查看当前双源顺序、编辑自定义 JS 插件。

## 代码结构

```text
app/src/main/java/com/vkeys/music/
  MainActivity.java         首页、收藏歌单卡片、导入、迷你播放器
  SearchActivity.java       搜索页与真实封面结果卡片
  PlaylistDetailActivity.java 歌单详情、播放全部、删除
  PlayerActivity.java       全屏播放器、歌词、桌面歌词开关
  SettingsActivity.java     音源说明、JS 插件输入框
  PlaybackService.java      双源路由、5 秒 Future 熔断、MediaPlayer 5 秒看门狗
  GdStudioMatchSource.java  主源：同名同歌手跨平台匹配
  VKeysMusicSource.java     VKeys 兜底源
  SourceRepository.java     源池顺序与 JS 插件存储
  PlaylistStore.java        SharedPreferences JSON 歌单持久化
  ImageLoader.java / CoverImageView.java  网络封面与圆角裁剪
  LyricsView.java / LyricsOverlay.java   同步歌词与桌面歌词
```

## 限制说明

- 主源依赖公共 GDStudio API，服务状态不受本 App 控制；如果它临时不可用，会自动走 VKeys 兜底。
- VKeys 匿名访问时，部分付费歌曲只能返回试听；这是上游版权限制，App 已用时长检测拦截主源试听，但兜底源为了“至少能播”会接受试听。
- 5 秒硬截止优先保证“不卡死”，因此极慢网络下可能在 VKeys 即将成功时结束等待；这是按本次需求做出的取舍。
- 自定义 JS 插件目前只是界面与本地存储，不会被执行。
- 本项目仅供个人学习研究，请支持正版音乐。
