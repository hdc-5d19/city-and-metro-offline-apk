package com.community.citymetro;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.graphics.Typeface;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.pm.PackageManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.Manifest;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebChromeClient.FileChooserParams;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;

/**
 * 城市与地铁 v3.2 —— 第三方离线 Android 外壳（非官方）。
 *
 * 设计：
 *  - assets/web 保存原样游戏文件，由仅监听 127.0.0.1 的 AssetServer 提供；
 *  - 端口首次随机选择并写入 SharedPreferences，此后固定不变，保证 IndexedDB / localStorage
 *    的 origin 稳定（否则重启后旧存档会“消失”）；
 *  - 页面只访问本机地址，WebView 对外部 http(s) 子资源一律拦截，外链交给系统浏览器；
 *  - 注入 shell.js：拦截 blob 下载并 POST 到本机 /__save 写入“下载”目录；拦 target=_blank；
 *    把游戏页面里的“退出”接到原生 finish；主题变化同步状态栏/导航栏；返回键先关游戏内层；
 *  - 文件导入使用系统文档选择器；长按、Web Audio、Worker 都保持正常。
 */
public class MainActivity extends Activity {

    private static final String TAG = "CityMetro";
    private static final String PREFS = "city_metro_offline";
    private static final String KEY_PORT = "port";
    private static final String KEY_DARK = "dark_theme";
    private static final String KEY_NOTICE = "offline_notice_shown";
    private static final String KEY_STORAGE_ASKED = "storage_asked";

    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_STORAGE = 1002;

    private WebView web;
    private View loadingView;
    private AssetServer server;
    private SharedPreferences prefs;
    private String token;
    private String shellSource;
    private String baseUrl;
    private volatile int port = -1;
    private boolean darkTheme = false;
    private boolean destroyed = false;

    private ValueCallback<Uri[]> fileChooserCallback;
    private AlertDialog portDialog;
    private AlertDialog errorDialog;
    private AlertDialog noticeDialog;
    private boolean errorDialogShowing = false;
    private boolean noticeScheduled = false;
    private long lastExitBackAt = 0L;

    private final AssetServer.SaveHandler saveHandler = new AssetServer.SaveHandler() {
        @Override
        public String save(String fileName, String mimeType, File body, long length) throws Exception {
            return saveDownload(fileName, mimeType, body);
        }
    };

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        token = randomToken();

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        darkTheme = prefs.getBoolean(KEY_DARK, false);
        applySystemBars(darkTheme);

