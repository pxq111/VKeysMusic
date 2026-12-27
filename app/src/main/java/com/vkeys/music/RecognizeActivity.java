package com.vkeys.music;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 听歌识曲页：AudioRecord 直录 10 秒 8kHz 单声道 PCM → 腾讯 QQ 音乐 / 酷狗 / AudD 竞速兜底
 * → 曲库搜原版一键播放；识别结果自动存入「最近认出」，离线也能回看重搜。
 */
public class RecognizeActivity extends Activity {
    private static final int REQ_AUDIO = 7712;
    private static final int SAMPLE_RATE = 8000;
    private static final long RECORD_MS = 10000L;
    private static final String HISTORY_PREFS = "recognize_history";
    private static final int MAX_HISTORY = 30;

    private AudioRecord audioRecord;
    private Thread recordThread;
    private volatile boolean recording = false, busy = false;
    private File recordFile;
    private CountDownTimer timer;
    private TextView statusText, hintText, resultBox;
    private ImageView micBtn;
    private LinearLayout listBox, historyBox;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private long recordStartedAt = 0L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        renderHistory();
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
        } else {
            micBtn.postDelayed(this::startRecording, 450L);
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_screen);
        root.setFitsSystemWindows(true);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(10), dp(16), dp(6));
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_chevron_right);
        back.setRotation(180f);
        back.setColorFilter(getColor(R.color.text_secondary));
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView title = text("听歌识曲", 18, R.color.text_primary, true);
        title.setPadding(dp(12), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView keyBtn = text("Key", 12, R.color.text_muted, false);
        keyBtn.setPadding(dp(10), dp(6), dp(6), dp(6));
        keyBtn.setOnClickListener(v -> showTokenDialog());
        bar.addView(keyBtn);
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(dp(22), dp(20), dp(22), dp(30));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        micBtn = new ImageView(this);
        micBtn.setImageResource(R.drawable.ic_mic);
        micBtn.setColorFilter(getColor(R.color.text_primary));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        int accent = ThemeColors.accent(this);
        circle.setColor(ThemeColors.accentSoft(accent));
        circle.setStroke(dp(2), accent);
        micBtn.setBackground(circle);
        micBtn.setOnClickListener(v -> {
            if (busy) return;
            if (recording) {
                if (System.currentTimeMillis() - recordStartedAt >= 3000L) stopAndRecognize();
                else Toast.makeText(this, "至少听满 3 秒旋律再提前结束", Toast.LENGTH_SHORT).show();
            } else {
                startRecording();
            }
        });
        micBtn.setPadding(dp(42), dp(42), dp(42), dp(42));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(132), dp(132));
        mlp.bottomMargin = dp(18);
        body.addView(micBtn, mlp);

        statusText = text("正在准备麦克风…", 16, R.color.text_primary, true);
        statusText.setGravity(Gravity.CENTER);
        body.addView(statusText);

        hintText = text("腾讯 QQ 音乐 + 酷狗双引擎识别，靠近音箱录满 8～10 秒最准；右上角 Key 可填自己的 AudD Key 作备用", 11.5f, R.color.text_muted, false);
        hintText.setGravity(Gravity.CENTER);
        hintText.setLineSpacing(dp(3), 1f);
        hintText.setPadding(0, dp(8), 0, dp(14));
        body.addView(hintText);

        resultBox = text("", 14, R.color.text_primary, true);
        resultBox.setGravity(Gravity.CENTER);
        resultBox.setBackgroundResource(R.drawable.bg_card);
        resultBox.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(12);
        resultBox.setLayoutParams(rlp);
        resultBox.setVisibility(View.GONE);
        body.addView(resultBox);

        historyBox = new LinearLayout(this);
        historyBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(12);
        historyBox.setLayoutParams(hlp);
        body.addView(historyBox);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(listBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
    }

    // ---------------------------------------------------------------------------------
    // 8kHz / 16bit / mono PCM 直录（腾讯与酷狗识曲接口都直接吃这个格式）
    // ---------------------------------------------------------------------------------

    private void startRecording() {
        if (recording || busy || isFinishing()) return;
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        try {
            int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) throw new Exception("麦克风不支持 8kHz 采样");
            final int bufSize = Math.max(minBuf, SAMPLE_RATE * 2);
            audioRecord = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new Exception("麦克风初始化失败");
            }
            recordFile = new File(getCacheDir(), "recog_" + System.currentTimeMillis() + ".pcm");
            audioRecord.startRecording();
            recording = true;
            recordStartedAt = System.currentTimeMillis();
            listBox.removeAllViews();
            resultBox.setVisibility(View.GONE);
            showStopIcon(true);
            hintText.setText("再点一次大圆钮可在录满 3 秒后提前识别");
            final File target = recordFile;
            recordThread = new Thread(() -> {
                byte[] buf = new byte[bufSize];
                try (FileOutputStream fos = new FileOutputStream(target)) {
                    while (recording) {
                        int n = audioRecord.read(buf, 0, buf.length);
                        if (n > 0) fos.write(buf, 0, n);
                        else if (n == AudioRecord.ERROR_INVALID_OPERATION) break;
                    }
                } catch (Exception ignored) {
                }
            }, "vk-rec-pcm");
            recordThread.start();
            timer = new CountDownTimer(RECORD_MS, 200L) {
                @Override public void onTick(long msUntilFinished) {
                    statusText.setText(String.format("正在聆听旋律… %.1fs", msUntilFinished / 1000f));
                }
                @Override public void onFinish() { if (recording) stopAndRecognize(); }
            }.start();
        } catch (Exception e) {
            recording = false;
            releaseRecorder();
            statusText.setText("麦克风启动失败：可能被其他应用占用");
            hintText.setText("关闭正在录音/通话/语音的应用后再试，或直接点圆钮重试");
        }
    }

    private void stopAndRecognize() {
        if (!recording || recordFile == null) return;
        recording = false;
        if (timer != null) timer.cancel();
        releaseRecorder();
        showStopIcon(false); micBtn.setImageResource(R.drawable.ic_mic); micBtn.setAlpha(0.5f);
        statusText.setText("正在比对 QQ 音乐 / 酷狗曲库…");
        final File toUpload = recordFile;
        busy = true;
        io.execute(() -> {
            SongRecognizer.Match m = null;
            String err = null;
            try {
                if (toUpload.length() < 8000 * 2 * 3) throw new Exception("录音文件太短，请重试");
                m = SongRecognizer.recognize(toUpload, SongRecognizer.loadToken(this), "audio/wav");
            } catch (Exception e) {
                err = e.getMessage();
            }
            final SongRecognizer.Match fm = m;
            final String fe = err;
            mainHandler.post(() -> {
                busy = false;
                toUpload.delete();
                micBtn.setAlpha(1f); micBtn.setImageResource(R.drawable.ic_mic);
                if (fm == null) {
                    statusText.setText("没识别出来");
                    hintText.setText(fe == null ? "请重试" : fe);
                    return;
                }
                saveHistory(fm);
                renderHistory();
                statusText.setText("找到啦！" + fm.engine);
                resultBox.setText("识别到：" + fm.title + "  —  " + fm.artist
                        + (fm.album.isEmpty() ? "" : "\n专辑：" + fm.album));
                resultBox.setVisibility(View.VISIBLE);
                searchAndShow(fm);
            });
        });
    }

    // ---------------------------------------------------------------------------------
    // 识曲结果存档：「最近认出」
    // ---------------------------------------------------------------------------------

    private void saveHistory(SongRecognizer.Match m) {
        try {
            JSONArray arr = loadHistoryArray();
            JSONArray next = new JSONArray();
            JSONObject item = new JSONObject();
            item.put("title", m.title);
            item.put("artist", m.artist);
            item.put("album", m.album);
            item.put("engine", m.engine);
            item.put("ts", System.currentTimeMillis());
            next.put(item);
            for (int i = 0; i < arr.length() && next.length() < MAX_HISTORY; i++) {
                JSONObject old = arr.optJSONObject(i);
                if (old == null) continue;
                if (m.title.equals(old.optString("title")) && m.artist.equals(old.optString("artist"))) continue;
                next.put(old);
            }
            getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE).edit()
                    .putString("items", next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private JSONArray loadHistoryArray() {
        try {
            String s = getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE).getString("items", "[]");
            return new JSONArray(s);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void renderHistory() {
        historyBox.removeAllViews();
        JSONArray arr = loadHistoryArray();
        if (arr.length() == 0) return;
        TextView head = text("最近认出（点一下重新搜原版）", 12, R.color.text_muted, true);
        head.setPadding(0, dp(4), 0, dp(8));
        historyBox.addView(head);
        int n = Math.min(6, arr.length());
        for (int i = 0; i < n; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String title = o.optString("title", "");
            String artist = o.optString("artist", "");
            String label = title + (artist.isEmpty() ? "" : "  —  " + artist);
            TextView row = text(label, 12.5f, R.color.text_primary, false);
            row.setBackgroundResource(R.drawable.bg_font_row);
            row.setPadding(dp(12), dp(9), dp(12), dp(9));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            row.setLayoutParams(lp);
            final String ft = title, fa = artist, fal = o.optString("album", "");
            row.setOnClickListener(v -> {
                SongRecognizer.Match m = new SongRecognizer.Match(fa, ft, fal, "", "最近认出");
                statusText.setText("正在找「" + ft + "」的原版");
                resultBox.setText("最近认出：" + ft + (fa.isEmpty() ? "" : "  —  " + fa));
                resultBox.setVisibility(View.VISIBLE);
                searchAndShow(m);
            });
            historyBox.addView(row);
        }
        if (arr.length() > 6) {
            TextView clear = text("清空记录", 11, R.color.text_muted, false);
            clear.setGravity(Gravity.RIGHT);
            clear.setPadding(0, dp(2), dp(4), dp(8));
            clear.setOnClickListener(v -> {
                getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE).edit().remove("items").apply();
                renderHistory();
            });
            historyBox.addView(clear);
        }
    }

    private void searchAndShow(final SongRecognizer.Match m) {
        hintText.setText("识别结果：" + m.query() + "（点下面任意一行直接播放）");
        io.execute(() -> {
            List<Song> list = null;
            try { list = ApiClient.search(m.query()); } catch (Exception ignored) { }
            if ((list == null || list.isEmpty())) {
                try { list = ApiClient.search(m.title + " " + m.artist); } catch (Exception ignored) { }
            }
            final List<Song> songs = list == null ? new ArrayList<>() : new ArrayList<>(list);
            mainHandler.post(() -> {
                listBox.removeAllViews();
                if (songs.isEmpty()) {
                    hintText.setText("识别到「" + m.query() + "」，但曲库暂时没搜到同名版本，可复制歌名手动搜");
                    TextView copy = actionChip("复制歌名和歌手");
                    copy.setOnClickListener(v -> {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("识曲结果", m.query()));
                        Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
                    });
                    listBox.addView(copy);
                    return;
                }
                statusText.setText("找到「" + m.title + "」的相关版本");
                for (int i = 0; i < Math.min(8, songs.size()); i++) {
                    final int pos = i;
                    Song s = songs.get(i);
                    LinearLayout rowView = new LinearLayout(this);
                    rowView.setOrientation(LinearLayout.VERTICAL);
                    rowView.setBackgroundResource(R.drawable.bg_font_row);
                    rowView.setPadding(dp(14), dp(10), dp(14), dp(10));
                    TextView t = text((i == 0 ? "★ " : "") + s.title, 14, R.color.text_primary, i == 0);
                    TextView a = text(s.artist, 11.5f, R.color.text_muted, false);
                    a.setPadding(0, dp(3), 0, 0);
                    rowView.addView(t);
                    rowView.addView(a);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.bottomMargin = dp(8);
                    rowView.setLayoutParams(lp);
                    rowView.setOnClickListener(v -> {
                        PlaybackLauncher.play(RecognizeActivity.this, songs, pos);
                        Toast.makeText(RecognizeActivity.this, "开始播放「" + s.title + "」", Toast.LENGTH_SHORT).show();
                    });
                    listBox.addView(rowView);
                }
            });
        });
    }

    private void showStopIcon(boolean on) {
        if (on) {
            micBtn.setAlpha(1f);
            android.graphics.drawable.GradientDrawable sq = new android.graphics.drawable.GradientDrawable();
            sq.setColor(Color.WHITE);
            sq.setCornerRadius(dp(5));
            sq.setSize(dp(34), dp(34));
            micBtn.setImageDrawable(sq);
            micBtn.setColorFilter(null);
        }
    }

    private TextView actionChip(String label) {
        TextView t = text(label, 13, R.color.text_primary, true);
        t.setGravity(Gravity.CENTER);
        t.setBackgroundResource(R.drawable.bg_button_primary);
        t.setTextColor(getColor(R.color.white));
        t.setPadding(dp(12), dp(12), dp(12), dp(12));
        return t;
    }

    private void showTokenDialog() {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_dialog);
        int p = dp(20);
        box.setPadding(p, dp(18), p, dp(14));
        box.addView(text("自定义 AudD API Key（备用，选填）", 16, R.color.text_primary, true));
        TextView tip = text("主引擎是腾讯 QQ 音乐 + 酷狗，均免 Key 直接用。只有两路都没命中时才会走 AudD 公共通道；填了自己的 Key 可用个人额度。", 12, R.color.text_muted, false);
        tip.setPadding(0, dp(6), 0, dp(10));
        box.addView(tip);
        EditText input = new EditText(this);
        input.setHint("粘贴 AudD Token");
        input.setTextSize(13);
        input.setSingleLine(true);
        input.setText(SongRecognizer.loadToken(this));
        box.addView(input);
        TextView save = actionChip("保存");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        lp.topMargin = dp(12);
        box.addView(save, lp);
        save.setOnClickListener(v -> {
            SongRecognizer.saveToken(this, input.getText().toString());
            Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
            d.dismiss();
        });
        d.setContentView(box);
        d.show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) startRecording();
            else {
                statusText.setText("没有麦克风权限，无法听外部旋律");
                hintText.setText("在手机系统设置里给 VKeys 音乐开启「麦克风」权限后，再回来点大圆钮");
            }
        }
    }

    private void releaseRecorder() {
        if (audioRecord != null) {
            try { audioRecord.stop(); } catch (Exception ignored) { }
            try { audioRecord.release(); } catch (Exception ignored) { }
            audioRecord = null;
        }
        if (recordThread != null) {
            try { recordThread.join(1200L); } catch (Exception ignored) { }
            recordThread = null;
        }
    }

    @Override
    protected void onDestroy() {
        if (timer != null) timer.cancel();
        recording = false;
        releaseRecorder();
        io.shutdownNow();
        super.onDestroy();
    }

    private TextView text(String s, float sp, int colorRes, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(getColor(colorRes));
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
