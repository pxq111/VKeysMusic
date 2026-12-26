package com.vkeys.music;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 应用内更新：读取 Cloudflare 静态托管的 latest.json，比对 versionCode，
 * 下载 APK 并通过 FileProvider 拉起系统安装器。
 *
 * <p>无第三方依赖：网络走 HttpURLConnection，UI 只用语义色与现有卡片资源，
 * 不碰播放服务 / 播放队列。自动检查每次冷启动都会执行一次，
 * 只要线上有新版本就弹提示；失败静默不打扰；手动检查在「关于」页。</p>
 */
final class Updater {
    private static final String TAG = "VKeysUpdate";

    /** 更新清单主地址：Cloudflare Worker 静态资产。国内部分网络会超时，仅作为来源之一。 */
    static final String MANIFEST_URL =
            "https://vkeys-update.811448323.workers.dev/latest.json";

    /**
     * 清单多来源：workers.dev 在国内经常 DNS 污染 / 连接超时，因此同时尝试 jsDelivr 与
     * GitHub Raw 上的同一份 update-site/latest.json，谁先返回合法清单用谁。
     */
    static final String[] MANIFEST_URLS = {
            // 国内可直连的镜像放前面，workers.dev 放最后（很多网络会 10s 超时）。
            "https://cdn.jsdelivr.net/gh/pxq111/VKeysMusic@main/update-site/latest.json",
            "https://fastly.jsdelivr.net/gh/pxq111/VKeysMusic@main/update-site/latest.json",
            "https://raw.githubusercontent.com/pxq111/VKeysMusic/main/update-site/latest.json",
            "https://gh-proxy.com/https://raw.githubusercontent.com/pxq111/VKeysMusic/main/update-site/latest.json",
            MANIFEST_URL
    };

    private static final String PREFS = "app_update";

    /** 用户去系统设置开权限后返回，超过这个时间还没回来就丢弃待安装状态。 */
    private static final long PENDING_INSTALL_TTL_MS = 10L * 60L * 1000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile boolean checking = false;
    private static volatile boolean downloading = false;
    private static volatile boolean downloadCancelled = false;

    private static volatile Context appContext;

    private static String pendingApkPath;
    private static long pendingApkAt;

    private Updater() {
    }

    /** 线上清单解析结果。 */
    static final class Release {
        final int versionCode;
        final String versionName;
        final String apkUrl;
        final java.util.List<String> apkMirrors;
        final String notes;
        final boolean force;

        Release(int versionCode, String versionName, String apkUrl, String notes, boolean force) {
            this(versionCode, versionName, apkUrl, null, notes, force);
        }

        Release(int versionCode, String versionName, String apkUrl,
                java.util.List<String> apkMirrors, String notes, boolean force) {
            this.versionCode = versionCode;
            this.versionName = versionName == null ? "" : versionName.trim();
            this.apkUrl = apkUrl == null ? "" : apkUrl.trim();
            this.apkMirrors = apkMirrors == null
                    ? new java.util.ArrayList<String>() : apkMirrors;
            this.notes = notes == null ? "" : notes.trim();
            this.force = force;
        }

        boolean isNewerThanInstalled() {
            return versionCode > BuildConfig.VERSION_CODE;
        }
    }

    /** 检查回调：有新版本时 release 非空；已是最新时 release 与 error 都为 null。 */
    interface CheckListener {
        void onResult(Release release, String error);
    }

    // ---------------------------------------------------------------------------
    // 检查
    // ---------------------------------------------------------------------------

