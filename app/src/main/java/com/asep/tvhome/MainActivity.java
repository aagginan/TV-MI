package com.asep.tvhome;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;
import android.view.KeyEvent;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {

    /** true = tombol volume diurus aplikasi ini (animasi volume tampil, UI volume bawaan tidak).
     *  Kalau volume di TV tidak berubah (misalnya pakai soundbar HDMI-CEC), ganti ke false. */
    static final boolean CONSUME_VOLUME_KEYS = true;

    private WebView web;
    private AudioManager am;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        am = (AudioManager) getSystemService(AUDIO_SERVICE);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        web.addJavascriptInterface(new Bridge(), "TVBridge");
        web.setWebViewClient(new WebViewClient());
        web.loadUrl("file:///android_asset/index.html");
        web.requestFocus();
    }

    /** Jembatan JavaScript -> Android */
    class Bridge {
        @JavascriptInterface
        public void launch(final String pkgs) {
            runOnUiThread(new Runnable() { public void run() { doLaunch(pkgs); } });
        }

        @JavascriptInterface
        public void settings() {
            runOnUiThread(new Runnable() {
                public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception ignored) { }
                }
            });
        }

        /** Ambil data internet (cuaca, jadwal, klasemen) tanpa batasan CORS. Hasil dikirim balik ke JavaScript. */
        @JavascriptInterface
        public void get(final String url, final String id) {
            new Thread(new Runnable() {
                public void run() {
                    String result = "";
                    try {
                        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                        c.setConnectTimeout(8000);
                        c.setReadTimeout(12000);
                        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV) HomeTV/1.0");
                        if (c.getResponseCode() == 200) {
                            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                            StringBuilder sb = new StringBuilder();
                            String line;
                            while ((line = r.readLine()) != null) sb.append(line);
                            r.close();
                            result = sb.toString();
                        }
                        c.disconnect();
                    } catch (Exception ignored) { }
                    final String js = "window.__cb&&__cb(" + JSONObject.quote(id) + "," + JSONObject.quote(result) + ")";
                    runOnUiThread(new Runnable() { public void run() { web.evaluateJavascript(js, null); } });
                }
            }).start();
        }

        @JavascriptInterface
        public String apps() {
            return listApps();
        }
    }

    private void doLaunch(String pkgs) {
        PackageManager pm = getPackageManager();
        String[] list = pkgs.split(",");
        for (String p : list) {
            Intent i = pm.getLeanbackLaunchIntentForPackage(p);
            if (i == null) i = pm.getLaunchIntentForPackage(p);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            }
        }
        Toast.makeText(this, "Aplikasi belum terpasang: " + list[0], Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + list[0]))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) { }
    }

    private String listApps() {
        final PackageManager pm = getPackageManager();
        List<ResolveInfo> all = new ArrayList<ResolveInfo>();
        all.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0));
        all.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0));

        Set<String> seen = new HashSet<String>();
        List<ResolveInfo> uniq = new ArrayList<ResolveInfo>();
        for (ResolveInfo r : all) {
            String p = r.activityInfo.packageName;
            if (p.equals(getPackageName()) || !seen.add(p)) continue;
            uniq.add(r);
        }
        Collections.sort(uniq, new Comparator<ResolveInfo>() {
            public int compare(ResolveInfo a, ResolveInfo b) {
                return a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString());
            }
        });

        JSONArray arr = new JSONArray();
        for (ResolveInfo r : uniq) {
            try {
                JSONObject o = new JSONObject();
                o.put("n", r.loadLabel(pm).toString());
                o.put("p", r.activityInfo.packageName);
                o.put("i", iconToData(r.loadIcon(pm)));
                arr.put(o);
            } catch (Exception ignored) { }
        }
        return arr.toString();
    }

    private String iconToData(Drawable d) {
        int size = 96;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, size, size);
        d.draw(c);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    private void pushVolume() {
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        boolean mute = Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC);
        int pct = max > 0 ? cur * 100 / max : 0;
        web.evaluateJavascript("window.tvVol&&tvVol(" + pct + "," + mute + ")", null);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean isVol = k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE;
        if (isVol) {
            if (CONSUME_VOLUME_KEYS) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) {
                    int dir = k == KeyEvent.KEYCODE_VOLUME_UP ? AudioManager.ADJUST_RAISE
                            : k == KeyEvent.KEYCODE_VOLUME_DOWN ? AudioManager.ADJUST_LOWER
                            : AudioManager.ADJUST_TOGGLE_MUTE;
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0);
                    pushVolume();
                }
                return true;
            } else {
                boolean r = super.dispatchKeyEvent(e);
                if (e.getAction() == KeyEvent.ACTION_DOWN) {
                    handler.postDelayed(new Runnable() { public void run() { pushVolume(); } }, 120);
                }
                return r;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onBackPressed() {
        // di layar Home, Back tidak menutup aplikasi; cukup tutup panel / kembali ke dock
        web.evaluateJavascript("window.onBack&&onBack()", null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        web.evaluateJavascript("window.goHome&&goHome()", null); // tombol Home ditekan
    }
}
