package com.example.cn.webview;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Loads and caches the page agent javascript shipped in assets/web/agent.js. */
public final class PageAgent {

    private static final String TAG = "PageAgent";
    private static String cached;

    private PageAgent() {
    }

    public static String js(Context ctx) {
        if (cached != null) {
            return cached;
        }
        try (InputStream in = ctx.getAssets().open("web/agent.js")) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            cached = new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.e(TAG, "cannot load agent.js", e);
            cached = "";
        }
        return cached;
    }

    /** The same picking engine, wrapped so the live scope can also use it standalone. */
    public static String bootstrap(Context ctx) {
        return "javascript:(function(){try{" + js(ctx) + "}catch(e){console.log('sdeck boot',e)}})()";
    }
}
