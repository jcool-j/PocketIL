package io.github.jcool_j.pocketil.gtfstest;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Builds the PocketIL transit pack timetable (timetable.sqlite, schema 3) from the official GTFS zip.
 *
 * The rules are those of pipeline/transit/stage_feed.py + compact_private.py on
 * branch feature/offline-transit:
 *  - stop_times grouped per trip, trips must have strictly increasing stop_sequence, valid times,
 *    arrival <= departure and arrival >= previous departure; otherwise the trip is quarantined.
 *  - trips with fewer than two stops are dropped.
 *  - patterns deduplicated by (route, direction, stop sequence, boarding/alighting flags).
 *  - times stored as varint deltas (arrival - previous departure, departure - arrival).
 *  - stops, routes, fares and service days as in the compact schema.
 *
 * Storage is abstracted so the identical code runs against Android's SQLiteDatabase on the phone
 * and against JDBC SQLite on the host, which is how the port is verified against the pipeline.
 */
public final class PackBuilder {

    public interface Db {
        void exec(String sql) throws Exception;
        Stmt prepare(String sql) throws Exception;
        void begin() throws Exception;
        void markSuccess() throws Exception;
        void commit() throws Exception;
        String integrityCheck() throws Exception;
        void close() throws Exception;
    }

    public interface Stmt {
        void bindLong(int i, long v) throws Exception;
        void bindString(int i, String v) throws Exception;
        void bindDouble(int i, double v) throws Exception;
        void bindBlob(int i, byte[] v) throws Exception;
        void bindNull(int i) throws Exception;
        void execute() throws Exception;
        void clear() throws Exception;
    }

    public interface Progress {
        void status(String text);
    }

    public static final class Pack {
        public long trips, patterns, stopTimes, stops, routes, fares, dateService, regularDays;
        public long quarantined, tooShort, unknownTrip, badStop, badTime, badSeq, badOrder;
        public String firstDay, lastDay, integrity;
        public double shapesSec, smallSec, serviceSec, parseSec, writeSec, indexSec, totalSec;
        public long dbBytes;
    }

    private static final String[] WEEKDAYS = {"monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"};

    private PackBuilder() {
    }

