package com.vkeys.music;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Platform authorization centre: a WebView that loads each service's mobile login page and
 * harvests the resulting cookies.
 *
 * <p>The three platforms differ in how much they can ever yield here:</p>
 * <ul>
 *   <li><b>B站</b> logs in fully inside the WebView (password or QR). After login the cookie jar
 *       holds {@code SESSDATA} / {@code bili_jct} / {@code buvid3}, which is exactly what
 *       {@link BilibiliMusicSource} and {@link BiliCookieStore} need. This is the one case where
 *       a real device identity can be obtained without any signature work.</li>
 *   <li><b>网易云</b> sets {@code MUSIC_U} after login; it is forwarded by
 *       {@link NeteaseSearch} and the MV source.</li>
 *   <li><b>QQ 音乐</b> is included because the chart feed and search are QQ-based; its cookies
 *       only raise rate limits, playback still resolves through the other sources.</li>
 * </ul>
 *
 * <p>Cookies are captured on every page load and whenever the page finishes loading, because
 * some platforms set the session cookie only after a redirect or an async login request.</p>
 */
public class AuthActivity extends Activity {
    private static final String TAG = "VKeysAuth";

    private WebView webView;
    private TextView statusView;
    private final Map<String, Button> tabButtons = new LinkedHashMap<>();
    private String platform = CookieStore.BILIBILI;
    private final android.os.Handler captureHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable captureTicker = new Runnable() {
        @Override public void run() {
            capture(false);
            captureHandler.postDelayed(this, 2500L);
        }
    };

    /** Desktop UA for the QQ tab: the mobile site has no login entry at all. */
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private String defaultUserAgent = "";

    private static String homeUrl(String platform) {
        switch (platform) {
            case CookieStore.NETEASE:
                // 网页版二维码/验证码登录页（配合 DESKTOP_UA，写入标准网页 MUSIC_U Cookie）
                return "https://music.163.com/login";
            case CookieStore.TENCENT:
                // Desktop site: m.y.qq.com is a stripped-down page with no account login. The
                // "登录" control on the desktop homepage is injected by client-side JS and does
                // not always bind inside a WebView, so we go straight to the QR login page.
                return "https://y.qq.com/n/ryqq/login";
            case CookieStore.BILIBILI:
            default:
                return "https://m.bilibili.com/";
        }
    }

