package com.vkeys.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.Locale;

/**
 * Locally drawn artwork for everything that has no picture of its own.
 *
 * <p>Three shapes are produced:</p>
 * <ul>
 *   <li>{@link #gradient(String, int)} - a diagonal two-stop gradient with a soft highlight and
 *       an optional icon glyph. Used for chart cards, local playlists and any other cover that
 *       must never be an empty rectangle.</li>
 *   <li>{@link #avatar(String, int)} - a circular initial badge for a singer without a portrait,
 *       so a "热门歌手" grid never shows the same grey square twice.</li>
 *   <li>{@link #cover(String, int, int)} - the hero cover of the AI page, which is a gradient
 *       plus a stylised spectrum so it reads as "generated" rather than "missing".</li>
 * </ul>
 *
 * <p>The base hue is derived from the text (stable hash), so the same name always gets the same
 * colours and a list of unnamed items still looks varied.</p>
 *
 * <p>Nothing here is a vector icon: these are runtime bitmaps, which the project rules allow
 * (only the <b>App icon</b> must stay a PNG/WebP bitmap in {@code mipmap-*}).</p>
 */
final class ArtworkPlaceholder {

    // ---------------------------------------------------------------------------
    // Glyph vocabulary: the few marks a locally drawn cover can carry.
    // ---------------------------------------------------------------------------

    static final int GLYPH_NOTE = 0;
    static final int GLYPH_HEART = 1;
    static final int GLYPH_PLAY = 2;
    static final int GLYPH_SPARKLE = 3;
    static final int GLYPH_CLOCK = 4;
    static final int GLYPH_ROCK = 5;
    static final int GLYPH_WAVE = 6;
    static final int GLYPH_MIC = 7;
    static final int GLYPH_LIKE = 8;
    static final int GLYPH_MOON = 9;
    static final int GLYPH_HEADPHONE = 10;
    static final int GLYPH_SUN = 11;
    static final int GLYPH_SNOW = 12;
    static final int GLYPH_CHECK = 13;
    static final int GLYPH_DISC = 14;
    static final int GLYPH_GUITAR = 15;
    static final int GLYPH_KEYBOARD = 16;
    static final int GLYPH_FAST = 17;

    /** Accent hue seeds for the chart cards, sampled to sit well on the #121212 canvas. */
    private static final int[] HUE_SEEDS = {
            0xFFE0453A, 0xFF3B7DD8, 0xFF1FA87A, 0xFF8A5CD6,
            0xFFE08A2B, 0xFF2E9CC4, 0xFFC2417E, 0xFF5B6BC0
    };

    private ArtworkPlaceholder() {
    }

    // ---------------------------------------------------------------------------
    // Genre mapping
    // ---------------------------------------------------------------------------

    /** Icon glyph for a genre label, so the genre grid is not ten identical text capsules. */
    static int glyphForGenre(String genre) {
        String key = genre == null ? "" : genre.trim();
        switch (key) {
            case "摇滚":
                return GLYPH_GUITAR;
            case "电子":
                return GLYPH_WAVE;
            case "民谣":
                return GLYPH_GUITAR;
            case "说唱":
                return GLYPH_MIC;
            case "古风":
                return GLYPH_MOON;
            case "爵士":
                return GLYPH_KEYBOARD;
            case "轻音乐":
                return GLYPH_SNOW;
            case "粤语":
                return GLYPH_DISC;
            case "华语":
                return GLYPH_LIKE;
            case "流行":
                return GLYPH_SUN;
            default:
                return GLYPH_NOTE;
        }
    }

    /** Chrome-friendly colour for a genre, so each tile keeps its own identity. */
    static int colorForGenre(String genre) {
        String key = genre == null ? "" : genre;
        switch (key) {
            case "华语":
                return 0xFFE0453A;
            case "流行":
                return 0xFFE08A2B;
            case "摇滚":
                return 0xFFB73A54;
            case "民谣":
                return 0xFF1FA87A;
            case "电子":
                return 0xFF2E9CC4;
            case "说唱":
                return 0xFF7A4BC4;
            case "古风":
                return 0xFF9C6B3A;
            case "爵士":
                return 0xFF3C6E8F;
            case "轻音乐":
                return 0xFF4E7F7A;
            case "粤语":
                return 0xFFC2417E;
            default:
                return colorFromText(key);
        }
    }

    // ---------------------------------------------------------------------------
    // Bitmap factories
    // ---------------------------------------------------------------------------

