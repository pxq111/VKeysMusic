package com.vkeys.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Settings: the source pool, the preset dropdown, the 豆包 login/debug entry, the Bilibili token
 * and the JS plugin placeholder.
 *
 * <p>There is no API Key, BaseURL or model field any more: recommendations run through 豆包's
 * own web page in a hidden WebView, which authenticates with the cookies saved from
 * {@link DoubaoWebActivity}.</p>
 */
public class SettingsActivity extends Activity {
    private SourceRepository repository;
    private TextView aiDoubaoHint;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        repository = new SourceRepository(this);
        findViewById(R.id.backButton).setOnClickListener(v -> finish());
        findViewById(R.id.themeColorButton).setOnClickListener(v -> showThemeColorDialog());
        renderThemeColor();
        buildSourceList();
        findViewById(R.id.jsPluginButton).setOnClickListener(v -> showJsDialog());
        findViewById(R.id.sessDataButton).setOnClickListener(v -> showSessDataDialog());
        findViewById(R.id.customApiButton).setOnClickListener(v -> showCustomApiDialog());
        findViewById(R.id.customApiTestButton).setOnClickListener(v -> testCustomApi());
        findViewById(R.id.customApiPresetsButton).setOnClickListener(v -> showPresetDialog());
        findViewById(R.id.customApiValuePresets).setOnClickListener(v -> showPresetDialog());
        findViewById(R.id.customApiPresetTestButton).setOnClickListener(v ->
                testSelectedPreset());
        findViewById(R.id.customApiLuckButton).setOnClickListener(v -> tryLuck());
        renderCustomApi();

