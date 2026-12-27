package com.vkeys.music;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * "About" screen: name, logo, semantic version and the changelog.
 *
 * <p>The version string is read from {@link BuildConfig} so it always matches the manifest, and
 * the changelog is kept here as the single source of truth for what each MAJOR.MINOR.PATCH
 * contained.</p>
 *
 * <p>The changelog renders as collapsible panels: one line per release (a one-sentence summary),
 * expanding into the bullet list when tapped. Newest is expanded by default; every other release
 * stays collapsed, so the page no longer opens as several screens of wall-of-text that pushed the
 * license block out of reach.</p>
 */
public class AboutActivity extends Activity {

    /** One release: its title, the one-line summary shown while collapsed, and its bullets. */
    private static final class Release {
        final String heading;
        final String summary;
        final String[] bullets;

        Release(String heading, String summary, String... bullets) {
            this.heading = heading;
            this.summary = summary;
            this.bullets = bullets;
        }
    }

    /**
     * Changelog, newest first.
     *
     * <p>This list was rebuilt for 1.0.0. The app was never published, and the previous numbering
     * had drifted: frequent bug-fix releases each took a new MINOR or PATCH, so the version
     * reached 3.6.5 while the product was still a single pre-release. Under SemVer that is wrong
     * in two ways: PATCH is for backward-compatible fixes only (not for new behaviour, which is
     * what most of those releases added), and a version that never shipped cannot have accumulated
     * three major revisions.</p>
     *
     * <p>The history below is now keyed to <b>milestones</b>, not commits. Each MINOR is one
     * capability the user can notice (player, discovery, sources, AI, lyrics, polish); each PATCH
     * is a correctness fix inside the current capability. Everything that was only ever a
     * regression of an unreleased milestone is folded into the milestone that introduced the
     * feature, because a user never saw the broken intermediate state.</p>
     */
    private static final List<Release> RELEASES = new ArrayList<>();

