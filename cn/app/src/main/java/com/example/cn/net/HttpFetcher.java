package com.example.cn.net;

import com.example.cn.core.RunLog;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Small, dependency-free HTTP client used by the crawl engine for pages, JSON feeds,
 * sitemaps and csv exports.
 *
 * <p>Deliberately avoids third-party clients so the APK stays lean and so every request
 * can be mirrored into the on-screen network console.</p>
 */
public final class HttpFetcher {

    public static final class Response {
        public final String url;
        public final int status;
        public final String contentType;
        public final String body;
        public final long bytes;
        public final long elapsedMs;
        public final Map<String, String> headers = new LinkedHashMap<>();

        Response(String url, int status, String contentType, String body, long bytes, long elapsedMs) {
            this.url = url;
            this.status = status;
            this.contentType = contentType;
            this.body = body;
            this.bytes = bytes;
            this.elapsedMs = elapsedMs;
        }

        public boolean ok() {
            return status >= 200 && status < 400 && body != null;
        }

        public boolean looksJson() {
            String ct = contentType == null ? "" : contentType.toLowerCase(Locale.US);
            if (ct.contains("json")) {
                return true;
            }
            String t = body == null ? "" : body.trim();
            return t.startsWith("{") || t.startsWith("[");
        }

        public String host() {
            try {
                return new URL(url).getHost();
            } catch (Exception e) {
                return "?";
            }
        }
    }

    public static final String UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0 Mobile Safari/537.36 SignalDeck/1.0";

    private static final int TIMEOUT_CONNECT = 12_000;
    private static final int TIMEOUT_READ = 20_000;
    private static final long MAX_BODY = 6L * 1024 * 1024;
    private static final int MAX_REDIRECTS = 6;

    private HttpFetcher() {
    }

    public static Response get(String rawUrl) {
        return request("GET", rawUrl, null, null);
    }