    /**
     * A square gradient cover with an optional glyph.
     *
     * @param seed        text the colours are derived from (stable per name)
     * @param glyph       one of the {@code GLYPH_*} constants, or -1 for no glyph
     */
    static Bitmap gradient(String seed, int glyph) {
        return gradient(seed, glyph, 320);
    }

    static Bitmap gradient(String seed, int glyph, int size) {
        int px = Math.max(48, size);
        Bitmap bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        int base = colorFromText(seed);
        paintGradient(canvas, px, px, base);
        if (glyph >= 0) drawGlyph(canvas, new RectF(0, 0, px, px), glyph, 0.46f, 0xCFFFFFFF);
        return bitmap;
    }

    /**
     * A circular portrait badge: the gradient disc plus the first character of the name.
     * The disc is opaque so it works as a normal cover inside a masked view.
     */
    static Bitmap avatar(String name, int size) {
        int px = Math.max(48, size);
        Bitmap bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        int base = colorFromText(name);
        paintGradient(canvas, px, px, base);
        String initial = initialOf(name);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        paint.setColor(0xF2FFFFFF);
        paint.setTextSize(px * (initial.length() > 1 ? 0.34f : 0.44f));

        Paint.FontMetrics metrics = paint.getFontMetrics();
        float cx = px / 2f;
        float cy = px / 2f - (metrics.ascent + metrics.descent) / 2f;
        if (initial.isEmpty()) {
            drawGlyph(canvas, new RectF(0, 0, px, px), GLYPH_MIC, 0.5f, 0xE6FFFFFF);
        } else {
            canvas.drawText(initial, cx, cy, paint);
        }
        return bitmap;
    }