    public static Pack build(File zip, Db db, Progress progress) throws Exception {
        Pack r = new Pack();
        long tAll = System.nanoTime();
        try (ZipFile zf = new ZipFile(zip)) {
            // ---- shapes: distinct ids, dense in sorted order (pipeline: SELECT DISTINCT id ORDER BY id)
            long t = System.nanoTime();
            say(progress, "קורא shapes...");
            HashSet<String> shapeSet = new HashSet<>();
            forEachLine(zf, "shapes.txt", (b, s, e) -> {
                int c = indexOf(b, s, e, (byte) ',');
                if (c > s) shapeSet.add(new String(b, s, c - s, StandardCharsets.UTF_8));
            });
            String[] shapeIds = shapeSet.toArray(new String[0]);
            Arrays.sort(shapeIds);
            HashMap<String, Integer> shapeIdx = new HashMap<>(shapeIds.length * 2);
            for (int i = 0; i < shapeIds.length; i++) shapeIdx.put(shapeIds[i], i);
            r.shapesSec = secs(t);

            // ---- small files
            t = System.nanoTime();
            say(progress, "קורא stops, routes, trips, calendar...");
            List<String[]> stopRows = new ArrayList<>();
            readCsv(zf, "stops.txt", (row, header) -> {
                String id = at(row, header, "stop_id");
                if (id == null || id.isEmpty()) return;
                stopRows.add(new String[]{id, at(row, header, "stop_name"),
                        at(row, header, "stop_lat"), at(row, header, "stop_lon"),
                        at(row, header, "zone_id")});
            });
            String[][] stops = stopRows.toArray(new String[0][]);
            Arrays.sort(stops, (a, b) -> a[0].compareTo(b[0]));
            HashMap<String, Integer> stopDense = new HashMap<>(stops.length * 2);
            for (int i = 0; i < stops.length; i++) stopDense.put(stops[i][0], i);
            r.stops = stops.length;

            List<String[]> routeRows = new ArrayList<>();
            readCsv(zf, "routes.txt", (row, header) -> {
                String id = at(row, header, "route_id");
                if (id == null || id.isEmpty()) return;
                routeRows.add(new String[]{id, at(row, header, "agency_id"),
                        at(row, header, "route_short_name")});
            });
            String[][] routes = routeRows.toArray(new String[0][]);
            r.routes = routes.length;

            List<String[]> fareRows = new ArrayList<>();
            readCsv(zf, "fare_attributes.txt", (row, header) -> {
                String id = at(row, header, "fare_id");
                String price = at(row, header, "price");
                String currency = at(row, header, "currency_type");
                if (id == null || price == null || currency == null) return;
                String agency = at(row, header, "agency_id");
                if (agency != null && agency.isEmpty()) agency = null;
                long minor;
                try {
                    minor = Math.round(Double.parseDouble(price) * 100.0);
                } catch (Exception ex) {
                    return;
                }
                fareRows.add(new String[]{id, agency, Long.toString(minor), currency});
            });
            r.fares = fareRows.size();

            // ---- calendar -> (service, day) pairs
            HashMap<String, Integer> serviceIdx = new HashMap<>();
            List<String> serviceIds = new ArrayList<>();
            final ArrayList<int[]> pairs = new ArrayList<>();
            readCsv(zf, "calendar.txt", (row, header) -> {
                String sid = at(row, header, "service_id");
                if (sid == null || sid.isEmpty()) return;
                Integer si = serviceIdx.get(sid);
                if (si == null) {
                    si = serviceIds.size();
                    serviceIdx.put(sid, si);
                    serviceIds.add(sid);
                }
                int[] flags = new int[7];
                for (int k = 0; k < 7; k++) flags[k] = "1".equals(at(row, header, WEEKDAYS[k])) ? 1 : 0;
                long start = ymd(at(row, header, "start_date"));
                long end = ymd(at(row, header, "end_date"));
                if (start < 0 || end < start) return;
                for (long d = start; d <= end; d++) {
                    int dow = isoWeekday((int) d);
                    if (flags[dow - 1] == 1) pairs.add(new int[]{si, (int) d});
                }
            });

            // ---- trips (columns: route_id, service_id, trip_id, headsign, direction_id, shape_id, ...)
            IntTable tripIds = new IntTable(1 << 20);
            final ArrayList<String> tripSource = new ArrayList<>();
            final ArrayList<String> tripRoute = new ArrayList<>();
            final ArrayList<String> tripService = new ArrayList<>();
            final ArrayList<Integer> tripShape = new ArrayList<>();
            final ArrayList<String> tripDirection = new ArrayList<>();
            readCsv(zf, "trips.txt", (row, header) -> {
                String tripId = at(row, header, "trip_id");
                String routeId = at(row, header, "route_id");
                String serviceId = at(row, header, "service_id");
                if (tripId == null || tripId.isEmpty() || routeId == null || serviceId == null) return;
                if (tripIds.lookup(tripId) >= 0) return;
                tripIds.intern(tripId);
                tripSource.add(tripId);
                tripRoute.add(routeId);
                tripService.add(serviceId);
                String shape = at(row, header, "shape_id");
                tripShape.add(shape == null || shape.isEmpty() ? -1 : shapeIdx.getOrDefault(shape, -1));
                String dir = at(row, header, "direction_id");
                tripDirection.add(dir == null ? "" : dir);
            });
            r.smallSec = secs(t);

            // ---- schema
            t = System.nanoTime();
            say(progress, "כותב טבלאות קטנות...");
            db.exec("CREATE TABLE status(publication_eligible INTEGER CHECK(publication_eligible=0), version INTEGER)");
            db.exec("CREATE TABLE coverage(first TEXT,last TEXT)");
            db.exec("CREATE TABLE regular_dates(day TEXT PRIMARY KEY, weekday INTEGER)");
            db.exec("CREATE TABLE date_service(day TEXT,service TEXT,PRIMARY KEY(day,service)) WITHOUT ROWID");
            db.exec("CREATE TABLE patterns(id INTEGER PRIMARY KEY, count INTEGER, stops BLOB, flags BLOB)");
            db.exec("CREATE TABLE trips(id INTEGER PRIMARY KEY, source_id TEXT, service TEXT, route TEXT, shape INTEGER, pattern INTEGER, first_departure INTEGER, last_arrival INTEGER, times BLOB)");
            db.exec("CREATE TABLE stops(id INTEGER PRIMARY KEY, global_id TEXT, lat REAL, lon REAL, label TEXT, zone TEXT)");
            db.exec("CREATE TABLE routes(id TEXT PRIMARY KEY, agency TEXT, label TEXT)");
            db.exec("CREATE TABLE fares(id TEXT PRIMARY KEY, agency TEXT, minor INTEGER, currency TEXT)");

            int[] svc = new int[pairs.size()];
            int[] day = new int[pairs.size()];
            for (int i = 0; i < pairs.size(); i++) {
                svc[i] = pairs.get(i)[0];
                day[i] = pairs.get(i)[1];
            }
            Integer[] order = new Integer[pairs.size()];
            for (int i = 0; i < order.length; i++) order[i] = i;
            Arrays.sort(order, (a, b) -> day[a] != day[b]
                    ? Integer.compare(day[a], day[b]) : Integer.compare(svc[a], svc[b]));

            int first = Integer.MAX_VALUE, last = Integer.MIN_VALUE;
            HashSet<Integer> regular = new HashSet<>();
            for (int d : day) {
                if (d < first) first = d;
                if (d > last) last = d;
                regular.add(d);
            }
            r.firstDay = dayString(first);
            r.lastDay = dayString(last);
            r.dateService = pairs.size();
            r.regularDays = regular.size();

            db.begin();
            Stmt st = db.prepare("INSERT INTO status VALUES(0,3)");
            st.execute();
            st = db.prepare("INSERT INTO coverage VALUES(?,?)");
            st.bindString(1, r.firstDay);
            st.bindString(2, r.lastDay);
            st.execute();

            st = db.prepare("INSERT INTO regular_dates VALUES(?,?)");
            for (int d : regular) {
                st.clear();
                st.bindString(1, dayString(d));
                st.bindLong(2, isoWeekday(d));
                st.execute();
            }
            st = db.prepare("INSERT INTO date_service VALUES(?,?)");
            for (int i = 0; i < order.length; i++) {
                st.clear();
                st.bindString(1, dayString(day[order[i]]));
                st.bindString(2, serviceIds.get(svc[order[i]]));
                st.execute();
            }
            st = db.prepare("INSERT INTO stops VALUES(?,?,?,?,?,?)");
            for (int i = 0; i < stops.length; i++) {
                st.clear();
                st.bindLong(1, i);
                st.bindString(2, stops[i][0]);
                try {
                    st.bindDouble(3, Double.parseDouble(stops[i][2]));
                    st.bindDouble(4, Double.parseDouble(stops[i][3]));
                } catch (Exception ex) {
                    st.bindNull(3);
                    st.bindNull(4);
                }
                st.bindString(5, stops[i][1] == null ? "" : stops[i][1]);
                if (stops[i][4] == null || stops[i][4].isEmpty()) st.bindNull(6);
                else st.bindString(6, stops[i][4]);
                st.execute();
            }
            st = db.prepare("INSERT INTO routes VALUES(?,?,?)");
            for (String[] rt : routes) {
                st.clear();
                st.bindString(1, rt[0]);
                if (rt[1] == null || rt[1].isEmpty()) st.bindNull(2);
                else st.bindString(2, rt[1]);
                if (rt[2] == null) st.bindNull(3);
                else st.bindString(3, rt[2]);
                st.execute();
            }
            st = db.prepare("INSERT INTO fares VALUES(?,?,?,?)");
            for (String[] f : fareRows) {
                st.clear();
                st.bindString(1, f[0]);
                if (f[1] == null) st.bindNull(2);
                else st.bindString(2, f[1]);
                st.bindLong(3, Long.parseLong(f[2]));
                st.bindString(4, f[3]);
                st.execute();
            }
            db.markSuccess();
            db.commit();
            r.writeSec = secs(t);

            // ---- stop_times -> patterns + trips
            t = System.nanoTime();
            say(progress, "מפרק stop_times ובונה דפוסים...");
            Stmt insPattern = db.prepare("INSERT INTO patterns VALUES(?,?,?,?)");
            Stmt insTrip = db.prepare("INSERT INTO trips VALUES(?,?,?,?,?,?,?,?,?)");
            db.begin();

            PatternTable patterns = new PatternTable(1 << 14);
            TripState s = new TripState();
            final long[] tripsWritten = {0};
            final long[] stopRowCount = {0};
            final long[] rowsSeen = {0};
            final long[] lastPost = {0};

            forEachLine(zf, "stop_times.txt", (b, start, end) -> {
                int c1 = indexOf(b, start, end, (byte) ',');
                if (c1 < 0) return;
                int c2 = indexOf(b, c1 + 1, end, (byte) ',');
                if (c2 < 0) return;
                int c3 = indexOf(b, c2 + 1, end, (byte) ',');
                if (c3 < 0) return;
                int c4 = indexOf(b, c3 + 1, end, (byte) ',');
                if (c4 < 0) return;
                int c5 = indexOf(b, c4 + 1, end, (byte) ',');
                int pickEnd = c5 < 0 ? end : c5;
                int c6 = c5 < 0 ? -1 : indexOf(b, c5 + 1, end, (byte) ',');
                int dropEnd = c6 < 0 ? end : c6;

                rowsSeen[0]++;
                int tid = tripIds.lookup(b, start, c1 - start);
                if (tid != s.tid) {
                    if (s.tid >= 0) {
                        flush(s, patterns, insPattern, insTrip, tripsWritten, stopRowCount, r,
                                tripSource, tripRoute, tripService, tripShape, tripDirection);
                    }
                    s.reset(tid);
                }
                if (tid < 0) {
                    r.unknownTrip++;
                    return;
                }
                if (s.poisoned) return;
                int a = time(b, c1 + 1, c2);
                int d = time(b, c2 + 1, c3);
                if (a < 0 || d < 0) {
                    s.poisoned = true;
                    r.badTime++;
                    return;
                }
                int stop = lookupStop(stopDense, b, c3 + 1, c4 - c3 - 1);
                if (stop < 0) {
                    s.poisoned = true;
                    r.badStop++;
                    return;
                }
                int seq = integer(b, c4 + 1, c5);
                int pick = integer(b, c5 + 1, pickEnd);
                int drop = integer(b, c6 + 1, dropEnd);
                if (seq < 0) {
                    s.poisoned = true;
                    r.badSeq++;
                    return;
                }
                if (seq <= s.priorSeq || a > d || (s.priorDep >= 0 && a < s.priorDep)) {
                    s.poisoned = true;
                    r.badOrder++;
                    return;
                }
                if (s.count >= s.stopBuf.length) {
                    s.poisoned = true;
                    return;
                }
                if (s.count == 0) s.firstDeparture = d;
                s.stopBuf[s.count] = stop;
                s.flagBuf[s.count] = (byte) ((pick == 0 ? 1 : 0) | (drop == 0 ? 2 : 0));
                varint(s.times, s.priorDep < 0 ? a : a - s.priorDep);
                varint(s.times, d - a);
                s.priorSeq = seq;
                s.priorDep = d;
                s.lastArrival = a;
                s.count++;

                if ((rowsSeen[0] & 0x3FFFF) == 0) {
                    long now = System.nanoTime();
                    if (now - lastPost[0] > 300_000_000L) {
                        lastPost[0] = now;
                        say(progress, String.format(Locale.US, "מפרק... %,d שורות, %,d נסיעות",
                                rowsSeen[0], tripsWritten[0]));
                    }
                }
            });
            if (s.tid >= 0) {
                flush(s, patterns, insPattern, insTrip, tripsWritten, stopRowCount, r,
                        tripSource, tripRoute, tripService, tripShape, tripDirection);
            }
            db.markSuccess();
            db.commit();
            r.parseSec = secs(t);
            r.trips = tripsWritten[0];
            r.patterns = patterns.count;
            r.stopTimes = stopRowCount[0];

            t = System.nanoTime();
            say(progress, "בונה אינדקס ובודק...");
            db.exec("CREATE INDEX trip_by_service ON trips(service)");
            r.integrity = db.integrityCheck();
            r.indexSec = secs(t);
            r.dbBytes = -1;
        }
        r.totalSec = secs(tAll);
        return r;
    }

