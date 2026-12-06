package com.andreu92.shannic.spotify;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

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
                    loginWebView.setVisibility(visible ? View.VISIBLE : View.GONE);
                    activity.addContentView(
                            loginWebView,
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
            destroyLoginWebView();
            trigger("spotify-login-closed", new JSObject());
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
                if (isStatusPage(url)) hideLogin();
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
        if (loginWebView != null) loginWebView.setVisibility(View.GONE);
    }

    private void destroyLoginWebView() {
        if (loginWebView == null) return;
        ViewGroup parent = (ViewGroup) loginWebView.getParent();
        if (parent != null) parent.removeView(loginWebView);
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
