package com.andreu92.shannic.spotify;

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
public class SpotifyPlugin extends Plugin {
    private static final String TAG = "SpotifyPlugin";
    private static final String OPEN_SPOTIFY = "https://open.spotify.com";
    private static final String LOGIN_ORIGIN = "https://accounts.spotify.com";
    private static final String NOT_FOUND = "spotify-login window not found";

    private final Activity activity;
    private WebView loginWebView;
    private View loginContainer;

    public SpotifyPlugin(Activity activity) {
        super(activity);
        this.activity = activity;
    }

    public static class OpenArgs {
        public String auth_url;
        public Boolean visible;
        public String script;
    }

    public static class CookiesArgs {
        public String url;
    }

    private void fail(Invoke invoke, Exception e) {
        String msg = e.getMessage();
        invoke.reject(msg != null ? msg : e.getClass().getSimpleName());
    }

    @Command
    public void openSpotifyLogin(final Invoke invoke) {
        try {
            OpenArgs args = invoke.parseArgs(OpenArgs.class);
            if (args.auth_url == null || args.auth_url.isBlank()) {
                throw new IllegalArgumentException("missing auth_url");
            }
            boolean visible = Boolean.TRUE.equals(args.visible);

            activity.runOnUiThread(() -> {
                try {
                    destroyLoginWebView();
                    loginWebView = createLoginWebView(args.script);
                    loginContainer = createLoginContainer(loginWebView);
                    loginContainer.setVisibility(visible ? View.VISIBLE : View.GONE);
                    activity.addContentView(
                            loginContainer,
                            new FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                            )
                    );
                    loginWebView.loadUrl(args.auth_url);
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
    public void hideSpotifyLogin(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            if (loginWebView == null) {
                invoke.reject(NOT_FOUND);
                return;
            }
            hideLogin();
            invoke.resolve();
        });
    }

    @Command
    public void closeSpotifyLogin(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            closeLogin();
            invoke.resolve();
        });
    }

    @Command
    public void navigateSpotifyLogin(final Invoke invoke) {
        activity.runOnUiThread(() -> {
            if (loginWebView == null) {
                invoke.reject(NOT_FOUND);
                return;
            }
            loginWebView.loadUrl(OPEN_SPOTIFY);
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

    @SuppressLint({"SetJavaScriptEnabled", "MissingOnRenderProcessGone"})
    private WebView createLoginWebView(String patchScript) {
        WebView webView = new WebView(activity);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new Bridge(), "mobileApp");

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            if (patchScript != null && !patchScript.isEmpty()) {
              Log.d("SPOTIFY_PLUGIN", "Injecting patch script...");
                WebViewCompat.addDocumentStartJavaScript(
                        webView,
                        patchScript,
                        Collections.singleton("https://*.spotify.com")
                );
            }
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (isStatusPage(url)) {
                  hideLogin();
                }
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                JSObject data = new JSObject();
                data.put("url", url);
                trigger("spotify-nav", data);
            }
        });

        return webView;
    }

    private static boolean isStatusPage(String url) {
        return url != null && url.startsWith(LOGIN_ORIGIN) && url.contains("/status");
    }

    private void hideLogin() {
        if (loginContainer != null) loginContainer.setVisibility(View.GONE);
    }

    private void closeLogin() {
        destroyLoginWebView();
        trigger("spotify-login-closed", new JSObject());
    }

    private View createLoginContainer(WebView webView) {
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
        close.setText("\u2715");
        close.setTextColor(Color.WHITE);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Cerrar");
        close.setOnClickListener(v -> closeLogin());
        header.addView(close, new FrameLayout.LayoutParams(
                dp(56),
                dp(56),
                Gravity.END | Gravity.CENTER_VERTICAL
        ));
        return header;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private void destroyLoginWebView() {
        if (loginWebView == null) return;
        if (loginContainer != null) {
            ViewGroup parent = (ViewGroup) loginContainer.getParent();
            if (parent != null) parent.removeView(loginContainer);
            loginContainer = null;
        }
        loginWebView.destroy();
        loginWebView = null;
    }
    
    private class Bridge {
        @JavascriptInterface
        public void postMessage(String message) {
            try {
                JSONObject detail = new JSONObject(message).getJSONObject("detail");
                JSObject data = new JSObject(detail.toString());
                activity.runOnUiThread(() -> trigger("spotify-token", data));
            } catch (JSONException e) {
                Log.w(TAG, "Invalid message from Spotify login page", e);
            }
        }
    }
}