    public static Response request(String method, String rawUrl, Map<String, String> headers, byte[] body) {
        long t0 = System.currentTimeMillis();
        HttpURLConnection conn = null;
        String safe = rawUrl == null ? "" : rawUrl.trim();
        if (!safe.startsWith("http://") && !safe.startsWith("https://")) {
            safe = "https://" + safe;
        }
        RunLog.net("http", method + " " + safe);
        try {
            URL url = new URL(safe);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(TIMEOUT_CONNECT);
            conn.setReadTimeout(TIMEOUT_READ);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod(method);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            conn.setRequestProperty("Accept-Encoding", "gzip");
            conn.setRequestProperty("Cache-Control", "no-cache");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type",
                        conn.getRequestProperty("Content-Type") == null
                                ? "application/x-www-form-urlencoded" : conn.getRequestProperty("Content-Type"));
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body);
                }
            }
            int status = conn.getResponseCode();
            int hops = 0;
            while (status >= 300 && status < 400 && hops < MAX_REDIRECTS) {
                String location = conn.getHeaderField("Location");
                if (location == null || location.isEmpty()) {
                    break;
                }
                String next = resolve(conn.getURL().toString(), location);
                conn.disconnect();
                hops++;
                RunLog.net("http", "  ↳ " + status + " → " + Fmt_short(next));
                conn = (HttpURLConnection) new URL(next).openConnection();
                conn.setConnectTimeout(TIMEOUT_CONNECT);
                conn.setReadTimeout(TIMEOUT_READ);
                conn.setInstanceFollowRedirects(false);
                boolean seeOther = status == 303;
                String nextMethod = seeOther ? "GET" : method;
                conn.setRequestMethod(nextMethod);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                if (!"GET".equals(nextMethod) && headers != null) {
                    for (Map.Entry<String, String> h : headers.entrySet()) {
                        conn.setRequestProperty(h.getKey(), h.getValue());
                    }
                }
                status = conn.getResponseCode();
            }
            String ct = conn.getContentType();
            InputStream is = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (is == null) {
                is = conn.getErrorStream();
            }
            byte[] payload = readAll(is, conn.getContentEncoding());
            String text = new String(payload, Charset.forName(charsetOf(ct, payload)));
            long elapsed = System.currentTimeMillis() - t0;
            Response resp = new Response(conn.getURL().toString(), status,
                    ct == null ? "?" : ct, text, payload.length, elapsed);
            for (Map.Entry<String, java.util.List<String>> e : conn.getHeaderFields().entrySet()) {
                if (e.getKey() != null && e.getValue() != null && !e.getValue().isEmpty()) {
                    resp.headers.put(e.getKey(), e.getValue().get(0));
                }
            }
            RunLog.net("http", "  ← " + status + " " + humanSize(payload.length) + " " + elapsed + "ms "
                    + Fmt_short(ct));
            return resp;
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - t0;
            RunLog.error("http", "  ✕ " + e.getClass().getSimpleName() + ": " + e.getMessage()
                    + " (" + elapsed + "ms)");
            return new Response(safe, 0, "error", "", 0, elapsed);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String Fmt_short(String ct) {
        if (ct == null) {
            return "";
        }
        String v = ct;
        int slash = v.indexOf("://");
        if (slash > 0) {
            // a url, not a content type
            return v.length() > 90 ? v.substring(0, 87) + "…" : v;
        }
        int i = v.indexOf(';');
        v = i > 0 ? v.substring(0, i) : v;
        return v.length() > 40 ? v.substring(0, 37) + "…" : v;
    }

    private static String humanSize(long v) {
        if (v < 1024) {
            return v + "B";
        }
        if (v < 1024 * 1024) {
            return (v / 1024) + "K";
        }
        return String.format(Locale.US, "%.1fM", v / (1024.0 * 1024.0));
    }

    private static byte[] readAll(InputStream is, String encoding) throws IOException {
        if (is == null) {
            return new byte[0];
        }
        InputStream in = "gzip".equalsIgnoreCase(encoding) ? new GZIPInputStream(is) : is;
        ByteArrayOutputStream bos = new ByteArrayOutputStream(64 * 1024);
        byte[] buf = new byte[16 * 1024];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            total += n;
            if (total > MAX_BODY) {
                RunLog.warn("http", "body truncated at " + humanSize(MAX_BODY));
                break;
            }
        }
        in.close();
        return bos.toByteArray();
    }

    /** header charset first, then a <meta charset> sniff (cjk sites often omit the header) */
    private static String charsetOf(String contentType, byte[] payload) {
        String meta = sniffMetaCharset(payload);
        if (contentType != null) {
            String lower = contentType.toLowerCase(Locale.US);
            int i = lower.indexOf("charset=");
            if (i >= 0) {
                String cs = contentType.substring(i + 8).trim();
                int semi = cs.indexOf(';');
                if (semi > 0) {
                    cs = cs.substring(0, semi);
                }
                cs = cs.replace("\"", "").trim();
                try {
                    if (Charset.isSupported(cs)) {
                        return normalize(cs);
                    }
                } catch (Exception ignored) {
                }
            }
        }
        if (meta != null) {
            return meta;
        }
        return StandardCharsets.UTF_8.name();
    }

    private static String normalize(String cs) {
        // gb2312 pages are almost always gbk in practice
        return "gb2312".equalsIgnoreCase(cs) ? "GBK" : cs;
    }

    private static String sniffMetaCharset(byte[] payload) {
        if (payload == null || payload.length == 0) {
            return null;
        }
        int limit = Math.min(payload.length, 4096);
        String head = new String(payload, 0, limit, StandardCharsets.ISO_8859_1).toLowerCase(Locale.US);
        int i = head.indexOf("charset=");
        if (i < 0) {
            return null;
        }
        int end = i + 8;
        while (end < head.length() && (head.charAt(end) == '"' || head.charAt(end) == '\'')) {
            end++;
        }
        int stop = end;
        while (stop < head.length() && " \t\r\n\"'/>;".indexOf(head.charAt(stop)) < 0) {
            stop++;
        }
        String cs = head.substring(end, stop).trim();
        try {
            return Charset.isSupported(cs) ? normalize(cs) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Resolve a possibly relative href against a base url. */
    public static String resolve(String base, String href) {
        if (href == null || href.isEmpty()) {
            return "";
        }
        if (href.startsWith("http://") || href.startsWith("https://")) {
            return href;
        }
        if (href.startsWith("//")) {
            return "https:" + href;
        }
        try {
            return new URL(new URL(base), href).toString();
        } catch (Exception e) {
            return href;
        }
    }

    public static String domain(String url) {
        try {
            String host = new URL(url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.US);
        } catch (Exception e) {
            return "";
        }
    }
}
