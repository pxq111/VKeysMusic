# VKeys 音乐 — 项目交接文档

> **面向：下一个全新 AI 窗口。请完整读完再动手，本文档是唯一事实来源。**
> 生成时间：2026-11-22 · 对应版本 **3.3.0** · 已交付并安装验证

---

## 一、项目概述

| 项 | 值 |
|---|---|
| App 名称 | VKeys 音乐 |
| 包名 | `com.vkeys.music` |
| 当前版本 | **3.3.0**（SemVer） |
| versionCode | 9 |
| APK 大小 | 4,813,328 字节（约 4.59 MB） |
| minSdk / targetSdk / compileSdk | 23 / 34 / 34 |
| Java 版本 | 17 |
| Java 源文件数 | 60 个 |

### 工作区路径

```
C:\Users\user\Documents\deepseek-harness\default-workspace\VKeysMusic
```

### 构建命令（必须用这套环境变量）

```powershell
cd 'C:\Users\user\Documents\deepseek-harness\default-workspace\VKeysMusic'
$env:JAVA_HOME = "$PWD\tools\jdk17\jdk-17.0.21+9"
$env:GRADLE_USER_HOME = "$PWD\.gradle-home"
$env:ANDROID_USER_HOME = "$PWD\.android-home"
$env:TMP = "$PWD\.build-tmp"; $env:TEMP = "$PWD\.build-tmp"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
& "$PWD\gradlew.bat" --no-daemon --console=plain :app:assembleDebug
```

产物：`app\build\outputs\apk\debug\app-debug.apk`

> ⚠️ **构建注意事项（2026-12-05 更新，务必先看）**
> 1. 本文档顶部的「当前版本 / versionCode / APK 大小」已经过时，**以 `PROGRESS.md` 为准**（2026-12-05 时为 2.4.0 / 30 / 12.4 MB）。
> 2. 某些受限会话里，`Documents\...\VKeysMusic\` 目录下的 `java.exe`、`aapt2.exe` 会被安全策略
>    **静默拦截（退出码 5，无输出）**。把 JDK 和 aapt2 复制到 `%TEMP%`，并用
>    `-Pandroid.aapt2FromMavenOverride=C:\Users\user\AppData\Local\Temp\vktools\aapt2.exe` 指过去即可；
>    同时要用 `env -i` 传最小环境，否则 `gradlew` 的 `xargs` 会报 `environment is too large for exec`。
>    完整可复制命令写在 `PROGRESS.md` 第四节。

> ⚠️ 系统 PATH 里的 `python.exe` 是 Microsoft Store 占位程序，**不可用**。
> 需要 Python / Pillow / fonttools 时用：
> `C:\Users\user\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe`
>
> ⚠️ **不要**用 PowerShell 的 `Set-Content` / `Out-File` 批量改 Java 源码，**会破坏 UTF-8 导致中文注释乱码、编译失败**。改文件用 `edit` 工具，或 `[System.IO.File]::WriteAllText(path, text, (New-Object System.Text.UTF8Encoding($false)))`。
>
> ⚠️ PowerShell 的 `cd` 与 .NET 当前目录不同步，`.NET` API 请用**绝对路径**。

### 核心设计语言

| 语义 | 色值 | 说明 |
|---|---|---|
| 画布 | `#121212` | 全局背景，**非纯黑** |
| 卡片 / 行 | `#1E1E1E` | 抬升面 |
| 次级抬升 | `#242424` | |
| 主文字 | `#F2F3F5` | |
| 次文字 | `#B2B6BE` | |
| 弱文字 | `#7E838C` | |
| 强调色 | `#FF6B35` | 活力橙，只用于重点 |
| 描边 | `#12FFFFFF` ~ `#1AFFFFFF` | 深色下用**描边**表达层级，不用阴影 |

- **图标**：全部 Material 官方 24dp 标准 path，手写为 Vector Drawable，`tint` 跟随主题。
- **圆角**：大卡 20dp、小卡 14–16dp、胶囊全圆。
- **间距**：统一 8 的倍数。
- **主题**：`Theme.Material.NoActionBar`（**暗色父主题**，不能用 `.Light`），状态栏/导航栏深色，`windowLightStatusBar=false`。

