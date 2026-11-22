package com.vkeys.music;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * List adapter for song rows.
 *
 * <p>It keeps a <b>reference</b> to the backing list rather than a copy. The previous version
 * copied the list at construction time, so a caller that later filled the same list and called
 * {@code notifyDataSetChanged()} kept showing an empty adapter — the "100 首 but blank list"
 * bug.</p>
 */
public class SongAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private final List<Song> items;

    public SongAdapter(Context context, List<Song> songs) {
        this.inflater = LayoutInflater.from(context);
        this.items = songs == null ? new ArrayList<>() : songs;
    }

    /**
     * Replaces the contents in place and refreshes.
     *
     * <p>Guards against the self-reference trap: callers commonly pass the very list this
     * adapter shares (for example {@code adapter.setItems(results)} where {@code results} is the
     * backing list). Clearing first would then wipe the source before copying it, leaving an
     * always-empty list — the "30 首 but blank" bug.</p>
     */
    public void setItems(List<Song> songs) {
        if (songs == null) {
            items.clear();
            notifyDataSetChanged();
            return;
        }
        if (songs == items) {
            // Same list: the caller already mutated it, only the refresh is missing.
            notifyDataSetChanged();
            return;
        }
        List<Song> snapshot = new ArrayList<>(songs);
        items.clear();
        items.addAll(snapshot);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Song getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public boolean isEmpty() {
        return items.isEmpty();
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder holder;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_song_card, parent, false);
            holder = new ViewHolder();
            holder.cover = convertView.findViewById(R.id.songCover);
            holder.title = convertView.findViewById(R.id.songTitle);
            holder.meta = convertView.findViewById(R.id.songMeta);
            holder.duration = convertView.findViewById(R.id.songDuration);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        Song song = getItem(position);
        holder.title.setText(song.title.isEmpty() ? "未知歌曲" : song.title);
        holder.meta.setText(song.metaLine());
        holder.duration.setText(song.durationLabel());
        ImageLoader.load(song.cover, holder.cover);
        return convertView;
    }

    private static class ViewHolder {
        CoverImageView cover;
        TextView title;
        TextView meta;
        TextView duration;
    }
}
