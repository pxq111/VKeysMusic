# VKeys Music 2.0 — 项目交接文档

> **2026-12-27 发布：3.5.0 / versionCode 84（MINOR · 新识曲引擎、离线囤词与打断续播）**
> - **听歌识曲重构**：`SongRecognizer` 改为 `AudioRecord` 直录 8000Hz/mono/16bit PCM 10 秒，顺序请求腾讯哼唱 `c6.y.qq.com/youtu/humming/search`（fpType=5→4，响应 songlist 字段为 UTF-8 Base64）、酷狗指纹 `gateway.kugou.com/fingerprint.service/v1/music_trackid_mulit`（签名 `MD5(KEY + 字典序参数 + PCM + KEY)`），AudD 仅兜底；实测四首热歌 4/4 命中。`RecognizeActivity` 增加静音检测与「最近认出」存档（最多 30 条去重，一键搜原版播放/清空）。
> - **歌词离线囤词**：`PlaybackService.applyLyrics()` 将 LRC/YRC 落地 `filesDir/lyrics/<MD5前24>.lrc`，`backgroundLyrics()` 先读缓存秒显再在线竞速刷新。
> - **来电/语音打断续播原位**：新增 `KEY_RESUME_AFTER_INTERRUPT`，临时 AudioFocus loss 暂停记秒，GAIN 后 `seekTo` + `togglePlayback()`；手动播放/销毁清标记；音频增强面板提供开关。
> - **进度条节点与铃声**：`SectionMarks` 全曲 RMS 能量包络计算副歌/高潮起点并本地缓存；`FluidSeekBar` 蓝/金刻度绘制与点击；修复刻度附近吞事件导致圆点卡在放大态；`RingtoneMaker`/`RingtoneDialog` 高潮/副歌 15s/30s 裁剪淡入淡出导出 M4A 并设默认铃声。
> - **官网内嵌**：`WebsiteActivity` 内嵌 `https://vkeys-music.pages.dev/`，「我的」与「关于与支持」可进入。
> - **适配与视觉**：`ScreenSize` 平板/大屏/小屏自适应（<600dp 保持原样，宽屏网格 3→4→6、底栏与迷你播放器限宽、横屏双栏播放页）；热门歌手扩至 66 位、曲风 30 类且每类独立封面（30/30 MD5 唯一）；桌面歌词长按 220ms 可拖动位置。
> - 版本号 3.5.0 / 84，签名沿用用户手机原配 `.android-home/debug.keystore`（SHA-256 `2ec7f8b8…222274`），已同步 `update-site/latest.json` 与 `update-site/app.apk`，推送 GitHub main、tag `v3.5.0` 与 GitHub Release（附 `VKeysMusic-3.5.0.apk` 资产），`releases/latest` 已指向 3.5.0。

> **2026-12-26 追加（同版本 3.4.4 / 83）：外文歌词自动中文翻译**
> - 新增 `LyricsTranslator.java`：`translateAsync` 收集无译文且非中文的行（汉字行跳过；日文假名/韩文/英文等需要翻译），
>   12 行/900 字一批用换行拼接请求，Google 免 Cookie 端点 `translate.googleapis.com/translate_a/single?client=gtx`
>   优先，失败退 `clients5.google.com/translate_a/t?client=dict-chrome-ex`，再退必应临时 token（当前常 401）；
>   批量行数对不上自动逐行重试；结果写回 `LrcLine.translation` 并内存缓存。
> - `LyricsView` 新增 `refreshTranslations()`（清折行缓存重绘）；`PlayerActivity` 收到歌词后调用翻译，译文到达后
>   刷新全屏与内联歌词视图；译文按现有样式在当前行下方中文小字居中展示，时间轴/逐字高亮不变。版本号保持 3.4.4/83。

> **2026-12-26 更新：队列面板/歌词换行/双 Tab 公告（3.4.4 / versionCode 83）**
> - **播放队列面板透底重叠**：`panel_queue.xml` 改用新建的实色 `bg_sheet_solid.xml`（surface 实底 + 顶部圆角 + 1dp 描边），
>   `PlayerActivity.showQueuePanel()` 的 `setDimAmount` 0.28 → 0.55，不再透出底层播放器控件。
> - **全屏歌词超长行换行**：`LyricsView` 非紧凑模式重写 `onDraw`：按当前行最大字号（24sp）预折行 `ensureWrap`/`wrapText`
>   （中文按字、英文尽量按空格断词），行块高度纳入 `blockUnits` / `centerPos` 平滑锚点；多行居中、去掉 `TextUtils.ellipsize`，
>   逐字高亮 `drawKaraokeLine` 按折行 `charStart` 沿用原时间轴；译文同步折行。紧凑内联预览保持原单行省略。
> - **公告改双 Tab**：`OfficialGroup` 重写为「宣群公告」（随机两张 `notice_01..04` 配图 + 群号胶囊 + 公告要点 + 加入群聊）
>   与「分享应用」（`share_qr.png` 二维码指向 `https://github.com/pxq111/VKeysMusic/releases/latest` + 链接胶囊 + 分享给朋友/复制链接/打开最新版本）；
>   启动自动弹仍按 3 天间隔。
> - 版本 3.4.4/83；新增 GitHub Release `v3.4.4`（附 APK 资产），发布链接即最新版。

> **2026-12-26 更新（同版本 3.4.3 / 82）：启动自动弹群公告**
> - 新增 `OfficialGroup.java`：统一群号/直链/公告弹窗（标签「官方公告」+ 标题 + 可点击复制的群号胶囊 + 四条公告卡片 +
>   主题色「加入群聊」主按钮 + 「暂不加入」）。`MineActivity` 入口改为调用 `OfficialGroup.show(this)`。
> - `MainActivity.onPostCreate`（仅全新启动）延迟 700ms 调 `OfficialGroup.maybeShowOnLaunch(this)`：本地记录
>   `official_group.last_shown_ms`，从未弹过或距上次超过 3 天（`INTERVAL_MS`）才弹一次。
> - 版本号保持 3.4.3 / 82（按用户要求不迭代）；已装机（清掉 official_group.xml 后冷启动验证：弹窗触发并写入时间戳，无崩溃），已推 GitHub main 并强制更新 tag v3.4.3。

> **2026-12-26 更新：官方群入口（3.4.3 / versionCode 82）**
> - `activity_mine.xml` 在「关于」分组顶部新增 `mineGroup` 行「加入官方群聊 · 反馈 BUG / 群号 1141702161」，图标 `ic_group`。
> - `MineActivity.showOfficialGroup()`：AppDialog 展示群公告（欢迎进群、反馈 BUG、更新公告、欢迎传播推荐），
>   「加入群聊」打开 QQ 群分享直链（`OFFICIAL_GROUP_URL`，失败则复制链接+群号）；长按该行复制群号。
> - 版本 3.4.3/82，已推 GitHub main + tag v3.4.3，并安装到手机。

> **2026-12-26 更新：开屏图池回滚为用户精选 31 张（3.4.2 / versionCode 81）**
> - 移除上一轮外部搜图的 35 张（splash_13..47 及全部旧 splash 文件），开屏池替换为用户提供的 31 张图
>   （少女/动漫/少量风景，720 宽 JPEG q80，splash_01..31.jpg）；诗句池保持 114 句古诗词。
> - 保留 3.4.1 的 114 句诗句；APK 15.7MB。

> **2026-12-26 更新：开屏图池与诗句扩充（3.4.1 / versionCode 80）**
> - 开屏图池 12 → 47 张：新增 31 张少女图（18 张韩系/ins 真人 + 13 张二次元萌系，来源 Bing 图片搜索的公开壁纸站/元气壁纸/堆糖/新浪图库）
>   + 4 张风景（椰影弯月、粉蓝云霞、海滩日落、飞鸟剪影），统一 720x1280 JPEG q76，位于 `drawable-nodpi/splash_13..47.jpg`。
> - 开屏诗句池 16 → 114 句（新增 105 句古诗词，保留原有现代句）。
> - 候选原图与预览：`C:/Users/user/WorkBuddy/2026-12-26-16-29-47/splash-final-candidates/`（preview.html + sheet_1..3.jpg）。
> - APK 17.3MB（接近 jsDelivr 20MB 单文件上限，后续再加图需注意）。已发布 tag v3.4.1 并安装到手机。

> **2026-12-26 更新：开屏动画 + 榜单乐器插画（3.4.0 / versionCode 79）**
> - **开屏**：新增 `SplashActivity`（manifest 的 LAUNCHER 改为它，`MainActivity` exported=false）。
>   12 张用户提供图片压缩为 `drawable-nodpi/splash_01..12.jpg`（720 宽 JPEG），每次冷启动随机一张 + 随机诗句（16 句），
>   图片淡入+轻微推近、诗句自下浮出，约 1.05s 后淡入 `MainActivity`；期间后台线程预加载 `LocalStreamProxy`、B 站指纹、`ChartService.hotSongs()`。
>   新增 `Theme.VKeysMusic.Splash`（全屏深色底）与 `bg_splash_scrim`。
> - **榜单占位图**：`fixed_chart_hot/new/rise.jpg`（640x320）替换为冷调乐器主题插画：电吉他、录音麦克风、黑胶唱片+上升柱状图。
> - 手机安装 3.4.0/79；已发布 tag v3.4.0。

> **2026-12-26 更新：下载进度可视化（3.3.6 / versionCode 77）**
> - 后台下载后再次点「检查更新 / 立即更新」不再只 toast，而是 `Updater.showProgress(activity)` 重新打开绑定实时状态的进度弹窗；
>   关于页按钮在下载中显示「正在下载更新 · 点击查看进度」，点击即看进度。
> - 通知栏在下载期间显示带进度条的常驻通知（点击回关于页），完成后替换为「更新已下载完成 · 点击安装」，取消则清除。
> - 下载状态（`downloadStatus` / `downloadPercent`）提升为静态，弹窗重建后立即回显当前进度。
> - 手机装 3.3.6/77；随后发布 3.3.7/78 作为验证应用内更新目标。

> **2026-12-26 更新：更新下载体验（3.3.4 / versionCode 75）**
> - 下载改为多镜像并发建连竞速（`openFastest`）：jsDelivr 各节点 @v<ver> / ghproxy.net / gh-proxy.com / Raw / workers
>   同时连，谁先吐出第一块数据谁流式写盘，其余立刻关闭；中途断了按顺序换剩余线路。状态实时显示「正在下载 x%」。
> - 进度弹窗新增「后台下载」：关闭弹窗后下载继续，完成后若在前台直接拉起安装，否则发通知（点击安装），
>   回到「关于/首页」时 `resumePendingInstall` 也会自动续装。
> - 清单来源补充 ghproxy.net、jsd.onmicrosoft.cn、gcore/testingcf jsDelivr 节点；单源超时 4s。
> - `VKeysApp` 生命周期回调维护前台 Activity（`Updater.onActivityResumed/Paused`）。
> - 手机已安装 3.3.4/75；随后发布 3.3.5/76 作为验证应用内更新的目标版本。

> **2026-12-26 更新：更新下载线路（3.3.3 / versionCode 74）**
> - `Updater.fetchOne` 按 `versionName` 推导 tag 固定镜像 `fastly/cdn.jsdelivr.net/gh/pxq111/VKeysMusic@v<versionName>/update-site/app.apk`
>   并排在最前；`startDownload` 改为镜像优先、workers.dev 最后兜底；下载后仍校验 versionCode。
> - 发版流程固定为：改版本号 → 构建 → 复制 update-site/app.apk 与 latest.json → commit+push main → `git tag v<versionName>` + push tag
>   → 等 30~60s jsDelivr 索引 tag → 用 `@v<versionName>/update-site/latest.json` 验证。手机保持 3.3.0/71 用于验证应用内更新到 3.3.3。

> **2026-12-26 更新：更新可靠性（3.3.2 / versionCode 73）**
> - `Updater` 新增 `fetchFromLatestTag()`：查 GitHub 最新 tag（如 v3.3.2）→ 用 `fastly.jsdelivr.net/gh/pxq111/VKeysMusic@<tag>/update-site/latest.json`
>   拉清单（tag 不可变，CDN 缓存即时生效，无需等 @main 刷新）；下载后 `apkVersionCode` 校验 versionCode，镜像缓存旧包自动换下一个。
> - 发布流程：每次发版打 tag `vX.Y.Z` 并 push（jsDelivr 按 tag 取文件）。
> - 3.3.2/73 已构建、推送 GitHub、打 tag；手机保持 3.3.0/71 用于验证应用内检查更新 → 镜像下载 → 安装。

> **2026-12-26 更新：更新线路优化（3.3.1 / versionCode 72）**
> - `Updater.MANIFEST_URLS` 顺序调整为：jsDelivr(cdn) → jsDelivr(fastly) → GitHub Raw → gh-proxy → workers.dev（仅最后兜底）。
> - 发布 3.3.1/72 到 GitHub `update-site/`（latest.json + app.apk），jsDelivr/Raw 镜像实测返回 72；
>   手机保持在 71 用于验证应用内检查更新 → 镜像下载 → 安装全链路。