    private static void flush(TripState s, PatternTable patterns, Stmt insPattern, Stmt insTrip,
                              long[] tripsWritten, long[] stopRows, Pack r,
                              ArrayList<String> tripSource, ArrayList<String> tripRoute,
                              ArrayList<String> tripService, ArrayList<Integer> tripShape,
                              ArrayList<String> tripDirection) throws Exception {
        if (s.tid < 0) return;
        if (s.poisoned) {
            r.quarantined++;
            return;
        }
        int count = s.count;
        if (count < 2) {
            if (count > 0) r.tooShort++;
            return;
        }
        String route = tripRoute.get(s.tid);
        String dir = tripDirection.get(s.tid);
        int[] stopIds = Arrays.copyOf(s.stopBuf, count);
        byte[] flags = Arrays.copyOf(s.flagBuf, count);
        int pid = patterns.intern(route, dir, stopIds, flags);
        if (patterns.fresh) {
            byte[] blob = new byte[count * 4];
            for (int i = 0; i < count; i++) {
                int v = stopIds[i];
                blob[i * 4] = (byte) (v >>> 24);
                blob[i * 4 + 1] = (byte) (v >>> 16);
                blob[i * 4 + 2] = (byte) (v >>> 8);
                blob[i * 4 + 3] = (byte) v;
            }
            insPattern.clear();
            insPattern.bindLong(1, pid);
            insPattern.bindLong(2, count);
            insPattern.bindBlob(3, blob);
            insPattern.bindBlob(4, flags);
            insPattern.execute();
        }
        insTrip.clear();
        insTrip.bindLong(1, tripsWritten[0]);
        insTrip.bindString(2, tripSource.get(s.tid));
        insTrip.bindString(3, tripService.get(s.tid));
        insTrip.bindString(4, route);
        int shape = tripShape.get(s.tid);
        if (shape < 0) insTrip.bindNull(5);
        else insTrip.bindLong(5, shape);
        insTrip.bindLong(6, pid);
        insTrip.bindLong(7, s.firstDeparture);
        insTrip.bindLong(8, s.lastArrival);
        insTrip.bindBlob(9, s.times.toByteArray());
        insTrip.execute();
        tripsWritten[0]++;
        stopRows[0] += count;
    }

