package com.vkeys.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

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
                        renderCustomApi();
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
            final CustomApiSource.TestResult result = CustomApiSource.testConnection(base);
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