        buildWebView();
        startServerAndLoad();
        requestLegacyStorageOnce();
    }

    /** Android 9 及以下最多询问一次存储权限；拒绝也不影响导出（会落到应用专属目录）。 */
    private void requestLegacyStorageOnce() {
        if (Build.VERSION.SDK_INT > 28) return;
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return;
        if (prefs.getBoolean(KEY_STORAGE_ASKED, false)) return;
        prefs.edit().putBoolean(KEY_STORAGE_ASKED, true).apply();
        try {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
        } catch (Exception e) {
            Log.w(TAG, "storage permission request failed", e);
        }
    }

    // ---------------------------------------------------------------------------------------
    // WebView
    // ---------------------------------------------------------------------------------------

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void buildWebView() {
        web = new WebView(this);
        web.setBackgroundColor(getColor(darkTheme ? R.color.bg_dark : R.color.bg_light));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        s.setDefaultTextEncodingName("utf-8");
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        // 注意：不要禁用 WebView 的长按/长按菜单（setLongClickable(false) 等）——
        // 游戏建站、绘线需要长按拖动，长按还会被游戏的指针事件自行处理。
        web.addJavascriptInterface(new NativeBridge(), "CityMetroNative");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleNavigation(request == null ? null : request.getUrl());
            }

            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleNavigation(url == null ? null : Uri.parse(url));
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return null;
                Uri u = request.getUrl();
                String scheme = u.getScheme();
                if (scheme == null) return null;
                scheme = scheme.toLowerCase(Locale.US);
                if ("http".equals(scheme) || "https".equals(scheme)) {
                    if (isLocal(u)) return null;
                    // 离线版不加载任何外部脚本、图片或接口；外链由系统浏览器打开。
                    byte[] body = "Blocked by offline shell".getBytes(StandardCharsets.UTF_8);
                    return new WebResourceResponse("text/plain", "utf-8", 403, "Forbidden",
                            Collections.singletonMap("Cache-Control", "no-store"),
                            new ByteArrayInputStream(body));
                }
                return null;
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (isLocalUrl(url)) showLoading();
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                if (isLocalUrl(url)) {
                    // 只注入脚本，不在这里收起加载页：旧 WebView 上脚本还在跑时页面可能先
                    // “可见”但内容为空；等 onPageFinished 再收起，启动页才真正盖住加载过程。
                    injectShell();
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (isLocalUrl(url)) {
                    hideLoading();
                    injectShell();
                    maybeScheduleFirstRunNotice();
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    showLoadError(error == null ? "未知错误" : String.valueOf(error.getDescription()));
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                if (request != null && request.isForMainFrame() && errorResponse != null) {
                    showLoadError("HTTP " + errorResponse.getStatusCode());
                }
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback,
                                             FileChooserParams fileChooserParams) {
                if (fileChooserCallback != null) {
                    fileChooserCallback.onReceiveValue(null);
                    fileChooserCallback = null;
                }
                fileChooserCallback = filePathCallback;
                boolean multiple = fileChooserParams != null
                        && fileChooserParams.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;

                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if (multiple) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                } catch (Exception e) {
                    Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                    fallback.addCategory(Intent.CATEGORY_OPENABLE);
                    fallback.setType("*/*");
                    fallback.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    if (multiple) fallback.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    try {
                        startActivityForResult(fallback, REQ_FILE_CHOOSER);
                    } catch (Exception e2) {
                        fileChooserCallback = null;
                        if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                        toastUi("没有找到可用的文件选择器");
                    }
                }
                return true;
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                if (consoleMessage != null
                        && consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    Log.e(TAG, "console: " + consoleMessage.message()
                            + " @" + consoleMessage.sourceId() + ":" + consoleMessage.lineNumber());
                }
                return true;
            }
        });

        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimetype, long contentLength) {
                if (url == null) return;
                if (url.startsWith("blob:")) {
                    // 正常情况下 shell.js 在 click 捕获阶段已经接住下载；这里是兜底。
                    String fileName = fileNameFromDisposition(contentDisposition);
                    String js = "(function(){try{if(window.__cmSaveBlob)window.__cmSaveBlob("
                            + JSONObject.quote(url) + ","
                            + JSONObject.quote(fileName) + ","
                            + JSONObject.quote(mimetype == null ? "" : mimetype)
                            + ");}catch(e){}})()";
                    evaluateJs(js);
                } else if (url.startsWith("http://") || url.startsWith("https://")) {
                    openExternal(Uri.parse(url));
                }
            }
        });

        // 原生加载页：旧手机 WebView 加载 60 MB 资源需要几秒，先给出明确反馈，
        // 避免看起来像“白屏打不开”。页面可见/加载完成后立即隐藏，露出游戏自己的启动画面。
        int bg = getColor(darkTheme ? R.color.bg_dark : R.color.bg_light);
        int titleColor = Color.parseColor(darkTheme ? "#e5ecf6" : "#1b365c");
        int hintColor = Color.parseColor(darkTheme ? "#9aa9be" : "#5d6c82");
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(bg);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout loading = new LinearLayout(this);
        loading.setOrientation(LinearLayout.VERTICAL);
        loading.setGravity(Gravity.CENTER);
        loading.setBackgroundColor(bg);
        loading.setClickable(true);
        loading.setFocusable(true);
        TextView loadingTitle = new TextView(this);
        loadingTitle.setText("城市与地铁");
        loadingTitle.setTextSize(26f);
        loadingTitle.setTypeface(null, Typeface.BOLD);
        loadingTitle.setLetterSpacing(0.08f);
        loadingTitle.setTextColor(titleColor);
        loadingTitle.setGravity(Gravity.CENTER);
        loading.addView(loadingTitle);
        TextView loadingHint = new TextView(this);
        loadingHint.setText("正在启动离线版…");
        loadingHint.setTextSize(14f);
        loadingHint.setTextColor(hintColor);
        loadingHint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(10);
        loading.addView(loadingHint, hintLp);
        ProgressBar loadingBar = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(18);
        loading.addView(loadingBar, barLp);
        root.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        loadingView = loading;

        setContentView(root);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void showLoading() {
        if (loadingView != null) loadingView.setVisibility(View.VISIBLE);
    }

    private void hideLoading() {
        if (loadingView != null) loadingView.setVisibility(View.GONE);
    }

    // ---------------------------------------------------------------------------------------
    // 本地服务与端口
    // ---------------------------------------------------------------------------------------

    private void startServerAndLoad() {
        if (destroyed) return;
        int savedPort = prefs.getInt(KEY_PORT, 0);
        if (savedPort > 0) {
            int actual = -1;
            for (int attempt = 0; attempt < 3; attempt++) {
                actual = tryStartServer(savedPort);
                if (actual > 0) break;
                if (attempt < 2) SystemClock.sleep(150);
            }
            if (actual > 0) {
                loadGame(actual);
                return;
            }
            showPortBusyDialog(savedPort);
            return;
        }

        int chosen = pickRandomPort();
        if (chosen > 0) {
            prefs.edit().putInt(KEY_PORT, chosen).commit();
            loadGame(chosen);
            return;
        }
        showStartFailureDialog();
    }

    /**
     * 首次启动时在 20000–29999 选一个空闲端口并持久化；之后永远使用同一个端口。
     * 这个区间避开了 Linux/Android 的临时端口段（通常 32768–60999），减少日后被占用。
     */
    private int pickRandomPort() {
        SecureRandom rnd = new SecureRandom();
        for (int i = 0; i < 48; i++) {
            int candidate = 20000 + rnd.nextInt(10000);
            int actual = tryStartServer(candidate);
            if (actual > 0) return actual;
        }
        // 极少数情况下 20000–29999 全部不可用，交给系统选一个。
        return tryStartServer(0);
    }

    private int tryStartServer(int requestedPort) {
        stopServer();
        AssetServer s = new AssetServer(getAssets(), token, saveHandler, getCacheDir());
        try {
            int actual = s.start(requestedPort);
            server = s;
            port = actual;
            return actual;
        } catch (IOException e) {
            Log.w(TAG, "cannot bind port " + requestedPort, e);
            s.stop();
            return -1;
        }
    }

    private void stopServer() {
        AssetServer s = server;
        server = null;
        if (s != null) {
            try { s.stop(); } catch (Exception ignored) { }
        }
        port = -1;
    }

    private void loadGame(int p) {
        if (destroyed) return;
        baseUrl = "http://127.0.0.1:" + p + "/index.html";
        errorDialogShowing = false;
        showLoading();
        if (web != null) web.loadUrl(baseUrl);
    }

    private void showPortBusyDialog(final int busyPort) {
        if (destroyed || isFinishing()) return;
        dismissPortDialog();
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("本地服务端口被占用");
        b.setMessage("游戏使用的本机端口 " + busyPort + " 暂时被占用，无法启动。\n\n"
                + "• 重试：再试一次，不会改动存档（如果只是被其他应用临时占用，通常很快恢复）。\n"
                + "• 换用新端口：本版本不会删除旧存档，但切换后不会自动显示旧端口下的进度，"
                + "且没有应用内切回入口；只有确认不再需要旧端口视野时再选。\n\n"
                + "为什么要用端口：游戏把进度保存在 IndexedDB 中，需要一个固定的本机地址；"
                + "端口改变就等于换了存档位置。");
        b.setCancelable(false);
        b.setPositiveButton("重试", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                portDialog = null;
                startServerAndLoad();
            }
        });
        b.setNeutralButton("换用新端口", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                portDialog = null;
                switchToNewPort();
            }
        });
        b.setNegativeButton("退出", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                portDialog = null;
                finish();
            }
        });
        portDialog = b.show();
    }

    private void switchToNewPort() {
        if (destroyed) return;
        int chosen = pickRandomPort();
        if (chosen > 0) {
            prefs.edit().putInt(KEY_PORT, chosen).commit();
            loadGame(chosen);
        } else {
            showStartFailureDialog();
        }
    }

    private void showStartFailureDialog() {
        if (destroyed || isFinishing()) return;
        dismissPortDialog();
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("无法启动本地服务");
        b.setMessage("这台设备上暂时没有可用的本机端口，游戏无法加载。\n\n请重试，或退出后重新打开应用；如果问题持续，请重启手机后再试。");
        b.setCancelable(false);
        b.setPositiveButton("重试", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                portDialog = null;
                startServerAndLoad();
            }
        });
        b.setNegativeButton("退出", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                portDialog = null;
                finish();
            }
        });
        portDialog = b.show();
    }

    private void dismissPortDialog() {
        if (portDialog != null) {
            try { portDialog.dismiss(); } catch (Exception ignored) { }
            portDialog = null;
        }
    }

    private void showLoadError(String detail) {
        if (destroyed || isFinishing() || errorDialogShowing) return;
        hideLoading();
        errorDialogShowing = true;
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("页面加载失败");
        b.setMessage("无法加载本地游戏页面：" + detail + "\n\n可以重试；若问题持续，请退出后重新打开应用。");
        b.setCancelable(false);
        b.setPositiveButton("重试", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                errorDialog = null;
                errorDialogShowing = false;
                if (baseUrl != null && web != null) web.loadUrl(baseUrl);
            }
        });
        b.setNegativeButton("退出", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                errorDialog = null;
                finish();
            }
        });
        errorDialog = b.show();
    }

    // ---------------------------------------------------------------------------------------
    // shell 注入与主题
    // ---------------------------------------------------------------------------------------

    private void injectShell() {
        if (destroyed || web == null) return;
        if (shellSource == null) {
            shellSource = readShell();
        }
        if (shellSource.isEmpty()) {
            Log.e(TAG, "shell.js is empty or missing");
            return;
        }
        evaluateJs(shellSource);
    }

    private String readShell() {
        try (InputStream in = getAssets().open("shell.js")) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            String text = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            return text.replace("__CM_TOKEN__", token);
        } catch (IOException e) {
            Log.e(TAG, "cannot read shell.js", e);
            return "";
        }
    }

    private void evaluateJs(String js) {
        if (web == null) return;
        try {
            web.evaluateJavascript(js, null);
        } catch (Exception e) {
            Log.w(TAG, "evaluateJavascript failed", e);
        }
    }

    private void applySystemBars(boolean dark) {
        darkTheme = dark;
        int bg = getColor(dark ? R.color.bg_dark : R.color.bg_light);
        Window w = getWindow();
        if (w == null) return;
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(Build.VERSION.SDK_INT >= 26 ? bg : getColor(R.color.bg_dark));
        View decor = w.getDecorView();
        int flags = decor.getSystemUiVisibility();
        if (!dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) {
            if (!dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        decor.setSystemUiVisibility(flags);
    }

    private void maybeScheduleFirstRunNotice() {
        if (destroyed || noticeScheduled) return;
        if (prefs.getBoolean(KEY_NOTICE, false)) return;
        if (errorDialogShowing) return;
        noticeScheduled = true;
        if (web == null) return;
        web.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isFinishing() || errorDialogShowing) return;
                if (prefs.getBoolean(KEY_NOTICE, false)) return;
                showFirstRunNotice();
            }
        }, 450L);
    }

    private void showFirstRunNotice() {
        if (destroyed || isFinishing()) return;
        if (noticeDialog != null && noticeDialog.isShowing()) return;
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("非官方离线版说明");
        b.setMessage("这是《城市与地铁》v3.8.0 的个人离线打包版，非官方，仅供个人非商业使用。\n\n"
                + "原作者：VinsonFung\n"
                + "在线版：city-and-metro.pages.dev\n"
                + "源码：github.com/VinsonFung/city-and-metro\n\n"
                + "本版强制横屏，为旧版系统 WebView 做了兼容补丁并加入低内存设备性能优化；不改变玩法、地图数据与存档格式。"
                + "完整说明与许可在“离线版说明”和游戏内“设置 → 关于”中。");
        b.setPositiveButton("知道了", null);
        b.setNeutralButton("离线版说明", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                // 等这个对话框完全消失后再显示说明，避免连续弹窗互相顶掉。
                if (web != null) {
                    web.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!destroyed && !isFinishing()) showLocalDoc("/OFFLINE-NOTICE.txt");
                        }
                    }, 260L);
                }
            }
        });
        b.setNegativeButton("访问原项目", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                openExternal(Uri.parse("https://github.com/VinsonFung/city-and-metro"));
            }
        });
        b.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                noticeDialog = null;
                if (prefs != null) prefs.edit().putBoolean(KEY_NOTICE, true).apply();
            }
        });
        noticeDialog = b.show();
    }

    // ---------------------------------------------------------------------------------------
    // 链接与本地文档
    // ---------------------------------------------------------------------------------------

    private boolean handleNavigation(Uri uri) {
        if (uri == null) return true;
        if (isLocal(uri)) {
            String path = uri.getPath();
            if (path == null || "/".equals(path) || "/index.html".equals(path)) return false;
            if (isLocalText(path)) {
                showLocalDoc(path);
                return true;
            }
            return true;
        }
        if ("blob".equalsIgnoreCase(String.valueOf(uri.getScheme()))) return true;
        openExternal(uri);
        return true;
    }

    private boolean isLocal(Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme();
        if (scheme == null || !"http".equalsIgnoreCase(scheme)) return false;
        String host = uri.getHost();
        if (host == null) return false;
        if (!("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host))) return false;
        int p = port;
        return p > 0 && uri.getPort() == p;
    }

    private boolean isLocalUrl(String url) {
        if (url == null) return false;
        try {
            return isLocal(Uri.parse(url));
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isLocalText(String path) {
        if (path == null) return false;
        String lower = path.toLowerCase(Locale.US);
        return lower.endsWith(".txt") || lower.endsWith(".md");
    }

    private static String safePath(String raw) {
        if (raw == null) return null;
        if (raw.indexOf('\0') >= 0 || raw.indexOf('\\') >= 0) return null;
        String p = raw;
        while (p.startsWith("/")) p = p.substring(1);
        if (p.isEmpty()) return null;
        for (String seg : p.split("/")) {
            if (seg.equals("..") || seg.equals(".")) return null;
        }
        return p;
    }

    private void showLocalDoc(String path) {
        final String clean = safePath(path);
        if (clean == null) return;
        String text;
        try {
            text = readAssetText("web/" + clean, 512 * 1024);
        } catch (IOException e) {
            toastUi("无法读取 " + clean);
            return;
        }
        String name = clean;
        int slash = clean.lastIndexOf('/');
        if (slash >= 0) name = clean.substring(slash + 1);
        String title = name;
        if ("LICENSE.txt".equals(name)) title = "使用许可";
        else if ("THIRD_PARTY_NOTICES.txt".equals(name)) title = "第三方声明";
        else if ("OFFLINE-NOTICE.txt".equals(name) || "离线版说明.txt".equals(name)) title = "离线版说明";
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad / 2, pad, pad / 2);
        tv.setText(text);
        tv.setTextSize(14f);
        tv.setTextIsSelectable(true);
        tv.setLineSpacing(0f, 1.15f);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    private String readAssetText(String name, int maxBytes) throws IOException {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) break;
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void handleLink(String url) {
        if (url == null || url.isEmpty()) return;
        Uri uri;
        try {
            uri = Uri.parse(url);
        } catch (Exception e) {
            return;
        }
        if (isLocal(uri)) {
            String path = uri.getPath();
            if (isLocalText(path)) {
                showLocalDoc(path);
            } else {
                toastUi("该链接属于离线资源，已由离线版接管");
            }
            return;
        }
        openExternal(uri);
    }

    private void openExternal(Uri uri) {
        if (uri == null) return;
        String scheme = uri.getScheme();
        if (scheme == null) return;
        scheme = scheme.toLowerCase(Locale.US);
        if (!"http".equals(scheme) && !"https".equals(scheme)
                && !"mailto".equals(scheme) && !"tel".equals(scheme)) {
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toastUi("没有可打开此链接的应用");
        } catch (Exception e) {
            Log.w(TAG, "open link failed", e);
            toastUi("无法打开链接");
        }
    }

    private void toastUi(final String message) {
        if (message == null) return;
        if (destroyed) return;
        try {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) { }
    }

    // ---------------------------------------------------------------------------------------
    // 下载与导入
    // ---------------------------------------------------------------------------------------

    private String saveDownload(String rawName, String rawMime, File body) throws Exception {
        String name = sanitizeFileName(rawName);
        String mime = sanitizeMime(rawMime);
        String displayPath;
        if (Build.VERSION.SDK_INT >= 29) {
            displayPath = Downloads29.save(this, name, mime, body);
        } else {
            displayPath = DownloadsLegacy.save(this, name, mime, body);
        }
        final String msg = "已保存到 " + displayPath;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                toastUi(msg);
            }
        });
        return displayPath;
    }

    private static String sanitizeFileName(String raw) {
        String s = raw == null ? "" : raw;
        s = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (s.isEmpty() || ".".equals(s) || "..".equals(s)) s = "下载文件";
        if (s.length() > 160) {
            String ext = "";
            int dot = s.lastIndexOf('.');
            if (dot > 0 && s.length() - dot <= 16) ext = s.substring(dot);
            s = s.substring(0, Math.max(1, 160 - ext.length())) + ext;
        }
        return s;
    }

    private static String sanitizeMime(String raw) {
        if (raw == null) return "application/octet-stream";
        String s = raw.trim();
        int semi = s.indexOf(';');
        if (semi >= 0) s = s.substring(0, semi).trim();
        if (!s.matches("[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+")) return "application/octet-stream";
        return s;
    }

    private static String fileNameFromDisposition(String cd) {
        if (cd == null) return "下载文件";
        try {
            int i = cd.indexOf("filename*=");
            if (i >= 0) {
                String rest = cd.substring(i + 10);
                int semi = rest.indexOf(';');
                if (semi >= 0) rest = rest.substring(0, semi);
                rest = rest.trim();
                int q = rest.indexOf("''");
                if (q >= 0) rest = rest.substring(q + 2);
                return URLDecoder.decode(rest, "UTF-8");
            }
            int j = cd.indexOf("filename=");
            if (j >= 0) {
                String rest = cd.substring(j + 9);
                int semi = rest.indexOf(';');
                if (semi >= 0) rest = rest.substring(0, semi);
                rest = rest.trim();
                if (rest.length() >= 2 && rest.startsWith("\"") && rest.endsWith("\"")) {
                    rest = rest.substring(1, rest.length() - 1);
                }
                return URLDecoder.decode(rest, "UTF-8");
            }
        } catch (Exception ignored) { }
        return "下载文件";
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE_CHOOSER) {
            ValueCallback<Uri[]> callback = fileChooserCallback;
            fileChooserCallback = null;
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null) {
                ClipData clip = data.getClipData();
                if (clip != null && clip.getItemCount() > 0) {
                    ArrayList<Uri> list = new ArrayList<Uri>();
                    for (int i = 0; i < clip.getItemCount(); i++) {
                        ClipData.Item item = clip.getItemAt(i);
                        if (item != null && item.getUri() != null) list.add(item.getUri());
                    }
                    if (!list.isEmpty()) result = list.toArray(new Uri[0]);
                } else if (data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
            }
            if (callback != null) callback.onReceiveValue(result);
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    // ---------------------------------------------------------------------------------------
    // 返回键、生命周期
    // ---------------------------------------------------------------------------------------

    @Override
    public void onBackPressed() {
        if (web == null) {
            finish();
            return;
        }
        web.evaluateJavascript(
                "(function(){try{return !!(window.__cmNativeBack&&window.__cmNativeBack());}catch(e){return false;}})()",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (destroyed) return;
                        boolean handled = "true".equals(value);
                        if (handled) {
                            // 关闭弹层/工具后，之前那次“退出倒计时”应失效。
                            lastExitBackAt = 0L;
                            return;
                        }
                        // 游戏是单页应用，正常运行中不会产生浏览历史；这里不调用 goBack，
                        // 避免某些 WebView 因初始 about:blank/失败重试历史而退回空白页。
                        handleExitBack();
                    }
                });
    }

    private void handleExitBack() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastExitBackAt < 2000L) {
            lastExitBackAt = 0L;
            // 退到后台而不是立刻销毁 WebView：第一次按键时发起的 IndexedDB 自动保存和
            // onPause 的写入都还能继续，从最近任务回来也能直接继续当前页面。
            // 真正“退出”仍可用开始界面的退出按钮。
            evaluateJs("(function(){try{if(window.CM&&CM.ui&&CM.ui.doAutosave)CM.ui.doAutosave(true);}catch(e){}})()");
            if (!moveTaskToBack(true)) finish();
            return;
        }
        lastExitBackAt = now;
        toastUi("再按一次退到后台，进度会自动保存");
        evaluateJs("(function(){try{if(window.CM&&CM.ui&&CM.ui.doAutosave)CM.ui.doAutosave(true);}catch(e){}})()");
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 强制横屏后通常只有左右翻转会触发；通知 WebView 重新布局并让游戏重算尺寸。
        applySystemBars(darkTheme);
        if (web != null) {
            web.requestLayout();
            web.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!destroyed) {
                        evaluateJs("(function(){try{window.dispatchEvent(new Event('resize'));}catch(e){}})()");
                    }
                }
            }, 180L);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (web != null) {
            evaluateJs("(function(){try{if(window.CM&&CM.ui&&CM.ui.doAutosave)CM.ui.doAutosave(true);}catch(e){}})()");
            web.onPause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        lastExitBackAt = 0L;
        applySystemBars(darkTheme);
        if (web != null) web.onResume();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (fileChooserCallback != null) {
            try { fileChooserCallback.onReceiveValue(null); } catch (Exception ignored) { }
            fileChooserCallback = null;
        }
        dismissPortDialog();
        if (errorDialog != null) {
            try { errorDialog.dismiss(); } catch (Exception ignored) { }
            errorDialog = null;
        }
        if (noticeDialog != null) {
            try { noticeDialog.dismiss(); } catch (Exception ignored) { }
            noticeDialog = null;
        }
        stopServer();
        if (web != null) {
            try {
                web.stopLoading();
                web.removeJavascriptInterface("CityMetroNative");
                web.destroy();
            } catch (Exception ignored) { }
            web = null;
        }
        super.onDestroy();
    }

    // ---------------------------------------------------------------------------------------
    // JS 桥
    // ---------------------------------------------------------------------------------------

    private final class NativeBridge {
        @JavascriptInterface
        public void openLink(final String url) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (!destroyed) handleLink(url);
                }
            });
        }

        @JavascriptInterface
        public void toast(final String message) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (!destroyed) {
                        try {
                            Toast.makeText(MainActivity.this, String.valueOf(message), Toast.LENGTH_SHORT).show();
                        } catch (Exception ignored) { }
                    }
                }
            });
        }

        @JavascriptInterface
        public void setTheme(final String name) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (destroyed) return;
                    boolean dark = "dark".equals(name);
                    prefs.edit().putBoolean(KEY_DARK, dark).apply();
                    applySystemBars(dark);
                }
            });
        }

        @JavascriptInterface
        public void finishApp() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    finish();
                }
            });
        }


    }

    private String randomToken() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : bytes) sb.append(String.format(Locale.US, "%02x", b & 0xff));
        return sb.toString();
    }
}
