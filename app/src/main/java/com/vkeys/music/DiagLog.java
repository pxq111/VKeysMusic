package com.vkeys.music;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 轻量本地诊断黑匣子：崩溃堆栈落盘 + 播放/切源失败环形日志（自动脱敏 Cookie/Token/URL 参数）。
 *
 * <p>仅保存在本机私有目录，不上传任何服务器；用户在「关于 → 导出诊断日志」主动确认后，
 * 才生成 txt 文件并通过系统分享发送到 QQ 群等渠道。</p>
 */
final class DiagLog {
    private static final String TAG = "DiagLog";
    private static final int RING_CAPACITY = 300;
    private static final long MAX_EVENT_BYTES = 256L * 1024L;
    private static final Deque<String> RING = new ArrayDeque<>();
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "diag-log-writer");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static Context appContext;
    private static File eventsFile;
    private static volatile boolean installed = false;

    private DiagLog() {
    }

    static void init(Context context) {
        if (installed || context == null) return;
        installed = true;
        appContext = context.getApplicationContext();
        File dir = new File(appContext.getFilesDir(), "diag");
        if (!dir.exists()) dir.mkdirs();
        eventsFile = new File(dir, "events.log");
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                writeCrashSync(thread, throwable);
            } catch (Throwable ignored) {
            }
            if (previous != null) previous.uncaughtException(thread, throwable);
        });
        log("app", "启动 VKeys " + versionLabel() + " · " + deviceLabel());
    }

    static void log(String tag, String message) {
        if (message == null) message = "";
        String line = timestamp() + " [" + tag + "] " + sanitize(message);
        synchronized (RING) {
            RING.addLast(line);
            while (RING.size() > RING_CAPACITY) RING.removeFirst();
        }
        if (eventsFile != null) {
            IO.execute(() -> appendToFile(eventsFile, line));
        }
    }

    /** 去掉 Cookie/Token 及链接 query 参数，避免把登录态写进日志。 */
    private static String sanitize(String raw) {
        String s = raw.replaceAll("(?i)(cookie|token|sessdata|authorization|password)\\s*[:=]\\s*[^\\s,;]+", "$1=[已隐藏]");
        s = s.replaceAll("(https?://[^\\s?]+)\\?[^\\s]+", "$1?[参数省略]");
        return s.length() > 500 ? s.substring(0, 500) + "…" : s;
    }

    private static String timestamp() {
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    private static String versionLabel() {
        try {
            PackageInfo pi = appContext.getPackageManager()
                    .getPackageInfo(appContext.getPackageName(), 0);
            return pi.versionName + "(" + pi.versionCode + ")";
        } catch (Exception e) {
            return BuildConfig.VERSION_NAME + "(" + BuildConfig.VERSION_CODE + ")";
        }
    }

    private static String deviceLabel() {
        return Build.MANUFACTURER + " " + Build.MODEL + " / Android " + Build.VERSION.RELEASE
                + " (SDK " + Build.VERSION.SDK_INT + ")";
    }

    private static void appendToFile(File f, String line) {
        try {
            if (f.length() > MAX_EVENT_BYTES) {
                File old = new File(f.getParentFile(), "events.old.log");
                if (old.exists()) old.delete();
                f.renameTo(old);
            }
            FileOutputStream fos = new FileOutputStream(f, true);
            fos.write((line + "\n").getBytes("UTF-8"));
            fos.close();
        } catch (Throwable ignored) {
        }
    }

    private static void writeCrashSync(Thread thread, Throwable throwable) throws Exception {
        File dir = new File(appContext.getFilesDir(), "diag");
        if (!dir.exists()) dir.mkdirs();
        pruneCrashFiles(dir);
        String name = "crash_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".log";
        StringWriter sw = new StringWriter();
        throwable.printStackTrace(new PrintWriter(sw));
        StringBuilder sb = new StringBuilder();
        sb.append("时间: ").append(timestamp()).append('\n');
        sb.append("版本: ").append(versionLabel()).append('\n');
        sb.append("设备: ").append(deviceLabel()).append('\n');
        sb.append("线程: ").append(thread.getName()).append("\n\n");
        sb.append("--- 崩溃前最近事件 ---\n");
        synchronized (RING) {
            for (String line : RING) sb.append(line).append('\n');
        }
        sb.append("\n--- 异常堆栈 ---\n").append(sw);
        FileOutputStream fos = new FileOutputStream(new File(dir, name));
        fos.write(sb.toString().getBytes("UTF-8"));
        fos.getFD().sync();
        fos.close();
    }

    private static File[] crashFiles(File dir) {
        File[] files = dir.listFiles((d, name) -> name.startsWith("crash_") && name.endsWith(".log"));
        if (files == null) files = new File[0];
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return files;
    }

    private static void pruneCrashFiles(File dir) {
        File[] files = crashFiles(dir);
        for (int i = 4; i < files.length; i++) files[i].delete();
    }

    static void exportWithDialog(Activity activity) {
        AppDialog.confirm(activity, "导出诊断日志",
                "将生成包含设备型号、版本号、最近播放与音源报错记录、最近崩溃堆栈的日志文件。\n\n"
                        + "日志已自动隐藏 Cookie / Token / 链接参数，可放心发到官方群 1141702161 反馈问题。",
                "生成并分享", () -> exportAndShare(activity));
    }

    private static void exportAndShare(Activity activity) {
        Toast.makeText(activity, "正在生成诊断日志…", Toast.LENGTH_SHORT).show();
        final Context app = activity.getApplicationContext();
        new Thread(() -> {
            File out = null;
            try {
                // 先把内存环形缓冲写盘，保证拿到最新几条。
                synchronized (RING) {
                    StringBuilder tail = new StringBuilder();
                    for (String line : RING) tail.append(line).append('\n');
                    appendToFile(eventsFile, "[内存末尾快照]\n" + tail);
                }
                File outDir = app.getExternalFilesDir("diag");
                if (outDir == null) outDir = new File(app.getFilesDir(), "diag");
                if (!outDir.exists()) outDir.mkdirs();
                String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                out = new File(outDir, "VKeys诊断_" + stamp + ".txt");

                File privDir = new File(app.getFilesDir(), "diag");
                File eventsOld = new File(privDir, "events.old.log");
                StringBuilder sb = new StringBuilder();
                sb.append("======== VKeys 音乐 诊断日志 ========\n");
                sb.append("生成时间: ").append(timestamp()).append('\n');
                sb.append("版本: ").append(versionLabel()).append('\n');
                sb.append("设备: ").append(deviceLabel()).append('\n');
                sb.append("官方反馈群: 1141702161\n\n");

                sb.append("======== 运行事件记录 ========\n");
                if (eventsOld.exists()) sb.append(readTail(eventsOld, 64 * 1024)).append('\n');
                if (eventsFile != null && eventsFile.exists()) {
                    sb.append(readTail(eventsFile, MAX_EVENT_BYTES)).append('\n');
                }

                File[] crashes = crashFiles(privDir);
                sb.append("\n======== 最近崩溃记录（最多 3 次） ========\n");
                if (crashes.length == 0) sb.append("暂无本地记录的崩溃。\n");
                for (int i = 0; i < Math.min(3, crashes.length); i++) {
                    sb.append("--- ").append(crashes[i].getName()).append(" ---\n");
                    sb.append(readTail(crashes[i], 40 * 1024)).append("\n\n");
                }
                FileOutputStream fos = new FileOutputStream(out);
                fos.write(sb.toString().getBytes("UTF-8"));
                fos.close();
            } catch (Throwable t) {
                Log.w(TAG, "export failed", t);
            }
            final File target = out;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (target == null) {
                    Toast.makeText(activity, "诊断日志生成失败", Toast.LENGTH_SHORT).show();
                    return;
                }
                shareFile(activity, target);
            });
        }, "diag-export").start();
    }

    private static String readTail(File f, long maxBytes) {
        try {
            long len = f.length();
            long skip = Math.max(0L, len - maxBytes);
            FileInputStream fis = new FileInputStream(f);
            if (skip > 0) {
                long skipped = fis.skip(skip);
                if (skipped < skip) fis.skip(skip - skipped);
            }
            byte[] buf = new byte[(int) Math.min(maxBytes, len)];
            int total = 0, n;
            while (total < buf.length && (n = fis.read(buf, total, buf.length - total)) > 0) total += n;
            fis.close();
            return new String(buf, 0, total, "UTF-8");
        } catch (Exception e) {
            return "（读取失败: " + e.getMessage() + "）";
        }
    }

    private static void shareFile(Activity activity, File file) {
        try {
            Uri uri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".fileprovider", file);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "VKeys 诊断日志");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(Intent.createChooser(send, "发送诊断日志到 QQ 群 / 保存到文件"));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "已保存到: " + file.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(activity, "分享失败，文件位置: " + file.getAbsolutePath(), Toast.LENGTH_LONG).show();
        }
    }
}