    static {
        RELEASES.add(new Release("3.5.0  (MINOR · 新识曲引擎、离线囤词与打断续播)",
                "听歌识曲换腾讯哼唱 + 酷狗指纹双引擎（AudD 兜底）并新增「最近认出」存档；歌词自动离线囤词，无网也能看已听过的歌；来电/语音打断后自动续播原位；进度条新增副歌/高潮节点与高潮铃声工坊；官网内置「我的」页；平板/小屏自适应；热门歌手 66 位、曲风 30 类独立封面；修复进度条圆点卡放大与桌面歌词拖动"));
        RELEASES.add(new Release("3.4.4  (PATCH · 队列面板、歌词与新年彩蛋)",
                "修复队列面板透底重叠；歌词超长行自动换行居中；外文歌词实时中文小字翻译；底部四 Tab 平级滑动切换、胶囊滑块连续过渡；首页顶栏加入 2027 元旦烟花动画彩蛋；公告改双 Tab 并支持分享二维码"));
        RELEASES.add(new Release("3.4.3  (PATCH · 官方群入口)",
                "「我的」页新增加入官方群聊入口，可一键进群反馈 BUG、获取更新公告"));
        RELEASES.add(new Release("3.4.2  (PATCH · 开屏图池更新)",
                "开屏随机池换成精选的 31 张少女/动漫/风景图，诗句保持 114 句古诗词"));
        RELEASES.add(new Release("3.4.1  (PATCH · 开屏图池与诗句扩充)",
                "开屏随机池扩到 47 张图（韩系/ins 少女、二次元萌系 + 少量风景），诗句扩到 114 句古诗词"));
        RELEASES.add(new Release("3.4.0  (MINOR · 开屏动画与榜单插画)",
                "冷启动新增约 1 秒随机开屏图与随机诗句；热歌榜/新歌榜/飙升榜换成乐器主题插画"));
        RELEASES.add(new Release("3.3.7  (PATCH · 更新流程验证)",
                "下载进度可视化全流程验证版本"));
        RELEASES.add(new Release("3.3.6  (PATCH · 下载进度可视化)",
                "后台下载后随时可查看进度：通知栏进度条、关于页按钮入口、再次点击立即更新直接打开进度弹窗"));
        RELEASES.add(new Release("3.3.5  (PATCH · 更新体验收尾)",
                "更新检查与下载线路再加固，验证应用内更新全流程"));
        RELEASES.add(new Release("3.3.4  (PATCH · 更新下载体验)",
                "更新下载多线路并发竞速，不再卡在「正在连接服务器」；支持后台下载，完成后通知栏点击安装"));
        RELEASES.add(new Release("3.3.3  (PATCH · 更新下载线路)",
                "更新包下载优先走按版本号固定的镜像地址，国内可直连且不会拿到旧包"));
        RELEASES.add(new Release("3.3.2  (PATCH · 更新可靠性)",
                "检查更新新增不可变版本镜像来源，并校验下载到的安装包版本，避免镜像缓存旧包"));
        RELEASES.add(new Release("3.3.1  (PATCH · 更新线路优化)",
                "检查更新优先走国内可直连的镜像线路，workers.dev 只作最后兜底，更新更稳更快"));
        RELEASES.add(new Release("3.3.0  (MINOR · B站收藏夹导入与更新多源)",
                "新建歌单可一键导入哔哩哔哩收藏夹；检查更新支持多线路并发与镜像下载，国内不再超时",
                "新建歌单弹窗新增「从哔哩哔哩导入收藏夹 ›」：已登录 B 站时列出自建/收藏的收藏夹，点一下整份导入到本机",
                "检查更新同时尝试 Cloudflare Worker、jsDelivr、GitHub Raw 等多个清单来源，谁先返回用谁，不再因 workers.dev 超时而失败",
                "更新包下载支持多个镜像地址，主地址失败自动换线路"));
        RELEASES.add(new Release("3.2.1  (PATCH · 主题色、图标与搜索体验)",
                "主题色全应用生效；全新冷调渐变图标；弹窗统一为应用内卡片；搜索更快更干净；修复检查更新",
                "主题色现在会同步到按钮、选中态、图标、渐变背景与播放控件，不再只有个别页面变色",
                "全新 App 图标：极光蓝→星河紫→薄荷青渐变 + 白色音符，关于页 Logo 与桌面图标保持一致",
                "更新日志精简为每个版本一句话，不再堆砌技术细节",
                "新建歌单、加入歌单、QQ 歌单导入等弹窗统一为应用内卡片风格",
                "搜索去掉「曲库 N 首 · B站 N 首 · 点击卡片播放」这类无用提示，结果直接上屏",
                "搜索改为曲库与 B站 并发请求，先返回的先显示，不再串行等待",
                "修复检查更新：手动检查不再卡在「正在检查更新…」，清单请求禁用缓存"));
        RELEASES.add(new Release("3.2.0  (MINOR · 歌词多源竞速与界面修复)",
                "歌词不再干等：可信源并发竞速，先到先显示，QQ 源回来再比对替换；顺手修了几处界面问题",
                "歌词多源竞速：播歌即并发请求酷我/网易云/QQ 歌词，先到的有效歌词立即展示；QQ 源随后到达再比对，文本一致保留当前，差异明显才替换",
                "AI 专属推荐封面改为冷调圆角渐变（蓝→紫→青），不再出现方边暖色图标卡在圆角卡片里",
                "进入 AI 页时若还没加载推荐，自动在后台静默加载一次；曲库补全同样静默进行",
                "首页「最近播放」区块点歌时，播放队列自动同步为整份最近播放列表",
                "「此歌曲为没有填词的纯音乐」占位歌词不再显示在桌面歌词上",
                "「我的」页左上角返回按钮不再被父布局裁掉左半边"));
        RELEASES.add(new Release("3.1.3  (PATCH · 预补全 + 整单播放 + 修复点歌闪退)",
                "进首页就提前把 AI 推荐曲库对应好；AI 页与首页共享同一份补全结果；点歌崩溃修复",
                "启动首页即后台预补全 AI 推荐列表（不再等打开 AI 标签或点歌时才补），滑到「AI 推荐」页时歌曲/封面已对应好",
                "AI 页面补全完成后广播刷新首页列表，两边读写同一份 AiLibraryStore，不再各补各的",
                "修复点歌闪退：补全回调里用 Application Context 启动播放页在 Android 10+ 会抛异常，现改为携带 NEW_TASK 或沿用原 Activity",
                "修复 AI 推荐只能播一首：点「AI 推荐」列表里的歌时，播放队列改为整份 AI 推荐列表，并正确按 mid/歌名定位当前歌曲"));
        RELEASES.add(new Release("3.1.2  (PATCH · 曲库补全改用 VKeys 接口，修复全部对不上)",
                "QQ 旧版网页搜索已返回 HTTP 500，补全逻辑被兜底到 B 站随机视频；改用与搜索页同源的 VKeys 曲库接口",
                "原因定位：c.y.qq.com/soso/fcgi-bin/client_search_cp 整体返回 HTTP 500，曲库补全全部失败后落到 B 站热度兜底，选中的是无关视频",
                "SongResolver 主通道改为 api.vkeys.cn/v2/music/tencent（与 App 搜索页同一接口），按歌名 + 歌手取候选后要求歌手对得上才采用",
                "歌名 + 歌手没命中时再按纯歌名搜一次；旧 QQ 接口只保留作兜底，不再把 B 站随机视频当成 AI 推荐的歌",
                "首页「AI 推荐」后台补全现在能真正拿到 mid、专辑封面和时长，列表自动刷新为真实曲库信息"));
        RELEASES.add(new Release("3.1.1  (PATCH · 首页去重 AI 入口与曲库自动补全修复)",
                "去掉首页顶部重复的 AI 专属推荐卡片；AI 推荐列表自动补全歌曲信息、修正对不上歌的问题",
                "「推荐」标签页不再在顶部塞「AI 专属推荐」大卡片，AI 入口只保留底部最右侧的「AI 推荐」标签",
                "首页「AI 推荐」标签打开后自动在后台补全每首歌的曲库信息（歌名→真实歌曲、封面、时长），补完自动刷新列表",
                "每日自动推荐生成后也立刻后台补全，不用先点进 AI 页面；之前只有 AI 页会补全，首页一直是一堆没封面的纯歌名",
                "修正曲库匹配：同名候选必须歌手也对得上才采用（翻唱/同名不同人直接跳过），歌手写法不同时再用纯歌名兜底搜索",
                "歌手名做归一化比对（支持 G.E.M.邓紫棋↔邓紫棋、A/B 合唱等写法），宁可暂未补全也不挂错歌"));
        RELEASES.add(new Release("3.1.0  (MINOR · 应用内自动更新与 AI 推荐优化)",
                "应用内检查更新并直接下载安装；AI 推荐更懂口味、解析更稳",
                "新增应用内自动更新：读取 Cloudflare 托管的 latest.json 比对 versionCode，发现新版本弹出确认后下载 APK 并拉起系统安装",
                "首页每次冷启动都会静默检查一次，发现新版本就弹确认；「关于」页新增「检查更新」按钮可随时手动检查",
                "下载过程显示进度并可取消；Android 8+ 未授权「安装未知应用」时先引导授权，返回后自动继续安装",
                "AI 推荐提示词重写：常听歌手 + 红心歌曲 + 风格偏好一起给，要求 70% 相似 / 30% 拓展、同一歌手最多 3 首、跳过已听歌曲与翻唱版本",
                "AI 解析兼容中文键名（歌名/歌手/推荐理由）与更多字段别名，清理歌名里的书名号、后缀和多余空格，去重更严格",
                "移除未使用的旧系统提示词，提示词规则只保留一份，避免两处要求互相冲突"));
        RELEASES.add(new Release("3.0.0  (MAJOR · 液态玻璃 UI 重置)",
                "VKeys Flow：冷调液态玻璃，在完整保留原有功能的前提下整体换新",
                "全新冷调动态色板：夜间 Night Glass / 日间 Day Glass 双色板，默认夜间；强调色由暖橙改为极光蓝 → 星河紫 → 薄荷青，暖色保留为可选预设",
                "流动极光背景 AuroraView：首页铺底、播放页叠在模糊封面上随封面主色流动，30fps 节流省电",
                "玻璃设计系统：克制的 1px 高光描边 + 上亮下透填充，统一卡片 / 胶囊 / 弹窗 / 输入框 / 按钮；首页底部导航改为悬浮玻璃坞",
                "迷你播放器：悬浮玻璃胶囊 + 极光渐变播放圆钮，尺寸 72dp 更舒展",
                "播放页：顶栏与控制区圆形玻璃键，主播放键升级为按封面主色绘制的流光光球，黑胶唱片加主色光环与玻璃边，流光进度条 FluidSeekBar",
                "歌词升级：当前行放大到 24sp 并用主题色→邻近色的流光渐变绘制，逐字高亮同色系渐变；点词跳转、滚动、字体、桌面歌词等逻辑原样保留",
                "搜索 / 本地音乐 / 最近播放 / 我的 / 歌单 / 歌手 / 外观 / 设置 / 关于等页面统一接入静态极光底与玻璃组件，返回键统一为圆形玻璃钮",
                "修正深色 / 浅色主题映射（浅色如今真正生效）并默认深色；外观页硬编码色改为语义色"));
        RELEASES.add(new Release("2.15.2  (PATCH · 修复点歌词跳到第一句)",
                "修复点歌词行总是跳回第一句的问题",
                "点歌词发的 seek 参数名写错了，服务读不到时间就按 0 处理，现已改正"));
        RELEASES.add(new Release("2.15.1  (PATCH · 修复点歌词跳转)",
                "修复默认跟随模式下点歌词行没有反应的问题",
                "原因是歌词视图未消费按下事件，收不到抬起事件，单击检测从未触发",
                "现在单击歌词行可跳到对应时间，左右滑仍可切回播放页"));
        RELEASES.add(new Release("2.15.0  (MINOR · 界面统一与播放手势)",
                "界面更统一，播放交互更顺手",
                "约 12 处系统原生确认弹窗换成应用内统一卡片（删除/恢复默认/登录/清空等）",
                "耳机或蓝牙断开时自动暂停，避免音乐突然外放",
                "播放页封面双击播放/暂停、左右滑动切换上一首/下一首",
                "歌词页点任意一行即可跳到该行对应的时间"));
        RELEASES.add(new Release("2.14.2  (PATCH · 音效自动模式)",
                "不同歌自动用不同音效，不用手动逐个调",
                "新增「自动」：按每首歌的声学画像逐曲选 EQ（重低音/清亮人声/古典/摇滚）",
                "画像来自离线音频分析（低频/高频能量占比），不依赖任何网站的曲风标签",
                "手动预设仍可用，选了手动即关闭自动；关闭/自动/手动状态会记住",
                "说明：公开音乐接口不提供结构化曲风，网页标签口径不一，故改用音频本身判断"));
        RELEASES.add(new Release("2.14.1  (PATCH · 图形均衡器音效)",
                "补齐商业播放器标配的音效：平台自带图形均衡器，8 种预设即时切换",
                "所有播放器（含预热、缓存替代、交叉淡化）共享一个 audio session，一个 EQ 全局生效",
                "预设：关闭/流行/摇滚/爵士/古典/人声/电子/低音增强，按设备实际频段数自适应",
                "在「我的」→ 音频增强里切换，即时生效并记忆；关闭时释放效果器零占用"));
        RELEASES.add(new Release("2.14.0  (MINOR · 交叉淡化与智能音量)",
                "借鉴商业播放器的听觉体验：切歌交叉淡化、导航闪避、响度归一化",
                "等功率(cos²/sin²)交叉淡化：仅自动切歌且下一首已预热时触发，旧歌淡出新歌淡入，中点不掉音",
                "音频焦点闪避：导航语音/通知/来电只平滑降到 35%，焦点回来自动升回，不再硬停",
                "缓存音频离线分析响度增益并统一音量；有效首尾检测消除歌尾长静音的过渡空档",
                "「我的」页新增音频增强设置：交叉淡化时长(关/1/2/3/5秒)与响度归一化开关"));
        RELEASES.add(new Release("2.13.1  (PATCH · AI 每日自动推荐与对话复用修复)",
                "当天没推荐过就自动在后台生成一次；修复豆包每次都新建对话的问题",
                "App 打开后若已登录且当天尚无 AI 推荐，静默后台自动生成，完成后刷新首页 AI 卡片",
                "手动生成也记当天时间戳，避免自动推送重复跑；失败不标记，下次冷启动可重试",
                "修复：新建的豆包对话解析成功后强制改名为「音乐推荐」，下次可复用不再无限新建",
                "重命名改用不受 run.active 影响的延迟调用，避免 finish 后被跳过"));
        RELEASES.add(new Release("2.13.0  (MINOR · 睡眠定时/队列编辑/倍速/逐字歌词)",
                "补齐播放器常用能力：定时关闭、队列拖拽、长按菜单、倍速播放、逐字歌词与翻译",
                "播放页「更多」新增睡眠定时：15/30/45/60 分钟倒计时或播完当前曲，到点淡出暂停",
                "播放队列改为 RecyclerView：拖拽排序、侧滑删除，与播放索引同步且不打断竞速",
                "长按歌曲统一菜单：加入歌单 / 下一首播放 / 查看歌手主页 / 分享（应用内卡片风格）",
                "播放页「更多」新增倍速：0.75x / 1x / 1.25x / 1.5x / 2x，切换歌曲自动沿用",
                "歌词升级：QQ 逐字歌词(YRC)按字高亮，外文歌显示译文小字（无逐字时回退整行）",
                "按你的要求没有做歌单备份导出"));
        RELEASES.add(new Release("2.12.2  (PATCH · 写真精准匹配与多歌手分点)",
                "写真只收真正匹配的人，播放页作者栏斜杠两边可以分别点进各自主页",
                "歌手匹配改成严格相等（去括号、去 G.E.M./feat. 等前缀后相等），不再用 contains 抓错人",
                "网易云/QQ 音乐写真只保留严格命中的图，宁可少一张也不放陌生人的照片",
                "播放页作者栏按 / 、 , & feat. 等拆成独立可点击片段，点谁进谁的歌手主页",
                "可点击的歌手名用主题橙色区分普通分隔符"));
        RELEASES.add(new Release("2.12.1  (PATCH · 歌手写真集与高清背景)",
                "头像与背景彻底分离，背景改成可左右滑动的写真集，原图铺满不再糊",
                "头像走 512px 圆形缓存，背景走新的 1280px 高清加载路径（ImageLoader.loadLarge）",
                "ArtistArtwork 在 0.5 秒窗口内并发收集网易云/QQ 音乐的多张写真，去重后做相册",
                "背景用 ViewPager2 左右滑动 + 顶部小圆点指示当前第几张，最多 8 张",
                "写真里剔除与头像相同的那张，头像和背景不再重复"));
        RELEASES.add(new Release("2.12.0  (MINOR · 任意歌手主页与并发写真)",
                "点任意歌手都进主页；背景/头像并发从网易云、QQ 音乐抓取，不再只靠内置写真库",
                "播放页曲名/作者、首页热门歌手卡片点歌手一律进歌手主页（多人合唱取第一作者）",
                "新增 ArtistArtwork：网易云歌手搜索（type=100）与 QQ 音乐歌手写真并发竞速，免 Cookie",
                "内置 24 位知名歌手写真仍是零延迟最快路径，网络抓取作为兜底并缓存",
                "拿到的图同时用于圆形头像和模糊背景，歌手名做精确匹配优先"));
        RELEASES.add(new Release("2.11.1  (PATCH · 明明音乐资源嗅探音源)",
                "新增「明明音乐」音源：嗅探网页前端鉴权流程，替代栖弦脚本里已失效的老接口",
                "栖弦脚本的 music.lzmhhh.com 老接口返回 NEED_PASS；嗅探其网页前端发现真实流程",
                "先 GET /api/music-pass 取 mm_pass Cookie（7 天有效），再 POST /api/music/url 换直链",
                "Cookie 进程内缓存，遇 401 自动刷新重试一次，与网页端行为一致",
                "QQ mid 换真实 QQ 音乐直链，时长严格校验，可在设置 → 音源管理单独开关"));
        RELEASES.add(new Release("2.11.0  (MINOR · 接入栖弦社区音源)",
                "新增「栖弦·迟言」音源：洛雪社区音源的 Java 适配，加入多源竞速池",
                "栖弦 Dev1.1.2 蛊（橘子版）是洛雪/MusicFree 的 JS 自定义源，只提供 musicUrl（歌曲 ID 换直链）",
                "静态复刻其仍可用的迟言子源（cyapi.top），用 QQ mid 换真实 QQ 音乐直链，时长严格校验",
                "按项目纪律不在 App 内执行任意 JS；脚本里其余子源实测已失效，未接入",
                "音源在设置 → 音源管理可单独开关，失效时由其他竞速音源接管，不影响播放"));
        RELEASES.add(new Release("2.10.0  (MINOR · 缓存分流无缝接管 / 歌手主页)",
                "缓存管理换成统一风格弹窗；缓存按音质压缩，播放时缓存替代起播、高音质无缝接管；歌名与作者可点击搜索",
                "缓存管理弹窗改为应用内统一卡片风格（20dp 圆角、#1E1E1E 卡片、橙色数值），不再用系统 AlertDialog",
                "高音质音频（码率高于 192kbps）先压缩为 AAC 128kbps 再缓存；低音质小文件直接原样缓存",
                "缓存只作替代起播：播放时照常请求音源，高音质流加载完成后从同一进度无缝接管，缓存不会被当成竞速结果",
                "高音质全部不可用时缓存继续播放，不打断听歌",
                "去掉播放页「竞速胜出 · 某某源」的状态提示",
                "播放页单击曲名 → 全网搜索歌名；单击作者 → 知名歌手进入歌手主页，其余全网搜索作者",
                "新增歌手主页：模糊写真背景 + 圆形头像 + 热门歌曲列表（仿 QQ 音乐歌手页），首页热门歌手卡片同样进入",
                "歌手主页仅对内置真实写真的知名歌手开放，其他作者自动回落到全网搜索"));
        RELEASES.add(new Release("2.9.0  (MINOR · 音频缓存与桌面歌词调整)",
                "应用内不弹桌面歌词、下载图标替换手绘、音频本地缓存与缓存管理、本地音乐可删除",
                "桌面歌词在应用内自动隐藏，切到后台（离开 App）再自动显示，开关偏好保持不变",
                "桌面歌词上的锁与拖动手柄换成从图标站下载的 Material Symbols 图标",
                "新增音频缓存：播过的歌自动落盘，下次同一首歌本地直出；总上限 300MB，LRU 淘汰",
                "我的 → 播放设置 新增「缓存管理」：查看音频/封面缓存占用，可分别清空",
                "本地音乐页新增「管理」：点「管理」后点歌曲可删除本地文件（含配套封面）"));
        RELEASES.add(new Release("2.8.8  (PATCH · 播放页「更多」面板可退出)",
                "「更多」弹出面板现在点空白处或下滑把手都能关闭",
                "全屏透明遮罩接管空白区域，点变暗的空白处即可关闭面板",
                "顶部把手支持下拉关闭，松手未过阈值会回弹"));
        RELEASES.add(new Release("2.8.7  (PATCH · B站字幕与 QQ 歌词交叉校验)",
                "B站字幕先和 QQ 歌词比对：一致时用 B站时间轴 + QQ 文本，差异过大改用 QQ 歌词",
                "先去掉了 QQ 歌词最开头的作词/作曲/编曲/制作人等署名段（B站字幕没有这一段），避免对齐错位",
                "低差异：保留 B站时间帧，替换为 QQ 的准确文本，修正 AI 字幕的同音错字",
                "高差异：判定字幕不可信，直接使用 QQ 歌词",
                "B站字幕轨优先选用人工中文轨，只有没有人工轨时才退回 AI 自动字幕"));
        RELEASES.add(new Release("2.8.6  (PATCH · 退出路径与歌单入口修复)",
                "补齐桌面歌词/两个页面的退出方式，让加歌入口可被找到，清理误导性提示",
                "桌面歌词点开的控制面板新增「关闭桌面歌词」按钮，通知栏新增「关闭歌词」动作",
                "  修复歌词锁定后点击穿透、界面上无处可关的问题（锁定时可从通知栏关闭）",
                "「最近播放」「我的」页面补上左上角返回箭头，与其他子页面一致",
                "播放页「更多」菜单新增「加入歌单」，空歌单提示改为指向这个真实入口",
                "QQ 歌单导入弹窗点击后立即关闭，不再盖在新歌单页面上",
                "「自定义 JS 插件」明确标注为实验性、暂未启用，避免误以为保存后会生效"));
        RELEASES.add(new Release("2.8.0  (MINOR · 桌面歌词与个性化)",
                "桌面歌词按 QQ 音乐重做，App 换新图标，「个性化」独立成页且可调项大幅增加",
                "桌面歌词改为专用绘制层：当前行带逐字高亮（卡拉 OK 染色）、下一行预览、细进度条",
                "  正在唱的部分是亮白，未唱部分是半透明，分界点按行内真实进度移动",
                "全透明窗口 + 描边 + 投影，复杂壁纸下也看得清；拖动用绝对位移，跟手不漂移",
                "锁定时点击穿透到桌面，解锁后可拖动；按住时锁与把手自动淡出",
                "全新 App 图标：黑胶唱片 + 橙色标签 + 音符，矢量自适应图标，各密度均清晰",
                "「个性化」独立成页（设置 → 外观 / 歌词页右上角均可进入），不再混在播放源池里",
                "  可调：主题色六选一、当前行/下一行字号、逐字高亮开关、下一行开关、进度条开关、",
                "  按住淡出开关、黑胶旋转开关、封面圆角，底部还有实时预览卡片与「恢复默认」"));
        RELEASES.add(new Release("2.7.0  (MINOR · QQ 音乐 UI 复刻)",
                "利用 Craft Anything 逆向 QQ 音乐真机界面，1:1 复刻播放页/歌词的视觉与交互规范",
                "真机 adb 采样 QQ 音乐 21.0.5.8：底色 #181818、抬升面 #202020、活动歌词 #FFFFFF、",
                "  非活动歌词 #A5A5A5；歌词 15sp→22sp（1.47 倍）、行距 46dp，均来自像素实测而非猜测",
                "播放页新增黑胶唱片 VinylDiscView：径向纹路 +  rotating sheen + 唱臂落下/抬起动画，",
                "  参考 GitHub 开源黑胶实现（Smartisan Music Revived / Flick）用纯 Java Canvas 重写，无 Compose 依赖",
                "歌词活动行改为白色 + 主题色微染，字号对比与行距对齐 QQ 音乐",
                "首页横滑大卡圆角 20dp、歌单卡 16dp，对齐 QQ 音乐的卡片层级",
                "新增「主题色」设置：橙/绿/蓝/紫/粉/青六色可选，用户自己决定强调色，默认保留 VKeys 橙",
                "完整设计规范见 docs/QQMUSIC-DESIGN-TOKENS.md"));
        RELEASES.add(new Release("2.6.3  (PATCH · 歌词显示与搜索排序)",
                "修好 B 站字幕「解析成功却不显示」，搜索结果改为曲库在前、B 站按热度在后",
                "根因：字幕转 LRC 时把时间戳和歌词写成了两行，解析器按行取文本，整段被判定为空",
                "现在时间戳与歌词在同一行；LRC 解析器也兼容「单独时间戳 + 下一行文本」的旧写法",
                "B 站字幕带的多行文本会压成一行，避免一行歌词被拆断",
                "搜索列表顺序改为：曲库（原版）在前，B 站按播放/弹幕/点赞热度排在后面",
                "状态栏改为「曲库 M 首 · B站 N 首」"));
        RELEASES.add(new Release("2.6.2  (PATCH · 有歌词才用 B 站)",
                "B 站只在那个视频确实带歌词时才优先，否则交给曲库版本",
                "点开 B 站搜索结果时先确认该视频有没有字幕轨（含 AI 字幕），有才用 B 站",
                "没有字幕就用「歌名 + 歌手」回曲库取版本：录音室版 + 真歌词，比无声无词的上传更值",
                "曲库也找不到时才回到 B 站那条视频，不会白点",
                "解析阶段自己选中的 B 站兜底、以及助眠/ASMR 内容不受此规则影响，仍以 B 站为准",
                "字幕判定需要 B 站登录态；未登录时 B 站不返回字幕列表，等同「无歌词」，会回落到曲库"));
        RELEASES.add(new Release("2.6.1  (PATCH · 搜索只收歌曲)",
                "B 站搜索结果只保留音乐分区/音乐标签的视频，助眠类改为 B 站独占",
                "舞台、幕后、花絮、采访、解说、综艺、混剪、reaction 等非歌曲视频直接剔除",
                "判定依据是视频自己的分区（typename）与标签（tag），标题带歌名也不再放行",
                "助眠/ASMR/白噪音/男性向等关键词只在 B 站搜，不再去曲库拿不相干的同名歌",
                "这类内容时长上限放宽到 3 小时（助眠视频本就动辄一小时），最多返回 20 条",
                "排序仍是 播放 + 弹幕×5 + 点赞×10 的热度公式"));
        RELEASES.add(new Release("2.6.0  (MINOR · 搜索接入 B 站)",
                "顶部搜索框同时搜 B 站，B 站结果排在最前，并且点开就能播",
                "搜索结果 = B 站（最多 10 首）+ 曲库，B 站行带视频封面、UP 主与时长",
                "B 站行直接携带 bili:<bvid> 身份，点击即播，不经过曲库补全，也不会有二次搜索",
                "播放这类歌曲时 B 站排在音源池首位，只有它失败才会轮到其他源",
                "封面按 B 站图片域名单独使用 bilibili Referer，避免 CDN 拒绝外链",
                "任一侧搜索失败只影响自己的区块；两边都没结果才提示没找到",
                "沿用热度排序（播放 + 弹幕×5 + 点赞×10）与风控节流"));
        RELEASES.add(new Release("2.5.1  (PATCH · B 站权重)",
                "B 站音源提到聚合源之前，并放宽门槛让它真的能被选中",
                "音源池顺序改为：酷我 → 自定义 API → B 站 → GDStudio → 酷狗 → Meting → 短视频 → VKeys",
                "B 站时长容忍从 2 秒放宽到 6 秒：带口白开场/片尾卡的上传不再在搜索阶段就被筛掉",
                "热度搜索每个关键词翻两页（40 条候选），给评分更多可比样本",
                "无资源判定从 1 万播放降到 3 千，冷门歌也有机会兜底成功",
                "搜索请求做了节流（1.2 秒一次），遇到风控 412 自动冷却 3 分钟，不再硬撞",
                "歌词仍按人声起点对齐，开场白造成的偏移会被自动补偿"));
        RELEASES.add(new Release("2.5.0  (MINOR · B 站热度兜底)",
                "曲库搜不到或版本明显不对时，自动去 B 站按热度挑最优视频",
                "新增 B 站热度搜索：WBI 签名接口，签名不可用时自动退回未签名接口",
                "关键词先搜「歌名 歌手」，外语歌再补「歌名」与「歌手 + 歌名」，括号版本标记自动剥离",
                "过滤：只保留 1 分钟到 15 分钟的视频，剔除教程/教学/吉他谱/曲谱等无关结果",
                "评分：播放量 ×1 + 弹幕 ×5 + 点赞 ×10，收藏数用于同分时的先后",
                "最高播放量低于 1 万时判定 B 站也没有有效资源，直接失败而不是硬塞一条",
                "触发时机：QQ 搜索无结果，或命中结果与原曲时长相差超过 30 秒（变调/剪辑版）",
                "命中后由 BilibiliMusicSource 直接打开该 bvid 并走 720P 阶梯，不再二次搜索"));
        RELEASES.add(new Release("2.4.0  (MINOR · 动效重构)",
                "播放页与歌词的动效重做：入场变换、封面回弹、歌词连续高亮、迷你播放器滑动手势",
                "播放页改为容器变换入场：整页从 96% 淡入升起，封面从 86% 放大到位，替代原来的默认上滑",
                "点击封面有按下回弹（96% → 过冲 100%），随后翻到歌词页，两个动作连成一拍",
                "进度条按下时滑块抬起（纵向 1.6 倍），松开回落",
                "切歌时封面与标题淡入上移，不再整帧闪变",
                "歌词高亮改为连续过渡：字号、颜色、透明度随距离平滑变化，远句逐级变淡，换行有轻微回弹吸附",
                "迷你播放器支持左滑下一首 / 右滑上一首，未过阈值回弹；播放键按下有缩放反馈"));
        RELEASES.add(new Release("2.3.0  (MINOR · 歌词字体库)",
                "六款开源歌词字体 + 重做的字体选择器",
                "新增朱雀仿宋、思源宋体、思源黑体、得意黑、方舟像素五款字体，与霞鹜文楷共六款可选",
                "全部为 SIL OFL 1.1 开源授权，裁剪到 3970 个常用字符，单个体积 0.7–2.3 MB",
                "字体选择器重做：深色卡片、20dp 圆角、每行用该字体预览同一句歌词，当前项橙色标记",
                "播放页与「我的」共用同一个选择器，不再各写一套逻辑",
                "选中即生效：整页歌词与迷你歌词立刻换字形，桌面歌词在下次显示时同步"));
        RELEASES.add(new Release("2.2.4  (MINOR · 歌词字体可用)",
                "歌词页的「字体」入口从占位提示变成真正可用的切换器",
                "修复点了只弹「字体包准备中，下一版本可用」：字体其实早就打包在 APK 里（assets/fonts，1.8 MB 霞鹜文楷 GB2312 一级子集）",
                "切换后整页歌词与播放页的迷你歌词立即生效，无需重启",
                "字体入口本身会显示当前选择并用该字体预览",
                "桌面悬浮歌词也同样使用所选字体（下次显示时生效）",
                "系统字体与霞鹜文楷两种选项，冷僻字自动回落到系统字体"));
        RELEASES.add(new Release("2.2.3  (PATCH · 本地封面显示)",
                "本地音乐的封面终于能显示了：列表、播放页、迷你播放器统一走同一条加载路径",
                "修复本地封面不显示：列表的图片加载器把 file:// / content:// 当成网络地址打开，直接异常并保留占位图",
                "网络封面与本地封面现在共用同一条解码与缓存路径，行为一致",
                "通知栏与锁屏的本地封面在 2.2.2 已修复，本版补齐界面内的显示"));
        RELEASES.add(new Release("2.2.2  (PATCH · 本地音乐可播放)",
                "本地音乐真正直接播放磁盘上的文件，并显示歌曲自带的专辑封面",
                "修复点本地歌曲却去走网络解析：播放前的地址校验只放行 http，本地文件被当成空地址丢弃",
                "本地文件统一改用媒体库 content URI 打开，绕开 Android 10+ 对 Download 目录裸路径的封锁",
                "没有同名 jpg 时读取音频内嵌封面（ID3/FLAC），列表与播放页显示真实专辑图",
                "通知栏与锁屏封面支持本地图片，不再因只认 http 而空白",
                "下载重名产生「(1)」后缀时，封面仍能按原名配对"));
        RELEASES.add(new Release("2.0.0  (MINOR · 音源架构升级)",
                "酷我音源加固、支持自建 API 兜底，音源池策略统一",
                "酷我音源只请求标准与高品质，永不请求无损，避免拿到无法播放的加密文件",
                "新增兜底校验：任何加密格式（.mflac/.mgg/flac）直链一律拒收",
                "设置页新增「自定义音源 API」，可填入自建聚合地址参与并发竞速",
                "自定义 API 支持 action=search + action=music_url 与 Meting 两种格式",
                "自定义 API 留空即不启用，不影响内置音源的可用性",
                "酷我源确认位于竞速池首位，遵循 3 秒首轮超时与阶梯降级",
                "失败分类与负结果缓存对自定义 API 同样生效"));
        RELEASES.add(new Release("1.9.1  (PATCH · 稳定性修复)",
                "修复本地音乐闪退、视频音源恢复可用、新增横屏布局",
                "修复打开「本地音乐」直接闪退：列表项用错布局文件导致控件为空",
                "视频音源退回单节点：镜像节点与签名密钥不匹配，会把可用的解析拖垮",
                "新增横屏布局：主页内容居中限宽，不再横向拉伸",
                "横屏播放页改为居中竖版列，控制条不再互相挤压"));
        RELEASES.add(new Release("1.9.0  (MINOR · 本地音乐与音源强化)",
                "新增本地音乐页、视频音源双节点并发、歌词优先，界面文案全面中性化",
                "修复导入歌单后不显示：导入结果被可见性过滤拦下，现在与本地歌单一样列出",
                "导入成功后自动跳转到「我的歌单」，立即可见",
                "底部导航「发现」改为「本地音乐」，自动扫描 Download/VKeys/ 中的音频",
                "本地文件直接播放，不经过任何网络解析，断网也能听",
                "没有文件时展示专门的空状态提示",
                "视频音源改为双节点并发搜索，谁先返回可用结果就用谁",
                "歌词优先：音源自带的歌词优先使用，没有再走全局搜索兜底",
                "界面与错误提示中的第三方平台名称替换为中性表述"));
        RELEASES.add(new Release("1.8.0  (MINOR · 支持与下载)",
                "新增赞赏支持页面与每周提醒，播放页可一键把正在播放的歌曲下载到本机",
                "「我的」新增「关于与支持」：展示赞赏码与用爱发电说明",
                "每周最多提醒一次赞赏，关闭后七天内不再打扰",
                "播放页新增下载按钮，可直接把当前播放的音频保存到手机",
                "下载文件保存在 Download/VKeys/，文件名格式为「歌名 - 歌手.m4a」",
                "下载会沿用播放时的请求头，避免直链 403 导致下载失败",
                "下载走系统下载器或内置下载通道，通知栏可查看进度"));
        RELEASES.add(new Release("1.7.0  (MINOR · 曲库与视觉还原)",
                "找回 QQ 歌单导入、统一官方专辑封面、全新的 App 图标与曲风摄影图",
                "找回「从云端导入歌单」：新建歌单时可直接拉取账号里的全部歌单与「我喜欢」",
                "歌曲封面统一切换为 albummid 拼出的官方专辑图，列表、播放页、迷你播放器与通知栏完全一致",
                "搜索补全与 AI 推荐的歌曲不再丢失专辑信息，因此每一首都有真实封面",
                "曲风标签换成真实摄影作品，华语、流行、摇滚、爵士等各自一张",
                "榜单卡片、歌手头像与横幅在缺图时自动使用高清摄影图兜底",
                "全新 App 图标：黑胶唱片实拍搭配音符徽章，并适配 Android 自适应图标与圆形图标",
                "AI 推荐相关的界面文案统一改为「AI 助手」，不再出现第三方品牌名"));
        RELEASES.add(new Release("1.6.0  (MINOR · 全新外观与续播)",
                "全局替换为真实摄影图，新增退出后自动续播",
                "首页、歌单、歌手、曲风、榜单的占位图全部换成真实摄影作品，不再出现纯色块或代码绘制的渐变",
                "暂无封面的歌曲与本地歌单改用稳定图片，同一首歌每次都是同一张图",
                "退出后会记住播放队列、当前歌曲和毫秒级进度",
                "再次打开 App 自动从上次的位置继续播放，并提示「已为您续播上次内容」",
                "榜单三张卡片各自拥有专属封面，不再借用某首歌的专辑图"));
        RELEASES.add(new Release("1.5.0  (MINOR · 音源引擎)",
                "多源并发竞速、阶梯降级与平台熔断，大幅提升听歌成功率",
                "六路音源并发解析，谁先拿到可播放链接谁先出声，不再串行排队干等",
                "严格的 3 秒首轮超时，卡住立刻降级，不再死等 5 到 6 秒",
                "阶梯降级：高音质拿不到就自动改要低码率、再兜底试听片段",
                "视频音源按 1080P → 720P → 480P → 360P 逐级尝试，不再因为拿不到高画质就整源失败",
                "死链按单条 URL 记录，某个视频坏了不影响同平台的其他版本",
                "平台连续失败才熔断，2 分钟后自动恢复，绝不永久拉黑",
                "「查无此歌」不再被误判为平台故障，健康作答不触发熔断",
                "全池都找不到时记住这首歌，再次点开立刻提示，不再干等半分钟",
                "新增「强制重试」，忽略所有缓存与熔断重新全网查找"));
        RELEASES.add(new Release("1.4.0  (MINOR · 歌词体验)",
                "桌面歌词、逐字歌词与智能对齐",
                "桌面悬浮歌词：全透明背景、深色描边与投影，任何壁纸上都清晰可读",
                "歌词窗口可拖动，按状态栏安全区定位，点哪里就响应哪里",
                "歌词智能对齐：用三维人声起点检测自动修正前奏偏移",
                "支持逐字歌词高亮，并可切换字体"));
        RELEASES.add(new Release("1.3.0  (MINOR · AI 推荐)",
                "接入 AI 助手生成专属歌单，不再需要任何第三方密钥",
                "AI 专属推荐：根据最近播放与收藏生成 20 首风格相近的歌",
                "后台隐藏浏览器自动与 AI 助手对话并抓取结果，全程不弹网页",
                "「音乐」对话自动复用，不再每次都新建",
                "解析器自动剥离多余文字、过滤模板占位，回答被截断时也能抢救已写好的部分"));
        RELEASES.add(new Release("1.2.0  (MINOR · 发现与曲库)",
                "新增发现页、榜单与歌手分类，曲库全面铺开",
                "新增发现页，公开歌单以网格呈现，失败可重试而不是空白",
                "排行榜：热歌榜、新歌榜、飙升榜，可进入完整曲目",
                "热门歌手 24 位，每位使用真实写真，三列铺满屏幕",
                "分类曲风：华语、流行、摇滚、民谣、电子等流派筛选",
                "播放失败时给出可操作的原因，并自动重试一次"));
        RELEASES.add(new Release("1.1.0  (MINOR · 我的音乐)",
                "本地歌单、红心收藏与最近播放",
                "「我的歌单」改为纯本地功能，不再依赖任何歌单接口",
                "固定首项「我喜欢的音乐」，实时读取本机红心收藏",
                "可新建、重命名、删除本地歌单，长按歌曲加入或移除",
                "新增「最近播放」，记录本机播放历史并支持清空",
                "搜索历史与本地数据全部持久化"));
        RELEASES.add(new Release("1.0.0  (MAJOR · 首个版本)",
                "首个可用的音乐播放器",
                "搜索、播放、暂停、上一首下一首，播放队列与播放模式完整可用",
                "主播放页与全屏歌词页左右滑动切换",
                "首页信息流：胶囊搜索、分类导航、横滑推荐卡片与歌曲列表",
                "固定底部导航（首页 / 发现 / 收藏 / 我的）与迷你播放器",
                "深色主题，每首歌沉浸背景由封面取色生成",
                "系统通知栏媒体控制与锁屏控制"));
    }