> **2026-12-26 更新：B站收藏夹导入 + 更新多来源竞速（3.3.0 / versionCode 71）**
> - **B站收藏夹导入**：新增 `BiliPlaylistApi`（`x/v3/fav/folder/created/list-all` + `collected/list` + `fav/resource/list`，
>   走 `CookieStore.BILIBILI` / `BiliCookieStore.sessData`，mid 从 `DedeUserID` 或 `nav` 接口取）。
>   `MainActivity` 新建歌单弹窗新增「从哔哩哔哩导入收藏夹 ›」；`AppDialog.prompt` 支持多个底部入口；
>   导入的歌单 id 前缀 `bili_<mediaId>`，`PlaylistStore.isImported` 已放行，`PlaylistStore.save` 保存后出现在「我的歌单」。
> - **检查更新多来源**：`Updater.MANIFEST_URLS` 并发请求 workers.dev / jsDelivr（cdn+fastly）/ GitHub Raw / gh-proxy，
>   谁先返回合法且更新的清单用谁（单源 5s 连接超时，不再被 workers.dev 10s 超时拖死）；清单新增 `apkMirrors`，
>   下载失败自动依次换镜像。`update-site/latest.json` 已加 `apkMirrors`（jsDelivr / fastly / raw）。
> - 版本：`versionCode 71` / `versionName "3.3.0"`，`AboutActivity.RELEASES` 已补 3.3.0；`clean :app:assembleDebug` 成功，
>   aapt2 核对 71/3.3.0；已推送 GitHub `main`（jsDelivr / Raw 镜像来源生效），已 `adb install -r` 到手机并核对。

> **2026-12-26 更新：主题色全局生效 / 新图标 / 弹窗统一 / 搜索加速（3.2.1 / versionCode 70）**
> - **主题色全局生效**：新增 `AccentSkin.java`，`VKeysApp` 注册 `ActivityLifecycleCallbacks.onActivityResumed` 时遍历视图树，
>   把仍为默认极光蓝的文字色、纯色/渐变背景（含 Ripple/Layer 包裹）替换为用户选中的主题色；Java 中所有
>   `R.color.accent` 引用改为 `ThemeColors.accent(...)`（`FluidSeekBar`、`VinylDiscView`、`PlayerActivity` 等自定义绘制同步）；
>   `AppDialog` 主按钮改为按主题色现算渐变；外观页切换主题色后立即 `AccentSkin.apply(this)`，其余页面回到前台自动同步。
> - **全新 App 图标**：冷调渐变（极光蓝 #2F6BFF → 星河紫 #6C5CFF → 薄荷青 #2ED3B7）+ 白色音符；
>   重生成 `mipmap-*/ic_launcher.png`、`ic_launcher_round.png`，自适应图标 `ic_launcher_bg_new.xml`（渐变）/
>   `ic_launcher_fg_new.xml`（白音符）；`drawable-nodpi/app_logo.png` 换成同一图标，关于页与桌面图标一致。
> - **更新日志精简**：`AboutActivity.createPanel` 每个版本只显示「版本号 + 一句话摘要」，不再展示子弹列表与折叠交互。
> - **弹窗统一**：`AppDialog` 新增 `prompt()`（输入弹窗）与 `sheet()`（列表弹窗）；首页新建歌单弹窗、`PlaylistPicker`
>   加入歌单/新建并添加、QQ 歌单导入列表全部改为 `bg_dialog` 卡片风格，不再用系统 AlertDialog。
> - **搜索页**：去掉「曲库 N 首 · B站 N 首 · 点击卡片播放」状态文案（有结果时隐藏状态行）；`SearchActivity` 线程池改
>   `newFixedThreadPool(2)`，曲库与 B 站**并发请求、先到先显示**（`onSearchPart`），两路都结束才判定无结果。
> - **检查更新修复**：`Updater.fetchLatest` 加时间戳查询参数 + `Cache-Control: no-cache` 禁缓存；
>   `checkManually` 遇到自动检查进行中改为延迟续查（最多约 10 秒），不再把「检查更新」按钮永久卡在「正在检查更新…」。
> - 版本：`versionCode 70` / `versionName "3.2.1"`，`AboutActivity.RELEASES` 补 3.2.1 条目，`update-site/latest.json`
>   同步 70/3.2.1，`update-site/app.apk` 与根目录 `app-debug.apk` 已更新；`clean :app:assembleDebug` BUILD SUCCESSFUL，
>   aapt2 核对 versionCode=70 / versionName=3.2.1。
> - **待办**：线上 Cloudflare Worker（vkeys-update.811448323.workers.dev）当前仍是 3.0.0 / versionCode 63 的旧清单，
>   需把 `update-site/latest.json` 与 `update-site/app.apk` 重新上传后，应用内检查更新才会看到新版本。

> **2026-12-26 更新：歌词多源竞速与界面修复（3.2.0 / versionCode 69）**
> - **歌词多源竞速**（`PlaybackService`）：新增 `lyricExecutor` 线程池与 `lyricRaceToken`。song 开始即并发请求
>   QQ（`VKeysMusicSource.lyricsFor`，失败退回 `ApiClient.getLyrics`）、酷我（`KuwoLyrics.fetch`：Kuwo 搜索 rid
>   → `m.kuwo.cn/newh5/singles/songinfoandlrc` 转 LRC）、网易云（`ApiClient.getLyricsFallback`），**不含 B 站源**。
>   任一快源先到且 `lyrics` 尚空即 `applyLyrics` 展示；QQ 到达后 `LyricAligner.sameLyrics()` 比对，一致保留当前，
>   差异明显（错误率 >15%）才替换为 QQ。音源自带歌词（B 站字幕）仍走 `applySourceLyrics()` 并作废本次竞速。
>   `backgroundLyrics` 不再自己串行调用 `ApiClient.getLyrics`，只对 B 站/未就绪音源安排 `deferSourceLyricsRetry`。
> - **AI 卡片 UI**：`ArtworkPlaceholder.aiCover` 改为圆角裁切（26% 半径）+ 冷调渐变（蓝 #2F6BFF→紫 #6C5CFF→青 #2ED3B7），
>   解决图标方边/暖色与圆角卡片不搭的问题。
> - **AI 页静默加载**：`AiActivity` 新增 `maybeAutoLoad()`：进入页面若 `songs` 为空且已登录且不忙，静默
>   `askDoubao(true)`（无全屏思考遮罩，状态行提示）；`onResume` 在空闲时重新 `renderStored()` 并自动补全未完成歌曲。
> - **最近播放队列**：`MainActivity.queueFor()` 在 `TAB_RECOMMEND` 下若歌曲在 `recentSongs()` 中，返回整份最近播放列表
>   作为队列（修掉首页推荐「最近播放」区块只播单曲/榜单的问题）；`RecentActivity` 原本已传整份列表。
> - **纯音乐桌面歌词**：`LyricsOverlay.setLyrics()` 过滤「此歌曲为没有填词的纯音乐 / 纯音乐，请欣赏」等占位行，
>   全部过滤时 `placeholderOnly` 让 `OverlayLyricsView.setSuppressEmptyHint(true)` 连等待提示也不画。
> - **「我的」返回按钮裁切**：`activity_mine.xml` 的 `backButton` `layout_marginLeft` 从 `-12dp` 改 `0dp`（负边距被父布局裁掉左半边）。
> - 版本：`app/build.gradle` → `versionCode 69` / `versionName "3.2.0"`，`AboutActivity.RELEASES` 补 3.2.0 条目；
>   `update-site/latest.json` 同步 69/3.2.0、`update-site/app.apk` 已更新；APK 已 `adb install -r` 到手机并核对 3.2.0/69。
>   `clean :app:assembleDebug` BUILD SUCCESSFUL。

> **2026-12-26 更新：预补全 + 整单播放 + 修复点歌闪退（3.1.3 / versionCode 68）**
> - 首页启动即后台预补全 AI 推荐列表：`MainActivity` 冷启动与收到推荐广播时都调 `ensureAiCompletion()`（`aiCompleting` 防重入），滑到「AI 推荐」页时歌名/封面/时长已对应好。
> - `AiActivity` 补全后广播 `ACTION_AI_RECOMMENDATION_READY`；`ResolvingPlayback.completeInBackground` 改用调用方 context（Activity 而不是应用 applicationContext）调 `PlaybackLauncher.play`，修复 Android 10+ 用 Application Context 启动 Activity 抛异常导致点歌闪退。
> - `PlaybackLauncher.play`：非 Activity 的 Context 自动加 `FLAG_ACTIVITY_NEW_TASK` 再 startActivity（并 catch 异常）。
> - 修复 AI 推荐只能播一首：点 AI 列表歌曲时队列改为整份推荐列表并定位当前歌；`AiActivity` 过滤已听过的歌。
> - `versionCode 68` / `versionName "3.1.3"`，`AboutActivity.RELEASES` 已补 3.1.3、3.1.2 条目，`update-site/latest.json` 同步 68/3.1.3，APK（app-debug.apk / update-site/app.apk）与手机端均为 3.1.3/68。

> **2026-12-26 更新：曲库补全改用 VKeys 接口（3.1.2 / versionCode 67）**
> - `SongResolver` 主通道改为 `https://api.vkeys.cn/v2/music/tencent`（与 App 搜索页同一接口，`word`+`num=20`），按歌名+歌手取候选并要求歌手也对上才采用；歌名+歌手没命中时再按纯歌名搜一次。
> - 旧 QQ 网页搜索（`c.y.qq.com/soso/fcgi-bin/client_search_cp`）返回 HTTP 500 只保留作兜底，不再让曲库补全整体落到 B 站随机视频兜底。
> - 首页「AI 推荐」后台补全可拿到真实 mid、专辑封面与时长并自动刷新列表。
> - `versionCode 67` / `versionName "3.1.2"`，`AboutActivity.RELEASES` 已补 3.1.2 条目。

> **2026-12-26 更新：首页去重 AI 入口 + AI 列表自动补全 + 曲库匹配修复（3.1.1 / versionCode 66）**
> - `MainActivity`「推荐」标签页移除顶部 `HomeFeedAdapter.Item.aiCard(aiCard())`，AI 入口只保留底部最右「AI 推荐」标签；「AI 推荐」标签仍保留入口卡 + 列表。
> - `MainActivity.ensureAiCompletion()`：进入 AI 标签或收到 `ACTION_AI_RECOMMENDATION_READY` 时，若 `AiLibraryStore` 列表有缺 mid 的歌，后台 `ResolvingPlayback.completeInBackground` 自动补全（先 `SongResolver.attach`），完成后写回 `AiLibraryStore` 并广播刷新；之前只有 `AiActivity` 会补全，首页/自动推荐列表一直没封面没身份。
> - `SongResolver` 匹配修复：`search()` 先按「歌名 + 歌手」搜，无命中再纯歌名兜底；`parseFirst()` 要求同名候选的歌手也对得上（`artistMatches` 归一化含包含比对，支持 G.E.M.邓紫棋↔邓紫棋、A/B 合唱），只有同名但歌手不对时返回 null，不再把翻唱/同名不同人的录音挂到 AI 歌名上（此前取第一条同名结果导致"对不上"）。
> - 版本：`versionCode 66` / `versionName 3.1.1`，`AboutActivity.RELEASES` 已补 3.1.1 条目，`update-site/latest.json` 同步 66/3.1.1；APK 已通过 adb 覆盖安装到手机（versionCode=66）并核对。线上 Cloudflare Worker 仍未重新上传。

> **2026-12-26 更新：应用内自动更新 + AI 推荐优化（3.1.0 / versionCode 65）**
>
> **应用内自动更新（新文件 `Updater.java`）**
> - 清单 `https://vkeys-update.811448323.workers.dev/latest.json`（Cloudflare Worker 静态资产，与 `update-site/latest.json` 一致）。
> - `Updater.fetchLatest()` 走现有 `Http.request`（HttpURLConnection，无 OkHttp）读取 JSON，校验 versionCode / http(s) apkUrl。
> - 冷启动：`MainActivity.onCreate` → `Updater.maybeAutoCheck`，**每次打开都无条件请求清单，线上 versionCode 更新就弹确认（已去掉 12h 节流与"同版本只弹一次"）**；失败静默；`MainActivity.onResume` / `AboutActivity.onResume` 负责「安装未知应用」授权返回后继续安装。
> - 手动入口：「关于」页版本号下方新增 `aboutCheckUpdate` 按钮（`bg_button_ghost` + `@color/accent`），始终联网检查并弹结果。
> - 流程：AppDialog 确认 → 进度弹窗（可取消）→ 下载到 `getExternalFilesDir(null)/update/VKeysMusic-<version>.apk`（先 .part，校验 PK 头与总长度）→ FileProvider `${applicationId}.fileprovider`（`res/xml/file_paths.xml` 只暴露 `update/`）→ `ACTION_VIEW` 拉起系统安装器；Android 8+ 未授权时跳 `ACTION_MANAGE_UNKNOWN_APP_SOURCES`，返回自动续装。
> - Manifest 新增 `REQUEST_INSTALL_PACKAGES` 权限与 FileProvider；Android 23+ 全兼容，无新增 Gradle 依赖。
>
> **AI 推荐优化（`AiRecommender.java` / `DoubaoPrompt.java` / `AiActivity.java`）**
> - 提示词重写并只保留一份（删除未使用的 `SYSTEM_PROMPT`）：列出常听歌手、喜欢的歌、风格偏好；要求约 70% 相似 + 30% 拓展、真实可搜、同一歌手最多 3 首、跳过已列歌曲及翻唱/伴奏/DJ/加速/Live 版本、歌名不带《》与括号后缀、理由 ≤24 字、按贴合度排序。
> - 豆包网页附加契约 `DoubaoPrompt.OUTPUT_CONTRACT` 精简为「直接给答案、不联网搜索、只输出 JSON」+ 动态首数，避免与主提示词冲突。
> - 解析增强：兼容中文键名（歌名/歌手/歌手名/推荐理由等）、artist 数组拍平、` - ` 后缀清理、归一化去重、过滤翻唱/伴奏/纯音乐等非正式版本；`AiActivity` 再按 `AiRecommender.isKnown()` 过滤掉用户已听/已收藏的歌。
>
> **版本与构建**：`app/build.gradle` → `versionCode 65` / `versionName "3.1.0"`，`AboutActivity.RELEASES` 顶部已补 3.1.0 条目。
> `:app:compileDebugJavaWithJavac`、资源处理、dex 全部成功（`clean` 在本次会话被文件锁拦截，手动清空 `app/build` 后执行 `:app:assembleDebug`）。
> 因本机会话 `packageDebug` 写入 0 字节 APK（zipflinger 报 EOCD，属环境问题），最终 APK 由构建中间产物（`resources-debug.ap_` + dex + assets + base.jar）经 Python zip 组装，再 `zipalign -p 4` + `apksigner`（`.android-home/debug.keystore`，与旧包同一证书 2ec7f8b8…）签名；`apksigner verify` v1/v2/v3 全部通过；`aapt2 dump badging` 核对 versionCode=65 / versionName=3.1.0。APK 11,817,791 字节，已复制到 `app-debug.apk`、`update-site/app.apk`，`update-site/latest.json` 已更新为 65/3.1.0。
> **待办**：把新的 `update-site/app.apk` 与 `update-site/latest.json` 重新上传到 Cloudflare Worker `vkeys-update`（本机代理已关闭，未在线验证）。
> **未做真机安装/截图验证（按 MD 默认不 adb）**。

