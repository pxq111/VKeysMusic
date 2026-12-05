package com.vkeys.music;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * The lyric-font chooser, styled like the rest of the app.
 *
 * <p>What it replaces was a stock {@code AlertDialog} single-choice list: system font for
 * everything, no preview, and visually unrelated to the dark surfaces used everywhere else. This
 * is a real card — same 20dp radius, {@code #1E1E1E} surface and hairline stroke as every other
 * dialog — and each row draws the same sample line <b>in its own typeface</b>, so the choice is
 * made by looking instead of by reading a name.</p>
 *
 * <p>Selection is immediate: the caller passes a {@code onChanged} callback which re-applies the
 * face to whatever is on screen (the lyric views, or the value row in 我的).</p>
 */
final class LyricFontPicker {
    /** Sample line drawn in each face: lyric-like, long enough to show rhythm, short enough to fit. */
    private static final String SAMPLE = "夜色渐浓 星光落在你肩上";

    private LyricFontPicker() {
    }

    static void show(final Activity activity, final Runnable onChanged) {
        if (activity == null || activity.isFinishing()) return;
        final List<FontManager.Face> faces = FontManager.faces(activity);
        if (faces.size() <= 1) {
            // No bundled asset survived packaging: say so instead of showing a one-row list.
            Toast.makeText(activity, "字体文件缺失，已回退到系统字体", Toast.LENGTH_SHORT).show();
            return;
        }

        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_lyric_font);

        final LinearLayout list = dialog.findViewById(R.id.fontList);
        final String selected = FontManager.selectedId(activity);
        final LayoutInflater inflater = LayoutInflater.from(activity);

        for (final FontManager.Face face : faces) {
            View row = inflater.inflate(R.layout.item_lyric_font, list, false);
            TextView sample = row.findViewById(R.id.fontSample);
            TextView name = row.findViewById(R.id.fontName);
            View dot = row.findViewById(R.id.fontDot);

            Typeface typeface = FontManager.typeface(activity, face);
            sample.setText(SAMPLE);
            sample.setTypeface(typeface);
            name.setText(face.label + "  ·  " + face.note);

            boolean active = face.id.equals(selected);
            row.setBackgroundResource(active
                    ? R.drawable.bg_font_row_selected : R.drawable.bg_font_row);
            dot.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
            row.setContentDescription(face.label + (active ? "，当前使用" : ""));

            row.setOnClickListener(v -> {
                FontManager.select(activity, face.id);
                if (onChanged != null) onChanged.run();
                dialog.dismiss();
            });
            list.addView(row);
        }

        dialog.findViewById(R.id.fontDialogCancel).setOnClickListener(v -> dialog.dismiss());
        dialog.show();

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.88f);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            params.gravity = Gravity.CENTER;
            params.dimAmount = 0.62f;
            window.setAttributes(params);
        }
    }
}
