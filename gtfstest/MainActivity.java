package io.github.jcool_j.pocketil.gtfstest;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * On-device benchmark for the "download the official GTFS and process it locally" design.
 * Downloads https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip into the app's
 * private external files dir, then streams stop_times.txt out of the zip, parses every row,
 * interns trip and stop ids, builds a per-stop index and writes a compact delta+varint pack.
 * Every phase is timed and peak heap is sampled. Nothing is uploaded anywhere.
 */
public class MainActivity extends Activity {

    private static final String FEED_URL =
            "https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip";
    private static final String UA = "PocketIL-TransitTest/1.0 (Android)";

    private TextView statusView;
    private TextView resultsView;
    private Button startButton;
    private Button shareButton;
    private Button cleanButton;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean running = false;
    private volatile boolean cancelRequested = false;
    private volatile String resultsText = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("בדיקת נתוני תחבורה\nPocketIL Transit Test");
        title.setTextSize(20f);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView explain = new TextView(this);
        explain.setText("\nהבדיקה מורידה את קובץ הנתונים הרשמי של משרד התחבורה (GTFS), "
                + "מעבדת אותו כאן במכשיר ומודדת כמה זמן ומקום זה דורש.\n"
                + "הקובץ נשמר רק בתיקייה הפרטית של האפליקציה, ושום דבר לא נשלח לשום מקום.\n"
                + "כדאי להשאיר את המסך דלוק ואת האפליקציה פתוחה עד לסיום.\n");
        explain.setTextSize(14f);
        root.addView(explain);

        startButton = new Button(this);
        startButton.setText("התחל בדיקה");
        startButton.setOnClickListener(v -> startBenchmark());
        root.addView(startButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        statusView = new TextView(this);
        statusView.setTextSize(14f);
        statusView.setPadding(0, dp(12), 0, dp(12));
        statusView.setTextIsSelectable(true);
        root.addView(statusView);

        resultsView = new TextView(this);
        resultsView.setTextSize(13f);
        resultsView.setTextIsSelectable(true);
        resultsView.setTypeface(android.graphics.Typeface.MONOSPACE);
        root.addView(resultsView);

        shareButton = new Button(this);
        shareButton.setText("שיתוף התוצאות");
        shareButton.setEnabled(false);
        shareButton.setOnClickListener(v -> shareResults());
        root.addView(shareButton);

        cleanButton = new Button(this);
        cleanButton.setText("מחיקת הקבצים שהורדו");
        cleanButton.setOnClickListener(v -> cleanFiles());
        root.addView(cleanButton);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void setStatus(final String s) {
        ui.post(() -> statusView.setText(s));
    }

    private void appendResults(final String s) {
        resultsText = s;
        ui.post(() -> {
            resultsView.setText(s);
            shareButton.setEnabled(true);
        });
    }

    private void startBenchmark() {
        if (running) {
            cancelRequested = true;
            setStatus("מבטל...");
            return;
        }
        running = true;
        cancelRequested = false;
        resultsText = "";
        startButton.setText("ביטול");
        resultsView.setText("");
        shareButton.setEnabled(false);
        setStatus("מתחיל...");
        new Thread(this::runBenchmark, "gtfs-bench").start();
    }

    private void shareResults() {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "PocketIL Transit Test results");
        i.putExtra(Intent.EXTRA_TEXT, resultsText);
        startActivity(Intent.createChooser(i, "שיתוף התוצאות"));
    }

    private File dataDir() {
        File d = getExternalFilesDir(null);
        if (d == null) d = getFilesDir();
        return d;
    }

