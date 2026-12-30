package io.github.jcool_j.pocketil.gtfstest;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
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
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * v1.1 — builds the app's real transit pack format on device.
 *
 * The PocketIL transit pack (pipeline/transit/PACK.md, format 1) holds a `timetable.sqlite` with
 * schema version 3. This app produces exactly that file from the official ministry GTFS:
 *
 *   status(publication_eligible=0, version=3)
 *   coverage(first,last)                    regular_dates(day, weekday)
 *   date_service(day, service)              patterns(id, count, stops BLOB, flags BLOB)
 *   trips(id, source_id, service, route, shape, pattern, first_departure, last_arrival, times BLOB)
 *   stops(id, global_id, lat, lon, label, zone)
 *   routes(id, agency, label)               fares(id, agency, minor, currency)
 *   CREATE INDEX trip_by_service ON trips(service)
 *
 * Same rules as pipeline/transit/stage_feed.py + compact_private.py: non-monotonic or malformed
 * trips are quarantined and dropped, trips with fewer than two stops are dropped, patterns are
 * deduplicated by (route, direction, stop sequence, boarding flags), times are varint deltas.
 *
 * NOT produced here: fares.pifr, geometry.bin, foot/ (GraphHopper pedestrian graph) and the
 * generation.manifest. Nothing is published; the file stays in the app's private folder.
 */
public class MainActivity extends Activity {

    private static final String FEED_URL =
            "https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip";
    private static final String UA = "PocketIL-TransitTest/1.1 (Android)";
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
        title.setText("בדיקת נתוני תחבורה\nPocketIL Transit Test 1.1");
        title.setTextSize(20f);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView explain = new TextView(this);
        explain.setText("\nהגרסה הזאת בונה את חבילת הנתונים בפורמט האמיתי של PocketIL "
                + "(timetable.sqlite, סכימה 3): מורידה את הקובץ הרשמי של משרד התחבורה, "
                + "מפרקת אותו לטבלאות, בונה דפוסי נסיעה ומאחדת זמנים, ומודדת כל שלב.\n"
                + "לא נשלח לשום מקום, והכל נשאר בתיקייה הפרטית של האפליקציה.\n"
                + "להשאיר את המסך דלוק ואת האפליקציה פתוחה עד לסיום.\n");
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
        i.putExtra(Intent.EXTRA_SUBJECT, "PocketIL Transit Test 1.1 results");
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

    // ------------------------------------------------------------------ run

    private void runBenchmark() {
        StringBuilder out = new StringBuilder();
        File dir = dataDir();
        File zip = new File(dir, "israel-public-transportation.zip");
        File dbFile = new File(dir, DB_NAME);
        long tStart = System.nanoTime();
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);