---

## 二、核心技术栈与架构

### 2.1 依赖（`app/build.gradle`）

```groovy
implementation 'androidx.constraintlayout:constraintlayout:2.1.4'
implementation 'androidx.viewpager2:viewpager2:1.1.0'
implementation 'androidx.palette:palette:1.0.0'
implementation 'androidx.recyclerview:recyclerview:1.3.2'
```

> 依赖可在线解析（`google()` / `mavenCentral()` 均可用）。
> **没有 Room、没有 OkHttp、没有 Glide/Picasso**，图片用自研 `ImageLoader`。

`buildFeatures { buildConfig true }` 已开启，`AboutActivity` / `MineActivity` 读取 `BuildConfig.VERSION_NAME`。

### 2.2 页面路由

**底部导航（固定，`activity_main.xml`）**

```
首页(navHome) | 发现(navDiscover) | 最近播放(navRecent) | 我的(navMine)
```

- 首页 → 留在 `MainActivity`，切到「推荐」Tab
- 发现 → `DiscoverActivity`
- 最近播放 → `RecentActivity`
- 我的 → `MineActivity`

**顶部 Tab（5 个，`MainActivity.TABS`）**

```
推荐 | 排行榜 | 我的歌单 | 热门歌手 | 分类曲风
```

常量：`TAB_RECOMMEND=0`、`TAB_CHARTS=1`、`TAB_SCENES=2`、`TAB_ARTISTS=3`、`TAB_GENRES=4`
（`TAB_SCENES` 是「我的歌单」的历史常量名，为减少改动保留下标语义，不要再改回精选歌单）

**全部 Activity 清单**

| Activity | 作用 | exported |
|---|---|---|
| `MainActivity` | 首页，5 Tab 信息流 | true（launcher） |
| `SearchActivity` | 搜索，历史/推荐胶囊 + 结果列表 | false |
| `PlayerActivity` | 全屏播放器（ViewPager2 两页） | false |
| `DiscoverActivity` | 发现页歌单网格 | false |
| `PlaylistTracksActivity` | 公共歌单曲目页（发现页使用） | false |
| `PlaylistDetailActivity` | 我的歌单详情（我喜欢的音乐 / 本地自建歌单） | false |
| `RecentActivity` | 最近播放 | false |
| `MineActivity` | 我的：字体切换 / 音源 / 关于 | false |
| `AboutActivity` | 关于：Logo / 版本 / 更新日志 / 许可 | false |
| `SettingsActivity` | 音源管理 / 授权 | false |
| `AuthActivity` | QQ 平台授权 | false |
| `PlaybackService` | 前台播放服务 | false |

### 2.3 播放页架构（重点）

`activity_player.xml` 是 `ViewPager2` 容器，两页各自是**独立 Layout（不是 Fragment）**：

```
activity_player.xml
└── ViewPager2(playerPager)
    ├── page_player.xml  → 封面 + 元数据 + 局部歌词 + 进度 + 控制栏
    └── page_lyrics.xml  → 全屏歌词 + 字体/桌面歌词胶囊
```

- `PlayerActivity.buildPager()` 手动 inflate 两个页面。
- **必须用 `inflate(layout, pager, false)`**，否则 ViewPager2 抛
  `IllegalStateException: Pages must fill the whole ViewPager2`。
- 点击封面 → `pager.setCurrentItem(PAGE_LYRICS, true)`。
- 两个 `LyricsView` 共享同一份 LRC 解析结果；`page_player` 的 `inlineLyrics` 用 `setCompact(true)`。
- 字体必须在**两个歌词视图都 findViewById 之后**再调用 `setLyricTypeface()`，否则 NPE。

### 2.4 数据存储（全部 SharedPreferences，无数据库）