    private void cleanFiles() {
        File d = dataDir();
        long freed = 0;
        for (String n : new String[]{"israel-public-transportation.zip", "transit_pack.bin"}) {
            File f = new File(d, n);
            if (f.exists()) {
                freed += f.length();
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
        setStatus(String.format(Locale.US, "נמחקו %.1f MB", freed / 1048576.0));
    }

    private static long freeBytes(File dir) {
        try {
            StatFs s = new StatFs(dir.getAbsolutePath());
            return s.getAvailableBytes();
        } catch (Throwable t) {
            return -1;
        }
    }

    private void runBenchmark() {
        StringBuilder out = new StringBuilder();
        File dir = dataDir();
        File zip = new File(dir, "israel-public-transportation.zip");
        File pack = new File(dir, "transit_pack.bin");
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            int memClass = am.getMemoryClass();
            int largeClass = am.getLargeMemoryClass();
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);

            out.append("מכשיר: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
            out.append("אנדרואיד: ").append(Build.VERSION.RELEASE)
                    .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
            out.append("ליבות: ").append(Runtime.getRuntime().availableProcessors()).append('\n');
            out.append(String.format(Locale.US, "RAM כולל: %.1f GB%n", mi.totalMem / 1073741824.0));
            out.append("מכסת זיכרון לאפליקציה: ").append(memClass).append("MB")
                    .append(" (largeHeap ").append(largeClass).append("MB)\n");
            out.append(String.format(Locale.US, "מקסימום heap בפועל: %.0f MB%n",
                    Runtime.getRuntime().maxMemory() / 1048576.0));
            out.append(String.format(Locale.US, "מקום פנוי לפני: %.0f MB%n", freeBytes(dir) / 1048576.0));
            out.append("תיקייה: ").append(dir.getAbsolutePath()).append("\n\n");
            appendResults(out.toString());

            // ---------- 1. download ----------
            setStatus("מוריד את הקובץ הרשמי...");
            long t0 = System.nanoTime();
            long bytes = download(zip, t0);
            double dlSec = (System.nanoTime() - t0) / 1e9;
            if (cancelRequested) throw new IllegalStateException("בוטל");
            out.append(String.format(Locale.US,
                    "הורדה: %.1f MB ב-%.1f שנ' (%.2f MB/s)%n",
                    bytes / 1048576.0, dlSec, (bytes / 1048576.0) / Math.max(dlSec, 0.001)));
            out.append(String.format(Locale.US, "גודל הקובץ שירד: %,d בייט%n%n", bytes));
            appendResults(out.toString());

            // ---------- 2. process ----------
            setStatus("מעבד את נתוני הזמנים...");
            ProcessResult pr = process(zip, pack);
            out.append(String.format(Locale.US, "שורות stop_times: %,d%n", pr.rows));
            out.append(String.format(Locale.US, "נסיעות (trip_id): %,d%n", pr.trips));
            out.append(String.format(Locale.US, "תחנות (stop_id): %,d%n", pr.stops));
            out.append(String.format(Locale.US, "פתיחת ה-zip וחילוץ: %.1f שנ'%n", pr.unzipSec));
            out.append(String.format(Locale.US, "קריאה ופענוח שורות: %.1f שנ'%n", pr.parseSec));
            out.append(String.format(Locale.US, "בניית אינדקס תחנות: %.1f שנ'%n", pr.indexSec));
            out.append(String.format(Locale.US, "כתיבת חבילה: %.1f שנ'%n", pr.writeSec));
            out.append(String.format(Locale.US, "סה\"כ עיבוד: %.1f שנ'%n", pr.totalSec));
            out.append(String.format(Locale.US, "גודל החבילה: %.1f MB%n", pr.packBytes / 1048576.0));
            out.append(String.format(Locale.US, "שיא זיכרון שנוצל: %.0f MB%n", pr.peakHeapMb));
            out.append(String.format(Locale.US, "מקום פנוי אחרי: %.0f MB%n%n",
                    freeBytes(dir) / 1048576.0));

            out.append("הערה: החבילה כאן היא פורמט בדיקה (דלתא + varint), לא פורמט האפליקציה.\n");
            out.append(String.format(Locale.US, "סה\"כ זמן מרגע הלחיצה: %.1f שנ'%n",
                    (System.nanoTime() - t0) / 1e9));

            setStatus("הבדיקה הסתיימה.");
            appendResults(out.toString());
        } catch (OutOfMemoryError e) {
            out.append("\nנגמר הזיכרון (OutOfMemoryError). זו תוצאה חשובה: צריך לפצל את העיבוד.\n");
            appendResults(out.toString());
            setStatus("נגמר הזיכרון.");
        } catch (Throwable t) {
            out.append("\nשגיאה: ").append(t.getClass().getSimpleName())
                    .append(": ").append(t.getMessage()).append('\n');
            appendResults(out.toString());
            setStatus("הבדיקה נעצרה.");
        } finally {
            running = false;
            ui.post(() -> startButton.setText("התחל בדיקה"));
        }
    }

    private long download(File dest, long t0) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(FEED_URL).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(30000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "*/*");
        int code = c.getResponseCode();
        if (code != 200) throw new IllegalStateException("HTTP " + code);
        long total = c.getContentLengthLong();
        long done = 0;
        byte[] buf = new byte[65536];
        try (InputStream in = new BufferedInputStream(c.getInputStream(), 1 << 16);
             OutputStream os = new BufferedOutputStream(new FileOutputStream(dest), 1 << 16)) {
            int n;
            long lastPost = 0;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                if (cancelRequested) throw new IllegalStateException("בוטל");
                long now = System.nanoTime();
                if (now - lastPost > 300_000_000L) {
                    lastPost = now;
                    double sec = (now - t0) / 1e9;
                    setStatus(String.format(Locale.US,
                            "מוריד... %.1f / %.1f MB  (%.2f MB/s)",
                            done / 1048576.0, total / 1048576.0, (done / 1048576.0) / Math.max(sec, 0.001)));
                }
            }
        }
        return done;
    }

    private static final class ProcessResult {
        long rows, trips, stops, packBytes;
        double unzipSec, parseSec, indexSec, writeSec, totalSec, peakHeapMb;
    }

    private ProcessResult process(File zip, File pack) throws Exception {
        ProcessResult r = new ProcessResult();
        long tAll = System.nanoTime();

        // id interning tables
        Table tripTable = new Table(1 << 20);
        Table stopTable = new Table(1 << 16);

        int cap = 14_000_000;
        int[] rTrip = new int[cap], rStop = new int[cap], rArr = new int[cap], rDep = new int[cap];
        int rows = 0;
        long peak = 0;

        long tUnzip = System.nanoTime();
        byte[] buf = new byte[1 << 20];
        int bufLen = 0;
        boolean headerSkipped = false;
        long lastPost = 0;
        boolean found = false;

        try (ZipInputStream zis = new ZipInputStream(
                new BufferedInputStream(new FileInputStream(zip), 1 << 16))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (!"stop_times.txt".equals(e.getName())) continue;
                found = true;
                r.unzipSec = (System.nanoTime() - tUnzip) / 1e9;
                long tParse = System.nanoTime();
                int n;
                while ((n = zis.read(buf, bufLen, buf.length - bufLen)) > 0) {
                    int end = bufLen + n;
                    int lineStart = 0;
                    for (int i = 0; i < end; i++) {
                        if (buf[i] != '\n') continue;
                        if (!headerSkipped) {
                            headerSkipped = true;
                        } else if (i - lineStart > 8) {
                            if (rows == cap) {
                                cap *= 2;
                                rTrip = Arrays.copyOf(rTrip, cap);
                                rStop = Arrays.copyOf(rStop, cap);
                                rArr = Arrays.copyOf(rArr, cap);
                                rDep = Arrays.copyOf(rDep, cap);
                            }
                            int c1 = indexOf(buf, lineStart, i, (byte) ',');
                            int c2 = c1 < 0 ? -1 : indexOf(buf, c1 + 1, i, (byte) ',');
                            int c3 = c2 < 0 ? -1 : indexOf(buf, c2 + 1, i, (byte) ',');
                            int c4 = c3 < 0 ? -1 : indexOf(buf, c3 + 1, i, (byte) ',');
                            if (c4 > 0) {
                                rTrip[rows] = tripTable.intern(buf, lineStart, c1 - lineStart);
                                rArr[rows] = secs(buf, c1 + 1);
                                rDep[rows] = secs(buf, c2 + 1);
                                rStop[rows] = stopTable.intern(buf, c3 + 1, c4 - c3 - 1);
                                rows++;
                            }
                        }
                        lineStart = i + 1;
                    }
                    int rem = end - lineStart;
                    System.arraycopy(buf, lineStart, buf, 0, rem);
                    bufLen = rem;

                    if ((rows & 0x3FFFF) == 0) {
                        long used = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
                        if (used > peak) peak = used;
                        long now = System.nanoTime();
                        if (now - lastPost > 300_000_000L) {
                            lastPost = now;
                            setStatus(String.format(Locale.US,
                                    "מעבד... %,d שורות (%.1f שנ')",
                                    rows, (now - tParse) / 1e9));
                        }
                    }
                }
                r.parseSec = (System.nanoTime() - tParse) / 1e9;
                break;
            }
        }
        if (!found) throw new IllegalStateException("stop_times.txt לא נמצא ב-zip");

        int tripCount = tripTable.count;
        int stopCount = stopTable.count;
        setStatus("בונה אינדקס תחנות...");
        long tIndex = System.nanoTime();
        int[] cnt = new int[stopCount + 1];
        for (int k = 0; k < rows; k++) cnt[rStop[k]]++;
        int[] off = new int[stopCount + 1];
        int acc = 0;
        for (int s = 0; s < stopCount; s++) {
            off[s] = acc;
            acc += cnt[s];
        }
        off[stopCount] = acc;
        int[] idxTrip = new int[acc];
        int[] idxRow = new int[acc];
        int[] cur = Arrays.copyOf(off, stopCount + 1);
        for (int k = 0; k < rows; k++) {
            int p = cur[rStop[k]]++;
            idxTrip[p] = rTrip[k];
            idxRow[p] = k;
        }
        r.indexSec = (System.nanoTime() - tIndex) / 1e9;
        r.rows = rows;
        r.trips = tripCount;
        r.stops = stopCount;

        setStatus("כותב חבילה...");
        long tWrite = System.nanoTime();
        try (VarintOut v = new VarintOut(new BufferedOutputStream(new FileOutputStream(pack), 1 << 16))) {
            v.u(tripCount);
            v.u(stopCount);
            v.u(rows);
            for (int s = 0; s < stopCount; s++) v.u(off[s + 1] - off[s]);
            int prevTrip = 0, prevStop = 0, prevArr = 0, prevDep = 0;
            for (int k = 0; k < rows; k++) {
                if (rTrip[k] != prevTrip) {
                    v.u(rTrip[k] - prevTrip);
                    v.u(rStop[k]);
                    v.u(rArr[k]);
                    v.u(rDep[k]);
                    prevTrip = rTrip[k];
                    prevStop = rStop[k];
                } else {
                    v.u(rStop[k] - prevStop);
                    v.u(rArr[k] - prevArr);
                    v.u(rDep[k] - prevDep);
                    prevStop = rStop[k];
                }
                prevArr = rArr[k];
                prevDep = rDep[k];
            }
            for (int k = 0; k < acc; k++) {
                v.u(idxTrip[k]);
                v.u(idxRow[k]);
            }
        }
        r.writeSec = (System.nanoTime() - tWrite) / 1e9;
        r.packBytes = pack.length();
        long used = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        if (used > peak) peak = used;
        r.peakHeapMb = peak / 1048576.0;
        r.totalSec = (System.nanoTime() - tAll) / 1e9;
        return r;
    }

    private static int indexOf(byte[] b, int from, int to, byte c) {
        for (int i = from; i < to; i++) if (b[i] == c) return i;
        return -1;
    }

    private static int secs(byte[] b, int p) {
        int h = (b[p] - '0') * 10 + (b[p + 1] - '0');
        int m = (b[p + 3] - '0') * 10 + (b[p + 4] - '0');
        int s = (b[p + 6] - '0') * 10 + (b[p + 7] - '0');
        return h * 3600 + m * 60 + s;
    }

    private static final class VarintOut implements AutoCloseable {
        private final OutputStream os;
        private final byte[] buf = new byte[1 << 16];
        private int n = 0;

        VarintOut(OutputStream os) {
            this.os = os;
        }

        void u(int v) throws java.io.IOException {
            while ((v & ~0x7F) != 0) {
                buf[n++] = (byte) ((v & 0x7F) | 0x80);
                v >>>= 7;
                if (n == buf.length) flush();
            }
            buf[n++] = (byte) v;
            if (n == buf.length) flush();
        }

        private void flush() throws java.io.IOException {
            os.write(buf, 0, n);
            n = 0;
        }

        @Override
        public void close() throws java.io.IOException {
            if (n > 0) flush();
            os.close();
        }
    }

    private static final class Table {
        byte[] pool = new byte[1 << 21];
        int poolLen;
        int[] start = new int[1 << 10];
        int[] len = new int[1 << 10];
        int[] hash;
        int count;

        Table(int hashCap) {
            hash = new int[hashCap];
            Arrays.fill(hash, -1);
        }

        int intern(byte[] b, int off, int n) {
            int h = hash(b, off, n) & (hash.length - 1);
            while (hash[h] != -1) {
                int id = hash[h];
                if (len[id] == n && eq(pool, start[id], b, off, n)) return id;
                h = (h + 1) & (hash.length - 1);
            }
            if (count == start.length) {
                start = Arrays.copyOf(start, count * 2);
                len = Arrays.copyOf(len, count * 2);
            }
            if (poolLen + n > pool.length) {
                pool = Arrays.copyOf(pool, Math.max(pool.length * 2, poolLen + n));
            }
            System.arraycopy(b, off, pool, poolLen, n);
            start[count] = poolLen;
            len[count] = n;
            poolLen += n;
            hash[h] = count;
            int id = count++;
            if (count * 10 > hash.length * 6) rehash();
            return id;
        }

        private void rehash() {
            int[] nh = new int[hash.length * 2];
            Arrays.fill(nh, -1);
            for (int id = 0; id < count; id++) {
                int h = hash(pool, start[id], len[id]) & (nh.length - 1);
                while (nh[h] != -1) h = (h + 1) & (nh.length - 1);
                nh[h] = id;
            }
            hash = nh;
        }

        private static int hash(byte[] b, int off, int n) {
            int h = 0x811C9DC5;
            for (int i = 0; i < n; i++) {
                h ^= (b[off + i] & 0xFF);
                h *= 16777619;
            }
            return h & 0x7FFFFFFF;
        }

        private static boolean eq(byte[] a, int aOff, byte[] b, int bOff, int n) {
            for (int i = 0; i < n; i++) if (a[aOff + i] != b[bOff + i]) return false;
            return true;
        }
    }
}
