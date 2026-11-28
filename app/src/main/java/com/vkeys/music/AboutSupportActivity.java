package com.vkeys.music;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

/**
 * "关于与支持" — the donation entry.
 *
 * <p>The app has no ads and no paid tier, so this page is the only place that asks for anything.
 * The copy is deliberately plain rather than pleading: it states the facts (free, ad-free, the
 * running costs) and then says what the money would be for, without guilt-tripping the user.</p>
 *
 * <p>Reachable from 我的 → 关于与支持, and from the weekly reminder dialog, which is what makes the
 * dialog useful instead of a dead end.</p>
 */
public class AboutSupportActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_support);

        findViewById(R.id.supportBack).setOnClickListener(v -> finish());

        TextView note = findViewById(R.id.supportNote);
        note.setText("本应用完全免费，无任何广告。接口维护、服务器开销与日常更新纯属用爱发电，"
                + "几乎无法盈利。如果它给你的生活带来了一点便利或快乐，"
                + "欢迎请开发者喝杯咖啡，感谢你的支持！");
    }

    // ---------------------------------------------------------------------------------
    // Weekly reminder
    // ---------------------------------------------------------------------------------

    private static final String PREFS = "support";
    /** Timestamp (ms) of the last time the reminder was dismissed. */
    private static final String KEY_LAST_POPUP = "last_reward_popup_time";
    /** One full week between reminders, as required. */
    private static final long POPUP_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L;

    /**
     * {@code true} when the weekly reminder is due: never shown before, or the last one was at
     * least seven days ago.
     *
     * <p>Uses the wall clock on purpose: the intent is "once a week", and a user who reinstalls or
     * moves the clock forward should not be nagged by a monotonic timer that never resets. A
     * timestamp in the future (clock moved back) counts as "just shown", which is the safe
     * direction: it fails towards silence.</p>
     */
    static boolean isReminderDue(android.content.Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, MODE_PRIVATE);
        long last = prefs.getLong(KEY_LAST_POPUP, 0L);
        if (last <= 0L) return true;
        long now = System.currentTimeMillis();
        return now - last >= POPUP_INTERVAL_MS;
    }

    /** Records "shown now", so the next reminder is a week away. Called on dismissal. */
    static void markReminderShown(android.content.Context context) {
        context.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putLong(KEY_LAST_POPUP, System.currentTimeMillis())
                .apply();
    }
}
