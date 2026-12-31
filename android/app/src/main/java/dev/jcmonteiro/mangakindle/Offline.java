package dev.jcmonteiro.mangakindle;

import android.content.Context;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceResponse;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Chapters and app screens kept on the phone, so reading works without the Mac.
 * The web page is the same: its requests are answered from these files. It talks to this class as "Offline".
 */
public class Offline {
    private static final int ZOOM = 6; // raise when the Mac changes what the guided reading enlarges
    private final File chapters, shell, pendingFile;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile String base = "", token = "";
    volatile boolean offline = false;

    private final Runnable reconnect;

    Offline(Context context, Runnable reconnect) {
        this.reconnect = reconnect;
        chapters = new File(context.getFilesDir(), "offline");
        shell = new File(context.getFilesDir(), "shell");
        pendingFile = new File(context.getFilesDir(), "pending.json");
        chapters.mkdirs();
        shell.mkdirs();
    }

    void use(String base, String token) {
        this.base = base.replaceAll("/+$", "");
        this.token = token;
    }

    boolean hasShell() {
        return new File(shell, key("/")).exists();
    }

    /* ---- page bridge ---- */

    @JavascriptInterface
    public boolean isOffline() {
        return offline;
    }

    /** list: [{url, file, name}], downloaded one after another. width: screen pixels, for the sharpened panels. */
    @JavascriptInterface
    public void save(String list, boolean crop, int width) {
        worker.execute(() -> {
            try {
                JSONArray items = new JSONArray(list);
                for (int i = 0; i < items.length(); i++) download(items.getJSONObject(i), crop, width);
                refreshShell();
            } catch (Exception ignored) {
                // no connection or no space: the chapter stays unsaved and is retried the next time it is opened
            }
        });
    }

    @JavascriptInterface
    public void remove(String url, String file) {
        delete(dir(url, file));
    }

    /** Every complete chapter on the phone: [{url, file, name, size}]. */
    @JavascriptInterface
    public String savedAll() {
        JSONArray out = new JSONArray();
        for (JSONObject meta : metas()) {
            long size = 0;
            File[] files = dir(meta.optString("url"), meta.optString("file")).listFiles();
            if (files != null) for (File f : files) size += f.length();
            try {
                out.put(new JSONObject().put("url", meta.optString("url")).put("file", meta.optString("file"))
                        .put("name", meta.optString("name")).put("size", size));
            } catch (JSONException ignored) {
            }
        }
        return out.toString();
    }

    @JavascriptInterface
    public void retry() {
        reconnect.run();
    }

    @JavascriptInterface
    public String saved(String url) {
        JSONArray files = new JSONArray();
        for (JSONObject meta : metas()) {
            if (url.equals(meta.optString("url"))) files.put(meta.optString("file"));
        }
        return files.toString();
    }