> **2026-12-26 更新：VKeys Flow 冷调液态玻璃 UI 重置（3.0.0 / versionCode 63，纯静态交付）**
>
> **背景**：首版 3.0.0（vc62）激进重排布局（改播放页结构、引入默认玻璃封面并藏掉黑胶、全局暖橙极光）
> 经主人反馈存在问题（歌词看不到、原有功能观感被削弱、页面臃肿、色调单一、与次要页面不协调），
> **已整树回滚到 2.15.2 基线重做**。本版原则：**只做资源层与绘制层升级 + 属性级布局微调，
> 不删任何视图、不改任何约束链、不改播放/歌词/手势逻辑**（`PlaybackService` 等核心零改动）。
>
> **设计语言**：
> - 冷调动态色板：`values` = 日间 Day Glass、`values-night` = 夜间 Night Glass（标准命名）；
>   `Appearance` 默认 `MODE_DARK`，`VKeysApp.onCreate` 调 `applyThemeMode(Context)`（API 31+）；
>   修正主题映射：`MODE_LIGHT→NIGHT_NO`、`MODE_DARK→NIGHT_YES`、`SYSTEM→AUTO`（浅色真正生效）。
> - 强调色三元组改为冷调：`accent 极光蓝 #5AA7FF → accent_2 星河紫 #7C5CFF → accent_3 薄荷青 #2ED3B7`；
>   `ThemeColors` 预设改为 极光蓝(默认)/星河紫/薄荷青/活力橙/樱花粉/日落金（暖色仍可选）。
> - 玻璃资产：2 层结构（1px 高光描边 + 上亮下透填充），卡片 24dp / 行 20dp / 小 16dp / 弹窗 30dp；
>   覆盖 `bg_card(_ripple/_small/_shadow)`、`bg_chip(_dark/_active)`、`bg_dialog`、`bg_edittext`、
>   `bg_button_*`、`bg_fab`、`bg_icon_button`、`bg_search`、`bg_tile_ripple`、`bg_font_row(_selected)`、
>   `bg_tag`、`bg_ai_*` 等；新增 `bg_screen`（静态冷调极光底，所有次要页面根背景 + 窗口背景）、
>   `bg_glass_circle_dark/_soft`、`bg_mini_play`、`bg_nav_dock`、`bg_nav_pill`、`bg_tab_active`。
> - 自绘层：`AuroraView`（首页铺底 / 播放页 overlay，30fps 节流，主光斑跟随主题色或封面主色，
>   其余三团固定冷调）；`FluidSeekBar`（继承 SeekBar，仅换绘制：胶囊轨道 + accent→邻近色渐变 +
>   呼吸光晕滑块）；`AccentDrawable` 光球；`VinylDiscView` 加主色光晕 / 玻璃边 / 轴心染色；
>   `LyricsView` 当前行 24sp + 主色→邻近色流光渐变（触摸、滚动、跳转逻辑完全未动）。
> - 布局仅属性级修改：`activity_main`（玻璃搜索胶囊/设置圆键、Tab 改 14sp 极光胶囊选中态、
>   底部导航改悬浮玻璃坞 + 选中胶囊、移除无引用的 `navDivider`、加 `homeAurora`）、
>   `view_mini_player`（72dp 胶囊 + 42dp 渐变播放键）、`page_player`（顶栏 5 键圆形玻璃底、
>   标题/歌手字号、`SeekBar` 换 `FluidSeekBar`、**其余结构与约束原样**）、
>   `view_player_controls`（上一首/下一首圆形玻璃底）、`page_lyrics`（胶囊内边距/字号）、
>   `activity_player`（加 `playerAurora` 叠层）。**逐布局比对 ID 集合：除 `navDivider` 外零删除，
>   只新增 `homeAurora` / `playerAurora`。**
> - `HomeFeedAdapter`：横幅卡片不再用纯色覆盖玻璃背景（保留 `bg_card_shadow` 玻璃框）。
> - `AppearanceActivity`：硬编码深色色值改为语义色资源，浅色模式下可读。
> - `ImmersiveBackground`：`TARGET_VALUE 0.13→0.15`、`SCRIM_ALPHA 0xD9→0xC8`（封面透出更多颜色）。
> - 补 `values(-night)/bools.xml` 的 `light_system_bars`，主题用 `@bool` 自动反转系统栏图标。
>
> **版本**：`versionName 3.0.0` / `versionCode 63`（vc62 为回滚掉的试验构建，同版本名更高 code 以覆盖安装）；
> `AboutActivity` 更新日志已同步。
>
> **验证（纯静态，未触碰设备）**：`clean :app:assembleDebug` BUILD SUCCESSFUL；aapt2 dump badging
> 核对 versionCode=63 / versionName=3.0.0；APK 约 12.5 MB；无未跟踪的源文件遗漏。
>
> **已知边界**：API < 31 设备 `setApplicationNightMode` 无效，默认走日间（Day Glass）色板；
> 播放页 / 歌词页按原有设计始终为深色沉浸底（文字硬编码浅色），不受日/夜色板影响。

> **2026-12-20 更新：修复点歌词跳到第一句（2.15.2 / versionCode 61）**
> 2.15.1 修好了"点了没反应"，但点任意行都跳到第一句。根因：`PlayerActivity` 点歌词发
> `ACTION_SEEK` 时误用 `EXTRA_POSITION_MS`（=state_position，状态广播 key），而 service 的
> ACTION_SEEK 分支读 `EXTRA_SEEK_MS`（=seek_ms），读不到→默认 0→seek 到 0。
> 修正为 `EXTRA_SEEK_MS`（与 seekBar 一致）。已静态核对全项目两处 ACTION_SEEK 收发都用
> EXTRA_SEEK_MS，无其它误用。clean 编译 + 装机核对 2.15.2/61 通过。

> **2026-12-20 更新：修复点歌词跳转（2.15.1 / versionCode 60）**
> 默认跟随模式下点歌词行无反应：`LyricsView.onTouchEvent` 在 `!manualScroll` 分支
> `return super.onTouchEvent(event)`，而 View 不可点击 → super 对 DOWN 返回 false → 不消费
> → 收不到 UP → 单击检测从不触发（事件被 ViewPager2 拿去切页）。
> 修复：跟随模式自己消费触摸——DOWN 返回 true，单击(dispatchLineClick)跳到该行时间；
> 横向滑动通过新增 `OnHorizontalSwipeListener` 回调 PlayerActivity `pager.setCurrentItem(PAGE_PLAYER)`，
> 保留"右滑切回播放页"体验。手动滚动模式的原有逻辑不变。clean 编译 + 装机核对 2.15.1/60 通过。

> **2026-12-20 更新：界面统一与播放手势（2.15.0 / versionCode 59）**
> 1. `AppDialog.java`：应用内统一卡片确认弹窗（bg_dialog 卡片、主题色主按钮、ghost 次按钮），
>    纯代码构造。`confirm/info/danger` 三种，替代系统 AlertDialog。批量替换约 12 处：
>    PlaylistDetail(3)、Recent、Discover、Appearance(2)、AiActivity、Player(无音源提示)、
>    MainActivity(支持开发者/QQ登录/QQ提示)、Settings(抽到了)。带输入框/列表的弹窗暂保留原生。
>    顺手去掉"支持开发者 ❤️"里的 emoji（MD 禁 emoji）。
> 2. 耳机/蓝牙断开自动暂停：PlaybackService 动态注册 ACTION_AUDIO_BECOMING_NOISY，
>    收到且 playing 时 pauseInternal()；onCreate 注册、onDestroy 注销。
> 3. 播放页封面手势：vinyl 的单击(切歌词页)改为 GestureDetector.onSingleTapConfirmed，
>    双击→togglePlay；左右滑(>56dp 且水平>垂直×1.4)→上/下一首，检测到横向意图时
>    `pager.requestDisallowInterceptTouchEvent(true)` 避开 ViewPager2 切页。抽了 togglePlay()。
> 4. 点歌词跳转：LyricsView 加 OnLyricClickListener，点击 y 坐标按
>    `index=round(position+(y-centerY)/lineHeight)` 反推行号→timeMs；跟随模式用独立
>    GestureDetector.onSingleTapUp（不消费触摸，保留 ViewPager2 切页），手动模式在 UP 未拖动时回调。
>    PlayerActivity 给 lyricsView 接 ACTION_SEEK。clean 编译 + 装机核对 2.15.0/59 通过。

> **2026-12-20 更新：音效自动模式（2.14.2 / versionCode 58）**
> 1. 为什么不用网站标签：实测 QQ 歌词接口只有 lrc/trans/yrc/roma；网易云 song/detail 与
>    search 接口 song 字段无 genre/tag；百度百科/QQ/豆瓣有类型但为非结构化文本且口径不一致
>    （晴天=流行摇滚/英式摇滚/抒情流行）。故改为**从音频本身分析**做逐曲自动处理。
> 2. `LoudnessMeter` 离线分析增算声学画像：单极点低通(LOW_A=0.05)把 PCM 拆低频/高频残差，
>    累计两者能量占比，`autoEqPreset()` 按阈值映射：低频重→低音增强/摇滚，高频亮→人声/古典，
>    均衡→-1（保持中性）。结果写进 `.meta` 第 4 字段（gain|head|tail|autoEq）。
> 3. `AudioEffects` 加 `eq_auto`（默认开）；缓存命中时按 `AudioCache.autoEqFor()` 逐曲套预设，
>    无画像的歌回到手动预设（避免残留上一首）；`ACTION_SET_EQ_AUTO` 即时切换。
> 4. 「我的」→ 音频增强 EQ 区加「自动」胶囊（选中态=isAuto），选手动预设即关自动；摘要显示
>    「音效自动」。clean 编译 + 装机核对 2.14.2/58 通过。

> **2026-12-20 更新：图形均衡器音效（2.14.1 / versionCode 57）**
> 1. `AudioEffects.java`：平台自带 Equalizer 封装（无第三方库）。服务 onCreate 用
>    `AudioManager.generateAudioSessionId()` 生成一个共享 session id，所有播放器——
>    preparePlayer 里 `new MediaPlayer` 后、以及 `PrewarmPlayer.prepare(..., sessionId)`——
>    都 `setAudioSessionId(shared)`，因此一个 Equalizer 实例对所有播放器（含缓存替代、
>    crossfade 两个、预热）全局生效，切歌/重建不丢。
> 2. 8 种预设（关闭/流行/摇滚/爵士/古典/人声/电子/低音增强），5 段 dB 增益按设备实际
>    频段数自适应；关闭时 release 效果器零占用；创建/应用失败一律降级关闭不影响播放。
> 3. 设置持久化 `audio_fx/eq_preset`；`ACTION_SET_EQ` 广播即时切换；「我的」→ 音频增强
>    弹窗加两行预设胶囊，摘要行显示当前 EQ。clean 编译 + 装机核对 2.14.1/57 通过。

> **2026-12-20 更新：交叉淡化与智能音量（2.14.0 / versionCode 56）**
> 借鉴商业播放器听感，全部为外围音量/焦点逻辑，未动竞速/降级/队列核心：
> 1. `VolumeRamp.java`：等功率音量渐变工具。EASE_IN=sin(t·π/2)、EASE_OUT=1-cos(t·π/2)
>    配对时两路功率和恒为 1（中点不掉 6dB）；LINEAR 用于焦点闪避。纯逻辑无状态。
> 2. 交叉淡化：`maybeStartCrossfade()` 在 ticker 判定——crossfadeMs>0、非暂停、非试听、
>    非缓存替代、非"播完当前曲"睡眠、确为自动连续（非单曲循环/顺序末首）、下一首预热已就绪。
>    旧播放器摘到独立 `fadeOutPlayer` 淡出并解监听（防二次切歌），新歌在 adoptWarmPlayer/
>    preparePlayer 起播点 `prepareCrossfadeIn`(压0)/`finishCrossfadeIn`(淡入)。无预热就不交叉走原硬切。
> 3. 焦点闪避：`setWillPauseWhenDucked(false)`，LOSS_TRANSIENT/CAN_DUCK → 平滑降到 35% 不暂停，
>    GAIN 升回；永久 LOSS 仍暂停。睡眠淡出改用 VolumeRamp。
> 4. 响度归一化 + 有效首尾：`LoudnessMeter.analyze()` 在缓存落盘后离线抽样解码，算 RMS 增益
>    （clamp 0.75~1.3）与有效首尾写 `.meta` sidecar（AudioCache 的 find/count/prune 已排除 .meta）。
>    缓存命中时套 `loudnessGain`；crossfade 用有效结尾提前触发消除尾部静音空档。失败一律中性回退。
> 5. 「我的」页新增"音频增强"行 + `dialog_audio_fx.xml`：淡化时长(关/1/2/3/5秒)与响度开关，
>    存 PREFS_AUDIO_FX，ticker/缓存命中处实时读，无需重启服务。clean 编译 + 装机核对 2.14.0/56 通过。