    /**
     * 首页每次冷启动都会调用：无条件请求清单，线上有更新的 versionCode 就弹确认卡片。
     * 网络失败、无更新都静默；同一次启动内只跑一个检查线程。
     */
    static void maybeAutoCheck(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        appContext = activity.getApplicationContext();
        if (checking || downloading) return;
        checking = true;
        new Thread(() -> {
            Release release = null;
            try {
                release = fetchLatest();
            } catch (Exception e) {
                Log.w(TAG, "自动检查更新失败: " + e.getMessage());
            } finally {
                checking = false;
            }
            if (release == null || !release.isNewerThanInstalled()) return;
            final Release found = release;
            MAIN.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                promptUpdate(activity, found, false);
            });
        }, "vkeys-update-check").start();
    }

    /** 手动检查（关于页按钮）：始终请求，结果通过回调回到主线程。 */
    static void checkManually(Activity activity, CheckListener listener) {
        checkManually(activity, listener, 0);
    }

    /**
     * 若冷启动自动检查正在跑，手动检查不再直接报「正在检查，请稍候」把按钮晾着，
     * 而是等它结束后自动续查（最多约 10 秒），保证按钮一定会恢复可点。
     */
    private static void checkManually(Activity activity, CheckListener listener, int attempt) {
        if (activity == null || activity.isFinishing()) return;
        appContext = activity.getApplicationContext();
        if (checking && attempt < 20) {
            MAIN.postDelayed(() -> checkManually(activity, listener, attempt + 1), 500L);
            return;
        }
        checking = true;
        new Thread(() -> {
            Release release = null;
            String error = null;
            try {
                release = fetchLatest();
            } catch (Exception e) {
                error = e.getMessage() == null ? "网络异常" : e.getMessage();
            } finally {
                checking = false;
            }
            final Release found = release;
            final String err = error;
            MAIN.post(() -> {
                if (listener != null) {
                    if (err != null) {
                        listener.onResult(null, err);
                    } else if (found != null && found.isNewerThanInstalled()) {
                        listener.onResult(found, null);
                    } else {
                        listener.onResult(null, null);
                    }
                }
                if (err == null && found != null && found.isNewerThanInstalled()
                        && !activity.isFinishing()) {
                    promptUpdate(activity, found, true);
                }
            });
        }, "vkeys-update-check-manual").start();
    }

    /** 拉取并校验 latest.json；任何字段不合法都抛异常，交由调用方走兜底。 */
    static Release fetchLatest() throws Exception {
        return fetchLatest(MANIFEST_URLS);
    }

    /**
     * 并发请求多个清单来源，取「合法且最新」的那份；某个来源连接超时不会拖住其他来源。
     * 全部失败时抛出最后一次错误。
     */
    static Release fetchLatest(String[] urls) throws Exception {
        final java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(
                        Math.max(1, urls == null ? 1 : urls.length));
        final java.util.concurrent.CompletionService<Release> done =
                new java.util.concurrent.ExecutorCompletionService<>(pool);
        final int total = (urls == null ? 0 : urls.length) + 1;
        for (int i = 0; i < urls.length; i++) {
            final String base = urls[i];
            done.submit(() -> fetchOne(base));
        }
        // 额外一路：从 GitHub 最新 tag 拼出「不可变版本号」的 jsDelivr 地址，CDN 缓存立即生效，
        // 不受 @main 分支缓存滞后影响。
        done.submit(Updater::fetchFromLatestTag);
        Release newest = null;
        Exception lastError = null;
        int finished = 0;
        try {
            while (finished < total) {
                java.util.concurrent.Future<Release> future;
                try {
                    future = done.take();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
                finished++;
                try {
                    Release release = future.get();
                    if (release != null && (newest == null
                            || release.versionCode > newest.versionCode)) {
                        newest = release;
                    }
                    if (newest != null && newest.isNewerThanInstalled()) {
                        // 已经拿到比本机新的版本，不必再等其他慢来源。
                        return newest;
                    }
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    lastError = cause instanceof Exception
                            ? (Exception) cause : new Exception(cause.getMessage());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        if (newest != null) return newest;
        throw lastError != null ? lastError : new IOException("所有更新来源都不可用");
    }

    /** 取 GitHub 最新 tag（vX.Y.Z）→ 用该 tag 的 jsDelivr 地址拉清单，永远是最新的且可缓存。 */
    private static Release fetchFromLatestTag() throws Exception {
        java.util.Map<String, String> headers = new java.util.HashMap<>();
        headers.put("Accept", "application/vnd.github+json");
        headers.put("Cache-Control", "no-cache");
        Http.Response response = Http.request(
                "https://api.github.com/repos/pxq111/VKeysMusic/tags?per_page=1",
                null, true, 5000, 6000, 64 * 1024, headers, null);
        if (response.code < 200 || response.code >= 300 || response.body == null) {
            throw new IOException("GitHub tag 查询失败");
        }
        org.json.JSONArray tags = new org.json.JSONArray(response.body);
        if (tags.length() == 0) throw new IOException("没有发布标签");
        String tag = tags.getJSONObject(0).optString("name", "").trim();
        if (!tag.matches("v\\d+\\.\\d+\\.\\d+")) throw new IOException("标签格式异常");
        try {
            return fetchOne("https://fastly.jsdelivr.net/gh/pxq111/VKeysMusic@"
                    + tag + "/update-site/latest.json");
        } catch (Exception e) {
            return fetchOne("https://cdn.jsdelivr.net/gh/pxq111/VKeysMusic@"
                    + tag + "/update-site/latest.json");
        }
    }

    private static Release fetchOne(String base) throws Exception {
        // 带时间戳并显式禁缓存：避免 CDN/Worker 边缘缓存把旧清单（低 versionCode）当成最新。
        String url = base + (base.contains("?") ? "&" : "?") + "t="
                + System.currentTimeMillis();
        java.util.Map<String, String> headers = new java.util.HashMap<>();
        headers.put("Cache-Control", "no-cache");
        headers.put("Pragma", "no-cache");
        Http.Response response = Http.request(url, null, true,
                5000, 6000, 64 * 1024, headers, null);
        if (response.code < 200 || response.code >= 300) {
            throw new IOException("服务器返回 HTTP " + response.code);
        }
        String body = response.body == null ? "" : response.body.trim();
        if (body.isEmpty()) throw new IOException("更新清单为空");
        JSONObject root = new JSONObject(body);
        int code = root.optInt("versionCode", 0);
        String name = root.optString("versionName", "");
        String apkUrl = root.optString("apkUrl", "");
        String notes = root.optString("notes", "");
        boolean force = root.optBoolean("force", false);
        if (code <= 0) throw new IOException("更新清单缺少 versionCode");
        if (!apkUrl.startsWith("https://") && !apkUrl.startsWith("http://")) {
            throw new IOException("更新清单里的下载地址无效");
        }
        java.util.List<String> mirrors = new java.util.ArrayList<>();
        // 优先用「版本 tag 固定」的 jsDelivr 地址：tag 不可变，CDN 缓存即时生效，
        // 不会像 @main 分支那样拿到旧安装包。发版约定 tag = v<versionName>。
        String vName = name.trim();
        if (vName.matches("\\d+\\.\\d+\\.\\d+")) {
            mirrors.add("https://fastly.jsdelivr.net/gh/pxq111/VKeysMusic@v"
                    + vName + "/update-site/app.apk");
            mirrors.add("https://cdn.jsdelivr.net/gh/pxq111/VKeysMusic@v"
                    + vName + "/update-site/app.apk");
        }
        org.json.JSONArray mirrorArray = root.optJSONArray("apkMirrors");
        if (mirrorArray != null) {
            for (int i = 0; i < mirrorArray.length(); i++) {
                String m = mirrorArray.optString(i, "").trim();
                if ((m.startsWith("https://") || m.startsWith("http://"))
                        && !mirrors.contains(m)) mirrors.add(m);
            }
        }
        return new Release(code, name, apkUrl, mirrors, notes, force);
    }

    // ---------------------------------------------------------------------------
    // 提示与下载安装
    // ---------------------------------------------------------------------------

    private static void promptUpdate(Activity activity, Release release, boolean manual) {
        if (activity == null || activity.isFinishing()) return;
        String title = "发现新版本 " + (release.versionName.isEmpty()
                ? String.valueOf(release.versionCode) : release.versionName);
        StringBuilder message = new StringBuilder();
        message.append("当前版本 ").append(BuildConfig.VERSION_NAME)
                .append("（").append(BuildConfig.VERSION_CODE).append("）→ 新版本 ")
                .append(release.versionCode).append("\n");
        if (!release.notes.isEmpty()) message.append(release.notes);
        String positive = "立即更新";
        AppDialog.confirm(activity, title, message.toString(), positive,
                () -> startDownload(activity, release));
    }

    private static void startDownload(Activity activity, Release release) {
        if (activity == null || activity.isFinishing()) return;
        if (downloading) {
            toast(activity, "正在下载更新，请稍候");
            return;
        }
        downloading = true;
        downloadCancelled = false;

        final Dialog dialog = buildProgressDialog(activity);
        final TextView status = (TextView) dialog.findViewById(android.R.id.message);
        final ProgressBar bar = (ProgressBar) dialog.findViewById(android.R.id.progress);
        dialog.setOnCancelListener(d -> downloadCancelled = true);
        dialog.show();

        final File dir = new File(activity.getExternalFilesDir(null), "update");
        final String safeName = "VKeysMusic-" + (release.versionName.isEmpty()
                ? String.valueOf(release.versionCode) : release.versionName) + ".apk";
        final Context app = activity.getApplicationContext();
        new Thread(() -> {
            File apk = null;
            String error = null;
            HttpURLConnection conn = null;
            try {
                if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建下载目录");
                File part = new File(dir, safeName + ".part");
                // 先试清单里的主地址，失败再逐个试镜像（jsDelivr / GitHub Raw 等）。
                java.util.List<String> candidates = new java.util.ArrayList<>();
                // 镜像（版本 tag 固定的 jsDelivr 优先）放前面，workers.dev 主地址放最后兜底。
                candidates.addAll(release.apkMirrors);
                if (!release.apkUrl.isEmpty() && !candidates.contains(release.apkUrl)) {
                    candidates.add(release.apkUrl);
                }
                Exception lastFailure = null;
                for (String downloadUrl : candidates) {
                    if (downloadCancelled) break;
                    if (conn != null) {
                        conn.disconnect();
                        conn = null;
                    }
                    try {
                        conn = (HttpURLConnection) new URL(downloadUrl).openConnection();
                        conn.setConnectTimeout(8000);
                        conn.setReadTimeout(20000);
                        conn.setInstanceFollowRedirects(true);
                        conn.setRequestProperty("User-Agent", Http.UA);
                        conn.setRequestProperty("Accept", "*/*");
                        conn.setRequestProperty("Accept-Encoding", "identity");
                        int code = conn.getResponseCode();
                        if (code < 200 || code >= 300) {
                            throw new IOException("下载失败 HTTP " + code);
                        }
                        long total = conn.getContentLengthLong();
                        try (InputStream in = conn.getInputStream();
                             FileOutputStream out = new FileOutputStream(part)) {
                            byte[] buf = new byte[16 * 1024];
                            long done = 0L;
                            int lastPercent = -1;
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                if (downloadCancelled) break;
                                out.write(buf, 0, n);
                                done += n;
                                if (total > 0) {
                                    int percent = (int) (done * 100 / total);
                                    if (percent != lastPercent) {
                                        lastPercent = percent;
                                        final int p = percent;
                                        MAIN.post(() -> {
                                            bar.setProgress(p);
                                            status.setText("正在下载 " + p + "%");
                                        });
                                    }
                                }
                            }
                            out.flush();
                            if (downloadCancelled) {
                                //noinspection ResultOfMethodCallIgnored
                                part.delete();
                                MAIN.post(dialog::dismiss);
                                return;
                            }
                            if (total > 0 && done != total) {
                                //noinspection ResultOfMethodCallIgnored
                                part.delete();
                                throw new IOException("下载不完整");
                            }
                        }
                        // 简单校验：APK 是 ZIP，开头必须是 PK，避免把错误页当安装包。
                        if (!looksLikeApk(part)) {
                            //noinspection ResultOfMethodCallIgnored
                            part.delete();
                            throw new IOException("下载的文件不是有效 APK");
                        }
                        // 镜像可能还缓存着旧安装包：校验 versionCode，不符就换下一个镜像。
                        int downloadedCode = apkVersionCode(part);
                        if (downloadedCode > 0 && downloadedCode != release.versionCode) {
                            //noinspection ResultOfMethodCallIgnored
                            part.delete();
                            throw new IOException("镜像上的安装包版本不符（" + downloadedCode + "）");
                        }
                        apk = new File(dir, safeName);
                        if (apk.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            apk.delete();
                        }
                        if (!part.renameTo(apk)) {
                            //noinspection ResultOfMethodCallIgnored
                            part.delete();
                            throw new IOException("保存安装包失败");
                        }
                        lastFailure = null;
                        break;
                    } catch (Exception e) {
                        lastFailure = e;
                        Log.w(TAG, "从 " + downloadUrl + " 下载失败: " + e.getMessage());
                        if (downloadCancelled) break;
                    }
                }
                if (apk == null && lastFailure != null) throw lastFailure;
            } catch (Exception e) {
                error = e.getMessage() == null ? "下载失败" : e.getMessage();
                Log.w(TAG, "下载更新失败: " + error);
            } finally {
                if (conn != null) conn.disconnect();
                downloading = false;
            }
            final File doneApk = apk;
            final String err = error;
            MAIN.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (dialog.isShowing()) dialog.dismiss();
                if (downloadCancelled) {
                    toast(activity, "已取消下载");
                    return;
                }
                if (err != null || doneApk == null) {
                    AppDialog.info(activity, "更新失败",
                            (err == null ? "下载失败" : err) + "\n请检查网络后重试。", null);
                    return;
                }
                toast(activity, "下载完成，准备安装");
                installApk(activity, doneApk);
            });
        }, "vkeys-update-download").start();
    }

    private static int apkVersionCode(File file) {
        try {
            android.content.pm.PackageInfo info = appContext == null ? null
                    : appContext.getPackageManager().getPackageArchiveInfo(
                            file.getAbsolutePath(), 0);
            return info == null ? 0 : info.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private static boolean looksLikeApk(File file) {
        try (InputStream in = new java.io.FileInputStream(file)) {
            int a = in.read();
            int b = in.read();
            return a == 'P' && b == 'K';
        } catch (IOException e) {
            return false;
        }
    }

    /** 拉起系统安装器；Android 8+ 若尚未授予「安装未知应用」权限，先跳设置并在返回后继续。 */
    static void installApk(Activity activity, File apk) {
        if (activity == null || activity.isFinishing() || apk == null || !apk.exists()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            pendingApkPath = apk.getAbsolutePath();
            pendingApkAt = System.currentTimeMillis();
            toast(activity, "请允许安装未知应用，返回后自动继续安装");
            try {
                Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(settings);
            } catch (Exception e) {
                pendingApkPath = null;
                Log.w(TAG, "无法打开未知来源设置: " + e.getMessage());
                AppDialog.info(activity, "需要安装权限",
                        "请在系统设置中允许本应用安装未知应用，再回到「关于」页点检查更新。", null);
            }
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".fileprovider", apk);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(install);
        } catch (Exception e) {
            Log.w(TAG, "拉起安装器失败: " + e.getMessage());
            AppDialog.info(activity, "无法拉起安装",
                    "安装包已下载到：\n" + apk.getAbsolutePath()
                            + "\n可手动用文件管理器打开安装。", null);
        }
    }

    /** 用户从「安装未知应用」设置页返回时调用：权限已给就直接继续安装。 */
    static void resumePendingInstall(Activity activity) {
        if (activity == null || pendingApkPath == null) return;
        if (System.currentTimeMillis() - pendingApkAt > PENDING_INSTALL_TTL_MS) {
            pendingApkPath = null;
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            return;
        }
        String path = pendingApkPath;
        pendingApkPath = null;
        File apk = new File(path);
        if (apk.exists()) installApk(activity, apk);
    }

    // ---------------------------------------------------------------------------
    // 小工具
    // ---------------------------------------------------------------------------

    private static Dialog buildProgressDialog(Activity activity) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(activity, 18);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(activity);
        title.setText("正在下载更新");
        title.setTextColor(activity.getColor(R.color.text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        root.addView(title);

        TextView status = new TextView(activity);
        status.setId(android.R.id.message);
        status.setText("正在连接服务器…");
        status.setTextColor(activity.getColor(R.color.text_secondary));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(activity, 8);
        root.addView(status, statusParams);

        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setId(android.R.id.progress);
        bar.setMax(100);
        bar.setProgress(0);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 6));
        barParams.topMargin = dp(activity, 14);
        root.addView(bar, barParams);

        TextView cancel = new TextView(activity);
        cancel.setText("取消下载");
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextColor(activity.getColor(R.color.text_secondary));
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cancel.setPadding(0, dp(activity, 14), 0, dp(activity, 4));
        cancel.setOnClickListener(v -> {
            downloadCancelled = true;
            dialog.dismiss();
        });
        root.addView(cancel);

        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.86f);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            params.gravity = Gravity.CENTER;
            params.dimAmount = 0.62f;
            window.setAttributes(params);
        }
        return dialog;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void toast(Context context, String text) {
        Toast.makeText(context.getApplicationContext(), text, Toast.LENGTH_SHORT).show();
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}