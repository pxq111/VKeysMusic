package com.vkeys.music;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 豆包 WebView shell.
 *
 * <p>Scope of this build: load {@code https://www.doubao.com} in an embedded browser, keep the
 * login across launches, and give the user working back / reload / open-in-browser controls.
 * The scripted conversation (new chat, auto prompt, answer scraping) is deliberately not wired
 * yet - it is added once the page's DOM is known to be stable in this WebView.</p>
 *
 * <p>Cookie persistence is done in three places, because the platform only honours all of
 * them together:</p>
 * <ol>
 *   <li>{@code CookieManager.setAcceptCookie(true)} plus {@code setAcceptThirdPartyCookies}
 *       before the first request of the session;</li>
 *   <li>every finished page is flushed with {@code flush()}, which is what actually writes the
 *       sandboxed cookie store to disk;</li>
 *   <li>the cookie store is flushed again in {@link #onPause()} and {@link #onDestroy()}, so a
 *       kill from the recents screen does not lose the session.</li>
 * </ol>
 */
public class DoubaoWebActivity extends Activity {
    /** Optional start URL; defaults to the 豆包 chat page. */
    public static final String EXTRA_URL = "url";

    private static final String HOME_URL = "https://www.doubao.com/chat/";
    private static final String TAG = "VKeysDoubao";

    private final Handler ui = new Handler(Looper.getMainLooper());

    private WebView webView;
    private ProgressBar progress;
    private TextView status;
    private View errorPanel;
    private TextView errorText;
    private String currentUrl = HOME_URL;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_doubao);

        // Cookies must be accepted before the first request goes out.
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);

        webView = findViewById(R.id.doubaoWebView);
        progress = findViewById(R.id.doubaoProgress);
        status = findViewById(R.id.doubaoStatus);
        errorPanel = findViewById(R.id.doubaoError);
        errorText = findViewById(R.id.doubaoErrorText);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            cookies.setAcceptThirdPartyCookies(webView, true);
        }

        ImageButton back = findViewById(R.id.doubaoBack);
        back.setOnClickListener(v -> {
            if (webView.canGoBack()) webView.goBack();
            else finish();
        });
        ImageButton reload = findViewById(R.id.doubaoReload);
        reload.setOnClickListener(v -> {
            errorPanel.setVisibility(View.GONE);
            webView.reload();
        });
        Button external = findViewById(R.id.doubaoExternal);
        external.setOnClickListener(v -> openInBrowser(currentUrl));
        Button retry = findViewById(R.id.doubaoRetry);
        retry.setOnClickListener(v -> {
            errorPanel.setVisibility(View.GONE);
            webView.loadUrl(currentUrl);
        });
        TextView title = findViewById(R.id.doubaoTitle);
        title.setText("AI 助手 · 登录 / 调试");

        configure(webView.getSettings());
        webView.setWebViewClient(new ShellClient());
        webView.setWebChromeClient(new ShellChromeClient());

        String start = getIntent().getStringExtra(EXTRA_URL);
        webView.loadUrl(start == null || start.trim().isEmpty() ? HOME_URL : start.trim());
        renderLoginHint();
    }

    /**
     * This page exists for two reasons only: log in once, and diagnose the shell.
     *
     * <p>The scripted conversation is not driven from here any more - {@link DoubaoBackground}
     * owns the background WebView and reuses the cookies this page stores. Keeping the visible
     * page free of automation also means a half-finished script can never fight the hidden one
     * for the same conversation.</p>
     */
    private void renderLoginHint() {
        boolean loggedIn = DoubaoBackground.get().hasSession();
        status.setText(loggedIn
                ? "已登录 AI 助手，后台推荐可以直接使用 · " + hostOf(currentUrl)
                : "还没登录 AI 助手 · 请在这里扫码或密码登录一次");
        status.setTextColor(getColor(loggedIn ? R.color.accent : R.color.text_muted));
    }

    /** Settings a modern chat SPA needs; everything else stays at the platform default. */
    private void configure(WebSettings settings) {
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        }
        // The system WebView already identifies itself as a mobile Chrome; keep that UA (the
        // desktop site refuses to render its composer in an embedded view) and only tag the app.
        String ua = settings.getUserAgentString();
        if (ua != null && !ua.contains("VKeysMusic")) {
            settings.setUserAgentString(ua + " VKeysMusic/" + BuildConfig.VERSION_NAME);
        }
    }

    /**
     * Writes the cookie store to disk. Called after every finished page and on every lifecycle
     * stop, which is what keeps the login across app restarts.
     */
    private void flushCookies() {
        try {
            CookieManager.getInstance().flush();
        } catch (Exception e) {
            android.util.Log.w(TAG, "cookie flush failed: " + e.getMessage());
        }
    }

    private void showProgress(int value) {
        if (progress == null) return;
        if (value >= 100) {
            progress.setVisibility(View.GONE);
        } else {
            progress.setVisibility(View.VISIBLE);
            progress.setProgress(Math.max(0, value));
        }
    }

    private void showError(String message) {
        errorText.setText(message);
        errorPanel.setVisibility(View.VISIBLE);
    }

    private void openInBrowser(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onPause() {
        flushCookies();
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        flushCookies();
        if (webView != null) {
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    /** Page lifecycle mirror: progress, title and errors all land in the same shell UI. */
    private final class ShellClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            String url = request.getUrl().toString();
            currentUrl = url;
            // Keep every doubao (and its login/SSO) host inside the shell; anything else is a
            // link the user asked for and belongs in a real browser.
            if (isDoubaoHost(request.getUrl())) return false;
            openInBrowser(url);
            return true;
        }

        @SuppressWarnings("deprecation")
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            currentUrl = url;
            if (isDoubaoHost(Uri.parse(url))) return false;
            openInBrowser(url);
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            currentUrl = url;
            status.setText("正在加载…");
            showProgress(5);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            currentUrl = url;
            showProgress(100);
            status.setText("已加载 " + hostOf(url));
            flushCookies();
            renderLoginHint();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request,
                                    WebResourceError error) {
            if (request.isForMainFrame()) {
                showProgress(100);
                status.setText("加载失败");
                showError("页面加载失败：" + describe(error)
                        + "\n请检查网络，或点右上角用浏览器打开。");
            }
        }

        @SuppressWarnings("deprecation")
        @Override
        public void onReceivedError(WebView view, int errorCode, String description,
                                    String failingUrl) {
            if (failingUrl != null && failingUrl.startsWith("http")) {
                showProgress(100);
                showError("页面加载失败：" + description);
            }
        }
    }

    private final class ShellChromeClient extends WebChromeClient {
        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            showProgress(newProgress);
        }

        @Override
        public void onReceivedTitle(WebView view, String title) {
            if (title == null || title.trim().isEmpty()) return;
            TextView bar = findViewById(R.id.doubaoTitle);
            if (bar != null) bar.setText(title);
        }
    }

    private static String describe(WebResourceError error) {
        if (error == null) return "未知错误";
        return error.getDescription() + "（" + error.getErrorCode() + "）";
    }

    private static String hostOf(String url) {
        try {
            String host = Uri.parse(url).getHost();
            return host == null ? "" : host;
        } catch (Exception e) {
            return "";
        }
    }

    /** doubao.com plus the SSO hosts it redirects through for a login. */
    private static boolean isDoubaoHost(Uri uri) {
        if (uri == null || uri.getHost() == null) return false;
        String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
        return host.endsWith("doubao.com")
                || host.endsWith("bytedance.com")
                || host.endsWith("bytednsdoc.com")
                || host.endsWith("volccdn.com")
                || host.endsWith("zijieapi.com");
    }
}
