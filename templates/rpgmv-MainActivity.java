// TEMPLATE ? reference Android WebView wrapper for NW.js / RPG Maker MV games (see references/07-rpgmaker-mv-webview.md).
// Reuse: rename package/applicationId per flavor, replace BuildConfig.UNZIPPED_BYTES in build.gradle,
// ship the patched www/ as assets/game.zip (templates/make_rpg_payload.py). Pure framework Java, no AndroidX.
package com.jjzbruce.rpgmv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Native WebView wrapper for RPG Maker MV (NW.js) games.
 * First launch unzips the bundled game.zip to files/game, then serves it from the virtual origin
 * https://game.local/ through shouldInterceptRequest. On-screen gamepad (D-pad + ABXY + Start/Option,
 * ABXY/Start/Option unbound by default) dispatches synthetic KeyboardEvents into the page via window.__mvKey.
 */
public class MainActivity extends Activity {
    private static final String TAG = "RpgMvWrapper";
    private static final String GAME_HOST = "game.local";
    private static final String START_URL = "https://" + GAME_HOST + "/index.html";
    private static final String PREFS = "rpgmv";
    private static final String MARKER = ".ready_v3";

    // overlay key slots (also the order shown in the mapping panel)
    private static final String[] SLOTS = {"up", "down", "left", "right", "A", "B", "X", "Y", "Start", "Option"};
    private static final String[] SLOT_LABELS = {"方向键 · 上", "方向键 · 下", "方向键 · 左", "方向键 · 右", "A", "B", "X", "Y", "Start", "Option"};
    private static final int[] SLOT_DEFAULTS = {38, 40, 37, 39, -1, -1, -1, -1, -1, -1};

    private static final int[] KEY_CODES;
    private static final String[] KEY_LABELS;

    static {
        ArrayList<Integer> codes = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        addKey(codes, labels, -1, "（未设置）");
        addKey(codes, labels, 38, "方向键 ↑");
        addKey(codes, labels, 40, "方向键 ↓");
        addKey(codes, labels, 37, "方向键 ←");
        addKey(codes, labels, 39, "方向键 →");
        addKey(codes, labels, 13, "回车 Enter");
        addKey(codes, labels, 32, "空格 Space");
        addKey(codes, labels, 27, "Esc（取消 / 菜单）");
        addKey(codes, labels, 9, "Tab");
        addKey(codes, labels, 8, "退格 Backspace");
        addKey(codes, labels, 16, "Shift（按住）");
        addKey(codes, labels, 17, "Ctrl（按住）");
        addKey(codes, labels, 18, "Alt（按住）");
        addKey(codes, labels, 33, "PageUp");
        addKey(codes, labels, 34, "PageDown");
        addKey(codes, labels, 45, "Insert");
        addKey(codes, labels, 46, "Delete");
        addKey(codes, labels, 36, "Home");
        addKey(codes, labels, 35, "End");
        for (int i = 1; i <= 12; i++) addKey(codes, labels, 111 + i, "F" + i);
        for (char c = 'A'; c <= 'Z'; c++) addKey(codes, labels, (int) c, String.valueOf(c));
        for (char c = '0'; c <= '9'; c++) addKey(codes, labels, (int) c, String.valueOf(c));
        KEY_CODES = new int[codes.size()];
        KEY_LABELS = new String[labels.size()];
        for (int i = 0; i < codes.size(); i++) {
            KEY_CODES[i] = codes.get(i);
            KEY_LABELS[i] = labels.get(i);
        }
    }

    private static void addKey(ArrayList<Integer> codes, ArrayList<String> labels, int code, String label) {
        codes.add(code);
        labels.add(label);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private FrameLayout root;
    private WebView webView;
    private FrameLayout overlay;
    private View progressView;
    private TextView progressStatus;
    private ProgressBar progressBar;
    private View mappingPanel;
    private LinearLayout mappingList;
    private boolean mappingOpen = false;
    private boolean pageLoaded = false;
    private File gameDir;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        hideSystemUi();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        gameDir = new File(getFilesDir(), "game");
        ensureExtracted();
    }

