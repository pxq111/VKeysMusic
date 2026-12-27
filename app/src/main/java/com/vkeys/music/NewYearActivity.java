package com.vkeys.music;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * 2027 元旦烟花动画彩蛋页：全屏 WebView 离线加载 assets/newyear.html（我们自己的烟花动画版）。
 *
 * <p>JS 桥 {@code window.VKeysAndroid}：{@code back()} 返回上一页、{@code haptic()} 轻震动、
 * {@code openNewYearPlaylist()} 跳转新年歌曲搜索（可直接播放真实歌曲）。</p>
 */
public class NewYearActivity extends Activity {

    private static final String PAGE = "file:///android_asset/newyear.html";
    private static final int BG = Color.parseColor("#090D26");

    private WebView webView;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        window.setStatusBarColor(BG);
        window.setNavigationBarColor(BG);
        View decor = window.getDecorView();
        decor.setSystemUiVisibility(decor.getSystemUiVisibility() & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        webView = new WebView(this);
        webView.setBackgroundColor(BG);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);

        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient());
        Bridge bridge = new Bridge();
        webView.addJavascriptInterface(bridge, "VKeysAndroid");
        webView.addJavascriptInterface(bridge, "VKBack");

        setContentView(webView);
        webView.loadUrl(PAGE);
    }

    private final class Bridge {
        @JavascriptInterface
        public void back() {
            runOnUiThread(NewYearActivity.this::finish);
        }

        @JavascriptInterface
        public void haptic() {
            runOnUiThread(() -> {
                if (webView != null) {
                    webView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                }
            });
        }

        @JavascriptInterface
        public void openNewYearPlaylist() {
            runOnUiThread(() -> {
                Intent intent = new Intent(NewYearActivity.this, PlaylistDetailActivity.class);
                intent.putExtra(PlaylistDetailActivity.EXTRA_PLAYLIST_ID, NewYearTracks.PLAYLIST_ID);
                startActivity(intent);
            });
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.setVisibility(View.GONE);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