> **2026-12-20 更新：AI 每日自动推荐与对话复用修复（2.13.1 / versionCode 55）**
> 1. 自动推送：`AiAutoPusher.maybePush(MainActivity)` 在首页 onCreate 延迟 4s 检查——
>    已登录豆包 && 没在忙 && `AiRecommender.generatedToday()==false` 时后台静默跑一次推荐，
>    结果落库 `AiLibraryStore` 并广播 `ACTION_AI_RECOMMENDATION_READY` 刷新首页卡片；
>    失败不标记，下次冷启动可重试；进程内只尝试一次防 Activity 重建重复触发。
> 2. `AiRecommender` 加 `generatedToday()`（按本地日期）/`markGenerated()`；手动推荐成功也
>    `markGenerated`，避免当天自动推送重复跑。
> 3. **修复无限新建对话 bug**：`DoubaoJs.renameConversation/finishRename` 之前定义了却从未调用，
>    新建对话只靠开场白让豆包自觉把"音乐"写进标题，一旦没有，下次 `findMusicConversation`
>    找不到就又新建。现在 `DoubaoBackground.ensureMusicTitle()` 在解析成功后强制改名为
>    固定标题「音乐推荐」；注意用 ui.postDelayed 而非 schedule(run,...)，因为 finish() 会置
>    run.active=false 导致第二步被跳过。
> 4. `clean :app:assembleDebug` 成功；versionCode=55 / 2.13.1，已安装到手机并核对版本。

> **2026-12-20 更新：睡眠定时/队列编辑/倍速/逐字歌词（2.13.0 / versionCode 54）**
> 用户要"补齐缺失功能"，明确排除备份导出，其余全做：
> 1. 睡眠定时：`ACTION_SET_SLEEP`（0 取消 / -1 播完当前曲 / 正数分钟），`sleepTicker` 每秒
>    广播剩余时间；到点 `fadeOutAndPause()` 淡出 3 秒暂停；更多菜单自定义弹窗选档。
> 2. 队列编辑：`panel_queue.xml` ListView → RecyclerView + ItemTouchHelper，拖拽排序
>    （ACTION_QUEUE_MOVE）与侧滑删除（ACTION_QUEUE_REMOVE）；service 同步 queueIndex 并持久化；
>    `refreshQueueDialog` 改为就地 notifyDataSetChanged，避免拖拽时被广播打断。
> 3. 长按歌曲：`SongActions.java` 统一卡片菜单（加入歌单/下一首播放 ACTION_PLAY_NEXT/
>    查看歌手主页/分享），替换 SearchActivity 与 AiActivity 的原长按；歌单详情保留专用删除。
> 4. 播放倍速：`ACTION_SET_SPEED` + `setPlaybackParams`，SharedPreferences 持久化，
>    `applyPlaybackSpeed` 在新 MediaPlayer start 前应用；更多菜单选 0.75~2x，状态行显示。
> 5. 逐字歌词/翻译：QQ 接口返回 `yrc`/`trans`，`VKeysMusicSource.lyricsFor` 优先取 yrc，
>    用 `<<<VKEYS_TRANS>>>` 分隔翻译；新增 `YrcParser` 解析 `[0,2250]晴(0,160)…`，
>    `LrcLine` 加 chars/translation 字段；`parseLyricsWithShift` 按 YRC/LRC 分流并保留逐字时间；
>    `LyricsView.drawKaraokeLine` 已唱字按主题色高亮，活动行下方画译文小字。纯 Java 单测通过。
> 6. `clean :app:assembleDebug` 成功；versionCode=54 / 2.13.0，已安装到手机并核对版本。

> **2026-12-20 更新：写真精准匹配与多歌手分点（2.12.2 / versionCode 53）**
> 1. `ArtistPages` 新增 `split()`（按 / 、 , ， & ; \ feat. ft. 拆歌手）与严格匹配
>    `isSameArtist()`：只认规范化相等或去括号/去 G.E.M./feat. 等前缀后相等，刻意不用
>    contains（"王菲" 曾误配 "王菲儿"，这是搜图抓错陌生人的根因）。
> 2. `ArtistArtwork` 两路写真（网易云/QQ）都改成只收 `isSameArtist` 命中的图，宁缺勿错。
> 3. 播放页作者栏 `renderArtist()` 用 `SpannableString` + `ClickableSpan` 分段，斜杠两边
>    各自可点进不同歌手主页，歌手名用主题橙色区分；移除整块 OnClickListener 防止误触。
> 4. `cleanName()` 仍取第一作者作为兜底，`ArtistPages.open()` 入口不变。
> 5. `clean :app:assembleDebug` 成功；versionCode=53 / 2.12.2，已安装到手机并核对版本。

> **2026-12-20 更新：歌手写真集与高清背景（2.12.1 / versionCode 52）**
> 1. 头像与背景彻底分离：头像仍走 `ImageLoader.load`（512px 圆图缓存），背景改走新增的
>    `ImageLoader.loadLarge`（最多 1280px 解码，独立 LARGE_CACHE），不再把头像缩小当背景。
> 2. `ArtistArtwork` 重写为返回 `Bundle`（头像 res/url + 多张背景 url）：两源并发，
>    `COLLECT_MS=500ms` 窗口内把抢到的图全收进相册（去重、精确名匹配优先）；头像单独挑一张。
> 3. 布局 `activity_artist.xml` 背景改成 `ViewPager2`（`artistGallery`）+ 顶部小圆点
>    （`artistDots`），新增 `item_artist_photo.xml`；`ArtistActivity.PhotoAdapter` 左右滑切换，
>    最多 8 张，写真里剔除与头像相同的那张。
> 4. `clean :app:assembleDebug` 成功；versionCode=52 / 2.12.1，已安装到手机并核对版本。

> **2026-12-20 更新：任意歌手主页 + 并发写真抓取（2.12.0 / versionCode 51）**
> 1. `ArtistPages.open` 改为任意歌手都进 `ArtistActivity`（多人合唱取第一作者），不再把
>    没有内置写真的歌手回落到普通搜索页。
> 2. 新增 `ArtistArtwork.java`：并发抓取歌手图片（ExecutorCompletionService + 2 线程），
>    两个免 Cookie 源竞速：网易云 `/api/search/get/web?type=100`（picUrl，精确名匹配优先）
>    与 QQ 音乐 `client_search_cp`（取 singer mid 拼 `T001R800x800M000<mid>.jpg`）。
>    内置 Curated 写真仍为零延迟最快路径。
> 3. `ArtistActivity` 用 `ArtistArtwork` 的结果同时设置圆形头像与模糊背景
>    （网络图经 `ImageLoader.loadInto` 解码缓存后缩到 12px 再放大小图模糊）。
> 4. `clean :app:assembleDebug` 成功；versionCode=51 / 2.12.0，已安装到手机并核对版本。

> **2026-12-20 更新：资源嗅探明明音乐音源（2.11.1 / versionCode 50）**
> 1. 用户建议对 `music.lzmhhh.com` 做资源嗅探：栖弦脚本里的老接口
>    `POST /api/music/url?type=qq&id=...` 返回 `401 NEED_PASS`。
> 2. 嗅探网页前端（App 2.0，bundle `assets/music-BQlxhOu3.js`）挖到真实流程：
>    `GET /api/music-pass` 下发 `mm_pass` Cookie（7 天有效，另有 deviceId）；
>    之后 `POST /api/music/url`（form: `id`/`type`/`name`）带该 Cookie 即返回
>    `{"code":1,"data":"https://aqqmusic.tc.qq.com/...mp3?..."}`。401 时刷新 Cookie 重试。
> 3. 新增 `LzmMusicSource.java`：进程内缓存 mm_pass，401 自动刷新重试一次；
>    form POST 自己实现（Http.postForm 不返回 Set-Cookie）；QQ mid 换直链，host 白名单 +
>    时长严格校验。加入 `SourceRepository` 竞速池，设置 → 音源管理可单独开关。
> 4. `clean :app:assembleDebug` 成功；versionCode=50 / 2.11.1，已安装到手机并核对版本。

> **2026-12-20 更新：接入栖弦社区音源（2.11.0 / versionCode 49）**
> 1. 用户提供洛雪社区音源「栖弦 Dev1.1.2 蛊（橘子版）」（Gitee `wandaoyouyan/lx-music`
>    的 `栖弦Dev1.1.2蛊.js`，2181 行 JS）。它只提供 `musicUrl` action（歌曲 ID 换直链），
>    与 VKeys 的 `MusicSource` 契约一致。
> 2. 按项目纪律不在 App 内执行任意 JS（设置页的 JS 插件仍是"保存不执行"），改为静态复刻
>    其实际调用的 HTTP 接口：新增 `QixianSource.java`（迟言 `cyapi.top/API/qq_music.php`，
>    用脚本内置 CHIYAN_KEY + QQ mid 换真实 `stream.qqmusic.qq.com` 直链，host 白名单校验 +
>    时长严格校验）。
> 3. 2026-12-20 实测脚本里其余子源：ikun `c.wwwweb.top` 410 Gone；海棠 `musicserver.haitangw.cc`
>    需签名 ticket；西瓜糖 `api.nki.pw` 超时；明明 `music.lzmhhh.com` 401 NEED_PASS；
>    云汐 `a.aa.cab` 已关闭。故只接入仍可用的迟言子源，其余未接入。
> 4. `SourceRepository.allSources()` 在 VKeys 直连之后加入 `QixianSource`，设置 → 音源管理
>    可单独开关；失效时由竞速的其他音源接管，不影响播放路径。
> 5. `clean :app:assembleDebug` 成功；versionCode=49 / 2.11.0，已安装到手机并核对版本。

> **2026-12-19 更新：缓存分流无缝接管 / 歌名作者点击 / 歌手主页（2.10.0 / versionCode 48）**
> 1. 缓存管理弹窗改为应用内统一风格：新增 `layout/dialog_cache.xml`（bg_dialog 卡片），
>    `MineActivity.showCacheDialog` 用自定义 Dialog 替代系统 AlertDialog。
> 2. 音频缓存按音质分流 `AudioCache`：码率 > 192kbps 或体积偏大 → `AudioCompressor`
>    （MediaExtractor + MediaCodec + MediaMuxer）压成 AAC 128kbps m4a 再缓存；码率低的
>    小文件原样直接缓存。下载上限 80MB，压缩失败且超 30MB 才放弃。
> 3. 缓存只作替代起播：`beginSong` 缓存命中后仍 `startRace(gen)` 正常解析，不再 return；
>    `preparePlayer` 支持把正在播的缓存播放器挪到 `standInPlayer`（后台升级不显示加载态），
>    高音质流 onPrepared 通过校验后按当前进度 seek、释放替代、无缝接管；升级期间暂停/拖动
>    作用于活跃播放器；高音质全部失败时 `fail()` 恢复缓存继续播，不打断用户。
> 4. 去掉「竞速胜出 · 某某源」状态提示（正常播完状态行留空，试听/降级仍提示）。
> 5. 播放页单击曲名 → `SearchActivity`（EXTRA_QUERY=歌名）；单击作者 → `ArtistPages.open`：
>    内置真实写真的知名歌手进新增 `ArtistActivity`（模糊写真背景 + 圆形头像 + 热门歌曲）；
>    其余歌手回落全网搜索。首页热门歌手卡片同样走 `ArtistPages.open`。
> 6. `clean :app:assembleDebug` 成功；versionCode=48 / 2.10.0，已安装到手机并核对版本。

> **2026-12-19 更新：音频缓存 / 桌面歌词调整 / 本地音乐管理（2.9.0 / versionCode 47）**
> 1. 应用内不显示桌面歌词：新增 `Foreground`（ActivityLifecycleCallbacks 计数前台）；
>    `LyricsOverlay.hideTransient()` 只移除窗口不改开关偏好；PlaybackService 监听前后台，
>    前台隐藏、后台按 `isEnabledInPrefs()` 自动恢复；`toggleOverlay` 改按偏好判断；
>    `EXTRA_OVERLAY_ON` 也改报 `isEnabledInPrefs()`。
> 2. 桌面歌词小图标：从 iconify 下载 Material Symbols `lock` / `drag_indicator` SVG，
>    做成 `drawable/ic_overlay_lock.xml`、`ic_overlay_drag.xml`，`OverlayLyricsView` 用
>    Drawable 绘制替代原手绘 Canvas 锁/三横线。
> 3. 音频缓存 `AudioCache`：播放成功（非 lastResort、非试听 clip）后异步把流写入
>    `cacheDir/audio-cache`，单文件上限 30MB；总上限 300MB，LRU 淘汰。
>    `beginSong` 新增音频缓存直出快路径（`CACHE_SOURCE`，不走竞速/网络）；播放页下载桥在
>    缓存路径下保持关闭。
> 4. 我的 → 播放设置 新增「缓存管理」行：显示音频（首数/大小）与封面缓存占用，可分别清空。
> 5. 本地音乐（DiscoverActivity）新增「管理 / 完成」：管理模式点歌曲弹出确认后删除文件
>    （`LocalLibrary.delete`，用 MediaStore content URI 或 file 删除音频与同名封面）。
> 6. `clean :app:assembleDebug` 成功；versionCode=47 / 2.9.0，已安装到手机并核对版本。

