package com.inhouse.timer;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.splashscreen.SplashScreen;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.inhouse.services.updater.NativeUpdates;
import com.inhouse.services.updater.UpdateActivity;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;

/**
 * The app is the page in assets/web, served from the app's own origin by
 * WebViewAssetLoader and drawn edge to edge. The page talks to the app only through
 * the origin-restricted WebMessageListener "InhouseTimer" (never addJavascriptInterface):
 *   page → app: hello, save {state}, ready, updates
 *   app → page: state {state}, version {version}
 * The saved state lives in TimerStore, shared with the widget and the notification.
 * APK updates come from the shared Inhouse services updater (UPDATER.md).
 */
public class MainActivity extends ComponentActivity implements TimerStore.Listener {
    private static final String ORIGIN = "https://appassets.androidplatform.net";
    private static final String START_URL = ORIGIN + "/assets/web/index.html";
    private static final long SPLASH_MAX_MS = 1500;

    private WebView webView;
    private JavaScriptReplyProxy page;
    private boolean pageReady;
    private long createdAt;
    private int insetTop;
    private int insetBottom;
    private NativeUpdates updates;
    private boolean askedNotifications;

    private final ActivityResultLauncher<String> notificationPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> TimerStore.refresh(this, true));

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        SplashScreen splash = SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);
        createdAt = SystemClock.uptimeMillis();
        splash.setKeepOnScreenCondition(() -> !pageReady && SystemClock.uptimeMillis() - createdAt < SPLASH_MAX_MS);
        TimerService.channels(this);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(false);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.app_background));
        webView = new WebView(this);
        webView.setBackgroundColor(ContextCompat.getColor(this, R.color.app_background));
        root.addView(webView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        // Edge to edge: the page draws under the bars and pads itself with these insets.
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bar = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            insetTop = bar.top;
            insetBottom = bar.bottom;
            sendInsets();
            return WindowInsetsCompat.CONSUMED;
        });

        configureWebView();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                // The page closes its own sheets first (window.timerBack).
                webView.evaluateJavascript("(typeof window.timerBack === 'function' && window.timerBack()) === true", handled -> {
                    if ("true".equals(handled)) return;
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                });
            }
        });
        webView.loadUrl(START_URL);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportMultipleWindows(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportZoom(false);
        settings.setTextZoom(100);
        settings.setUserAgentString(settings.getUserAgentString() + " InhouseTimer/" + BuildConfig.VERSION_NAME);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false);
        }
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);

        WebViewAssetLoader assets = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return assets.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if (url.toString().startsWith(ORIGIN + "/assets/web/")) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, url));
                } catch (RuntimeException ignored) {
                    // No app can open it.
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                sendInsets();
            }
        });

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "InhouseTimer", Collections.singleton(ORIGIN),
                    (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                        if (!isMainFrame || message.getData() == null) return;
                        page = replyProxy;
                        onPageMessage(message.getData());
                    });
        } else {
            // Without the listener the page runs as a browser preview; never expose a bridge.
            pageReady = true;
        }
    }

    private void onPageMessage(String data) {
        try {
            JSONObject message = new JSONObject(data);
            switch (message.optString("type")) {
                case "hello":
                    send("version", "version", BuildConfig.VERSION_NAME);
                    sendState(TimerStore.load(this).toJson());
                    break;
                case "save": {
                    JSONObject state = message.optJSONObject("state");
                    if (state == null) break;
                    TimerState parsed = TimerState.parse(state.toString());
                    boolean wasRunning = TimerStore.load(this).run != null;
                    TimerStore.save(this, parsed, this, true);
                    if (!wasRunning && parsed.run != null) askForNotifications();
                    break;
                }
                case "ready":
                    pageReady = true;
                    break;
                case "updates":
                    startActivity(new Intent(this, UpdateActivity.class).putExtra("settings", true));
                    break;
                default:
                    break;
            }
        } catch (JSONException ignored) {
            // Not a message for the app.
        }
    }

    /** The first time the timer starts on Android 13+, ask once to show the notification. */
    private void askForNotifications() {
        if (Build.VERSION.SDK_INT < 33 || askedNotifications) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        askedNotifications = true;
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
    }

    private void sendState(String json) {
        if (page == null) return;
        try {
            JSONObject message = new JSONObject();
            message.put("type", "state");
            message.put("state", new JSONObject(json));
            page.postMessage(message.toString());
        } catch (JSONException | IllegalStateException ignored) {
            // The page is reloading; it asks again with "hello".
        }
    }

    private void send(String type, String key, String value) {
        if (page == null) return;
        try {
            page.postMessage(new JSONObject().put("type", type).put(key, value).toString());
        } catch (JSONException | IllegalStateException ignored) {
            // The page is reloading.
        }
    }

    private void sendInsets() {
        if (webView == null) return;
        float density = getResources().getDisplayMetrics().density;
        webView.evaluateJavascript("window.timerInsets && window.timerInsets(" + Math.round(insetTop / density) + "," + Math.round(insetBottom / density) + ")", null);
    }

    @Override
    public void onState(String json, Object source) {
        // Changes made by the page are already on it; the rest (widget, notification, midnight) are sent.
        if (source != this) sendState(json);
    }

    @Override
    protected void onStart() {
        super.onStart();
        TimerStore.listen(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        TimerStore.refresh(this, true);
        if (updates == null) updates = new NativeUpdates(getApplicationContext());
        updates.onResumed(this);
    }

    @Override
    protected void onPause() {
        if (updates != null) updates.onPaused(this);
        super.onPause();
    }

    @Override
    protected void onStop() {
        TimerStore.unlisten(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (updates != null) updates.onDestroyed(this);
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (updates != null && level >= TRIM_MEMORY_RUNNING_LOW) updates.onMemoryPressure();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
    }
}