    private static final class TripState {
        int tid = -1, count, priorSeq = -1, priorDep = -1, firstDeparture, lastArrival;
        boolean poisoned;
        final int[] stopBuf = new int[1024];
        final byte[] flagBuf = new byte[1024];
        final ByteArrayOutputStream times = new ByteArrayOutputStream(256);

        void reset(int newTid) {
            tid = newTid;
            count = 0;
            priorSeq = -1;
            priorDep = -1;
            firstDeparture = 0;
            lastArrival = 0;
            poisoned = false;
            times.reset();
        }
    }

    // ------------------------------------------------------------------ helpers

    private static void say(Progress p, String s) {
        if (p != null) p.status(s);
    }

    private static double secs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1e9;
    }

    private interface LineHandler {
        void line(byte[] buf, int start, int end) throws Exception;
    }

    private static void forEachLine(ZipFile zf, String name, LineHandler h) throws Exception {
        ZipEntry e = zf.getEntry(name);
        if (e == null) throw new IOException("missing " + name);
        byte[] buf = new byte[1 << 20];
        int len = 0;
        boolean first = true;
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
                        if (i > s + 2 && buf[s] == (byte) 0xEF) s += 3;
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
        void row(List<String> fields, List<String> header);
    }

    private static int col(List<String> header, String name) {
        return header == null ? -1 : header.indexOf(name);
    }

    private static String at(List<String> row, List<String> header, String name) {
        int i = col(header, name);
        return i >= 0 && i < row.size() ? row.get(i) : null;
    }

    private static void readCsv(ZipFile zf, String name, CsvHandler h) throws IOException {
        ZipEntry e = zf.getEntry(name);
        if (e == null) return;
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(zf.getInputStream(e), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            List<String> header = null;
            while ((line = r.readLine()) != null) {
                if (!line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1);
                if (header == null) {
                    header = splitCsv(line);
                    continue;
                }
                if (line.isEmpty()) continue;
                h.row(splitCsv(line), header);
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

    private static int time(byte[] b, int from, int to) {
        if (to - from < 8) return -1;
        int h = (b[from] - '0') * 10 + (b[from + 1] - '0');
        int m = (b[from + 3] - '0') * 10 + (b[from + 4] - '0');
        int s = (b[from + 6] - '0') * 10 + (b[from + 7] - '0');
        if (h < 0 || m < 0 || m > 59 || s < 0 || s > 59) return -1;
        int v = h * 3600 + m * 60 + s;
        return v < 259200 ? v : -1;
    }

    private static int integer(byte[] b, int from, int to) {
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
        Integer v = map.get(new String(b, from, len, StandardCharsets.UTF_8));
        return v == null ? -1 : v;
    }

    static long ymd(String s) {
        if (s == null || s.length() != 8) return -1;
        try {
            int y = Integer.parseInt(s.substring(0, 4));
            int m = Integer.parseInt(s.substring(4, 6));
            int d = Integer.parseInt(s.substring(6, 8));
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.clear();
            c.set(y, m - 1, d);
            return c.getTimeInMillis() / 86400000L;
        } catch (Exception e) {
            return -1;
        }
    }

    static String dayString(int days) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.clear();
        c.setTimeInMillis(days * 86400000L);
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR),
                c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    static int isoWeekday(int days) {
        int dow = (int) ((days + 3) % 7); // 1970-01-01 was a Thursday
        if (dow < 0) dow += 7;
        return dow + 1;
    }

    private static void varint(ByteArrayOutputStream out, int v) {
        if (v < 0) v = 0;
        while (v >= 0x80) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }

    static final class IntTable {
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

        int lookup(String s) {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            return lookup(b, 0, b.length);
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

    static final class PatternTable {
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
