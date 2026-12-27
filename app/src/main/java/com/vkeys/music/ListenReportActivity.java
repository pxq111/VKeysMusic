package com.vkeys.music;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Unified listening report page: weekly summary card + listening-profile radar + listening persona poster.
 *  All radar numbers are computed from real decoded BPM / energy / key features cached on device. */
public class ListenReportActivity extends Activity {
    private static final String[] DIM_NAMES = {"中速旋律", "高能燃曲", "快歌律动", "慢歌抒情", "低频厚声", "大调明亮"};
    private static final String[] ARCHETYPE = {"旋律漫步家", "高燃能量体", "节拍加速器", "深夜情绪捕手", "低音质感控", "晴天收集者"};
    private static final String[] DESC = {
            "你的歌单像一条平缓的河，耐听的中板旋律最能让你沉进去。",
            "副歌和重拍就是你的充电桩，越是高能量的编曲越对胃口。",
            "走路自带 BGM，步伐总比别人快半拍，快歌是你的日常燃料。",
            "你擅长从舒缓的歌里听出故事，情绪细节一点都逃不过耳朵。",
            "鼓点与贝斯一响就移不开注意力，厚实的低频最让你上头。",
            "偏爱明亮大调里的松弛感，听歌清单里总少不了晴天感旋律。"
    };

