package io.github.jcool_j.pocketil.gtfstest;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * v1.2 — builds the app's transit pack timetable (timetable.sqlite, schema 3) on device and times it.
 * The pack logic lives in {@link PackBuilder}, which is also compiled and run on the host against
 * the same feed, so the port is checked against the pipeline before it ships.
 */
public class MainActivity extends Activity {

    private static final String FEED_URL =
            "https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip";
    private static final String UA = "PocketIL-TransitTest/1.2 (Android)";
    private static final String DB_NAME = "timetable.sqlite";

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
        title.setText("בדיקת נתוני תחבורה\nPocketIL Transit Test 1.2");
        title.setTextSize(20f);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView explain = new TextView(this);
        explain.setText("\nבונה את חבילת הנתונים בפורמט האמיתי של PocketIL "
                + "(timetable.sqlite, סכימה 3): מורידה את הקובץ הרשמי של משרד התחבורה, "
                + "מפרקת אותו לטבלאות, בונה דפוסי נסיעה ומאחדת זמנים, ומודדת כל שלב.\n"
                + "לא נשלח לשום מקום. להשאיר את המסך דלוק ואת האפליקציה פתוחה עד לסיום.\n");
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
        i.putExtra(Intent.EXTRA_SUBJECT, "PocketIL Transit Test 1.2 results");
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
        for (String n : new String[]{"israel-public-transportation.zip", DB_NAME, DB_NAME + "-journal"}) {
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
            return new StatFs(dir.getAbsolutePath()).getAvailableBytes();
        } catch (Throwable t) {
            return -1;
        }
    }

    private void runBenchmark() {
        StringBuilder out = new StringBuilder();
        File dir = dataDir();
        File zip = new File(dir, "israel-public-transportation.zip");
        File dbFile = new File(dir, DB_NAME);
        long tStart = System.nanoTime();
        SQLiteDatabase db = null;
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);

            out.append("מכשיר: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
            out.append("אנדרואיד: ").append(Build.VERSION.RELEASE)
                    .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
            out.append("ליבות: ").append(Runtime.getRuntime().availableProcessors()).append('\n');
            out.append(String.format(Locale.US, "RAM כולל: %.1f GB%n", mi.totalMem / 1073741824.0));
            out.append("מכסת זיכרון: ").append(am.getMemoryClass()).append("MB")
                    .append(" (largeHeap ").append(am.getLargeMemoryClass()).append("MB)\n");
            out.append(String.format(Locale.US, "מקסימום heap בפועל: %.0f MB%n",
                    Runtime.getRuntime().maxMemory() / 1048576.0));
            out.append(String.format(Locale.US, "מקום פנוי לפני: %.0f MB%n", freeBytes(dir) / 1048576.0));
            out.append("פורמט: timetable.sqlite, סכימה 3\n\n");
            appendResults(out.toString());

            setStatus("מוריד את הקובץ הרשמי...");
            long tDl = System.nanoTime();
            long bytes = download(zip, tDl);
            double dlSec = (System.nanoTime() - tDl) / 1e9;
            out.append(String.format(Locale.US, "הורדה: %.1f MB ב-%.1f שנ' (%.2f MB/s)%n%n",
                    bytes / 1048576.0, dlSec, (bytes / 1048576.0) / Math.max(dlSec, 0.001)));
            appendResults(out.toString());

            for (String n : new String[]{DB_NAME, DB_NAME + "-journal", DB_NAME + "-wal", DB_NAME + "-shm"}) {
                File f = new File(dir, n);
                if (f.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }

            db = SQLiteDatabase.openOrCreateDatabase(dbFile, null);
            Cursor pc = db.rawQuery("PRAGMA journal_mode=OFF", null);
            pc.moveToFirst();
            pc.close();
            pc = db.rawQuery("PRAGMA synchronous=OFF", null);
            pc.moveToFirst();
            pc.close();

            PackBuilder.Pack p = PackBuilder.build(zip, new AndroidDb(db), this::setStatus);

            out.append(String.format(Locale.US, "בדיקת תקינות SQLite: %s%n%n", p.integrity));
            out.append(String.format(Locale.US, "נסיעות שנכתבו: %,d%n", p.trips));
            out.append(String.format(Locale.US, "דפוסי נסיעה: %,d%n", p.patterns));
            out.append(String.format(Locale.US, "רשומות stop_times: %,d%n", p.stopTimes));
            out.append(String.format(Locale.US, "תחנות: %,d%n", p.stops));
            out.append(String.format(Locale.US, "קווים: %,d%n", p.routes));
            out.append(String.format(Locale.US, "תעריפים: %,d%n", p.fares));
            out.append(String.format(Locale.US, "תאריכי שירות: %,d%n", p.dateService));
            out.append(String.format(Locale.US, "כיסוי: %s עד %s%n", p.firstDay, p.lastDay));
            out.append(String.format(Locale.US, "נפסלו (quarantine): %,d%n", p.quarantined));
            out.append(String.format(Locale.US, "פחות מ-2 תחנות: %,d%n", p.tooShort));
            out.append(String.format(Locale.US, "נסיעה לא מוכרת: %,d%n", p.unknownTrip));
            out.append(String.format(Locale.US, "תחנה לא מוכרת: %,d%n", p.badStop));
            out.append(String.format(Locale.US, "זמן לא תקין: %,d%n", p.badTime));
            out.append(String.format(Locale.US, "רצף לא תקין: %,d%n", p.badSeq));
            out.append(String.format(Locale.US, "סדר זמנים לא תקין: %,d%n%n", p.badOrder));

            out.append(String.format(Locale.US, "shapes: %.1f שנ'%n", p.shapesSec));
            out.append(String.format(Locale.US, "stops/routes/trips/calendar/fares: %.1f שנ'%n", p.smallSec));
            out.append(String.format(Locale.US, "טבלאות קטנות ל-SQLite: %.1f שנ'%n", p.writeSec));
            out.append(String.format(Locale.US, "stop_times + trips: %.1f שנ'%n", p.parseSec));
            out.append(String.format(Locale.US, "אינדקס + בדיקה: %.1f שנ'%n", p.indexSec));
            out.append(String.format(Locale.US, "סה\"כ בנייה: %.1f שנ'%n", p.totalSec));
            out.append(String.format(Locale.US, "גודל timetable.sqlite: %.1f MB%n", dbFile.length() / 1048576.0));
            out.append(String.format(Locale.US, "שיא זיכרון: %.0f MB%n",
                    (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1048576.0));
            out.append(String.format(Locale.US, "מקום פנוי אחרי: %.0f MB%n", freeBytes(dir) / 1048576.0));
            out.append(String.format(Locale.US, "סה\"כ מרגע הלחיצה: %.1f שנ'%n",
                    (System.nanoTime() - tStart) / 1e9));
            out.append("\nלא נבנים כאן: fares.pifr, geometry.bin, foot/ (גרף הליכה), generation.manifest.\n");

            setStatus("הבדיקה הסתיימה.");
            appendResults(out.toString());
        } catch (OutOfMemoryError e) {
            out.append("\nנגמר הזיכרון (OutOfMemoryError).\n");
            appendResults(out.toString());
            setStatus("נגמר הזיכרון.");
        } catch (Throwable t) {
            out.append("\nשגיאה: ").append(t.getClass().getSimpleName())
                    .append(": ").append(t.getMessage()).append('\n');
            appendResults(out.toString());
            setStatus("הבדיקה נעצרה.");
        } finally {
            if (db != null) {
                try {
                    db.close();
                } catch (Throwable ignored) {
                }
            }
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
                    setStatus(String.format(Locale.US, "מוריד... %.1f / %.1f MB  (%.2f MB/s)",
                            done / 1048576.0, total / 1048576.0, (done / 1048576.0) / Math.max(sec, 0.001)));
                }
            }
        }
        return done;
    }

    private static final class AndroidDb implements PackBuilder.Db {
        private final SQLiteDatabase db;

        AndroidDb(SQLiteDatabase db) {
            this.db = db;
        }

        public void exec(String sql) {
            db.execSQL(sql);
        }

        public PackBuilder.Stmt prepare(String sql) {
            return new AndroidStmt(db.compileStatement(sql));
        }

        public void begin() {
            db.beginTransaction();
        }

        public void markSuccess() {
            db.setTransactionSuccessful();
        }

        public void commit() {
            db.endTransaction();
        }

        public String integrityCheck() {
            Cursor c = db.rawQuery("PRAGMA integrity_check", null);
            String s = c.moveToFirst() ? c.getString(0) : "?";
            c.close();
            return s;
        }

        public void close() {
            db.close();
        }
    }

    private static final class AndroidStmt implements PackBuilder.Stmt {
        private final SQLiteStatement st;

        AndroidStmt(SQLiteStatement st) {
            this.st = st;
        }

        public void bindLong(int i, long v) {
            st.bindLong(i, v);
        }

        public void bindString(int i, String v) {
            st.bindString(i, v);
        }

        public void bindDouble(int i, double v) {
            st.bindDouble(i, v);
        }

        public void bindBlob(int i, byte[] v) {
            st.bindBlob(i, v);
        }

        public void bindNull(int i) {
            st.bindNull(i);
        }

        public void execute() {
            st.executeInsert();
        }

        public void clear() {
            st.clearBindings();
        }
    }
}
