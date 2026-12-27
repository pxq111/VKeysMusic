package com.vkeys.music;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import android.widget.LinearLayout;
import android.widget.EditText;
import android.view.Window;
import android.view.ViewGroup;
import android.view.Gravity;
import android.text.TextWatcher;
import android.text.Editable;
import android.os.Looper;
import android.os.Handler;
import android.graphics.drawable.ColorDrawable;
import android.graphics.Color;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.app.Dialog;
import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Detail page for the local playlists of the 我的歌单 tab.
 *
 * <p>Two sources share this screen:</p>
 * <ul>
 *   <li>{@link #EXTRA_PLAYLIST_ID} = {@code liked} - the fixed "我喜欢的音乐" entry. Its tracks
 *       are read live from {@link Favorites}, so un-hearting a song in the player is reflected
 *       as soon as the page resumes. This entry cannot be deleted.</li>
 *   <li>any other id - a playlist created on this device and stored in {@link PlaylistStore};
 *       it can be renamed (implicitly, by creating a new one) or deleted here.</li>
 * </ul>
 *
 * <p>All reads happen on the UI thread on purpose: the store is a small JSON blob in
 * SharedPreferences and every call is a single committed read, which is far cheaper than the
 * thread hop and the lifecycle races an async load would introduce.</p>
 */
public class PlaylistDetailActivity extends Activity {
    public static final String EXTRA_PLAYLIST_ID = "playlist_id";
    /** The fixed favourites entry; it is not stored in {@link PlaylistStore}. */
    public static final String LIKED_ID = "liked";

    private PlaylistStore store;
    private String playlistId;
    private String playlistName = "";
    private boolean liked;
    private boolean newYear;

    private TextView name;
    private TextView meta;
    private TextView emptyHint;
    private CoverImageView cover;
    private ListView list;
    private Button playAll;
    private SongAdapter adapter;
    private final List<Song> songs = new ArrayList<>();
    private final List<Song> allSongs = new ArrayList<>();
    private String artistFilter = "";
    private EditText searchInput;
    private LinearLayout artistChips;
    private View artistScroll;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final NewYearTracks.Listener newYearListener = (updated, done, total) -> {
        if (!newYear || isFinishing()) return;
        allSongs.clear();
        allSongs.addAll(updated);
        applyFilter();
        refreshMeta(done, total);
        updateCover();
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_playlist);
        store = new PlaylistStore(this);
        playlistId = getIntent().getStringExtra(EXTRA_PLAYLIST_ID);
        liked = LIKED_ID.equals(playlistId);
        newYear = NewYearTracks.PLAYLIST_ID.equals(playlistId);

        ImageButton back = findViewById(R.id.backButton);
        ImageButton delete = findViewById(R.id.deleteButton);
        name = findViewById(R.id.playlistName);
        meta = findViewById(R.id.playlistMeta);
        cover = findViewById(R.id.playlistCover);
        list = findViewById(R.id.songList);
        playAll = findViewById(R.id.playAllButton);
        emptyHint = findViewById(R.id.playlistEmpty);

        back.setOnClickListener(v -> finish());
        delete.setOnClickListener(v -> confirmDelete());
        cover.setCornerRadiusDp(12);

        adapter = new SongAdapter(this, songs);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id1) -> {
            if (position < 0 || position >= songs.size()) return;
            ResolvingPlayback.playResilient(this, new ArrayList<>(songs), position);
        });
        list.setOnItemLongClickListener((parent, view, position, id1) -> {
            // Long-press to un-heart (favourites) or to remove one track (local playlists).
            if (position < 0 || position >= songs.size()) return false;
            if (newYear) return true; // 元旦限定歌单曲目写死，不可长按移除
            if (liked) confirmUnfavorite(songs.get(position));
            else confirmRemoveSong(songs.get(position));
            return true;
        });
        playAll.setOnClickListener(v -> {
            if (!songs.isEmpty()) ResolvingPlayback.play(this, new ArrayList<>(songs), 0);
        });
        View batchBtn = findViewById(R.id.batchDownloadButton);
        if (batchBtn != null) {
            batchBtn.setOnClickListener(v -> confirmBatchDownload());
        }

        // The favourites entry is a live view of the hearts; it is never stored, never deleted.
        delete.setVisibility(View.GONE);
        View manageBtn = findViewById(R.id.manageButton);
        if (manageBtn != null) manageBtn.setOnClickListener(v -> showManageSheet());
        initFilterBar();
        if (newYear) NewYearTracks.addListener(newYearListener);
        render();
        if (newYear) NewYearTracks.warmUpAsync(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Hearts can be toggled in the player while this page is paused.
        render();
        if (newYear) NewYearTracks.warmUpAsync(this);
    }

    @Override
    protected void onDestroy() {
        if (newYear) NewYearTracks.removeListener(newYearListener);
        super.onDestroy();
    }

    private void refreshMeta(int done, int total) {
        String count = songs.isEmpty() ? "空歌单" : songs.size() + " 首";
        if (newYear) {
            meta.setText(done < total ? count + " · 元旦限定 · 自动补全 " + done + "/" + total
                    : count + " · 元旦限定");
        } else {
            meta.setText(count + (liked ? " · 红心收藏" : " · 本地歌单"));
        }
    }

    private void updateCover() {
        String artwork = "";
        for (Song song : songs) {
            if (!song.cover.isEmpty()) {
                artwork = song.cover;
                break;
            }
        }
        ImageLoader.load(artwork, cover);
    }

    /** Loads the current tracks for this page and refreshes every visible element. */
    private void render() {
        allSongs.clear();
        if (liked) {
            playlistName = "我喜欢的音乐";
            for (Favorites.Entry entry : Favorites.list(this)) {
                allSongs.add(new Song("", entry.mid, entry.title, entry.artist, "", entry.cover, "",
                        entry.durationSec));
            }
        } else if (newYear) {
            playlistName = NewYearTracks.PLAYLIST_NAME;
            allSongs.addAll(NewYearTracks.cachedSongs(this));
        } else {
            Playlist playlist = store.find(playlistId);
            if (playlist == null) {
                Toast.makeText(this, "歌单不存在或已删除", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            playlistName = playlist.name;
            allSongs.addAll(playlist.songs);
        }
        rebuildArtistChips();
        applyFilter();
        updateCover();
    }

    private void initFilterBar() {
        searchInput = findViewById(R.id.plSearchInput);
        artistChips = findViewById(R.id.plArtistChips);
        artistScroll = findViewById(R.id.plArtistScroll);
        View toggle = findViewById(R.id.plFilterToggle);
        if (searchInput != null) {
            searchInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable s) { applyFilter(); }
            });
        }
        if (toggle != null && artistScroll != null) {
            toggle.setOnClickListener(v -> {
                boolean show = artistScroll.getVisibility() != View.VISIBLE;
                if (show) rebuildArtistChips();
                artistScroll.setVisibility(show ? View.VISIBLE : View.GONE);
            });
        }
    }

    private void rebuildArtistChips() {
        if (artistChips == null) return;
        artistChips.removeAllViews();
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        for (Song s : allSongs) {
            String a = s.artist == null || s.artist.trim().isEmpty() ? "未知歌手" : s.artist.trim();
            Integer c = counts.get(a);
            counts.put(a, c == null ? 1 : c + 1);
        }
        java.util.List<String> names = new java.util.ArrayList<>(counts.keySet());
        java.util.Collections.sort(names, (a, b) -> counts.get(b) - counts.get(a));
        artistChips.addView(makeChip("全部 (" + allSongs.size() + ")", artistFilter.isEmpty(), v -> {
            artistFilter = "";
            rebuildArtistChips();
            applyFilter();
        }));
        int limit = Math.min(14, names.size());
        for (int i = 0; i < limit; i++) {
            final String name = names.get(i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dpPx(6);
            TextView chip = makeChip(name + "(" + counts.get(name) + ")", name.equals(artistFilter), v -> {
                artistFilter = name.equals(artistFilter) ? "" : name;
                rebuildArtistChips();
                applyFilter();
            });
            artistChips.addView(chip, lp);
        }
    }

    private TextView makeChip(String text, boolean active, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12f);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dpPx(12), dpPx(6), dpPx(12), dpPx(6));
        t.setBackgroundResource(active ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
        t.setTextColor(active ? Color.WHITE : getColor(R.color.text_secondary));
        t.setOnClickListener(l);
        return t;
    }

    private void applyFilter() {
        String q = searchInput == null ? "" : searchInput.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        boolean hasFilter = !q.isEmpty() || !artistFilter.isEmpty();
        songs.clear();
        for (Song s : allSongs) {
            if (!artistFilter.isEmpty() && !(s.artist != null && s.artist.contains(artistFilter))) continue;
            if (!q.isEmpty()) {
                String hay = ((s.title == null ? "" : s.title) + " " + (s.artist == null ? "" : s.artist)).toLowerCase(java.util.Locale.ROOT);
                if (!hay.contains(q)) continue;
            }
            songs.add(s);
        }
        adapter.notifyDataSetChanged();
        name.setText(playlistName);
        refreshMeta(NewYearTracks.resolvedCount(songs), songs.size());
        if (hasFilter) {
            meta.setText("筛选 " + songs.size() + " / 共 " + allSongs.size() + " 首" + (artistFilter.isEmpty() ? "" : " · " + artistFilter));
        }
        boolean hasItems = !songs.isEmpty();
        list.setVisibility(hasItems ? View.VISIBLE : View.GONE);
        emptyHint.setVisibility(hasItems ? View.GONE : View.VISIBLE);
        if (!hasItems) {
            if (!allSongs.isEmpty()) {
                emptyHint.setText("没有找到匹配的歌曲\n换个关键词，或点「全部」清除歌手筛选");
            } else {
                emptyHint.setText(liked
                        ? "还没有红心收藏\n在播放页点右上角的心形即可收藏"
                        : "这个歌单还没有歌曲\n在播放页点更多 → 加入歌单，或在搜索页长按歌曲");
            }
        }
        playAll.setEnabled(hasItems);
        playAll.setAlpha(hasItems ? 1f : 0.45f);
    }

    private void applyOrder(List<Song> ordered, String msg) {
        if (searchInput != null && searchInput.getText().length() > 0) searchInput.setText("");
        artistFilter = "";
        allSongs.clear();
        allSongs.addAll(ordered);
        boolean persisted = !liked && !newYear && store.find(playlistId) != null;
        if (persisted) {
            Playlist pl = store.find(playlistId);
            store.save(new Playlist(playlistId, pl.name, pl.cover, pl.savedAt, ordered));
        }
        rebuildArtistChips();
        applyFilter();
        Toast.makeText(this, msg + (persisted ? "，顺序已保存" : "（临时顺序，本次播放全部按此顺序）"), Toast.LENGTH_LONG).show();
    }

    private void showManageSheet() {
        final Dialog d = baseDialog();
        LinearLayout box = dialogBox(d);
        box.addView(dialogTitle("歌单管理"));
        box.addView(dialogBtn("歌单体检与排序整理\nBPM 节奏分析 · 平滑重排 · 歌手聚类 · 去重", false, v -> {
            d.dismiss(); showOrganizeDialog();
        }));
        box.addView(dialogBtn("分享歌单\n生成复制口令 + 保存清单分享卡片", false, v -> {
            d.dismiss(); showSharePlaylistDialog();
        }));
        if (!liked && !newYear) {
            box.addView(dialogBtn("删除歌单", true, v -> {
                d.dismiss(); confirmDelete();
            }));
        }
        showStyledDialog(d, box);
    }

    private void showOrganizeDialog() {
        final Dialog d = baseDialog();
        final LinearLayout box = dialogBox(d);
        box.addView(dialogTitle("歌单体检与智能重排"));
        final TextView report = new TextView(this);
        report.setTextSize(12.5f);
        report.setTextColor(getColor(R.color.text_primary));
        report.setLineSpacing(dpPx(4), 1f);
        report.setPadding(0, 0, 0, dpPx(10));
        box.addView(report);
        refreshReport(report);

        box.addView(dialogBtn("先后台实测未分析曲目，再按 BPM 重排（最多补测 24 首）", false, v -> analyzeThenSort(report)));
        box.addView(dialogBtn("按 BPM 从慢到快平滑重排", false, v -> {
            PlaylistTools.BpmStats st = PlaylistTools.computeBpm(this, allSongs);
            if (st.measured == 0) {
                Toast.makeText(this, "还没有实测 BPM 数据，请先点上方「先后台实测」", Toast.LENGTH_LONG).show();
                return;
            }
            applyOrder(PlaylistTools.sortByBpm(this, allSongs), "已按实测 BPM 平滑排序");
            refreshReport(report);
        }));
        box.addView(dialogBtn("按歌手聚类排序（同歌手挨在一起）", false, v -> {
            applyOrder(PlaylistTools.sortByArtist(allSongs), "已按歌手聚类重排");
            refreshReport(report);
        }));
        box.addView(dialogBtn("随机打乱顺序", false, v -> {
            applyOrder(PlaylistTools.shuffle(allSongs), "已随机打乱");
            refreshReport(report);
        }));
        box.addView(dialogBtn("清除重复曲目", false, v -> {
            int before = allSongs.size();
            List<Song> dedup = PlaylistTools.dedupe(allSongs);
            applyOrder(dedup, "已清除 " + (before - dedup.size()) + " 首重复歌曲");
            refreshReport(report);
        }));
        box.addView(dialogBtn("关闭", false, v -> d.dismiss()));
        showStyledDialog(d, box);
    }

    private void refreshReport(TextView tv) {
        PlaylistTools.BpmStats st = PlaylistTools.computeBpm(this, allSongs);
        StringBuilder sb = new StringBuilder();
        sb.append("共 ").append(st.total).append(" 首 · 已实测 BPM ").append(st.measured).append(" 首");
        if (st.measured > 0) {
            sb.append("\n平均节奏：").append(String.format(java.util.Locale.US, "%.1f", st.avgBpm)).append(" BPM");
            sb.append("\n慢板(<85) ").append(st.slow).append(" · 中板(85–115) ").append(st.mid)
              .append(" · 快歌(115–140) ").append(st.fast).append(" · 高速(>140) ").append(st.veryFast);
            if (st.fast + st.veryFast > st.total * 0.7f && st.measured >= 4) {
                sb.append("\n小提示：快歌占比偏高，连听容易累，可按 BPM 从慢到快排过渡。");
            }
        }
        if (st.measured < st.total) {
            sb.append("\n未实测曲目不编造 BPM，排在已实测曲目之后或先点下方补测。");
        }
        tv.setText(sb.toString());
    }

    private void analyzeThenSort(final TextView report) {
        final List<Song> pending = new java.util.ArrayList<>();
        for (Song s : allSongs) {
            if (AudioFeatureAnalyzer.peekCached(this, s) == null) pending.add(s);
            if (pending.size() >= 24) break;
        }
        if (pending.isEmpty()) {
            applyOrder(PlaylistTools.sortByBpm(this, allSongs), "全部已实测，已按 BPM 平滑排序");
            refreshReport(report);
            return;
        }
        final int total = pending.size();
        final AtomicInteger done = new AtomicInteger(0);
        final AtomicBoolean finished = new AtomicBoolean(false);
        report.setText("正在后台下载解码实测 BPM：0/" + total + "（约需 15–45 秒，请稍候）…");
        final Runnable finishOnce = () -> {
            if (!finished.compareAndSet(false, true)) return;
            applyOrder(PlaylistTools.sortByBpm(this, allSongs), "实测完成，已按 BPM 平滑重排");
            refreshReport(report);
        };
        for (Song s : pending) {
            AudioFeatureAnalyzer.analyzeAsync(this, s, f -> {
                int d = done.incrementAndGet();
                if (d < total) report.setText("正在后台下载解码实测 BPM：" + d + "/" + total + "…");
                else mainHandler.post(finishOnce);
            });
        }
        mainHandler.postDelayed(finishOnce, 50000L);
    }

    private void showSharePlaylistDialog() {
        if (allSongs.isEmpty()) {
            Toast.makeText(this, "空歌单没有可分享的内容", Toast.LENGTH_SHORT).show();
            return;
        }
        final String token;
        try {
            token = PlaylistTools.encodeToken(playlistName, allSongs);
        } catch (Exception e) {
            Toast.makeText(this, "口令生成失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog d = baseDialog();
        LinearLayout box = dialogBox(d);
        box.addView(dialogTitle("分享歌单 · 口令与清单卡"));
        TextView tip = new TextView(this);
        tip.setText("1. 点「复制完整口令」发给好友；好友在「我的歌单 → 新建歌单 → 粘贴好友分享口令 ›」粘贴即可按原顺序还原（含歌曲信息，无需联网搜索）。\n2. 也可以同时保存下方的清单卡片一起发，颜值更高。");
        tip.setTextSize(12f);
        tip.setTextColor(getColor(R.color.text_secondary));
        tip.setLineSpacing(dpPx(4), 1f);
        tip.setPadding(0, 0, 0, dpPx(10));
        box.addView(tip);

        TextView preview = new TextView(this);
        preview.setText(token.length() > 140 ? token.substring(0, 140) + " …\n（完整口令共 " + token.length() + " 字符）" : token);
        preview.setTextSize(11f);
        preview.setTextColor(getColor(R.color.text_muted));
        preview.setBackgroundResource(R.drawable.bg_card);
        preview.setPadding(dpPx(10), dpPx(10), dpPx(10), dpPx(10));
        box.addView(preview);

        box.addView(dialogBtn("复制完整口令文本（" + token.length() + " 字符）", false, v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("VKeys 歌单口令", token));
            Toast.makeText(this, "已复制完整口令，直接粘贴发给好友吧", Toast.LENGTH_LONG).show();
        }));
        box.addView(dialogBtn("保存清单分享卡片到相册", false, v -> {
            android.graphics.Bitmap bmp = PlaylistTools.renderShareCard(this, playlistName, allSongs);
            try {
                java.io.File f = LyricPoster.writeToSharedDir(this, bmp);
                if (f != null) { LyricPoster.saveToGallery(this, f); d.dismiss(); }
            } catch (Exception e) { Toast.makeText(this, "保存失败：" + e.getMessage(), Toast.LENGTH_SHORT).show(); }
        }));
        box.addView(dialogBtn("把清单卡片直接分享出去", false, v -> {
            android.graphics.Bitmap bmp = PlaylistTools.renderShareCard(this, playlistName, allSongs);
            try {
                java.io.File f = LyricPoster.writeToSharedDir(this, bmp);
                if (f != null) LyricPoster.share(this, f);
            } catch (Exception e) { Toast.makeText(this, "分享失败：" + e.getMessage(), Toast.LENGTH_SHORT).show(); }
        }));
        box.addView(dialogBtn("关闭", false, v -> d.dismiss()));
        showStyledDialog(d, box);
    }

    private Dialog baseDialog() {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return d;
    }

    private LinearLayout dialogBox(Dialog d) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_dialog);
        box.setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(14));
        return box;
    }

    private TextView dialogTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(16f);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setTextColor(getColor(R.color.text_primary));
        t.setPadding(0, 0, 0, dpPx(10));
        return t;
    }

    private TextView dialogBtn(String s, boolean danger, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(s);
        b.setTextSize(13.5f);
        b.setLineSpacing(dpPx(3), 1f);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10));
        b.setBackgroundResource(R.drawable.bg_font_row);
        b.setTextColor(danger ? getColor(android.R.color.holo_red_light) : getColor(R.color.text_primary));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dpPx(8);
        b.setLayoutParams(lp);
        return b;
    }

    private void showStyledDialog(Dialog d, LinearLayout box) {
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        d.setContentView(sv);
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.55f);
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.9f), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private int dpPx(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Long-press on a favourite: un-heart it, which removes it from 我喜欢的音乐. */
    private void confirmUnfavorite(final Song song) {
        AppDialog.confirm(this, "取消收藏", "将「" + song.title + "」移出我喜欢的音乐？",
                "取消收藏", () -> {
                    if (Favorites.isFavorite(this, song)) Favorites.toggle(this, song);
                    render();
                });
    }

    /** Long-press on a track: remove it from this local playlist. */
    private void confirmRemoveSong(final Song song) {
        AppDialog.confirm(this, "移出歌单", "从「" + playlistName + "」中移除「" + song.title + "」？",
                "移除", () -> {
                    store.removeSong(playlistId, song);
                    render();
                });
    }

    private void confirmBatchDownload() {
        if (songs.isEmpty()) {
            Toast.makeText(this, "歌单里还没有歌曲", Toast.LENGTH_SHORT).show();
            return;
        }
        if (BatchDownload.isRunning()) {
            Toast.makeText(this, "已有一批歌曲正在下载中，可稍后在系统通知栏查看进度", Toast.LENGTH_LONG).show();
            return;
        }
        AppDialog.confirm(this, "批量下载歌单",
                "将下载「" + playlistName + "」里的全部 " + songs.size() + " 首歌曲到系统下载目录的 VKeys 文件夹（含封面）。\n\n"
                        + "建议连接 Wi-Fi 进行；下载期间可正常听歌。",
                "开始下载", () -> startBatchDownloadUi());
    }

    private void startBatchDownloadUi() {
        final Button batchBtn = findViewById(R.id.batchDownloadButton);
        AppDialog.info(this, "开始批量下载",
                "后台已开始逐首解析并下载，你可以点「好」返回继续操作；进度也会实时显示在按钮和系统下载通知中。", null);
        final List<Song> copy = new ArrayList<>(songs);
        BatchDownload.start(this, copy, (index, total, ok, failed, currentTitle, done) -> {
            if (batchBtn == null || isFinishing()) return;
            if (done) batchBtn.setText("批量下载");
            else batchBtn.setText("下载中 " + Math.min(index + 1, total) + "/" + total);
        });
    }

    private void confirmDelete() {
        if (liked) return;
        AppDialog.danger(this, "删除歌单", "确定删除本地歌单「" + playlistName + "」？该操作不可撤销。",
                "删除", () -> {
                    store.delete(playlistId);
                    Toast.makeText(this, "已删除歌单", Toast.LENGTH_SHORT).show();
                    finish();
                });
    }
}
