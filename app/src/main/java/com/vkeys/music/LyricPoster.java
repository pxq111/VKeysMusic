package com.vkeys.music;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 歌词分享海报渲染器：纯 Canvas 离屏绘制，不依赖第三方库。 */
final class LyricPoster {

    private static final int W = 1080;
    private static final int H = 1520;

    private LyricPoster() {
    }

    static Bitmap render(Activity activity, String title, String artist,
                         Bitmap cover, String prev, String focus, String next) {
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        int accent = ThemeColors.accent(activity);

        // 背景：深靛紫渐变 + 主题色柔光
        Paint bg = new Paint();
        bg.setShader(new LinearGradient(0, 0, 0, H, Color.rgb(35, 22, 62),
                Color.rgb(10, 14, 34), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, bg);
        bg.setShader(new RadialGradient(W * 0.5f, 220f, 640f,
                withAlpha(accent, 0x55), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, bg);
        bg.setShader(null);

        // 顶部品牌小标
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(25f);
        p.setLetterSpacing(0.16f);
        p.setColor(0xB8FFFFFF);
        c.drawText("VKEYS 音乐 · 歌词海报", W / 2f, 92, p);
        p.setLetterSpacing(0f);

        // 专辑封面圆角方形 + 柔影
        float coverLeft = (W - 340f) / 2f, coverTop = 148f, coverSize = 340f;
        RectF shadow = new RectF(coverLeft - 6, coverTop + 10, coverLeft + coverSize + 6, coverTop + coverSize + 12);
        Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
        sp.setColor(0x66000000);
        c.drawRoundRect(shadow, 34f, 34f, sp);

        RectF coverRect = new RectF(coverLeft, coverTop, coverLeft + coverSize, coverTop + coverSize);
        Paint cp = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (cover != null && !cover.isRecycled()) {
            BitmapShader shader = new BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float scale = Math.max(coverSize / cover.getWidth(), coverSize / cover.getHeight());
            Matrix m = new Matrix();
            m.setScale(scale, scale);
            float dx = coverLeft + (coverSize - cover.getWidth() * scale) / 2f;
            float dy = coverTop + (coverSize - cover.getHeight() * scale) / 2f;
            m.postTranslate(dx, dy);
            shader.setLocalMatrix(m);
            cp.setShader(shader);
            c.drawRoundRect(coverRect, 28f, 28f, cp);
            cp.setShader(null);
        } else {
            cp.setColor(accent);
            c.drawRoundRect(coverRect, 28f, 28f, cp);
            cp.setColor(Color.WHITE);
            cp.setTextSize(110f);
            cp.setTextAlign(Paint.Align.CENTER);
            cp.setTypeface(Typeface.DEFAULT_BOLD);
            String ch = (title != null && title.length() > 0) ? title.substring(0, 1) : "乐";
            c.drawText(ch, W / 2f, coverTop + 214f, cp);
        }
        cp.setStyle(Paint.Style.STROKE);
        cp.setStrokeWidth(3f);
        cp.setColor(0x44FFFFFF);
        c.drawRoundRect(coverRect, 28f, 28f, cp);

        // 歌词三句排版：在 540..1200 垂直居中
        Paint prevP = makeTextPaint(34f, 0xB8FFFFFF, false);
        Paint focusP = makeTextPaint(56f, 0xFFFFE39A, true);
        focusP.setTypeface(Typeface.create("serif", Typeface.BOLD));

        List<String> prevLines = wrap(prevP, prev, 930f, 2);
        List<String> focusLines = wrap(focusP, focus, 950f, 3);
        List<String> nextLines = wrap(prevP, next, 930f, 2);

        float prevH = prevLines.size() * 48f;
        float focusH = focusLines.size() * 80f;
        float nextH = nextLines.size() * 48f;
        float gap = (prevLines.isEmpty() || focusLines.isEmpty()) ? 0 : 28f;
        float gap2 = (nextLines.isEmpty() || focusLines.isEmpty()) ? 0 : 28f;
        float totalH = prevH + gap + focusH + gap2 + nextH;
        float topBand = 530f, bandH = 670f;
        float y = topBand + (bandH - totalH) / 2f;

        for (String line : prevLines) {
            y += 36f;
            c.drawText(line, W / 2f, y, prevP);
            y += 12f;
        }
        y += gap;
        focusP.setShadowLayer(16f, 0f, 4f, 0x66000000);
        for (String line : focusLines) {
            y += 62f;
            c.drawText(line, W / 2f, y, focusP);
            y += 18f;
        }
        focusP.clearShadowLayer();
        y += gap2;
        for (String line : nextLines) {
            y += 36f;
            c.drawText(line, W / 2f, y, prevP);
            y += 12f;
        }

        // 底部信息栏 + 下载二维码
        Paint lineP = new Paint();
        lineP.setColor(0x33FFFFFF);
        lineP.setStrokeWidth(2f);
        c.drawLine(96, 1236, W - 96, 1236, lineP);

        p.setTextAlign(Paint.Align.LEFT);
        p.setTypeface(Typeface.DEFAULT);
        p.setColor(0x99FFFFFF);
        p.setTextSize(22f);
        c.drawText("正在聆听 · VKeys 音乐", 96, 1296, p);

        Paint titleP = makeTextPaint(40f, 0xFFFFFFFF, true);
        titleP.setTextAlign(Paint.Align.LEFT);
        String safeTitle = ellipsize(titleP, title, 650f);
        c.drawText(safeTitle, 96, 1354, titleP);

        p.setColor(0xCCFFFFFF);
        p.setTextSize(27f);
        c.drawText(ellipsize(p, artist, 650f), 96, 1406, p);

        p.setColor(0x88FFFFFF);
        p.setTextSize(20f);
        c.drawText("免费无广告 · 纯净听歌", 96, 1452, p);

        Bitmap qr = BitmapFactory.decodeResource(activity.getResources(), R.drawable.share_qr);
        float qrLeft = 814f, qrTop = 1268f, qrCard = 170f;
        Paint cardP = new Paint(Paint.ANTI_ALIAS_FLAG);
        cardP.setColor(Color.WHITE);
        c.drawRoundRect(new RectF(qrLeft, qrTop, qrLeft + qrCard, qrTop + qrCard), 22f, 22f, cardP);
        if (qr != null) {
            c.drawBitmap(qr, null, new RectF(qrLeft + 14, qrTop + 14, qrLeft + qrCard - 14, qrTop + qrCard - 14), null);
        }
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(0xB8FFFFFF);
        p.setTextSize(19f);
        c.drawText("扫码获取 App", qrLeft + qrCard / 2f, qrTop + qrCard + 34f, p);

        return bmp;
    }

    static File writeToSharedDir(Activity activity, Bitmap poster) throws Exception {
        File dir = activity.getExternalFilesDir("shared");
        if (dir == null) dir = new File(activity.getFilesDir(), "shared");
        if (!dir.exists()) dir.mkdirs();
        File f = new File(dir, "poster_" + System.currentTimeMillis() + ".png");
        FileOutputStream fos = new FileOutputStream(f);
        poster.compress(Bitmap.CompressFormat.PNG, 100, fos);
        fos.flush();
        fos.close();
        return f;
    }

    static void saveToGallery(Activity activity, File png) {
        try {
            String name = "VKeys海报_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".png";
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/VKeys");
                Uri uri = activity.getContentResolver().insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new Exception("MediaStore insert failed");
                java.io.InputStream in = new java.io.FileInputStream(png);
                java.io.OutputStream out = activity.getContentResolver().openOutputStream(uri);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                if (out != null) { out.flush(); out.close(); }
            } else {
                File pubDir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_PICTURES), "VKeys");
                if (!pubDir.exists()) pubDir.mkdirs();
                File target = new File(pubDir, name);
                java.io.FileInputStream in = new java.io.FileInputStream(png);
                java.io.FileOutputStream out = new java.io.FileOutputStream(target);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                out.flush();
                out.close();
                MediaScannerConnection.scanFile(activity, new String[]{target.getAbsolutePath()}, null, null);
            }
            Toast.makeText(activity, "已保存到相册 Pictures/VKeys", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(activity, "保存失败，可直接点「分享海报」发送", Toast.LENGTH_SHORT).show();
        }
    }

