package com.sync.app;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.json.JSONException;
import org.json.JSONObject;

public class MainActivity extends AppCompatActivity {

    private WebView webView;
    private SyncBackendService backendService;
    private boolean serviceBound = false;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            SyncBackendService.LocalBinder binder = (SyncBackendService.LocalBinder) service;
            backendService = binder.getService();
            backendService.setMessageCallback(message -> runOnUiThread(() -> sendToWebView(message)));
            serviceBound = true;
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            serviceBound = false;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Edge-to-edge display
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Status bar light icons
        WindowInsetsControllerCompat wic = WindowCompat.getInsetsController(
                getWindow(), getWindow().getDecorView());
        wic.setAppearanceLightStatusBars(false);

        setContentView(R.layout.activity_main);

        setupWebView();
        createNotificationChannel();
        startAndBindService();
        requestNotificationPermission();
    }

    private void setupWebView() {
        webView = findViewById(R.id.webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);

        // Enable debugging in debug builds
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // All navigation stays within the WebView
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // Hide system UI for immersive experience
                view.setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                );
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
    }

    /** Called by backend service to push data back to JS */
    public void sendToWebView(String jsonStr) {
        if (webView == null) return;
        String escaped = jsonStr.replace("\\", "\\\\").replace("'", "\\'");
        webView.evaluateJavascript(
                "window.__receiveFromAndroid && window.__receiveFromAndroid('" + escaped + "')",
                null
        );
    }

    private void startAndBindService() {
        Intent intent = new Intent(this, SyncBackendService.class);
        startService(intent);
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    SyncBackendService.CHANNEL_ID,
                    "SYNC Music Player",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("SYNC 음악 재생 알림");
            channel.setSound(null, null);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            }
        }
    }

    /** JavaScript Interface — JS calls AndroidBridge.postMessage(jsonStr) */
    private class AndroidBridge {
        @JavascriptInterface
        public void postMessage(String jsonStr) {
            try {
                JSONObject msg = new JSONObject(jsonStr);
                String type = msg.optString("type");

                switch (type) {
                    case "search":
                    case "suggest":
                    case "fetchLyrics":
                        if (serviceBound) backendService.handleMessage(msg);
                        break;

                    case "setTitle":
                        String title = msg.optString("title", "SYNC");
                        if (serviceBound) backendService.updateNotificationTitle(title);
                        break;

                    case "close":
                        runOnUiThread(() -> finishAffinity());
                        break;

                    case "minimize":
                        runOnUiThread(() -> moveTaskToBack(true));
                        break;

                    // Overlay mode not supported on Android — ignore
                    case "overlayMode":
                    case "overlayLyrics":
                    case "drag":
                    case "maximize":
                    case "windowState":
                        break;

                    default:
                        // Forward unrecognized messages to backend
                        if (serviceBound) backendService.handleMessage(msg);
                        break;
                }
            } catch (JSONException e) {
                e.printStackTrace();
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            moveTaskToBack(true);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!serviceBound) startAndBindService();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Don't unbind — service keeps running for background playback
    }

    @Override
    protected void onDestroy() {
        if (serviceBound) {
            unbindService(serviceConnection);
            serviceBound = false;
        }
        super.onDestroy();
    }
}
