package com.vkeys.music;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

/**
 * "About" screen: name, logo, semantic version and the changelog.
 *
 * <p>The version string is read from {@link BuildConfig} so it always matches the manifest, and
 * the changelog is kept here as the single source of truth for what each MAJOR.MINOR.PATCH
 * contained.</p>
 */
public class AboutActivity extends Activity {

    /**
     * Changelog in Keep-a-Changelog order (newest first). Every entry states which SemVer field
     * moved and why, so the numbering can be audited against the actual work.
     */
    private static final String CHANGELOG =
            "3.6.3  (PATCH · 问题修复)\n"
                    + "• 修复「音乐」对话永远复用不上、每次都新建：标题以「音乐」开头的对话曾被错误跳过\n"
                    + "• 修复一直卡在「豆包还没写完」：不再要求文本以 }] 结尾，能抠出完整 JSON 就算写完\n"
                    + "• 抓到可用歌单后立即结束本轮，避免豆包又从头重写一遍\n"
                    + "• 调试日志新增 hasJson / parsed / lookup 字段，可确认是否复用了「音乐」对话\n"
                    + "• 用设备实测抓取原文做回归：20 首全部解析通过\n"
                    + "\n"
                    + "3.6.2  (PATCH · 问题修复)\n"
                    + "• 修复只抓到「搜索 3 个关键词 {songs:」这一行、正文丢失：改为在所有候选里取最长的回答\n"
                    + "• 修复流式未写完就被当成完成：必须等 JSON 以 }] 收尾才收工，静默阈值从 6 秒放宽到 20 秒\n"
                    + "• 修复「停止生成」按钮提前消失导致误判：不再单独作为完成依据\n"
                    + "• 调试日志增加 closed / settled / best 字段，cat files/doubao_debug.log 可精确定位\n"
                    + "\n"
                    + "3.6.1  (PATCH · 问题修复)\n"
                    + "• 修复豆包回答带「搜索了 N 个关键词」前言时解析失败：改用花括号配对抠出 JSON\n"
                    + "• 支持逐字段换行的大段 JSON（豆包网页版实际输出格式）\n"
                    + "• 回答被截断时自动抢救已写完的歌曲，不再整段丢弃\n"
                    + "• 抓取优先使用 data-testid=receive_message 的回答气泡，比整页取样更干净\n"
                    + "• 新增 doubao_debug.log：adb shell run-as com.vkeys.music cat files/doubao_debug.log 可直接查看抓取原文\n"
                    + "\n"
                    + "3.6.0  (MINOR · 功能新增)\n"
                    + "• 豆包对话改为「音乐」专属单例：先在侧边栏找标题含「音乐」的对话并复用，没有才新建\n"
                    + "• 新建时自动引导豆包把对话标题带上「音乐」，之后再也不会刷满「新对话」\n"
                    + "• 回答定位重写：不再依赖固定 class，改为按内容找「含 songs 且不是提问」的回答气泡\n"
                    + "• 完成判定改为「停止生成按钮消失」且「内容以 }] 收尾」，不再提前截断流式输出\n"
                    + "• 新增 DoubaoDebug 日志：每次轮询打印长度、流式状态与原文预览\n"
                    + "• 新增解析单元验证：用真实豆包回答覆盖围栏、前后废话、提问模板混入等 7 种场景\n"
                    + "\n"
                    + "3.5.1  (PATCH · 问题修复)\n"
                    + "• 修复豆包推荐的歌曲全部显示成「歌名 / 歌手」：解析时把提问里的 JSON 模板当成了答案\n"
                    + "• 解析器现在会剥离 ```json 围栏与前后解释文字，只取 { } 内的平衡 JSON\n"
                    + "• 新增模板过滤：title=歌名、artist=歌手 的占位条目一律丢弃，并自动改用下一段候选答案\n"
                    + "• 抓取时机改为「停止生成按钮消失」且「内容以 }] 收尾」后再取，避免截断流式输出\n"
                    + "• 新增 DoubaoParse 日志标签，可用 adb logcat -s DoubaoParse 看到抓到的原始文本\n"
                    + "\n"
                    + "3.5.0  (MINOR · 功能新增)\n"
                    + "• AI 推荐彻底改用豆包：后台隐藏的 WebView 自动新开对话、填好口味需求并发送\n"
                    + "• 全程不弹网页，只显示「豆包正在思考中…」，答完自动抓取并渲染成歌曲列表\n"
                    + "• 废弃智谱与所有 API Key / BaseURL / 模型名设置，不再需要任何第三方密钥\n"
                    + "• 设置页保留「豆包登录 / 调试」：登录一次，Cookie 由后台自动复用\n"
                    + "• 推荐数量提升到 20 首，拿到列表后立即后台补全全部 songmid 并持久化\n"
                    + "• 修复搜索报错「num 必须在 1 到 60 之间」：搜索上限改回 60\n"
                    + "• 修复 AI 页第二次进入闪退，补回左上角返回键\n"
                    + "\n"
                    + "3.4.0  (MINOR · 功能新增)\n"
                    + "• 新增「AI 专属推荐」：按你的最近播放与收藏生成 20 首风格相近的歌，点击即可播放\n"
                    + "• 首页新增「AI 推荐」栏目与 AI 卡片入口\n"
                    + "• 「推荐」页「猜你喜欢」替换为真实本地「最近播放」，去掉与其他模块重复的歌单\n"
                    + "• 清理首页「完整榜单见上方卡片」等无意义提示文字与空卡片\n"
                    + "• 排行榜三张卡片补齐封面，无图时使用渐变色加大图标兜底\n"
                    + "• 本地歌单与「我喜欢的音乐」补齐渐变封面加音符图标\n"
                    + "• 热门歌手头像加载失败时生成带名字首字的圆形色块，不再全部空白或同图\n"
                    + "• 分类曲风改为带图标与专属配色的卡片，不再只是文字胶囊\n"
                    + "\n"
                    + "3.3.3  (PATCH · 问题修复)\n"
                    + "• 按适配工具箱真实抓包对齐酷我参数：br=48 + format=aac 优先\n"
                    + "• 请求明文改用抓包中的 source=kwplayer_ar_4.4.2.7_B_nuoweida_vh.apk\n"
                    + "• 网关耗时确认 77-160ms，与抓包一致，排除风控挂起\n"
                    + "\n"
                    + "3.3.2  (PATCH · 问题修复)\n"
                    + "• 按真机抓包对齐酷我请求：q 参数不做 URL 编码，+ 与 / 原样发送\n"
                    + "• 酷我网关改为抓包中的 okhttp User-Agent，去掉多余 Referer\n"
                    + "• 音频请求头改为 Icy-MetaData: 1 + Dalvik UA，与真实客户端一致\n"
                    + "\n"
                    + "3.3.1  (PATCH · 问题修复)\n"
                    + "• 修复酷我网关返回 404：加密参数改为参考实现的字段与顺序\n"
                    + "• 酷我请求超时收紧到 3 秒，网关拒绝时立即放弃，不再逐级试音质\n"
                    + "• 音频质量改为 128k 优先，链路日志补充分阶段耗时\n"
                    + "\n"
                    + "3.3.0  (MINOR · 功能新增)\n"
                    + "• 新增酷我音源：KuwoDES 加密解析（nmobi 网关），直接取得 m4a 直链\n"
                    + "• 酷我设为首选音源并参与并发竞速，其余音源保留为降级兜底\n"
                    + "• 播放请求统一携带安卓客户端身份与 Icy-Metadata 请求头\n"
                    + "• 直链过期或解析失败时自动重试一次，并在播放页弹出提示\n"
                    + "\n"
                    + "3.2.0  (MINOR · 功能新增)\n"
                    + "• 「精选歌单」栏目重构为「我的歌单」：改为纯本地功能，不再请求任何歌单接口\n"
                    + "• 固定首项「我喜欢的音乐」，实时读取本机红心收藏\n"
                    + "• 新增悬浮「新建歌单」按钮，输入名称即创建并保存在本机\n"
                    + "• 本地歌单详情页：展示曲目、支持逐首播放与播放全部，可删除歌单\n"
                    + "• 搜索结果长按可加入本地歌单，长按歌曲可从歌单中移除\n"
                    + "• 热门歌手扩充到 24 位，每位使用独立的真实头像 URL\n"
                    + "\n"
                    + "3.1.2  (PATCH · 问题修复)\n"
                    + "• 修复搜索页胶囊标签点击无反应（搜索状态锁未释放导致静默返回）\n"
                    + "• 精选歌单改为真实歌曲数据，不再出现 0 首与灰色占位\n"
                    + "• 热门歌手改用各歌手真实封面，修复所有头像重复同一张图\n"
                    + "• 分类曲风改为三列均匀铺满，修复全部挤在左侧的布局塌陷\n"
                    + "\n"
                    + "3.1.1  (PATCH · 问题修复)\n"
                    + "• 彻底修复“有数量没列表”：适配器刷新时与自身列表互相清空\n"
                    + "• 搜索结果、榜单详情、最近播放三处列表全部恢复正常渲染\n"
                    + "• 搜索时折叠推荐面板，避免挤压结果列表高度\n"
                    + "\n"
                    + "3.1.0  (MINOR · 功能新增)\n"
                    + "• 顶部导航扩充为五个栏目：推荐 / 排行榜 / 精选歌单 / 热门歌手 / 分类曲风\n"
                    + "• 推荐页：横滑 Banner + 每日 30 首 + 猜你喜欢\n"
                    + "• 排行榜页：热歌榜、新歌榜、飙升榜，点击进入完整曲目\n"
                    + "• 精选歌单页：学习、助眠、运动等场景歌单，两列网格展示\n"
                    + "• 热门歌手页：歌手网格，点击查看该歌手热门歌曲\n"
                    + "• 分类曲风页：华语、流行、摇滚、民谣、电子等流派筛选\n"
                    + "• 底部导航「收藏」替换为「最近播放」，记录观看历史并支持清空\n"
                    + "• 歌单详情页列表空白问题彻底修复（适配器持有列表引用）\n"
                    + "\n"
                    + "3.0.1  (PATCH · 问题修复)\n"
                    + "• 修复歌单详情页显示曲目数但列表空白（适配器持有副本导致刷新无效）\n"
                    + "• 修复发现页歌单加载过慢与长时间转圈（改为并发请求并加超时兜底）\n"
                    + "• 全局改为深色模式：深色画布、抬升的深灰卡片、浅色文字\n"
                    + "• 版本号改为显示实时构建值\n"
                    + "\n"
                    + "3.0.0  (MAJOR · 不兼容的界面架构重构)\n"
                    + "• 主播放页与歌词页拆分为独立两页，支持左右滑动与点击封面切换\n"
                    + "• 首页重建为信息流：胶囊搜索、分类 Tab、横滑 Banner、歌曲列表\n"
                    + "• 新增固定底部导航（首页 / 发现 / 收藏 / 我的）\n"
                    + "• 新增发现页：接入公开歌单数据，网格展示封面与标题\n"
                    + "• 新增歌词字体切换（霞鹜文楷 GB2312 子集，1.7 MB）\n"
                    + "• 新增红心收藏，持久化保存并与播放页、迷你播放器同步\n"
                    + "• 播放键三态（播放 / 暂停 / 加载），音源解析全程有状态反馈\n"
                    + "• 每首歌的沉浸背景由封面取色并压至极暗，保证不是纯黑\n"
                    + "\n"
                    + "2.0.0  (MINOR · 新增能力)\n"
                    + "• 音源并发竞速：多源同时解析，首个通过 2 秒时长校验的音源立即播放\n"
                    + "• 歌词智能对齐：三维人声起点检测投票，自动修正前奏偏移\n"
                    + "• 全局悬浮迷你播放器\n"
                    + "\n"
                    + "1.1.0  (PATCH · 修复)\n"
                    + "• 修复播放键被压成椭圆\n"
                    + "• 修复未播放歌词对比度过低\n"
                    + "• 修复最后一个音源失败时界面卡在“切换中”\n"
                    + "• 修复并发竞速中的空指针崩溃\n"
                    + "\n"
                    + "1.0.0  首个正式版本\n";

    private static final String LICENSES =
            "LXGW WenKai（霞鹜文楷）\n"
                    + "SIL Open Font License 1.1 · 已裁剪为 GB2312 常用字子集\n"
                    + "\n"
                    + "AndroidX · AppCompat / RecyclerView / ViewPager2 / Palette\n"
                    + "Apache License 2.0\n"
                    + "\n"
                    + "Material Icons\n"
                    + "Apache License 2.0（图标路径数据）\n"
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

        TextView changelog = findViewById(R.id.aboutChangelog);
        changelog.setText(CHANGELOG);

        TextView licenses = findViewById(R.id.aboutLicenses);
        licenses.setText(LICENSES);
    }
}