    static void share(Activity activity, File png) {
        try {
            Uri uri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".fileprovider", png);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("image/png");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(Intent.createChooser(intent, "分享歌词海报"));
        } catch (Exception e) {
            Toast.makeText(activity, "无法调起分享", Toast.LENGTH_SHORT).show();
        }
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static Paint makeTextPaint(float size, int color, boolean bold) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(Paint.Align.CENTER);
        if (bold) p.setTypeface(Typeface.DEFAULT_BOLD);
        return p;
    }

    private static List<String> wrap(Paint p, String text, float maxW, int maxLines) {
        List<String> out = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return out;
        String t = text.trim();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            String next = cur.toString() + t.charAt(i);
            if (p.measureText(next) > maxW && cur.length() > 0) {
                if (out.size() + 1 >= maxLines) {
                    cur.append(t, i, t.length());
                    break;
                }
                out.add(cur.toString());
                cur = new StringBuilder();
                cur.append(t.charAt(i));
            } else {
                cur.append(t.charAt(i));
            }
        }
        if (cur.length() > 0 && out.size() < maxLines) out.add(cur.toString());
        return out;
    }

    private static String ellipsize(Paint p, String s, float maxW) {
        if (s == null || s.isEmpty()) return "未知曲目";
        if (p.measureText(s) <= maxW) return s;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (p.measureText(sb.toString() + "…") > maxW) break;
            sb.append(s.charAt(i));
        }
        return sb + "…";
    }
}
