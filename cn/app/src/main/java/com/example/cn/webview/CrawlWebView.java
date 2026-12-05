package com.example.cn.webview;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.http.SslError;
import android.util.AttributeSet;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The instrumented browser surface used by LIVE SCOPE and the webview crawl backend.
 *
 * <p>Responsibilities:</p>
 * <ul>
 *   <li>harden settings (no file access, DOM storage on, mixed content allowed)</li>
 *   <li>inject the page agent on every finished navigation</li>
 *   <li>mirror console output and resource loads into the run log</li>
 *   <li>expose {@link PickerHost} so taps can be turned into selectors</li>
 *   <li>count blocked / failed requests for the telemetry panel</li>
 * </ul>
 */
public class CrawlWebView extends WebView {

    public interface PickerHost {
        void onPageEvent(JSONObject event);
    }

    public interface NavObserver {
        void onProgress(int percent);

        void onLoaded(String url, String title);

        void onFailed(String url, String reason);
    }

    private final PageBridge bridge;
    private PickerHost pickerHost;
    private NavObserver observer;
    private boolean agentInjected;
    private boolean pickMode;

    public final Map<String, Integer> resourceByType = new LinkedHashMap<>();
    public int resourceCount;
    public int blockedCount;
    public int errorCount;
    public long bytesObserved;

    public CrawlWebView(Context context) {
        this(context, null);
    }

    public CrawlWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
        if (isInEditMode()) {
            // design-time preview: no chromium, no js bridge
            bridge = null;
            return;
        }
        bridge = new PageBridge(new PageBridge.Host() {
            @Override
            public void onPageEvent(JSONObject event) {
                String type = event.optString("type", "?");
                if ("agent-ready".equals(type)) {
                    RunLog.ok("page", "agent ready · " + Fmt.clip(event.optString("title"), 60));
                } else if ("pick".equals(type)) {
                    JSONObject info = event.optJSONObject("info");
                    if (info != null) {
                        RunLog.pick("page", info.optString("selector"));
                    }
                }
                if (pickerHost != null) {
                    pickerHost.onPageEvent(event);
                }
            }

            @Override
            public void onConsole(String level, String message) {
                if ("error".equals(level)) {
                    RunLog.error("console", Fmt.clip(message, 240));
                } else if ("warn".equals(level) || "warning".equals(level)) {
                    RunLog.warn("console", Fmt.clip(message, 240));
                } else {
                    RunLog.debug("console", Fmt.clip(message, 240));
                }
            }
        });
        configure();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configure() {
        setBackgroundColor(0xFF070C13);
        WebSettings s = getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadsImagesAutomatically(true);
        s.setBlockNetworkImage(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(com.example.cn.net.HttpFetcher.UA);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setTextZoom(100);
        try {
            s.setAllowFileAccess(false);
            s.setAllowContentAccess(false);
            s.setAllowFileAccessFromFileURLs(false);
            s.setAllowUniversalAccessFromFileURLs(false);
            s.setGeolocationEnabled(false);
            s.setSaveFormData(false);
        } catch (Throwable ignored) {
        }
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true);

        addJavascriptInterface(bridge, "SignalDeck");
        setVerticalScrollBarEnabled(false);
        setHorizontalScrollBarEnabled(false);

        setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                injectAgent(url);
                if (observer != null) {
                    observer.onLoaded(url, view.getTitle());
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                super.onReceivedError(view, req, err);
                if (req != null && req.isForMainFrame()) {
                    errorCount++;
                    String desc = err == null ? "?" : String.valueOf(err.getDescription());
                    RunLog.error("nav", "load failed · " + desc);
                    if (observer != null) {
                        observer.onFailed(req.getUrl() == null ? "" : req.getUrl().toString(), desc);
                    }
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                errorCount++;
                RunLog.warn("nav", "ssl issue, continuing (lab scope)");
                handler.proceed();
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                if (req != null && req.getUrl() != null) {
                    String path = req.getUrl().getPath() == null ? "/" : req.getUrl().getPath();
                    int dot = path.lastIndexOf('.');
                    String ext = dot < 0 ? "doc" : path.substring(dot + 1).toLowerCase();
                    Integer cur = resourceByType.get(ext);
                    resourceByType.put(ext, cur == null ? 1 : cur + 1);
                    resourceCount++;
                    // chromium does not expose per-request transfer sizes; estimate by type so
                    // the dashboard figure stays in the right order of magnitude
                    bytesObserved += estimateBytes(ext);
                }
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                String url = req == null || req.getUrl() == null ? "" : req.getUrl().toString();
                if (url.startsWith("intent:") || url.startsWith("market:") || url.startsWith("tg:")) {
                    blockedCount++;
                    RunLog.warn("nav", "blocked external scheme · " + Fmt.clip(url, 80));
                    return true;
                }
                RunLog.net("nav", "→ " + Fmt.clip(url, 120));
                return false;
            }
        });

        setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (observer != null) {
                    observer.onProgress(newProgress);
                }
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                if (cm == null) {
                    return false;
                }
                switch (cm.messageLevel()) {
                    case ERROR:
                        RunLog.error("console", Fmt.clip(cm.message(), 240));
                        break;
                    case WARNING:
                        RunLog.warn("console", Fmt.clip(cm.message(), 240));
                        break;
                    default:
                        RunLog.debug("console", Fmt.clip(cm.message(), 240));
                        break;
                }
                return true;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                result.confirm();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                result.confirm();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message,
                                      String defaultValue, JsPromptResult result) {
                result.confirm(defaultValue);
                return true;
            }
        });
    }

    public void setPickerHost(PickerHost host) {
        this.pickerHost = host;
    }

    public void setNavObserver(NavObserver obs) {
        this.observer = obs;
    }

    public NavObserver peekNavObserver() {
        return observer;
    }

    private void injectAgent(String url) {
        if (bridge == null) {
            return;
        }
        agentInjected = false;
        evaluateJavascript(PageAgent.js(getContext()), value -> {
            agentInjected = true;
            if (pickMode) {
                evaluateJavascript("window.__sdeck && window.__sdeck.startPick()", null);
            }
            RunLog.trace("page", "agent injected · " + Fmt.clip(url, 90));
        });
    }

    @Override
    protected void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);
    }

    public void startPick() {
        pickMode = true;
        evaluateJavascript("window.__sdeck && window.__sdeck.startPick()", null);
        RunLog.pick("picker", "tap an element to capture a selector");
    }

    public void stopPick() {
        pickMode = false;
        evaluateJavascript("window.__sdeck && window.__sdeck.stopPick()", null);
    }

    public boolean isPickMode() {
        return pickMode;
    }

    /** Highlight matches for a selector without running an extract. */
    public void previewSelector(String selector) {
        String js = "(function(){try{var s=window.__sdeck;if(!s)return 0;"
                + "var n=document.querySelectorAll(" + JSONObject.quote(selector) + ").length;"
                + "return n;}catch(e){return -1;}})()";
        evaluateJavascript(js, value -> RunLog.info("picker", "preview " + selector + " → " + value));
    }

    public void load(String url) {
        RunLog.net("nav", "load " + Fmt.clip(url, 140));
        loadUrl(url);
    }

    private static int estimateBytes(String ext) {
        switch (ext) {
            case "html":
            case "htm":
                return 48 * 1024;
            case "js":
                return 96 * 1024;
            case "css":
                return 18 * 1024;
            case "png":
            case "jpg":
            case "jpeg":
            case "webp":
            case "gif":
            case "svg":
                return 64 * 1024;
            case "woff":
            case "woff2":
            case "ttf":
                return 32 * 1024;
            case "json":
                return 12 * 1024;
            default:
                return 6 * 1024;
        }
    }

    public List<String> resourceSummary() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : resourceByType.entrySet()) {
            out.add(e.getKey() + ":" + e.getValue());
        }
        return out;
    }

    public void destroyQuietly() {
        try {
            stopLoading();
            loadUrl("about:blank");
            clearHistory();
            removeAllViews();
            destroy();
        } catch (Throwable t) {
            RunLog.warn("webview", "destroy: " + t.getMessage());
        }
    }

    public static void clearCookies() {
        try {
            CookieManager.getInstance().removeAllCookies(null);
            CookieManager.getInstance().flush();
        } catch (Throwable ignored) {
        }
    }
}
