package com.vkeys.music;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 播放页左滑进入的「音乐档案」页（位于三页 ViewPager 的最右侧 index=2）。
 *
 * <p>五个卡片板块：专辑封套（含 A/B 面与整专连播）、创作背景与专辑文案、本地音轨参数与可点击能量曲线、
 * 旋律音高轨迹、歌词韵脚与意象拆解。文本统一使用浅色以适配播放页深色沉浸背景。</p>
 */
public class MusicArchiveView extends ScrollView {

    private static final int WHITE = Color.WHITE;
    private static final int SUB = 0xCCFFFFFF;
    private static final int MUTED = 0x99FFFFFF;

    private final int accent;
    private final LinearLayout column;
    private final TextView headerSub;
    private final TextView albumTitle, albumMeta, albumTags, albumDesc, wikiText, rhymeTitle, rhymeChars, imageryText;
    private final LinearLayout tracksBox;
    private final TextView abToggleBtn;
    private final LinearLayout statsBox;
    private final EnergyCurveView energyView;
    private final PitchTrackView pitchView;
    private final TextView energyHint, pitchHint;

    private Song currentSong;
    private String boundKey = "";
    private MusicDossierApi.AlbumInfo albumInfo;
    private AudioFeatureAnalyzer.Features features;
    private List<LrcLine> lyrics = new ArrayList<>();
    private boolean abMode = false;
    private long positionMs = 0L;

    public MusicArchiveView(Context context) {
        super(context);
        accent = ThemeColors.accent(context);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setVerticalScrollBarEnabled(false);
        setClipToPadding(false);
        int padH = dp(16);
        setPadding(padH, dp(12), padH, dp(56));

        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        addView(column, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // 顶部标题栏
        LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(context);
        title.setText("音乐档案 · Music Dossier");
        title.setTextColor(WHITE);
        title.setTextSize(22f);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        head.addView(title);
        headerSub = new TextView(context);
        headerSub.setText("音乐档案 · 专辑背景与本地音轨参数");
        headerSub.setTextColor(SUB);
        headerSub.setTextSize(12f);
        headerSub.setPadding(0, dp(4), 0, dp(4));
        head.addView(headerSub);
        column.addView(head);

        // 1. 专辑卡
        LinearLayout albumContent = makeCard("专辑与曲目 Album");
        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        final CoverImageView albumCover = new CoverImageView(context);
        albumCover.setCornerRadiusDp(14);
        albumCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        topRow.addView(albumCover, new LinearLayout.LayoutParams(dp(96), dp(96)));

        LinearLayout metaBox = new LinearLayout(context);
        metaBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        mlp.leftMargin = dp(12);
        metaBox.setLayoutParams(mlp);
        albumTitle = t("专辑匹配中…", 15f, WHITE, true);
        albumTitle.setMaxLines(2);
        metaBox.addView(albumTitle);
        albumMeta = t("", 12f, SUB, false);
        albumMeta.setPadding(0, dp(4), 0, dp(4));
        albumMeta.setMaxLines(3);
        metaBox.addView(albumMeta);
        albumTags = t("", 11f, accent, true);
        albumTags.setMaxLines(2);
        metaBox.addView(albumTags);
        topRow.addView(metaBox);
        albumContent.addView(topRow);

        LinearLayout actionRow = new LinearLayout(context);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams arlp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        arlp.topMargin = dp(12);
        actionRow.setLayoutParams(arlp);

        TextView playAll = pill("▶ 整专顺序连播", true);
        playAll.setOnClickListener(v -> playAlbum(0));
        actionRow.addView(playAll, new LinearLayout.LayoutParams(0, dp(40), 1.25f));

        abToggleBtn = pill("A / B 面展示", false);
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        ablp.leftMargin = dp(8);
        actionRow.addView(abToggleBtn, ablp);
        abToggleBtn.setOnClickListener(v -> {
            abMode = !abMode;
            abToggleBtn.setText(abMode ? "切换普通列表" : "A / B 面展示");
            renderTrackRows();
        });
        albumContent.addView(actionRow);

        tracksBox = new LinearLayout(context);
        tracksBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(10);
        tracksBox.setLayoutParams(tlp);
        albumContent.addView(tracksBox);
        this.albumCoverRef = albumCover;

        // 2. 创作背景与文案卡
        LinearLayout bgContent = makeCard("创作背景与官方文案 Background");
        albumDesc = bodyText("正在读取专辑文案与百科背景…");
        bgContent.addView(albumDesc);
        wikiText = bodyText("");
        wikiText.setTextColor(SUB);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        wlp.topMargin = dp(10);
        wikiText.setLayoutParams(wlp);
        wikiText.setVisibility(GONE);
        bgContent.addView(wikiText);
        albumDesc.setMaxLines(4);
        wikiText.setMaxLines(4);
        bgExpandBtn = pill("展开全文 ▾", false);
        LinearLayout.LayoutParams ebl = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        ebl.topMargin = dp(10);
        bgExpandBtn.setLayoutParams(ebl);
        bgExpandBtn.setVisibility(GONE);
        bgExpandBtn.setOnClickListener(v -> toggleBgExpand());
        bgContent.addView(bgExpandBtn);

        // 3. 本地音轨参数与能量曲线卡
        LinearLayout paramContent = makeCard("本地音轨参数 Audio DNA");
        statsBox = new LinearLayout(context);
        statsBox.setOrientation(LinearLayout.VERTICAL);
        paramContent.addView(statsBox);
        resetStatsPlaceholder("正在本地解码音频并计算参数…\n首次分析约需 8–20 秒，算过一次后永久秒开");

        energyView = new EnergyCurveView(context);
        energyView.setFeatures(null, startSec(), 60);
        energyView.setSeekHandler(ms -> PlaybackLauncher.sendIntAction(getContext(),
                PlaybackService.ACTION_SEEK, PlaybackService.EXTRA_SEEK_MS, (int) ms));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, dp(118));
        elp.topMargin = dp(12);
        paramContent.addView(energyView, elp);

        energyHint = bodyText("能量曲线与高能高潮段示意：本地估算数据。");
        energyHint.setTextSize(11f);
        energyHint.setTextColor(MUTED);
        paramContent.addView(energyHint);

        TextView simTitle = t("听起来像这首歌 · 音色相近", 13f, accent, true);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        stlp.topMargin = dp(18);
        simTitle.setLayoutParams(stlp);
        paramContent.addView(simTitle);

        simBox = new LinearLayout(context);
        simBox.setOrientation(LinearLayout.VERTICAL);
        paramContent.addView(simBox);

        LinearLayout simBtns = new LinearLayout(context);
        simBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        sblp.topMargin = dp(10);
        simBtns.setLayoutParams(sblp);
        simPlayAllBtn = pill("▶ 一键连播相似曲", true);
        simBtns.addView(simPlayAllBtn, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.3f));
        TextView simWarmBtn = pill("↻ 扩充曲池", false);
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        slp2.leftMargin = dp(8);
        simBtns.addView(simWarmBtn, slp2);
        simPlayAllBtn.setOnClickListener(v -> playSimilarList());
        simWarmBtn.setOnClickListener(v -> warmSimilarPool());
        paramContent.addView(simBtns);
        renderSimilarSongs();

