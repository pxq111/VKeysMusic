package com.vkeys.music;

import android.app.Activity;
import android.app.Dialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 应用内更新：多来源并发拉取 latest.json → 比对 versionCode → 多镜像并发竞速下载 APK →
 * 校验版本后通过 FileProvider 拉起系统安装器。
 *
 * <p>国内网络对 workers.dev / raw.githubusercontent 等域名时通时不通，所以这里所有网络步骤都是
 * 「多线路并发、先到先用」：清单同时问 GitHub 代理、jsDelivr（多节点）、GitHub API tag 固定地址、
 * workers.dev；下载同时连多个镜像（按版本 tag 固定的 jsDelivr 节点 + GitHub 代理 + workers.dev），
 * 谁先吐出数据谁负责下载，其余立即关闭。下载可转后台继续，完成后通知栏点击安装。</p>
 */
final class Updater {
    private static final String TAG = "VKeysUpdate";

    /** 旧的主地址：Cloudflare Worker 静态资产，仅作最后兜底。 */
    static final String MANEST_WORKER =
            "https://vkeys-update.811448323.workers.dev/latest.json";
    static final String MANIFEST_URL = MANEST_WORKER;

    private static final String RAW_MAIN =
            "https://raw.githubusercontent.com/pxq111/VKeysMusic/main/update-site/";
    private static final String JSD_FASTLY = "https://fastly.jsdelivr.net/gh/pxq111/VKeysMusic@";
    private static final String JSD_CDN = "https://cdn.jsdelivr.net/gh/pxq111/VKeysMusic@";
    private static final String JSD_GCORE = "https://gcore.jsdelivr.net/gh/pxq111/VKeysMusic@";
    private static final String JSD_CF = "https://testingcf.jsdelivr.net/gh/pxq111/VKeysMusic@";
    private static final String JSD_CN = "https://jsd.onmicrosoft.cn/gh/pxq111/VKeysMusic@";
    private static final String GH_PROXY_NET = "https://ghproxy.net/";
    private static final String GH_PROXY_COM = "https://gh-proxy.com/";

    /** 清单来源：国内可达的 GitHub 代理 / jsDelivr 节点在前，workers.dev 最后。 */
    static final String[] MANIFEST_URLS = {
            GH_PROXY_NET + RAW_MAIN + "latest.json",
            GH_PROXY_COM + RAW_MAIN + "latest.json",
            RAW_MAIN + "latest.json",
            JSD_FASTLY + "main/update-site/latest.json",
            JSD_GCORE + "main/update-site/latest.json",
            JSD_CF + "main/update-site/latest.json",
            JSD_CN + "main/update-site/latest.json",
            JSD_CDN + "main/update-site/latest.json",
            MANIFEST_URL
    };

    private static final String PREFS = "app_update";
    private static final String CHANNEL_ID = "vkeys_update";
    private static final int NOTIFY_ID = 0x5650;

    /** 用户去系统设置开权限后返回，超过这个时间还没回来就丢弃待安装状态。 */
    private static final long PENDING_INSTALL_TTL_MS = 10L * 60L * 1000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile boolean checking = false;
    private static volatile boolean downloading = false;
    private static volatile boolean downloadCancelled = false;
    private static volatile boolean downloadBackground = false;
    private static volatile int downloadPercent = 0;
    private static volatile String downloadStatus = "";
    private static volatile WeakReference<Dialog> progressDialog = new WeakReference<>(null);
    private static volatile TextView progressStatusView;
    private static volatile ProgressBar progressBarView;
    private static volatile Release downloadingRelease;
    private static volatile Context appContext;
    private static volatile WeakReference<Activity> foreground = new WeakReference<>(null);

    private static String pendingApkPath;
    private static long pendingApkAt;
    /** 后台下载完成后待安装的 APK；下次回到页面或点通知即安装。 */
    private static volatile String readyApkPath;
    /** 最近一次手动检查看到的线上最高版本（供界面提示“本地高于线上”等说明）。 */
    private static volatile String lastRemoteLabel = "";