    private static String label(String platform) {
        switch (platform) {
            case CookieStore.NETEASE:
                return "在线曲库 A";
            case CookieStore.TENCENT:
                return "在线曲库 B";
            case CookieStore.BILIBILI:
            default:
                return "视频音源";
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_auth);

        findViewById(R.id.backButton).setOnClickListener(v -> finish());
        tabButtons.put(CookieStore.BILIBILI, findViewById(R.id.tabBili));
        tabButtons.put(CookieStore.NETEASE, findViewById(R.id.tabNetease));
        tabButtons.put(CookieStore.TENCENT, findViewById(R.id.tabTencent));
        for (Map.Entry<String, Button> entry : tabButtons.entrySet()) {
            entry.getValue().setOnClickListener(v -> switchPlatform(entry.getKey()));
        }

        statusView = findViewById(R.id.authStatus);
        findViewById(R.id.saveButton).setOnClickListener(v -> captureAndSave(true));
        findViewById(R.id.reloadButton).setOnClickListener(v -> webView.reload());

        FrameLayout container = findViewById(R.id.webContainer);
        webView = new WebView(this);
        container.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        configureWebView();

        AccountProfile.addListener(profileListener);
        switchPlatform(CookieStore.BILIBILI);
    }

    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        // A desktop-style UA breaks the mobile login flow on bilibili/netease, so the default
        // mobile UA is kept there and only the QQ tab switches to a desktop identity.
        String ua = settings.getUserAgentString();
        if (ua != null) {
            settings.setUserAgentString(ua.replace("; wv", ""));
        }
        defaultUserAgent = settings.getUserAgentString();
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                capture(false);
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        webView.setBackgroundColor(Color.parseColor("#0A0A0B"));
    }

    private void switchPlatform(String next) {
        platform = next;
        for (Map.Entry<String, Button> entry : tabButtons.entrySet()) {
            boolean active = entry.getKey().equals(platform);
            entry.getValue().setSelected(active);
            entry.getValue().setAlpha(active ? 1f : 0.55f);
        }
        // QQ 与网易云 PC 登录页都需要电脑端 UA，网页 Cookie 也才能在 PC 接口上被识别为已登录。
        if (CookieStore.TENCENT.equals(platform) || CookieStore.NETEASE.equals(platform)) {
            webView.getSettings().setUserAgentString(DESKTOP_UA);
        } else if (!defaultUserAgent.isEmpty()) {
            webView.getSettings().setUserAgentString(defaultUserAgent);
        }
        webView.stopLoading();
        webView.loadUrl(homeUrl(platform));
        refreshStatus();
    }

    /**
     * QQ stores its session cookies on sibling hosts ({@code y.qq.com}, {@code c.y.qq.com},
     * {@code u.y.qq.com}), so reading only the visited URL misses {@code qm_keyst}. Collect the
     * cookie jar of every relevant host and merge them.
     */
    private static final String[] QQ_COOKIE_HOSTS = {
            "https://y.qq.com/",
            "https://c.y.qq.com/",
            "https://u.y.qq.com/"
    };

    private String readCookie() {
        CookieManager manager = CookieManager.getInstance();
        try {
            if (CookieStore.TENCENT.equals(platform)) {
                // Deduplicate by cookie NAME: the same identity cookie appears on every sibling
                // host, and concatenating them verbatim would repeat uin/qm_keyst N times.
                Map<String, String> merged = new java.util.LinkedHashMap<>();
                for (String host : QQ_COOKIE_HOSTS) {
                    String part = manager.getCookie(host);
                    if (part == null || part.trim().isEmpty()) continue;
                    for (String piece : part.split(";")) {
                        String pair = piece.trim();
                        int eq = pair.indexOf('=');
                        if (eq <= 0) continue;
                        String name = pair.substring(0, eq).trim();
                        String value = pair.substring(eq + 1).trim();
                        // First non-empty value wins.
                        if (!merged.containsKey(name) || merged.get(name).isEmpty()) {
                            merged.put(name, value);
                        }
                    }
                }
                StringBuilder out = new StringBuilder();
                for (Map.Entry<String, String> entry : merged.entrySet()) {
                    if (entry.getValue().isEmpty()) continue;
                    if (out.length() > 0) out.append("; ");
                    out.append(entry.getKey()).append('=').append(entry.getValue());
                }
                return out.toString();
            }
            if (CookieStore.NETEASE.equals(platform)) {
                Map<String, String> merged = new java.util.LinkedHashMap<>();
                for (String host : new String[]{"https://music.163.com/",
                        "https://interface.music.163.com/", "https://m.music.163.com/"}) {
                    String part = manager.getCookie(host);
                    if (part == null || part.trim().isEmpty()) continue;
                    for (String piece : part.split(";")) {
                        String pair = piece.trim();
                        int eq = pair.indexOf('=');
                        if (eq <= 0) continue;
                        String name = pair.substring(0, eq).trim();
                        String value = pair.substring(eq + 1).trim();
                        if (!merged.containsKey(name) || merged.get(name).isEmpty()) merged.put(name, value);
                    }
                }
                StringBuilder out = new StringBuilder();
                for (Map.Entry<String, String> e : merged.entrySet()) {
                    if (e.getValue().isEmpty()) continue;
                    if (out.length() > 0) out.append("; ");
                    out.append(e.getKey()).append('=').append(e.getValue());
                }
                return out.toString();
            }
            String raw = manager.getCookie(homeUrl(platform));
            return raw == null ? "" : raw;
        } catch (Exception e) {
            Log.w(TAG, "cookie read failed", e);
            return "";
        }
    }

    /**
     * @param announce show a Toast explaining the outcome (only for explicit saves)
     */
    private void capture(boolean announce) {
        String raw = readCookie();
        if (raw == null || raw.trim().isEmpty()) {
            if (announce) toast("还没有拿到 Cookie，请先在页面里完成登录");
            return;
        }
        CookieStore.save(this, platform, raw);
        if (platform.equals(CookieStore.BILIBILI)) {
            // Mirror the harvested identity into the Bilibili store so the source sees it
            // immediately instead of waiting for the next 6-hour SPI refresh.
            BiliCookieStore.adoptFromCookieHeader(this, raw);
        }
        refreshStatus();
        if (announce) {
            if (isLoggedIn(platform, raw)) {
                toast("已保存 " + label(platform) + " 登录信息");
            } else {
                toast("已保存匿名指纹；如需登录请点右上角头像完成登录后再保存");
            }
        }
    }

    private void captureAndSave(boolean announce) {
        capture(announce);
    }

    private void refreshStatus() {
        String cookie = CookieStore.cookie(this, platform);
        if (cookie.isEmpty()) {
            statusView.setText(label(platform) + "：未授权 · 当前使用匿名访问");
            statusView.setTextColor(getColor(R.color.text_muted));
            return;
        }
        // Anonymous visits also carry a buvid3, so the presence of a cookie alone does not mean
        // the user actually logged in. Report the identity fields explicitly.
        AccountProfile.refreshAsync(this, false);
        boolean loggedIn = isLoggedIn(platform, cookie);
        if (loggedIn) {
            String extra = "";
            AccountProfile.Profile cached = AccountProfile.getCached(this, platform);
            if (cached != null && !cached.nickname.isEmpty()) {
                extra = " · 昵称「" + cached.nickname + "」";
            } else if (CookieStore.TENCENT.equals(platform)) {
                String uin = QqPlaylistApi.resolveUin(this);
                extra = uin.isEmpty() ? "（未识别到 QQ 号）" : "（QQ " + uin + "）";
            }
            statusView.setText(label(platform) + "：已登录" + extra + "（"
                    + summarize(cookie) + "）");
            statusView.setTextColor(ThemeColors.accent(this));
        } else {
            statusView.setText(label(platform) + "：仅匿名指纹，请点右上角头像完成登录后再保存");
            statusView.setTextColor(getColor(R.color.text_muted));
        }
    }

    /** True when the credential actually identifies a user, not just a device fingerprint. */
    private static boolean isLoggedIn(String platform, String cookie) {
        switch (platform) {
            case CookieStore.BILIBILI:
                return cookie.contains("SESSDATA=");
            case CookieStore.NETEASE:
                return cookie.contains("MUSIC_U=");
            case CookieStore.TENCENT:
                return cookie.contains("qqmusic_key=") || cookie.contains("qm_keyst=");
            default:
                return false;
        }
    }

    /** Shows which important fields are present without dumping secrets into the UI. */
    private String summarize(String cookie) {
        StringBuilder sb = new StringBuilder();
        for (String pair : cookie.split(";")) {
            String name = pair.trim();
            int eq = name.indexOf('=');
            if (eq > 0) name = name.substring(0, eq);
            if (name.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(name);
            if (sb.length() > 60) {
                sb.append(" …");
                break;
            }
        }
        return sb.length() == 0 ? "已保存" : sb.toString();
    }

    private final Runnable profileListener = new Runnable() {
        @Override public void run() {
            if (!isFinishing()) refreshStatus();
        }
    };

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        finish();
    }

    @Override
    protected void onPause() {
        super.onPause();
        captureHandler.removeCallbacks(captureTicker);
        if (webView != null) webView.onPause();
        // Persist cookies even if the user leaves without pressing 保存.
        try {
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {
        }
        if (!TextUtils.isEmpty(platform)) capture(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        captureHandler.removeCallbacks(captureTicker);
        captureHandler.postDelayed(captureTicker, 1500L);
    }

    @Override
    protected void onDestroy() {
        AccountProfile.removeListener(profileListener);
        captureHandler.removeCallbacks(captureTicker);
        if (webView != null) {
            FrameLayout container = findViewById(R.id.webContainer);
            if (container != null) container.removeView(webView);
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