            out.append("מכשיר: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
            out.append("אנדרואיד: ").append(Build.VERSION.RELEASE)
                    .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
            out.append("ליבות: ").append(Runtime.getRuntime().availableProcessors()).append('\n');
            out.append(String.format(Locale.US, "RAM כולל: %.1f GB%n", mi.totalMem / 1073741824.0));
            out.append("מכסת זיכרון לאפליקציה: ").append(am.getMemoryClass()).append("MB")
                    .append(" (largeHeap ").append(am.getLargeMemoryClass()).append("MB)\n");
            out.append(String.format(Locale.US, "מקסימום heap בפועל: %.0f MB%n",
                    Runtime.getRuntime().maxMemory() / 1048576.0));
            out.append(String.format(Locale.US, "מקום פנוי לפני: %.0f MB%n", freeBytes(dir) / 1048576.0));
            out.append("פורמט: timetable.sqlite, סכימה 3 (הפורמט של האפליקציה)\n\n");
            appendResults(out.toString());

            setStatus("מוריד את הקובץ הרשמי...");
            long tDl = System.nanoTime();
            long bytes = download(zip, tDl);
            double dlSec = (System.nanoTime() - tDl) / 1e9;
            out.append(String.format(Locale.US, "הורדה: %.1f MB ב-%.1f שנ' (%.2f MB/s)%n%n",
                    bytes / 1048576.0, dlSec, (bytes / 1048576.0) / Math.max(dlSec, 0.001)));
            appendResults(out.toString());

            if (dbFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dbFile.delete();
            }

            Pack p = buildPack(zip, dbFile, out);

            out.append(String.format(Locale.US, "נסיעות שנכתבו: %,d%n", p.trips));
            out.append(String.format(Locale.US, "דפוסי נסיעה (patterns): %,d%n", p.patterns));
            out.append(String.format(Locale.US, "רשומות stop_times: %,d%n", p.stopTimes));
            out.append(String.format(Locale.US, "תחנות: %,d%n", p.stops));
            out.append(String.format(Locale.US, "קווים: %,d%n", p.routes));
            out.append(String.format(Locale.US, "תאריכי שירות (date_service): %,d%n", p.dateService));
            out.append(String.format(Locale.US, "כיסוי: %s עד %s%n", p.firstDay, p.lastDay));
            out.append(String.format(Locale.US, "נסיעות שנפסלו (quarantine): %,d%n", p.quarantined));
            out.append(String.format(Locale.US, "נסיעות עם פחות מ-2 תחנות: %,d%n", p.tooShort));
            out.append(String.format(Locale.US, "בעיות אחרות בקובץ: %,d%n%n", p.otherErrors));

            out.append(String.format(Locale.US, "קריאת shapes: %.1f שנ'%n", p.shapesSec));
            out.append(String.format(Locale.US, "קריאת stops/routes/trips/calendar/fares: %.1f שנ'%n", p.smallSec));
            out.append(String.format(Locale.US, "בניית תאריכי שירות: %.1f שנ'%n", p.serviceSec));
            out.append(String.format(Locale.US, "קריאה ובדיקת stop_times: %.1f שנ'%n", p.stopTimesSec));
            out.append(String.format(Locale.US, "כתיבת טבלאות קטנות (תחנות/קווים/תאריכים): %.1f שנ'%n", p.writeSec));
            out.append(String.format(Locale.US, "אינדקס + בדיקת תקינות: %.1f שנ'%n", p.indexSec));
            out.append(String.format(Locale.US, "סה\"כ בניית החבילה: %.1f שנ'%n", p.totalSec));
            out.append(String.format(Locale.US, "גודל timetable.sqlite: %.1f MB%n", p.dbBytes / 1048576.0));
            out.append(String.format(Locale.US, "שיא זיכרון שנוצל: %.0f MB%n", p.peakMb));
            out.append(String.format(Locale.US, "מקום פנוי אחרי: %.0f MB%n%n", freeBytes(dir) / 1048576.0));
            out.append(String.format(Locale.US, "סה\"כ מרגע הלחיצה: %.1f שנ'%n",
                    (System.nanoTime() - tStart) / 1e9));
            out.append("\nבחבילה האמיתית יש גם fares.pifr, geometry.bin ו-foot/ (גרף הליכה), ");
            out.append("ו-generation.manifest. הם לא נבנים כאן.\n");

            setStatus("הבדיקה הסתיימה.");
            appendResults(out.toString());
        } catch (OutOfMemoryError e) {
            out.append("\nנגמר הזיכרון (OutOfMemoryError). צריך לפצל את העיבוד.\n");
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

    // -------------------------------------------------------------- the pack

    private static final class Pack {
        long trips, patterns, stopTimes, stops, routes, dateService, quarantined, tooShort, otherErrors;
        String firstDay, lastDay;
        double shapesSec, smallSec, serviceSec, stopTimesSec, writeSec, indexSec, totalSec, peakMb;
        long dbBytes;
    }

    private Pack buildPack(File zip, File dbFile, StringBuilder out) throws Exception {
        Pack r = new Pack();
        long tAll = System.nanoTime();
        long peak = 0;

        try (ZipFile zf = new ZipFile(zip)) {
            // ---- shapes: distinct ids only (dense ids sorted, as the pipeline does)
            long t = System.nanoTime();
            setStatus("קורא shapes...");
            HashSet<String> shapeSet = new HashSet<>();
            forEachLine(zf, "shapes.txt", true, (b, s, e) -> {
                int c = indexOf(b, s, e, (byte) ',');
                if (c > s) shapeSet.add(new String(b, s, c - s, StandardCharsets.UTF_8));
            });
            String[] shapeIds = shapeSet.toArray(new String[0]);
            Arrays.sort(shapeIds);
            HashMap<String, Integer> shapeIdx = new HashMap<>(shapeIds.length * 2);
            for (int i = 0; i < shapeIds.length; i++) shapeIdx.put(shapeIds[i], i);
            r.shapesSec = (System.nanoTime() - t) / 1e9;

            // ---- stops
            t = System.nanoTime();
            setStatus("קורא stops, routes, trips, calendar...");
            List<String[]> stopRows = new ArrayList<>();
            readCsv(zf, "stops.txt", row -> {
                if (row.size() < 6) return;
                stopRows.add(new String[]{row.get(0), row.get(2), row.get(4), row.get(5),
                        row.size() > 8 ? row.get(8) : null});
            });
            String[][] stops = stopRows.toArray(new String[0][]);
            Arrays.sort(stops, (a, b) -> a[0].compareTo(b[0]));
            HashMap<String, Integer> stopDense = new HashMap<>(stops.length * 2);
            for (int i = 0; i < stops.length; i++) stopDense.put(stops[i][0], i);
            r.stops = stops.length;

            // routes
            List<String[]> routeRows = new ArrayList<>();
            readCsv(zf, "routes.txt", row -> {
                if (row.size() < 3) return;
                String label = row.size() > 2 ? row.get(2) : null;
                String agency = row.size() > 1 ? row.get(1) : null;
                routeRows.add(new String[]{row.get(0), agency, label});
            });
            String[][] routes = routeRows.toArray(new String[0][]);
            HashMap<String, Integer> routeIdx = new HashMap<>(routes.length * 2);
            for (int i = 0; i < routes.length; i++) routeIdx.put(routes[i][0], i);
            r.routes = routes.length;

            // fares
            List<String[]> fareRows = new ArrayList<>();
            readCsv(zf, "fare_attributes.txt", row -> {
                if (row.size() < 3) return;
                String id = row.get(0), price = row.get(1), cur = row.get(2);
                String agency = row.size() > 5 && !row.get(5).isEmpty() ? row.get(5) : null;
                int minor;
                try {
                    minor = (int) Math.round(Double.parseDouble(price) * 100.0);
                } catch (Exception e) {
                    return;
                }
                fareRows.add(new String[]{id, agency, String.valueOf(minor), cur});
            });

            // calendar -> service days
            HashMap<String, Integer> serviceIdx = new HashMap<>();
            List<String> serviceIds = new ArrayList<>();
            final long[] coverageLo = {Long.MAX_VALUE};
            final long[] coverageHi = {Long.MIN_VALUE};
            final ArrayList<int[]> dateService = new ArrayList<>();
            readCsv(zf, "calendar.txt", row -> {
                if (row.size() < 10) return;
                String sid = row.get(0);
                Integer si = serviceIdx.get(sid);
                if (si == null) {
                    si = serviceIds.size();
                    serviceIdx.put(sid, si);
                    serviceIds.add(sid);
                }
                int[] flags = new int[7];
                for (int k = 0; k < 7; k++) flags[k] = "1".equals(row.get(1 + k)) ? 1 : 0;
                long start = ymd(row.get(8)), end = ymd(row.get(9));
                if (start <= 0 || end < start) return;
                for (long d = start; d <= end; d++) {
                    int dow = (int) (((d + 3) % 7) + 1); // 1970-01-01 was a Thursday (ISO 4)
                    if (dow < 1 || dow > 7) dow = ((dow - 1 + 7) % 7) + 1;
                    if (flags[dow - 1] == 1) {
                        dateService.add(new int[]{si, (int) d});
                        if (d < coverageLo[0]) coverageLo[0] = d;
                        if (d > coverageHi[0]) coverageHi[0] = d;
                    }
                }
            });
            r.smallSec = (System.nanoTime() - t) / 1e9;

            t = System.nanoTime();
            setStatus("בונה תאריכי שירות...");
            int[] svcArr = new int[dateService.size()];
            int[] dayArr = new int[dateService.size()];
            int n = 0;
            for (int[] pair : dateService) {
                svcArr[n] = pair[0];
                dayArr[n] = pair[1];
                n++;
            }
            Integer[] order = new Integer[n];
            for (int i = 0; i < n; i++) order[i] = i;
            Arrays.sort(order, (a, b) -> dayArr[a] != dayArr[b]
                    ? Integer.compare(dayArr[a], dayArr[b])
                    : Integer.compare(svcArr[a], svcArr[b]));
            r.dateService = n;
            HashSet<Integer> regularDays = new HashSet<>();
            for (int i = 0; i < n; i++) regularDays.add(dayArr[i]);
            r.serviceSec = (System.nanoTime() - t) / 1e9;

            // trips
            t = System.nanoTime();
            IntTable tripTable = new IntTable(1 << 20);
            ArrayList<String> tripSource = new ArrayList<>();
            ArrayList<String> tripService = new ArrayList<>();
            ArrayList<String> tripRoute = new ArrayList<>();
            ArrayList<Integer> tripShape = new ArrayList<>();
            ArrayList<String> tripDirection = new ArrayList<>();
            readCsv(zf, "trips.txt", row -> {
                if (row.size() < 3) return;
                String id = row.get(0);
                if (id.isEmpty()) return;
                int idx = tripTable.intern(id);
                if (idx < tripSource.size()) return;
                String route = row.get(1), service = row.get(2);
                String shape = row.size() > 5 && !row.get(5).isEmpty() ? row.get(5) : null;
                String dir = row.size() > 4 && !row.get(4).isEmpty() ? row.get(4) : "";
                tripSource.add(id);
                tripRoute.add(route);
                tripService.add(service);
                tripShape.add(shape == null ? -1 : shapeIdx.getOrDefault(shape, -1));
                tripDirection.add(dir);
            });
            r.smallSec += (System.nanoTime() - t) / 1e9;

            // ---- stop_times -> patterns + trips, written straight into SQLite
            t = System.nanoTime();
            SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(dbFile, null);
            android.database.Cursor pc = db.rawQuery("PRAGMA journal_mode=OFF", null);
            pc.moveToFirst();
            pc.close();
            pc = db.rawQuery("PRAGMA synchronous=OFF", null);
            pc.moveToFirst();
            pc.close();
            db.execSQL("CREATE TABLE status(publication_eligible INTEGER CHECK(publication_eligible=0), version INTEGER)");
            db.execSQL("CREATE TABLE coverage(first TEXT,last TEXT)");
            db.execSQL("CREATE TABLE regular_dates(day TEXT PRIMARY KEY, weekday INTEGER)");
            db.execSQL("CREATE TABLE date_service(day TEXT,service TEXT,PRIMARY KEY(day,service)) WITHOUT ROWID");
            db.execSQL("CREATE TABLE patterns(id INTEGER PRIMARY KEY, count INTEGER, stops BLOB, flags BLOB)");
            db.execSQL("CREATE TABLE trips(id INTEGER PRIMARY KEY, source_id TEXT, service TEXT, route TEXT, shape INTEGER, pattern INTEGER, first_departure INTEGER, last_arrival INTEGER, times BLOB)");
            db.execSQL("CREATE TABLE stops(id INTEGER PRIMARY KEY, global_id TEXT, lat REAL, lon REAL, label TEXT, zone TEXT)");
            db.execSQL("CREATE TABLE routes(id TEXT PRIMARY KEY, agency TEXT, label TEXT)");
            db.execSQL("CREATE TABLE fares(id TEXT PRIMARY KEY, agency TEXT, minor INTEGER, currency TEXT)");
            db.beginTransaction();
            db.execSQL("INSERT INTO status VALUES(0,3)");
            db.execSQL("INSERT INTO coverage VALUES('" + dayString((int) coverageLo[0]) + "','"
                    + dayString((int) coverageHi[0]) + "')");
            r.firstDay = dayString((int) coverageLo[0]);
            r.lastDay = dayString((int) coverageHi[0]);

            SQLiteStatement insRegular = db.compileStatement("INSERT INTO regular_dates VALUES(?,?)");
            for (int d : regularDays) {
                insRegular.bindString(1, dayString(d));
                insRegular.bindLong(2, isoWeekday(d));
                insRegular.executeInsert();
            }
            SQLiteStatement insDateService = db.compileStatement("INSERT INTO date_service VALUES(?,?)");
            for (int i = 0; i < n; i++) {
                insDateService.bindString(1, dayString(dayArr[order[i]]));
                insDateService.bindString(2, serviceIds.get(svcArr[order[i]]));
                insDateService.executeInsert();
            }
            SQLiteStatement insStop = db.compileStatement("INSERT INTO stops VALUES(?,?,?,?,?,?)");
            for (int i = 0; i < stops.length; i++) {
                insStop.bindLong(1, i);
                insStop.bindString(2, stops[i][0]);
                try {
                    insStop.bindDouble(3, Double.parseDouble(stops[i][2]));
                    insStop.bindDouble(4, Double.parseDouble(stops[i][3]));
                } catch (Exception e) {
                    insStop.bindNull(3);
                    insStop.bindNull(4);
                }
                insStop.bindString(5, stops[i][1] == null ? "" : stops[i][1]);
                if (stops[i][4] == null) insStop.bindNull(6);
                else insStop.bindString(6, stops[i][4]);
                insStop.executeInsert();
            }
            SQLiteStatement insRoute = db.compileStatement("INSERT INTO routes VALUES(?,?,?)");
            for (String[] rt : routes) {
                insRoute.bindString(1, rt[0]);
                if (rt[1] == null || rt[1].isEmpty()) insRoute.bindNull(2);
                else insRoute.bindString(2, rt[1]);
                if (rt[2] == null) insRoute.bindNull(3);
                else insRoute.bindString(3, rt[2]);
                insRoute.executeInsert();
            }
            SQLiteStatement insFare = db.compileStatement("INSERT INTO fares VALUES(?,?,?,?)");
            for (String[] f : fareRows) {
                insFare.bindString(1, f[0]);
                if (f[1] == null) insFare.bindNull(2);
                else insFare.bindString(2, f[1]);
                insFare.bindLong(3, Long.parseLong(f[2]));
                insFare.bindString(4, f[3]);
                insFare.executeInsert();
            }
            db.setTransactionSuccessful();
            db.endTransaction();
            double smallWrite = (System.nanoTime() - t) / 1e9;

            t = System.nanoTime();
            setStatus("מפרק stop_times ובונה דפוסים...");
            SQLiteStatement insPattern = db.compileStatement("INSERT INTO patterns VALUES(?,?,?,?)");
            SQLiteStatement insTrip = db.compileStatement("INSERT INTO trips VALUES(?,?,?,?,?,?,?,?,?)");
            db.beginTransaction();

            PatternTable patterns = new PatternTable(1 << 14);
            final int[] tripsWritten = {0};
            final long[] stopRowCount = {0};
            final long[] quarantined = {0};
            final long[] tooShort = {0};
            final long[] other = {0};
            final long[] peakBox = {peak};
            final long[] lastPost = {0};
            final long[] rowsSeen = {0};

            final SQLiteStatement fInsTrip = insTrip;
            final SQLiteStatement fInsPattern = insPattern;

            // per-trip accumulator
            final int[] stopBuf = new int[1024];
            final byte[] flagBuf = new byte[1024];
            final ByteArrayOutputStream times = new ByteArrayOutputStream(256);
            final int[] state = {0, 0, 0, 0, -1}; // count, priorSeq, priorDep, first, tid

            final long tParse = System.nanoTime();
            forEachLine(zf, "stop_times.txt", true, (b, s, e) -> {
                int c1 = indexOf(b, s, e, (byte) ',');
                if (c1 < 0) return;
                int c2 = indexOf(b, c1 + 1, e, (byte) ',');
                int c3 = c2 < 0 ? -1 : indexOf(b, c2 + 1, e, (byte) ',');
                int c4 = c3 < 0 ? -1 : indexOf(b, c3 + 1, e, (byte) ',');
                int c5 = c4 < 0 ? -1 : indexOf(b, c4 + 1, e, (byte) ',');
                if (c5 < 0) return;
                int c6 = indexOf(b, c5 + 1, e, (byte) ',');
                int pickEnd = c6 < 0 ? e : c6;
                int c7 = c6 < 0 ? -1 : indexOf(b, c6 + 1, e, (byte) ',');
                int dropEnd = c7 < 0 ? e : c7;

                int tid = tripTable.lookup(b, s, c1 - s);
                rowsSeen[0]++;
                if (tid != state[4]) {
                    if (state[4] >= 0) {
                        flushTrip(state, stopBuf, flagBuf, times, tid >= 0 ? state[4] : -1,
                                tripSource, tripService, tripRoute, tripShape, tripDirection,
                                stopDense, patterns, fInsPattern, fInsTrip, tripsWritten,
                                stopRowCount, quarantined, tooShort);
                    }
                    state[0] = 0;
                    state[1] = -1;
                    state[2] = -1;
                    state[3] = 0;
                    state[4] = tid;
                    times.reset();
                }
                if (tid < 0) {
                    other[0]++;
                    return;
                }
                int a = secs(b, c1 + 1, c2);
                int d = secs(b, c2 + 1, c3);
                if (a < 0 || d < 0) {
                    state[0] = -1000; // poison: quarantine
                    return;
                }
                int stopIdx = lookupStop(stopDense, b, c3 + 1, c4 - c3 - 1);
                if (stopIdx < 0) {
                    state[0] = -1000;
                    return;
                }
                int seq = parseInt(b, c4 + 1, c5);
                int pick = parseInt(b, c5 + 1, pickEnd);
                int drop = parseInt(b, c6 + 1, dropEnd);
                if (seq < 0) {
                    state[0] = -1000;
                    return;
                }
                if (state[0] == -1000) return;
                int priorDep = state[2];
                if (state[0] == 0) state[3] = d;
                if (seq <= state[1] || a > d || (priorDep >= 0 && a < priorDep)) state[0] = -1000;
                state[1] = seq;
                if (state[0] == -1000) return;
                if (state[0] >= stopBuf.length) {
                    state[0] = -1000;
                    return;
                }
                stopBuf[state[0]] = stopIdx;
                flagBuf[state[0]] = (byte) ((pick == 0 ? 1 : 0) | (drop == 0 ? 2 : 0));
                writeVarint(times, priorDep < 0 ? a : a - priorDep);
                writeVarint(times, d - a);
                state[2] = d;
                state[0]++;

                if ((rowsSeen[0] & 0x3FFFF) == 0) {
                    long used = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
                    if (used > peakBox[0]) peakBox[0] = used;
                    long now = System.nanoTime();
                    if (now - lastPost[0] > 300_000_000L) {
                        lastPost[0] = now;
                        setStatus(String.format(Locale.US, "מפרק... %,d שורות, %,d נסיעות",
                                rowsSeen[0], tripsWritten[0]));
                    }
                }
            });
            if (state[4] >= 0) {
                flushTrip(state, stopBuf, flagBuf, times, state[4],
                        tripSource, tripService, tripRoute, tripShape, tripDirection,
                        stopDense, patterns, fInsPattern, fInsTrip, tripsWritten,
                        stopRowCount, quarantined, tooShort);
            }
            db.setTransactionSuccessful();
            db.endTransaction();
            r.stopTimesSec = (System.nanoTime() - tParse) / 1e9;
            r.trips = tripsWritten[0];
            r.patterns = patterns.count;
            r.stopTimes = stopRowCount[0];
            r.quarantined = quarantined[0];
            r.tooShort = tooShort[0];
            r.otherErrors = other[0];
            peak = Math.max(peak, peakBox[0]);
            r.writeSec = smallWrite;

            t = System.nanoTime();
            setStatus("בונה אינדקס ובודק...");
            db.execSQL("CREATE INDEX trip_by_service ON trips(service)");
            android.database.Cursor cur = db.rawQuery("PRAGMA integrity_check", null);
            String check = cur.moveToFirst() ? cur.getString(0) : "?";
            cur.close();
            out.append("בדיקת תקינות SQLite: ").append(check).append("\n");
            r.indexSec = (System.nanoTime() - t) / 1e9;
            db.close();

            r.dbBytes = dbFile.length();
            long used = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
            r.peakMb = Math.max(peak, used) / 1048576.0;
            r.totalSec = (System.nanoTime() - tAll) / 1e9;
        }
        return r;
    }

    private static void flushTrip(int[] state, int[] stopBuf, byte[] flagBuf, ByteArrayOutputStream times,
                                  int tid, ArrayList<String> tripSource, ArrayList<String> tripService,
                                  ArrayList<String> tripRoute, ArrayList<Integer> tripShape,
                                  ArrayList<String> tripDirection, HashMap<String, Integer> stopDense,
                                  PatternTable patterns, SQLiteStatement insPattern, SQLiteStatement insTrip,
                                  int[] tripsWritten, long[] stopRows, long[] quarantined, long[] tooShort) {
        if (tid < 0) return;
        if (state[0] == -1000) {
            quarantined[0]++;
            return;
        }
        int count = state[0];
        if (count < 2) {
            if (count > 0) tooShort[0]++;
            return;
        }
        String route = tripRoute.get(tid);
        String dir = tripDirection.get(tid);
        int[] stopIds = Arrays.copyOf(stopBuf, count);
        byte[] flags = Arrays.copyOf(flagBuf, count);
        int pid = patterns.intern(route, dir, stopIds, flags);
        if (patterns.fresh) {
            byte[] stopsBlob = new byte[count * 4];
            for (int i = 0; i < count; i++) {
                int v = stopIds[i];
                stopsBlob[i * 4] = (byte) (v >>> 24);
                stopsBlob[i * 4 + 1] = (byte) (v >>> 16);
                stopsBlob[i * 4 + 2] = (byte) (v >>> 8);
                stopsBlob[i * 4 + 3] = (byte) v;
            }
            insPattern.clearBindings();
            insPattern.bindLong(1, pid);
            insPattern.bindLong(2, count);
            insPattern.bindBlob(3, stopsBlob);
            insPattern.bindBlob(4, flags);
            insPattern.executeInsert();
        }
        insTrip.clearBindings();
        insTrip.bindLong(1, tripsWritten[0]);
        insTrip.bindString(2, tripSource.get(tid));
        insTrip.bindString(3, tripService.get(tid));
        insTrip.bindString(4, route);
        int shape = tripShape.get(tid);
        if (shape < 0) insTrip.bindNull(5);
        else insTrip.bindLong(5, shape);
        insTrip.bindLong(6, pid);
        insTrip.bindLong(7, state[3]);
        insTrip.bindLong(8, state[2]);
        insTrip.bindBlob(9, times.toByteArray());
        insTrip.executeInsert();
        tripsWritten[0]++;
        stopRows[0] += count;
    }

    // ------------------------------------------------------------- helpers

    private interface LineHandler {
        void line(byte[] buf, int start, int end);
    }

    private static void forEachLine(ZipFile zf, String name, boolean skipHeader, LineHandler h) throws IOException {
        ZipEntry e = zf.getEntry(name);
        if (e == null) throw new IOException("missing " + name);
        byte[] buf = new byte[1 << 20];
        int len = 0;
        boolean first = skipHeader;
        try (InputStream in = new BufferedInputStream(zf.getInputStream(e), 1 << 16)) {
            int n;
            while ((n = in.read(buf, len, buf.length - len)) > 0) {
                int end = len + n;
                int start = 0;
                for (int i = 0; i < end; i++) {
                    if (buf[i] != '\n') continue;
                    if (first) {
                        first = false;
                    } else if (i > start) {
                        int s = start;
                        if (i > s && buf[s] == (byte) 0xEF) s += 3;
                        h.line(buf, s, i);
                    }
                    start = i + 1;
                }
                int rem = end - start;
                System.arraycopy(buf, start, buf, 0, rem);
                len = rem;
            }
        }
    }

    private interface CsvHandler {
        void row(List<String> fields);
    }

    private static void readCsv(ZipFile zf, String name, CsvHandler h) throws IOException {
        ZipEntry e = zf.getEntry(name);
        if (e == null) return;
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(zf.getInputStream(e), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            boolean first = true;
            while ((line = r.readLine()) != null) {
                if (first) {
                    first = false;
                    if (!line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1);
                    continue;
                }
                if (line.isEmpty()) continue;
                h.row(splitCsv(line));
            }
        }
    }

    private static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>(10);
        StringBuilder sb = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (q) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        sb.append('"');
                        i++;
                    } else {
                        q = false;
                    }
                } else {
                    sb.append(ch);
                }
            } else if (ch == '"') {
                q = true;
            } else if (ch == ',') {
                out.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(ch);
            }
        }
        out.add(sb.toString());
        return out;
    }

    private static int indexOf(byte[] b, int from, int to, byte c) {
        for (int i = from; i < to; i++) if (b[i] == c) return i;
        return -1;
    }

    private static int secs(byte[] b, int from, int to) {
        if (to - from < 8) return -1;
        int h = (b[from] - '0') * 10 + (b[from + 1] - '0');
        int m = (b[from + 3] - '0') * 10 + (b[from + 4] - '0');
        int s = (b[from + 6] - '0') * 10 + (b[from + 7] - '0');
        if (h < 0 || m < 0 || m > 59 || s < 0 || s > 59) return -1;
        int v = h * 3600 + m * 60 + s;
        return v < 259200 ? v : -1;
    }

    private static int parseInt(byte[] b, int from, int to) {
        if (to <= from) return 0;
        int v = 0;
        for (int i = from; i < to; i++) {
            if (b[i] < '0' || b[i] > '9') return -1;
            v = v * 10 + (b[i] - '0');
            if (v > 1_000_000_000) return -1;
        }
        return v;
    }

    private static int lookupStop(HashMap<String, Integer> map, byte[] b, int from, int len) {
        if (len <= 0) return -1;
        String key = new String(b, from, len, StandardCharsets.UTF_8);
        Integer v = map.get(key);
        return v == null ? -1 : v;
    }

    private static long ymd(String s) {
        if (s == null || s.length() != 8) return -1;
        try {
            int y = Integer.parseInt(s.substring(0, 4));
            int m = Integer.parseInt(s.substring(4, 6));
            int d = Integer.parseInt(s.substring(6, 8));
            java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
            c.clear();
            c.set(y, m - 1, d);
            return c.getTimeInMillis() / 86400000L;
        } catch (Exception e) {
            return -1;
        }
    }

    private static String dayString(int days) {
        java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        c.clear();
        c.setTimeInMillis(days * 86400000L);
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(java.util.Calendar.YEAR),
                c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH));
    }

    private static int isoWeekday(int days) {
        int dow = (int) ((days + 3) % 7); // 1970-01-01 = Thursday
        if (dow < 0) dow += 7;
        return dow + 1;
    }

    private static void writeVarint(ByteArrayOutputStream out, int v) {
        if (v < 0) v = 0;
        while (v >= 0x80) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }

    /** trip_id -> dense int, byte-keyed open addressing (no String per row). */
    private static final class IntTable {
        private byte[] pool = new byte[1 << 23];
        private int poolLen;
        private int[] start = new int[1 << 12];
        private int[] len = new int[1 << 12];
        private int[] hash;
        private int count;

        IntTable(int cap) {
            hash = new int[cap];
            Arrays.fill(hash, -1);
        }

        int lookup(byte[] b, int off, int n) {
            if (n <= 0) return -1;
            int h = h(b, off, n) & (hash.length - 1);
            while (hash[h] != -1) {
                int id = hash[h];
                if (len[id] == n && eq(pool, start[id], b, off, n)) return id;
                h = (h + 1) & (hash.length - 1);
            }
            return -1;
        }

        int intern(String s) {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            int existing = lookup(b, 0, b.length);
            if (existing >= 0) return existing;
            int h = h(b, 0, b.length) & (hash.length - 1);
            while (hash[h] != -1) h = (h + 1) & (hash.length - 1);
            if (count == start.length) {
                start = Arrays.copyOf(start, count * 2);
                len = Arrays.copyOf(len, count * 2);
            }
            if (poolLen + b.length > pool.length) {
                pool = Arrays.copyOf(pool, Math.max(pool.length * 2, poolLen + b.length));
            }
            System.arraycopy(b, 0, pool, poolLen, b.length);
            start[count] = poolLen;
            len[count] = b.length;
            poolLen += b.length;
            hash[h] = count;
            int id = count++;
            if (count * 10 > hash.length * 6) rehash();
            return id;
        }

        private void rehash() {
            int[] nh = new int[hash.length * 2];
            Arrays.fill(nh, -1);
            for (int id = 0; id < count; id++) {
                int h = h(pool, start[id], len[id]) & (nh.length - 1);
                while (nh[h] != -1) h = (h + 1) & (nh.length - 1);
                nh[h] = id;
            }
            hash = nh;
        }

        private static int h(byte[] b, int off, int n) {
            int x = 0x811C9DC5;
            for (int i = 0; i < n; i++) {
                x ^= (b[off + i] & 0xFF);
                x *= 16777619;
            }
            return x & 0x7FFFFFFF;
        }

        private static boolean eq(byte[] a, int ao, byte[] b, int bo, int n) {
            for (int i = 0; i < n; i++) if (a[ao + i] != b[bo + i]) return false;
            return true;
        }
    }

    /** (route, direction, stop sequence, flags) -> pattern id. */
    private static final class PatternTable {
        private final int[] hash;
        private final ArrayList<int[]> stops = new ArrayList<>();
        private final ArrayList<byte[]> flags = new ArrayList<>();
        private final ArrayList<String> route = new ArrayList<>();
        private final ArrayList<String> dir = new ArrayList<>();
        int count;
        boolean fresh;

        PatternTable(int cap) {
            hash = new int[cap];
            Arrays.fill(hash, -1);
        }

        int intern(String r, String d, int[] st, byte[] fl) {
            fresh = false;
            int h = mix(r, d, st, fl) & (hash.length - 1);
            while (hash[h] != -1) {
                int id = hash[h];
                if (route.get(id).equals(r) && dir.get(id).equals(d)
                        && Arrays.equals(stops.get(id), st) && Arrays.equals(flags.get(id), fl)) {
                    return id;
                }
                h = (h + 1) & (hash.length - 1);
            }
            route.add(r);
            dir.add(d);
            stops.add(st);
            flags.add(fl);
            hash[h] = count;
            fresh = true;
            return count++;
        }

        private static int mix(String r, String d, int[] st, byte[] fl) {
            int x = 0x811C9DC5;
            for (int i = 0; i < r.length(); i++) {
                x ^= r.charAt(i);
                x *= 16777619;
            }
            for (int i = 0; i < d.length(); i++) {
                x ^= d.charAt(i);
                x *= 16777619;
            }
            for (int v : st) {
                x ^= v;
                x *= 16777619;
            }
            for (byte v : fl) {
                x ^= v;
                x *= 16777619;
            }
            return x & 0x7FFFFFFF;
        }
    }
}