        // 4. 旋律音高轨迹卡（独立一张卡）
        LinearLayout pitchCardContent = makeCard("旋律音高轨迹 Pitch Line");
        pitchView = new PitchTrackView(context);
        pitchView.setFeatures(null, 0, 60);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, dp(112));
        plp.topMargin = dp(4);
        pitchCardContent.addView(pitchView, plp);
        pitchHint = bodyText("横轴为时间、纵轴为音高（白线为播放进度），空白处代表伴奏或弱基频段。");
        pitchHint.setTextSize(11f);
        pitchHint.setTextColor(MUTED);
        pitchCardContent.addView(pitchHint);

        // 5. 韵脚与意象卡
        LinearLayout rhymeContent = makeCard("歌词韵脚与意象 Rhyme & Imagery");
        rhymeTitle = t("歌词加载后自动分析", 14f, WHITE, true);
        rhymeContent.addView(rhymeTitle);
        rhymeChars = bodyText("");
        rhymeChars.setTextColor(accent);
        rhymeChars.setPadding(0, dp(6), 0, 0);
        rhymeContent.addView(rhymeChars);
        imageryText = bodyText("");
        imageryText.setPadding(0, dp(8), 0, 0);
        rhymeContent.addView(imageryText);

        // 按顺序加入五张卡：专辑 / 背景 / 参数(含能量曲线) / 音高轨迹 / 韵脚意象
        // makeCard 内部已自动把卡片添加到 column
    }

    private CoverImageView albumCoverRef;
    private TextView bgExpandBtn;
    private boolean bgExpanded = false;
    private LinearLayout simBox;
    private TextView simPlayAllBtn;

    private int startSec() {
        return features != null ? features.startSec : 0;
    }

    private LinearLayout makeCard(String title) {
        LinearLayout outer = new LinearLayout(getContext());
        outer.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(0x2BFFFFFF);
        bg.setStroke(dp(1), 0x38FFFFFF);
        outer.setBackground(bg);
        int p = dp(16);
        outer.setPadding(p, dp(14), p, dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        column.addView(outer, lp);

        TextView t = t(title, 13f, accent, true);
        t.setLetterSpacing(0.04f);
        outer.addView(t);
        return outer;
    }

    private TextView t(String text, float sp, int color, boolean bold) {
        TextView v = new TextView(getContext());
        v.setText(text);
        v.setTextSize(sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        return v;
    }

    private TextView bodyText(String text) {
        TextView v = t(text, 12.5f, SUB, false);
        v.setLineSpacing(dp(3), 1.2f);
        return v;
    }

    private TextView pill(String text, boolean primary) {
        TextView v = t(text, 12f, primary ? Color.WHITE : WHITE, true);
        v.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        if (primary) bg.setColor(accent);
        else { bg.setColor(0x22FFFFFF); bg.setStroke(dp(1), 0x55FFFFFF); }
        v.setBackground(bg);
        return v;
    }

    public void bindSong(Song song, List<LrcLine> lyricList) {
        if (song == null) return;
        String key = (song.mid == null ? "" : song.mid) + "|" + song.title + "|" + song.artist;
        lyrics = lyricList != null ? new ArrayList<>(lyricList) : new ArrayList<>();
        headerSub.setText(song.title + " · " + song.artist);

        // 韵脚与意象每次都即时按最新歌词刷新（含翻译追加后的歌词原文不受影响）
        LyricRhyme.Result rr = LyricRhyme.analyze(lyrics);
        rhymeTitle.setText(rr.validLines > 0
                ? "主押「" + rr.mainRhyme + "」 · 韵脚覆盖率 " + rr.rhymeRate + "%"
                : rr.mainRhyme);
        rhymeChars.setText(rr.endCharsText.length() > 2 ? "韵脚字：" + rr.endCharsText : "韵脚字：—");
        imageryText.setText("常见意象：" + rr.imageryText);

        if (key.equals(boundKey)) {
            // 切回本页时若还没有数据则补触发加载
            if (features == null) requestFeatures(song, key);
            if (albumInfo == null) requestAlbum(song, key);
            return;
        }
        boundKey = key;
        currentSong = song;
        albumInfo = null;
        features = null;
        renderSimilarSongs();
        abMode = false;
        abToggleBtn.setText("A / B 面展示");
        albumCoverRef.setImageDrawable(null);
        albumTitle.setText("正在匹配专辑…");
        albumMeta.setText("根据歌名与歌手检索公开专辑资料");
        albumTags.setText("");
        tracksBox.removeAllViews();
        tracksBox.addView(bodyText("专辑曲目加载中…"));
        albumDesc.setText("正在读取官方专辑文案与百科创作背景…");
        wikiText.setVisibility(GONE);
        bgExpanded = false;
        albumDesc.setMaxLines(4);
        wikiText.setMaxLines(4);
        if (bgExpandBtn != null) bgExpandBtn.setVisibility(GONE);
        resetStatsPlaceholder("正在本地解码音频并计算参数…\n首次分析约需 8–20 秒，之后永久秒开");
        energyView.setFeatures(null, 0, 60);
        pitchView.setFeatures(null, 0, 60);
        energyHint.setText("能量曲线将在本地音频分析完成后展示。");
        pitchHint.setText("旋律音高轨迹将在本地音频分析完成后展示。");

        requestAlbum(song, key);
        requestFeatures(song, key);
    }

    private void requestAlbum(Song song, String key) {
        MusicDossierApi.fetchAsync(getContext(), song, info -> {
            if (!key.equals(boundKey)) return;
            if (info == null) {
                albumTitle.setText(song.album != null && !song.album.trim().isEmpty() ? song.album : "暂未获取到专辑详情");
                albumMeta.setText("歌手：" + (song.artist == null ? "" : song.artist) + "\n网络波动或接口暂时受限，可点击下方重试");
                tracksBox.removeAllViews();
                tracksBox.addView(bodyText("曲目表暂未拉取成功。"));
                albumDesc.setText("官方文案本次加载未完成。");
                TextView retry = pill("重新加载专辑与背景", true);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(38));
                tracksBox.addView(retry, rlp);
                retry.setOnClickListener(v -> requestAlbum(song, key));
                wikiText.setVisibility(GONE);
                return;
            }
            albumInfo = info;
            String coverUrl = !info.coverUrl.isEmpty() ? info.coverUrl
                    : (currentSong != null ? currentSong.cover : "");
            if (!coverUrl.isEmpty()) ImageLoader.load(coverUrl, albumCoverRef);
            albumTitle.setText(info.albumName.isEmpty() ? (song.album != null && !song.album.isEmpty() ? song.album : song.title) : info.albumName);
            StringBuilder meta = new StringBuilder();
            if (!info.artistName.isEmpty()) meta.append(info.artistName);
            if (!info.publishDate.isEmpty()) {
                if (meta.length() > 0) meta.append("\n");
                meta.append("发行：").append(info.publishDate);
            }
            if (!info.company.isEmpty()) {
                if (meta.length() > 0) meta.append("\n");
                meta.append("厂牌：").append(info.company);
            }
            albumMeta.setText(meta.length() > 0 ? meta.toString() : "未找到详细发行信息");
            albumTags.setText(info.tags.isEmpty() ? "" : "标签：" + info.tags);

            tracksBox.removeAllViews();
            if (!info.tracks.isEmpty()) {
                renderTrackRows();
            } else {
                tracksBox.addView(bodyText("未匹配到公开专辑曲目表（可点上方「整专顺序连播」或使用当前播放队列）。"));
            }

            if (!info.description.isEmpty()) {
                albumDesc.setText("【官方专辑文案】\n" + info.description);
            } else {
                albumDesc.setText(info.wikiText.isEmpty() ? "该专辑暂未收录官方介绍文案（可点下方按钮重新检索）。" : "该专辑未单独附官方介绍，创作背景见下方百科摘要。");
            }
            if (!info.wikiText.isEmpty()) {
                wikiText.setVisibility(VISIBLE);
                wikiText.setText("【创作背景摘要 · 百度百科】\n" + info.wikiText);
            } else {
                wikiText.setVisibility(GONE);
            }
            applyBgCollapseState();
        });
    }

    private void requestFeatures(Song song, String key) {
        AudioFeatureAnalyzer.analyzeAsync(getContext(), song, f -> {
            if (!key.equals(boundKey)) return;
            if (f == null) {
                resetStatsPlaceholder("暂时未能解码当前音轨用于分析。\n若是刚切换歌曲，流地址还在准备中，可稍等几秒点下方按钮重试。");
                TextView retry = pill("重新分析音轨参数", true);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT, dp(38));
                rlp.topMargin = dp(8);
                statsBox.addView(retry, rlp);
                retry.setOnClickListener(v -> requestFeatures(currentSong, boundKey));
                return;
            }
            features = f;
            renderStats(f);
            renderSimilarSongs();
            energyView.setFeatures(f.energy, f.startSec, f.windowSec);
            pitchView.setFeatures(f.pitchMidi, f.startSec, f.windowSec);
            energyView.setPositionMs(positionMs);
            pitchView.setPositionMs(positionMs);
            energyHint.setText(String.format(Locale.US,
                    "能量曲线（区间 %s – %s，点曲线任意位置直接跳转播放；金色底=高能高潮段）",
                    fmtTime(f.startSec), fmtTime(f.startSec + f.windowSec)));
            pitchHint.setText("旋律音高轨迹：纵轴为音名音高、白线为播放进度位置，实时显示当前唱到的音名。");
        });
    }

    private void resetStatsPlaceholder(String text) {
        statsBox.removeAllViews();
        statsBox.addView(bodyText(text));
    }

    private void renderStats(AudioFeatureAnalyzer.Features f) {
        statsBox.removeAllViews();
        addStatPair(f.bpm > 0 ? Math.round(f.bpm) + " BPM" : "—", "节拍速度（本地估算）",
                f.keyName, "调性估算匹配 " + f.keyConf + "%");
        addStatPair(f.rangeText, f.octaveSpanText,
                f.loudnessDb, "动态范围 " + f.dynamicText);
        addStatPair(f.timbreMain, f.timbreSub, "♫ 同律动找歌", "BPM ±10 相似曲一键成队", true);
    }

    private void addStatPair(String v1, String s1, String v2, String s2, boolean lastButton) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        row.addView(makeCell(v1, s1, false), weightedLp(true));
        row.addView(makeCell(v2, s2, lastButton), weightedLp(false));
        statsBox.addView(row, rlp);
    }

    private void addStatPair(String v1, String s1, String v2, String s2) {
        addStatPair(v1, s1, v2, s2, false);
    }

    private LinearLayout.LayoutParams weightedLp(boolean first) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(72), 1f);
        if (!first) lp.leftMargin = dp(8);
        lp.rightMargin = 0;
        return lp;
    }

    private LinearLayout makeCell(String value, String sub, boolean actionButton) {
        LinearLayout cell = new LinearLayout(getContext());
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(actionButton ? ThemeColors.accentSoft(accent) : 0x33000000);
        bg.setStroke(dp(1), actionButton ? accent : 0x22FFFFFF);
        cell.setBackground(bg);

        TextView v = t(value, value.length() > 9 ? 13f : 15f, actionButton ? accent : WHITE, true);
        v.setGravity(Gravity.CENTER);
        v.setMaxLines(2);
        cell.addView(v);
        TextView s = t(sub, 10f, actionButton ? SUB : MUTED, false);
        s.setGravity(Gravity.CENTER);
        s.setPadding(0, dp(3), 0, 0);
        cell.addView(s);

        if (actionButton) {
            cell.setOnClickListener(btn -> findSimilarBpmTracks());
        }
        return cell;
    }

    private void findSimilarBpmTracks() {
        playSimilarList();
    }

    private void toggleBgExpand() {
        bgExpanded = !bgExpanded;
        int maxLines = bgExpanded ? Integer.MAX_VALUE : 4;
        albumDesc.setMaxLines(maxLines);
        wikiText.setMaxLines(maxLines);
        bgExpandBtn.setText(bgExpanded ? "收起背景文案 ▴" : "展开全文 ▾");
    }

    /** 默认收起保留约 4 行；只有文案合计超过约 95 字时才给出展开按钮。 */
    private void applyBgCollapseState() {
        bgExpanded = false;
        albumDesc.setMaxLines(4);
        wikiText.setMaxLines(4);
        if (bgExpandBtn != null) {
            bgExpandBtn.setText("展开全文 ▾");
            int len = albumDesc.getText().length()
                    + (wikiText.getVisibility() == VISIBLE ? wikiText.getText().length() : 0);
            bgExpandBtn.setVisibility(len > 95 ? VISIBLE : GONE);
        }
    }

    private static final class SimItem {
        Song song;
        String why;
        float score;
        SimItem(Song s, String w, float sc) { song = s; why = w; score = sc; }
    }

    private float energyAvg(AudioFeatureAnalyzer.Features f) {
        if (f == null || f.energy == null || f.energy.length == 0) return 0.5f;
        float s = 0f;
        for (float v : f.energy) s += v;
        return s / f.energy.length;
    }

    private List<SimItem> computeSimilarItems() {
        List<SimItem> out = new ArrayList<>();
        if (features == null || features.bpm <= 0f) return out;
        final float curBpm = features.bpm;
        final float curEnergy = energyAvg(features);
        final String curKey = features.keyName == null ? "" : features.keyName;
        List<AudioFeatureAnalyzer.Features> pool = AudioFeatureAnalyzer.loadAllCached(getContext());
        List<SimItem> tmp = new ArrayList<>();
        for (AudioFeatureAnalyzer.Features f : pool) {
            if (currentSong != null && (f.songTitle.equals(currentSong.title)
                    || (!f.songMid.isEmpty() && f.songMid.equals(currentSong.mid)))) continue;
            float bpmDiff = Math.abs(f.bpm - curBpm);
            if (bpmDiff > 28f) continue;
            float eDiff = Math.abs(energyAvg(f) - curEnergy);
            boolean sameKey = !curKey.isEmpty() && !"—".equals(curKey) && curKey.equals(f.keyName);
            float score = bpmDiff * 2f + eDiff * 45f - (sameKey ? 5f : 0f);
            String why = Math.round(f.bpm) + " BPM" + (sameKey ? " · 同调" : (bpmDiff <= 5f ? " · 节奏极近" : " · 能量相近"));
            tmp.add(new SimItem(new Song("", f.songMid, f.songTitle, f.songArtist, "", "", "", 0), why, score));
        }
        java.util.Collections.sort(tmp, (a, b) -> Float.compare(a.score, b.score));
        for (int i = 0; i < Math.min(6, tmp.size()); i++) out.add(tmp.get(i));
        return out;
    }

    private void renderSimilarSongs() {
        if (simBox == null) return;
        simBox.removeAllViews();
        final List<SimItem> items = computeSimilarItems();
        if (features == null || features.bpm <= 0f) {
            simBox.addView(bodyText("当前曲节奏参数分析完成后，这里会按 BPM、能量与调性找出音色相近的歌。"));
            return;
        }
        if (items.isEmpty()) {
            simBox.addView(bodyText("曲池还在积累：点下方「↻ 扩充曲池」在后台分析几首最近播放的歌，这里就会出现同调、同速度、同能量的相似曲目。"));
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            final int idx = i;
            final SimItem item = items.get(i);
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(android.R.drawable.list_selector_background);
            row.setClickable(true);
            row.setPadding(dp(12), dp(9), dp(12), dp(9));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(6);
            row.setLayoutParams(rlp);

            LinearLayout meta = new LinearLayout(getContext());
            meta.setOrientation(LinearLayout.VERTICAL);
            TextView st = t(item.song.title, 13f, WHITE, true);
            st.setMaxLines(1);
            st.setEllipsize(android.text.TextUtils.TruncateAt.END);
            meta.addView(st);
            TextView sa = t(item.song.artist, 11f, MUTED, false);
            sa.setMaxLines(1);
            meta.addView(sa);
            row.addView(meta, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

            TextView w = t(item.why, 10.5f, accent, true);
            w.setPadding(dp(8), 0, 0, 0);
            row.addView(w);
            row.setOnClickListener(v -> playSimilarAt(idx));
            simBox.addView(row);
        }
    }

    private void playSimilarAt(int index) {
        List<SimItem> items = computeSimilarItems();
        if (items.isEmpty()) {
            Toast.makeText(getContext(), "相似曲池还在积累，可先点「↻ 扩充曲池」", Toast.LENGTH_SHORT).show();
            return;
        }
        List<Song> queue = new ArrayList<>();
        for (SimItem it : items) queue.add(it.song);
        Activity act = asActivity();
        if (act != null) ResolvingPlayback.playResilient(act, queue, Math.max(0, Math.min(index, queue.size() - 1)));
    }

    private void playSimilarList() {
        List<SimItem> items = computeSimilarItems();
        if (items.isEmpty()) {
            if (features == null || features.bpm <= 0f) {
                Toast.makeText(getContext(), "音轨参数还在分析中，请稍候", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(getContext(), "相似曲池还在积累，先点下方「↻ 扩充曲池」后台分析几首吧", Toast.LENGTH_LONG).show();
            }
            return;
        }
        playSimilarAt(0);
        Toast.makeText(getContext(), "已串起 " + items.size() + " 首音色相近的歌", Toast.LENGTH_SHORT).show();
    }

    private void warmSimilarPool() {
        List<RecentStore.Entry> recents = RecentStore.list(getContext());
        if (recents.isEmpty()) {
            Toast.makeText(getContext(), "最近播放还没有记录，先多听几首歌再来扩充", Toast.LENGTH_SHORT).show();
            return;
        }
        int n = Math.min(16, recents.size());
        for (int i = 0; i < n; i++) {
            AudioFeatureAnalyzer.warmUpAsync(getContext(), recents.get(i).asSong());
        }
        Toast.makeText(getContext(), "已在后台排队分析最近 " + n + " 首的音色参数（约 30–60 秒），完成后自动刷新", Toast.LENGTH_LONG).show();
        simBox.postDelayed(this::renderSimilarSongs, 25000L);
        simBox.postDelayed(this::renderSimilarSongs, 55000L);
    }

    private void renderTrackRows() {
        tracksBox.removeAllViews();
        if (albumInfo == null || albumInfo.tracks.isEmpty()) return;
        List<Song> tracks = albumInfo.tracks;
        if (!abMode) {
            for (int i = 0; i < Math.min(40, tracks.size()); i++) {
                tracksBox.addView(trackRow(tracks.get(i), i + 1, i));
            }
        } else {
            int mid = (tracks.size() + 1) / 2;
            tracksBox.addView(sideHeader("SIDE A · A 面（前 " + mid + " 首）"));
            for (int i = 0; i < mid && i < 40; i++) tracksBox.addView(trackRow(tracks.get(i), i + 1, i));
            tracksBox.addView(sideHeader("SIDE B · B 面（后 " + (tracks.size() - mid) + " 首）"));
            for (int i = mid; i < tracks.size() && i < 50; i++) {
                tracksBox.addView(trackRow(tracks.get(i), i + 1, i));
            }
        }
        if (tracks.size() > (abMode ? 50 : 40)) {
            TextView more = bodyText("… 完整专辑共 " + tracks.size() + " 首，点上方「整专顺序连播」从头完整播放");
            more.setTextColor(MUTED);
            tracksBox.addView(more);
        }
    }

    private TextView sideHeader(String label) {
        TextView t = t(label, 11f, accent, true);
        t.setPadding(0, dp(10), 0, dp(4));
        return t;
    }

    private View trackRow(Song song, int num, final int index) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(9), 0, dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        row.setLayoutParams(lp);
        row.setBackgroundResource(android.R.drawable.list_selector_background);

        TextView no = t(num < 10 ? "0" + num : String.valueOf(num), 12f, accent, true);
        row.addView(no, new LinearLayout.LayoutParams(dp(30), LayoutParams.WRAP_CONTENT));
        TextView name = t(song.title, 13f, WHITE, false);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        nlp.rightMargin = dp(8);
        row.addView(name, nlp);
        TextView dur = t(song.durationSec > 0 ? fmtTime(song.durationSec) : "", 11f, MUTED, false);
        row.addView(dur);

        row.setOnClickListener(v -> {
            if (albumInfo != null && !albumInfo.tracks.isEmpty() && asActivity() != null) {
                ResolvingPlayback.playResilient(asActivity(), new ArrayList<>(albumInfo.tracks),
                        Math.min(index, albumInfo.tracks.size() - 1));
            }
        });
        return row;
    }

    private void playAlbum(int index) {
        Activity act = asActivity();
        if (albumInfo == null || albumInfo.tracks.isEmpty()) {
            Toast.makeText(getContext(), "专辑曲目还在加载或暂未匹配到", Toast.LENGTH_SHORT).show();
            return;
        }
        if (act != null) ResolvingPlayback.playResilient(act, new ArrayList<>(albumInfo.tracks), index);
    }

    private Activity asActivity() {
        return getContext() instanceof Activity ? (Activity) getContext() : null;
    }

    public void updatePosition(long ms) {
        positionMs = ms;
        energyView.setPositionMs(ms);
        pitchView.setPositionMs(ms);
    }

    private static String fmtTime(int sec) {
        return (sec / 60) + ":" + String.format(Locale.US, "%02d", Math.max(0, sec % 60));
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ---------------- 内部绘制组件：能量曲线（可点击 seek）与音高轨迹 ----------------

    private static final class EnergyCurveView extends View {
        private float[] energy;
        private int startSec, windowSec = 60;
        private long posMs = 0;
        private interface Seek { void to(long ms); }
        private Seek seekHandler;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        EnergyCurveView(Context c) {
            super(c);
            setBackgroundColor(Color.TRANSPARENT);
        }

        void setSeekHandler(Seek s) { this.seekHandler = s; }

        void setFeatures(float[] e, int s, int w) {
            energy = e;
            startSec = s;
            windowSec = Math.max(1, w);
            invalidate();
        }

        void setPositionMs(long ms) { posMs = ms; invalidate(); }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            float padL = dp(6), padR = dp(6), top = dp(8), bottom = dp(24);
            float cw = w - padL - padR, ch = h - top - bottom;
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setColor(0x26000000);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x26000000);
            canvas.drawRoundRect(0, 0, w, h, dp(14), dp(14), p);

            if (energy == null || energy.length == 0) {
                p.setColor(MUTED);
                p.setTextSize(sp(11));
                p.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("本地音频能量曲线待生成", w / 2f, h / 2f, p);
                return;
            }
            int n = energy.length;
            // 高能高潮段着色带（能量高于均值 1.22 倍）
            float mean = 0f;
            for (float e : energy) mean += e;
            mean /= n;
            p.setColor(0x33FFD97A);
            int segStart = -1;
            for (int i = 0; i <= n; i++) {
                boolean hot = i < n && energy[i] >= mean * 1.22f;
                if (hot && segStart < 0) segStart = i;
                if ((!hot || i == n) && segStart >= 0) {
                    if (i - segStart >= 4) {
                        float x0 = padL + cw * segStart / n;
                        float x1 = padL + cw * i / n;
                        canvas.drawRect(x0, top, x1, top + ch, p);
                    }
                    segStart = -1;
                }
            }

            Path line = new Path();
            for (int i = 0; i < n; i++) {
                float x = padL + cw * (n <= 1 ? 0f : i / (float) (n - 1));
                float y = top + ch - ch * Math.min(1f, Math.max(0.06f, energy[i])) * 0.88f;
                if (i == 0) line.moveTo(x, y); else line.lineTo(x, y);
            }
            Path fill = new Path(line);
            fill.lineTo(padL + cw, top + ch);
            fill.lineTo(padL, top + ch);
            fill.close();
            Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
            fillP.setShader(new LinearGradient(0, top, 0, top + ch,
                    ThemeColors.accentSoft(ThemeColors.accent(getContext())) | 0xAA000000,
                    Color.TRANSPARENT, Shader.TileMode.CLAMP));
            canvas.drawPath(fill, fillP);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setColor(accentOfView());
            canvas.drawPath(line, p);
            p.setStyle(Paint.Style.FILL);

            // 时间刻度
            p.setTextSize(sp(10));
            p.setColor(SUB);
            p.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(fmtTime(startSec), padL, h - dp(7), p);
            p.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(fmtTime(startSec + windowSec), w - padR, h - dp(7), p);

            // 播放位置光标
            float posSec = posMs / 1000f;
            if (posSec >= startSec && posSec <= startSec + windowSec) {
                float cx = padL + cw * (posSec - startSec) / windowSec;
                p.setColor(WHITE);
                p.setStrokeWidth(dp(2));
                canvas.drawLine(cx, top, cx, top + ch, p);
            }
        }

        private int accentOfView() {
            return ThemeColors.accent(getContext());
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                float w = getWidth() - dp(12);
                float ratio = Math.max(0f, Math.min(1f, (event.getX() - dp(6)) / Math.max(1f, w)));
                long targetSec = startSec + Math.round(ratio * windowSec);
                if (seekHandler != null) seekHandler.to(targetSec * 1000L);
                Toast.makeText(getContext(), "已跳转到 " + fmtTime((int) targetSec), Toast.LENGTH_SHORT).show();
                return true;
            }
            return true;
        }

        private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
        private float sp(float v) { return v * getResources().getDisplayMetrics().scaledDensity; }
    }

    private static final class PitchTrackView extends View {
        private float[] pitch;
        private int startSec, windowSec = 60;
        private long posMs = 0;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        PitchTrackView(Context c) { super(c); }

        void setFeatures(float[] arr, int s, int w) {
            pitch = arr;
            startSec = s;
            windowSec = Math.max(1, w);
            invalidate();
        }

        void setPositionMs(long ms) { posMs = ms; invalidate(); }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setColor(0x26000000);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x26000000);
            canvas.drawRoundRect(0, 0, w, h, dp(14), dp(14), p);

            if (pitch == null || pitch.length == 0) {
                p.setColor(MUTED);
                p.setTextSize(sp(11));
                p.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("旋律音高轨迹待生成", w / 2f, h / 2f, p);
                return;
            }
            float minM = 1000, maxM = -1;
            for (float m : pitch) if (m > 0) { if (m < minM) minM = m; if (m > maxM) maxM = m; }
            if (maxM < minM) {
                p.setColor(MUTED);
                p.setTextSize(sp(11));
                p.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("本区间以伴奏为主，未检出明显人声基频", w / 2f, h / 2f, p);
                return;
            }
            minM = (float) Math.floor(minM) - 1.5f;
            maxM = (float) Math.ceil(maxM) + 1.5f;
            float padL = dp(34), padR = dp(12), top = dp(14), bottom = dp(14);
            float cw = w - padL - padR, ch = h - top - bottom;

            // 水平音高参考线与音名刻度（取范围内 4 条）
            p.setStrokeWidth(1f);
            p.setTextSize(sp(10));
            for (int i = 0; i <= 3; i++) {
                float my = minM + (maxM - minM) * i / 3f;
                float y = top + ch - ch * (my - minM) / (maxM - minM);
                p.setColor(0x26FFFFFF);
                canvas.drawLine(padL, y, w - padR, y, p);
                p.setColor(SUB);
                p.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(AudioFeatureAnalyzer.midiName(Math.round(my)), padL - dp(4), y + dp(3), p);
            }

            int n = pitch.length;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0xFFFFD97A);
            float px = -1, py = 0;
            for (int i = 0; i < n; i++) {
                float m = pitch[i];
                if (m <= 0) { px = -1; continue; }
                float x = padL + cw * i / Math.max(1f, n - 1f);
                float y = top + ch - ch * (m - minM) / (maxM - minM);
                if (px >= 0) canvas.drawLine(px, py, x, y, p);
                px = x; py = y;
            }
            p.setStyle(Paint.Style.FILL);

            // 播放位置光标与当前音名
            float posSec = posMs / 1000f;
            String curNote = "—";
            if (posSec >= startSec && posSec <= startSec + windowSec) {
                float cx = padL + cw * (posSec - startSec) / windowSec;
                p.setColor(WHITE);
                p.setStrokeWidth(dp(2));
                canvas.drawLine(cx, top, cx, top + ch, p);
                int idx = Math.round((posSec - startSec) / windowSec * (n - 1));
                if (idx >= 0 && idx < n && pitch[idx] > 0) curNote = AudioFeatureAnalyzer.midiName(Math.round(pitch[idx]));
            }
            p.setTextSize(sp(12));
            p.setColor(0xFFFFD97A);
            p.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("当前音：" + curNote, w - dp(10), dp(13), p);
        }

        private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
        private float sp(float v) { return v * getResources().getDisplayMetrics().scaledDensity; }
    }
}