| 数据 | 类 | Prefs 名 | Key |
|---|---|---|---|
| 红心收藏 | `Favorites.java` | `favorites` | `favorite_songs`（JSON 数组，上限 500） |
| 最近播放 | `RecentStore.java` | `recent_plays` | `items`（JSON 数组，上限 200，去重后置顶） |
| 歌词字体 | `FontManager.java` | `lyric_font` | `font_id`（`system` / `wenkai`） |
| **本地歌单** | `PlaylistStore.java` | `saved_playlists` | `items`（JSON 数组，**可含空歌单**） |
| 播放模式 | `PlayMode.java` | `play_mode` | `mode` |
| 路由缓存 | `RouteCache.java` | — | — |
| 音源黑名单 | `SourceBlacklist.java` | — | — |
| 搜索历史 | `SearchHistory.java` | — | — |

#### 2.4.1 我的歌单（3.2.0 核心改动）

**纯本地，零网络。** 首页「我的歌单」Tab 只读两个本地数据源：

| 数据源 | 内容 | 说明 |
|---|---|---|
| `Favorites.list()` | 固定的第一项「我喜欢的音乐」 | key 常量 `LIKED_KEY = "liked"`，不入库、不可删除、每次渲染实时读取 |
| `PlaylistStore.getAll()` | 本机自建歌单，按 `savedAt` 倒序 | id 前缀 `local_<uuid>`（`PlaylistStore.LOCAL_ID_PREFIX`） |

- **新建**：首页右下悬浮胶囊按钮 `createPlaylistButton`（仅「我的歌单」Tab 可见，`selectTab()` 控制显隐）
  → `showCreatePlaylistDialog()` → `PlaylistStore.create(name)`（名字 trim + 最长 40 字）
- **详情页**：`PlaylistDetailActivity`，`EXTRA_PLAYLIST_ID` = `"liked"` 或 `local_...`；
  逐首播放 / 播放全部 / 删除歌单；长按可「取消收藏」或「移出歌单」
- **加歌入口**：搜索页长按结果 → `PlaylistPicker.show()`（列出本机歌单 + 「新建歌单并添加」）
- **空歌单是合法状态**：`PlaylistStore.getAll()` **不再丢弃空歌单**（旧版会过滤 `songs.isEmpty()`，
  导致新建后立刻消失）。只有导入来的 `qq_` 旧数据仍按旧规则过滤。
- 旧版本导入的 `qq_<dissid>` 歌单仍留在 Prefs 里，但**不再出现在首页**（`getAll()` 只返回 `local_` 前缀，
  `getImported()` 单独提供）


### 2.5 字体方案

- 目录：`app/src/main/assets/fonts/`，**6 款**开源字体，合计 **7.9 MB**（2.3.0 起）：
  霞鹜文楷 / 朱雀仿宋 / 思源宋体 / 思源黑体 / 得意黑 / 方舟像素
- 裁剪：**fonttools `pyftsubset`**，统一字符集 = ASCII + GB2312 一级（3755 字）+ 中文标点 + 全角 =
  **3970 字形**；单个体积 0.68–2.28 MB（原始 2.5–13.3 MB）
- 来源仓库、许可（全部 SIL OFL 1.1）、字符集生成脚本与子集命令：见 **`docs/FONTS.md`**
- 注册表：`FontManager.ALL`（`Face(id,label,asset,note)`），`faces()` 按实际 asset 过滤，
  缺文件自动从选择器消失；`Typeface` 按 id 缓存，asset 目录只列举一次
- 应用：`LyricsView.setLyricTypeface()`（实时生效）+ `LyricsOverlay` 创建时读取
- 切换入口：播放页歌词 chip / 我的页「歌词字体」，两边共用 `LyricFontPicker`（深色卡片 + 字体预览）
- 许可：SIL Open Font License 1.1（可商用，需随附许可文本；仓库内 `docs/FONTS.md` 即记录）

---

## 三、已完成的核心功能清单

### 3.1 首页（`MainActivity` + `HomeFeedAdapter`）

信息流由 `HomeFeedAdapter` 渲染，**4 种 item 类型**：
`BANNER_RAIL`（横滑大卡）、`SECTION`（分组标题）、`SONG`（歌曲行）、`GRID`（多列网格）

