package com.vkeys.music;

import android.app.Activity;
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
     * Changelog in Keep-a-Changelog order (newest first). Every entry states which SemVer field
     * moved and why, so the numbering can be audited against the actual work.
     */
    private static final List<Release> RELEASES = new ArrayList<>();

    static {
        RELEASES.add(new Release("3.6.5  (PATCH · 解析机制修复)",
                "黑名单精确到单个链接、平台熔断 2 分钟自动恢复、3 秒超时后阶梯降级到试听版",
                "黑名单改为精确到单个链接：B站某个视频失败只记这一条 URL，下次照样去要同平台的其他版本",
                "新增死链记忆（30 分钟）：同一条坏链接不再反复重试，其他歌、其他视频完全不受影响",
                "新增平台熔断：同一音源连续失败 2 次才冷却，2 分钟后自动恢复，绝不永久拉黑",
                "所有音源首轮请求严格 3 秒超时，卡住立刻降级，不再死等 5-6 秒",
                "新增试听兜底档：高音质/标准拿不到时，同一音源立刻改要低码率或试听片段",
                "B站音质阶梯 1080P → 720P → 480P → 360P，取不到高画质不再整个源判失败",
                "酷我/ VKeys / Meting 补上低码率试听档，付费歌曲也能出声音",
                "竞速超时从 6.5 秒收到 3.5 秒，多源同时失败时不再让用户干等",
                "修复竞速跳过冷却音源时索引错位、可能取错音源的隐患"));
        RELEASES.add(new Release("3.6.4  (PATCH · 问题修复 + 界面精装修)",
                "修复乱码事故并完成 UI 精装修：桌面歌词、媒体卡片、歌手写真、更新日志折叠",
                "修复上一轮事故造成的源码乱码：62 处中文字符串全部按污染前的编译产物还原",
                "桌面歌词背景改为完全透明（Color.TRANSPARENT），桌面壁纸直接透出，不再有灰底卡片",
                "修复桌面歌词触控偏移：统一按状态栏安全区计算窗口原点，点哪里就响应哪里",
                "歌词文字加深色描边 + 投影，任何壁纸上都清晰可读",
                "拖动改为按屏幕绝对坐标跟手移动，不再「抓这跳那」；边界按可用区域实时钳制",
                "接入 MediaSessionCompat + NotificationCompat.MediaStyle，华为锁屏与通知栏显示真正的媒体播放器卡片",
                "锁屏卡片的播放 / 上一首 / 下一首 / 暂停走媒体会话，与通知内按钮行为一致",
                "热门歌手换上 24 位歌手的真实写真（已打包进 APK，离线也能显示），不再出现编造的头像地址",
                "歌手页网格由 2 列改为 3 列，24 位歌手铺满屏幕",
                "关于页更新日志改为折叠面板：默认只显示每个版本的一句话总结，点击展开详细条目",
                "项目接入 Git 版本管理，此后每次改动都有可回滚的历史"));
        RELEASES.add(new Release("3.6.3  (PATCH · 问题修复)",
                "修复豆包对话不复用、一直卡在「还没写完」",
                "修复「音乐」对话永远复用不上、每次都新建：标题以「音乐」开头的对话曾被错误跳过",
                "修复一直卡在「豆包还没写完」：不再要求文本以 }] 结尾，能抠出完整 JSON 就算写完",
                "抓到可用歌单后立即结束本轮，避免豆包又从头重写一遍",
                "调试日志新增 hasJson / parsed / lookup 字段，可确认是否复用了「音乐」对话",
                "用设备实测抓取原文做回归：20 首全部解析通过"));
        RELEASES.add(new Release("3.6.2  (PATCH · 问题修复)",
                "修复只抓到一行、正文丢失与流式未写完就收工",
                "修复只抓到「搜索 3 个关键词 {songs:」这一行、正文丢失：改为在所有候选里取最长的回答",
                "修复流式未写完就被当成完成：必须等 JSON 以 }] 收尾才收工，静默阈值从 6 秒放宽到 20 秒",
                "修复「停止生成」按钮提前消失导致误判：不再单独作为完成依据",
                "调试日志增加 closed / settled / best 字段，cat files/doubao_debug.log 可精确定位"));
        RELEASES.add(new Release("3.6.1  (PATCH · 问题修复)",
                "修复豆包带前言时解析失败，改用花括号配对抠 JSON",
                "修复豆包回答带「搜索了 N 个关键词」前言时解析失败：改用花括号配对抠出 JSON",
                "支持逐字段换行的大段 JSON（豆包网页版实际输出格式）",
                "回答被截断时自动抢救已写完的歌曲，不再整段丢弃",
                "抓取优先使用 data-testid=receive_message 的回答气泡，比整页取样更干净",
                "新增 doubao_debug.log：adb shell run-as com.vkeys.music cat files/doubao_debug.log 可直接查看抓取原文"));
        RELEASES.add(new Release("3.6.0  (MINOR · 功能新增)",
                "豆包对话改为「音乐」专属单例，回答定位与完成判定重写",
                "豆包对话改为「音乐」专属单例：先在侧边栏找标题含「音乐」的对话并复用，没有才新建",
                "新建时自动引导豆包把对话标题带上「音乐」，之后再也不会刷满「新对话」",
                "回答定位重写：不再依赖固定 class，改为按内容找「含 songs 且不是提问」的回答气泡",
                "完成判定改为「停止生成按钮消失」且「内容以 }] 收尾」，不再提前截断流式输出",
                "新增 DoubaoDebug 日志：每次轮询打印长度、流式状态与原文预览",
                "新增解析单元验证：用真实豆包回答覆盖围栏、前后废话、提问模板混入等 7 种场景"));
        RELEASES.add(new Release("3.5.1  (PATCH · 问题修复)",
                "修复推荐歌曲全部显示成「歌名 / 歌手」",
                "修复豆包推荐的歌曲全部显示成「歌名 / 歌手」：解析时把提问里的 JSON 模板当成了答案",
                "解析器现在会剥离 ```json 围栏与前后解释文字，只取 { } 内的平衡 JSON",
                "新增模板过滤：title=歌名、artist=歌手 的占位条目一律丢弃，并自动改用下一段候选答案",
                "抓取时机改为「停止生成按钮消失」且「内容以 }] 收尾」后再取，避免截断流式输出",
                "新增 DoubaoParse 日志标签，可用 adb logcat -s DoubaoParse 看到抓到的原始文本"));
        RELEASES.add(new Release("3.5.0  (MINOR · 功能新增)",
                "AI 推荐彻底改用豆包，不再需要任何第三方密钥",
                "AI 推荐彻底改用豆包：后台隐藏的 WebView 自动新开对话、填好口味需求并发送",
                "全程不弹网页，只显示「豆包正在思考中…」，答完自动抓取并渲染成歌曲列表",
                "废弃智谱与所有 API Key / BaseURL / 模型名设置，不再需要任何第三方密钥",
                "设置页保留「豆包登录 / 调试」：登录一次，Cookie 由后台自动复用",
                "推荐数量提升到 20 首，拿到列表后立即后台补全全部 songmid 并持久化",
                "修复搜索报错「num 必须在 1 到 60 之间」：搜索上限改回 60",
                "修复 AI 页第二次进入闪退，补回左上角返回键"));
        RELEASES.add(new Release("3.4.0  (MINOR · 功能新增)",
                "新增 AI 专属推荐，首页与排行榜、歌单、歌手各栏目视觉补齐",
                "新增「AI 专属推荐」：按你的最近播放与收藏生成 20 首风格相近的歌，点击即可播放",
                "首页新增「AI 推荐」栏目与 AI 卡片入口",
                "「推荐」页「猜你喜欢」替换为真实本地「最近播放」，去掉与其他模块重复的歌单",
                "清理首页「完整榜单见上方卡片」等无意义提示文字与空卡片",
                "排行榜三张卡片补齐封面，无图时使用渐变色加大图标兜底",
                "本地歌单与「我喜欢的音乐」补齐渐变封面加音符图标",
                "热门歌手头像加载失败时生成带名字首字的圆形色块，不再全部空白或同图",
                "分类曲风改为带图标与专属配色的卡片，不再只是文字胶囊"));
        RELEASES.add(new Release("3.3.3  (PATCH · 问题修复)",
                "按抓包对齐酷我 br=48 + aac，确认网关耗时正常",
                "按适配工具箱真实抓包对齐酷我参数：br=48 + format=aac 优先",
                "请求明文改用抓包中的 source=kwplayer_ar_4.4.2.7_B_nuoweida_vh.apk",
                "网关耗时确认 77-160ms，与抓包一致，排除风控挂起"));
        RELEASES.add(new Release("3.3.2  (PATCH · 问题修复)",
                "酷我 q 参数不做 URL 编码，请求头与真实客户端对齐",
                "按真机抓包对齐酷我请求：q 参数不做 URL 编码，+ 与 / 原样发送",
                "酷我网关改为抓包中的 okhttp User-Agent，去掉多余 Referer",
                "音频请求头改为 Icy-MetaData: 1 + Dalvik UA，与真实客户端一致"));
        RELEASES.add(new Release("3.3.1  (PATCH · 问题修复)",
                "修复酷我网关 404，超时收到 3 秒",
                "修复酷我网关返回 404：加密参数改为参考实现的字段与顺序",
                "酷我请求超时收紧到 3 秒，网关拒绝时立即放弃，不再逐级试音质",
                "音频质量改为 128k 优先，链路日志补充分阶段耗时"));
        RELEASES.add(new Release("3.3.0  (MINOR · 功能新增)",
                "新增酷我音源并设为首选，参与并发竞速",
                "新增酷我音源：KuwoDES 加密解析（nmobi 网关），直接取得 m4a 直链",
                "酷我设为首选音源并参与并发竞速，其余音源保留为降级兜底",
                "播放请求统一携带安卓客户端身份与 Icy-Metadata 请求头",
                "直链过期或解析失败时自动重试一次，并在播放页弹出提示"));
        RELEASES.add(new Release("3.2.0  (MINOR · 功能新增)",
                "「精选歌单」改为纯本地「我的歌单」，热门歌手 24 位",
                "「精选歌单」栏目重构为「我的歌单」：改为纯本地功能，不再请求任何歌单接口",
                "固定首项「我喜欢的音乐」，实时读取本机红心收藏",
                "新增悬浮「新建歌单」按钮，输入名称即创建并保存在本机",
                "本地歌单详情页：展示曲目、支持逐首播放与播放全部，可删除歌单",
                "搜索结果长按可加入本地歌单，长按歌曲可从歌单中移除",
                "热门歌手扩充到 24 位，每位使用独立的真实头像 URL"));
        RELEASES.add(new Release("3.1.2  (PATCH · 问题修复)",
                "修复搜索胶囊无反应、歌单与歌手封面重复",
                "修复搜索页胶囊标签点击无反应（搜索状态锁未释放导致静默返回）",
                "精选歌单改为真实歌曲数据，不再出现 0 首与灰色占位",
                "热门歌手改用各歌手真实封面，修复所有头像重复同一张图",
                "分类曲风改为三列均匀铺满，修复全部挤在左侧的布局塌陷"));
        RELEASES.add(new Release("3.1.1  (PATCH · 问题修复)",
                "彻底修复「有数量没列表」",
                "彻底修复“有数量没列表”：适配器刷新时与自身列表互相清空",
                "搜索结果、榜单详情、最近播放三处列表全部恢复正常渲染",
                "搜索时折叠推荐面板，避免挤压结果列表高度"));
        RELEASES.add(new Release("3.1.0  (MINOR · 功能新增)",
                "顶部导航扩充为五个栏目，各栏目落地",
                "顶部导航扩充为五个栏目：推荐 / 排行榜 / 精选歌单 / 热门歌手 / 分类曲风",
                "推荐页：横滑 Banner + 每日 30 首 + 猜你喜欢",
                "排行榜页：热歌榜、新歌榜、飙升榜，点击进入完整曲目",
                "精选歌单页：学习、助眠、运动等场景歌单，两列网格展示",
                "热门歌手页：歌手网格，点击查看该歌手热门歌曲",
                "分类曲风页：华语、流行、摇滚、民谣、电子等流派筛选",
                "底部导航「收藏」替换为「最近播放」，记录观看历史并支持清空",
                "歌单详情页列表空白问题彻底修复（适配器持有列表引用）"));
        RELEASES.add(new Release("3.0.1  (PATCH · 问题修复)",
                "修复歌单详情空白、发现页卡转圈，全局深色模式",
                "修复歌单详情页显示曲目数但列表空白（适配器持有副本导致刷新无效）",
                "修复发现页歌单加载过慢与长时间转圈（改为并发请求并加超时兜底）",
                "全局改为深色模式：深色画布、抬升的深灰卡片、浅色文字",
                "版本号改为显示实时构建值"));
        RELEASES.add(new Release("3.0.0  (MAJOR · 界面架构重构)",
                "主播放页与歌词页拆分，首页重建为信息流",
                "主播放页与歌词页拆分为独立两页，支持左右滑动与点击封面切换",
                "首页重建为信息流：胶囊搜索、分类 Tab、横滑 Banner、歌曲列表",
                "新增固定底部导航（首页 / 发现 / 收藏 / 我的）",
                "新增发现页：接入公开歌单数据，网格展示封面与标题",
                "新增歌词字体切换（霞鹜文楷 GB2312 子集，1.7 MB）",
                "新增红心收藏，持久化保存并与播放页、迷你播放器同步",
                "播放键三态（播放 / 暂停 / 加载），音源解析全程有状态反馈",
                "每首歌的沉浸背景由封面取色并压至极暗，保证不是纯黑"));
        RELEASES.add(new Release("2.0.0  (MINOR · 新增能力)",
                "音源并发竞速、歌词智能对齐、全局悬浮迷你播放器",
                "音源并发竞速：多源同时解析，首个通过 2 秒时长校验的音源立即播放",
                "歌词智能对齐：三维人声起点检测投票，自动修正前奏偏移",
                "全局悬浮迷你播放器"));
        RELEASES.add(new Release("1.1.0  (PATCH · 修复)",
                "修复播放键、歌词对比度与卡在「切换中」",
                "修复播放键被压成椭圆",
                "修复未播放歌词对比度过低",
                "修复最后一个音源失败时界面卡在“切换中”",
                "修复并发竞速中的空指针崩溃"));
        RELEASES.add(new Release("1.0.0", "首个正式版本"));
    }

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
                    + "歌手写真由 QQ 音乐公开接口提供，仅用于展示歌手指引\n"
                    + "\n"
                    + "应用图标图片由 Unsplash 提供\n"
                    + "Unsplash License（可免费商用）";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);

        findViewById(R.id.aboutBack).setOnClickListener(v -> finish());

        TextView name = findViewById(R.id.aboutName);
        name.setText("VKeys 音乐");

        TextView version = findViewById(R.id.aboutVersion);
        version.setText("版本 " + BuildConfig.VERSION_NAME);

        TextView detail = findViewById(R.id.aboutVersionDetail);
        detail.setText("versionCode " + BuildConfig.VERSION_CODE
                + " · 语义化版本 SemVer");

        LinearLayout changelog = findViewById(R.id.aboutChangelog);
        buildChangelog(changelog);

        TextView licenses = findViewById(R.id.aboutLicenses);
        licenses.setText(LICENSES);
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
     * One collapsible card: a header row (version + one-line summary + chevron) and a body with the
     * bullets. Expansion is a plain visibility toggle - no animation machinery, because the About
     * page only ever shows a handful of panels and a broken animator would be a worse bug than a
     * missing one.
     */
    private View createPanel(Release release, boolean expanded) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams panelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        panelParams.bottomMargin = dp(10);
        panel.setLayoutParams(panelParams);
        panel.setBackgroundResource(R.drawable.bg_card);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(14), dp(16), dp(14));
        header.setClickable(true);
        header.setFocusable(true);
        header.setBackground(selectableBackground());

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        header.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView heading = new TextView(this);
        heading.setText(release.heading);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        heading.setTextColor(getColor(R.color.text_primary));
        heading.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        texts.addView(heading);

        TextView summary = new TextView(this);
        summary.setText(release.summary);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        summary.setTextColor(getColor(R.color.text_secondary));
        summary.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        summaryParams.topMargin = dp(4);
        texts.addView(summary, summaryParams);

        // A drawn chevron, not an emoji: a small rotated triangle in the accent-free text colour.
        TextView chevron = new TextView(this);
        chevron.setText(expanded ? "\u2227" : "\u2228");
        chevron.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        chevron.setTextColor(getColor(R.color.text_secondary));
        chevron.setGravity(Gravity.CENTER);
        chevron.setIncludeFontPadding(false);
        LinearLayout.LayoutParams chevronParams =
                new LinearLayout.LayoutParams(dp(28), dp(28));
        chevronParams.leftMargin = dp(8);
        header.addView(chevron, chevronParams);

        panel.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView body = new TextView(this);
        body.setText(join(release.bullets));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        body.setTextColor(getColor(R.color.text_secondary));
        body.setLineSpacing(dp(4), 1f);
        body.setPadding(dp(16), 0, dp(16), dp(14));
        body.setVisibility(expanded ? View.VISIBLE : View.GONE);
        panel.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        header.setOnClickListener(v -> {
            boolean show = body.getVisibility() != View.VISIBLE;
            body.setVisibility(show ? View.VISIBLE : View.GONE);
            chevron.setText(show ? "\u2227" : "\u2228");
        });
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
