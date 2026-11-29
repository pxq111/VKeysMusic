package com.vkeys.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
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
 * Settings: the source pool, the 豆包 login/debug entry, the Bilibili token and the JS plugin
 * placeholder.
 *
 * <p>There is no API Key, BaseURL or model field any more: recommendations run through 豆包's
 * own web page in a hidden WebView, which authenticates with the cookies saved from
 * {@link DoubaoWebActivity}.</p>
 */
public class SettingsActivity extends Activity {
    private SourceRepository repository;
    private TextView aiDoubaoHint;
    /** Set while the spinner is being rebuilt, so a programmatic setSelection is not a toggle. */
    private boolean suppressSpinner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        repository = new SourceRepository(this);
        findViewById(R.id.backButton).setOnClickListener(v -> finish());
        buildSourceList();
        findViewById(R.id.jsPluginButton).setOnClickListener(v -> showJsDialog());
        findViewById(R.id.sessDataButton).setOnClickListener(v -> showSessDataDialog());
        findViewById(R.id.customApiButton).setOnClickListener(v -> showCustomApiDialog());
        findViewById(R.id.customApiTestButton).setOnClickListener(v -> testCustomApi());
        setupPresetPicker();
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
        renderPresetSummary();
    }

    // ---------------------------------------------------------------------------------
    // Preset picker
    // ---------------------------------------------------------------------------------

    /**
     * Builds the preset dropdown.
     *
     * <p>Only presets that were measured to work are offered ({@link ApiPresets#ALL}), plus the
     * "none" row that switches them all off. Selecting a row saves immediately, so the user's
     * whole action is one tap: no URL to type, no separate save button to forget.</p>
     *
     * <p>Several presets can be on at once — each becomes its own source in the race — so a
     * selection is a toggle, and the summary line below states what is currently live. The last
     * chosen row is kept selected in the spinner only as a pointer, never as the whole state.</p>
     */
    private void setupPresetPicker() {
        Spinner spinner = findViewById(R.id.customApiPresetSpinner);
        if (spinner == null) return;
        List<ApiPresets.Preset> presets = ApiPresets.ALL;
        List<String> labels = new ArrayList<>();
        for (ApiPresets.Preset preset : presets) {
            boolean on = CustomApiSource.isPresetEnabled(this, preset.id);
            labels.add((on ? "✓ " : "　") + preset.name);
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, labels) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                styleSpinnerRow(view, presets.get(position), false);
                return view;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                View row = super.getDropDownView(position, convertView, parent);
                TextView view = (TextView) row;
                styleSpinnerRow(view, presets.get(position), true);
                return row;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (suppressSpinner) return;
                if (position < 0 || position >= presets.size()) return;
                ApiPresets.Preset preset = presets.get(position);
                boolean enable = !CustomApiSource.isPresetEnabled(SettingsActivity.this,
                        preset.id);
                CustomApiSource.setPresetEnabled(SettingsActivity.this, preset.id, enable);
                // Rebuild the row list, then put the spinner back on this row without firing
                // another toggle from the programmatic setSelection.
                suppressSpinner = true;
                try {
                    setupPresetPicker();
                    Spinner again = findViewById(R.id.customApiPresetSpinner);
                    if (again != null) again.setSelection(position);
                    refreshSourceList();
                } finally {
                    suppressSpinner = false;
                }
                renderCustomApi();
                Toast.makeText(SettingsActivity.this,
                        (enable ? "已加入竞速：" : "已移出竞速：") + preset.name,
                        Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        findViewById(R.id.customApiPresetTestButton).setOnClickListener(v ->
                testSelectedPreset(presets, spinner.getSelectedItemPosition()));
        findViewById(R.id.customApiLuckButton).setOnClickListener(v -> tryLuck());
        renderPresetSummary();
    }

    /** Name in the accent colour plus the honest one-liner under it. */
    private void styleSpinnerRow(TextView view, ApiPresets.Preset preset, boolean inDropdown) {
        if (view == null) return;
        boolean on = CustomApiSource.isPresetEnabled(this, preset.id);
        view.setText(preset.name + (inDropdown ? "\n" + preset.summary : ""));
        view.setTextColor(getColor(on ? R.color.accent : R.color.text_primary));
        view.setTextSize(inDropdown ? 12 : 13);
        view.setPadding(dp(4), dp(inDropdown ? 10 : 0), dp(4), dp(inDropdown ? 10 : 0));
    }

    private void renderPresetSummary() {
        TextView summary = findViewById(R.id.customApiPresetSummary);
        if (summary == null) return;
        String text = CustomApiSource.summary(this);
        if (text.isEmpty()) {
            summary.setText("未选择预设 · 仅使用内置音源");
            summary.setTextColor(getColor(R.color.text_muted));
        } else {
            summary.setText("正在参与竞速：" + text);
            summary.setTextColor(getColor(R.color.accent));
        }
    }

    /** Rejects nothing: called after a toggle, the source list reads the new pool. */
    private void refreshSourceList() {
        LinearLayout container = findViewById(R.id.sourceContainer);
        if (container != null) buildSourceList();
    }

    private void testSelectedPreset(List<ApiPresets.Preset> presets, int position) {
        if (position < 0 || position >= presets.size()) {
            Toast.makeText(this, "请先在下拉菜单里选一个预设", Toast.LENGTH_SHORT).show();
            return;
        }
        ApiPresets.Preset preset = presets.get(position);
        Button button = findViewById(R.id.customApiPresetTestButton);
        button.setEnabled(false);
        button.setText("测试中…");
        Toast.makeText(this, "正在测试 " + preset.name, Toast.LENGTH_SHORT).show();
        Thread worker = new Thread(() -> {
            final CustomApiSource.TestResult result =
                    CustomApiSource.testConnection(this, preset);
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
        android.widget.Button button = findViewById(R.id.customApiTestButton);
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
