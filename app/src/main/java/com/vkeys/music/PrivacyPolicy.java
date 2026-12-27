package com.vkeys.music;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 隐私政策状态与首次启动「个人信息保护指引」弹窗。
 *
 * <p>首次启动（未同意前）不执行任何联网预加载、Cookie 同步或诊断日志落盘；用户选择同意后
 * 才初始化网络预热。不同意则二次确认退出应用。</p>
 */
final class PrivacyPolicy {
    static final String PREFS = "privacy_prefs";
    private static final String KEY_AGREED = "agreed_v1";
    private static final String KEY_TIME = "agreed_time_v1";

    private PrivacyPolicy() {
    }

    static boolean isAgreed(Context context) {
        if (context == null) return false;
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_AGREED, false);
    }

    static void agree(Context context) {
        if (context == null) return;
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_AGREED, true)
                .putLong(KEY_TIME, System.currentTimeMillis())
                .apply();
        DiagLog.init(context.getApplicationContext());
    }

    static void revoke(Context context) {
        if (context == null) return;
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_AGREED, false)
                .remove(KEY_TIME)
                .apply();
    }

    static String statusText(Context context) {
        if (!isAgreed(context)) return "当前状态：未同意隐私政策";
        long t = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_TIME, 0L);
        String when = t > 0 ? new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(t)) : "";
        return "当前状态：已同意隐私政策（" + when + "）";
    }

    static final String SUMMARY =
            "感谢你使用 VKeys 音乐。我们坚持「本地优先、最小必要」的原则，并据此制定《隐私政策》。在使用前，请重点了解：\n\n"
                    + "1. 数据本地存储：你的自建歌单、红心收藏、播放历史、外观与音效设置，均只保存在本机，不会上传至我们的服务器。\n\n"
                    + "2. 平台账号授权：当你主动授权 QQ 音乐、网易云音乐或 B 站时，Cookie 与昵称头像仅保存在本机，并直接用于向对应平台请求音乐服务。\n\n"
                    + "3. 联网与第三方接口：搜索、播放、歌词、封面与检查更新需要访问第三方音乐接口、CDN 及 GitHub/镜像站。使用 AI 推荐时相关内容会交由对应 AI 服务处理。\n\n"
                    + "4. 系统权限：网络访问、后台播放与通知、悬浮窗桌面歌词（需手动开启）、本地音乐读取（需授权）等，均对应具体功能，可随时在系统设置中关闭。\n\n"
                    + "5. 你的权利：可随时清除缓存、取消平台授权、查看或导出脱敏诊断日志，或在「我的 → 隐私政策」中撤回同意。撤回后应用将退出并停止处理你的信息。";

    static final String FULL_TEXT =
            "《VKeys 音乐 隐私政策》\n"
                    + "更新与生效日期：2026 年 12 月 27 日\n\n"
                    + "一、适用范围与基本原则\n"
                    + "1.1 本政策适用于 VKeys 音乐（以下简称“本应用”）向你提供的音乐播放、本地曲库管理、歌词显示、歌单导入、AI 辅助推荐及应用内更新等服务。\n"
                    + "1.2 本应用遵循合法、正当、必要和诚信原则，坚持本地存储优先：除完成你主动触发的功能所必需外，不收集、不上传你的个人信息。\n"
                    + "1.3 本应用无开屏商业广告、无信息流追踪广告、无第三方广告归因 SDK。\n\n"
                    + "二、信息存储与使用范围\n"
                    + "2.1 本地用户数据：你在使用中产生的自建歌单、红心收藏、最近播放记录、搜索历史、歌词偏移量、均衡器/音频增强参数、主题色与字体偏好、应用内下载记录等，全部保存在本机应用私有存储中。\n"
                    + "2.2 平台账号凭证（Cookie）：你在「平台账号授权」页面登录第三方音乐平台时，本应用通过系统 WebView 获取对应域名的登录 Cookie（如网易云 MUSIC_U、B 站 SESSDATA、QQ 音乐 qqmusic_key 等）并过滤后保存在本机私有目录，仅用于向你已授权的平台接口发起请求（如获取用户资料、收藏夹列表或播放链接）。我们不会将这些 Cookie 发送给上述平台以外的任何服务器。\n"
                    + "2.3 账号昵称与头像：为在「我的」页面展示已连接账号状态，我们会向对应平台请求你的公开昵称与头像 URL 并缓存在本机。\n"
                    + "2.4 本地诊断日志：为便于排查播放失败与闪退问题，本应用会在本机记录最近切歌信息、音源请求失败原因（URL 参数自动省略）及崩溃异常堆栈（自动过滤 Cookie/Token）。这些日志不会自动上传，只有你主动点击「关于 → 导出诊断日志」并自行分享后才会离开你的设备。\n\n"
                    + "三、第三方服务与网络请求说明\n"
                    + "3.1 音乐内容与接口服务：本应用曲库与播放流来自第三方公开网络渠道（包括但不限于 QQ 音乐、酷我音乐、酷狗音乐、网易云音乐、哔哩哔哩及其 CDN）。向上述平台发起搜索或拉流请求时，第三方服务器会按其自身隐私政策接收你的 IP 地址、请求参数及必要的 Cookie 信息。\n"
                    + "3.2 应用更新服务：检查更新与下载安装包会访问 GitHub、jsDelivr 及第三方网络加速镜像，仅传输标准 HTTP 请求所需信息。\n"
                    + "3.3 AI 辅助功能：当你主动使用 AI 推荐、AI 对话或豆包相关辅助功能时，为实现功能会将你的口味偏好描述或对话内容发送至对应的第三方 AI 服务处理。请避免在对话中输入密码、身份证等敏感个人信息。\n"
                    + "3.4 歌词翻译服务：当歌曲包含外文歌词且无官方译文时，本应用会将歌词文本发送至免登录翻译接口（如 MyMemory 等）获取中文译文，不会附带你的身份信息。\n\n"
                    + "四、系统权限申请与用途\n"
                    + "4.1 网络访问（INTERNET）与网络状态（ACCESS_NETWORK_STATE）：用于在线搜索、播放流加载、歌词/封面下载、账号授权及版本更新。\n"
                    + "4.2 后台播放与防休眠（FOREGROUND_SERVICE、FOREGROUND_SERVICE_MEDIA_PLAYBACK、WAKE_LOCK）：用于切到后台或锁屏时持续播放音乐，避免被系统休眠中断。\n"
                    + "4.3 通知权限（POST_NOTIFICATIONS）：用于显示前台播放控制栏、后台更新下载进度与完成提醒（Android 13 及以上需你授权，可在系统设置关闭）。\n"
                    + "4.4 悬浮窗权限（SYSTEM_ALERT_WINDOW）：仅当你主动开启「桌面歌词」时用于在其他应用上方显示歌词浮窗，可随时关闭。\n"
                    + "4.5 本地媒体读取权限（READ_MEDIA_AUDIO）与旧版存储权限（WRITE_EXTERNAL_STORAGE，仅限 Android 9 及以下）：用于扫描本机音频文件并提供「本地音乐」功能、保存你主动下载的歌曲与歌词海报。Android 10 及以上下载文件通过系统媒体库写入公共下载目录，无需存储权限。\n"
                    + "4.6 安装未知应用权限（REQUEST_INSTALL_PACKAGES）：仅当你主动下载并点击安装新版本时，用于调起系统安装器；每次安装均需你在系统界面确认。\n"
                    + "4.7 所有上述权限均不用于读取通讯录、短信、通话记录、精确位置或麦克风录音。\n\n"
                    + "五、数据保留、清除与安全\n"
                    + "5.1 本地数据在你使用期间保留。你可以随时通过以下方式管理：\n"
                    + "    （1）我的 → 缓存管理：清除音频与封面缓存；\n"
                    + "    （2）我的 → 平台账号授权：清除或重新授权平台 Cookie（或在我方的界面卸载前清除）；\n"
                    + "    （3）系统设置 → 应用管理 → VKeys 音乐 → 存储：清除全部应用数据或卸载应用，所有本地配置、歌单、Cookie 与日志将被彻底删除。\n"
                    + "5.2 你的下载歌曲与海报保存在公共媒体目录，卸载应用不会自动删除这些文件，可由你在文件管理器或相册中自行删除。\n\n"
                    + "六、你的权利\n"
                    + "6.1 知情权与访问权：你可以随时查阅本政策全文，查看本机保存的歌单、记录与授权状态。\n"
                    + "6.2 删除权与选择权：你可以随时删除本地数据、取消第三方平台授权，或通过系统设置清除应用数据、卸载应用彻底删除本地全部记录。首次启动若你选择「不同意」，应用将直接退出，在你重新打开并同意前不会发起网络预加载。\n\n"
                    + "七、未成年人保护\n"
                    + "本应用面向广大音乐爱好者，不主动收集任何用户的实名身份信息。若你是未满 14 周岁的未成年人，请在监护人陪同与指导下阅读本政策并使用本应用。\n\n"
                    + "八、版权与使用边界说明\n"
                    + "本应用内展示或播放的第三方音乐作品版权归原著作权人及唱片公司所有，仅供个人学习与欣赏交流。请尊重知识产权，支持正版音乐。\n\n"
                    + "九、政策更新与联系我们\n"
                    + "当本政策发生重大变更时，我们会在应用内重新提示你阅读。如你对本政策有任何疑问、意见或建议，欢迎加入官方 QQ 群 1141702161 与我们联系。\n";

    /** 构造首次启动隐私弹窗（非阻塞式构建，调用方负责 show() 与保存引用）。 */
    static Dialog buildConsentDialog(final Activity activity, final Runnable onAgree) {
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(activity, 20);
        root.setPadding(pad, dp(activity, 20), pad, dp(activity, 12));

        TextView title = new TextView(activity);
        title.setText("个人信息保护指引");
        title.setTextColor(activity.getColor(R.color.text_primary));
        title.setTextSize(19);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(title);

        TextView sub = new TextView(activity);
        sub.setText("请在使用前阅读并了解我们的隐私保护规则");
        sub.setTextColor(activity.getColor(R.color.text_muted));
        sub.setTextSize(12);
        sub.setGravity(Gravity.CENTER_HORIZONTAL);
        sub.setPadding(0, dp(activity, 4), 0, dp(activity, 12));
        root.addView(sub);

        ScrollView scroll = new ScrollView(activity);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        TextView body = new TextView(activity);
        body.setText(SUMMARY);
        body.setTextColor(activity.getColor(R.color.text_secondary));
        body.setTextSize(13.5f);
        body.setLineSpacing(0f, 1.35f);
        scroll.addView(body);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 270));
        root.addView(scroll, slp);

        TextView fullLink = new TextView(activity);
        fullLink.setText("查看完整《隐私政策》全文 ›");
        fullLink.setTextColor(ThemeColors.accent(activity));
        fullLink.setTextSize(13);
        fullLink.setPadding(0, dp(activity, 12), 0, dp(activity, 12));
        fullLink.setOnClickListener(v -> activity.startActivityForResult(
                new Intent(activity, PrivacyActivity.class), 7001));
        root.addView(fullLink);

        LinearLayout btns = new LinearLayout(activity);
        btns.setOrientation(LinearLayout.HORIZONTAL);

        TextView no = new TextView(activity);
        no.setText("不同意");
        no.setGravity(Gravity.CENTER);
        no.setTextSize(14);
        no.setTextColor(activity.getColor(R.color.text_secondary));
        no.setBackgroundResource(R.drawable.bg_button_ghost);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, dp(activity, 46), 1f);
        nlp.rightMargin = dp(activity, 10);
        no.setLayoutParams(nlp);
        no.setOnClickListener(v -> AppDialog.confirm(activity, "确定不同意并退出吗？",
                "不同意《隐私政策》将无法使用本应用的功能。我们会尊重你的选择，退出后不会收集或发送任何信息。",
                "退出应用", () -> {
                    revoke(activity);
                    dialog.dismiss();
                    exitApp(activity);
                }));
        btns.addView(no);

        TextView yes = new TextView(activity);
        yes.setText("同意并继续");
        yes.setGravity(Gravity.CENTER);
        yes.setTextSize(14);
        yes.setTextColor(Color.WHITE);
        yes.setBackgroundResource(R.drawable.bg_button_primary);
        yes.setLayoutParams(new LinearLayout.LayoutParams(0, dp(activity, 46), 1f));
        yes.setOnClickListener(v -> {
            agree(activity);
            dialog.dismiss();
            if (onAgree != null) onAgree.run();
        });
        btns.addView(yes);
        root.addView(btns);

        dialog.setContentView(root);
        styleWindow(dialog, activity);
        return dialog;
    }

    static void styleWindow(Dialog dialog, Activity activity) {
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.88f);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.CENTER;
            lp.dimAmount = 0.65f;
            w.setAttributes(lp);
        }
    }

    static void exitApp(Activity activity) {
        try {
            activity.finishAffinity();
        } catch (Exception ignored) {
        }
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