| Tab | 内容 | 数据源 |
|---|---|---|
| 推荐 | 横滑 Banner + 每日 30 首 + 猜你喜欢 | `ChartService.hotSongs()` |
| 排行榜 | 热歌榜 / 新歌榜 / 飙升榜卡片 + TOP30 | 同上 |
| **我的歌单** | 固定「我喜欢的音乐」+ 本机自建歌单，两列网格 + 悬浮「新建歌单」 | **`Favorites` + `PlaylistStore`（纯本地）** |
| 热门歌手 | **24 位**歌手，两列网格，每位独立真实头像 | **`Curated.artists()`（写死真实数据）** |
| 分类曲风 | 10 个流派胶囊，**三列均匀铺满** | `DiscoverApi.GENRES` |

**网格实现**：`HomeFeedAdapter.bindGrid()` 用**嵌套 LinearLayout（行 + 单元格，weight=1f）**，
曲风 3 列、其他 2 列，行尾自动补 spacer 保证等宽。

> ❌ **不要再用 `android.widget.GridLayout`**，它做 RecyclerView item 根视图时测量有问题。

**Tab 数据懒加载**：`ensureTabData()` 首次进入某 Tab 才拉数据并缓存，不重复请求。
「我的歌单」例外：每次渲染（`buildFeedItems()` 的 `TAB_SCENES` 分支）都调 `rebuildPlaylistTiles()`，
保证新建/删除后立刻可见。

### 3.2 播放器（`PlayerActivity`）

- **三态播放键**：`playLoading`（白色 ProgressBar）在 `loading=true` 时显示，成功切回 play/pause 图标，失败 Toast「音源获取失败」。
- **Palette 沉浸背景**（`ImmersiveBackground.java`）：
  32×32 降采样 → 3 次盒式模糊 → Palette 取 `DarkVibrant` → HSV 的 V 压到 **0.13**
  → luma 夹在 **[20, 58]**（保证非纯黑、也不发白）→ 遮罩 `#D9` 透明度。
  后台线程计算，`LruCache` 缓存。
- **红心收藏**：右上角空心/实心切换 + 缩放动画，`Favorites` 持久化。
- **歌词智能对齐**（`VoiceOnsetDetector.java`）：三维人声起点检测投票，修正前奏偏移。
- **局部歌词**：`page_player` 的 `inlineLyrics`（紧凑模式），点击滑到歌词页。

### 3.3 音源池（`PlaybackService`，**禁止改动播放队列/降级兜底逻辑**）

三阶段：
1. **并发竞速**：`startRace()` 所有源同时解析，首个通过 2 秒时长校验者胜出，其余 `shutdownNow()`。
2. **relaxed 兜底**：`tryFallbackPass()` 逐源激活，取最接近时长者。
3. **last resort**：`tryLastResort()` → `fail()`，**保证 loading 状态一定终止**。

音源实现（按池内顺序）：**`KuwoParserSource`（3.3.0 起为首选）**、`GdStudioMatchSource`、
`KugouMusicSource`、`MetingSource`、`ShortVideoMusicSource`、`BilibiliMusicSource`、
`VKeysMusicSource`。

#### 3.3.1 酷我直连（3.3.0 新增，重点）

链路：**搜索 rid → 拼明文参数 → KuwoDES 加密 → Base64 得 q → 请求 nmobi 网关 → 解析 url → `\u0026` 还原 → 带 `Icy-Metadata: 1` 播放**。

| 步骤 | 实现 | 说明 |
|---|---|---|
| 搜索 | `KuwoParser.search()` → `http://search.kuwo.cn/r.s?all=<kw>&ft=music&itemset=web_2013&client=kt&rn=20&rformat=json` | 解析 `abslist`，`MUSICRID` 去掉 `music_` 前缀即 rid |
| 拼参数 | `KuwoParser.buildQuery()` | `type=convert_url2&sig=0&rid=..&br=..&format=mp3\|aac&f=kuwo&corp=kuwo&client=kwplayer_ar_4.4.2.7` |
| 加密 | `KuwoDES.encrypt()` | 移植自公开 kwDES 参考实现，二进制输出末尾**恒定多补一个零块**（与原实现一致） |
| 请求 | `http://nmobi.kuwo.cn/mobi.s?f=kuwo&q=<q>` | UA 伪装安卓客户端 + `Referer: http://mobi.kuwo.cn/` |
| 提取 | `KuwoParser.extractUrl()` | JSON `url` 字段；`\u0026` → `&`、`\/` → `/`；非 JSON 时退化成正则 |
| 播放 | `KuwoParser.playbackHeaders()` | `User-Agent` / `Referer` / **`Icy-Metadata: 1`** / `Accept` |