> **2026-12-19 更新：播放页「更多」底部面板可退出（2.8.8 / versionCode 46）**
> 1. 播放页右上角「更多」弹出的底部面板原来只能用系统返回键关：窗口只包住面板自身高度，
>    点上方变暗空白处事件落到下层 Activity、根本到不了 Dialog。
> 2. 改为全屏透明 `FrameLayout` 遮罩（`showMoreMenu`）：点空白处 → `sheet.dismiss()`；
>    顶部把手支持下拉关闭（超过 56dp 关闭，否则回弹到 0）。不加 × 按钮。
> 3. `clean :app:assembleDebug` 成功；versionCode=46 / 2.8.8，已安装到手机并核对版本。

> **2026-12-19 更新：B站字幕与 QQ 歌词交叉校验（2.8.7 / versionCode 45）**
> 1. 新增 `LyricAligner.java`：先把 QQ 歌词开头的作词/作曲/编曲/制作人等署名段去掉
>    （B站字幕肯定没有这一段，不去掉会错位），再与 B站字幕做字符级编辑距离比对。
>    - 错误率 ≤ 30%：用 B站时间帧 + QQ 文本（修正 AI 字幕同音错字，保留视频真实时间轴）。
>    - 错误率 > 30%：判定字幕不可信，改用 QQ 歌词（去掉署名段）。
>    - 无 QQ 歌词可比：保留 B站字幕原样。
> 2. `BilibiliMusicSource.lyricsFor` 接入比对（带 `reconciledCache`，避免重试循环重复请求）；
>    为 `bili:` 歌曲用 `SongResolver.resolveCatalogue` 找 QQ 版本取歌词。
> 3. `fetchSubtitleLrc` 字幕轨改为优先人工中文轨（非 `ai-`），没有时才退回 `ai-zh` 自动字幕。
> 4. `clean :app:assembleDebug` 构建成功，APK 12.4MB，aapt 核对 versionCode=45/2.8.7，
>    已 `adb install -r` 安装到 ADUNUT6611004304 并核对手机端版本一致。

> **2026-12-19 更新：退出路径 / 歌单入口修复（2.8.6 / versionCode 44）**
> 1. 静态代码审查（未真机、未截图、无 adb 模拟点击）发现并修复四类交互问题：
>    - 桌面歌词无退出：控制面板加「关闭桌面歌词」按钮（`OverlayPanel` 新增 onClose 回调），
>      通知栏加「关闭歌词」动作；复用原先定义了却无任何 UI 调用的 `ACTION_HIDE_OVERLAY`。
>      锁定态 `FLAG_NOT_TOUCHABLE` 时可从通知栏关闭。面板高度 132→176dp 容纳新按钮。
>    - 「最近播放」「我的」两个独立 Activity 补左上角返回箭头（复用 `@drawable/ic_back`）。
>    - 播放页「更多」菜单加「加入歌单」（调 `PlaylistPicker.show`），空歌单提示指向该真实入口；
>      QQ 歌单导入弹窗点击后立即 dismiss。加歌仍在搜索页/AI页长按，入口现在是两处。
>    - 「自定义 JS 插件」明确标注实验性/暂未启用——遵守 MD「不执行任意代码」纪律，不改执行逻辑。
> 2. 未触碰 `PlaybackService` 播放队列/竞速/降级兜底，仅加通知栏 action 分支调用已有的 hide。
> 3. SemVer PATCH：build.gradle 2.8.5→2.8.6 / vc 44，AboutActivity.CHANGELOG 同步；
>    `clean :app:assembleDebug` 构建成功，APK 12.4MB，aapt 核对 versionCode=44/2.8.6 一致。
>    git commit `65f49f8`。构建沿用已知规避法：JDK 复制到 %TEMP%、env -i 最小环境、
>    `-Pandroid.aapt2FromMavenOverride` 指向临时 aapt2。
>    **未做真机安装验证（按 MD 默认不 adb）**；如需可请主人授权后安装冒烟测试。

> **2026-11-29 更新（最新一次会话）：音源 API 预设下拉**
> 1. 探测了主人列的 13 个社区接口（脚本留在 `tools/probe_apis.py` / `probe_apis2.py`，
>    原始结果 `tools/api_probe_result.json`）。结论：**只有 GD音乐台能稳定「搜索→直链」**，
>    随机酷我约 1/7 的抽样能给出可播放酷我直链；其余多为 DNS 不解析 / 超时 / 404。
> 2. 新增 `ApiPresets.java`：只把实测可用的写进预设表；挂掉的写进 `KNOWN_DEAD` 文案，
>    在设置页「自定义 API」对话框里展示原因。
> 3. `CustomApiSource` 重写为按 **方言**（GDStudio / Action / Meting）发请求：
>    GDStudio 加 `Referer`、按 320→128 取链，并把 **503 当"忙"重试 3 次**（实测 5 次里 2 次 503）；
>    随机酷我用多次抽样（20 抽里 3 次有直链），只喂「试试运气」，**绝不参与竞速**（无法匹配歌曲）。
> 4. `SourceRepository`：每个打开的预设是**独立音源**，各自并发竞速，慢的那个不会拖累好的。
> 5. 设置页新增 Spinner 下拉（点选即存，可多选，✓ 标记），另加「测试所选预设」「试试运气」。
>    ⚠ 本次会话结束时**命令执行沙箱损坏**（`windows-acl-run: --temp is not an existing directory`），
>    编译那一步是在损坏前完成的（BUILD SUCCESSFUL），但**未做真机安装验证**。

> **2026-11-22 更新**
> 当前版本：**3.6.4** / versionCode 20，已编译并安装到手机（ADUNUT6611004304）
> **项目已接入 Git**：`git log` 看到 `5263491`（乱码抢救）→ `eb60811`（UI 精装修）
> → `7ff9c74`（文档）→ `1120abf`（版本号顺延 3.6.4）
>
> ### 本次会话做了什么
>
> 1. **修复 GBK 乱码事故**：`PlaybackService.java` 实际损坏 **62 行**（桌面文档原写 41 行，偏少），
>    已全部恢复，残留检查为 0。恢复依据是**污染前**的 `E:\app-debug.apk`（11-21）里的 dex 字符串表。
>    ⚠ 教训：`app\build\intermediates` 里 12:20 那份 `.class`/`.dex` 是污染**之后**编译的，
>    里面同样是乱码，**不能当基准**；而且重新编译会覆盖 `project_dex_archive`，动手前先备份。
> 2. **3.6.4 界面精装修**：
>    - `LyricsOverlay.java`：全透明背景 + `usableArea()` 统一窗口原点与拖拽边界（修触控偏移）
>      + `getRawX/Y` 绝对位移跟手拖动 + 保留描边/阴影
>    - `PlaybackService.java`：`MediaStyle` 必须写成 `androidx.media.app.NotificationCompat.MediaStyle`
>      （`androidx.core` 没有这个内部类，写错就是编译失败）
>    - `AndroidManifest.xml`：注册 `MediaButtonReceiver`，耳机/蓝牙键有归属
>    - `Curated.java` / `MainActivity.java` / `HomeFeedAdapter.java`：24 位歌手 mid 全部重查
>      （原先 19/24 是编造的，404）；写真打包进 `res/drawable-nodpi`；`Tile` 新增 `coverRes`
>    - `HomeFeedAdapter.java`：`ARTIST_COLUMNS = 3`，歌手页 3 列铺满
>    - `AboutActivity.java` / `activity_about.xml`：更新日志改折叠面板（一句话 + 点击展开）
>
> ### 三条纪律（新增）
>
> - **改 `.java` 只用 `edit` / `write` 工具**，绝不用 `Set-Content` / `Out-File`
> - **每次改完就 `git commit`**
> - 重命名 `res/drawable-nodpi/artist_*.jpg` 时，必须同步 `Curated.portraitResFor()` 的映射
>
> ### 版本号
>
> 本次一度写成 3.4.1，低于已发布的 3.6.3，**违反 SemVer 单调递增**，已顺延为 **3.6.4**。

---

> 最后更新：2026-11-15（多源重构 + 2 秒时长强校验 + B站 代理）
> 项目路径：`C:\Users\user\Documents\deepseek-harness\default-workspace\VKeysMusic`
> 旧版本记录：`2.0.0` / versionCode 2
> 最新 APK：`VKeysMusic\app-debug.apk`（同时存在 `app\build\outputs\apk\debug\app-debug.apk`）
> 真机：Honor SER-AN00，Android 16 / API 36

---

## 0. 本轮（2026-11-15）变更摘要

### 0.1 音源池扩充：6 个源，全部严格时长校验

`SourceRepository.allSources()` 顺序（`context` 用于 B站 cookie）：

| # | 源 | 实现 | 状态 |
|---|---|---|---|
| 1 | GDStudio 跨平台匹配 | `GdStudioMatchSource` 网易搜索单曲匹配 | 可用（偶发 >5s 超时） |
| 2 | Meting 聚合 | `MetingSource` + `NeteaseSearch`，netease/kugou/kuwo 直链 | 可用，~0.2~0.9s |
| 3 | 短视频/MV 音源 | `ShortVideoMusicSource` 网易云 MV 接口 | 可用（曲库有限） |
| 4 | B站 音轨 | `BilibiliMusicSource` + `Wbi` + `LocalStreamProxy` | 管线可用，CDN 403（见 §0.4） |
| 5 | VKeys 直连 | `VKeysMusicSource` QQ mid 直连 | 付费歌失败 |
| 6 | 酷狗 搜索直连 | `KugouMusicSource` 免签名搜索 + 时长闸门 | 取链需签名，靠 Meting 兜 |

每个源都可被时长校验：`MusicSource.isStrictDuration()` 全部返回 `true`，
容差 `durationToleranceMs()` = 2000ms。

候选机制：`MusicSource.candidates(Song)` 返回按「时长最接近」排序的 URL 列表，
路由器在当前源内先换候选、候选耗尽再换源，不会因为一个候选时长不符就放弃整个源。

### 0.2 2 秒时长强校验（核心）

两道闸门：

1. **检索阶段**：B站 用搜索结果的 `duration`、Meting 用网易 `duration`、MV 用 `duration`
   先过滤掉误差 > 2 秒的条目（日志 `VKeysBili: skip BVxxx … delta=`）。
2. **播放阶段**：`PlaybackService` 在 `onPrepared` 里比较 `MediaPlayer.getDuration()`
   与 `currentSong.durationSec*1000`，超差立即 release 并切下一个候选/源：

```
duration-check source=… expected=… actual=… delta=… tolerance=2000ms
```

实测（吴青峰《起风了 (Live)》04:57，原版 05:13）：
`B站` 预筛丢弃 `delta=14000ms` 的 Live 上传，MV 源丢弃无同名同长 MV，
最终不播放错位版本。

### 0.3 分阶段加载预算（替代固定 5 秒硬截止）

- 单源解析：`SOURCE_TIMEOUT_MS = 5000`
- MediaPlayer 准备：`PREPARE_TIMEOUT_MS = 5000`
- 整首曲目：从 `beginSong` 起每 2 秒检查一次，最多 `max(2, 源数量)+1` 次
  （即 6 个源 ≈ 14 秒上限），一旦 `prepared` 立即取消。
  这样「源多 + 单源超时」不再必然整体失败。

### 0.4 B站：WBI 签名 + 本地代理

- `BiliCookieStore`：`x/frontend/finger/spi` 取 `buvid3`/`buvid4`，存 `SharedPreferences("bili_auth")`，
  6 小时刷新；可选 `SESSDATA`（设置页「B站 登录凭证」）。
- `Wbi`：`x/web-interface/nav` 取 img_key/sub_key，按 mixinKeyEncTab 打散 + MD5 生成 `w_rid`，
  请求 `x/player/wbi/playurl`（`fnval=16`）。
- `LocalStreamProxy`：`ServerSocket` 绑定 `127.0.0.1` 随机端口，只服务 `/stream/<id>`；
  MediaPlayer 请求本地地址，代理再带 `Referer`/`UA`/完整 `Cookie` 请求 CDN，
  并透传 `Range`/`If-Range`（206 逐字节转发）。
  CDN 返回 403 时通过 `Refresher` **最多重取一次** token，之后直接失败。
- 失败策略：403/412 立即抛异常交给路由器静默换源，不做高频重试（避免加重风控）。

**现状**：管线全部正常（日志可见 `upstream 403` → `token expired, retrying once`
→ `upstream after refresh 403`），但 CDN 对本机/本 IP 一律 403，
且同一 URL 几分钟后又会短暂恢复。这是服务端 IP/账号级风控，
本地代理与 Header 注入无法绕过。代码保留，IP 解封后可自动生效。

### 0.5 桌面歌词悬浮窗（触摸修复 + 锁定）

- 触摸判定改用 `getScaledTouchSlop()` + 本地坐标（原实现拿 raw 像素比 dp 阈值）。
- 处理 `ACTION_OUTSIDE`，避免半按压状态导致下一次点击「失灵」。
- 锁定开关：`ACTION_TOGGLE_OVERLAY_LOCK` → `FLAG_NOT_TOUCHABLE`，触摸完全穿透给下层应用；
  **每次 `show()` 都会重置为未锁定**（此前残留的锁定状态正是「点了没反应」的根因）。