    /** A change made without connection (progress or chapter read), sent on the next connection. */
    @JavascriptInterface
    public synchronized void queue(String path, String body) {
        if (!path.equals("/api/progress") && !path.equals("/api/chapter/read")) return;
        try {
            JSONArray pending = pending();
            pending.put(new JSONObject().put("path", path).put("body", new JSONObject(body)));
            write(pendingFile, pending.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    /* ---- connection ---- */

    /** Call off the UI thread, before loading the page: sends what was done offline. */
    synchronized void flush() {
        JSONArray pending = pending();
        JSONArray left = new JSONArray();
        for (int i = 0; i < pending.length(); i++) {
            JSONObject item = pending.optJSONObject(i);
            if (item == null) continue;
            try {
                HttpURLConnection c = open(item.getString("path"));
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(item.getJSONObject("body").toString().getBytes(StandardCharsets.UTF_8));
                }
                // a 4xx answer (chapter already gone) will not change by retrying
                if (c.getResponseCode() >= 500) left.put(item);
                c.disconnect();
            } catch (Exception e) {
                left.put(item);
            }
        }
        try {
            write(pendingFile, left.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
    }

    /** Keep the screens and lists needed offline up to date. */
    void sync() {
        worker.execute(() -> {
            try {
                refreshShell();
            } catch (Exception ignored) {
            }
        });
    }

    private void refreshShell() throws Exception {
        keep("/");
        keep("/api/mangas");
        Map<String, List<JSONObject>> byManga = new HashMap<>();
        for (JSONObject meta : metas()) {
            byManga.computeIfAbsent(meta.getString("url"), k -> new ArrayList<>()).add(meta);
        }
        for (Map.Entry<String, List<JSONObject>> manga : byManga.entrySet()) {
            String q = "?url=" + enc(manga.getKey());
            keep("/api/progress" + q);
            keep("/cover" + q);
            String listing = new String(keep("/api/chapters" + q), StandardCharsets.UTF_8);
            JSONArray onServer = new JSONObject(listing).getJSONArray("chapters");
            List<String> files = new ArrayList<>();
            for (int i = 0; i < onServer.length(); i++) files.add(onServer.getJSONObject(i).getString("file"));
            for (JSONObject meta : manga.getValue()) {
                if (!files.contains(meta.getString("file"))) delete(dir(manga.getKey(), meta.getString("file")));
            }
        }
    }

    private void download(JSONObject item, boolean crop, int width) throws Exception {
        String url = item.getString("url"), file = item.getString("file");
        File target = dir(url, file);
        JSONObject old = meta(target);
        if (old != null && old.optBoolean("crop") == crop && old.optInt("zoom") == ZOOM) return;
        File tmp = new File(chapters, target.getName() + ".tmp");
        delete(tmp);
        tmp.mkdirs();
        String q = "?url=" + enc(url) + "&file=" + enc(file);
        int pages = new JSONObject(new String(fetch("/api/pages" + q), StandardCharsets.UTF_8)).getInt("pages");
        for (int i = 0; i < pages; i++) {
            String page = q + "&i=" + i + (crop ? "&crop=1" : "");
            write(new File(tmp, "p" + i), fetch("/page" + page));
            byte[] positions = fetch("/api/balloons" + page);
            write(new File(tmp, "b" + i), positions);
            JSONArray boxes = new JSONObject(new String(positions, StandardCharsets.UTF_8)).getJSONArray("boxes");
            for (int n = 0; n < boxes.length(); n++) {
                JSONArray box = boxes.getJSONArray(n);
                String corners = box.getDouble(0) + "," + box.getDouble(1) + "," + box.getDouble(2) + "," + box.getDouble(3);
                write(new File(tmp, panelName(String.valueOf(i), corners)),
                        fetch("/api/panel" + page + "&box=" + corners + "&w=" + width));
            }
        }
        JSONObject meta = new JSONObject().put("url", url).put("file", file)
                .put("name", item.optString("name", file)).put("pages", pages).put("crop", crop).put("zoom", ZOOM);
        write(new File(tmp, "meta.json"), meta.toString().getBytes(StandardCharsets.UTF_8));
        delete(target);
        if (!tmp.renameTo(target)) delete(tmp);
    }

    /** File of one sharpened panel; the corners are compared as numbers, however they were written. */
    private static String panelName(String page, String corners) {
        StringBuilder name = new StringBuilder("s").append(page);
        for (String v : corners.split(",")) name.append('-').append(Math.round(Double.parseDouble(v) * 10000));
        return name.toString();
    }

    /* ---- answering the page ---- */

    /** The stored answer for a GET of the server, or null to use the network. */
    WebResourceResponse answer(android.net.Uri uri) {
        String origin = uri.getScheme() + "://" + uri.getEncodedAuthority();
        if (!origin.equalsIgnoreCase(base)) return null;
        String path = uri.getPath() == null || uri.getPath().isEmpty() ? "/" : uri.getPath();
        String url = uri.getQueryParameter("url"), file = uri.getQueryParameter("file");

        // connected, the positions come from the Mac, which may have better ones than the saved copy
        if (!offline && path.equals("/api/balloons")) return null;
        if (path.equals("/page") || path.equals("/api/pages") || path.equals("/api/balloons") || path.equals("/api/panel")) {
            if (url == null || file == null) return null;
            File dir = dir(url, file);
            JSONObject meta = meta(dir);
            if (meta == null) return offline ? missing() : null;
            if (path.equals("/api/pages")) return json("{\"pages\":" + meta.optInt("pages") + "}");
            // connected, a different trim setting is better served by the Mac
            if (!offline && meta.optBoolean("crop") != "1".equals(uri.getQueryParameter("crop"))) return null;
            String i = uri.getQueryParameter("i");
            if (i == null || !i.matches("\\d+")) return null;
            boolean image = !path.equals("/api/balloons");
            String name = (path.equals("/page") ? "p" : "b") + i;
            if (path.equals("/api/panel")) {
                String corners = uri.getQueryParameter("box");
                if (corners == null || !corners.matches("[0-9.]+(,[0-9.]+){3}")) return null;
                name = panelName(i, corners);
            }
            File f = new File(dir, name);
            if (f.exists()) return file(f, image ? "image/jpeg" : "application/json");
            return offline ? missing() : null;
        }
        if (!offline) return null;
        switch (path) {
            case "/":
                return stored("/", "text/html");
            case "/api/mangas":
                return stored("/api/mangas", "application/json");
            case "/cover":
                return stored("/cover?url=" + enc(url == null ? "" : url), "image/jpeg");
            case "/api/status":
                return json("{\"active\":false,\"mangas\":[]}");
            case "/api/chapters":
                return json(savedChapters(url == null ? "" : url));
            case "/api/progress":
                return json(progress(url == null ? "" : url));
            default:
                return missing();
        }
    }

    /** The server's last chapter list, reduced to the chapters saved here. */
    private String savedChapters(String url) {
        List<String> saved = new ArrayList<>();
        for (JSONObject meta : metas()) {
            if (url.equals(meta.optString("url"))) saved.add(meta.optString("file"));
        }
        JSONArray out = new JSONArray();
        try {
            byte[] data = read(new File(shell, key("/api/chapters?url=" + enc(url))));
            if (data != null) {
                JSONArray all = new JSONObject(new String(data, StandardCharsets.UTF_8)).getJSONArray("chapters");
                for (int i = 0; i < all.length(); i++) {
                    if (saved.contains(all.getJSONObject(i).getString("file"))) out.put(all.getJSONObject(i));
                }
            }
            return new JSONObject().put("chapters", out).toString();
        } catch (Exception e) {
            return "{\"chapters\":[]}";
        }
    }

    /** Last progress seen from the server, with what was read offline on top. */
    private String progress(String url) {
        try {
            byte[] data = read(new File(shell, key("/api/progress?url=" + enc(url))));
            JSONObject root = data == null ? new JSONObject() : new JSONObject(new String(data, StandardCharsets.UTF_8));
            JSONObject all = root.optJSONObject("progress");
            if (all == null) root.put("progress", all = new JSONObject());
            JSONArray pending = pending();
            for (int i = 0; i < pending.length(); i++) {
                JSONObject item = pending.getJSONObject(i), body = item.getJSONObject("body");
                if (item.getString("path").equals("/api/progress") && url.equals(body.optString("url"))) {
                    all.put(body.getString("file"), body);
                }
            }
            return root.toString();
        } catch (Exception e) {
            return "{\"progress\":{}}";
        }
    }

    /* ---- files ---- */

    private JSONArray pending() {
        try {
            byte[] data = read(pendingFile);
            return data == null ? new JSONArray() : new JSONArray(new String(data, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private File dir(String url, String file) {
        return new File(chapters, key(url + "|" + file));
    }

    private JSONObject meta(File dir) {
        try {
            byte[] data = read(new File(dir, "meta.json"));
            return data == null ? null : new JSONObject(new String(data, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private List<JSONObject> metas() {
        List<JSONObject> out = new ArrayList<>();
        File[] dirs = chapters.listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (d.getName().endsWith(".tmp")) continue;
            JSONObject meta = meta(d);
            if (meta != null) out.add(meta);
        }
        return out;
    }

    private HttpURLConnection open(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(60000);
        if (!token.isEmpty()) c.setRequestProperty("X-Manga-Token", token);
        return c;
    }

    private byte[] fetch(String path) throws IOException {
        HttpURLConnection c = open(path);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                return all(in);
            }
        } finally {
            c.disconnect();
        }
    }

    private byte[] keep(String path) throws IOException {
        byte[] data = fetch(path);
        write(new File(shell, key(path)), data);
        return data;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String key(String s) {
        try {
            StringBuilder out = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8))) {
                out.append(String.format("%02x", b));
            }
            return out.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private static byte[] read(File f) throws IOException {
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            return all(in);
        }
    }

    private static void write(File f, byte[] data) throws IOException {
        File tmp = new File(f.getPath() + ".part");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        }
        if (!tmp.renameTo(f)) throw new IOException("Could not store " + f.getName());
    }

    private static void delete(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) delete(c);
        f.delete();
    }

    private static WebResourceResponse file(File f, String type) {
        try {
            return new WebResourceResponse(type, null, new FileInputStream(f));
        } catch (IOException e) {
            return null;
        }
    }

    private WebResourceResponse stored(String path, String type) {
        File f = new File(shell, key(path));
        return f.exists() ? file(f, type) : missing();
    }

    private static WebResourceResponse json(String body) {
        return new WebResourceResponse("application/json", "utf-8",
                new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
    }

    private static WebResourceResponse missing() {
        return new WebResourceResponse("application/json", "utf-8", 503, "Offline", new HashMap<>(),
                new ByteArrayInputStream("{\"error\":\"Not available offline.\"}".getBytes(StandardCharsets.UTF_8)));
    }
}
