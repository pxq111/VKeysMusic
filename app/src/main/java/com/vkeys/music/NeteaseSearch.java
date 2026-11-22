package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * NetEase search through the unauthenticated mobile JSON endpoint.
 *
 * <p>It returns {@code duration} in milliseconds and a {@code fee} marker, which is exactly what
 * the cross-platform matcher needs: an exact-normalised-title + overlapping-artist filter, a
 * duration distance used for ranking, and a heads-up for tracks that are likely trial clips.</p>
 *
 * <p>It also feeds {@link MetingSource}, because Meting itself does not implement search and its
 * ids are NetEase ids for the {@code server=netease} case.</p>
 */
final class NeteaseSearch {
    private static final String TAG = "VKeysNetease";
    private static final String ENDPOINT = "https://music.163.com/api/search/get/web";
    private static final String REFERER = "https://music.163.com/";
    private static final int PAGE_SIZE = 20;
    /** Hard reject beyond this, matching {@link SongMatch}: not the same recording. */
    private static final int MAX_DISTANCE_MS = 12000;

    private NeteaseSearch() {
    }

    static List<Candidate> search(Song song) {
        return search(song, null);
    }

    /**
     * @param context when non-null, a WebView-authorized NetEase cookie is attached so
     *                rate-limited or login-gated tracks become visible.
     */
    static List<Candidate> search(Song song, android.content.Context context) {
        List<Candidate> result = new ArrayList<>();
        if (song == null || song.title.isEmpty()) return result;
        // Strip bracketed qualifiers: a raw "(Live)" / "【无损】" suffix drags the query towards
        // edits and covers, which the duration gate would then reject one by one.
        String keyword = SongMatch.searchKeyword(song.title, song.artist);
        String url = ENDPOINT + "?s=" + Http.encode(keyword)
                + "&type=1&offset=0&limit=" + PAGE_SIZE;
        try {
            String cookie = context == null ? "" : CookieStore.cookie(context, CookieStore.NETEASE);
            JSONObject root = new JSONObject(Http.getJson(url, REFERER, cookie, 1600, 2400));
            if (root.optInt("code", -1) != 200) return result;
            JSONObject body = root.optJSONObject("result");
            JSONArray songs = body == null ? null : body.optJSONArray("songs");
            if (songs == null) return result;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject item = songs.optJSONObject(i);
                if (item == null) continue;
                String id = Song.str(item, "id");
                String title = Song.str(item, "name");
                String artists = artistsOf(item.optJSONArray("artists"));
                String album = albumOf(item.optJSONObject("album"));
                int durationMs = item.optInt("duration", 0);
                String fee = Song.str(item, "fee");

                int score = SongMatch.score(song, title, artists, album, durationMs);
                if (score < SongMatch.THRESHOLD) continue;
                int distance = SongMatch.distance(song, durationMs);
                if (distance > MAX_DISTANCE_MS) continue;

                Candidate candidate = new Candidate();
                candidate.id = id;
                candidate.title = title;
                candidate.artists = artists;
                candidate.album = album;
                candidate.durationMs = durationMs;
                candidate.distance = distance;
                candidate.score = score;
                candidate.paid = "1".equals(fee) || "4".equals(fee);
                result.add(candidate);
            }
            // Best identity match first, then closest duration.
            result.sort((a, b) -> {
                if (a.distance != b.distance) return Integer.compare(a.distance, b.distance);
                return Integer.compare(b.score, a.score);
            });
            Log.i(TAG, "search '" + keyword + "' -> " + result.size() + " match(es)");
        } catch (Exception e) {
            Log.w(TAG, "search failed: " + e.getMessage());
        }
        return result;
    }

    private static String artistsOf(JSONArray artists) {
        if (artists == null) return "";
        List<String> names = new ArrayList<>();
        for (int i = 0; i < artists.length(); i++) {
            JSONObject artist = artists.optJSONObject(i);
            if (artist == null) continue;
            String name = Song.str(artist, "name");
            if (!name.isEmpty()) names.add(name);
        }
        return String.join(" / ", names);
    }

    private static String albumOf(JSONObject album) {
        return album == null ? "" : Song.str(album, "name");
    }

    static class Candidate {
        String id;
        String title;
        String artists;
        String album;
        int durationMs;
        int distance;
        int score;
        boolean paid;
    }
}