    private void hideSystemUi() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private TextView makeText(String text, float sizeSp, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTextColor(color);
        return tv;
    }

    private Button makeButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        return b;
    }

    // ------------------------------------------------------------------ extraction

    private void ensureExtracted() {
        if (new File(gameDir, "index.html").isFile() && new File(gameDir, MARKER).isFile()) {
            initWebView();
            return;
        }
        showProgressView();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                extractGame();
                ui.post(() -> {
                    hideProgressView();
                    initWebView();
                });
            } catch (final Exception e) {
                Log.e(TAG, "extract failed", e);
                ui.post(() -> {
                    if (progressStatus != null) progressStatus.setText("解压失败：" + e.getMessage());
                });
            }
        });
    }

    private void showProgressView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.rgb(12, 12, 16));
        TextView title = makeText(getString(R.string.app_name) + " · 首次启动", 22, Color.WHITE);
        title.setGravity(Gravity.CENTER);
        box.addView(title);
        progressStatus = makeText("正在解压游戏数据…", 15, 0xFFB0BEC5);
        progressStatus.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(14);
        box.addView(progressStatus, stLp);
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(14);
        box.addView(progressBar, bLp);
        TextView hint = makeText("仅首次启动需要解压，请勿退出（之后会直接进入游戏）", 13, 0xFF78909C);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(12);
        box.addView(hint, hLp);
        progressView = box;
        root.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void hideProgressView() {
        if (progressView != null) {
            root.removeView(progressView);
            progressView = null;
        }
    }

    private void extractGame() throws Exception {
        if (gameDir.isDirectory()) deleteRecursive(gameDir);
        if (!gameDir.mkdirs()) throw new IOException("无法创建目录");
        final long total = BuildConfig.UNZIPPED_BYTES;
        long written = 0;
        int lastPct = -1;
        byte[] buf = new byte[1 << 20];
        try (InputStream raw = getAssets().open("game.zip"); ZipInputStream zin = new ZipInputStream(raw)) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                String name = e.getName();
                if (name.contains("..") || name.startsWith("/")) continue;
                File target = new File(gameDir, name);
                if (e.isDirectory()) {
                    target.mkdirs();
                } else {
                    File parent = target.getParentFile();
                    if (parent != null && !parent.isDirectory()) parent.mkdirs();
                    try (FileOutputStream out = new FileOutputStream(target)) {
                        int n;
                        while ((n = zin.read(buf)) != -1) {
                            out.write(buf, 0, n);
                            written += n;
                            if (total > 0) {
                                final int pct = (int) Math.min(100, written * 100 / total);
                                if (pct != lastPct) {
                                    lastPct = pct;
                                    ui.post(() -> {
                                        if (progressBar != null) {
                                            progressBar.setProgress(pct);
                                            progressStatus.setText("正在解压游戏数据… " + pct + "%");
                                        }
                                    });
                                }
                            }
                        }
                    }
                }
                zin.closeEntry();
            }
        }
        if (!new File(gameDir, "index.html").isFile()) throw new IOException("游戏文件不完整");
        FileOutputStream m = new FileOutputStream(new File(gameDir, MARKER));
        m.write('1');
        m.close();
        Log.i(TAG, "extracted " + written + " bytes");
    }

    private static void deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        f.delete();
    }

    // ------------------------------------------------------------------ WebView

    private void initWebView() {
        if (webView != null) {
            root.removeView(webView);
            webView.destroy();
        }
        webView = new WebView(this);
        webView.setBackgroundColor(Color.BLACK);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (Build.VERSION.SDK_INT >= 26) {
            try { s.setSafeBrowsingEnabled(false); } catch (Throwable ignored) {}
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return serve(request.getUrl(), request.getRequestHeaders());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                return u == null || !GAME_HOST.equals(u.getHost());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                Log.i(TAG, "onPageFinished " + url);
                view.requestFocus();
                // WebAudio may start suspended on some WebView builds; nudge it now and after startup settles.
                view.evaluateJavascript("window.__mvResumeAudio && window.__mvResumeAudio()", null);
                view.postDelayed(() -> {
                    if (webView == view) view.evaluateJavascript("window.__mvResumeAudio && window.__mvResumeAudio()", null);
                }, 1500);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                Log.e(TAG, "WebView render process gone, didCrash=" + detail.didCrash());
                root.removeView(view);
                webView = null;
                ui.postDelayed(MainActivity.this::initWebView, 500);
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                Log.i("MVConsole", cm.message() + "  @ " + cm.sourceId() + ":" + cm.lineNumber());
                return true;
            }
        });

        root.addView(webView, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (overlay != null) root.removeView(overlay);
        buildOverlay();
        root.addView(overlay);
        webView.loadUrl(START_URL);
    }

    private static boolean isTextMime(String mime) {
        return mime.startsWith("text/") || mime.equals("application/javascript") || mime.equals("application/json")
            || mime.equals("image/svg+xml") || mime.equals("application/xml");
    }

    private static String mimeOf(String name) {
        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ENGLISH) : "";
        switch (ext) {
            case "html": case "htm": return "text/html";
            case "js": return "application/javascript";
            case "css": return "text/css";
            case "json": return "application/json";
            case "png": return "image/png";
            case "jpg": case "jpeg": return "image/jpeg";
            case "gif": return "image/gif";
            case "svg": return "image/svg+xml";
            case "ico": return "image/x-icon";
            case "ogg": case "oga": return "audio/ogg";
            case "m4a": case "mp4": return ext.equals("mp4") ? "video/mp4" : "audio/mp4";
            case "mp3": return "audio/mpeg";
            case "wav": return "audio/wav";
            case "webm": return "video/webm";
            case "ttf": return "font/ttf";
            case "otf": return "font/otf";
            case "woff": return "font/woff";
            case "woff2": return "font/woff2";
            case "txt": return "text/plain";
            case "xml": return "text/xml";
            case "wasm": return "application/wasm";
            default: return "application/octet-stream";
        }
    }

    private static WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<>(), new java.io.ByteArrayInputStream(new byte[0]));
    }

    private static String headerIgnoreCase(Map<String, String> headers, String name) {
        if (headers == null) return null;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) return e.getValue();
        }
        return null;
    }

    private final Map<String, File> pathCache = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Windows/NW.js is case-insensitive, Android is not: fonts/gamefont.css asks for "SIMKAI.ttf" while the file is
     * "SIMKAI.TTF". Resolve each path segment case-insensitively when the exact name does not exist.
     */
    private File resolveFile(File base, String relPath) {
        File exact = new File(base, relPath);
        if (exact.isFile()) return exact;
        File cached = pathCache.get(relPath);
        if (cached != null && cached.isFile()) return cached;
        String[] parts = relPath.split("/");
        File cur = base;
        for (String part : parts) {
            if (part.isEmpty()) continue;
            File next = new File(cur, part);
            if (!next.exists()) {
                File[] kids = cur.listFiles();
                File match = null;
                if (kids != null) {
                    for (File k : kids) {
                        if (k.getName().equalsIgnoreCase(part)) { match = k; break; }
                    }
                }
                if (match == null) return null;
                next = match;
            }
            cur = next;
        }
        if (!cur.isFile()) return null;
        pathCache.put(relPath, cur);
        return cur;
    }

    private WebResourceResponse serve(Uri url, Map<String, String> requestHeaders) {
        try {
            if (url == null || !GAME_HOST.equals(url.getHost())) return notFound();
            String path = url.getPath();
            if (path == null || path.isEmpty() || path.equals("/")) path = "/index.html";
            if (path.startsWith("/")) path = path.substring(1);
            File base = gameDir.getCanonicalFile();
            File f = resolveFile(base, path);
            if (f == null) {
                Log.w(TAG, "404 " + path);
                return notFound();
            }
            f = f.getCanonicalFile();
            if (!f.getPath().startsWith(base.getPath() + File.separator) || !f.isFile()) {
                Log.w(TAG, "404 " + path);
                return notFound();
            }
            String mime = mimeOf(f.getName());
            long length = f.length();
            Map<String, String> resp = new HashMap<>();
            resp.put("Access-Control-Allow-Origin", "*");
            resp.put("Accept-Ranges", "bytes");

            String range = headerIgnoreCase(requestHeaders, "Range");
            if (range != null && range.startsWith("bytes=") && range.contains("-")) {
                String spec = range.substring(6).trim();
                int dash = spec.indexOf('-');
                long start;
                long end;
                try {
                    String a = spec.substring(0, dash).trim();
                    String b = spec.substring(dash + 1).trim();
                    if (a.isEmpty()) {
                        long suffix = Long.parseLong(b);
                        start = Math.max(0, length - suffix);
                        end = length - 1;
                    } else {
                        start = Long.parseLong(a);
                        end = b.isEmpty() ? length - 1 : Math.min(length - 1, Long.parseLong(b));
                    }
                } catch (NumberFormatException ex) {
                    start = 0;
                    end = length - 1;
                }
                if (start < 0) start = 0;
                if (end >= length) end = length - 1;
                if (start > end || length == 0) {
                    resp.put("Content-Range", "bytes */" + length);
                    return new WebResourceResponse(mime, isTextMime(mime) ? "utf-8" : null, 416, "Range Not Satisfiable", resp,
                        new java.io.ByteArrayInputStream(new byte[0]));
                }
                long count = end - start + 1;
                FileInputStream fis = new FileInputStream(f);
                long skipped = 0;
                while (skipped < start) {
                    long sk = fis.skip(start - skipped);
                    if (sk <= 0) break;
                    skipped += sk;
                }
                resp.put("Content-Range", "bytes " + start + "-" + end + "/" + length);
                resp.put("Content-Length", String.valueOf(count));
                return new WebResourceResponse(mime, isTextMime(mime) ? "utf-8" : null, 206, "Partial Content", resp, new LimitedInputStream(fis, count));
            }

            resp.put("Content-Length", String.valueOf(length));
            return new WebResourceResponse(mime, isTextMime(mime) ? "utf-8" : null, 200, "OK", resp, new FileInputStream(f));
        } catch (FileNotFoundException e) {
            return notFound();
        } catch (Exception e) {
            Log.e(TAG, "serve error " + url, e);
            return notFound();
        }
    }

    private static final class LimitedInputStream extends FilterInputStream {
        private long remaining;

        LimitedInputStream(InputStream in, long limit) {
            super(in);
            remaining = limit;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) return -1;
            int c = super.read();
            if (c >= 0) remaining--;
            return c;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) return -1;
            int n = super.read(b, off, (int) Math.min(len, remaining));
            if (n > 0) remaining -= n;
            return n;
        }
    }

    // ------------------------------------------------------------------ overlay controls

    private int getKeyCode(String slot) {
        for (int i = 0; i < SLOTS.length; i++) {
            if (SLOTS[i].equals(slot)) return prefs.getInt("key_" + slot, SLOT_DEFAULTS[i]);
        }
        return -1;
    }

    private static String labelOfCode(int code) {
        for (int i = 0; i < KEY_CODES.length; i++) if (KEY_CODES[i] == code) return KEY_LABELS[i];
        return String.valueOf(code);
    }

    private void sendKey(final String slot, final boolean down) {
        int code = getKeyCode(slot);
        if (code < 0) return;
        WebView w = webView;
        if (w != null) {
            w.evaluateJavascript("window.__mvKey && window.__mvKey('" + (down ? "keydown" : "keyup") + "'," + code + ");", null);
        }
    }

    private void buildOverlay() {
        overlay = new FrameLayout(this);
        overlay.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;

        // Left: D-pad (arrows by default)
        int padSize = dp(56);
        int cx = dp(104);
        int cy = h - dp(140);
        int off = dp(58);
        addKeyButton("▲", "up", padSize, cx, cy - off);
        addKeyButton("▼", "down", padSize, cx, cy + off);
        addKeyButton("◀", "left", padSize, cx - off, cy);
        addKeyButton("▶", "right", padSize, cx + off, cy);

        // Right: ABXY diamond (Switch positions: X top, Y left, A right, B bottom)
        int abSize = dp(60);
        int cx2 = w - dp(150);
        int cy2 = h - dp(152);
        int off2 = dp(58);
        addKeyButton("X", "X", abSize, cx2, cy2 - off2);
        addKeyButton("Y", "Y", abSize, cx2 - off2, cy2);
        addKeyButton("A", "A", abSize, cx2 + off2, cy2);
        addKeyButton("B", "B", abSize, cx2, cy2 + off2);

        // Center-top: Start / Option
        int stSize = dp(46);
        addKeyButton("Start", "Start", stSize, w / 2 - dp(84), dp(48));
        addKeyButton("Option", "Option", stSize, w / 2 + dp(84), dp(48));

        // Top-left floating system buttons: menu / key-mapping panel
        addSystemButton("☰", 36, 34, 46, v -> showMenuDialog());
        addSystemButton("键", 88, 34, 46, v -> openMappingPanel());
    }

    private void addKeyButton(String label, final String slot, int sizePx, int centerX, int centerY) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, "Start".equals(label) || "Option".equals(label) ? 12 : 15);
        b.setGravity(Gravity.CENTER);
        b.setBackground(circleBackground());
        b.setAlpha(0.72f);
        b.setClickable(true);
        final long[] downAt = {0};
        final Runnable[] pendingUp = {null};
        b.setOnTouchListener((view, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (pendingUp[0] != null) {
                        view.removeCallbacks(pendingUp[0]);
                        pendingUp[0] = null;
                    }
                    view.setAlpha(1.0f);
                    downAt[0] = android.os.SystemClock.uptimeMillis();
                    sendKey(slot, true);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    view.setAlpha(0.72f);
                    // RPG Maker polls input once per frame (~16 ms): a very fast tap could press+release inside one
                    // frame and be missed, so every tap is held for at least 80 ms before keyup is sent.
                    final int minHold = 80;
                    long held = android.os.SystemClock.uptimeMillis() - downAt[0];
                    if (held >= minHold) {
                        sendKey(slot, false);
                    } else {
                        final Runnable up = () -> {
                            pendingUp[0] = null;
                            sendKey(slot, false);
                        };
                        pendingUp[0] = up;
                        view.postDelayed(up, minHold - held);
                    }
                    return true;
                }
                default:
                    return true;
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(sizePx, sizePx);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.leftMargin = centerX - sizePx / 2;
        lp.topMargin = centerY - sizePx / 2;
        overlay.addView(b, lp);
    }

    private void addSystemButton(String label, int centerXDp, int centerYDp, int sizeDp, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = circleBackground();
        b.setBackground(bg);
        b.setAlpha(0.66f);
        b.setClickable(true);
        b.setOnClickListener(l);
        int sizePx = dp(sizeDp);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(sizePx, sizePx);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.leftMargin = dp(centerXDp) - sizePx / 2;
        lp.topMargin = dp(centerYDp) - sizePx / 2;
        overlay.addView(b, lp);
    }

    private GradientDrawable circleBackground() {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x55000000);
        bg.setStroke(Math.max(2, dp(1.5f)), 0xCCFFFFFF);
        return bg;
    }

    // ------------------------------------------------------------------ panels

    private void showMenuDialog() {
        final String[] items = {"继续游戏", "按键映射", "退出游戏"};
        new AlertDialog.Builder(this)
            .setTitle(getString(R.string.app_name))
            .setItems(items, (d, which) -> {
                if (which == 1) openMappingPanel();
                else if (which == 2) finish();
            })
            .show();
    }

    private void showExitDialog() {
        new AlertDialog.Builder(this)
            .setTitle("退出游戏？")
            .setMessage("进度会自动保存在游戏内存档里。")
            .setPositiveButton("退出", (d, w) -> finish())
            .setNegativeButton("继续游戏", null)
            .show();
    }

    private void openMappingPanel() {
        if (mappingOpen) return;
        mappingOpen = true;
        if (webView != null) {
            webView.onPause();
            webView.pauseTimers();
        }
        mappingPanel = buildMappingPanel();
        root.addView(mappingPanel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rebuildMappingList();
    }

    private void closeMappingPanel() {
        if (!mappingOpen) return;
        if (mappingPanel != null) {
            root.removeView(mappingPanel);
            mappingPanel = null;
        }
        mappingOpen = false;
        if (webView != null) {
            webView.resumeTimers();
            webView.onResume();
        }
    }

    private View buildMappingPanel() {
        int pad = dp(20);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(0xFF1B1E21);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        screen.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(pad, pad, pad, pad);
        scroll.addView(inner, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        inner.addView(makeText(getString(R.string.app_name) + " · 按键映射", 24, 0xFFFFFFFF));
        TextView hint = makeText(
            "手指点击屏幕空白处 = 游戏内鼠标点击（点哪走哪 / 点选菜单 / 点击对话）。\n" +
            "悬浮按键：左侧方向键默认 ↑↓←→ 可用；右侧 ABXY、中间 Start/Option 默认未绑定。\n" +
            "点每一行的「改键」选择该按钮要发送给游戏的键盘按键（Enter=确认、Esc=取消/菜单、Shift=按住加速、PageUp/PageDown 等）。\n" +
            "改动会立即保存并生效；点「完成」返回游戏（打开本页时游戏会自动暂停）。",
            14, 0xFFB0BEC5);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(6);
        hintLp.bottomMargin = dp(12);
        inner.addView(hint, hintLp);

        mappingList = new LinearLayout(this);
        mappingList.setOrientation(LinearLayout.VERTICAL);
        inner.addView(mappingList);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setBackgroundColor(0xFF1B1E21);
        footer.setPadding(pad, dp(6), pad, dp(10));

        Button reset = makeButton("恢复默认");
        reset.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle("恢复默认")
            .setMessage("方向键恢复为 ↑↓←→，ABXY、Start、Option 恢复为未绑定。确定吗？")
            .setPositiveButton("恢复", (d, w) -> {
                SharedPreferences.Editor ed = prefs.edit();
                for (int i = 0; i < SLOTS.length; i++) ed.putInt("key_" + SLOTS[i], SLOT_DEFAULTS[i]);
                ed.apply();
                rebuildMappingList();
                Toast.makeText(this, "已恢复默认", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("取消", null)
            .show());
        footer.addView(reset, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button done = makeButton("完成");
        done.setOnClickListener(v -> closeMappingPanel());
        footer.addView(done, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        screen.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return screen;
    }

    private void rebuildMappingList() {
        if (mappingList == null) return;
        mappingList.removeAllViews();
        for (int i = 0; i < SLOTS.length; i++) {
            final String slot = SLOTS[i];
            int code = getKeyCode(slot);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));

            TextView name = makeText(SLOT_LABELS[i], 17, 0xFFFFFFFF);
            name.setSingleLine(true);
            row.addView(name, new LinearLayout.LayoutParams(dp(130), ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView val = makeText(code < 0 ? "未设置" : labelOfCode(code), 15, code < 0 ? 0xFF78909C : 0xFF80CBC4);
            val.setSingleLine(true);
            row.addView(val, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button edit = makeButton("改键");
            edit.setOnClickListener(v -> showKeyPicker(slot, SLOT_LABELS[indexOfSlot(slot)]));
            row.addView(edit, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            mappingList.addView(row);

            View line = new View(this);
            line.setBackgroundColor(0xFF2B3036);
            mappingList.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        }
    }

    private static int indexOfSlot(String slot) {
        for (int i = 0; i < SLOTS.length; i++) if (SLOTS[i].equals(slot)) return i;
        return 0;
    }

    private void showKeyPicker(final String slot, final String slotLabel) {
        new AlertDialog.Builder(this)
            .setTitle("为「" + slotLabel + "」选择按键")
            .setItems(KEY_LABELS, (d, which) -> {
                prefs.edit().putInt("key_" + slot, KEY_CODES[which]).apply();
                rebuildMappingList();
                Toast.makeText(this, slotLabel + " → " + KEY_LABELS[which], Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onBackPressed() {
        if (mappingOpen) {
            closeMappingPanel();
        } else {
            showExitDialog();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null && !mappingOpen) webView.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null && !mappingOpen) webView.onResume();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (overlay != null) {
            root.removeView(overlay);
            buildOverlay();
            root.addView(overlay);
            if (mappingPanel != null) {
                root.removeView(mappingPanel);
                root.addView(mappingPanel);
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            root.removeView(webView);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