    /**
     * Version 1.x is the only history worth showing. The 2.x/3.x numbering existed for six days
     * of an unpublished build and is deliberately not listed: it described internal churn, not
     * anything a user could observe.
     */
    private static final String LICENSES =
            "LXGW WenKai（霞鹜文楷）\n"
                    + "SIL Open Font License 1.1 · 已裁剪为 GB2312 常用字子集\n"
                    + "\n"
                    + "AndroidX · AppCompat / RecyclerView / ViewPager2 / Palette / Media\n"
                    + "Apache License 2.0\n"
                    + "\n"
                    + "Material Icons\n"
                    + "Apache License 2.0（图标路径数据）\n"
                    + "\n"
                    + "歌手写真与封面由公开曲库接口提供\n"
                    + "占位与配图来自 Lorem Picsum（公共图库）\n"
                    + "\n"
                    + "本应用为个人学习项目，不做商业分发";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);

        findViewById(R.id.aboutBack).setOnClickListener(v -> finish());

        TextView name = findViewById(R.id.aboutName);
        name.setText("VKeys 音乐");

        TextView version = findViewById(R.id.aboutVersion);
        version.setText("版本 " + BuildConfig.VERSION_NAME);
        final long[] taps = new long[3];
        final int[] tapCount = {0};
        View.OnClickListener eggTap = v -> {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - taps[0] > 1200L) tapCount[0] = 0;
            taps[0] = taps[1];
            taps[1] = taps[2];
            taps[2] = now;
            tapCount[0]++;
            if (tapCount[0] >= 3) {
                tapCount[0] = 0;
                startActivity(new Intent(this, NewYearActivity.class));
            }
        };
        version.setOnClickListener(eggTap);
        name.setOnClickListener(eggTap);

        TextView detail = findViewById(R.id.aboutVersionDetail);
        detail.setText("versionCode " + BuildConfig.VERSION_CODE
                + " · 语义化版本 SemVer");

        final TextView checkUpdate = findViewById(R.id.aboutCheckUpdate);
        checkUpdate.setOnClickListener(v -> {
            // 正在下载时点这个按钮 = 重新打开实时进度弹窗。
            if (Updater.isDownloading()) {
                Updater.showProgress(this);
                return;
            }
            checkUpdate.setEnabled(false);
            checkUpdate.setText("正在检查更新…");
            Updater.checkManually(this, (release, error) -> {
                if (isFinishing()) return;
                checkUpdate.setEnabled(true);
                checkUpdate.setText("检查更新");
                if (error != null) {
                    if ("正在检查，请稍候".equals(error)) return;
                    AppDialog.info(this, "检查更新失败",
                            error + "\n请检查网络后重试。", null);
                } else if (release == null) {
                    AppDialog.info(this, "已是最新版本",
                            "当前版本 " + BuildConfig.VERSION_NAME
                                    + "（versionCode " + BuildConfig.VERSION_CODE + "）已是最新。",
                            null);
                }
            });
        });

        LinearLayout changelog = findViewById(R.id.aboutChangelog);
        buildChangelog(changelog);

        TextView licenses = findViewById(R.id.aboutLicenses);
        licenses.setText(LICENSES);

        View exportDiag = findViewById(R.id.aboutExportDiag);
        if (exportDiag != null) {
            exportDiag.setOnClickListener(v -> DiagLog.exportWithDialog(this));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 用户去系统设置授予「安装未知应用」后返回，权限已给则继续安装。
        Updater.resumePendingInstall(this);
        TextView checkUpdate = findViewById(R.id.aboutCheckUpdate);
        if (checkUpdate != null) {
            checkUpdate.setEnabled(true);
            checkUpdate.setText(Updater.isDownloading()
                    ? "正在下载更新 · 点击查看进度" : "检查更新");
        }
    }

    private void buildChangelog(LinearLayout container) {
        container.removeAllViews();
        boolean firstRelease = true;
        for (Release release : RELEASES) {
            // Only the newest release starts open: that is what the user wants on arrival. Every
            // other one is a single quiet line until asked, so the page stays short.
            container.addView(createPanel(release, firstRelease));
            firstRelease = false;
        }
    }

    /**
     * One quiet card per release: version number + a single sentence. Detailed bullet lists are
     * deliberately not shown - nobody reads a wall of changelog, the one-line summary is enough.
     */
    private View createPanel(Release release, boolean expanded) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams panelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        panelParams.bottomMargin = dp(10);
        panel.setLayoutParams(panelParams);
        panel.setBackgroundResource(R.drawable.bg_card);
        panel.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView heading = new TextView(this);
        // "3.2.0  (MINOR · ...)" -> "3.2.0"
        String raw = release.heading == null ? "" : release.heading;
        int cut = raw.indexOf("  (");
        heading.setText(cut > 0 ? raw.substring(0, cut).trim() : raw.trim());
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        heading.setTextColor(getColor(R.color.text_primary));
        heading.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        panel.addView(heading);

        TextView summary = new TextView(this);
        summary.setText(release.summary);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        summary.setTextColor(getColor(R.color.text_secondary));
        summary.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryParams.topMargin = dp(5);
        panel.addView(summary, summaryParams);
        return panel;
    }

    private static String join(String[] bullets) {
        if (bullets == null || bullets.length == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (String bullet : bullets) {
            if (sb.length() > 0) sb.append('\n');
            sb.append("· ").append(bullet);
        }
        return sb.toString();
    }

    /** Ripple on API 21+, nothing before; avoids a drawable dependency for a one-off touch state. */
    @SuppressWarnings("deprecation")
    private android.graphics.drawable.Drawable selectableBackground() {
        TypedValue value = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true)) {
            return getDrawable(value.resourceId);
        }
        GradientDrawable fallback = new GradientDrawable();
        fallback.setColor(Color.TRANSPARENT);
        return fallback;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