- 去掉了 `FLAG_LAYOUT_NO_LIMITS`（MagicOS 上会导致回桌面时窗口被移除）。
- 卡片改为深色不透明底 + 白字，避免同色叠印。

### 0.6 未接入 / 已放弃

- **抖音 / 小红书**：`a_bogus`、`x-s` 需签名，web 搜索直接返回 `status_code 2483 请先登录`；
  第三方公共解析 API 实测全部失效（HTML 首页、404、超时、需 token）。
  按要求**不接入、不写死 URL、不留冗余代码**。
- **快手**：GraphQL 无 token 返回 `result:2`，无免鉴权搜索。
- **JOOX**：`play/middle` 从大陆网络不可达，已删除类文件。

---

## 0A. 本轮（模块一/二/三）变更：授权中心 + 首页榜单

### 0A.1 模块一：WebView 授权中心 `AuthActivity`

- 入口：首页底部「平台账号授权」按钮（`R.id.authButton`）+ 设置页 `SESSDATA` 弹窗。
- `AuthActivity`：全屏 WebView + B站 / 网易云 / QQ音乐 三个切换按钮
  （`m.bilibili.com`、`music.163.com`、`y.qq.com`）。
- `CookieManager` 在 `onPageFinished` 与 `onPause` 自动抓取，也可点「保存登录信息」手动抓。
- `CookieStore`（`SharedPreferences("platform_auth")`）：按平台保存**筛选后**的 Cookie
  - B站：`SESSDATA` `bili_jct` `DedeUserID` `buvid3` `buvid4`
  - 网易云：`MUSIC_U` `__csrf` `NMTID`
  - QQ：`uin` `qqmusic_key` `qm_keyst`
- 抓到 B站 Cookie 后 `BiliCookieStore.adoptFromCookieHeader()` 同步 `buvid3/buvid4`，
  `BilibiliMusicSource` 与网易系源（`NeteaseSearch` / `ShortVideoMusicSource`）立即带上真实 Cookie。
- **状态显示按身份判定**，不按「有没有 Cookie」：浏览器匿名访问也会写 `buvid3`，
  因此只有出现 `SESSDATA` / `MUSIC_U` / `qqmusic_key` 才显示「已登录」，
  否则提示「仅匿名指纹，请点右上角头像完成登录后再保存」。

实测：WebView 真实抓取到 B站 的 `buvid3`+`buvid4` 并落盘
（日志 `adopted webview buvid3=…`，`shared_prefs/bili_auth.xml` 已确认）。

### 0A.2 模块二：首页「🔥 热门推荐」

- `ChartService`：主源 QQ 热歌榜
  `c.y.qq.com/v8/fcg-bin/fcg_v8_toplist_cp.fcg?topid=26`（免登录，含 songmid/封面/interval），
  失败自动回退网易云热歌榜 `playlist/detail?id=3778678`。
- 横向卡片流（`item_chart_card.xml`）：封面 + 红色名次角标 + 歌名 + 歌手，前 20 首。
- 点击卡片 → `PlaybackLauncher.play(queue=整个榜单, index)`，播放队列就是榜单，
  迷你播放器的下一首直接延续排名。
- 网易回退时 mid 为 `chart_<id>`：走「按歌名+歌手匹配」的源（GDStudio/Meting/MV/B站），
  只认 QQ mid 的源会快速失败跳过。

实测：`QQ toplist -> 20 songs`；点榜单第 1 首 → GDStudio 2.3s 出声（delta=660ms）；
点下一首 → 《我不难过》1.8s 出声（delta=400ms）。

### 0A.3 模块三：整合回归结果

| 用例 | 结果 |
|---|---|
| 榜单歌曲点播 | ✅ GDStudio 1.5~2.3s 出声 |
| 切歌（迷你播放器下一首） | ✅ 队列延续，无缝切换 |
| WebView 抓 Cookie | ✅ 真实 buvid3/buvid4 落盘并同步 |
| 时长强校验 | ✅ delta 400~900ms 放行；14000ms 的 Live 上传被丢弃 |
| 崩溃 / ANR | 无 |

关于「顺手解决 B站 403」：代理已验证可用（`upstream 403` → `token expired, retrying once`
→ 刷新后仍 403）。即使带上 WebView 真实 Cookie 也无法解锁，说明限制落在 IP/账号风控层，
不是请求头缺失。只有用户自己登录（出现 `SESSDATA`）后才有机会改善。

---

## 0B. 本轮变更：时长不匹配的兜底降级播放

### 0B.1 两阶段路由

**第一阶段（不变）**：按 GDStudio → Meting → MV → B站 → VKeys → 酷狗 顺序遍历，
只接受真实音频与原曲误差 ≤ 2 秒的流，`mismatch=false`，歌词正常高亮跟随。

**第二阶段（新增）**：第一阶段每个被时长闸门拒绝的流都会经 `rememberMismatch()` 记下
（保留时长差最小的那个，最接近原曲）。出现下列任一情况时不再报错，而是播放它：

- 所有源都试完（`trySource` 越界 / `skipToNextSource` 到末尾）
- 整体加载预算耗尽（`onOverallBudgetExhausted`）
- 返回的是试听片段

兜底流如果也播不出声，才真正 `fail()`。

### 0B.2 广播协议新增

```
state_duration_mismatch  boolean  当前是否播放替代版
state_mismatch_source    String   提供替代流的源名
state_mismatch_delta     int      与原曲相差的毫秒数
```

### 0B.3 UI 降级响应

- `PlayerActivity` 顶部提示条：**「音源时长与歌词不匹配，仅供预览 · 替代源：xxx · 相差 N 秒」**
- `LyricsView.setManualScroll(true)`：
  - 停止按进度高亮、停止自动居中
  - 文本转为中性色纯文本
  - 接管触摸：手指上下拖动自由浏览，带惯性与按行吸附
- 歌词标题变为「歌词 · 可上下滑动」；源头状态显示「替代版预览 · 源名」

### 0B.4 实测

临时把容差调到 10ms 强制构造不匹配场景，验证完整链路后已恢复 2000ms：

```
duration-check REJECT ... delta=868ms > 10ms
remembered fallback candidate source=GDStudio delta=868ms
... 六个源全部失败 ...
all sources failed; trying last-resort stream from Meting 聚合 (delta 904ms)
playing DEGRADED stream source=Meting 聚合 delta=904ms
prepared ... mismatch=true
```

界面确认：曲目正常出声（00:17 / 05:25 进度在走），提示条与「歌词 · 可上下滑动」同时出现。

恢复正常容差后回归：《天龙八部之宿敌》—— Meting 返回 30 秒片段被正确拒绝，
MV 源 265581ms（delta=1581ms）正常播放且 `mismatch=false`，提示条不出现。

---

## 0C. 本轮变更：QQ 音乐授权修复 + 个人歌单同步

### 0C.1 修复：QQ 授权页无法登录

**根因**：WebView 默认移动端 UA，QQ 音乐加载出残血手机版页面，没有账号登录入口。

**修复**（`AuthActivity`）：
- QQ 标签页强制桌面 UA `Mozilla/5.0 (Windows NT 10.0; Win64; x64) … Chrome/120…`
  （B站/网易云仍用移动 UA，它们的移动登录流程正常）
- 入口直接指向二维码登录页 `https://y.qq.com/n/ryqq/login`
  （桌面首页的「登录」按钮由前端 JS 注入，WebView 内不一定绑定成功）
- Cookie 抓取改为合并 `y.qq.com` / `c.y.qq.com` / `u.y.qq.com` **三个域并按名去重**：
  `qm_keyst` 常落在子域上，只读当前 URL 会漏；不去重则会重复拼接三遍

实测抓到：`uin=811448323`、`qm_keyst`、`qqmusic_key`、`psrf_qqunionid`。

### 0C.2 歌单列表接口

新增 `QqPlaylistApi`，用 `musicu.fcg` 网关
`music.musicasset.PlaylistBaseRead / GetPlaylistByUin`（免登录可用，带 Cookie 可含私有歌单）。

**关键坑（已修）**：条目里的 `dirId` 只是本地文件夹序号（`我喜欢`=201），
**真正的歌单 ID 是 `tid`**。把 `dirId` 当 `disstid` 传给详情接口会得到 `code:-1`。

实测：`uin=811448323 -> 12 playlists`（自动排除「我喜欢」虚拟目录）。

### 0C.3 导入闭环

第二个关键点：**自建歌单是私有的，详情接口必须带登录 Cookie**，否则返回
`code:0` 但 `songlist` 为空（看起来像成功，实际 0 首）。`importQqPlaylist(disstid, cookie)`
传入 `CookieStore` 里存下的 QQ Cookie 后正常。

UI：首页「拉取我的 QQ 歌单」按钮 → 弹窗列出歌单（封面/名称/首数/已导入标记）→ 点击导入
→ 走原有 `PlaylistStore` 落盘 → 首页出现收藏卡片。

实测：导入「全免费」→ `shared_prefs/saved_playlists.xml` 写入 59 首
（`mid` 计数 59），首页卡片显示「全免费 · 59 首 · 本地收藏」。

---

## 0D. 本轮变更：路由缓存 / 源顺序 / 「我喜欢」

### 0D.1 解析结果缓存 `RouteCache`

`SharedPreferences("route_cache")`，JSON 数组，上限 **500 条**。

| 字段 | 说明 |
|---|---|
| key | `mid|title` 小写，稳定标识 |
| url | 成功播放过的直链 |
| sid / sname | 源 id 与显示名 |
| plays | 播放次数（LFU 依据，每次命中 +1） |
| lastUsed / at | 最近使用 / 写入时间（LRU 与 TTL 依据） |

- **淘汰**：超出 500 条时按 `plays` 升序、`lastUsed` 升序排序，丢最前面几条（LFU → LRU）。
- **TTL**：2 小时。过期条目在查询时直接丢弃。
- **不缓存本地代理 URL**（`127.0.0.1`）：端口与 token 是进程级的，重启即失效。
- **不缓存替代版流**，避免污染下一次播放。

接入点（`PlaybackService.beginSong`）：先查缓存，命中就跳过整个源池直接
`preparePlayer`；`onPrepared` 成功后 `put()` 回写。
缓存 URL 播失败（`onError` / 准备超时）→ `RouteCache.remove()` → 状态显示
「缓存已失效，重新全网匹配…」→ 从 `trySource(0)` 重走全网，成功后自动回写。

**实测**：
```
PLAY 1: trySource[0] GDStudio ok 4357ms → stored GDStudio（1 entries）
PLAY 2: hit GDStudio plays=2 → 直接 prepared，全程无源池遍历
坏链测试: hit → evicted failing entry → GDStudio 超时 → 酷狗 966ms 成功 → stored 酷狗
```

### 0D.2 源池顺序

`GDStudio → 酷狗 → Meting → MV → B站 → VKeys`。
实测该顺序有实际收益：GDStudio 超时的那一次，酷狗 966ms 就接上了。

### 0D.3 「我喜欢」歌单

之前因「虚拟目录」被跳过，实测带 Cookie 时 `tid`（5334973978）走同一个详情接口
完全可用（488 首 / 378KB）。

- `QqPlaylistApi` 不再过滤「我喜欢」，标记 `featured=true` 并置顶。
- 首页新增独立卡片「❤️ 我喜欢 · 488 首 · QQ 音乐收藏」，点击即导入；
  已导入时显示「重新导入」。
- 导入同样**必须带登录 Cookie**（私有歌单），与自建歌单一致。

**实测**：`start import disstid=5334973978 name=我喜欢 songs=488`
→ `saved_playlists.xml` 总数 547 首（59 + 488）。

---

## 0E. 本轮变更：报错换源 / 浅色皮肤 / 搜索增强

### 0E.1 手动纠错换源 + 黑名单

- 播放器右上角新增 ⚠ 按钮（Material `warning` 图标，Apache-2.0）。
- 点击弹出确认框：显示当前源名，可填写「听到的是谁唱的」，三个动作：
  - **拉黑并重搜**：写入黑名单 + 删除该歌缓存 + 重走源池
  - **仅重新搜索**：保留黑名单，强制重新解析
  - 取消
- `SourceBlacklist`（`SharedPreferences("source_blacklist")`）：按
  `歌名|主歌手` × `源 id` 记录，附错误歌手与时间戳。
- `beginSong` 时过滤 `activeSources`，被拉黑的源整轮跳过。
- 再次出现错误可继续拉黑，直到找到正确原唱；全部拉黑时给出明确提示。

**实测**：
```
blacklist 酷狗 搜索直连 for 天龙八部之宿敌
re-resolving 天龙八部之宿敌 with blacklist applied
skip blacklisted source 酷狗 搜索直连     ← 源池 6 → 5
prepared source=短视频/MV 音源             ← 自动换源成功
```

### 0E.2 浅色多巴胺皮肤

- 全局：米白底 `#F6F5F2`、纯白卡片、1dp 细边框 `#E6E3DC`，无渐变/毛玻璃/发光。
- 强调色：活力橙 `#FF6B35`；辅助薄荷绿 `#12B886`。
- 主题改为 `Theme.Material.Light.NoActionBar`，状态栏/导航栏文字转深色。
- 全部 drawable、图标、歌词控件、桌面歌词悬浮窗同步改造。
- 外部素材：从 Google Material Design Icons（**Apache-2.0**）下载 13 个图标，
  转为 VectorDrawable 使用；转换时去掉了原图铺满画布的 `M0 0h24v24H0z` 占位矩形
  （否则图标会渲染成纯黑方块）。

### 0E.3 搜索页增强（纯本地）