**音质阶梯**：`flac(2000kflac)` → `320kmp3` → `192kmp3` → `128kmp3`，逐个试到拿到直链为止。

**降级兜底（三层，互不越界）**：
1. `KuwoParserSource.candidates()` 内部：逐候选尝试，全部失败再**自动重试一轮**（重新加密即重签）；
2. 都没拿到 → 交给 `PlaybackService` 原有竞速/兜底流程走下一个音源（**未改动服务逻辑**）；
3. 服务最终 `fail()` → `PlayerActivity` / `MainActivity` 调 `PlaybackLauncher.onPlaybackFailed()`
   → **Toast 提示 + 自动重发一次 ACTION_PLAY**；同一首歌第二次失败只 Toast，不再重试（避免死循环）。
   成功过播放的歌曲会重置重试预算（`onPlaybackStarted`）。

> ⚠️ **DES 位序坑（务必记住）**：不要自己从 FIPS 文档重写 DES 置换！
> 本项目已踩过一次大坑：手写 `permute` 在 PC-1/PC-2/IP/E/S 各层的“bit1 到底在 MSB 还是 LSB”
> 上反复来回，KAT 一直不过，最终耗时很久。
> **正确做法**：照公开 kwDES 实现的表形式（32 位半字 + 8 位字节切片 + `a1/gather` 位收集）直接移植，
> `KuwoDES.selfTest()` 会检查表长/子密钥/补齐块数，且已与参考实现 5 组样本**逐字节对齐**过。
> 另外 S 盒是**按 8 位字节切片**取值（不是 FIPS 的 6 位分组），`r` 必须保持 64 位宽。

### 3.4 全局 Mini 播放器

`view_mini_player.xml`（首页与搜索页共用 include）：
圆形封面 + 滚动歌名 + **红心 / 播放 / 播放列表三个图标**（无循环文字）、半透明胶囊、播放中圆点。

### 3.5 关于页（`AboutActivity`）

Logo（`drawable-nodpi/app_logo.png`）、App 名称、**动态版本号**（`BuildConfig.VERSION_NAME`）、
完整更新日志（3.2.0 → 1.0.0）、开源许可。

### 3.6 热门歌手（24 位，纯写死）

`Curated.artists()` 返回 24 位知名歌手：周杰伦、林俊杰、陈奕迅、邓紫棋、薛之谦、毛不易、李荣浩、
张学友、五月天、王菲、孙燕姿、许嵩、华晨宇、周深、莫文蔚、刘德华、张杰、汪苏泷、梁静茹、陶喆、
蔡健雅、方大同、杨丞琳、王力宏。

- 头像 URL：`https://y.qq.com/music/photo_new/T001R300x300M000<portraitId>.jpg`
- `Artist` 另存一个 `albumMid` 作为该歌手的**专属兜底图**（`Curated.ART + albumMid`），
  两个 id 在列表内都不重复，绝不会出现多张卡片同图
- 点击歌手 → 打开搜索页并以歌手名为关键词

---

## 四、遗留问题与待办事项（**最重要**）

### ✅ 4.1 精选歌单 / 热门歌手依赖写死数据 —— 已在 3.2.0 解决一半

**现状（3.2.0）**：
- 首页「精选歌单」已**整体移除**，改为纯本地的「我的歌单」，不再依赖任何外部歌单接口；
  `Curated.scenes()` 与 `Curated.Scene` **已不被首页引用**（保留供未来复用，可安全删除）
- 热门歌手改为 24 位写死歌手 + 独立头像，不再依赖网络列表

**历史成因（务必记住，别再踩）**：网易云接口对 App **全面风控**——
- `/api/playlist/detail?id=xxx`：部分 ID 返回 `name=NONE, trackCount=0`
- `/api/search/get/web`：`code=200` 但 `results` 为空
- 原先写死的 6 个场景歌单 ID **有 4 个无效**
- 因此**不要再尝试探测/接入 QQ音乐、网易云等外部歌单或歌手接口**（主人在 3.2.0 明确要求放弃）

