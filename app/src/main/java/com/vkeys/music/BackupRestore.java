package com.vkeys.music;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 数据备份与恢复：导出本地歌单、红心收藏与常用偏好为 JSON（通过系统 SAF 存到用户自选位置）。
 *
 * <p>恢复采用「非破坏式合并」：同名本地歌单合并去重曲目（不重复建同名重复歌单、不清空现有歌单），
 * 红心只补加尚未收藏的曲目，外观与音效偏好按备份覆盖。</p>
 */
final class BackupRestore {

    static final class ResultSummary {
        int playlistsMerged;
        int songsMerged;
        int favsAdded;
        int favsSkipped;
        int favsFailed;
        boolean settingsApplied;
    }

    private BackupRestore() {
    }

    static JSONObject buildJson(Context context) throws Exception {
        Context app = context.getApplicationContext();
        JSONObject root = new JSONObject();
        root.put("app", "VKeysMusic");
        root.put("version", 1);
        root.put("createdAt", System.currentTimeMillis());
        root.put("timeText", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date()));

        PlaylistStore store = new PlaylistStore(app);
        JSONArray pl = new JSONArray();
        for (Playlist p : store.getAll()) {
            // 红心收藏独立记录，本地歌单全量导出（包含导入歌单里的曲目快照）
            if (PlaylistDetailActivity.LIKED_ID.equals(p.id)) continue;
            pl.put(p.toJson());
        }
        root.put("playlists", pl);

        JSONArray favs = new JSONArray();
        for (Favorites.Entry e : Favorites.list(app)) {
            favs.put(new Song(e.mid, e.mid, e.title, e.artist, "", e.cover, "", e.durationSec).toJson());
        }
        root.put("favorites", favs);

        JSONObject prefs = new JSONObject();
        prefs.put("accentIndex", ThemeColors.selectedIndex(app));
        prefs.put("fontId", app.getSharedPreferences("lyric_font", Context.MODE_PRIVATE).getString("font_id", "system"));
        prefs.put("crossfadeMs", PlaybackService.readCrossfadeMs(app));
        prefs.put("eqPreset", AudioEffects.loadPreset(app));
        prefs.put("eqAuto", AudioEffects.isAuto(app));
        int[] cg = AudioEffects.loadCustomGains(app);
        StringBuilder gs = new StringBuilder();
        for (int i = 0; i < 5; i++) { if (i > 0) gs.append(','); gs.append(cg[i]); }
        prefs.put("eqCustomGains", gs.toString());
        prefs.put("vinylSpin", Appearance.vinylSpin(app));
        prefs.put("lyricOffsetMs", UserPrefs.lyricOffsetMs(app));
        prefs.put("lyricFontPercent", UserPrefs.lyricFontPercent(app));
        prefs.put("cacheMaxMb", UserPrefs.cacheMaxMb(app));
        root.put("settings", prefs);
        return root;
    }

    static void writeToUri(Context context, Uri uri) throws Exception {
        byte[] bytes = buildJson(context).toString(2).getBytes(StandardCharsets.UTF_8);
        OutputStream out = context.getContentResolver().openOutputStream(uri, "wt");
        if (out == null) throw new Exception("无法写入所选位置");
        try {
            out.write(bytes);
            out.flush();
        } finally {
            out.close();
        }
    }

    static ResultSummary restoreFromUri(Context context, Uri uri) throws Exception {
        InputStream in = context.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("无法读取所选文件");
        byte[] buf = new byte[8192];
        int n;
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try {
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        } finally {
            in.close();
        }
        String raw = new String(bos.toByteArray(), StandardCharsets.UTF_8);
        JSONObject root = new JSONObject(raw);
        if (!"VKeysMusic".equals(root.optString("app"))) {
            throw new Exception("这不是 VKeys 音乐导出的备份文件");
        }

        Context app = context.getApplicationContext();
        ResultSummary sum = new ResultSummary();
        PlaylistStore store = new PlaylistStore(app);

        JSONArray pl = root.optJSONArray("playlists");
        if (pl != null) {
            for (int i = 0; i < pl.length(); i++) {
                JSONObject po = pl.optJSONObject(i);
                if (po == null) continue;
                Playlist backupP = Playlist.fromJson(po);
                if (backupP == null || backupP.name == null || backupP.name.trim().isEmpty()) continue;
                String targetId = null;
                for (Playlist ex : store.getAll()) {
                    if (ex.name != null && ex.name.equals(backupP.name) && store.isLocal(ex.id)) {
                        targetId = ex.id;
                        break;
                    }
                }
                if (targetId == null) {
                    Playlist created = store.create(backupP.name);
                    if (created != null) targetId = created.id;
                }
                if (targetId == null) continue;
                sum.playlistsMerged++;
                for (int k = backupP.songs.size() - 1; k >= 0; k--) {
                    Song s = backupP.songs.get(k);
                    if (s == null || s.title.isEmpty()) continue;
                    if (store.addSong(targetId, s)) sum.songsMerged++;
                }
            }
        }

        JSONArray favs = root.optJSONArray("favorites");
        if (favs != null) {
            for (int i = 0; i < favs.length(); i++) {
                Song s = Song.fromJson(favs.optJSONObject(i));
                if (s == null || s.title.isEmpty()) continue;
                try {
                    if (!Favorites.isFavorite(app, s)) {
                        if (Favorites.toggle(app, s)) sum.favsAdded++;
                    }
                } catch (Exception e) {
                    sum.favsSkipped++;
                }
            }
        }

        JSONObject p = root.optJSONObject("settings");
        if (p != null) {
            try {
                ThemeColors.select(app, p.optInt("accentIndex", ThemeColors.selectedIndex(app)));
                if (p.has("fontId")) FontManager.select(app, p.optString("fontId", "system"));
                if (p.has("crossfadeMs")) PlaybackService.writeCrossfadeMs(app, p.optInt("crossfadeMs", 0));
                AudioEffects.saveCustomGains(app, parseGains(p.optString("eqCustomGains", "0,0,0,0,0")));
                AudioEffects.setAuto(app, p.optBoolean("eqAuto", false));
                AudioEffects.savePreset(app, p.optInt("eqPreset", AudioEffects.PRESET_OFF));
                Appearance.setVinylSpin(app, p.optBoolean("vinylSpin", true));
                UserPrefs.setLyricOffsetMs(app, p.optInt("lyricOffsetMs", 0));
                UserPrefs.setLyricFontPercent(app, p.optInt("lyricFontPercent", 100));
                UserPrefs.setCacheMaxMb(app, p.optInt("cacheMaxMb", 300));
                sum.settingsApplied = true;
            } catch (Exception ignored) {
            }
        }
        return sum;
    }

    private static int[] parseGains(String raw) {
        int[] out = {0, 0, 0, 0, 0};
        try {
            String[] parts = raw.split(",");
            for (int i = 0; i < 5 && i < parts.length; i++) out[i] = Integer.parseInt(parts[i].trim());
        } catch (Exception ignored) {
        }
        return out;
    }

    static String suggestedFileName() {
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(new Date());
        return "VKeys备份_" + stamp + ".json";
    }
}
