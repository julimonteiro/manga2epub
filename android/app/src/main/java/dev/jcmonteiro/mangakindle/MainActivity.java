package dev.jcmonteiro.mangakindle;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thin shell around the manga-kindle web app that runs on the Mac.
 * On launch it probes the local addresses and the public (Cloudflare) one in parallel
 * and loads the app from whichever answers 200 first.
 */
public class MainActivity extends Activity {
    private static final String[] LOCAL_DEFAULTS = {
        "http://Julios-Mac-mini.local:8766",
        "http://192.168.15.3:8766",
    };
    private static final int PROBE_TIMEOUT_MS = 5000;

    private SharedPreferences prefs;
    private WebView web;
    private Offline offline;
    private boolean dialogOpen = false;
    private int generation = 0; // invalidates probes from an earlier attempt

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("app", MODE_PRIVATE);

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#111318"));
        setContentView(web);
        offline = new Offline(this);
        web.addJavascriptInterface(offline, "Offline");
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void keepScreenOn(boolean on) {
                runOnUiThread(() -> {
                    if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                });
            }
        }, "Phone");
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return "GET".equals(req.getMethod()) ? offline.answer(req.getUrl()) : null;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) onLoadFailed("Could not load the app.");
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest req, WebResourceResponse res) {
                if (req.isForMainFrame() && res.getStatusCode() == 401) {
                    onLoadFailed("The server rejected the access token.");
                }
            }
        });

        connect();
    }

    private String localUrl() { return prefs.getString("server", null); }
    private String remoteUrl() { return prefs.getString("remote", BuildConfig.REMOTE_URL); }
    private String token() { return prefs.getString("token", BuildConfig.TOKEN); }

    /** Probe every address at once; the first one that answers 200 on /api/ping serves the app. */
    private void connect() {
        final int gen = ++generation;
        List<String> candidates = new ArrayList<>();
        if (localUrl() != null) candidates.add(localUrl());
        else for (String u : LOCAL_DEFAULTS) candidates.add(u);
        final String remote = remoteUrl();
        if (remote != null && !remote.isEmpty()) candidates.add(remote);

        AtomicBoolean won = new AtomicBoolean(false);
        AtomicInteger pending = new AtomicInteger(candidates.size());
        for (String base : candidates) {
            new Thread(() -> {
                boolean ok = ping(base);
                if (ok && won.compareAndSet(false, true)) {
                    offline.use(base, token());
                    offline.flush(); // send what was read offline before the page asks for progress
                    runOnUiThread(() -> { if (gen == generation) open(base, base.equals(remote)); });
                } else if (!ok && pending.decrementAndGet() == 0 && !won.get()) {
                    runOnUiThread(() -> { if (gen == generation) openOffline(); });
                }
            }).start();
        }
    }

    private boolean ping(String base) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(base.replaceAll("/+$", "") + "/api/ping").openConnection();
            c.setConnectTimeout(PROBE_TIMEOUT_MS);
            c.setReadTimeout(PROBE_TIMEOUT_MS);
            if (!token().isEmpty()) c.setRequestProperty("X-Manga-Token", token());
            return c.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void open(String base, boolean isRemote) {
        if (isRemote && !token().isEmpty()) {
            // the web app authenticates with this cookie, so the token never appears in a URL
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setCookie(base, "mt=" + token() + "; Path=/; Max-Age=31536000; Secure; HttpOnly");
            cm.flush();
        }
        offline.offline = false;
        offline.use(base, token());
        offline.sync();
        prefs.edit().putString("last", base).apply();
        web.loadUrl(base);
    }

    /** Without the Mac, show the last copy of the app with the chapters saved on the phone. */
    private void openOffline() {
        String last = prefs.getString("last", null);
        if (last == null || !offline.hasShell()) {
            onLoadFailed("Can't reach your Mac, at home or over the internet.");
            return;
        }
        offline.offline = true;
        offline.use(last, token());
        web.loadUrl(last);
        Toast.makeText(this, "Offline: showing saved chapters", Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        if (offline.offline) connect(); // back in the app: the Mac may be reachable again
    }

    private void onLoadFailed(String reason) {
        if (dialogOpen) return;
        dialogOpen = true;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        EditText local = field("Home address (empty = automatic)", localUrl() == null ? "" : localUrl(), InputType.TYPE_TEXT_VARIATION_URI);
        EditText remote = field("Public address", remoteUrl(), InputType.TYPE_TEXT_VARIATION_URI);
        EditText token = field("Access token", token(), InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(local); box.addView(remote); box.addView(token);

        new AlertDialog.Builder(this)
            .setTitle("Connection")
            .setMessage(reason)
            .setView(box)
            .setCancelable(false)
            .setPositiveButton("Save & retry", (d, w) -> {
                dialogOpen = false;
                prefs.edit()
                    .putString("remote", normalize(remote.getText().toString()))
                    .putString("token", token.getText().toString().trim())
                    .apply();
                String l = normalize(local.getText().toString());
                if (l.isEmpty()) prefs.edit().remove("server").apply();
                else prefs.edit().putString("server", l).apply();
                connect();
            })
            .setNeutralButton("Retry", (d, w) -> { dialogOpen = false; connect(); })
            .setNegativeButton("Close", (d, w) -> finish())
            .show();
    }

    private EditText field(String hint, String value, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | type);
        e.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private String normalize(String url) {
        url = url.trim();
        if (url.isEmpty()) return "";
        return url.startsWith("http") ? url : "http://" + url;
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.appBack ? window.appBack() : false", handled -> {
            if ("true".equals(handled)) return;
            if (web.canGoBack()) web.goBack();
            else finish();
        });
    }
}