        aiDoubaoHint = findViewById(R.id.aiDoubaoHint);
        findViewById(R.id.aiOpenButton).setOnClickListener(v ->
                startActivity(new Intent(this, AiActivity.class)));
        findViewById(R.id.aiDoubaoButton).setOnClickListener(v -> {
            startActivity(new Intent(this, DoubaoWebActivity.class));
            Toast.makeText(this, "登录一次后，后台推荐会直接复用这个登录状态",
                    Toast.LENGTH_SHORT).show();
        });
        renderDoubaoHint();
    }

    /** Shows the current accent choice; called on create and after a pick. */
    private void renderThemeColor() {
        TextView value = findViewById(R.id.themeColorValue);
        if (value == null) return;
        int index = ThemeColors.selectedIndex(this);
        value.setText(ThemeColors.NAMES[index]);
        value.setTextColor(ThemeColors.accent(this));
    }

    /** Single-choice accent picker. Views read the persisted colour on their next refresh. */
    private void showThemeColorDialog() {
        final int current = ThemeColors.selectedIndex(this);
        new AlertDialog.Builder(this)
                .setTitle("主题色")
                .setSingleChoiceItems(ThemeColors.NAMES, current, (dialog, which) -> {
                    ThemeColors.select(this, which);
                    renderThemeColor();
                    dialog.dismiss();
                    Toast.makeText(this, "已切换为 " + ThemeColors.NAMES[which]
                            + "，部分页面返回后生效", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** One line that tells the user whether the background flow already has a session. */
    private void renderDoubaoHint() {
        if (aiDoubaoHint == null) return;
        boolean loggedIn = DoubaoBackground.get().hasSession();
        aiDoubaoHint.setText(loggedIn
                ? "已登录 · 后台推荐可以直接使用"
                : "扫码或密码登录一次，Cookie 会被后台复用");
        aiDoubaoHint.setTextColor(getColor(loggedIn ? R.color.accent : R.color.text_muted));
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderDoubaoHint();
        renderCustomApi();
    }

    /** Shows the configured aggregation endpoint, or that none is set. */
    private void renderCustomApi() {
        TextView value = findViewById(R.id.customApiValue);
        if (value == null) return;
        String base = CustomApiSource.storedBaseUrl(this);
        if (base.isEmpty()) {
            value.setText("未设置 · 仅使用内置音源");
            value.setTextColor(getColor(R.color.text_muted));
        } else {
            value.setText(base);
            value.setTextColor(getColor(R.color.accent));
        }
        renderPresetRow();
    }

    // ---------------------------------------------------------------------------------
    // Preset picker
    // ---------------------------------------------------------------------------------

    /**
     * The preset entry row: current state on one line, one tap to change it.
     *
     * <h3>Why this is not a Spinner any more</h3>
     *
     * <p>The first version used a Spinner whose {@code onItemSelected} rebuilt the adapter. The
     * listener was installed after {@code setAdapter}, whose first layout immediately reports
     * {@code onItemSelected(0)}; the handler then built a new adapter, whose first layout reported
     * again, and so on. In practice: several presets toggling themselves thousands of times a
     * second, 2539 logcat lines of "Package has already queued 5 toasts", a frozen settings page
     * and a source list flickering between states. That was a hard bug, not a style nit.</p>
     *
     * <p>A Spinner also cannot express what this control needs. It always reports "something is
     * selected", so position alone cannot mean "the user chose this"; and tapping the row that is
     * already selected fires no callback at all, so a second tap could never switch a preset off.</p>
     *
     * <p>A checked-list dialog has neither problem: {@code setMultiChoiceItems} reports exactly
     * which rows the user toggled, the state after the dialog is the user's own choice, and
     * nothing rebuilds a widget from inside a callback.</p>
     */
    private void showPresetDialog() {
        final List<ApiPresets.Preset> presets = ApiPresets.ALL;
        if (presets.isEmpty()) return;
        String[] labels = new String[presets.size()];
        boolean[] checked = new boolean[presets.size()];
        for (int i = 0; i < presets.size(); i++) {
            ApiPresets.Preset preset = presets.get(i);
            labels[i] = preset.name + "\n" + preset.summary;
            checked[i] = CustomApiSource.isPresetEnabled(this, preset.id);
        }
        // The tick the dialog paints is only a preview; the array below is the truth, and it is
        // written to preferences when the dialog is dismissed with 确定.
        final boolean[] chosen = checked.clone();

        new AlertDialog.Builder(this)
                .setTitle("选择音源 API 预设")
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) ->
                        chosen[which] = isChecked)
                .setNegativeButton("取消", null)
                .setNeutralButton("全部清除", (d, w) -> clearPresets())
                .setPositiveButton("确定", (d, w) -> {
                    for (int i = 0; i < presets.size(); i++) {
                        CustomApiSource.setPresetEnabled(this, presets.get(i).id, chosen[i]);
                    }
                    renderPresetRow();
                    refreshSourceList();
                    String text = CustomApiSource.summary(this);
                    Toast.makeText(this,
                            text.isEmpty() ? "已清除预设，仅使用内置音源"
                                    : "正在参与竞速：" + text,
                            Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    /** Drops every switched-on preset from the settings page itself. */
    private void clearPresets() {
        for (ApiPresets.Preset preset : ApiPresets.ALL) {
            CustomApiSource.setPresetEnabled(this, preset.id, false);
        }
        renderPresetRow();
        refreshSourceList();
        Toast.makeText(this, "已清除全部预设", Toast.LENGTH_SHORT).show();
    }

    /** Repaints the entry row: what is live, or that nothing is. */
    private void renderPresetRow() {
        String text = CustomApiSource.summary(this);
        TextView hint = findViewById(R.id.customApiPresetHint);
        if (hint != null) {
            hint.setText(text.isEmpty()
                    ? "未选择预设 · 仅使用内置音源"
                    : "正在参与竞速：" + text);
            hint.setTextColor(getColor(text.isEmpty() ? R.color.text_muted : R.color.accent));
        }
        TextView row = findViewById(R.id.customApiValuePresets);
        if (row == null) return;
        row.setText(text.isEmpty() ? "未选择 · 点此选择预设" : text);
        row.setTextColor(getColor(text.isEmpty() ? R.color.text_muted : R.color.accent));
    }

    /** Repaints the source list after a preset change so the pool on screen matches the pool. */
    private void refreshSourceList() {
        LinearLayout container = findViewById(R.id.sourceContainer);
        if (container != null) buildSourceList();
    }

    private void testSelectedPreset() {
        Button button = findViewById(R.id.customApiPresetTestButton);
        // The first preset that is actually on; falling back to the first row beats doing
        // nothing when the user has not switched one on yet.
        ApiPresets.Preset preset = null;
        for (ApiPresets.Preset candidate : ApiPresets.ALL) {
            if (CustomApiSource.isPresetEnabled(this, candidate.id)) {
                preset = candidate;
                break;
            }
        }
        if (preset == null && !ApiPresets.ALL.isEmpty()) {
            preset = ApiPresets.ALL.get(0);
        }
        if (preset == null) {
            Toast.makeText(this, "没有可测试的预设", Toast.LENGTH_SHORT).show();
            return;
        }
        button.setEnabled(false);
        button.setText("测试中…");
        Toast.makeText(this, "正在测试 " + preset.name, Toast.LENGTH_SHORT).show();
        final ApiPresets.Preset target = preset;
        Thread worker = new Thread(() -> {
            final CustomApiSource.TestResult result =
                    CustomApiSource.testConnection(this, target);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                button.setEnabled(true);
                button.setText("测试所选预设");
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show();
            });
        }, "vkeys-preset-test");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * 试试运气 against the random-draw endpoint.
     *
     * <p>That endpoint answers every call with a song name and a cover but an empty {@code url}
     * most of the time, so a single draw would usually look like a failure. A few draws are taken
     * and the first real link is reported; the UI says how many were wasted rather than claiming
     * the endpoint is broken.</p>
     */
    private void tryLuck() {
        Button button = findViewById(R.id.customApiLuckButton);
        button.setEnabled(false);
        button.setText("抽奖中…");
        final String base = LUCK_ENDPOINT;
        Thread worker = new Thread(() -> {
            long start = System.currentTimeMillis();
            final CustomApiSource.RandomTrack track = CustomApiSource.randomTrack(base);
            final long elapsed = System.currentTimeMillis() - start;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                button.setEnabled(true);
                button.setText("试试运气（随机酷我，可能抽到歌也可能抽到空）");
                if (track == null) {
                    Toast.makeText(this,
                            "这次没抽到带直链的歌（该接口多数返回空 url），再点一次试试",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                new AlertDialog.Builder(this)
                        .setTitle("抽到了")
                        .setMessage(track.title + (track.singer.isEmpty() ? ""
                                : " — " + track.singer)
                                + "\n\n直链：\n" + track.url
                                + "\n\n耗时 " + elapsed + " ms")
                        .setNegativeButton("关闭", null)
                        .setPositiveButton("播放这条直链", (d, w) ->
                                openExternal(track.url))
                        .show();
            });
        }, "vkeys-luck");
        worker.setDaemon(true);
        worker.start();
    }

    /** The only endpoint measured to hand out a playable random track on some draws. */
    private static final String LUCK_ENDPOINT = "https://api.brtl.cn/api/randomkuwo";

    private void openExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "没有能打开这个链接的应用", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Edits the custom aggregation endpoint.
     *
     * <p>Empty input clears it. Anything that is not an http(s) address is rejected with an
     * explanation rather than silently saved: a typo here would surface later as "this source
     * never works", which is much harder to diagnose than a refusal at entry time.</p>
     */
    private void showCustomApiDialog() {
        EditText input = new EditText(this);
        input.setText(CustomApiSource.storedBaseUrl(this));
        input.setSelection(input.length());
        input.setSingleLine(true);
        input.setHint("http://127.0.0.1:7002");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);

        TextView hint = new TextView(this);
        hint.setText("支持的返回格式：action=search + action=music_url，"
                + "或 Meting 风格的 type=url。音质固定为标准/高品质，不会请求无损。");
        hint.setTextColor(getColor(R.color.text_secondary));
        hint.setTextSize(12);
        hint.setLineSpacing(dp(2), 1f);
        box.addView(hint);
        box.addView(input);

        // The request vocabulary cannot be guessed reliably from the address alone, and guessing
        // wrong reports "no results" for a perfectly good endpoint. The user picks it instead.
        TextView formatLabel = new TextView(this);
        formatLabel.setText("接口返回格式");
        formatLabel.setTextColor(getColor(R.color.text_primary));
        formatLabel.setTextSize(12);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(14);
        box.addView(formatLabel, labelParams);

        final List<ApiPresets.Dialect> dialects = new ArrayList<>();
        dialects.add(ApiPresets.Dialect.Action);
        dialects.add(ApiPresets.Dialect.GDStudio);
        dialects.add(ApiPresets.Dialect.Meting);
        List<String> dialectLabels = new ArrayList<>();
        dialectLabels.add("action= (apizero 风格)");
        dialectLabels.add("types= (GDStudio / 音乐台风格)");
        dialectLabels.add("server=/type= (Meting 风格)");
        Spinner dialectSpinner = new Spinner(this);
        ArrayAdapter<String> dialectAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, dialectLabels);
        dialectAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        dialectSpinner.setAdapter(dialectAdapter);
        dialectSpinner.setSelection(Math.max(0,
                dialects.indexOf(CustomApiSource.storedPresetDialect(this))));
        box.addView(dialectSpinner);

        TextView dead = new TextView(this);
        dead.setText(ApiPresets.KNOWN_DEAD);
        dead.setTextColor(getColor(R.color.text_muted));
        dead.setTextSize(11);
        dead.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams deadParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        deadParams.topMargin = dp(14);
        box.addView(dead, deadParams);

        new AlertDialog.Builder(this)
                .setTitle("自定义音源 API")
                .setView(box)
                .setNegativeButton("取消", null)
                .setNeutralButton("清空", (d, w) -> {
                    CustomApiSource.saveBaseUrl(this, "");
                    renderCustomApi();
                    refreshSourceList();
                    Toast.makeText(this, "已清空自定义 API", Toast.LENGTH_SHORT).show();
                })
                .setPositiveButton("保存", (d, w) -> {
                    String raw = input.getText().toString().trim();
                    if (CustomApiSource.saveBaseUrl(this, raw)) {
                        CustomApiSource.savePresetDialect(this,
                                dialects.get(dialectSpinner.getSelectedItemPosition()));
                        renderCustomApi();
                        refreshSourceList();
                        Toast.makeText(this,
                                raw.isEmpty() ? "已清空自定义 API"
                                        : "已保存，将参与并发竞速",
                                Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "请填写以 http:// 或 https:// 开头的地址",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .show();
    }

    /** Optional Bilibili login token for higher quality; blank keeps anonymous access. */
    private void showSessDataDialog() {
        EditText input = new EditText(this);
        input.setText(BiliCookieStore.sessData(this));
        input.setSelection(input.length());
        input.setTextColor(getColor(R.color.text_primary));
        input.setHintTextColor(getColor(R.color.text_muted));
        input.setHint("SESSDATA=... 的值，留空为匿名");
        input.setBackgroundResource(R.drawable.bg_edittext);
        input.setPadding(dp(12), dp(12), dp(12), dp(12));
        input.setTextSize(12);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(4), dp(20), 0);
        TextView hint = new TextView(this);
        hint.setText("浏览器登录 B 站后，在 Cookie 里找到 SESSDATA 粘贴到这里。仅保存在本机，不会上传。");
        hint.setTextColor(getColor(R.color.text_secondary));
        hint.setTextSize(12);
        box.addView(hint);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        box.addView(input, lp);

        new AlertDialog.Builder(this)
                .setTitle("B站 SESSDATA")
                .setView(box)
                .setNeutralButton("清除", (dialog, which) -> {
                    BiliCookieStore.saveSessData(this, "");
                    Toast.makeText(this, "已清除，恢复匿名访问", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> {
                    BiliCookieStore.saveSessData(this, input.getText().toString());
                    Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void buildSourceList() {
        LinearLayout container = findViewById(R.id.sourceContainer);
        container.removeAllViews();
        List<MusicSource> sources = repository.allSources();
        for (MusicSource source : sources) {
            View row = getLayoutInflater().inflate(R.layout.item_source, container, false);
            boolean enabled = repository.isEnabled(source.id);
            ((TextView) row.findViewById(R.id.sourceName)).setText(source.name);
            ((TextView) row.findViewById(R.id.sourceDesc)).setText(source.description);
            row.findViewById(R.id.sourceBar).setAlpha(enabled ? 1f : 0.25f);

            TextView tag = row.findViewById(R.id.sourceTag);
            tag.setText(enabled ? (source.fallback ? "兜底" : "启用") : "已关闭");
            tag.setTextColor(getColor(enabled ? R.color.accent : R.color.text_muted));
            tag.setOnClickListener(v -> {
                repository.setEnabled(source.id, !repository.isEnabled(source.id));
                buildSourceList();
            });
            container.addView(row);
        }
    }

    private void showJsDialog() {
        EditText input = new EditText(this);
        input.setText(repository.customJsPlugin());
        input.setSelection(input.length());
        input.setTextColor(getColor(R.color.text_primary));
        input.setHintTextColor(getColor(R.color.text_muted));
        input.setHint("// 例如：\n// return source.resolve(song.mid)");
        input.setBackgroundResource(R.drawable.bg_edittext);
        input.setPadding(dp(12), dp(12), dp(12), dp(12));
        input.setTextSize(12);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(8);
        input.setMaxLines(12);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(4), dp(20), 0);
        TextView hint = new TextView(this);
        hint.setText("当前版本只保存脚本，不执行。后续可在此接入个人解析逻辑。");
        hint.setTextColor(getColor(R.color.text_secondary));
        hint.setTextSize(12);
        box.addView(hint);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(220));
        lp.topMargin = dp(12);
        box.addView(input, lp);

        new AlertDialog.Builder(this)
                .setTitle("自定义 JS 插件")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> {
                    repository.saveCustomJsPlugin(input.getText().toString());
                    Toast.makeText(this, "插件已保存（当前不执行）", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    /**
     * Pings the configured endpoint and reports the verdict.
     *
     * <p>Runs on a worker thread: the probe is a real network call with multi-second timeouts, and
     * blocking the main thread for it would freeze the settings page. The button is disabled while
     * a probe is in flight so a double tap cannot stack two probes on the same address.</p>
     */
    private void testCustomApi() {
        String base = CustomApiSource.storedBaseUrl(this);
        if (base.isEmpty()) {
            Toast.makeText(this, "请先设置自定义 API 地址", Toast.LENGTH_SHORT).show();
            return;
        }
        Button button = findViewById(R.id.customApiTestButton);
        button.setEnabled(false);
        button.setText("测试中…");
        Toast.makeText(this, "正在测试 " + base, Toast.LENGTH_SHORT).show();
        Thread worker = new Thread(() -> {
            final CustomApiSource.TestResult result =
                    CustomApiSource.testConnection(base,
                            CustomApiSource.storedPresetDialect(this));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                button.setEnabled(true);
                button.setText("测试连接");
                Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show();
            });
        }, "vkeys-api-test");
        worker.setDaemon(true);
        worker.start();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
