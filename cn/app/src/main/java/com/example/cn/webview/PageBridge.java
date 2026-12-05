package com.example.cn.webview;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.JavascriptInterface;

import org.json.JSONObject;

/**
 * The {@code window.SignalDeck} bridge injected into every instrumented page.
 *
 * <p>Exposes exactly one method to untrusted page javascript — no reflection, no file
 * access, no native calls. All callbacks are hopped onto the main looper before they reach
 * UI code.</p>
 */
public final class PageBridge {

    public interface Host {
        void onPageEvent(JSONObject event);

        default void onConsole(String level, String message) {
        }
    }

    private static final String TAG = "Bridge";
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean enabled = true;

    public PageBridge(Host host) {
        this.host = host;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    @JavascriptInterface
    public void onPageEvent(String json) {
        if (!enabled || json == null || host == null) {
            return;
        }
        try {
            final JSONObject o = new JSONObject(json);
            main.post(() -> host.onPageEvent(o));
        } catch (Exception e) {
            Log.w(TAG, "bad page event: " + e.getMessage());
        }
    }

    @JavascriptInterface
    public void onConsole(String level, String message) {
        if (!enabled || host == null) {
            return;
        }
        final String lv = level == null ? "log" : level;
        final String msg = message == null ? "" : message;
        main.post(() -> host.onConsole(lv, msg));
    }
}