    private Updater() {
    }

    /** 由 VKeysApp 的 Activity 生命周期回调维护，用于判断当前有没有前台页面。 */
    static void onActivityResumed(Activity activity) {
        foreground = new WeakReference<>(activity);
    }

    static void onActivityPaused(Activity activity) {
        Activity current = foreground.get();
        if (current == activity) foreground = new WeakReference<>(null);
    }

    /** 线上清单解析结果。 */
    static final class Release {
        final int versionCode;
        final String versionName;
        final String apkUrl;
        final List<String> apkMirrors;
        final String notes;
        final boolean force;

        Release(int versionCode, String versionName, String apkUrl, String notes, boolean force) {
            this(versionCode, versionName, apkUrl, null, notes, force);
        }

        Release(int versionCode, String versionName, String apkUrl,
                List<String> apkMirrors, String notes, boolean force) {
            this.versionCode = versionCode;
            this.versionName = versionName == null ? "" : versionName.trim();
            this.apkUrl = apkUrl == null ? "" : apkUrl.trim();
            this.apkMirrors = apkMirrors == null ? new ArrayList<String>() : apkMirrors;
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

    /** 首页每次冷启动调用：有新版本就弹确认，失败静默。 */
    static void maybeAutoCheck(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        appContext = activity.getApplicationContext();
        if (checking || downloading) return;
        checking = true;
        new Thread(() -> {
            Release release = null;
            try {
                release = fetchLatest(MANIFEST_URLS, 8000L);
            } catch (Exception e) {
                Log.w(TAG, "自动检查更新失败: " + e.getMessage());
            } finally {
                checking = false;
            }
            if (release == null || !release.isNewerThanInstalled()) return;
            final Release found = release;
            MAIN.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (downloading) return;
                promptUpdate(activity, found, false);
            });
        }, "vkeys-update-check").start();
    }

    /** 手动检查（关于页按钮）：始终请求，结果通过回调回到主线程。 */
    static void checkManually(Activity activity, CheckListener listener) {
        checkManually(activity, listener, 0);
    }

