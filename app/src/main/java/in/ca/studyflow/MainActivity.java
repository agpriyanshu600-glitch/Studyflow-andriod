package in.ca.studyflow;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity {

    private WebView webView;
    private String appUrl;
    private String appHost;
    private long lastBackPressMs = 0L;

    private static final Set<String> EXTRA_ALLOWED_HOSTS = new HashSet<>(Arrays.asList(
            "script.google.com",
            "script.googleusercontent.com",
            "cdn.jsdelivr.net"
    ));

    private static final String BLOB_DOWNLOAD_HOOK_JS =
            "(function(){" +
            "if(window.__sfDownloadHooked)return;window.__sfDownloadHooked=true;" +
            "const origClick=HTMLAnchorElement.prototype.click;" +
            "HTMLAnchorElement.prototype.click=function(){" +
            "  try{" +
            "    if(this.href && this.href.startsWith('blob:') && window.StudyFlowNative){" +
            "      const fname=this.download||('StudyFlow_Backup.xlsx');" +
            "      fetch(this.href).then(r=>r.blob()).then(b=>{" +
            "        const rd=new FileReader();" +
            "        rd.onloadend=function(){" +
            "          const res=String(rd.result||'');" +
            "          const idx=res.indexOf(',');" +
            "          const b64=idx>=0?res.slice(idx+1):res;" +
            "          window.StudyFlowNative.saveBase64File(fname,b.type||'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',b64);" +
            "        };" +
            "        rd.readAsDataURL(b);" +
            "      });" +
            "      return;" +
            "    }" +
            "  }catch(e){}" +
            "  return origClick.apply(this,arguments);" +
            "};" +
            "})();";

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        appUrl = getString(R.string.app_url).trim();
        Uri parsed = Uri.parse(appUrl);
        appHost = (parsed.getHost() != null) ? parsed.getHost().toLowerCase(Locale.US) : "";

        // Parent container holds the safe-area boundary because WebView ignores setPadding() on itself
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#0B1120"));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#080D1A"));
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        setContentView(root);

        // Configure dark status/nav bars AFTER setContentView
        configureSystemBars();

        // Keep WebView strictly inside system bar, notch/cutout, and keyboard boundaries (Android 11-15+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets safe = insets.getInsets(
                        WindowInsets.Type.systemBars()
                                | WindowInsets.Type.displayCutout()
                                | WindowInsets.Type.ime()
                );
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return WindowInsets.CONSUMED;
            });
            root.requestApplyInsets();
        }

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setCacheMode(isNetworkAvailable()
                ? WebSettings.LOAD_DEFAULT
                : WebSettings.LOAD_CACHE_ELSE_NETWORK);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new DownloadBridge(), "StudyFlowNative");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null) return true;
                String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.US) : "";
                if ("blob".equals(scheme) || "data".equals(scheme) || "about".equals(scheme)) {
                    return false;
                }
                String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.US) : "";
                if (isHostAllowed(host)) {
                    return false;
                }
                Toast.makeText(MainActivity.this,
                        "Blocked — StudyFlow stays locked to your study plan",
                        Toast.LENGTH_SHORT).show();
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                view.evaluateJavascript(BLOB_DOWNLOAD_HOOK_JS, null);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    loadOfflineScreen(view);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("StudyFlow")
                        .setMessage(message)
                        .setPositiveButton("OK", (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Confirm")
                        .setMessage(message)
                        .setPositiveButton("Confirm", (d, w) -> result.confirm())
                        .setNegativeButton("Cancel", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimetype, long contentLength) {
                if (url != null && url.startsWith("data:")) {
                    int idx = url.indexOf(',');
                    if (idx > 0) {
                        new DownloadBridge().saveBase64File(
                                "CA_Final_StudyFlow_Backup.xlsx",
                                mimetype != null ? mimetype : "application/octet-stream",
                                url.substring(idx + 1));
                    }
                }
            }
        });

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(appUrl);
        }
    }

    private void configureSystemBars() {
        try {
            Window window = getWindow();
            if (window == null) return;
            window.setStatusBarColor(Color.parseColor("#0B1120"));
            window.setNavigationBarColor(Color.parseColor("#0B1120"));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                View decor = window.getDecorView();
                WindowInsetsController ctrl = (decor != null) ? decor.getWindowInsetsController() : null;
                if (ctrl != null) {
                    ctrl.setSystemBarsAppearance(0,
                            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                }
            }
        } catch (Throwable ignored) {
            // Never crash on OEM-specific status bar implementations
        }
    }

    private boolean isHostAllowed(String host) {
        if (host == null || host.isEmpty()) return false;
        if (host.equals(appHost) || (!appHost.isEmpty() && host.endsWith("." + appHost))) {
            return true;
        }
        return EXTRA_ALLOWED_HOSTS.contains(host);
    }

    private boolean isNetworkAvailable() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
        } catch (Exception e) {
            return true;
        }
    }

    private void loadOfflineScreen(WebView view) {
        String html = "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>" +
                "<style>body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;" +
                "background:#080D1A;color:#F8FAFC;font-family:-apple-system,Roboto,sans-serif;padding:24px;text-align:center}" +
                ".box{background:#111827;border:1px solid rgba(148,163,184,0.2);border-radius:20px;padding:24px;max-width:340px}" +
                "h2{margin:0 0 8px;font-size:18px}p{margin:0 0 18px;font-size:13px;color:#94A3B8;line-height:1.5}" +
                "button{background:linear-gradient(135deg,#2563EB,#0D9488);color:#fff;border:none;border-radius:12px;" +
                "padding:11px 22px;font-size:13px;font-weight:700}</style></head><body><div class='box'>" +
                "<h2>Waiting for Internet</h2><p>Connect once so StudyFlow can cache your study plan on this phone.</p>" +
                "<button onclick=\"window.location.href='" + appUrl + "'\">Retry</button></div></body></html>";
        view.loadDataWithBaseURL(appUrl, html, "text/html", "UTF-8", null);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) {
            webView.saveState(outState);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript(
                    "(function(){" +
                    "const cm=document.getElementById('cal-modal');" +
                    "if(cm && !cm.classList.contains('hidden')){cm.classList.add('hidden');return 'closed';}" +
                    "const lm=document.getElementById('log-modal');" +
                    "if(lm && !lm.classList.contains('hidden')){lm.classList.add('hidden');return 'closed';}" +
                    "const tv=document.getElementById('view-today');" +
                    "if(tv && tv.classList.contains('hidden')){" +
                    "  const btn=document.querySelector('.nav-btn[data-tab=\"today\"]');" +
                    "  if(btn){btn.click();return 'tab';}" +
                    "}" +
                    "return 'exit';" +
                    "})();",
                    val -> {
                        if (val != null && (val.contains("closed") || val.contains("tab"))) {
                            return;
                        }
                        if (webView.canGoBack()) {
                            webView.goBack();
                            return;
                        }
                        long now = System.currentTimeMillis();
                        if (now - lastBackPressMs < 1800) {
                            finish();
                        } else {
                            lastBackPressMs = now;
                            Toast.makeText(MainActivity.this, "Press back again to exit StudyFlow", Toast.LENGTH_SHORT).show();
                        }
                    }
            );
            return;
        }
        super.onBackPressed();
    }

    private class DownloadBridge {
        @JavascriptInterface
        public void saveBase64File(final String filename, final String mimeType, final String base64Data) {
            try {
                byte[] bytes = Base64.decode(base64Data, Base64.DEFAULT);
                String safeName = (filename == null || filename.trim().isEmpty())
                        ? "CA_Final_StudyFlow_Backup.xlsx"
                        : filename.replaceAll("[^a-zA-Z0-9._-]", "_");

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                    values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                    values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    ContentResolver resolver = getContentResolver();
                    Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (uri != null) {
                        try (OutputStream os = resolver.openOutputStream(uri)) {
                            if (os != null) os.write(bytes);
                        }
                    }
                } else {
                    File dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    if (!dlDir.exists()) dlDir.mkdirs();
                    File outFile = new File(dlDir, safeName);
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        fos.write(bytes);
                    }
                }

                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Saved to Downloads: " + safeName, Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Export failed: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }
    }
}