- `SearchHistory`：SharedPreferences，最多 10 条，最新在前，支持点击直搜与一键清空。
- 推荐搜索：8 个硬编码热门词，无网络、无算法、零额外依赖；
  最近一次搜索会自动插到首位。
- 未引入 FlexboxLayout 等任何新依赖，标签用 LinearLayout 手工三列换行。

**实测**：点击「周杰伦」→ 写入 `search_history.xml` → 返回后历史区显示「周杰伦」+ 清空按钮。

---

### 1.1 技术栈

- 纯 **Java 17** + Android 原生 View。
- **AndroidX ConstraintLayout 2.1.4**，仅用于布局约束，没有 Kotlin、Compose、RecyclerView、Glide/Coil。
- `minSdk 23`，`targetSdk 34`，`compileSdk 34`。
- Gradle 8.7 + Android Gradle Plugin 8.5.2。
- 便携 JDK 17 位于 `tools/jdk17/jdk-17.0.21+9`，Gradle 位于 `tools/gradle/gradle-8.7`。
- 构建缓存与依赖在 `.gradle-home/`，构建临时目录在 `.build-tmp/`。
- Debug 签名 APK，当前可侧载安装；没有做 release 签名。

### 1.2 页面与入口

| 类 | 职责 |
|---|---|
| `MainActivity` | 首页：VKeys 品牌头、搜索入口、快捷搜索、我的收藏歌单卡片、导入歌单、底部迷你播放器 |
| `SearchActivity` | 独立搜索页：搜索框、真实封面结果卡片、点击整张卡片播放；自动播放队列 = 当前搜索结果 |
| `PlaylistDetailActivity` | 本地歌单详情：封面、歌单名、歌曲数、播放全部、单曲播放、删除歌单 |
| `PlayerActivity` | 全屏播放器：方形网络封面、标题/歌手/当前源状态、进度、上一首/播放暂停/下一首、红色高亮歌词、桌面歌词开关 |
| `SettingsActivity` | 播放源顺序说明、GDStudio 主源 / VKeys 兜底展示、自定义 JS 插件输入框 |

页面跳转：

```
MainActivity
  -> SearchActivity -> PlaybackLauncher.play() -> PlaybackService + PlayerActivity
  -> PlaylistDetailActivity -> PlaybackLauncher.play() -> PlaybackService + PlayerActivity
  -> SettingsActivity
PlayerActivity 只控制已经在运行的 PlaybackService，不重复创建播放器
```

`PlaybackLauncher` 统一处理：

- 把 `ACTION_PLAY`、歌曲字段、整个播放队列 JSON、当前索引发送给 `PlaybackService`；
- 启动前台服务；
- 打开 `PlayerActivity`；
- 提供 `sendAction(Context, action)` 给各页面做播放/暂停/切歌/桌面歌词操作。

### 1.3 播放核心：`PlaybackService`

`PlaybackService` 是前台 Service，也是唯一持有 `MediaPlayer` 的地方。它负责播放、队列、通知、音频焦点、歌词、桌面歌词窗口和双源路由。

关键字段：

- `MediaPlayer player`：唯一播放器实例；
- `Song currentSong`；
- `List<Song> queue` + `queueIndex`：支持上一首/下一首；
- `List<MusicSource> activeSources`：当前可执行源池；
- `generation`：每次切歌自增，用来废弃过期的异步回调；
- `prepareToken`：每次重新准备播放器自增，用来废弃过期 `onPrepared`/超时回调；
- `loading / prepared / playing / preview / error / sourceStatus`：统一 UI 状态；
- `overallTimeout`：从 `beginSong()` 开始的 5 秒硬截止；
- `prepareTimeout`：`MediaPlayer.prepareAsync()` 的 5 秒看门狗；
- `LyricsOverlay overlay`：桌面歌词窗口；
- `SourceRepository sourceRepository`。

`beginSong(song)` 的主流程：

1. `generation++`，释放旧播放器，清空旧歌词/封面状态；
2. 重新生成源池；
3. 立即广播 loading 状态并更新通知；
4. 启动一个 **5 秒 overallTimeout**；
5. 异步请求歌词（`ApiClient.getLyrics`）；
6. 调用 `trySource(gen, 0)`。

`trySource(gen, index)`：

1. 取 `MusicSource`；
2. 广播 `正在尝试 <源名>…`；
3. 把 `source.resolve(currentSong)` 放进 `sourceExecutor`；
4. `networkExecutor` 中用 `Future.get(5, TimeUnit.SECONDS)` 等结果；
5. 成功则 `preparePlayer(url, source, gen, index)`；
6. 失败/超时则 `onSourceFailed()`，550ms 后尝试下一个源；
7. 所有源失败则 `fail("版权受限，无法播放完整版")`。

`preparePlayer()`：

- `MediaPlayer` + `AudioAttributes(MUSIC/MEDIA)` + `PARTIAL_WAKE_LOCK`；
- 通过 `setDataSource(Context, Uri, Map<String,String>)` 注入：
  - `User-Agent: Http.UA`
  - `Referer: https://y.qq.com/`
  - `Accept: */*`
- 注册 `onPrepared` / `onError` / `onCompletion`；
- `prepareAsync()` 前启动 5 秒 `prepareTimeout`；
- `onPrepared` 后：
  - 取消超时；
  - 根据元数据时长与真实媒体时长做试听检测：
    ```java
    if (actualMs <= 65000 && expectedMs > 100000) return true;
    return expectedMs > 110000 && actualMs < expectedMs * 0.72;
    ```
  - 主源（GDStudio）检测到试听会丢弃并切换；
  - VKeys 兜底允许试听（用 `preview=true` 标记）；
  - 取消 overallTimeout，开始播放，启动 400ms 进度 ticker。

**注意：目前有两个 5 秒机制叠加**：

- per-source Future 5 秒；
- MediaPlayer prepare 5 秒；
- 从点歌开始还有一个 5 秒 overall 硬截止（用户要求“5 秒内跳出加载”）。

这保证不会卡死，但极慢网络下可能在 VKeys 即将成功时被 overall 截止。后续如果更重视成功率，应该把 overall 截止从 5 秒调整为 8~10 秒，并同步修改验收口径。

### 1.4 播放状态广播协议

`PlaybackService` 向本应用发送 `BROADCAST_STATE = com.vkeys.music.STATE`，通过 `setPackage(getPackageName())` 限定包名。

页面使用 `ACTION_SYNC` 请求服务重播当前状态。

主要 Extras：

```
state_playing       boolean
state_prepared      boolean
state_loading       boolean
state_position      int ms
state_duration      int ms
state_overlay       boolean
state_error         String
state_source_status String
state_preview       boolean
state_has_next      boolean
state_has_prev      boolean
state_lyrics        String（只有带歌词时才附加）
song_id/mid/title/artist/album/cover/pay/duration_sec
```

`PlayerActivity` 与 `MainActivity` 都注册 `Context.RECEIVER_NOT_EXPORTED`；Android 13+ 使用三参数 `registerReceiver`。

### 1.5 源池：`SourceRepository` + `MusicSource`

`MusicSource` 抽象类字段：

- `id`、`name`、`description`
- `custom`、`fallback`
- `resolve(Song song)` 返回可播放 HTTP URL

当前可执行源只有两个，顺序固定：

1. `GdStudioMatchSource`
2. `VKeysMusicSource`（`fallback=true`）

`SourceRepository.playbackSources()` 生成这个列表。自定义 JS 插件只做存储：

- SharedPreferences 文件 `sources`，key `js_plugin`；
- `SettingsActivity` 有编辑弹窗；
- 不执行 JS，避免任意代码执行风险。

### 1.6 源 1：`GdStudioMatchSource`

目标：绕过 QQ 单曲版权限制，找同名同歌手的完整版。

流程：

1. 搜索：
   ```
   GET https://music-api.gdstudio.xyz/api.php
       ?types=search&source=netease&name=<标题 + 主歌手>&count=8&pages=1
   Referer: https://music.gdstudio.xyz/
   ```
2. 解析 JSON 数组，逐项比较：
   - 标题归一化后必须完全相等；
   - 歌手必须与目标歌手的任意一个匹配；
   - 专辑相同会加分；
   - 分数门槛 80，避免误播同名翻唱。
3. 取 URL：
   ```
   GET https://music-api.gdstudio.xyz/api.php?types=url&source=netease&id=<候选 id>
   ```
4. 返回 `url` 字段给 Service。

标题/歌手归一化包含：

- 小写、去空格、去标点；
- 括号统一；
- 常见繁体到简体映射（杰/倫/張/學/陳/劉/楊/黃/葉/飛/愛/夢/時/間/關/於/後/裡/說/聽/見/這/麼/雲/風/華/國/語/聲…）。

### 1.7 源 2：`VKeysMusicSource`

直接调用原有 `ApiClient.getPlayUrl(mid)`：

```
https://api.vkeys.cn/v2/music/tencent/geturl?mid=<mid>&quality=8
失败后再试 https://api.vkeys.cn/v2/music/tencent?mid=<mid>&quality=8
```

- 免费歌通常完整；
- 付费/受限歌曲可能只返回 30~60 秒试听；
- 作为最后兜底，允许试听成功，以便“至少能播”。

### 1.8 网络层：`Http` 与 `ApiClient`

`Http`：

- `HttpURLConnection` 轻量封装；
- 3.2s connect / 4.2s read；
- 不自动跟随重定向，手动读取 3xx `Location`；
- 如果响应 `Content-Type` 是 `audio/*`、`octet-stream`、`mpegurl`，不下载正文，直接把 API URL 交给 MediaPlayer 作为代理流；
- 其他响应解析纯文本/JSON。

`ApiClient` 现有能力：

- VKeys 搜索：
  - 现行接口：`https://api.vkeys.cn/v2/music/tencent?word=<关键词>&num=30`
  - 旧接口 `/v2/music/tencent/search?key=` 实测业务码 404，已弃用；
- VKeys 不可用时 QQ 网页搜索兜底：
  - `https://c.y.qq.com/soso/fcgi-bin/client_search_cp?p=1&n=30&w=<关键词>&format=json&utf8=1`
- 播放地址：VKeys `geturl`；
- 歌词：VKeys `/v2/music/tencent/lyric?mid=...`；
- QQ 歌单导入：
  - `https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&disstid=<id>&format=json`
  - 支持可选 Cookie；
  - 兼容 `cdlist[0].songlist` 和顶层 `songlist`；
  - 封面字段 `logo`，没有则取第一首歌封面。

### 1.9 歌单持久化：`PlaylistStore` / `Playlist`

SharedPreferences：

- 文件：`saved_playlists`
- key：`items`
- 格式：JSON array
- 每项：
  ```json
  {
    "id": "qq_9484003106",
    "name": "至臻典藏 | Hi-Res·四月甄选",
    "cover": "https://...",
    "savedAt": 1794707925142,
    "songs": [ {Song JSON...} ]
  }
  ```

行为：

- `save()` 用同一 `id` 去重并置顶；
- `getAll()` 按 `savedAt` 倒序；
- `delete(id)`；
- 全部写入使用 `commit()`，确保 `force-stop` 不会丢数据；
- `Song` 已有 `toJson/fromJson/encodeList/decodeList`。

### 1.10 UI 资源与自定义 View

- `ImageLoader`
  - `LruCache<String, Bitmap>`；
  - 4 线程下载；
  - 7s connect / 9s read；
  - ImageView `tag` 防止 ListView 复用错图；
  - 统一带 `User-Agent` 和 `Referer: https://y.qq.com/`。
- `CoverImageView`
  - 用 `Path + clipPath` 做真实圆角裁剪；
  - 没有封面时绘制极简音符占位图；
  - 不依赖第三方图片库。
- `LyricsView`
  - 自定义 Canvas 歌词；
  - 当前行红色 `#FA2D48`，加粗，字号 18sp；
  - 其余行灰色，远距离渐隐；
  - `ValueAnimator` 做平滑滚动；
  - 每 400ms 状态 tick 调用 `setPosition()`。
- `LyricsOverlay`
  - `TYPE_APPLICATION_OVERLAY`，悬浮桌面；
  - 纯黑不透明卡片 + 红色竖条 + 1dp 灰边框；
  - 当前行白字黑描边，下一行灰字；
  - 可拖动，位置存 `overlay` SharedPreferences；
  - 点按尝试回到播放器（真机偶发被系统桌面抢触摸，待优化）。
- `SongAdapter`
  - ListView 卡片；
  - 真实网络封面、标题、歌手/专辑、时长。
- 自定义图标（全部手写 Vector Drawable）：
  `ic_play, ic_pause, ic_next, ic_prev, ic_playlist, ic_lyrics_desktop, ic_search, ic_settings, ic_back, ic_trash, ic_plus, ic_close, ic_chevron_right`

主题：

- 背景 `#0A0A0B`
- 卡片 `#151517`
- 描边 `#2A2A2E`
- 主文字 `#F5F5F7`
- 次文字 `#A1A1A6`
- 弱文字 `#6E6E73`
- 强调红 `#FA2D48`
- 无渐变、无磨砂、无全屏半透明。

### 1.11 关键文件清单

```
app/src/main/java/com/vkeys/music/
  MainActivity.java
  SearchActivity.java
  PlaylistDetailActivity.java
  PlayerActivity.java
  SettingsActivity.java
  PlaybackService.java
  PlaybackLauncher.java
  MusicSource.java
  GdStudioMatchSource.java
  VKeysMusicSource.java
  SourceRepository.java
  TemplateMusicSource.java   （遗留通用模板源，当前未接入源池）
  Http.java
  ApiClient.java
  Song.java
  Playlist.java
  PlaylistStore.java
  ImageLoader.java
  CoverImageView.java
  LyricsView.java
  LyricsOverlay.java
  LrcParser.java
  SongAdapter.java
  LrcLine.java

app/src/main/res/layout/
  activity_main.xml
  activity_search.xml
  activity_playlist.xml
  activity_player.xml
  activity_settings.xml
  item_song_card.xml
  item_favorite_card.xml
  item_source.xml
  （旧 dialog_song_list.xml / item_song.xml 已不再被新页面引用）
```