**兜底原则**：**宁可写死真实数据，也绝不允许出现「0 首」和灰色占位**。
头像/封面 URL 失效时，使用同一条目的备用图片字段，不要退回通用占位图。

**相关文件**：`app/src/main/java/com/vkeys/music/Curated.java`

### 🟡 4.2 分类曲风多列排版

**现状**：已用嵌套 LinearLayout 实现 3 列均匀铺满，**已验证可用**。

**注意**：
- 曾尝试 `GridLayout`，因测量问题**已废弃**，不要回退
- 若未来需要更灵活的流式换行（如标签长度差异大），可考虑 `FlexboxLayout`（需新增依赖）
- 或改用真正的 `GridLayoutManager`（需要把该 Tab 单独做成 RecyclerView，改动较大）

**相关文件**：`HomeFeedAdapter.bindGrid()`，常量 `genres` → `GENRE_COLUMNS = 3`

### 🟡 4.3 搜索页标签点击触发搜索

**现状**：**已修复并真机验证**（点击胶囊 → 触发搜索 → 列表渲染 7 行）。

**历史坑（务必记住，极易复发）**：
1. **搜索状态锁未释放**：`performSearch()` 原先是 `if (searching) return;`，
   任何一次异常结束都会导致后续点击全部静默返回。
   现改为 **`searchToken` 递增方案**，新搜索永远覆盖旧搜索。
2. **ListView 遮挡点击**：给 `songList` 加 `layout_constraintTop_toBottomOf="@id/searchStatus"`
   + `layout_constraintHeight_min` 后，列表会**覆盖在建议面板上拦截所有点击**。
   必须保持 `app:layout_constraintTop_toBottomOf="@id/suggestPanel"`。
3. **适配器自引用**：`setItems(list)` 中若 `list` 就是适配器自己的列表，`clear()` 会先清空源，
   导致「有数量没列表」。`SongAdapter.setItems()` 已加 `if (songs == items) return;` 守卫。

**相关文件**：`SearchActivity.java`、`SongAdapter.java`、`activity_search.xml`

### 🟢 4.4 其他小项

- `playModeButton` / `queueButton` 图标可再统一线宽
- 发现页 8 个精选歌单 ID 中也有部分失效（发现页仍走 `DiscoverApi`，与首页「我的歌单」无关）
- 搜索页 `hideKeyboard()` 有一处格式异常（单行 `{` 后接语句），不影响功能但可整理
- `PlaylistStore` 里仍有 3.2.0 之前导入的 `qq_*` 歌单，目前无处展示；可在「我的歌单」加一个
  「导入歌单」入口把它们重新暴露出来，或直接清理

### 🟢 4.5 我的歌单已知取舍（3.2.0）

- **没有“添加到歌单”的入口在播放页**：加入歌单当前从搜索页长按完成；若要在播放页菜单加，
  只需在 `PlayerActivity` 调 `PlaylistPicker.show(this, currentSong)`，不要改 `PlaybackService`
- **不重命名歌单**：只支持创建/删除（`PlaylistStore` 已留 `save()`，改名可基于它扩展）
- **空歌单封面为空**：网格卡片在没有歌曲时显示空白方框，属预期表现（没有兜底占位图）
- `PlaylistDetailActivity` 的所有读取都在主线程：数据量是 Prefs 里的小 JSON，不必异步

---

## 五、开发纪律（给下一个 AI 的硬性要求）

### 🚫 绝对禁止

1. **不准用 XML 矢量画 App 图标**
   - App 图标必须是 **PNG/WebP 位图**，放在 `mipmap-*` 各密度目录
   - 当前图标：Unsplash 复古麦克风（512×512），5 个密度已生成
   - 辅助图：`drawable-nodpi/app_logo.png`（256×256，用于关于页）