    private LinearLayout content;
    private final Handler main = new Handler(Looper.getMainLooper());
    private float[] currentScores = new float[6];
    private int analyzedCount = 0;
    private float avgBpm = 0f;
    private String personaName = ARCHETYPE[0];
    private int personaIdx = 0;
    private boolean rendering = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildShell();
        renderAll();
    }

    private void buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_screen);
        root.setFitsSystemWindows(true);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(10), dp(16), dp(6));
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_chevron_right);
        back.setRotation(180f);
        back.setColorFilter(getColor(R.color.text_secondary));
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView title = new TextView(this);
        title.setText("听歌报告");
        title.setTextSize(18f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(getColor(R.color.text_primary));
        title.setPadding(dp(12), 0, 0, 0);
        bar.addView(title);
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(32));
        sv.addView(content);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    private void renderAll() {
        if (rendering || content == null) return;
        rendering = true;
        try {
            computeProfile();
            content.removeAllViews();

            TextView intro = label("数据全部来自本机最近播放记录与已解码音频缓存，不上传任何服务器。", 12);
            content.addView(intro);

            // Card 1: existing weekly summary card
            LinearLayout c1 = card("本周听歌小结");
            ListenStats.Summary s = ListenStats.compute(this);
            Bitmap weekBmp = ListenStats.renderCard(this, s);
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(weekBmp);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ivlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ivlp.topMargin = dp(10);
            c1.addView(iv, ivlp);
            addButtonRow(c1, "保存本周卡片到相册", null, v -> {
                try {
                    File f = LyricPoster.writeToSharedDir(this, weekBmp);
                    if (f != null) LyricPoster.saveToGallery(this, f);
                    else Toast.makeText(this, "图片生成失败", Toast.LENGTH_SHORT).show();
                } catch (Exception e) { Toast.makeText(this, "保存失败：" + e.getMessage(), Toast.LENGTH_SHORT).show(); }
            }, "分享", v -> {
                try {
                    File f = LyricPoster.writeToSharedDir(this, weekBmp);
                    if (f != null) LyricPoster.share(this, f);
                } catch (Exception e) { Toast.makeText(this, "分享失败：" + e.getMessage(), Toast.LENGTH_SHORT).show(); }
            });

            // Card 2: radar
            LinearLayout c2 = card("听感风格画像 · 六维雷达");
            TextView sub2 = label(analyzedCount > 0
                    ? "由 " + analyzedCount + " 首已本地解码曲目的 BPM、能量与调性计算得出"
                    : "还没有已解码的曲目特征；点下方按钮分析最近播放即可生成画像", 12);
            sub2.setPadding(0, dp(4), 0, 0);
            c2.addView(sub2);
            RadarView rv = new RadarView(this);
            rv.setData(currentScores, DIM_NAMES);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(238));
            rlp.topMargin = dp(8);
            c2.addView(rv, rlp);
            if (analyzedCount < 6) {
                TextView prog = label("", 12);
                prog.setId(0x1f0101);
                c2.addView(prog);
                addButtonRow(c2, "分析最近播放曲目生成画像", null, v -> analyzeRecent(prog), null, null);
            }

            // Card 3: persona
            LinearLayout c3 = card("我的听歌人格");
            TextView pName = label("「" + personaName + "」", 22);
            pName.setTypeface(null, android.graphics.Typeface.BOLD);
            pName.setTextColor(ThemeColors.accent(this));
            pName.setPadding(0, dp(6), 0, dp(6));
            c3.addView(pName);
            TextView pDesc = label(DESC[personaIdx], 13);
            pDesc.setLineSpacing(dp(3), 1f);
            c3.addView(pDesc);
            String artistLine = s.topArtistLine == null || s.topArtistLine.isEmpty()
                    ? "多听几首后解锁最常听艺人" : s.topArtistLine;
            TextView pMeta = label(String.format(java.util.Locale.US,
                    "平均节奏 %.0f BPM  ·  本周听歌 %d 分钟\n%s", avgBpm, s.weekMinutes, artistLine), 12);
            pMeta.setTextColor(getColor(R.color.text_secondary));
            pMeta.setLineSpacing(dp(5), 1f);
            pMeta.setPadding(0, dp(10), 0, 0);
            c3.addView(pMeta);
            addButtonRow(c3, "保存听歌人格海报", null, v -> savePersonaPoster(s, false), "分享给朋友", v -> savePersonaPoster(s, true));
        } finally {
            rendering = false;
        }
    }

    private void computeProfile() {
        List<AudioFeatureAnalyzer.Features> list = AudioFeatureAnalyzer.loadAllCached(this);
        analyzedCount = list.size();
        float[] sum = new float[6];
        float bpmSum = 0f;
        int bpmN = 0;
        for (AudioFeatureAnalyzer.Features f : list) {
            float e = 0f;
            if (f.energy != null && f.energy.length > 0) {
                for (float v : f.energy) e += v;
                e /= f.energy.length;
            }
            if (f.bpm >= 85f && f.bpm <= 120f) sum[0]++;
            sum[1] += Math.max(0f, Math.min(1f, e));
            if (f.bpm >= 115f) sum[2]++;
            if (f.bpm > 0 && f.bpm <= 90f) sum[3]++;
            String tm = f.timbreMain == null ? "" : f.timbreMain;
            if (tm.contains("低") || tm.contains("厚") || tm.contains("重") || tm.contains("暖")) sum[4]++;
            String kn = f.keyName == null ? "" : f.keyName;
            if (kn.length() > 1 && !kn.contains("小")) sum[5]++;
            if (f.bpm > 0) { bpmSum += f.bpm; bpmN++; }
        }
        for (int i = 0; i < 6; i++) {
            float ratio = analyzedCount == 0 ? 0f : sum[i] / analyzedCount;
            currentScores[i] = Math.round(Math.min(1f, ratio) * 100f);
        }
        avgBpm = bpmN > 0 ? bpmSum / bpmN : 0f;
        int best = 0;
        for (int i = 1; i < 6; i++) if (currentScores[i] > currentScores[best]) best = i;
        personaIdx = best;
        personaName = ARCHETYPE[best];
    }

    private void analyzeRecent(final TextView prog) {
        List<RecentStore.Entry> all = RecentStore.list(this);
        if (all.isEmpty()) {
            Toast.makeText(this, "最近播放还没有曲目，先去听几首吧", Toast.LENGTH_SHORT).show();
            return;
        }
        final int target = Math.min(12, all.size());
        final AtomicInteger done = new AtomicInteger(0);
        final AtomicInteger counted = new AtomicInteger(0);
        prog.setText("正在后台解码分析 0/" + target + "（首次约需 10–30 秒）…");
        for (int i = 0; i < target; i++) {
            AudioFeatureAnalyzer.analyzeAsync(this, all.get(i).asSong(), f -> {
                if (counted.getAndIncrement() < target) {
                    int d = done.incrementAndGet();
                    main.post(() -> {
                        prog.setText("正在后台解码分析 " + d + "/" + target + "…");
                        if (d >= target) main.postDelayed(this::renderAll, 350);
                    });
                }
            });
        }
        main.postDelayed(() -> {
            if (counted.get() < target) renderAll();
        }, 60000L);
    }

    private void savePersonaPoster(ListenStats.Summary s, final boolean share) {
        Toast.makeText(this, "正在绘制人格海报…", Toast.LENGTH_SHORT).show();
        final float[] scoresCopy = currentScores.clone();
        new Thread(() -> {
            try {
                Bitmap bmp = Bitmap.createBitmap(1080, 1440, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bmp);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                int accent = ThemeColors.accent(this);
                p.setShader(new LinearGradient(0, 0, 1080, 1440,
                        new int[]{Color.rgb(22, 26, 46), Color.rgb(42, 32, 78), Color.rgb(20, 22, 38)},
                        null, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, 1080, 1440, p);
                p.setShader(null);
                p.setColor(accent);
                c.drawCircle(920, 200, 210, withAlpha(p, 46));
                c.drawCircle(160, 1240, 260, withAlpha(p, 32));

                p.setTextSize(32); p.setColor(Color.argb(210, 255, 255, 255));
                c.drawText("VKeys 音乐 · 听歌人格报告", 76, 120, p);
                p.setTextSize(26); p.setColor(Color.argb(160, 255, 255, 255));
                c.drawText("LOCAL LISTENING PERSONA", 76, 164, p);

                p.setColor(accent); c.drawRoundRect(new RectF(76, 250, 268, 306), 28, 28, p);
                p.setColor(Color.WHITE); p.setTextSize(28);
                c.drawText("本周画像", 112, 289, p);

                p.setColor(Color.WHITE); p.setTextSize(76);
                c.drawText("「" + personaName + "」", 76, 430, p);
                p.setTextSize(30); p.setColor(Color.argb(220, 235, 238, 250));
                drawWrapped(c, p, DESC[personaIdx], 76, 506, 920, 46);

                for (int i = 0; i < 6; i++) {
                    float y = 650 + i * 84;
                    p.setTextSize(27); p.setColor(Color.argb(220, 255, 255, 255));
                    c.drawText(DIM_NAMES[i], 76, y + 8, p);
                    p.setColor(Color.argb(42, 255, 255, 255));
                    c.drawRoundRect(new RectF(280, y - 16, 920, y + 14), 15, 15, p);
                    p.setColor(accent);
                    c.drawRoundRect(new RectF(280, y - 16, 280 + Math.max(18f, scoresCopy[i] * 6.4f), y + 14), 15, 15, p);
                    p.setTextSize(25); p.setColor(Color.WHITE);
                    c.drawText(String.valueOf((int) scoresCopy[i]), 942, y + 9, p);
                }

                p.setColor(Color.argb(160, 255, 255, 255)); p.setTextSize(26);
                c.drawText(String.format(java.util.Locale.US, "平均节奏 %.0f BPM   ·   本周听歌 %d 分钟", avgBpm, s.weekMinutes),
                        76, 1240, p);
                c.drawText("基于本机音频分析生成 · 长按保存或转发给好友", 76, 1340, p);

                File f = LyricPoster.writeToSharedDir(this, bmp);
                main.post(() -> {
                    if (f == null) {
                        Toast.makeText(this, "海报生成失败", Toast.LENGTH_SHORT).show();
                    } else if (share) {
                        LyricPoster.share(this, f);
                    } else {
                        LyricPoster.saveToGallery(this, f);
                    }
                });
            } catch (Exception e) {
                main.post(() -> Toast.makeText(this, "海报生成出错：" + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        }, "persona-poster").start();
    }

    private static Paint withAlpha(Paint p, int alpha) {
        Paint q = new Paint(p);
        q.setColor(Color.argb(alpha, 255, 255, 255));
        return q;
    }

    private static void drawWrapped(Canvas c, Paint p, String text, float x, float y, float maxW, float lineH) {
        StringBuilder line = new StringBuilder();
        float cy = y;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (p.measureText(line.toString() + ch) > maxW && line.length() > 0) {
                c.drawText(line.toString(), x, cy, p);
                line.setLength(0);
                cy += lineH;
            }
            line.append(ch);
        }
        if (line.length() > 0) c.drawText(line.toString(), x, cy, p);
    }

    private LinearLayout card(String title) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        box.setLayoutParams(lp);
        box.setPadding(dp(16), dp(16), dp(16), dp(16));
        TextView t = label(title, 15);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        box.addView(t);
        content.addView(box);
        return box;
    }

    private TextView label(String text, float sp) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(getColor(R.color.text_primary));
        return t;
    }

    private void addButtonRow(LinearLayout parent, String left, String unused, View.OnClickListener l, String right, View.OnClickListener r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(14);
        row.setLayoutParams(rlp);
        row.addView(btn(left, l), weightLp(1f, r == null ? 0 : dp(10)));
        if (r != null) row.addView(btn(right, r), weightLp(1f, 0));
        parent.addView(row);
    }

    private LinearLayout.LayoutParams weightLp(float w, int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), w);
        lp.rightMargin = rightMargin;
        return lp;
    }

    private TextView btn(String text, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextSize(13f);
        b.setGravity(android.view.Gravity.CENTER);
        b.setBackgroundResource(R.drawable.bg_button_primary);
        b.setTextColor(Color.WHITE);
        b.setOnClickListener(l);
        return b;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Flat hexagon radar chart drawn with native Canvas; theme-aware via ThemeColors. */
    private static final class RadarView extends View {
        private float[] scores = new float[6];
        private String[] labels = new String[6];

        RadarView(Activity a) { super(a); }

        void setData(float[] s, String[] l) {
            if (s != null) scores = s.clone();
            labels = l;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f + dp(4);
            float radius = Math.min(getWidth(), getHeight()) * 0.34f;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            int accent = ThemeColors.accent(getContext());

            for (int ring = 1; ring <= 4; ring++) {
                float r = radius * ring / 4f;
                Path path = hex(cx, cy, r);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2f);
                p.setColor(Color.argb(40, 160, 165, 190));
                canvas.drawPath(path, p);
            }
            for (int i = 0; i < 6; i++) {
                double ang = Math.toRadians(-90 + i * 60);
                canvas.drawLine(cx, cy, (float) (cx + radius * Math.cos(ang)),
                        (float) (cy + radius * Math.sin(ang)), linePaint());
            }
            Path poly = new Path();
            for (int i = 0; i < 6; i++) {
                double ang = Math.toRadians(-90 + i * 60);
                float r = radius * (scores[i] / 100f);
                float px = (float) (cx + r * Math.cos(ang));
                float py = (float) (cy + r * Math.sin(ang));
                if (i == 0) poly.moveTo(px, py); else poly.lineTo(px, py);
            }
            poly.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(withAlphaColor(accent, 95));
            canvas.drawPath(poly, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4f);
            p.setColor(accent);
            canvas.drawPath(poly, p);

            p.setStyle(Paint.Style.FILL);
            p.setTextSize(sp(11));
            p.setTextAlign(Paint.Align.CENTER);
            int tc = getResources().getColor(R.color.text_secondary);
            for (int i = 0; i < 6; i++) {
                double ang = Math.toRadians(-90 + i * 60);
                float lr = radius + sp(24);
                float tx = (float) (cx + lr * Math.cos(ang));
                float ty = (float) (cy + lr * Math.sin(ang)) + sp(4);
                p.setColor(tc);
                String text = labels != null && i < labels.length ? labels[i] : "";
                canvas.drawText(text, tx, ty, p);
                p.setColor(accent);
                canvas.drawCircle((float) (cx + radius * (scores[i] / 100f) * Math.cos(ang)),
                        (float) (cy + radius * (scores[i] / 100f) * Math.sin(ang)), sp(3), p);
            }
        }

        private Paint linePaint() {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.argb(35, 160, 165, 190));
            p.setStrokeWidth(2f);
            return p;
        }
        private static int withAlphaColor(int c, int a) { return Color.argb(a, Color.red(c), Color.green(c), Color.blue(c)); }
        private static Path hex(float cx, float cy, float r) {
            Path path = new Path();
            for (int i = 0; i < 6; i++) {
                double ang = Math.toRadians(-90 + i * 60);
                float x = (float) (cx + r * Math.cos(ang));
                float y = (float) (cy + r * Math.sin(ang));
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            path.close();
            return path;
        }
        private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
        private float sp(float v) { return v * getResources().getDisplayMetrics().scaledDensity; }
    }
}
