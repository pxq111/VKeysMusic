package com.vkeys.music;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Diagnostic dump for the 豆包 pipeline.
 *
 * <p>{@code Log} is enough on a normal phone, but some ROMs drop application log buffers, which
 * leaves nothing to look at after a failed run. Everything therefore also lands in
 * {@code files/doubao_debug.log}, readable without root:</p>
 * <pre>
 * adb shell run-as com.vkeys.music cat files/doubao_debug.log
 * </pre>
 *
 * <p>The file is capped so a long session cannot fill the app's storage, and every write is
 * best-effort: diagnostics must never break the feature they diagnose.</p>
 */
final class DoubaoDebug {
    static final String TAG = "DoubaoParse";
    private static final String FILE_NAME = "doubao_debug.log";
    private static final int MAX_BYTES = 256 * 1024;

    private DoubaoDebug() {
    }

    /** Logs to both logcat and the dump file. */
    static void log(Context context, String message) {
        Log.e(TAG, message);
        append(context, message);
    }

    /** Appends one line to the dump file, rotating once it grows past {@link #MAX_BYTES}. */
    static synchronized void append(Context context, String message) {
        if (context == null) return;
        try {
            File file = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
            if (file.length() > MAX_BYTES) {
                File backup = new File(file.getParentFile(), FILE_NAME + ".old");
                if (backup.exists() && !backup.delete()) {
                    // Non-fatal: the next truncation attempt will try again.
                }
                //noinspection ResultOfMethodCallIgnored
                file.renameTo(backup);
            }
            String stamp = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
                    .format(new Date());
            String line = stamp + " " + message + "\n";
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write(line.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
            // Diagnostics are best-effort only.
        }
    }

    /** Clears the dump, called when a new run starts so the file only holds the latest attempt. */
    static synchronized void reset(Context context) {
        if (context == null) return;
        try {
            File file = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
            if (file.exists()) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        } catch (Throwable ignored) {
        }
    }
}
