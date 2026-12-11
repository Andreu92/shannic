package com.andreu92.shannic.browser;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;

import app.tauri.annotation.Command;
import app.tauri.annotation.TauriPlugin;
import app.tauri.plugin.Invoke;
import app.tauri.plugin.JSObject;
import app.tauri.plugin.Plugin;

@TauriPlugin
public class BrowserPlugin extends Plugin {
    private static final String TAG = "BrowserPlugin";
    private static final String NOT_FOUND = "browser window not found";

    private final Activity activity;
    private WebView webView;
    private View container;

    public BrowserPlugin(Activity activity) {
        super(activity);
        this.activity = activity;
    }

    public static class OpenArgs {
        public String url;
        public String inject_script;
        public Boolean visible;
    }

    public static class CookiesArgs {
        public String url;
    }

    public static class ClearCookiesArgs {
        public String[] domains;
    }

    private void fail(Invoke invoke, Exception e) {
        String msg = e.getMessage();
        invoke.reject(msg != null ? msg : e.getClass().getSimpleName());
    }

    @Command
    public void open(final Invoke invoke) {
        try {
            OpenArgs args = invoke.parseArgs(OpenArgs.class);
            if (args.url == null || args.url.isBlank()) {
                throw new IllegalArgumentException("missing url");
            }

            activity.runOnUiThread(() -> {
                try {
                    if (webView == null) webView = createWebView(args.inject_script);
                    if (container == null) {
                        container = createContainer(webView);
                        activity.addContentView(
                            container,
                            new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, 
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        );
                    }
                    boolean visible = args.visible == null || args.visible;
                    container.setVisibility(visible ? View.VISIBLE : View.GONE);
                    webView.loadUrl(args.url);
                    invoke.resolve();
                } catch (Exception e) {
                    fail(invoke, e);
                }
            });
        } catch (Exception e) {
            fail(invoke, e);
        }
    }

    @Command
    public void load(final Invoke invoke) {
        try {
            OpenArgs args = invoke.parseArgs(OpenArgs.class);
            if (args.url == null || args.url.isBlank()) {
                throw new IllegalArgumentException("missing url");
            }
            activity.runOnUiThread(() -> {
                if (webView == null) {
                    invoke.reject(NOT_FOUND);
                    return;
                }
                webView.loadUrl(args.url);
                invoke.resolve();
            });
        } catch (Exception e) {
            fail(invoke, e);
        }
    }

    @Command
    public void show(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            if (webView == null) {
              invoke.reject(NOT_FOUND);
              return;
            }
            if (container != null) container.setVisibility(View.VISIBLE);
            invoke.resolve();
        });
    }
  
    @Command
    public void hide(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            if (webView == null) {
                invoke.reject(NOT_FOUND);
                return;
            }
            if (container != null) container.setVisibility(View.GONE);
            invoke.resolve();
        });
    }

    @Command
    public void close(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            closeBrowser();
            invoke.resolve();
        });
    }

    @Command
    public void getCookies(final Invoke invoke) {
        try {
            CookiesArgs args = invoke.parseArgs(CookiesArgs.class);
            String raw = CookieManager.getInstance().getCookie(args.url);
            JSObject cookies = new JSObject();
            if (raw != null) {
                for (String pair : raw.split(";")) {
                    int eq = pair.indexOf('=');
                    if (eq > 0) cookies.put(
                      pair.substring(0, eq).trim(),
                      pair.substring(eq + 1).trim()
                    );
                }
            }
            invoke.resolve(cookies);
        } catch (Exception e) {
            fail(invoke, e);
        }
    }

    @Command
    public void clearCookies(final Invoke invoke) {
        try {
            ClearCookiesArgs args = invoke.parseArgs(ClearCookiesArgs.class);
            CookieManager cookies = CookieManager.getInstance();
            for (String entry : args.domains) {
                String domain = entry.replaceFirst("^\\.", "");
                String url = "https://" + domain;
                String raw = cookies.getCookie(url);
                if (raw == null) continue;
                for (String pair : raw.split(";")) {
                    int eq = pair.indexOf('=');
                    String name = (eq > 0 ? pair.substring(0, eq) : pair).trim();
                    if (name.isEmpty()) continue;
                    cookies.setCookie(url, name + "=; Domain=" + domain
                      + "; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT");
                }
            }
            cookies.flush();
            invoke.resolve();
        } catch (Exception e) {
            fail(invoke, e);
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "MissingOnRenderProcessGone"})
    private WebView createWebView(String injectScript) {
        WebView webView = new WebView(activity);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new Bridge(), "mobileApp");

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            if (injectScript != null && !injectScript.isEmpty()) {
                WebViewCompat.addDocumentStartJavaScript(
                        webView,
                        injectScript,
                        Collections.singleton("*")
                );
            }
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                JSObject data = new JSObject();
                data.put("url", url);
                trigger("browser-url-change", data);
            }
        });

        return webView;
    }

    private void closeBrowser() {
        destroyWebView();
        trigger("browser-closed", new JSObject());
    }

    private View createContainer(WebView webView) {
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.addView(createHeader(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        container.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
        ));
        return container;
    }

    private View createHeader() {
        FrameLayout header = new FrameLayout(activity);
        header.setBackgroundColor(Color.parseColor("#121212"));
        ViewCompat.setOnApplyWindowInsetsListener(header, (v, insets) -> {
            v.setPadding(0, insets.getInsets(WindowInsetsCompat.Type.statusBars()).top, 0, 0);
            return insets;
        });

        TextView close = new TextView(activity);
        close.setText("✕");
        close.setTextColor(Color.WHITE);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Close");
        close.setOnClickListener(v -> closeBrowser());
        header.addView(close, new FrameLayout.LayoutParams(
                dp(),
                dp(),
                Gravity.END | Gravity.CENTER_VERTICAL
        ));
        return header;
    }

    private int dp() {
        return Math.round(56 * activity.getResources().getDisplayMetrics().density);
    }

    private void destroyWebView() {
        if (webView == null) return;
        if (container != null) {
            ViewGroup parent = (ViewGroup) container.getParent();
            if (parent != null) parent.removeView(container);
            container = null;
        }
        webView.destroy();
        webView = null;
    }

    private class Bridge {
        @JavascriptInterface
        public void postMessage(String message) {
            try {
                JSONObject detail = new JSONObject(message).getJSONObject("detail");
                JSObject data = new JSObject(detail.toString());
                activity.runOnUiThread(() -> trigger("browser-message", data));
            } catch (JSONException e) {
                Log.w(TAG, "Invalid message from injected script", e);
            }
        }
    }
}