---

## 2. 已完成的全部功能

### 2.1 2.0 UI 重做

- 纯黑极简背景，干净的深灰卡片，无渐变/磨砂；
- `ConstraintLayout` 严格对齐；
- 首页收藏卡片流、搜索页卡片流、歌单详情、全屏播放器、设置页；
- 真实网络封面（搜索结果、收藏卡片、歌单详情、播放页、迷你播放器）；
- 手绘矢量图标，无系统默认丑图标；
- 底部迷你播放器固定并对齐，圆形白底播放按钮；
- 全屏播放页方形圆角封面，标题粗体、副标题浅灰、红色当前歌词；
- 设置页展示双源结构，视觉统一。

### 2.2 播放与队列

- 搜索 → 点击卡片 → 自动获取播放地址 → 内置播放；
- 播放/暂停、拖动进度、上一首/下一首；
- 当前播放队列由搜索结果或歌单详情传入；
- 前台 Service + 通知栏播放/暂停/关闭；
- AudioFocus 处理；
- 后台/锁屏继续播放。

### 2.3 双源故障转移

- GDStudio 主源同名同歌手匹配；
- VKeys 兜底；
- 主源试听截断检测并自动切换；
- 每个源解析 5 秒 Future 熔断；
- MediaPlayer prepare 5 秒看门狗；
- 点歌开始 5 秒 overall 硬截止；
- UI 实时源状态：“正在尝试… / 源失败，切换中… / 缓冲中… / 正在播放 · 源名”；
- 双源都失败弹 Toast：“版权受限，无法播放完整版”；
- MediaPlayer 注入 UA 和 Referer，防 CDN 拦截假死。

### 2.4 歌词系统

- 自动请求 VKeys LRC；
- LRC 多时间标签/offset 解析；
- 歌词随进度滚动；
- 当前行红色加粗高亮；
- 桌面悬浮歌词，双行、描边、可拖动、跟随进度。

### 2.5 歌单持久化

- 导入 QQ 公开歌单（链接或数字 ID）；
- 支持可选 QQ Cookie 导入私有歌单；
- 首页展示“我的收藏歌单”卡片，含真实封面、名称、歌曲数；
- 点击卡片进入详情；
- 长按卡片删除；
- 详情页删除按钮；
- 冷启动 / `am force-stop` 重启后仍保留（已实测 27 首歌单）。

### 2.6 设置页

- 展示当前双源池顺序和说明；
- 主源/兜底标签；
- 自定义 JS 插件编辑框；
- JS 脚本仅本地保存，不执行；
- 版本信息、版权提示。

### 2.7 构建与文档

- `build-apk.bat` 一键构建并复制 APK 到项目根目录；
- `install-apk.bat` 一键安装并启动；
- `README.md` 使用/构建说明；
- `docs/screenshots-v2/` 真机截图；
- `PROGRESS.md`（本文件）交接文档。

---

## 3. 真机测试通过情况

设备：**Honor SER-AN00，Android 16（API 36）**。

已完成并验证：

1. **GD 主源成功**
   - 搜索《起风了》→ 点击“买辣椒也用券”版本；
   - 1.2 秒内进入播放；
   - 源状态显示“正在播放 · GDStudio 跨平台匹配”；
   - 总时长 05:25，完整播放，无试听截断。

2. **双源失败 + 5 秒硬截止**
   - 歌单第一首《First Love》两个源均不可用；
   - logcat 实测：
     - `10:08:53.160 begin song=First Love ... sources=2`
     - `10:08:54.618 resolve[GDStudio] failed in 1454ms`
     - `10:08:55.194 trySource[1] VKeys 兜底 start`
     - `10:08:58.163 overall load deadline 5s reached`
   - 从播放服务开始到结束 loading 精确 **5.003 秒**；
   - 页面红色显示“版权受限，无法播放完整版”，并弹出 Toast；
   - 无 ANR、无闪退。

3. **歌单持久化**
   - 导入公开歌单 `9484003106`，27 首；
   - 首页出现带真实封面的卡片；
   - `adb shell am force-stop com.vkeys.music`；
   - 冷启动后卡片仍在，名称/封面/27 首数据完整。

4. **UI / 封面 / 歌词**
   - 搜索页 30 条结果均加载真实封面；
   - 歌单详情封面、列表封面正常；
   - 播放页歌词红色当前行高亮并随进度滚动；
   - 桌面歌词正常悬浮、双行、描边、可拖动。

5. **截图**
   - 首页：`docs/screenshots-v2/home.png`
   - 搜索：`docs/screenshots-v2/search-results.png`
   - 播放页：`docs/screenshots-v2/player-lyrics.png`
   - 桌面歌词：`docs/screenshots-v2/desktop-lyrics.png`
   - 歌单详情：`docs/screenshots-v2/playlist-detail.png`
   - 设置：`docs/screenshots-v2/settings.png`
   - 切源中：`docs/screenshots-v2/source-failover.png`
   - 5 秒超时失败：`docs/screenshots-v2/timeout-and-fallback.png`

---

## 4. 现存核心问题与 TODO

### 4.1 音源待接入：B 站、酷狗

当前只有 GDStudio（网易匹配）和 VKeys 兜底。下一阶段需要新增：

- `BilibiliMusicSource extends MusicSource`
- `KugouMusicSource extends MusicSource`

接入建议：

1. 新建类，实现 `resolve(Song)`；
2. 在 `SourceRepository.playbackSources()` 中按产品优先级插入；
3. 需要给 `MusicSource` 增加“是否需要更严格的时长校验”能力，避免把 B 站视频当完整音频；
4. 验证 URL 可以被 MediaPlayer 直接流式播放；如果 B 站返回 DASH 分离音轨，需要确保取到纯音频 m4a URL；
5. 涉及 Referer 的源需要在解析和 MediaPlayer 播放阶段分别注入正确 Header（当前 MediaPlayer 统一注入 `https://y.qq.com/`，后续可能要按源设置）。

### 4.2 B 站音频 2 秒误差强制过滤（重要）

需求：**B 站音频时长与原曲时长误差 > 2 秒则自动丢弃**，用于解决歌词错位（B 站视频版可能带前奏/剪辑/延长）。

现状：

- `PlaybackService` 中已有粗粒度试听检测 `looksLikePreview()`；
- 对 GDStudio、VKeys 用 65 秒 / 元数据 72% 作为试听判断；
- **没有源级别的精确时长校验**。

建议实现：

1. 在 `MusicSource` 增加：
   ```java
   public boolean isStrictDuration() { return false; }
   ```
   `BilibiliMusicSource` 重写为 `true`。

2. 在 `PlaybackService.onPrepared()` 中，当前已有：
   ```java
   int actual = mediaPlayer.getDuration();
   int expected = currentSong.durationSec * 1000;
   ```
   增加：
   ```java
   if (source.isStrictDuration()
       && currentSong.durationSec > 0
       && Math.abs(actual - expected) > 2000) {
       // 丢弃该源，切换下一个
       sourceStatus = "源「" + source.name + "」时长误差超过 2 秒，切换中…";
       releasePlayer();
       trySource(gen, nextIndex);
       return;
   }
   ```

3. 同时应在日志中记录：
   - `source name`
   - `expected duration`
   - `actual duration`
   - `delta`
   便于新窗口调试歌词错位。

4. 注意：QQ/网易元数据时长本身可能有 1 秒误差，所以 2 秒阈值要保留一定余量；测试曲目至少覆盖：
   - 普通完整版
   - 视频剪辑版
   - Live 版
   - 带 3~10 秒前奏的 B 站版本

### 4.3 其他待办 / 已知问题

- **5 秒 overall 硬截止的取舍**：极慢网络下可能会在兜底源即将成功时强制失败；如果后续更重视成功率，应改为 8~10 秒，并把“5 秒”只保留给单源熔断/按钮反馈。
- **桌面歌词点击偶尔穿透**：在 Honor 桌面测试中，点按悬浮歌词偶尔被桌面抢走触摸；拖动基本正常。可考虑加 `FLAG_WATCH_OUTSIDE_TOUCH`、做更大的可点击区域，或提供锁定/解锁按钮。
- **设置页删除确认框样式**：当前使用系统 AlertDialog（灰色底），与纯黑 UI 不完全统一；可改为自定义 Dialog。
- **新歌单卡片横向列表**：目前用 `HorizontalScrollView + LinearLayout`，歌单很多时 performance 一般；如数量大，可迁移 RecyclerView。
- **自定义源管理**：当前只有 JS 插件输入框（仅保存不执行）；如果要恢复“用户可配置 HTTP 源”，可复用尚未接入源池的 `TemplateMusicSource`。
- **QQ 私有歌单**：依赖用户手动粘贴 Cookie，没有做二维码登录/持久登录。
- **Release 签名**：目前只有 debug APK；上架或长期分发需要自己的 keystore + `assembleRelease`。
- **API 稳定性**：GDStudio 为公共接口，可能限流/变更；VKeys 付费歌曲仍可能是试听。这些不是本地代码能彻底消除的版权限制。
- **旧资源**：`TemplateMusicSource`、旧的 `dialog_song_list.xml`、`item_song.xml` 等仍留在项目中但未被新 UI 使用，可后续清理。
- **测试截图目录**：`docs/screenshots-v2/`；旧版截图仍在 `docs/screenshots/`，避免混淆可删除。

---

## 5. 编译与安装说明

### 5.1 一键构建

```powershell
cd C:\Users\user\Documents\deepseek-harness\default-workspace\VKeysMusic
.\build-apk.bat
```

脚本内部：

- `JAVA_HOME = tools\jdk17\jdk-17.0.21+9`
- `GRADLE_HOME = tools\gradle\gradle-8.7`
- `GRADLE_USER_HOME = .gradle-home`
- `TEMP/TMP = .build-tmp`
- `GRADLE_OPTS = -Dorg.gradle.native=false`
- 执行 `:app:assembleDebug`
- 成功后复制 APK 到项目根目录 `app-debug.apk`

产物：

```text
C:\Users\user\Documents\deepseek-harness\default-workspace\VKeysMusic\app-debug.apk
C:\Users\user\Documents\deepseek-harness\default-workspace\VKeysMusic\app\build\outputs\apk\debug\app-debug.apk
```

### 5.2 安装

```powershell
.\install-apk.bat
```

或者：

```powershell
adb install -r app-debug.apk
adb shell am start -n com.vkeys.music/.MainActivity
```

### 5.3 常用真机验证命令

```powershell
# 清空日志
adb logcat -c

# 强制停止后冷启动
adb shell am force-stop com.vkeys.music
adb shell am start -W -n com.vkeys.music/.MainActivity

# 看播放器双源/超时日志
adb logcat -v time | findstr VKeysPlayer

# 抓崩溃
adb logcat -b crash -d

# 查看持久化 JSON（debug 包）
adb shell run-as com.vkeys.music cat shared_prefs/saved_playlists.xml

# 授予悬浮窗（测试用；正式使用建议引导用户到系统设置授权）
adb shell appops set com.vkeys.music SYSTEM_ALERT_WINDOW allow
```

### 5.4 构建环境注意

- 如果 Gradle 启动报 native library 失败，`build-apk.bat` 已经通过 `GRADLE_OPTS=-Dorg.gradle.native=false` 规避。
- 项目路径、临时目录不能带特殊权限问题；当前已验证。
- `local.properties` 指向：
  ```properties
  sdk.dir=C:/Users/user/AppData/Local/Android/Sdk
  ```
- Android SDK 已安装 platforms 34/35、build-tools 34/35。
- 编译时会出现 `.android\analytics.settings` 拒绝访问的警告，不影响构建。
- Gradle 任务可能在 PowerShell 中因 stderr 中文警告返回 `[exit code: 1]`，但 `build-apk.bat` 通过 `errorlevel` 判断，实际构建成功与否以脚本最后输出为准。

---

## 6. 下一个窗口的推荐接手步骤

1. 阅读本文件 + `README.md`。
2. 打开 `SourceRepository.java`、`MusicSource.java`、`PlaybackService.java`，先理解双源状态机。
3. 实现 `BilibiliMusicSource` 和 `KugouMusicSource`。
4. 在 `MusicSource` 增加严格时长标记，在 `PlaybackService.onPrepared()` 实现 2 秒误差过滤。
5. 用 `adb logcat -v time | findstr VKeysPlayer` 观察切源、时长、错误。
6. 每次改动后跑：
   ```powershell
   .\build-apk.bat
   .\install-apk.bat
   ```
7. 回归测试至少覆盖：
   - GD 正常匹配完整版；
   - 主源失败 → VKeys 兜底；
   - 两源失败 → 5 秒内结束 loading + Toast；
   - B 站时长误差 >2 秒 → 丢弃并切源；
   - force-stop 后歌单仍在；
   - 桌面歌词显示/拖动；
   - 无崩溃、无 ANR。

---

## 7. 交付状态

- 最新源码已保存到项目目录。
- 最新 Debug APK 已生成并保存在项目根目录 `app-debug.apk`。
- 当前已安装到真机（Honor SER-AN00 / Android 16）。
- 本轮不再继续写代码或编译，后续从本文件继续。