    /**
     * The AI page's hero cover: rounded cold-tone gradient, soft glow and a spectrum of bars,
     * which reads as "computed for you" instead of a broken image.
     *
     * <p>Rounded corners are clipped into the bitmap itself, so the same asset sits cleanly in
     * the rounded AI entry card and in the hero card — a square bitmap with warm colours used to
     * stick out past the card's rounded frame (the "外面圆角、里面方边" bug).</p>
     */
    static Bitmap aiCover(int size) {
        int px = Math.max(64, size);
        Bitmap bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Path clip = new Path();
        float radius = px * 0.26f;
        clip.addRoundRect(new RectF(0, 0, px, px), radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);

        // 冷调底色：极光蓝 → 星河紫 → 薄荷青，与 3.0.0 主题一致。
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setShader(new LinearGradient(0, 0, px, px,
                new int[]{0xFF2F6BFF, 0xFF6C5CFF, 0xFF2ED3B7},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, px, px, bg);

        // Soft cool glow behind the spectrum.
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setShader(new android.graphics.RadialGradient(px * 0.72f, px * 0.26f, px * 0.72f,
                new int[]{0x55B8D9FF, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, px, px, glow);

        int bars = 9;
        float barWidth = px * 0.055f;
        float gap = px * 0.055f;
        float total = bars * barWidth + (bars - 1) * gap;
        float left = (px - total) / 2f;
        float bottom = px * 0.74f;
        float[] heights = {0.20f, 0.34f, 0.52f, 0.38f, 0.66f, 0.44f, 0.58f, 0.30f, 0.22f};
        Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int i = 0; i < bars; i++) {
            float h = px * heights[i];
            float x = left + i * (barWidth + gap);
            bar.setColor(0xC7FFFFFF);
            RectF rect = new RectF(x, bottom - h, x + barWidth, bottom);
            canvas.drawRoundRect(rect, barWidth / 2f, barWidth / 2f, bar);
        }

        drawGlyph(canvas, new RectF(0, px * 0.02f, px, px * 0.42f), GLYPH_SPARKLE, 0.34f,
                0xF2FFFFFF);
        canvas.restore();
        return bitmap;
    }

    // ---------------------------------------------------------------------------
    // Drawing primitives
    // ---------------------------------------------------------------------------

    private static void paintGradient(Canvas canvas, int width, int height, int base) {
        int top = lighten(base, 0.20f);
        int bottom = darken(base, 0.46f);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new LinearGradient(0, 0, width, height,
                new int[]{top, base, bottom}, new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, width, height, paint);

        // A faint top-left sheen keeps a flat colour from looking like a solid swatch.
        Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        sheen.setShader(new LinearGradient(0, 0, 0, height * 0.6f,
                new int[]{0x2EFFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, width, height * 0.6f, sheen);
    }

    /** Draws one glyph centred in {@code box}, scaled by {@code scale} of the box's short side. */
    static void drawGlyph(Canvas canvas, RectF box, int glyph, float scale, int color) {
        float side = Math.min(box.width(), box.height()) * scale;
        float cx = box.centerX();
        float cy = box.centerY();
        float left = cx - side / 2f;
        float top = cy - side / 2f;
        // The paths below are authored in a 24x24 viewport.
        float u = side / 24f;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(2.0f * u);

        switch (glyph) {
            case GLYPH_HEART:
                path(canvas, paint, left, top, u, "M12,21.35l-1.45,-1.32C5.4,15.36 2,12.28 2,8.5"
                        + " 2,5.42 4.42,3 7.5,3c1.74,0 3.41,0.81 4.5,2.09C13.09,3.81 14.76,3 16.5,3"
                        + " 19.58,3 22,5.42 22,8.5c0,3.78 -3.4,6.86 -8.55,11.54L12,21.35z");
                break;
            case GLYPH_PLAY:
                path(canvas, paint, left, top, u, "M8,5v14l11,-7z");
                break;
            case GLYPH_SPARKLE:
                path(canvas, paint, left, top, u, "M12,2l2.2,6.3L20.5,10.5l-6.3,2.2L12,19"
                        + " l-2.2,-6.3L3.5,10.5l6.3,-2.2z");
                break;
            case GLYPH_CLOCK:
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawCircle(cx, cy, side * 0.36f, paint);
                canvas.drawLine(cx, cy, cx, cy - side * 0.22f, paint);
                canvas.drawLine(cx, cy, cx + side * 0.16f, cy, paint);
                break;
            case GLYPH_ROCK:
                // Rising chart arrow: the "飙升" mark.
                path(canvas, paint, left, top, u, "M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25z"
                        + "M20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34"
                        + " c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z");
                break;
            case GLYPH_WAVE:
                for (int i = 0; i < 5; i++) {
                    float h = side * (i == 2 ? 0.62f : (i % 2 == 0 ? 0.38f : 0.5f));
                    float x = left + u * (5.0f + i * 3.5f);
                    canvas.drawLine(x, cy - h / 2f, x, cy + h / 2f, paint);
                }
                break;
            case GLYPH_MIC:
                path(canvas, paint, left, top, u, "M12,14c1.66,0 3,-1.34 3,-3V5c0,-1.66 -1.34,-3 -3,-3"
                        + " S9,3.34 9,5v6c0,1.66 1.34,3 3,3z M17,11c0,2.76 -2.24,5 -5,5s-5,-2.24 -5,-5"
                        + " H5c0,3.53 2.61,6.43 6,6.92V21h2v-3.08c3.39,-0.49 6,-3.39 6,-6.92h-2z");
                break;
            case GLYPH_LIKE:
                path(canvas, paint, left, top, u, "M12,21.35l-1.45,-1.32C5.4,15.36 2,12.28 2,8.5"
                        + " 2,5.42 4.42,3 7.5,3c1.74,0 3.41,0.81 4.5,2.09C13.09,3.81 14.76,3 16.5,3"
                        + " 19.58,3 22,5.42 22,8.5c0,3.78 -3.4,6.86 -8.55,11.54L12,21.35z");
                break;
            case GLYPH_MOON:
                path(canvas, paint, left, top, u, "M21,12.9A9,9 0 1,1 11.1,3"
                        + " A7,7 0 0,0 21,12.9Z");
                break;
            case GLYPH_HEADPHONE:
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawArc(new RectF(left + u * 3, top + u * 3, left + u * 21, top + u * 21),
                        180f, 180f, false, paint);
                canvas.drawRoundRect(new RectF(left + u * 2.5f, top + u * 12,
                        left + u * 7, top + u * 19), u, u, paint);
                canvas.drawRoundRect(new RectF(left + u * 17, top + u * 12,
                        left + u * 21.5f, top + u * 19), u, u, paint);
                break;
            case GLYPH_SUN:
                canvas.drawCircle(cx, cy, side * 0.22f, paint);
                paint.setStyle(Paint.Style.STROKE);
                for (int i = 0; i < 8; i++) {
                    double angle = Math.PI * i / 4d;
                    float r1 = side * 0.33f;
                    float r2 = side * 0.46f;
                    canvas.drawLine((float) (cx + Math.cos(angle) * r1),
                            (float) (cy + Math.sin(angle) * r1),
                            (float) (cx + Math.cos(angle) * r2),
                            (float) (cy + Math.sin(angle) * r2), paint);
                }
                break;
            case GLYPH_SNOW:
                paint.setStyle(Paint.Style.STROKE);
                for (int i = 0; i < 6; i++) {
                    double angle = Math.PI * i / 3d;
                    float x2 = (float) (cx + Math.cos(angle) * side * 0.42f);
                    float y2 = (float) (cy + Math.sin(angle) * side * 0.42f);
                    canvas.drawLine(cx, cy, x2, y2, paint);
                }
                break;
            case GLYPH_CHECK:
                paint.setStyle(Paint.Style.STROKE);
                Path tick = new Path();
                tick.moveTo(left + u * 5, top + u * 12.5f);
                tick.lineTo(left + u * 10, top + u * 17.5f);
                tick.lineTo(left + u * 19, top + u * 7);
                canvas.drawPath(tick, paint);
                break;
            case GLYPH_DISC:
                canvas.drawCircle(cx, cy, side * 0.42f, paint);
                paint.setColor(color & 0x00FFFFFF);
                Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
                hole.setColor(0x33000000);
                canvas.drawCircle(cx, cy, side * 0.10f, hole);
                break;
            case GLYPH_GUITAR:
                // Body + neck of an electric guitar, drawn as two rounded shapes.
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawCircle(left + u * 8.5f, top + u * 16f, side * 0.22f, paint);
                canvas.drawLine(left + u * 11.5f, top + u * 13f, left + u * 20f, top + u * 4f,
                        paint);
                break;
            case GLYPH_KEYBOARD:
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawRoundRect(new RectF(left + u * 2.5f, top + u * 7,
                        left + u * 21.5f, top + u * 17), u * 1.5f, u * 1.5f, paint);
                canvas.drawLine(cx, top + u * 7, cx, top + u * 17, paint);
                break;
            case GLYPH_FAST:
                // Two chevrons: the "rising fast" mark of a 飙升 chart.
                paint.setStyle(Paint.Style.STROKE);
                Path chevrons = new Path();
                chevrons.moveTo(left + u * 4, top + u * 6);
                chevrons.lineTo(left + u * 11, top + u * 14);
                chevrons.lineTo(left + u * 18, top + u * 6);
                canvas.drawPath(chevrons, paint);
                Path second = new Path();
                second.moveTo(left + u * 4, top + u * 12);
                second.lineTo(left + u * 11, top + u * 20);
                second.lineTo(left + u * 18, top + u * 12);
                canvas.drawPath(second, paint);
                break;
            case GLYPH_NOTE:
            default:
                path(canvas, paint, left, top, u, "M9,18.5c0,1.93 -1.57,3.5 -3.5,3.5S2,20.43 2,18.5"
                        + " s1.57,-3.5 3.5,-3.5c0.54,0 1.05,0.12 1.5,0.34V3l14,-3v13.5"
                        + " c0,1.93 -1.57,3.5 -3.5,3.5S14,15.43 14,13.5s1.57,-3.5 3.5,-3.5"
                        + " c0.54,0 1.05,0.12 1.5,0.34V4.2L9,6.7v11.8z");
                break;
        }
    }

    private static void path(Canvas canvas, Paint paint, float left, float top, float unit,
                             String data) {
        // SVG path data is the readable way to author these glyph outlines, and the subset used
        // here (M L H V Q A Z, absolute only) is small enough to parse inline.
        Path p = new Path();
        addSvgPath(p, left, top, unit, data);
        canvas.drawPath(p, paint);
    }

    /** Tokenises an SVG path string into command letters and their numbers. */
    private static void addSvgPath(Path path, float left, float top, float unit, String data) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("[MLHVQAZmlhvqaz]|[-+]?[0-9]*\\.?[0-9]+(?:[eE][-+]?[0-9]+)?")
                    .matcher(data);
            java.util.List<String> tokens = new java.util.ArrayList<>();
            while (m.find()) tokens.add(m.group());

            float curX = 0, curY = 0, startX = 0, startY = 0;
            char command = 0;
            int i = 0;
            while (i < tokens.size()) {
                String token = tokens.get(i);
                if (Character.isLetter(token.charAt(0))) {
                    command = token.charAt(0);
                    i++;
                    if (command == 'Z' || command == 'z') {
                        path.close();
                        curX = startX;
                        curY = startY;
                        continue;
                    }
                }
                switch (command) {
                    case 'M':
                        if (i + 1 >= tokens.size()) return;
                        curX = num(tokens.get(i++));
                        curY = num(tokens.get(i++));
                        startX = curX;
                        startY = curY;
                        path.moveTo(left + curX * unit, top + curY * unit);
                        // Further coordinate pairs after M are implicit L commands.
                        command = 'L';
                        break;
                    case 'L':
                        if (i + 1 >= tokens.size()) return;
                        curX = num(tokens.get(i++));
                        curY = num(tokens.get(i++));
                        path.lineTo(left + curX * unit, top + curY * unit);
                        break;
                    case 'H':
                        if (i >= tokens.size()) return;
                        curX = num(tokens.get(i++));
                        path.lineTo(left + curX * unit, top + curY * unit);
                        break;
                    case 'V':
                        if (i >= tokens.size()) return;
                        curY = num(tokens.get(i++));
                        path.lineTo(left + curX * unit, top + curY * unit);
                        break;
                    case 'Q':
                        if (i + 3 >= tokens.size()) return;
                        float qx = num(tokens.get(i++));
                        float qy = num(tokens.get(i++));
                        curX = num(tokens.get(i++));
                        curY = num(tokens.get(i++));
                        path.quadTo(left + qx * unit, top + qy * unit,
                                left + curX * unit, top + curY * unit);
                        break;
                    case 'A':
                        // A rx,ry rot largeArc sweep x,y -- native Path.arcTo only does circles,
                        // so an elliptical arc is approximated with a quadratic bend.
                        if (i + 6 >= tokens.size()) return;
                        float rx = num(tokens.get(i++));
                        float ry = num(tokens.get(i++));
                        i++; // x-axis rotation, unused for a near-circular arc
                        i++; // large-arc flag
                        i++; // sweep flag
                        float ax = num(tokens.get(i++));
                        float ay = num(tokens.get(i++));
                        float radius = Math.max(Math.abs(rx), Math.abs(ry)) * 0.6f;
                        float midX = (curX + ax) / 2f;
                        float midY = (curY + ay) / 2f;
                        // Push the control point outwards so the bend curves away from the chord.
                        float dx = curX - ax;
                        float dy = curY - ay;
                        float length = (float) Math.max(0.0001, Math.hypot(dx, dy));
                        float push = radius * 1.2f;
                        float cx = midX + dy / length * push;
                        float cy = midY - dx / length * push;
                        path.quadTo(left + cx * unit, top + cy * unit,
                                left + ax * unit, top + ay * unit);
                        curX = ax;
                        curY = ay;
                        break;
                    default:
                        return;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static float num(String token) {
        try {
            return Float.parseFloat(token);
        } catch (NumberFormatException e) {
            return 0f;
        }
    }

    // ---------------------------------------------------------------------------
    // Colour helpers
    // ---------------------------------------------------------------------------

    /** Stable colour for any text: same name, same colour, always. */
    static int colorFromText(String seed) {
        String key = seed == null ? "" : seed.trim();
        if (key.isEmpty()) return HUE_SEEDS[0];
        int hash = 0;
        for (int i = 0; i < key.length(); i++) {
            hash = 31 * hash + key.charAt(i);
        }
        int index = (hash & 0x7FFFFFFF) % HUE_SEEDS.length;
        return HUE_SEEDS[index];
    }

    static int lighten(int color, float amount) {
        return Color.rgb(
                (int) Math.min(255, Color.red(color) + (255 - Color.red(color)) * amount),
                (int) Math.min(255, Color.green(color) + (255 - Color.green(color)) * amount),
                (int) Math.min(255, Color.blue(color) + (255 - Color.blue(color)) * amount));
    }

    static int darken(int color, float amount) {
        float keep = 1f - Math.max(0f, Math.min(1f, amount));
        return Color.rgb((int) (Color.red(color) * keep), (int) (Color.green(color) * keep),
                (int) (Color.blue(color) * keep));
    }

    /** First meaningful character of a name: latin letter uppercased, CJK as-is. */
    static String initialOf(String name) {
        String key = name == null ? "" : name.trim();
        if (key.isEmpty()) return "";
        // Skip decoration such as "G.E.M.邓紫棋" leading punctuation.
        int start = 0;
        while (start < key.length() && !Character.isLetterOrDigit(key.charAt(start))) start++;
        if (start >= key.length()) return "";
        int codePoint = key.codePointAt(start);
        String first = new String(Character.toChars(codePoint));
        if (first.length() == 1 && first.charAt(0) < 128) {
            return first.toUpperCase(Locale.US);
        }
        return first;
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
