package utubedownloader.amir.apps;

import android.app.*;
import android.content.*;
import android.media.MediaScannerConnection;
import android.os.*;
import android.webkit.CookieManager;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import org.json.*;
import java.io.*;
import java.util.ArrayDeque;

public class DownloadService extends Service {
    private static final ArrayDeque<String[]> queue = new ArrayDeque<>();
    static volatile boolean running, cancelled;
    static volatile int progress;
    static volatile String message = "";
    static volatile Runnable listener;
    private volatile int lastStart;
    private long notified;

    static void add(Context c, String url, boolean audio) {
        synchronized (queue) { queue.add(new String[]{url, audio ? "1" : ""}); }
        Intent i = new Intent(c, DownloadService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        changed();
    }

    static int waiting() { synchronized (queue) { return queue.size(); } }

    static void cancel() {
        cancelled = true;
        YoutubeDL.getInstance().destroyProcessById("download");
    }

    static File folder() {
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "YouTubeDownloader");
        dir.mkdirs();
        return dir;
    }

    private static void changed() {
        Runnable r = listener;
        if (r != null) r.run();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastStart = startId;
        if (intent != null && "cancel".equals(intent.getAction())) {
            if (running) cancel();
            else stopSelf(startId);
            return START_NOT_STICKY;
        }
        startForeground(1, note("در حال دانلود…", 0));
        synchronized (queue) {
            if (!running) {
                running = true;
                new Thread(this::work).start();
            }
        }
        return START_NOT_STICKY;
    }

    private Notification note(String text, int p) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("dl", "دانلودها", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, "dl");
        } else b = new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(text)
                .setProgress(100, p, false).setOnlyAlertOnce(true)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "لغو",
                        PendingIntent.getService(this, 1,
                                new Intent(this, DownloadService.class).setAction("cancel"),
                                PendingIntent.FLAG_IMMUTABLE))
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE))
                .build();
    }

    private void work() {
        while (true) {
            String[] job;
            synchronized (queue) {
                job = queue.poll();
                if (job == null) {
                    running = false;
                    stopForeground(true);
                    stopSelf(lastStart);
                    break;
                }
            }
            cancelled = false;
            progress = 0;
            message = "در حال دانلود…";
            changed();
            boolean audio = !job[1].isEmpty();
            try {
                YoutubeDL.getInstance().init(getApplicationContext());
                com.yausername.ffmpeg.FFmpeg.getInstance().init(getApplicationContext());
                try {
                    fetch(job[0], audio);
                } catch (Exception first) {
                    // موتور حداکثر روزی یک بار، پس از دانلود ناموفق، به‌روز می‌شود
                    SharedPreferences prefs = getSharedPreferences("engine", MODE_PRIVATE);
                    long now = System.currentTimeMillis();
                    if (cancelled || now - prefs.getLong("lastUpdate", 0) <= 86400000L) throw first;
                    YoutubeDL.getInstance().updateYoutubeDL(getApplicationContext(),
                            YoutubeDL.UpdateChannel._STABLE);
                    prefs.edit().putLong("lastUpdate", now).apply();
                    fetch(job[0], audio);
                }
                File[] files = folder().listFiles();
                if (files != null)
                    for (File f : files)
                        MediaScannerConnection.scanFile(this, new String[]{f.getPath()}, null, null);
                message = "ذخیره شد ✓";
            } catch (Exception e) {
                message = cancelled ? "دانلود لغو شد" : friendly(String.valueOf(e.getMessage()), audio);
                File[] files = folder().listFiles();
                if (files != null)
                    for (File f : files)
                        if (f.getName().endsWith(".part") || f.getName().endsWith(".ytdl")) f.delete();
            }
            remember(job[0], audio, message);
            changed();
        }
        changed();
    }

    private static String friendly(String error, boolean audio) {
        String e = error.toLowerCase(java.util.Locale.US);
        if (e.contains("login") || e.contains("private") || e.contains("cookies"))
            return "این پست به ورود با حساب نیاز دارد.";
        if (e.contains("rate-limit") || e.contains("429"))
            return "یوتیوب محدودیت گذاشته است. بعداً دوباره امتحان کنید.";
        if (e.contains("resolve") || e.contains("timed out") || e.contains("network"))
            return "انترنت را بررسی کنید.";
        if (e.contains("no space")) return "حافظهٔ گوشی پر است.";
        if (audio && e.contains("format is not available")) return "صدای جداگانه برای این ویدیو پیدا نشد.";
        return "دانلود نشد. پیوند را بررسی کنید.";
    }

    private void fetch(String url, boolean audio) throws Exception {
        if (cancelled) throw new Exception("cancelled");
        YoutubeDLRequest request = new YoutubeDLRequest(url);
        request.addOption("-o", folder().getAbsolutePath() + "/%(title).40s_%(id)s"
                + (audio ? "_audio" : "") + ".%(ext)s");
        String q = getSharedPreferences("yt", MODE_PRIVATE).getString("q", "720");
        request.addOption("-f", audio ? "ba[ext=m4a]/ba"
                : "bv*[height<=" + q + "][ext=mp4]+ba[ext=m4a]/b[height<=" + q + "][ext=mp4]/b[height<=" + q + "]/b");
        if (!audio) request.addOption("--merge-output-format", "mp4");
        request.addOption("--no-playlist");
        request.addOption("--no-mtime");
        // کوکی حسابی که کاربر در مرورگر داخلی با آن وارد شده است
        File jar = new File(getCacheDir(), "cookies.txt");
        String cookies = CookieManager.getInstance().getCookie("https://www.youtube.com/");
        try {
            if (cookies != null && cookies.contains("sessionid=")) {
                try (PrintWriter out = new PrintWriter(jar, "UTF-8")) {
                    out.print("# Netscape HTTP Cookie File\n");
                    for (String c : cookies.split("; ")) {
                        String[] p = c.split("=", 2);
                        if (p.length == 2)
                            out.print(".youtube.com\tTRUE\t/\tTRUE\t2147483647\t" + p[0] + "\t" + p[1] + "\n");
                    }
                }
                request.addOption("--cookies", jar.getAbsolutePath());
            }
            YoutubeDL.getInstance().execute(request, "download", (p, eta, line) -> {
                if (cancelled) YoutubeDL.getInstance().destroyProcessById("download");
                progress = Math.max(0, p.intValue());
                long now = System.currentTimeMillis();
                if (now - notified > 1000) {
                    notified = now;
                    getSystemService(NotificationManager.class).notify(1, note("در حال دانلود…", progress));
                }
                changed();
                return kotlin.Unit.INSTANCE;
            });
        } finally {
            jar.delete();
        }
    }

    private void remember(String url, boolean audio, String status) {
        SharedPreferences prefs = getSharedPreferences("history", MODE_PRIVATE);
        try {
            JSONArray old = new JSONArray(prefs.getString("list", "[]")), list = new JSONArray();
            list.put(new JSONObject().put("url", url).put("audio", audio).put("status", status));
            for (int i = 0; i < old.length() && i < 49; i++) list.put(old.get(i));
            prefs.edit().putString("list", list.toString()).apply();
        } catch (JSONException ignored) { }
    }
}
