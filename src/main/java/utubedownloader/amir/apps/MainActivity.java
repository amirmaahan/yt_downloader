package utubedownloader.amir.apps;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.*;
import android.webkit.*;
import android.widget.*;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

public class MainActivity extends Activity {
    private WebView ui, browser;
    private LinearLayout overlay;
    private boolean ready, updating, loaded;
    private boolean resumeBrowser;
    private LinearLayout floating;
    private android.widget.TextView floatText;
    private android.widget.ProgressBar floatBar;
    private final java.util.concurrent.ExecutorService thumbPool =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile boolean appBusy, appCancelled;
    private boolean appBrowserOpen;
    private android.widget.Button appClose;
    private String shared;
    private final ConcurrentHashMap<String, String> thumbs = new ConcurrentHashMap<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFFCC0000);
        FrameLayout root = new FrameLayout(this);
        ui = new WebView(this);
        ui.setBackgroundColor(0xFF0F0F0F);
        ui.getSettings().setJavaScriptEnabled(true);
        ui.getSettings().setDomStorageEnabled(true);
        ui.addJavascriptInterface(new Bridge(), "App");
        ui.setWebViewClient(new WebViewClient() {
            public void onPageFinished(WebView v, String u) { loaded = true; refresh(); }
        });
        root.addView(ui);

        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setBackgroundColor(0xFFFFFFFF);
        browser = new WebView(this);
        browser.getSettings().setJavaScriptEnabled(true);
        browser.getSettings().setDomStorageEnabled(true);
        browser.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String u) { v.evaluateJavascript(VIDEO_BUTTONS, null); }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String u) {
                if (!u.startsWith("ytdl://")) return false;
                if (!ready || updating) {
                    Toast.makeText(MainActivity.this, "کمی صبر کنید.", Toast.LENGTH_SHORT).show();
                } else {
                    start(android.net.Uri.parse(u).getQueryParameter("u"));
                    Toast.makeText(MainActivity.this, "به دانلودها اضافه شد", Toast.LENGTH_SHORT).show();
                }
                return true;
            }
        });
        // دانلود فایل‌هایی مثل APK که از صفحات داخل مرورگر داخلی (مثلاً سایت برنامه‌های دیگر) لمس می‌شوند
        browser.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            try {
                String filename = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimetype);
                android.app.DownloadManager.Request request = new android.app.DownloadManager.Request(Uri.parse(url));
                request.addRequestHeader("User-Agent", userAgent);
                request.addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url));
                request.addRequestHeader("Referer", url);
                request.setMimeType(mimetype != null && !mimetype.isEmpty() ? mimetype : "application/vnd.android.package-archive");
                request.setTitle(filename);
                request.setDescription("در حال دانلود…");
                request.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename);
                request.allowScanningByMediaScanner();
                ((android.app.DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(request);
                Toast.makeText(MainActivity.this, "دانلود آغاز شد؛ پس از اتمام از اعلان یا Downloads آن را باز کنید.", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(MainActivity.this, "دانلود نشد. انترنت را بررسی کنید.", Toast.LENGTH_SHORT).show();
            }
        });
        FrameLayout page = new FrameLayout(this);
        page.addView(browser, new FrameLayout.LayoutParams(-1, -1));
        appClose = new android.widget.Button(this);
        appClose.setText("✕");
        appClose.setTextColor(0xFFFFFFFF);
        appClose.setBackgroundColor(0xCCCC0000);
        appClose.setVisibility(8);
        appClose.setOnClickListener(v -> closeAppBrowser());
        int closeSize = (int) (42 * getResources().getDisplayMetrics().density);
        int closeMargin = (int) (14 * getResources().getDisplayMetrics().density);
        FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(closeSize, closeSize);
        closeParams.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
        closeParams.topMargin = closeMargin;
        closeParams.rightMargin = closeMargin;
        page.addView(appClose, closeParams);
        page.addView(floatingBar(), new FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM));
        overlay.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
        overlay.setVisibility(8);
        root.addView(overlay);
        setContentView(root);

        read(getIntent());
        ui.loadUrl("file:///android_asset/index.html");

        if (Build.VERSION.SDK_INT <= 29)
            requestPermissions(new String[]{"android.permission.WRITE_EXTERNAL_STORAGE"}, 1);
        else if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        DownloadService.listener = this::render;

        new Thread(() -> {
            try {
                YoutubeDL.getInstance().init(getApplicationContext());
                com.yausername.ffmpeg.FFmpeg.getInstance().init(getApplicationContext());
                runOnUiThread(() -> { ready = true; say("آماده است."); refresh(); });
            } catch (Exception e) {
                say("خطا در آماده‌سازی: " + e.getMessage());
            }
        }).start();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        read(intent);
        resumeBrowser = false;
        overlay.setVisibility(8);
        js("tab(0)");
        refresh();
    }

    @Override
    public void onBackPressed() {
        if (overlay.getVisibility() == 0) {
            if (appBrowserOpen) {
                if (browser.canGoBack()) browser.goBack();
                else closeAppBrowser();
                return;
            }
            if (browser.canGoBack()) browser.goBack();
            else js("goBack()");
            return;
        }
        // اول در HTML یک قدم عقب برو؛ در صفحهٔ اصلی برنامه بسته نمی‌شود و به پس‌زمینه می‌رود
        ui.evaluateJavascript("window.goBack?goBack():false", handled -> {
            if (!"true".equals(handled)) moveTaskToBack(true);
        });
    }

    private void read(Intent intent) {
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) return;
        for (String part : text.split("\\s+"))
            if (part.startsWith("https://")) shared = part;
    }

    private void refresh() {
        if (!loaded) return;
        js("dl.disabled=" + !ready);
        if (ready) js("msg.textContent='آماده است.'");
        if (ready && shared != null) {
            js("setUrl(" + JSONObject.quote(shared) + ")");
            shared = null;
        }
        pasteCopied();
        render();
    }

    private String lastCopied;

    // پیوند کپی‌شدهٔ یوتیوب را در کادر خالی قرار می‌دهد
    private void pasteCopied() {
        if (!loaded) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        String text = String.valueOf(clip.getItemAt(0).coerceToText(this)).trim();
        if (text.equals(lastCopied) || !text.matches("https://((www|m|music)\\.)?(youtube\\.com/(watch\\?|shorts/|live/)|youtu\\.be/)\\S+")) return;
        lastCopied = text;
        js("if(!url.value) setUrl(" + JSONObject.quote(text) + ")");
    }

    // از اندروید ۱۰ کلیپ‌بورد فقط وقتی برنامه روی صفحه است خوانده می‌شود
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) pasteCopied();
    }

    // نوار شناور دانلود روی مرورگر داخلی
    private LinearLayout floatingBar() {
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        floating = new LinearLayout(this);
        floating.setOrientation(LinearLayout.VERTICAL);
        floating.setBackgroundColor(0xF21F1F1F);
        floating.setPadding(pad, pad, pad, pad);
        floatText = new android.widget.TextView(this);
        floatText.setTextColor(0xFFFFFFFF);
        floatBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        android.widget.Button stop = new android.widget.Button(this);
        stop.setText("لغو");
        stop.setOnClickListener(v -> DownloadService.cancel());
        floating.addView(floatText);
        floating.addView(floatBar, new LinearLayout.LayoutParams(-1, -2));
        floating.addView(stop, new LinearLayout.LayoutParams(-2, -2));
        floating.setVisibility(8);
        return floating;
    }

    // باز کردن یک پیوند (مثلاً صفحهٔ برنامه‌های دیگر) در مرورگر داخلی برنامه
    private void openAppBrowser(String url) {
        runOnUiThread(() -> {
            appBrowserOpen = true;
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) overlay.getLayoutParams();
            params.bottomMargin = 0;
            overlay.setLayoutParams(params);
            appClose.setVisibility(0);
            browser.loadUrl(url);
            overlay.setVisibility(0);
        });
    }

    private void closeAppBrowser() {
        appBrowserOpen = false;
        appClose.setVisibility(8);
        overlay.setVisibility(8);
    }

    private final Runnable hideFloating = () -> floating.setVisibility(8);

    private void showProgress() {
        floatText.setText(DownloadService.message);
        floatBar.setProgress((int) DownloadService.progress);
        if (DownloadService.running) {
            floating.removeCallbacks(hideFloating);
            floating.setVisibility(0);
        } else if (floating.getVisibility() == 0) {
            floating.removeCallbacks(hideFloating);
            floating.postDelayed(hideFloating, 3000);
        }
    }

    private void render() {
        runOnUiThread(() -> {
            showProgress();
            if (loaded) js("window.svc&&svc(" + DownloadService.running + "," + DownloadService.progress
                    + "," + JSONObject.quote(DownloadService.message) + "," + DownloadService.waiting() + ")");
        });
    }

    @Override
    protected void onDestroy() {
        DownloadService.listener = null;
        thumbPool.shutdownNow();
        super.onDestroy();
    }

    private void js(String code) {
        runOnUiThread(() -> ui.evaluateJavascript(code, null));
    }

    private void say(String text) {
        js("msg.textContent=" + JSONObject.quote(text));
    }

    private File folder() {
        return DownloadService.folder();
    }

    private void start(String url) { start(url, false); }

    private void start(String url, boolean audio) {
        if (!ready || updating) { say("کمی صبر کنید."); return; }
        if (url == null || !url.matches("https://((www|m|music)\\.)?(youtube\\.com/(watch\\?|shorts/|live/)|youtu\\.be/)\\S+")) {
            say("لینک درست یوتیوب را وارد کنید.");
            return;
        }
        DownloadService.add(this, url, audio);
        js("setUrl('')");
    }

    // دکمهٔ دانلود روی هر ویدیو در مرورگر داخلی
    private static final String VIDEO_BUTTONS = "(function(){ if(window.__ydl) return; window.__ydl=true; var b=document.createElement('button'); b.textContent='⬇ دانلود'; b.style.cssText='position:fixed;right:12px;bottom:90px;z-index:2147483647;border:0;border-radius:22px;padding:12px 18px;background:#c00;color:#fff;font-weight:bold'; b.onclick=function(){ location.href='ytdl://get?u='+encodeURIComponent(location.href); }; setInterval(function(){ if(!b.isConnected) document.body.appendChild(b); b.style.display=(location.pathname==='/watch'||location.pathname.indexOf('/shorts/')===0)?'block':'none'; },500); })();";

    private static final String ADS = "https://parmisstore.pages.dev/";

    private File adsDir() {
        File dir = new File(getFilesDir(), "ads");
        dir.mkdirs();
        return dir;
    }

    private static final String ADS_API = "https://parmis-api.parmis-afg.workers.dev/products";
    private static final java.util.regex.Pattern BAD = java.util.regex.Pattern.compile("اعتیاد");
    private static final java.util.regex.Pattern ADULT = java.util.regex.Pattern.compile(
            "زناشویی|لباس خواب|کاندو?م|تاخیری|تأخیری|جنسی|(^|\\s)(آلت|واژن)|وا\\.ژ|سینه|باسن|شورت|سوتین|تنگ کننده|بیکنی|نواحی خصوصی");

    private synchronized void syncAds() {
        try {
            File temp = new File(adsDir(), "api.tmp");
            save(ADS_API, temp);
            JSONArray products = new JSONObject(new String(bytes(temp), "UTF-8")).getJSONArray("products");
            temp.delete();
            JSONArray ready = new JSONArray();
            for (int i = 0; i < products.length(); i++) {
                try {
                    JSONObject p = products.getJSONObject(i);
                    Object active = p.opt("is_active");
                    if (Boolean.FALSE.equals(active) || Integer.valueOf(0).equals(active)) continue;
                    String title = p.optString("name").trim();
                    String all = title + " " + p.optString("category") + p.optString("categories");
                    String path = imagePath(p);
                    if (title.isEmpty() || path.isEmpty() || BAD.matcher(all).find()) continue;
                    String address = new java.net.URL(new java.net.URL(ADS), path).toString().replace(" ", "%20");
                    String name = "img" + Integer.toHexString(address.hashCode());
                    File image = new File(adsDir(), name);
                    if (!image.exists()) {
                        File part = new File(adsDir(), name + ".tmp");
                        save(address, part);
                        part.renameTo(image);
                    }
                    ready.put(new JSONObject().put("title", title)
                            .put("desc", p.isNull("description") ? "" : p.optString("description").trim())
                            .put("image", name).put("url", address).put("adult", ADULT.matcher(all).find()));
                    // تبلیغ‌ها منتظر پایان همهٔ دانلودها نمی‌مانند
                    if (ready.length() == 10 && !new File(adsDir(), "ads.json").exists()) publishAds(ready);
                } catch (Exception ignored) { }
            }
            if (ready.length() > 0) {
                publishAds(ready);
                removeOldImages(ready);
            }
        } catch (Exception ignored) {
            // بدون انترنت، تبلیغ‌های ذخیره‌شدهٔ قبلی می‌مانند
        }
    }

    // تصویر محصولاتی که دیگر در فهرست نیستند پاک می‌شود
    private void removeOldImages(JSONArray list) {
        java.util.HashSet<String> keep = new java.util.HashSet<>();
        for (int i = 0; i < list.length(); i++) keep.add(list.optJSONObject(i).optString("image"));
        File[] files = adsDir().listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().startsWith("img") && !keep.contains(f.getName())) f.delete();
        }
    }

    private void publishAds(JSONArray list) throws Exception {
        File file = new File(adsDir(), "ads.json");
        // در اولین دانلود زود نشان داده می‌شود؛ فهرست کامل قبلی با فهرست ناقص عوض نمی‌شود
        try (java.io.OutputStream out = new java.io.FileOutputStream(file)) {
            out.write(list.toString().getBytes("UTF-8"));
        }
        js("window.adsReady&&adsReady()");
    }

    private static String imagePath(JSONObject p) throws org.json.JSONException {
        for (String key : new String[]{"image_urls", "images", "image_url", "imageUrl", "image"}) {
            Object value = p.opt(key);
            if (value instanceof String && ((String) value).trim().startsWith("["))
                value = new JSONArray((String) value);
            if (value instanceof JSONArray) value = ((JSONArray) value).opt(0);
            if (value instanceof String && !((String) value).isEmpty()) return (String) value;
        }
        return "";
    }

    private static void copy(java.io.InputStream in, java.io.OutputStream out) throws java.io.IOException {
        byte[] buffer = new byte[16384];
        int n;
        while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
    }

    private static byte[] bytes(File file) throws java.io.IOException {
        try (java.io.InputStream in = new java.io.FileInputStream(file)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            copy(in, out);
            return out.toByteArray();
        }
    }

    private void save(String address, File target) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(address).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        try {
            String type = c.getContentType();
            if (c.getResponseCode() != 200 || (type != null && type.startsWith("text/html")))
                throw new java.io.IOException("not found");
            try (java.io.InputStream in = c.getInputStream();
                 java.io.OutputStream out = new java.io.FileOutputStream(target)) {
                copy(in, out);
            }
        } finally {
            c.disconnect();
        }
    }

    private void downloadApk(String id) {
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        dir.mkdirs();
        File target = new File(dir, id + ".apk");
        for (int i = 1; target.exists(); i++) target = new File(dir, id + "-" + i + ".apk");
        java.net.HttpURLConnection c = null;
        boolean ok = false, created = false;
        try {
            c = (java.net.HttpURLConnection)
                    new java.net.URL("https://amirapps.pages.dev/" + id + ".apk").openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            String type = c.getContentType();
            if (c.getResponseCode() != 200 || (type != null && type.startsWith("text/html")))
                throw new java.io.IOException("not an apk");
            long total = c.getContentLengthLong(), done = 0, shown = 0;
            try (java.io.InputStream in = c.getInputStream();
                 java.io.OutputStream out = new java.io.FileOutputStream(target)) {
                created = true;
                byte[] buffer = new byte[32768];
                int n;
                while (!appCancelled && (n = in.read(buffer)) != -1) {
                    out.write(buffer, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - shown > 300) {
                        shown = now;
                        js("appProg(" + done + "," + total + ")");
                    }
                }
            }
            ok = !appCancelled && (total < 0 || done == total);
            if (ok) {
                js("appProg(" + done + "," + done + ")");
                MediaScannerConnection.scanFile(this, new String[]{target.getPath()}, null, null);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        if (!ok && created) target.delete();
        appBusy = false;
        js("appEnd('" + (ok ? "ok" : appCancelled ? "cancel" : "error") + "',"
                + JSONObject.quote(target.getName()) + ")");
    }

    private class Bridge {
        @JavascriptInterface
        public String icon() {
            android.graphics.drawable.Drawable d = getApplicationInfo().loadIcon(getPackageManager());
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                    256, 256, android.graphics.Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, 256, 256);
            d.draw(new android.graphics.Canvas(bitmap));
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            return "data:image/png;base64," + android.util.Base64.encodeToString(
                    out.toByteArray(), android.util.Base64.NO_WRAP);
        }

        @JavascriptInterface
        public void adsSync() {
            new Thread(() -> syncAds()).start();
        }

        @JavascriptInterface
        public String ads() {
            try {
                return new String(bytes(new File(adsDir(), "ads.json")), "UTF-8");
            } catch (Exception e) {
                return "[]";
            }
        }

        @JavascriptInterface
        public String adImage(String name) {
            try {
                File f = new File(adsDir(), new File(name).getName());
                return "data:image/*;base64," + android.util.Base64.encodeToString(
                        bytes(f), android.util.Base64.NO_WRAP);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void paste() {
            runOnUiThread(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0)
                    js("setUrl(" + JSONObject.quote(
                            clip.getItemAt(0).coerceToText(MainActivity.this).toString()) + ")");
            });
        }

        @JavascriptInterface
        public void download(String url) {
            runOnUiThread(() -> start(url.trim()));
        }

        @JavascriptInterface
        public void audio(String url) {
            runOnUiThread(() -> start(url.trim(), true));
        }

        @JavascriptInterface
        public void quality(String q) {
            getSharedPreferences("yt", MODE_PRIVATE).edit().putString("q", q).apply();
        }

        @JavascriptInterface
        public void adShown() {
            runOnUiThread(() -> {
                if (overlay.getVisibility() != 0) return;
                resumeBrowser = true;
                overlay.setVisibility(8);
            });
        }

        @JavascriptInterface
        public void adClosed() {
            runOnUiThread(() -> {
                if (resumeBrowser) overlay.setVisibility(0);
                resumeBrowser = false;
            });
        }

        @JavascriptInterface
        public void cancel() {
            DownloadService.cancel();
        }

        @JavascriptInterface
        public void copy(String text) {
            runOnUiThread(() -> {
                ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                        .setPrimaryClip(ClipData.newPlainText("link", text));
                if (Build.VERSION.SDK_INT < 33)
                    Toast.makeText(MainActivity.this, "پیوند کپی شد", Toast.LENGTH_SHORT).show();
            });
        }

        @JavascriptInterface
        public void clearHistory() {
            getSharedPreferences("history", MODE_PRIVATE).edit().clear().apply();
        }

        @JavascriptInterface
        public String history() {
            return getSharedPreferences("history", MODE_PRIVATE).getString("list", "[]");
        }

        @JavascriptInterface
        public void logout() {
            runOnUiThread(() -> {
                CookieManager.getInstance().removeAllCookies(null);
                CookieManager.getInstance().flush();
                browser.loadUrl("https://m.youtube.com/");
                Toast.makeText(MainActivity.this, "از حساب خارج شدید", Toast.LENGTH_SHORT).show();
            });
        }

        @JavascriptInterface
        public void appDownload(String id) {
            if (!id.matches("[a-z0-9_-]+")) return;
            if (appBusy) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "یک دانلود در جریان است", Toast.LENGTH_SHORT).show());
                return;
            }
            appBusy = true;
            appCancelled = false;
            new Thread(() -> downloadApk(id)).start();
        }

        @JavascriptInterface
        public void appCancel() {
            appCancelled = true;
        }

        @JavascriptInterface
        public void showDownloads() {
            view(new Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS));
        }

        @JavascriptInterface
        public void browse(int navHeight) {
            runOnUiThread(() -> {
                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) overlay.getLayoutParams();
                params.bottomMargin = navHeight;
                overlay.setLayoutParams(params);
                if (browser.getUrl() == null) browser.loadUrl("https://m.youtube.com/");
                overlay.setVisibility(0);
            });
        }

        @JavascriptInterface
        public void hideBrowser() {
            runOnUiThread(() -> {
                appBrowserOpen = false;
                appClose.setVisibility(8);
                overlay.setVisibility(8);
            });
        }

        // باز کردن پیوند برنامه‌های دیگر (مثل اینستا دانلودر، حسابدار جیبی) در مرورگر داخلی
        @JavascriptInterface
        public void openUrl(String url) {
            if (url == null || !url.startsWith("https://")) return;
            openAppBrowser(url);
        }

        @JavascriptInterface
        public String files() {
            JSONArray list = new JSONArray();
            File[] all = folder().listFiles();
            if (all != null) {
                // جدیدترین‌ها اول
                Arrays.sort(all, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                for (File f : all) {
                    String n = f.getName();
                    if (n.endsWith(".part") || n.endsWith(".ytdl")) continue;
                    String key = n + ":" + f.length();
                    String img = thumbs.get(key);
                    if (img == null) {
                        img = "";
                        thumbPool.execute(() -> {
                            String made = thumb(f);
                            thumbs.put(key, made);
                            js("thumb(" + JSONObject.quote(n) + "," + JSONObject.quote(made) + ")");
                        });
                    }
                    try {
                        list.put(new JSONObject().put("name", n).put("img", img));
                    } catch (org.json.JSONException ignored) { }
                }
            }
            return list.toString();
        }

        @JavascriptInterface
        public void open(String name) {
            withUri(name, uri -> view(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, type(name))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)));
        }

        @JavascriptInterface
        public void shareFile(String name) {
            withUri(name, uri -> {
                Intent send = new Intent(Intent.ACTION_SEND)
                        .setType(type(name))
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                send.setClipData(ClipData.newRawUri("video", uri));
                view(Intent.createChooser(send, null));
            });
        }

        @JavascriptInterface
        public void remove(String name, boolean pashto) {
            runOnUiThread(() -> new AlertDialog.Builder(MainActivity.this)
                    .setMessage(pashto ? "دا ویډیو ړنګه شي؟" : "این ویدیو حذف شود؟")
                    .setPositiveButton(pashto ? "ړنګول" : "حذف", (d, w) -> {
                        File file = new File(folder(), name);
                        if (file.delete()) {
                            MediaScannerConnection.scanFile(MainActivity.this,
                                    new String[]{file.getPath()}, null, null);
                            js("tab(2)");
                        } else {
                            Toast.makeText(MainActivity.this,
                                    pashto ? "ړنګ نه شو" : "حذف نشد", Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton(pashto ? "لغوه" : "لغو", null)
                    .show());
        }

        @JavascriptInterface
        public void update() {
            runOnUiThread(() -> {
                if (!ready || updating || DownloadService.running) {
                    js("upd.textContent='کمی صبر کنید.'");
                    return;
                }
                updating = true;
                js("dl.disabled=true");
                new Thread(() -> {
                    String result;
                    try {
                        YoutubeDL.getInstance().updateYoutubeDL(getApplicationContext(),
                                YoutubeDL.UpdateChannel._STABLE);
                        result = "موتور دانلود به‌روز است ✓";
                    } catch (Exception e) {
                        result = "به‌روزرسانی نشد. انترنت را بررسی کنید.";
                    }
                    String text = result;
                    runOnUiThread(() -> {
                        updating = false;
                        js("dl.disabled=false;upd.textContent=" + JSONObject.quote(text));
                    });
                }).start();
            });
        }

        @JavascriptInterface
        public void share(String url) {
            view(Intent.createChooser(new Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "یوتیوب دانلودر\n" + url), "اشتراک‌گذاری"));
        }

        @JavascriptInterface
        public void link(String url) {
            view(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        }
    }

    private static String type(String name) {
        return name.contains("_audio.") ? "audio/*" : "video/*";
    }

    private interface UriAction {
        void run(Uri uri);
    }

    private void withUri(String name, UriAction action) {
        String path = new File(folder(), name).getPath();
        MediaScannerConnection.scanFile(this, new String[]{path}, null, (p, uri) -> {
            if (uri != null) action.run(uri);
        });
    }

    private String thumb(File file) {
        android.media.MediaMetadataRetriever reader = new android.media.MediaMetadataRetriever();
        try {
            reader.setDataSource(file.getPath());
            android.graphics.Bitmap frame = reader.getFrameAtTime(1000000);
            android.graphics.Bitmap small = android.media.ThumbnailUtils.extractThumbnail(frame, 160, 160);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out);
            return "data:image/jpeg;base64," + android.util.Base64.encodeToString(
                    out.toByteArray(), android.util.Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        } finally {
            try { reader.release(); } catch (Exception ignored) { }
        }
    }

    private void view(Intent intent) {
        runOnUiThread(() -> {
            try {
                startActivity(intent);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, "برنامه‌ای برای باز کردن پیدا نشد", Toast.LENGTH_SHORT).show();
            }
        });
    }
}
