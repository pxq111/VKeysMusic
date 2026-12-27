package com.vkeys.music;

import android.content.Context;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewGroup.LayoutParams;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * Home feed with three item types:
 *
 * <ul>
 *   <li>{@link Type#BANNER_RAIL} - one row hosting a horizontally scrolling rail of large
 *       rounded cards (daily mix, charts, saved playlists).</li>
 *   <li>{@link Type#SECTION} - a bold group title with an optional action.</li>
 *   <li>{@link Type#SONG} - a list row: cover, title, artist, favourite heart.</li>
 * </ul>
 *
 * <p>Keeping the rail inside one item (rather than nesting a RecyclerView) avoids the nested
 * scrolling problems entirely and lets the whole page scroll as a single column.</p>
 */
final class HomeFeedAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    enum Type { BANNER_RAIL, SECTION, SONG, GRID, AI_CARD }

    /** Columns used by a grid row: genres are short chips and look wrong at two per row. */
    private static final int GRID_COLUMNS = 2;
    private static final int GENRE_COLUMNS = 3;
    /** 热门歌手: three portraits per row, so the grid fills the whole screen width. */
    private static final int ARTIST_COLUMNS = 3;
    /** Cover block height for an artist cell; ~a square at three columns on a typical phone. */
    private static final int ARTIST_TILE_DP = 112;

    /**
     * The AI entry card shown at the top of the 推荐 feed. It summarises the last generated list
     * and opens the AI page; tapping it when no key is set still opens that page, which explains
     * where to put one.
     */
    static final class AiCard {
        final String title;
        final String subtitle;
        final String meta;
        final boolean configured;

        AiCard(String title, String subtitle, String meta, boolean configured) {
            this.title = title == null ? "" : title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.meta = meta == null ? "" : meta;
            this.configured = configured;
        }
    }

        /** One tile in a grid group (playlists two per row, artists and genres three). */
    static final class Tile {
        final String title;
        final String subtitle;
        final String cover;
        /**
         * A packaged drawable for the artwork, or 0. Artist portraits ship inside the APK so the
         * grid renders instantly and offline; a remote {@link #cover} is the documented fallback
         * when the bundled image fails for any reason.
         */
        final int coverRes;
        /** Playlist id for playlist tiles, artist name for artist tiles, genre for genre tiles. */
        final String key;
        /** What a tap should do; see {@link Listener#onTileClick}. */
        final String kind;
        /**
         * Icon glyph drawn on the artwork block when the tile has no picture (or while it loads):
         * playlists get a note, genres their own instrument, artists the initial badge below.
         */
        final int glyph;

        Tile(String title, String subtitle, String cover, String key, String kind) {
            this(title, subtitle, cover, key, kind, ArtworkPlaceholder.GLYPH_NOTE);
        }

        Tile(String title, String subtitle, String cover, String key, String kind, int glyph) {
            this(title, subtitle, cover, 0, key, kind, glyph);
        }

        Tile(String title, String subtitle, String cover, int coverRes, String key, String kind,
             int glyph) {
            this.title = title == null ? "" : title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.cover = cover == null ? "" : cover;
            this.coverRes = coverRes;
            this.key = key == null ? "" : key;
            this.kind = kind == null ? "" : kind;
            this.glyph = glyph;
        }

        static final String KIND_PLAYLIST = "playlist";
        static final String KIND_ARTIST = "artist";
        static final String KIND_GENRE = "genre";
        /** Local 最近播放 tile; {@code key} is the pseudo id the home screen maps to its page. */
        static final String KIND_RECENT = "recent";
        /** Curated scene tile; {@code key} is its index in {@link Curated#scenes()}. */
        static final String KIND_SCENE = "scene";
    }

    /** One large card in the banner rail. */
    static final class Banner {
        final String title;
        final String subtitle;
        final String cover;
        /** Packaged artwork for a fixed card (a chart board), or 0 to use {@link #cover}. */
        final int coverRes;
        final List<Song> songs;
        /** Base tint used when the card has no artwork. */
        final int tintColor;
        /**
         * What tapping this card should do. A saved local playlist carries its store id so the
         * card can open the playlist page instead of silently starting playback.
         */
        final String playlistId;
        /** Discover-style action tag, e.g. "quick_search"; empty for ordinary cards. */
        final String action;
        /** Glyph drawn on the card when no artwork is available. */
        final int glyph;

        Banner(String title, String subtitle, String cover, List<Song> songs, int tintColor) {
            this(title, subtitle, cover, 0, songs, tintColor, "", "",
                    ArtworkPlaceholder.GLYPH_NOTE);
        }

        Banner(String title, String subtitle, String cover, List<Song> songs, int tintColor,
               String playlistId, String action) {
            this(title, subtitle, cover, 0, songs, tintColor, playlistId, action,
                    ArtworkPlaceholder.GLYPH_NOTE);
        }

        Banner(String title, String subtitle, String cover, List<Song> songs, int tintColor,
               String playlistId, String action, int glyph) {
            this(title, subtitle, cover, 0, songs, tintColor, playlistId, action, glyph);
        }

        Banner(String title, String subtitle, String cover, int coverRes, List<Song> songs,
               int tintColor, String playlistId, String action, int glyph) {
            this.title = title;
            this.subtitle = subtitle;
            this.cover = cover == null ? "" : cover;
            this.coverRes = coverRes;
            this.songs = songs == null ? new ArrayList<>() : songs;
            this.tintColor = tintColor;
            this.playlistId = playlistId == null ? "" : playlistId;
            this.action = action == null ? "" : action;
            this.glyph = glyph;
        }

        boolean opensPlaylist() {
            return !playlistId.isEmpty();
        }
    }

    /** A row in a list group. */
    static final class Item {
        final Type type;
        final String title;
        final String subtitle;
        final String tag;
        final String cover;
        final Song song;
        final List<Banner> banners;
        /** Saved-playlist id this row belongs to, so tapping it can open the playlist page. */
        final String playlistId;
        /** Tiles for a {@link Type#GRID} row. */
        final List<Tile> tiles;
        /** Payload for a {@link Type#AI_CARD} row. */
        final AiCard aiCard;

        private Item(Type type, String title, String subtitle, String tag, String cover,
                     Song song, List<Banner> banners) {
            this(type, title, subtitle, tag, cover, song, banners, "", null, null);
        }

        private Item(Type type, String title, String subtitle, String tag, String cover,
                     Song song, List<Banner> banners, String playlistId) {
            this(type, title, subtitle, tag, cover, song, banners, playlistId, null, null);
        }

        private Item(Type type, String title, String subtitle, String tag, String cover,
                     Song song, List<Banner> banners, String playlistId, List<Tile> tiles) {
            this(type, title, subtitle, tag, cover, song, banners, playlistId, tiles, null);
        }

        private Item(Type type, String title, String subtitle, String tag, String cover,
                     Song song, List<Banner> banners, String playlistId, List<Tile> tiles,
                     AiCard aiCard) {
            this.type = type;
            this.title = title;
            this.subtitle = subtitle;
            this.tag = tag;
            this.cover = cover;
            this.song = song;
            this.banners = banners;
            this.playlistId = playlistId == null ? "" : playlistId;
            this.tiles = tiles == null ? new ArrayList<>() : tiles;
            this.aiCard = aiCard;
        }

        static Item aiCard(AiCard value) {
            return new Item(Type.AI_CARD, "", "", "", "", null, null, "", null, value);
        }

        static Item banners(List<Banner> value) {
            return new Item(Type.BANNER_RAIL, "", "", "", "", null, value);
        }

        static Item section(String title, String action) {
            return new Item(Type.SECTION, title, action, "", "", null, null);
        }

        static Item grid(List<Tile> value) {
            return new Item(Type.GRID, "", "", "", "", null, null, "", value);
        }

        static Item song(Song song, String tag) {
            return new Item(Type.SONG, "", "", tag == null ? "" : tag, "", song, null);
        }

        /** Song row that also remembers which saved playlist it came from. */
        static Item songInList(Song song, String tag, String playlistId) {
            return new Item(Type.SONG, "", "", tag == null ? "" : tag, "", song, null,
                    playlistId);
        }
    }

    interface Listener {
        void onBannerClick(Banner banner);

        void onSectionAction(String title);

        void onSongClick(Item item);

        void onSongFavorite(Item item, ImageButton button);

        void onTileClick(Tile tile);

        /** The AI entry card was tapped. */
        void onAiCardClick();
    }

    private final List<Item> items = new ArrayList<>();
    private final Listener listener;

    HomeFeedAdapter(Listener listener) {
        this.listener = listener;
    }

    /** 用 DiffUtil 做局部刷新，切 Tab 或热歌返回时不再整页闪烁/重载封面。 */
    void submit(List<Item> next) {
        final List<Item> target = next != null ? new ArrayList<>(next) : new ArrayList<>();
        try {
            androidx.recyclerview.widget.DiffUtil.DiffResult diff =
                    androidx.recyclerview.widget.DiffUtil.calculateDiff(new androidx.recyclerview.widget.DiffUtil.Callback() {
                        @Override public int getOldListSize() { return items.size(); }
                        @Override public int getNewListSize() { return target.size(); }
                        @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                            return itemKey(items.get(oldPos)).equals(itemKey(target.get(newPos)));
                        }
                        @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                            return itemKey(items.get(oldPos)).equals(itemKey(target.get(newPos)));
                        }
                    });
            items.clear();
            items.addAll(target);
            diff.dispatchUpdatesTo(this);
        } catch (Exception e) {
            items.clear();
            items.addAll(target);
            notifyDataSetChanged();
        }
    }

    private static String itemKey(Item it) {
        if (it == null) return "null";
        StringBuilder sb = new StringBuilder();
        sb.append(it.type.ordinal()).append('|').append(it.title).append('|')
                .append(it.subtitle).append('|').append(it.tag).append('|')
                .append(it.playlistId).append('|');
        if (it.song != null) {
            sb.append(it.song.mid).append('|').append(it.song.title).append('|')
                    .append(it.song.artist).append('|').append(it.song.cover);
        }
        if (it.banners != null) {
            sb.append("b:").append(it.banners.size()).append(':');
            for (int i = 0; i < Math.min(3, it.banners.size()); i++) {
                Banner b = it.banners.get(i);
                sb.append(b.title).append('/').append(b.cover).append('/').append(b.songs.size()).append(';');
            }
        }
        if (it.tiles != null) {
            sb.append("t:").append(it.tiles.size());
        }
        if (it.aiCard != null) {
            sb.append("ai:").append(it.aiCard.hashCode());
        }
        return sb.toString();
    }

    @Override
    public int getItemViewType(int position) {
        return items.get(position).type.ordinal();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        switch (Type.values()[viewType]) {
            case BANNER_RAIL: {
                // A rail needs to bleed to the screen edge, so it is wrapped here instead of
                // being constrained inside a padded container.
                HorizontalScrollView scroll = new HorizontalScrollView(parent.getContext());
                scroll.setLayoutParams(new RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                LinearLayout rail = new LinearLayout(parent.getContext());
                rail.setOrientation(LinearLayout.HORIZONTAL);
                rail.setPadding(0, dp(parent.getContext(), 4), 0, dp(parent.getContext(), 4));
                scroll.addView(rail, new HorizontalScrollView.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                scroll.setClipToPadding(false);
                scroll.setHorizontalScrollBarEnabled(false);
                scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
                return new Holder(scroll, rail);
            }
            case SECTION:
                return new Holder(inflater.inflate(R.layout.item_home_section, parent, false), null);
            case GRID: {
                // Two columns built from vertical LinearLayouts: keeps the feed a single
                // scrolling column (no nested RecyclerView, no nested-scroll conflicts) while
                // staying trivial to measure.
                return new Holder(new LinearLayout(parent.getContext()), null);
            }
            case SONG:
                return new Holder(inflater.inflate(R.layout.item_home_song, parent, false), null);
            case AI_CARD:
                return new Holder(inflater.inflate(R.layout.item_ai_card, parent, false), null);
            default:
                return new Holder(inflater.inflate(R.layout.item_home_song, parent, false), null);
        }
    }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Holder h = (Holder) holder;
        Item item = items.get(position);
        // Song rows are floating cards: they need a vertical gap for the shadow to read.
        if (item.type == Type.SONG) {
            ViewGroup.MarginLayoutParams lp =
                    (ViewGroup.MarginLayoutParams) h.itemView.getLayoutParams();
            int gap = dp(h.itemView.getContext(), 7);
            if (lp.topMargin != gap || lp.bottomMargin != gap) {
                lp.topMargin = gap;
                lp.bottomMargin = gap;
                h.itemView.setLayoutParams(lp);
            }
        }
        switch (item.type) {
            case BANNER_RAIL:
                bindRail(h, item);
                break;
            case SECTION: {
                TextView title = h.itemView.findViewById(R.id.sectionTitle);
                TextView action = h.itemView.findViewById(R.id.sectionAction);
                title.setText(item.title);
                if (item.subtitle == null || item.subtitle.isEmpty()) {
                    action.setVisibility(View.GONE);
                } else {
                    action.setVisibility(View.VISIBLE);
                    action.setText(item.subtitle);
                    action.setOnClickListener(v -> listener.onSectionAction(item.title));
                }
                break;
            }
            case SONG:
            default:
                bindSong(h, item);
                break;
            case GRID:
                bindGrid(h, item);
                break;
            case AI_CARD:
                bindAiCard(h, item);
                break;
        }
    }

    /** The AI entry card: locally drawn cover mark, provider label, and the last list's gist. */
    private void bindAiCard(Holder h, Item item) {
        AiCard card = item.aiCard;
        if (card == null) return;
        Context context = h.itemView.getContext();
        TextView title = h.itemView.findViewById(R.id.aiCardTitle);
        TextView subtitle = h.itemView.findViewById(R.id.aiCardSubtitle);
        TextView meta = h.itemView.findViewById(R.id.aiCardMeta);
        ImageView icon = h.itemView.findViewById(R.id.aiCardIcon);
        title.setText(card.title);
        subtitle.setText(card.subtitle);
        if (card.meta.isEmpty()) {
            meta.setVisibility(View.GONE);
        } else {
            meta.setVisibility(View.VISIBLE);
            meta.setText(card.meta);
        }
        if (icon != null && icon.getDrawable() == null) {
            icon.setImageBitmap(ArtworkPlaceholder.aiCover(dp(context, 64)));
        }
        title.setTextColor(context.getColor(card.configured
                ? R.color.text_primary : R.color.text_secondary));
        h.itemView.setOnClickListener(v -> listener.onAiCardClick());
    }

    /**
     * Fills a grid row: tiles flow left-to-right and wrap to a new row, so a short list never
     * leaves a ragged single column on the left (the bug that crushed every genre chip).
     *
     * <p>Genre chips use three columns because they carry only a label; artist portraits use three
     * as well, so the 24 curated singers fill the screen with eight complete rows instead of twelve
     * half-empty ones; playlist artwork keeps two, where the covers need to stay large.</p>
     */
    private void bindGrid(Holder h, Item item) {
        LinearLayout column = (LinearLayout) h.itemView;
        if (column == null) return;
        column.removeAllViews();
        column.setOrientation(LinearLayout.VERTICAL);

            boolean genre = !item.tiles.isEmpty()
                    && Tile.KIND_GENRE.equals(item.tiles.get(0).kind);
            boolean artistGrid = !item.tiles.isEmpty()
                    && Tile.KIND_ARTIST.equals(item.tiles.get(0).kind);
            int columns = ScreenSize.gridColumns(column.getContext(), genre, artistGrid);
            int gutter = dp(column.getContext(), genre ? 4 : 5);
            column.setPadding(gutter * 2, gutter, gutter * 2, gutter);
            // Artist tiles keep a square cover: with three columns the cell is narrower, so a
            // fixed 132dp block would no longer look square next to the portrait.
            int tileHeight = dp(column.getContext(),
                    ScreenSize.gridCoverHeightDp(column.getContext(), genre, artistGrid, columns));
            LayoutInflater inflater = LayoutInflater.from(column.getContext());

        LinearLayout row = null;
        int inRow = 0;
        for (int i = 0; i < item.tiles.size(); i++) {
            final Tile tile = item.tiles.get(i);
            if (inRow == 0) {
                row = new LinearLayout(column.getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                column.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            View card = inflater.inflate(R.layout.item_home_tile, row, false);
            CoverImageView cover = card.findViewById(R.id.tileCover);
            TextView title = card.findViewById(R.id.tileTitle);
            TextView subtitle = card.findViewById(R.id.tileSubtitle);
            title.setText(tile.title);
            subtitle.setText(tile.subtitle);
            subtitle.setVisibility(tile.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            boolean artist = Tile.KIND_ARTIST.equals(tile.kind);
            // The tile layout is recycled, so every binding must reset what the previous tile
            // changed (glyph placeholders are cheap, per-type geometry is not).
            cover.setCircularPlaceholder(false);
            cover.setPadding(0, 0, 0, 0);
            title.setGravity(android.view.Gravity.START);
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
            LayoutParams coverParams = (LayoutParams) cover.getLayoutParams();
            if (coverParams != null) {
                coverParams.height = tileHeight;
                cover.setLayoutParams(coverParams);
            }
            if (genre) {
                // Genre tiles: a packaged photograph per genre, applied synchronously so the grid
                // is fully painted on its first frame. A network fetch per tile made this the
                // slowest screen in the app and left it blank offline.
                cover.setVisibility(View.VISIBLE);
                cover.setCornerRadiusDp(14);
                if (!cover.showBundled(tile.coverRes)) {
                    cover.setImageDrawable(null);
                    cover.setPlaceholderRes(tile.coverRes);
                    cover.setPlaceholderPhoto(Photos.forGenre(tile.title));
                    cover.setPlaceholder(tile.title, tile.glyph);
                }
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
                title.setGravity(android.view.Gravity.CENTER);
                title.setPadding(0, dp(column.getContext(), 10), 0, 0);
                subtitle.setVisibility(View.GONE);
            } else if (artist) {
                // Artist portrait. A bundled photograph wins (instant, offline-safe); otherwise a
                // remote portrait, and if that fails the placeholder photo stands in.
                cover.setVisibility(View.VISIBLE);
                cover.setCircularPlaceholder(true);
                cover.setCornerRadiusDp(46);
                cover.setPlaceholderPhoto(Photos.forArtist(tile.title));
                cover.setPlaceholder(tile.title, tile.glyph);
                android.graphics.drawable.Drawable bundled = loadBundled(cover, tile.coverRes);
                if (bundled != null) {
                    cover.setImageDrawable(bundled);
                } else {
                    ImageLoader.load(tile.cover, cover);
                }
            } else {
                // Playlist / song tiles: bundled artwork for the two fixed collections, server
                // artwork when it exists, else a stable photo.
                cover.setVisibility(View.VISIBLE);
                cover.setCornerRadiusDp(16);
                if (tile.coverRes != 0 && cover.showBundled(tile.coverRes)) {
                    // "我喜欢的音乐" and 最近播放 are fixed entries: painted instantly, no network.
                } else {
                    String fallback;
                    if (Tile.KIND_RECENT.equals(tile.kind)) {
                        fallback = Photos.RECENT;
                    } else if (!tile.cover.isEmpty()) {
                        fallback = "";
                    } else if ("我喜欢的音乐".equals(tile.title)) {
                        fallback = Photos.LIKED;
                    } else {
                        fallback = Photos.forPlaylist(tile.title);
                    }
                    cover.setPlaceholderRes(tile.coverRes);
                    cover.setPlaceholderPhoto(fallback);
                    cover.setPlaceholder(tile.title, tile.glyph);
                    ImageLoader.load(tile.cover, cover);
                }
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(gutter, gutter, gutter, gutter);
            card.setOnClickListener(v -> listener.onTileClick(tile));
            row.addView(card, lp);
            inRow++;
            if (inRow == columns) inRow = 0;
        }
        // Pad the last row so its cells keep the same width as every other row.
        if (row != null && inRow != 0) {
            for (int pad = inRow; pad < columns; pad++) {
                View spacer = new View(column.getContext());
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(gutter, gutter, gutter, gutter);
                row.addView(spacer, lp);
            }
        }
    }
    private void bindRail(Holder h, Item item) {
        LinearLayout rail = h.rail;
        rail.removeAllViews();
        // 16dp lead-in and trailing gap so the first card aligns with the page padding.
        rail.setPadding(dp(h.itemView.getContext(), 16), dp(h.itemView.getContext(), 4),
                dp(h.itemView.getContext(), 8), dp(h.itemView.getContext(), 4));
        LayoutInflater inflater = LayoutInflater.from(h.itemView.getContext());
        for (Banner banner : item.banners) {
            View card = inflater.inflate(R.layout.item_home_banner, rail, false);
            TextView title = card.findViewById(R.id.bannerTitle);
            TextView subtitle = card.findViewById(R.id.bannerSubtitle);
            CoverImageView cover = card.findViewById(R.id.bannerCover);
            title.setText(banner.title);
            subtitle.setText(banner.subtitle);
            subtitle.setVisibility(banner.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            // QQ Music's feature cards use a ~20dp corner; align the horizontal rail with it.
            cover.setCornerRadiusDp(20);
            if (banner.coverRes != 0 && cover.showBundled(banner.coverRes)) {
                // Painted on the first frame; nothing to wait for.
            } else {
                cover.setPlaceholderRes(banner.coverRes);
                cover.setPlaceholderPhoto(banner.cover.isEmpty()
                        ? Photos.bySeed(banner.title + banner.subtitle, Photos.BANNERS) : "");
                cover.setPlaceholder(banner.title, banner.glyph);
                if (banner.cover.isEmpty()) {
                    cover.setImageDrawable(null);
                } else {
                    ImageLoader.load(banner.cover, cover);
                }
            }
            // 卡片外框保留 bg_card_shadow 的玻璃描边；不再用纯色覆盖背景（避免方角色块）。
            card.setOnClickListener(v -> listener.onBannerClick(banner));
            rail.addView(card);
        }
    }

    private void bindSong(Holder h, Item item) {
        Song song = item.song;
        if (song == null) return;
        CoverImageView cover = h.itemView.findViewById(R.id.rowCover);
        TextView title = h.itemView.findViewById(R.id.rowTitle);
        TextView artist = h.itemView.findViewById(R.id.rowArtist);
        TextView tag = h.itemView.findViewById(R.id.rowTag);
        ImageButton favorite = h.itemView.findViewById(R.id.rowFavorite);

        title.setText(song.title);
        // An AI pick may carry the model's one-line reason; it replaces the plain artist line so
        // the row explains itself instead of repeating a name the user never searched for.
        String reason = AiRecommender.AI_REASONS.get(song.title + "|" + song.artist);
        if (reason != null && !reason.isEmpty()) {
            artist.setText("「" + reason + "」 · " + song.artist);
        } else {
            artist.setText(song.artist);
        }
        if (item.tag == null || item.tag.isEmpty()) {
            tag.setVisibility(View.GONE);
        } else {
            tag.setVisibility(View.VISIBLE);
            tag.setText(item.tag);
        }
        ImageLoader.load(song.cover, cover);
        cover.setCornerRadiusDp(12);
        // Album art missing: a stable per-title gradient with the note mark, never a hole.
        cover.setPlaceholder(song.title, ArtworkPlaceholder.GLYPH_NOTE);

        boolean fav = Favorites.isFavorite(h.itemView.getContext(), song);
        favorite.setImageResource(fav ? R.drawable.ic_heart_fill : R.drawable.ic_heart_outline);
        favorite.setColorFilter(fav
                ? ThemeColors.accent(h.itemView.getContext())
                : h.itemView.getContext().getColor(R.color.text_muted));

        h.itemView.setOnClickListener(v -> listener.onSongClick(item));
        favorite.setOnClickListener(v -> listener.onSongFavorite(item, favorite));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /**
     * Decodes a packaged portrait once and shares it between every row that shows it.
     *
     * <p>Scrolling the 24-singer grid would otherwise decode the same JPEG on every rebind; the
     * cache is keyed by resource id and never grows beyond the number of bundled portraits.</p>
     */
    private static final java.util.Map<Integer, android.graphics.drawable.Drawable> BUNDLED =
            new java.util.HashMap<>();

    private static android.graphics.drawable.Drawable loadBundled(View view, int resId) {
        if (resId == 0) return null;
        android.content.res.Resources res = view.getResources();
        android.util.DisplayMetrics metrics = res.getDisplayMetrics();
        synchronized (BUNDLED) {
            android.graphics.drawable.Drawable cached = BUNDLED.get(resId);
            if (cached != null) return cached;
        }
        try {
            android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
            options.inScaled = false;
            android.graphics.Bitmap bitmap =
                    android.graphics.BitmapFactory.decodeResource(res, resId, options);
            if (bitmap == null) return null;
            android.graphics.drawable.BitmapDrawable drawable =
                    new android.graphics.drawable.BitmapDrawable(res, bitmap);
            // The tile is ~1/3 of the screen wide; decoding at source size (300px) is already
            // close to 2x that, and the ImageView scales it down with a smooth filter.
            drawable.setTargetDensity(metrics.densityDpi);
            synchronized (BUNDLED) {
                BUNDLED.put(resId, drawable);
            }
            return drawable;
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final LinearLayout rail;

        Holder(View itemView, LinearLayout rail) {
            super(itemView);
            this.rail = rail;
        }
    }
}