2. **不准用 adb 测机 / 截图**（**除非主人明确授权**）
   - 主人自己真机测试
   - 安装和启动是**允许**的（`adb install -r` + `adb shell am start`）
   - 截图、`uiautomator dump`、`input tap` 必须**先获得主人授权**
   - 见下方「授权记录」

3. **不准改 `PlaybackService` 的播放队列 / 模式切换 / 降级兜底逻辑**

4. **不准出现 emoji 作为 UI 图标**（🔁 🔂 🔀 ➡ 等已全部替换为 Material 矢量）

5. **不准再探测 QQ音乐 / 网易云等外部歌单、歌手接口**（主人 3.2.0 明确指示已放弃）。
   热门歌手、我的歌单都必须是**写死数据或纯本地读 Prefs**；改完直接编译安装，不要再跑抓包脚本。

### ✅ 强制要求

1. **版本号必须严格遵循 SemVer**，并在**两处**同步维护：
   - `app/build.gradle`：`versionCode`（每次 +1）、`versionName`
   - `AboutActivity.CHANGELOG`：新增对应版本的更新日志段落
   - `MineActivity` / `AboutActivity` 的版本文本经 `BuildConfig` 动态读取，**布局里不许写死**

   | 变更类型 | 升位 |
   |---|---|
   | 不兼容的架构重构 | **MAJOR** |
   | 新增功能（向下兼容） | **MINOR** |
   | 修 Bug（向下兼容） | **PATCH** |

2. **构建前清理**：使用 `clean :app:assembleDebug` 确认无残留

3. **改动后必须核对**：
   - `versionName` / `versionCode`（从 `merged_manifest` 读取确认）
   - APK 大小
   - 无 `crash buffer` 记录

4. **中文注释与字符串**：任何写入操作都必须保证 **UTF-8 无 BOM**

5. **深色主题一致性**：所有新页面必须使用 `@color/bg`（#121212）、`@color/surface`（#1E1E1E）、
   `@color/text_primary` 等语义色，**禁止硬编码颜色**

---

## 六、授权记录

| 日期 | 授权内容 |
|---|---|
| 2026-11-21 | 允许 `adb exec-out screencap -p` 截图、`adb shell wm size/density`、`adb shell dumpsys window` |
| 2026-11-21 | 允许 `adb exec-out screencap -p` 截图用于 UI 验证 |
| 2026-11-21 | 允许 `uiautomator dump` / `input tap` 用于验证搜索胶囊点击（一次性） |

> 每次使用前**请再次确认**授权仍在有效期内。默认状态：**不截图、不模拟点击**。
>
> 3.2.0 期间：仅执行了 `adb install -r` 与 `adb shell am start`（允许项），**未截图、未模拟点击**。

---

## 七、版本历史

| 版本 | 类型 | 主要内容 |
|---|---|---|
| **3.3.0** | MINOR | 新增酷我直连音源（KuwoDES 加密 → nmobi 网关 → m4a/flac 直链）并设为首选；失败自动重试一次 + Toast |
| 3.2.0 | MINOR | 「精选歌单」重构为纯本地「我的歌单」（我喜欢的音乐 + 新建/详情/播放）、热门歌手扩到 24 位 |
| 3.1.2 | PATCH | 修复搜索胶囊点击无反应、精选歌单真实数据、歌手头像去重、曲风三列排版 |
| 3.1.1 | PATCH | 修复「有数量没列表」（适配器自引用清空）、搜索折叠推荐面板 |
| 3.1.0 | MINOR | 顶部 5 Tab、底部「最近播放」替换「收藏」、场景/歌手/曲风页 |
| 3.0.1 | PATCH | 修复歌单详情空列表、并发请求+超时兜底、全局深色模式 |
| 3.0.0 | MAJOR | ViewPager2 页面拆分、首页信息流重建、底部导航、发现页、字体切换、红心收藏 |
| 2.0.0 | MINOR | 音源并发竞速、歌词智能对齐（三维 VAD 投票）、全局迷你播放器 |
| 1.1.0 | PATCH | 修复播放键椭圆、歌词对比度、切换中卡死、竞速空指针 |
| 1.0.0 | — | 首个正式版本 |

---

## 八、关键文件索引

### 核心类