    /** 界面「检查更新」统一入口：保证无论最新、本地更高或网络失败都有明确弹窗，绝不静默无反馈。 */
    static void checkFromUi(final Activity activity, final TextView statusView) {
        if (activity == null || activity.isFinishing()) return;
        if (isDownloading()) {
            showProgress(activity);
            return;
        }
        final String oldText = statusView != null ? statusView.getText().toString() : "";
        final String restoreText = statusView != null
                ? statusView.getTag() != null ? String.valueOf(statusView.getTag()) : BuildConfig.VERSION_NAME
                : "";
        if (statusView != null) {
            statusView.setText("正在检查…");
        }
        checkManually(activity, (release, error) -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (statusView != null) statusView.setText(restoreText.isEmpty() ? oldText : restoreText);
            if (release != null && release.isNewerThanInstalled()) {
                // 有新版：由 checkManually 统一弹出 promptUpdate，避免重复弹窗。
                return;
            }
            if (error != null) {
                AppDialog.info(activity, "检查更新未完成",
                        "暂时无法获取更新清单：" + error + "\n请稍后重试，或切换网络后再试。", null);
                return;
            }
            int localCode = BuildConfig.VERSION_CODE;
            String tip = "当前版本 " + BuildConfig.VERSION_NAME
                    + "（versionCode " + localCode + "）已是最新版本。";
            if (!lastRemoteLabel.isEmpty()) {
                tip += "\n线上最高版本：" + lastRemoteLabel + "。";
            }
            AppDialog.info(activity, "已是最新版本", tip, null);
        });
    }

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
                if (downloading) {
                    // 已有下载在跑：直接展示当前下载进度，而不是再弹一次「立即更新」。
                    showProgress(activity);
                    return;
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
     * 并发请求多个清单来源，取「合法且最新」的那份；某个来源超时不会拖住其他来源。
     * 全部失败时抛出最后一次错误。
     */
    static Release fetchLatest(String[] urls) throws Exception {
        return fetchLatest(urls, 0L);
    }

    static Release fetchLatest(String[] urls, long maxWaitMs) throws Exception {
        final long deadline = maxWaitMs > 0L ? System.currentTimeMillis() + maxWaitMs : 0L;
        final int urlCount = urls == null ? 0 : urls.length;
        final ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, urlCount + 1));
        final CompletionService<Release> done = new ExecutorCompletionService<>(pool);
        final int total = urlCount + 1;
        for (int i = 0; i < urlCount; i++) {
            final String base = urls[i];
            done.submit(() -> fetchOne(base));
        }
        // 额外一路：GitHub 最新 tag（vX.Y.Z）→ jsDelivr 不可变地址，CDN 缓存即时生效。
        done.submit(Updater::fetchFromLatestTag);
        Release newest = null;
        Exception lastError = null;
        int finished = 0;
        try {
            while (finished < total) {
                Future<Release> future;
                try {
                    if (deadline > 0L) {
                        long remain = deadline - System.currentTimeMillis();
                        if (remain <= 0L) break;
                        future = done.poll(Math.min(remain, 1500L),
                                java.util.concurrent.TimeUnit.MILLISECONDS);
                    } else {
                        future = done.poll(30L, java.util.concurrent.TimeUnit.SECONDS);
                        if (future == null) future = done.take();
                    }
                    if (future == null) continue;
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
                        // 已拿到比本机新的版本，不必再等慢来源。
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
        if (newest != null) {
            lastRemoteLabel = (newest.versionName == null || newest.versionName.isEmpty()
                    ? String.valueOf(newest.versionCode) : newest.versionName)
                    + "（versionCode " + newest.versionCode + "）";
            return newest;
        }
        throw lastError != null ? lastError : new IOException("所有更新来源都不可用");
    }

    /** 取 GitHub 最新 tag → 用该 tag 的 jsDelivr 地址拉清单。 */
    private static Release fetchFromLatestTag() throws Exception {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/vnd.github+json");
        headers.put("Cache-Control", "no-cache");
        Http.Response response = Http.request(
                "https://api.github.com/repos/pxq111/VKeysMusic/tags?per_page=1",
                null, true, 4000, 4000, 64 * 1024, headers, null);
        if (response.code < 200 || response.code >= 300 || response.body == null) {
            throw new IOException("GitHub tag 查询失败");
        }
        JSONArray tags = new JSONArray(response.body);
        if (tags.length() == 0) throw new IOException("没有发布标签");
        String tag = tags.getJSONObject(0).optString("name", "").trim();
        if (!tag.matches("v\\d+\\.\\d+\\.\\d+")) throw new IOException("标签格式异常");
        Exception last = null;
        for (String base : new String[]{
                JSD_FASTLY + tag + "/update-site/latest.json",
                JSD_CN + tag + "/update-site/latest.json",
                JSD_CF + tag + "/update-site/latest.json"}) {
            try {
                return fetchOne(base);
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("镜像拉取失败");
    }

    private static Release fetchOne(String base) throws Exception {
        String url = base + (base.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis();
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-cache");
        headers.put("Pragma", "no-cache");
        Http.Response response = Http.request(url, null, true,
                4000, 4000, 64 * 1024, headers, null);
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
        List<String> mirrors = buildApkMirrors(name, root.optJSONArray("apkMirrors"));
        return new Release(code, name, apkUrl, mirrors, notes, force);
    }

    /**
     * 下载候选地址：按版本号固定的 jsDelivr 各节点 + GitHub 代理 + Raw + 清单里的镜像 + 主地址。
     * tag 不可变，CDN 缓存即时生效；即使某个镜像缓存了旧包，下载后的 versionCode 校验也会拦下。
     */
    private static List<String> buildApkMirrors(String versionName, JSONArray extra) {
        List<String> mirrors = new ArrayList<>();
        String v = versionName == null ? "" : versionName.trim();
        if (v.matches("\\d+\\.\\d+\\.\\d+")) {
            String tag = "v" + v;
            mirrors.add(JSD_FASTLY + tag + "/update-site/app.apk");
            mirrors.add(JSD_CN + tag + "/update-site/app.apk");
            mirrors.add(JSD_GCORE + tag + "/update-site/app.apk");
            mirrors.add(JSD_CF + tag + "/update-site/app.apk");
            mirrors.add(JSD_CDN + tag + "/update-site/app.apk");
        }
        mirrors.add(GH_PROXY_NET + RAW_MAIN + "app.apk");
        mirrors.add(GH_PROXY_COM + RAW_MAIN + "app.apk");
        mirrors.add(RAW_MAIN + "app.apk");
        if (extra != null) {
            for (int i = 0; i < extra.length(); i++) {
                String m = extra.optString(i, "").trim();
                if ((m.startsWith("https://") || m.startsWith("http://")) && !mirrors.contains(m)) {
                    mirrors.add(m);
                }
            }
        }
        return mirrors;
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
        AppDialog.confirm(activity, title, message.toString(), "立即更新",
                () -> startDownload(activity, release));
    }

    /** 竞速下载的连接结果：已经拿到响应头和第一块数据。 */
    private static final class Race {
        final String url;
        final HttpURLConnection conn;
        final InputStream in;
        final long total;
        final byte[] first;
        final int firstLen;

        Race(String url, HttpURLConnection conn, InputStream in, long total,
             byte[] first, int firstLen) {
            this.url = url;
            this.conn = conn;
            this.in = in;
            this.total = total;
            this.first = first;
            this.firstLen = firstLen;
        }
    }

    /** 是否正在下载更新（供关于页等入口显示进度入口）。 */
    static boolean isDownloading() {
        return downloading;
    }

    /** 当前下载进度文案，如「正在下载 42%」。 */
    static String progressText() {
        return downloading ? downloadStatus : "";
    }

    /**
     * 把当前下载进度显示出来（重新打开进度弹窗）。后台下载后再点「立即更新 / 检查更新」、
     * 或点通知栏进度通知，都会走到这里。
     */
    static void showProgress(Activity activity) {
        if (activity == null || activity.isFinishing() || !downloading) return;
        Dialog old = progressDialog.get();
        if (old != null && old.isShowing()) {
            try {
                old.dismiss();
            } catch (Exception ignored) {
            }
        }
        final Dialog dialog = buildProgressDialog(activity);
        final TextView status = (TextView) dialog.findViewById(android.R.id.message);
        final ProgressBar bar = (ProgressBar) dialog.findViewById(android.R.id.progress);
        progressStatusView = status;
        progressBarView = bar;
        progressDialog = new WeakReference<>(dialog);
        dialog.setOnDismissListener(d -> {
            if (progressStatusView == status) {
                progressStatusView = null;
                progressBarView = null;
            }
        });
        status.setText(downloadStatus.isEmpty() ? "正在连接更新线路…" : downloadStatus);
        bar.setProgress(downloadPercent);
        dialog.show();
    }

    private static void startDownload(Activity activity, Release release) {
        if (activity == null || activity.isFinishing()) return;
        if (downloading) {
            // 不再只弹一句「正在下载」，直接把实时进度打开给用户看。
            showProgress(activity);
            return;
        }
        appContext = activity.getApplicationContext();
        downloading = true;
        downloadCancelled = false;
        downloadBackground = false;
        downloadPercent = 0;
        downloadStatus = "正在连接更新线路…";
        downloadingRelease = release;
        showProgress(activity);
        notifyProgress("正在下载更新", downloadStatus, 0);

        final File dir = new File(activity.getExternalFilesDir(null), "update");
        final String safeName = "VKeysMusic-" + (release.versionName.isEmpty()
                ? String.valueOf(release.versionCode) : release.versionName) + ".apk";
        final List<String> candidates = new ArrayList<>(release.apkMirrors);
        if (!release.apkUrl.isEmpty() && !candidates.contains(release.apkUrl)) {
            candidates.add(release.apkUrl);
        }

        new Thread(() -> {
            File apk = null;
            String error = null;
            HttpURLConnection conn = null;
            try {
                if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建下载目录");
                File part = new File(dir, safeName + ".part");
                // 第一阶段：所有镜像并发建连，谁先吐出第一块数据谁就是赢家。
                postStatus("正在连接更新线路…", 0);
                Race race = openFastest(candidates);
                if (race == null) {
                    throw new IOException("所有下载线路都连不上，请检查网络后重试");
                }
                List<String> rest = new ArrayList<>(candidates);
                rest.remove(race.url);
                Exception lastFailure = null;
                // 赢家流式写盘；中途断了就按顺序换剩下的线路。
                while (race != null && !downloadCancelled) {
                    conn = race.conn;
                    try {
                        apk = streamToFile(race, part, dir, safeName, release);
                        lastFailure = null;
                        break;
                    } catch (Exception e) {
                        lastFailure = e;
                        Log.w(TAG, "线路 " + race.url + " 下载中断: " + e.getMessage());
                        //noinspection ResultOfMethodCallIgnored
                        part.delete();
                        conn.disconnect();
                        conn = null;
                        race = downloadSequential(rest);
                        if (race != null) rest.remove(race.url);
                    }
                }
                if (apk == null && lastFailure != null) throw lastFailure;
                if (apk == null && !downloadCancelled) {
                    throw new IOException("下载失败，请稍后重试");
                }
            } catch (Exception e) {
                error = e.getMessage() == null ? "下载失败" : e.getMessage();
                Log.w(TAG, "下载更新失败: " + error);
            } finally {
                if (conn != null) conn.disconnect();
                downloading = false;
            }
            final File doneApk = apk;
            final String err = error;
            final boolean cancelled = downloadCancelled;
            MAIN.post(() -> {
                Dialog d = progressDialog.get();
                if (d != null) {
                    try {
                        if (d.isShowing()) d.dismiss();
                    } catch (Exception ignored) {
                    }
                }
                if (cancelled) {
                    downloadStatus = "";
                    downloadPercent = 0;
                    cancelNotification();
                    Activity a = aliveActivity();
                    if (a != null) toast(a, "已取消下载");
                    return;
                }
                if (err != null || doneApk == null) {
                    Activity a = aliveActivity();
                    if (a != null) {
                        AppDialog.info(a, "更新失败", err + "\n请检查网络后重试。", null);
                    } else {
                        notifyText("更新下载失败", err);
                    }
                    return;
                }
                readyApkPath = doneApk.getAbsolutePath();
                Activity a = aliveActivity();
                if (a != null) {
                    toast(a, "下载完成，准备安装");
                    readyApkPath = null;
                    installApk(a, doneApk);
                } else {
                    // 后台下载完成：发通知，点通知直接进安装器；回到页面时也会自动继续。
                    notifyInstallReady(doneApk);
                }
            });
        }, "vkeys-update-download").start();
    }

    /** 并发打开所有候选地址，返回最先拿到第一块数据的那个连接；全部失败返回 null。 */
    private static Race openFastest(List<String> urls) {
        if (urls == null || urls.isEmpty()) return null;
        final ExecutorService pool = Executors.newFixedThreadPool(Math.min(urls.size(), 6));
        final AtomicReference<Race> winner = new AtomicReference<>();
        final CountDownLatch latch = new CountDownLatch(urls.size());
        for (final String url : urls) {
            pool.execute(() -> {
                try {
                    if (downloadCancelled || winner.get() != null) return;
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(4500);
                    c.setReadTimeout(6000);
                    c.setInstanceFollowRedirects(true);
                    c.setRequestProperty("User-Agent", Http.UA);
                    c.setRequestProperty("Accept", "*/*");
                    c.setRequestProperty("Accept-Encoding", "identity");
                    int code = c.getResponseCode();
                    if (code < 200 || code >= 300) {
                        c.disconnect();
                        return;
                    }
                    long total = c.getContentLengthLong();
                    InputStream in = c.getInputStream();
                    byte[] first = new byte[16 * 1024];
                    int n = in.read(first);
                    if (n <= 0) {
                        c.disconnect();
                        return;
                    }
                    Race race = new Race(url, c, in, total, first, n);
                    if (!winner.compareAndSet(null, race)) {
                        // 已经有人先到了，关掉这条多余的连接。
                        try {
                            in.close();
                        } catch (Exception ignored) {
                        }
                        c.disconnect();
                    }
                } catch (Exception e) {
                    Log.w(TAG, "连接线路失败 " + url + ": " + e.getMessage());
                } finally {
                    latch.countDown();
                }
            });
        }
        try {
            latch.await(7, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        pool.shutdownNow();
        return winner.get();
    }

    /** 顺序尝试剩余线路（赢家中途断了之后的兜底），返回第一个连上的连接。 */
    private static Race downloadSequential(List<String> urls) {
        for (String url : urls) {
            if (downloadCancelled) return null;
            try {
                postStatus("正在切换线路…", 0);
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(4500);
                c.setReadTimeout(8000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", Http.UA);
                c.setRequestProperty("Accept", "*/*");
                c.setRequestProperty("Accept-Encoding", "identity");
                int code = c.getResponseCode();
                if (code < 200 || code >= 300) {
                    c.disconnect();
                    continue;
                }
                long total = c.getContentLengthLong();
                InputStream in = c.getInputStream();
                byte[] first = new byte[16 * 1024];
                int n = in.read(first);
                if (n <= 0) {
                    c.disconnect();
                    continue;
                }
                return new Race(url, c, in, total, first, n);
            } catch (Exception e) {
                Log.w(TAG, "切换线路失败 " + url + ": " + e.getMessage());
            }
        }
        return null;
    }

    /** 把竞速连接的数据写到 part 文件，校验后改名为最终 APK。 */
    private static File streamToFile(Race race, File part, File dir, String safeName,
                                     Release release)
            throws IOException {
        long done = 0L;
        int lastPercent = -1;
        try (InputStream in = race.in; FileOutputStream out = new FileOutputStream(part)) {
            out.write(race.first, 0, race.firstLen);
            done += race.firstLen;
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (downloadCancelled) break;
                out.write(buf, 0, n);
                done += n;
                if (race.total > 0) {
                    int percent = (int) (done * 100 / race.total);
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        postStatus("正在下载 " + percent + "%", percent);
                    }
                }
            }
            out.flush();
        } finally {
            race.conn.disconnect();
        }
        if (downloadCancelled) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return null;
        }
        if (race.total > 0 && done != race.total) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("下载不完整");
        }
        if (!looksLikeApk(part)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("下载的文件不是有效 APK");
        }
        // 镜像可能缓存旧安装包：校验 versionCode，不符就换线路。
        int downloadedCode = apkVersionCode(part);
        if (downloadedCode > 0 && downloadedCode != release.versionCode) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("镜像上的安装包版本不符（" + downloadedCode + "）");
        }
        File apk = new File(dir, safeName);
        if (apk.exists()) {
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
        }
        if (!part.renameTo(apk)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("保存安装包失败");
        }
        return apk;
    }

    private static void postStatus(String text, int percent) {
        downloadStatus = text;
        if (percent > 0) downloadPercent = percent;
        final int p = downloadPercent;
        MAIN.post(() -> {
            try {
                TextView tv = progressStatusView;
                ProgressBar pb = progressBarView;
                if (tv != null) tv.setText(text);
                if (pb != null && p > 0) pb.setProgress(p);
            } catch (Exception ignored) {
            }
        });
        // 通知栏同步显示进度，切到后台也能看到下载到哪了。
        notifyProgress("正在下载更新", text, p);
    }

    private static Activity aliveActivity() {
        Activity a = foreground.get();
        if (a == null || a.isFinishing() || a.isDestroyed()) return null;
        return a;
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
        if (activity == null || activity.isFinishing()) return;
        // 后台下载已完成但当时不在前台：回到页面直接拉起安装。
        String ready = readyApkPath;
        if (ready != null) {
            readyApkPath = null;
            File apk = new File(ready);
            if (apk.exists()) {
                toast(activity, "更新已下载，准备安装");
                installApk(activity, apk);
                return;
            }
        }
        if (pendingApkPath == null) return;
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
    // 后台下载完成通知
    // ---------------------------------------------------------------------------

    private static NotificationManager notificationManager() {
        Context ctx = appContext;
        if (ctx == null) return null;
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                    "应用更新", NotificationManager.IMPORTANCE_LOW));
        }
        return nm;
    }

    private static PendingIntent progressContentIntent(Context ctx) {
        Intent open = new Intent(ctx, AboutActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getActivity(ctx, NOTIFY_ID + 1, open, flags);
    }

    /** 下载中：通知栏显示实时进度条，点通知回到关于页看进度。 */
    private static void notifyProgress(String title, String text, int percent) {
        Context ctx = appContext;
        if (ctx == null) return;
        try {
            NotificationManager nm = notificationManager();
            if (nm == null) return;
            Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(ctx, CHANNEL_ID)
                    : new Notification.Builder(ctx);
            builder.setSmallIcon(R.drawable.ic_download)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setProgress(100, Math.max(0, percent), percent <= 0)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(progressContentIntent(ctx));
            nm.notify(NOTIFY_ID, builder.build());
        } catch (Exception e) {
            Log.w(TAG, "进度通知发送失败: " + e.getMessage());
        }
    }

    private static void cancelNotification() {
        try {
            NotificationManager nm = notificationManager();
            if (nm != null) nm.cancel(NOTIFY_ID);
        } catch (Exception ignored) {
        }
    }

    private static void notifyInstallReady(File apk) {
        Context ctx = appContext;
        if (ctx == null) return;
        try {
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                        "应用更新", NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(channel);
            }
            Uri uri = FileProvider.getUriForFile(ctx,
                    ctx.getPackageName() + ".fileprovider", apk);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(ctx, NOTIFY_ID, install, flags);
            Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(ctx, CHANNEL_ID)
                    : new Notification.Builder(ctx);
            builder.setSmallIcon(R.drawable.ic_download)
                    .setContentTitle("更新已下载完成")
                    .setContentText("点此安装 VKeys 音乐 " + BuildConfig.VERSION_NAME)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            nm.notify(NOTIFY_ID, builder.build());
        } catch (Exception e) {
            Log.w(TAG, "更新通知发送失败: " + e.getMessage());
        }
    }

    private static void notifyText(String title, String text) {
        Context ctx = appContext;
        if (ctx == null) return;
        try {
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                        "应用更新", NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(channel);
            }
            Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(ctx, CHANNEL_ID)
                    : new Notification.Builder(ctx);
            builder.setSmallIcon(R.drawable.ic_download)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true);
            nm.notify(NOTIFY_ID, builder.build());
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------------------
    // 小工具
    // ---------------------------------------------------------------------------

    private static Dialog buildProgressDialog(Activity activity) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(activity, 18);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(activity);
        title.setText("正在下载更新");
        title.setTextColor(ThemeColors.accent(activity));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        root.addView(title);

        TextView status = new TextView(activity);
        status.setId(android.R.id.message);
        status.setText("正在连接更新线路…");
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

        TextView background = new TextView(activity);
        background.setText("后台下载");
        background.setGravity(Gravity.CENTER);
        background.setTextColor(ThemeColors.accent(activity));
        background.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        background.setPadding(0, dp(activity, 14), 0, dp(activity, 4));
        background.setOnClickListener(v -> {
            downloadBackground = true;
            dialog.dismiss();
            toast(activity, "已转入后台下载：通知栏可看进度，完成后点击安装");
        });
        root.addView(background);

        TextView cancel = new TextView(activity);
        cancel.setText("取消下载");
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextColor(activity.getColor(R.color.text_secondary));
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cancel.setPadding(0, dp(activity, 8), 0, dp(activity, 4));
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
