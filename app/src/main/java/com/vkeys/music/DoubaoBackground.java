package com.vkeys.music;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 豆包 driven invisibly from a background WebView.
 *
 * <p>One instance for the whole process. It owns a WebView that is never added to the window:
 * the View is created with an application context and kept off-screen, so the user never sees
 * 豆包 loading, typing or streaming - only the "AI 正在思考中…" dialog on the native page.</p>
 *
 * <p>The cookie jar is the platform-wide one, so the session the user established once in the
 * visible debug page ({@link DoubaoWebActivity}) is exactly what this hidden WebView sends.</p>
 *
 * <p>Run sequence:</p>
 * <ol>
 *   <li>load {@code https://www.doubao.com/chat/} (cookies already attached);</li>
 *   <li>wait for the composer and confirm the user is logged in;</li>
 *   <li>open the existing 「音乐」 conversation if the sidebar has one, otherwise create a single
 *       conversation and ask 豆包 to keep 音乐 in its title;</li>
 *   <li>type the prompt, send it, and poll until the scraped text contains a complete
 *       {@code songs} array (or the shared parser can already read songs from it);</li>
 *   <li>parse the answer and return the songs to the caller.</li>
 * </ol>
 *
 * <p>Every stage logs through {@link #TAG} with a step prefix, because a silent flow is
 * impossible to diagnose otherwise.</p>
 */
final class DoubaoBackground {
    private static final String TAG = "VKeysDoubaoBg";
    private static final String CHAT_URL = "https://www.doubao.com/chat/";

    /** Whole-run budget; the answer itself may legitimately take a while. */
    private static final long RUN_TIMEOUT_MS = 240000L;
    /** How long the SPA gets to render its composer before the wait is called a failure. */
    private static final long STATE_TIMEOUT_MS = 45000L;
    private static final long POLL_MS = 2000L;
    /**
     * How long a non-growing answer may go without ever closing its JSON before it is declared
     * truncated. Long on purpose: 豆包 pauses mid-answer (it shows a checkpoint and hides the
     * stop button) and the rest arrives a few seconds later.
     */
    private static final long INCOMPLETE_WINDOW_MS = 20000L;
    /** After sending, the answer needs to appear at all within this window. */
    private static final long FIRST_TOKEN_MS = 45000L;

    private static final DoubaoBackground INSTANCE = new DoubaoBackground();

    private final Handler ui = new Handler(Looper.getMainLooper());
    /**
     * Context the hidden WebView is created with.
     *
     * <p>An Activity context is used on purpose: the engine keeps per-context state (window
     * handle, configuration, fonts) and a WebView built on an application context behaves
     * differently across ROMs - {@code evaluateJavascript} callbacks in particular. The Activity
     * only has to outlive the run, which it does because the caller is the page that started it
     * and it cancels the run in {@code onDestroy}.</p>
     */
    private Context hostContext;
    private WebView webView;

    /** A run in progress, or null when idle. */
    private Run current;
    private int generation = 0;
    /** Main-frame load failure reported by the client of the current run, or "". */
    private String loadFailed = "";

    private DoubaoBackground() {
    }

    static DoubaoBackground get() {
        return INSTANCE;
    }

    /** Outcome of one background run. */
    static final class Outcome {
        final boolean ok;
        final List<Song> songs;
        final String message;
        /** Raw text the page produced, kept for the debug dump and the log. */
        final String raw;

        Outcome(boolean ok, List<Song> songs, String message, String raw) {
            this.ok = ok;
            this.songs = songs == null ? new ArrayList<>() : songs;
            this.message = message == null ? "" : message;
            this.raw = raw == null ? "" : raw;
        }
    }

    interface Callback {
        /** Always delivered on the main thread, exactly once per {@link #ask}. */
        void onResult(Outcome outcome);

        /** Progress sentence for the loading dialog. */
        void onStage(String stage);
    }

    /** True when a run is already going, so the caller can avoid double-starting one. */
    boolean isBusy() {
        return current != null;
    }

    /**
     * True when 豆包 cookies exist, i.e. the user has logged in at least once.
     *
     * <p>The cookie jar keeps a lot of anonymous tracking cookies, so length alone proves
     * nothing. A session is recognised by name: the passport/session cookies 豆包 sets only
     * after a successful login.</p>
     */
    boolean hasSession() {
        try {
            String cookie = CookieManager.getInstance().getCookie(CHAT_URL);
            if (cookie == null || cookie.trim().isEmpty()) return false;
            String lower = cookie.toLowerCase(java.util.Locale.ROOT);
            return lower.contains("sessionid") || lower.contains("sid_tt")
                    || lower.contains("sid_guard") || lower.contains("passport_")
                    || lower.contains("s_v_web_id=") || lower.contains("uid_tt")
                    || lower.contains("dotcom_user");
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Asks 豆包 for a recommendation in the background.
     *
     * <p>A previous run is cancelled first: two runs would compete for one WebView and produce
     * an answer neither caller could trust.</p>
     */
    void ask(Context context, String prompt, Callback callback) {
        if (context == null) return;
        hostContext = context;
        cancel();
        final int token = ++generation;
        final Run run = new Run(token, prompt, callback);
        current = run;
        run.startAt = System.currentTimeMillis();
        run.sentAt = run.startAt;
        run.lastChangeAt = run.startAt;

        Log.i(TAG, "run#" + token + " start, session=" + hasSession());
        DoubaoDebug.reset(hostContext);
        DoubaoDebug.log(hostContext, "=== run#" + token + " start, session=" + hasSession()
                + " prompt=" + run.prompt.length() + " 字 ===");
        stage(run, "正在唤醒 AI 助手…");

        WebView view = ensureWebView();
        if (view == null) {
            finish(run, new Outcome(false, null, "后台浏览器初始化失败", ""));
            return;
        }
        final String url = CHAT_URL + "?vkeys=" + token;
        loadFailed = "";
        view.loadUrl(url);

        ui.postDelayed(run.timeout, RUN_TIMEOUT_MS);
        // Poll the page state; the first successful poll kicks off the injection.
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                pollState(run);
            }
        }, 3500L);
    }

    /** Stops the current run (page keeps loading for the next one). */
    void cancel() {
        Run run = current;
        if (run == null) return;
        Log.i(TAG, "run#" + run.token + " cancelled");
        run.active = false;
        current = null;
        ui.removeCallbacks(run.timeout);
        if (webView != null) webView.stopLoading();
    }

    // ---------------------------------------------------------------------------------
    // WebView
    // ---------------------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private WebView ensureWebView() {
        if (webView != null) return webView;
        if (hostContext == null) return null;
        try {
            WebView.setWebContentsDebuggingEnabled(false);
            WebView view = new WebView(hostContext);
            // Keep it attached to a detached container so the engine renders layouts and
            // timers the way they behave on a visible page, without ever drawing on screen.
            view.setLayoutParams(new ViewGroup.LayoutParams(360, 640));
            view.setVisibility(View.INVISIBLE);

            WebSettings settings = view.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setDatabaseEnabled(true);
            settings.setJavaScriptCanOpenWindowsAutomatically(true);
            settings.setSupportMultipleWindows(false);
            settings.setCacheMode(WebSettings.LOAD_DEFAULT);
            settings.setUseWideViewPort(true);
            settings.setLoadWithOverviewMode(true);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            }
            String ua = settings.getUserAgentString();
            if (ua != null && !ua.contains("VKeysMusic")) {
                settings.setUserAgentString(ua + " VKeysMusic/" + BuildConfig.VERSION_NAME);
            }

            CookieManager cookies = CookieManager.getInstance();
            cookies.setAcceptCookie(true);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                cookies.setAcceptThirdPartyCookies(view, true);
            }

            view.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    Log.i(TAG, "page finished " + url);
                    CookieManager.getInstance().flush();
                }

                @Override
                public void onReceivedError(WebView view, WebResourceRequest request,
                                            WebResourceError error) {
                    if (request.isForMainFrame()) {
                        Log.w(TAG, "main frame error: " + error.getErrorCode() + " "
                                + error.getDescription());
                        loadFailed = "页面加载失败：" + error.getDescription();
                    }
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    // 豆包 redirects to passport.* for a login; keep every hop inside this view,
                    // otherwise the page silently becomes an empty document.
                    return false;
                }
            });
            view.setWebChromeClient(new WebChromeClient());
            webView = view;
            Log.i(TAG, "hidden WebView created");
            return webView;
        } catch (Throwable e) {
            // A WebView without a window can fail on unusual ROMs; report instead of crashing.
            Log.e(TAG, "cannot create hidden WebView: " + e, e);
            webView = null;
            return null;
        }
    }

    // ---------------------------------------------------------------------------------
    // Run state machine
    // ---------------------------------------------------------------------------------

    /**
     * Waits until 豆包's composer exists, then starts the injection.
     *
     * <p>Three outcomes are distinguished, because they need different messages:</p>
     * <ul>
     *   <li><b>editor present</b> - ready, proceed;</li>
     *   <li><b>login markers present</b> - ask the user to log in once;</li>
     *   <li><b>neither</b> - the SPA is still booting (it renders asynchronously after
     *       {@code onPageFinished}), so keep polling until the deadline.</li>
     * </ul>
     */
    private void pollState(Run run) {
        if (run != current) return;
        final Run same = run;
        eval(DoubaoJs.state(), raw -> {
            if (!same.active || webView == null) return;
            long waited = System.currentTimeMillis() - same.startAt;
            JSONObject state = parse(raw);
            if (state == null) {
                // No answer from the page yet: maybe still loading, maybe a load error.
                if (!loadFailed.isEmpty()) {
                    finish(same, new Outcome(false, null, loadFailed, ""));
                    return;
                }
                stage(same, "正在打开 AI 助手…");
                schedule(same, () -> pollState(same), POLL_MS);
                return;
            }
            if (state.optBoolean("editor")) {
                Log.i(TAG, "run#" + same.token + " composer ready after " + waited + "ms");
                startInjection(same);
                return;
            }
            if (state.optBoolean("login")) {
                String url = state.optString("url", "");
                Log.i(TAG, "run#" + same.token + " login wall at " + url);
                finish(same, new Outcome(false, null,
                        "AI 助手还没登录，请先去「设置 → AI 助手登录/调试」扫码登录一次", url));
                return;
            }
            if (!loadFailed.isEmpty()) {
                finish(same, new Outcome(false, null, loadFailed, ""));
                return;
            }
            if (waited > STATE_TIMEOUT_MS) {
                String url = state.optString("url", "");
                Log.w(TAG, "run#" + same.token + " composer never appeared, url=" + url);
                finish(same, new Outcome(false, null,
                        "AI 助手页面没有加载出输入框（" + url + "），请稍后重试", url));
                return;
            }
            stage(same, "正在打开 AI 助手… " + (waited / 1000) + "s");
            schedule(same, () -> pollState(same), POLL_MS);
        });
    }

    /**
     * Opens the reusable 「音乐」 conversation, or creates exactly one if the sidebar has none.
     *
     * <p>The opening line is prepended on a fresh conversation only, so 豆包 titles the thread
     * with 音乐 and the next run finds it instead of creating another one.</p>
     */
    private void startInjection(Run run) {
        stage(run, "正在查找「音乐」对话…");
        eval(DoubaoJs.findMusicConversation(), result -> {
            if (!run.active) return;
            String token = result == null ? "" : result.trim();
            Log.i(TAG, "run#" + run.token + " music conversation lookup=" + token);
            DoubaoDebug.append(hostContext, "lookup=" + token);
            // The script answers "found:<title>" when it clicked an existing conversation.
            if (token.startsWith("found")) {
                run.reusedConversation = true;
                stage(run, "已找到「音乐」对话，正在进入…");
                schedule(run, () -> typePrompt(run), 2000L);
                return;
            }
            // Nothing reusable: create exactly one conversation and keep its title.
            stage(run, "还没有「音乐」对话，正在创建…");
            eval(DoubaoJs.newConversation(), ignored -> {
                if (!run.active) return;
                run.createdConversation = true;
                schedule(run, () -> typePrompt(run), 1800L);
            });
        });
    }

    private void typePrompt(Run run) {
        if (!run.active || webView == null) return;
        stage(run, "正在把口味发给 AI 助手…");
        // On a brand-new conversation the first line asks 豆包 to keep "音乐" in the title, so
        // the next run can find this conversation instead of creating another one.
        final String prompt = run.createdConversation && !run.openingSent
                ? DoubaoJs.OPENING_LINE + "\n\n" + run.prompt
                : run.prompt;
        eval(DoubaoJs.fillInput(prompt), result -> {
            if (!run.active) return;
            if (result != null && result.contains("no-editor")) {
                if (run.fillRetries++ < 3) {
                    schedule(run, () -> typePrompt(run), 2500L);
                } else {
                    finish(run, new Outcome(false, null, "找不到 AI 助手输入框", ""));
                }
                return;
            }
            if (run.createdConversation) run.openingSent = true;
            if (!"ok".equals(result) && !"empty".equals(result)) {
                Log.w(TAG, "run#" + run.token + " fill result=" + result);
            }
            schedule(run, () -> sendPrompt(run), 800L);
        });
    }

    private void sendPrompt(Run run) {
        if (!run.active || webView == null) return;
        stage(run, "正在发送问题…");
        eval(DoubaoJs.send(), result -> {
            if (!run.active) return;
            Log.i(TAG, "run#" + run.token + " send=" + result);
            stage(run, "AI 正在思考中…");
            run.sentAt = System.currentTimeMillis();
            run.lastChangeAt = run.sentAt;
            schedule(run, () -> pollAnswer(run), 3000L);
        });
    }

    /**
     * Watches the answer until the page says it is done, then hands the full text to the parser.
     *
     * <p>Completion needs <b>both</b> signals, because either alone misreads 豆包:</p>
     * <ul>
     *   <li><b>not streaming</b> - the "停止生成" button is gone;</li>
     *   <li><b>syntactically finished</b> - the text ends with the closing {@code }]} of the JSON
     *       object, which is the moment the twenty songs are actually all there.</li>
     * </ul>
     * <p>A short quiet window (1.5s) is still required after both, so the final token is not
     * missed, and a longer quiet window alone (6s) concludes the answer when the model chose not
     * to emit JSON at all - in that case the parse failure is reported verbatim instead of the
     * run hanging.</p>
     */
    private void pollAnswer(Run run) {
        if (!run.active) return;
        eval(DoubaoJs.pollAnswer(), raw -> {
            if (!run.active) return;
            JSONObject state = parse(raw);
            if (state == null) {
                schedule(run, () -> pollAnswer(run), POLL_MS);
                return;
            }
            String text = state.optString("text", "");
            int length = text.length();
            boolean streaming = state.optBoolean("streaming");
            // The page reports whether it could cut a complete songs array out of the text. This,
            // not the end of the string, is what "the answer is finished" means here.
            boolean hasJson = state.optBoolean("hasJson", state.optBoolean("complete"));
            long now = System.currentTimeMillis();

            if (length > run.bestLength) {
                run.bestLength = length;
                run.bestText = text;
                run.lastChangeAt = now;
            }
            long settled = now - run.lastChangeAt;
            // Two independent ways to prove the answer is complete:
            //   1) the page cut a balanced songs array out of the text;
            //   2) our own parser already gets songs out of the best text we saw.
            // Either one ends the run as soon as the text stops changing for a moment, which is
            // what stops 豆包 from regenerating a second answer while we wait.
            boolean parsedOk = !parseSongsQuiet(run.bestText).isEmpty();
            boolean ready = hasJson || parsedOk;
            DoubaoDebug.append(hostContext, "poll len=" + length + " streaming=" + streaming
                    + " hasJson=" + hasJson + " parsed=" + parsedOk
                    + " settled=" + settled + "ms best=" + run.bestLength
                    + " preview=" + preview(text));
            stage(run, streaming ? "AI 正在思考中… " + length + " 字"
                    : (ready ? "AI 回答完成，正在整理…" : "AI 还在写，继续等…"));

            if (ready && settled >= 1200L) {
                Log.i(TAG, "run#" + run.token + " finished: hasJson=" + hasJson
                        + " parsed=" + parsedOk);
                finishWithAnswer(run, run.bestText);
                return;
            }
            // Nothing parseable yet. Settled for a long time means 豆包 stopped without a usable
            // list; report it plainly instead of hanging until the hard timeout.
            if (!streaming && !ready && length > 0 && settled >= INCOMPLETE_WINDOW_MS) {
                DoubaoDebug.log(hostContext, "回答没有可用 JSON，放弃等待");
                finish(run, new Outcome(false, null,
                        "AI 的回答还没有写完（" + run.bestLength + " 字），请再点一次",
                        run.bestText));
                return;
            }
            if (length == 0 && now - run.sentAt > FIRST_TOKEN_MS) {
                finish(run, new Outcome(false, null,
                        hasSession() ? "AI 助手没有返回内容，请稍后重试"
                                : "AI 助手还没登录，请先去「设置 → AI 助手登录/调试」登录", ""));
                return;
            }
            schedule(run, () -> pollAnswer(run), POLL_MS);
        });
    }

    /** Parser probe used on every poll; silent on failure so it does not spam the dump. */
    private static List<Song> parseSongsQuiet(String text) {
        try {
            return AiRecommender.parseSongs(text);
        } catch (Throwable e) {
            return new ArrayList<>();
        }
    }

    /** One-line preview for the debug log, so a wrong element is visible at a glance. */
    private static String preview(String text) {
        if (text == null) return "<null>";
        String flat = text.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() <= 160 ? flat : flat.substring(0, 160) + "…";
    }

    /** 固定标题：新建的对话必须改成这个名字，否则下次查找不到又会新建，陷入无限开新窗口。 */
    private static final String MUSIC_CONVERSATION_TITLE = "音乐推荐";

    /**
     * 把本次新建的对话强制改名成 {@link #MUSIC_CONVERSATION_TITLE}。
     * 之前 renameConversation/finishRename 写了却从未调用，只能指望豆包自己把"音乐"写进标题；
     * 一旦它没有照做，下次 findMusicConversation 就找不到，每次推荐都新建一个对话。
     */
    private void ensureMusicTitle(Run run) {
        if (!run.createdConversation || webView == null) return;
        // 用 ui.postDelayed 而不是 schedule(run,...)：finish() 会把 run.active 置 false，
        // 走 schedule 的话第二步重命名永远被跳过，这正是之前只写不调用之外的另一个坑。
        eval(DoubaoJs.renameConversation(MUSIC_CONVERSATION_TITLE), result -> {
            Log.i(TAG, "rename step1=" + result);
            if (!"menu-opened".equals(result)) return;
            ui.postDelayed(() -> eval(DoubaoJs.finishRename(MUSIC_CONVERSATION_TITLE),
                    second -> Log.i(TAG, "rename step2=" + second)), 400L);
        });
    }

    private void finishWithAnswer(Run run, String text) {
        Log.i(TAG, "run#" + run.token + " answer len=" + (text == null ? 0 : text.length()));
        Log.d("DoubaoParse", "抓到的原始文本: " + (text == null ? "<null>" : text));
        if (text == null || text.trim().isEmpty()) {
            finish(run, new Outcome(false, null, "AI 助手返回了空内容", ""));
            return;
        }
        List<Song> songs;
        try {
            songs = AiRecommender.parseSongs(hostContext, text);
        } catch (Throwable e) {
            // A parser crash must never take the page down with it.
            Log.e("DoubaoParse", "解析异常", e);
            DoubaoDebug.log(hostContext, "解析异常: " + e);
            finish(run, new Outcome(false, null, "解析 AI 回答时出错：" + e, text));
            return;
        }
        if (songs.isEmpty()) {
            finish(run, new Outcome(false, null,
                    "AI 的回答里没有解析出歌单格式", text));
            return;
        }
        // 新建的对话立刻改成固定标题，保证下次能复用、不再无限新建。
        ensureMusicTitle(run);
        finish(run, new Outcome(true, songs, "AI 助手为你挑了 " + songs.size() + " 首", text));
    }

    // ---------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------

    /** One conversation run. Mutable fields are only touched on the main thread. */
    private final class Run {
        final int token;
        final String prompt;
        final Callback callback;
        long startAt;
        long sentAt;
        long lastChangeAt;
        int bestLength;
        String bestText = "";
        int fillRetries;
        /** True when this run had to create the 音乐 conversation (so it must be titled). */
        boolean createdConversation;
        /** True when the opening line was already typed, so it is not repeated. */
        boolean openingSent;
        /** True when an existing 音乐 conversation was reused. */
        boolean reusedConversation;
        /** False once this run was cancelled or finished; posted tasks check it before acting. */
        boolean active = true;

        /** The timeout that fails the run. */
        final Runnable timeout = new Runnable() {
            @Override
            public void run() {
                timeout(Run.this);
            }
        };

        Run(int token, String prompt, Callback callback) {
            this.token = token;
            this.prompt = prompt == null ? "" : prompt;
            this.callback = callback;
        }
    }

    private void timeout(Run run) {
        if (!run.active) return;
        Log.w(TAG, "run#" + run.token + " timed out");
        finish(run, new Outcome(false, null, "AI 助手思考超时，请稍后重试", run.bestText));
    }

    private void schedule(Run run, Runnable task, long delayMs) {
        if (!run.active) return;
        ui.postDelayed(() -> {
            if (run.active) task.run();
        }, delayMs);
    }

    private void stage(Run run, String stage) {
        if (run.callback != null) {
            final String text = stage;
            ui.post(() -> {
                if (run.callback != null) run.callback.onStage(text);
            });
        }
    }

    private void finish(Run run, Outcome outcome) {
        if (!run.active) return;
        run.active = false;
        current = null;
        ui.removeCallbacks(run.timeout);
        Log.i(TAG, "run#" + run.token + " finished ok=" + outcome.ok
                + " message=" + outcome.message);
        final Outcome result = outcome;
        final Callback callback = run.callback;
        if (callback != null) {
            ui.post(() -> callback.onResult(result));
        }
    }

    private void eval(String script, java.util.function.Consumer<String> onResult) {
        WebView view = webView;
        if (view == null) {
            if (onResult != null) onResult.accept("");
            return;
        }
        try {
            view.evaluateJavascript(script, value -> {
                String clean = value == null ? "" : value;
                if (clean.length() >= 2 && clean.startsWith("\"") && clean.endsWith("\"")) {
                    clean = clean.substring(1, clean.length() - 1);
                }
                clean = clean.replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\");
                if (onResult != null) onResult.accept(clean);
            });
        } catch (Throwable e) {
            Log.w(TAG, "evaluateJavascript failed: " + e);
            if (onResult != null) onResult.accept("");
        }
    }

    private static JSONObject parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return null;
        }
    }

    /** Releases the hidden WebView; used by the settings page's "clear" action. */
    void destroy() {
        cancel();
        WebView view = webView;
        webView = null;
        if (view != null) {
            try {
                view.stopLoading();
                view.loadUrl("about:blank");
                view.destroy();
                Log.i(TAG, "hidden WebView destroyed");
            } catch (Throwable ignored) {
            }
        }
        hostContext = null;
    }

    /**
     * Called by the owning page when it goes away for good.
     *
     * <p>The WebView was created with that Activity's context, so it must not outlive it; the
     * next run builds a fresh view (cookies live in the platform store, not in the view).</p>
     */
    void releaseHost(Context context) {
        if (context == null || hostContext != context) return;
        Log.i(TAG, "host released, tearing down hidden WebView");
        destroy();
    }
}