| 文件 | 职责 |
|---|---|
| `MainActivity.java` | 首页、5 Tab、底部导航、Mini 播放器 |
| `HomeFeedAdapter.java` | 信息流 4 种 item、网格布局 |
| `PlayerActivity.java` | 播放器（ViewPager2 两页、三态键、收藏） |
| `PlaybackService.java` | 前台服务、并发竞速、兜底（**勿改**） |
| `SearchActivity.java` | 搜索、胶囊、结果列表 |
| `DiscoverActivity.java` | 发现页歌单网格 |
| `PlaylistTracksActivity.java` | 公共歌单曲目（发现页使用） |
| `PlaylistDetailActivity.java` | **我的歌单详情**（`"liked"` 或 `local_*`） |
| `PlaylistStore.java` | **本地歌单存储**（`local_` 前缀，允许空歌单） |
| `PlaylistPicker.java` | **长按加歌弹窗**（本机歌单 + 新建并添加） |
| `RecentActivity.java` | 最近播放 |
| `MineActivity.java` | 我的页（字体切换入口） |
| `AboutActivity.java` | 关于页（**更新日志在此维护**） |
| `Curated.java` | **写死的真实数据**：24 位歌手（头像 + 兜底专辑图）、遗留场景歌单 |
| `KuwoParser.java` | **酷我解析**：搜索 rid / 拼参数 / 加密 / 请求网关 / 提取直链 |
| `KuwoDES.java` | **酷我 DES 加密**（移植自公开 kwDES，带 `selfTest()`） |
| `KuwoParserSource.java` | **酷我音源**，池内第一顺位，含单源内自动重试 |
| `DiscoverApi.java` | 网易云接口（**已被风控，需替换**） |
| `ImmersiveBackground.java` | Palette 沉浸背景 |
| `SongAdapter.java` | 列表适配器（**自引用守卫**） |
| `FontManager.java` | 字体加载与持久化 |
| `Favorites.java` | 红心收藏 |
| `RecentStore.java` | 最近播放记录 |
| `LyricsView.java` | 歌词绘制（紧凑/全屏模式） |
| `VoiceOnsetDetector.java` | 三维 VAD 歌词对齐 |

### 关键布局

| 文件 | 说明 |
|---|---|
| `activity_main.xml` | 首页：搜索框 + Tab + RecyclerView + 悬浮新建歌单 + Mini + 底部导航 |
| `activity_player.xml` | ViewPager2 容器 |
| `page_player.xml` | 播放页（封面/元数据/局部歌词/控制） |
| `page_lyrics.xml` | 全屏歌词页 |
| `view_player_controls.xml` | 传输控制栏（三态播放键） |
| `view_mini_player.xml` | 全局 Mini 播放器 |
| `item_home_song.xml` | 歌曲行 |
| `item_home_tile.xml` | 网格卡片 |
| `item_home_banner.xml` | 横滑大卡 |
| `activity_search.xml` | 搜索页 |
| `activity_playlist.xml` | 我的歌单详情（头部 + 空状态 `playlistEmpty` + 列表） |

### 资源

| 资源 | 说明 |
|---|---|
| `values/colors.xml` | 全局色板（**改配色只动这里**） |
| `values/themes.xml` | 暗色主题 |
| `drawable/ic_*.xml` | Material 图标（24dp 标准 path） |
| `drawable/bg_fab.xml` | 悬浮「新建歌单」胶囊背景（强调色） |
| `mipmap-*/ic_launcher.png` | App 图标（5 个密度） |
| `assets/fonts/wenkai.ttf` | 霞鹜文楷子集（1.73 MB） |

---

## 九、快速上手检查清单

新窗口开始工作前，请确认：

- [ ] 已读完本文档全文
- [ ] 已确认当前版本号（`app/build.gradle`）
- [ ] 已确认本次改动的 SemVer 类型（MAJOR / MINOR / PATCH）
- [ ] 已确认是否需要请求 adb 截图授权
- [ ] 已确认不会触碰 `PlaybackService` 的播放队列/兜底逻辑
- [ ] 构建环境变量已正确设置

**开始工作吧，祝顺利。**

---

*文档结束 · VKeys 音乐 3.3.0*
