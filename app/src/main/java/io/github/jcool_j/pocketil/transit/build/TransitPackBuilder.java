package io.github.jcool_j.pocketil.transit.build;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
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
public final class TransitPackBuilder {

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

    /** Points written to the last geometry.bin; reported for cross-checks. */
    public static long lastShapePoints;

    public static final class Pack {
        public long trips, patterns, stopTimes, stops, routes, fares, dateService, regularDays;
        public long quarantined, tooShort, unknownTrip, badStop, badTime, badSeq, badOrder;
        public long shapes, shapePoints, fareRules, fareGroups, fareAttributes;
        public long faresBytes, geometryBytes;
        public String firstDay, lastDay, integrity;
        public double shapesSec, smallSec, serviceSec, parseSec, writeSec, indexSec, totalSec;
        public long dbBytes;
    }

    private static final String[] WEEKDAYS = {"monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"};

    private TransitPackBuilder() {
    }

    public static Pack build(File zip, Db db, File outDir, Progress progress) throws Exception {
        Pack r = new Pack();
        long tAll = System.nanoTime();
        try (ZipFile zf = new ZipFile(zip)) {
            // ---- shapes: distinct ids, dense in sorted order (pipeline: SELECT DISTINCT id ORDER BY id),
            // every point kept delta-encoded so geometry.bin matches the timetable's shape ids.
            long t = System.nanoTime();
            say(progress, "קורא shapes...");
            String[] shapeHeader = readHeader(zf, "shapes.txt");
            final int sId = requireColumn(shapeHeader, "shape_id", "shapes.txt");
            final int sLat = requireColumn(shapeHeader, "shape_pt_lat", "shapes.txt");
            final int sLon = requireColumn(shapeHeader, "shape_pt_lon", "shapes.txt");
            final int sWant = Math.max(sId, Math.max(sLat, sLon)) + 1;
            final int[] sFields = new int[Math.max(sWant, 4) * 2];
            final ShapeTable shapes = new ShapeTable();
            forEachLine(zf, "shapes.txt", (b, s, e) -> {
                int n = fields(b, s, e, sWant, sFields);
                if (n < sWant) throw new IOException("short shapes row");
                String id = new String(b, sFields[sId * 2], sFields[sId * 2 + 1] - sFields[sId * 2], StandardCharsets.UTF_8);
                if (id.isEmpty()) return;
                shapes.add(id, parseDouble(b, sFields[sLat * 2], sFields[sLat * 2 + 1]),
                        parseDouble(b, sFields[sLon * 2], sFields[sLon * 2 + 1]));
            });
            String[] shapeIds = shapes.sortedIds();
            HashMap<String, Integer> shapeIdx = new HashMap<>(shapeIds.length * 2);
            for (int i = 0; i < shapeIds.length; i++) shapeIdx.put(shapeIds[i], i);
            r.shapes = shapeIds.length;
            r.geometryBytes = writeGeometry(new File(outDir, "geometry.bin"), shapeIds, shapes);
            shapes.clear();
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
                if (!"ILS".equals(currency)) throw new IOException("unsupported fare currency");
                fareRows.add(new String[]{id, agency, Integer.toString(parsePrice(price)), currency});
            });
            r.fares = fareRows.size();

            // Dense fare attribute ids are assigned in byte order of the source id, as the pipeline does.
            final String[][] fareAttrs = fareRows.toArray(new String[0][]);
            Arrays.sort(fareAttrs, (a, b) -> a[0].compareTo(b[0]));
            final HashMap<String, int[]> attrById = new HashMap<>(fareAttrs.length * 2);
            final int[] farePrices = new int[fareAttrs.length];
            for (int i = 0; i < fareAttrs.length; i++) {
                int operator = fareAttrs[i][1] == null || fareAttrs[i][1].isEmpty()
                        ? 0 : canonicalInt(fareAttrs[i][1]);
                farePrices[i] = Integer.parseInt(fareAttrs[i][2]);
                attrById.put(fareAttrs[i][0], new int[]{i + 1, operator});
            }

            // ---- fare rules -> fares.pifr (pipeline: compact_fares.py, legacy schema)
            say(progress, "קורא fare_rules...");
            final FareRules rules = new FareRules();
            readCsv(zf, "fare_rules.txt", (row, header) -> rules.add(attrById,
                    at(row, header, "fare_id"), at(row, header, "route_id"),
                    at(row, header, "origin_id"), at(row, header, "destination_id"),
                    at(row, header, "contains_id")));
            r.fareRules = rules.size;
            r.fareAttributes = attrById.size();
            FareIndex fares = compileFares(attrById.size(), farePrices, rules);
            r.fareGroups = fares.groups;
            r.faresBytes = writeFareIndex(new File(outDir, "fares.pifr"), fares);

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
                if (stops[i][4] == null) st.bindNull(6);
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

            // Columns are resolved from the header: the ministry feed has reordered columns before.
            String[] stHeader = readHeader(zf, "stop_times.txt");
            final int cTrip = requireColumn(stHeader, "trip_id", "stop_times.txt");
            final int cArr = requireColumn(stHeader, "arrival_time", "stop_times.txt");
            final int cDep = requireColumn(stHeader, "departure_time", "stop_times.txt");
            final int cStop = requireColumn(stHeader, "stop_id", "stop_times.txt");
            final int cSeq = requireColumn(stHeader, "stop_sequence", "stop_times.txt");
            final int cPick = columnOr(stHeader, "pickup_type");
            final int cDrop = columnOr(stHeader, "drop_off_type");
            final int stWant = Math.max(Math.max(cTrip, cArr), Math.max(Math.max(cDep, cStop),
                    Math.max(cSeq, Math.max(cPick, cDrop)))) + 1;
            final int[] stF = new int[stWant * 2];
            final int stNeed = Math.max(Math.max(cTrip, cArr), Math.max(Math.max(cDep, cStop), cSeq)) + 1;

            forEachLine(zf, "stop_times.txt", (b, start, end) -> {
                int nf = fields(b, start, end, stWant, stF);
                if (nf < stNeed) return;

                rowsSeen[0]++;
                int tid = tripIds.lookup(b, stF[cTrip * 2], stF[cTrip * 2 + 1] - stF[cTrip * 2]);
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
                int a = time(b, stF[cArr * 2], stF[cArr * 2 + 1]);
                int d = time(b, stF[cDep * 2], stF[cDep * 2 + 1]);
                if (a < 0 || d < 0) {
                    s.poisoned = true;
                    r.badTime++;
                    return;
                }
                int stop = lookupStop(stopDense, b, stF[cStop * 2], stF[cStop * 2 + 1] - stF[cStop * 2]);
                if (stop < 0) {
                    s.poisoned = true;
                    r.badStop++;
                    return;
                }
                int seq = integer(b, stF[cSeq * 2], stF[cSeq * 2 + 1]);
                int pick = cPick >= 0 && cPick < nf ? integer(b, stF[cPick * 2], stF[cPick * 2 + 1]) : 0;
                int drop = cDrop >= 0 && cDrop < nf ? integer(b, stF[cDrop * 2], stF[cDrop * 2 + 1]) : 0;
                if (seq < 0 || pick < 0 || pick > 3 || drop < 0 || drop > 3) {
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
            // Android rejects a commit with no open transaction (JDBC tolerates it),
            // so the index gets its own explicit transaction.
            db.begin();
            db.exec("CREATE INDEX trip_by_service ON trips(service)");
            db.markSuccess();
            db.commit();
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
        void row(List<String> fields, List<String> header) throws Exception;
    }

    private static int col(List<String> header, String name) {
        return header == null ? -1 : header.indexOf(name);
    }

    private static String at(List<String> row, List<String> header, String name) {
        int i = col(header, name);
        return i >= 0 && i < row.size() ? row.get(i) : null;
    }

    private static void readCsv(ZipFile zf, String name, CsvHandler h) throws Exception {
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

    /** RFC4180 field splitting. A quote only opens a quoted field at the start of that
     * field, so names such as אשדוד_רובע ט"ו stay intact, as Python's csv reader does. */
    private static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>(10);
        StringBuilder sb = new StringBuilder();
        boolean quoted = false;
        boolean fieldStart = true;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        sb.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    sb.append(ch);
                }
            } else if (ch == ',') {
                out.add(sb.toString());
                sb.setLength(0);
                fieldStart = true;
            } else if (ch == '"' && fieldStart) {
                quoted = true;
                fieldStart = false;
            } else {
                sb.append(ch);
                fieldStart = false;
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
        int len = to - from;
        if (len < 7 || len > 8) return -1;
        if (b[to - 3] != ':' || b[to - 6] != ':') return -1;
        int h = 0;
        for (int i = from; i < to - 6; i++) {
            int c = b[i] - '0';
            if (c < 0 || c > 9) return -1;
            h = h * 10 + c;
        }
        int m = (b[to - 5] - '0') * 10 + (b[to - 4] - '0');
        int s = (b[to - 2] - '0') * 10 + (b[to - 1] - '0');
        if (m < 0 || m > 59 || s < 0 || s > 59) return -1;
        int v = h * 3600 + m * 60 + s;
        return v < 259200 ? v : -1;
    }

    private static int columnOr(String[] header, String name) {
        for (int i = 0; i < header.length; i++) if (name.equals(header[i])) return i;
        return -1;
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

    // ------------------------------------------------------------ shared parsing helpers

    private static String[] readHeader(ZipFile zf, String name) throws IOException {
        ZipEntry e = zf.getEntry(name);
        if (e == null) throw new IOException("missing " + name);
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(zf.getInputStream(e), StandardCharsets.UTF_8))) {
            String line = r.readLine();
            if (line == null) throw new IOException("empty " + name);
            if (!line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1);
            return splitCsv(line).toArray(new String[0]);
        }
    }

    private static int requireColumn(String[] header, String name, String file) throws IOException {
        for (int i = 0; i < header.length; i++) if (name.equals(header[i])) return i;
        throw new IOException("missing column " + name + " in " + file);
    }

    /** Fills out[2i], out[2i+1] with field i's [start,end). Returns the field count. */
    private static int fields(byte[] b, int from, int to, int want, int[] out) {
        int n = 0, start = from;
        for (int i = from; i <= to; i++) {
            if (i != to && b[i] != ',') continue;
            if (n < want) {
                out[n * 2] = start;
                out[n * 2 + 1] = i;
            }
            n++;
            start = i + 1;
        }
        return n;
    }

    private static double parseDouble(byte[] b, int from, int to) throws IOException {
        if (to <= from) throw new IOException("missing number");
        try {
            return Double.parseDouble(new String(b, from, to - from, StandardCharsets.US_ASCII));
        } catch (NumberFormatException e) {
            throw new IOException("invalid number");
        }
    }

    // ------------------------------------------------------------ geometry.bin (PIGM v1)

    private static final class ShapeGeo {
        final ByteArrayOutputStream deltas = new ByteArrayOutputStream(128);
        int count, lastY, lastX;

        void add(int y, int x) throws IOException {
            if (count >= 100_000) throw new IOException("shape too long");
            zigzag(deltas, y - lastY);
            zigzag(deltas, x - lastX);
            lastY = y;
            lastX = x;
            count++;
        }
    }

    private static final class ShapeTable {
        private final HashMap<String, ShapeGeo> map = new HashMap<>(1 << 15);

        void add(String id, double lat, double lon) throws IOException {
            if (!(lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180)) {
                throw new IOException("invalid shape point");
            }
            ShapeGeo g = map.get(id);
            if (g == null) {
                g = new ShapeGeo();
                map.put(id, g);
            }
            g.add(quantize(lat), quantize(lon));
        }

        String[] sortedIds() {
            String[] ids = map.keySet().toArray(new String[0]);
            Arrays.sort(ids);
            return ids;
        }

        ShapeGeo get(String id) {
            return map.get(id);
        }

        void clear() {
            map.clear();
        }
    }

    private static long writeGeometry(File out, String[] ids, ShapeTable shapes) throws IOException {
        if (ids.length < 1 || ids.length > 1_000_000) throw new IOException("unsupported shape count");
        long base = 12L + 8L * (ids.length + 1L);
        long[] offsets = new long[ids.length + 1];
        long payload = 0;
        lastShapePoints = 0;
        try (RandomAccessFile f = new RandomAccessFile(out, "rw")) {
            f.setLength(0);
            f.write(new byte[(int) base]);
            byte[] countBuf = new byte[5];
            for (int i = 0; i < ids.length; i++) {
                ShapeGeo g = shapes.get(ids[i]);
                if (g == null || g.count < 1) throw new IOException("empty shape");
                int n = varintBytes(countBuf, 0, g.count);
                f.write(countBuf, 0, n);
                byte[] body = g.deltas.toByteArray();
                f.write(body);
                payload += n + body.length;
                lastShapePoints += g.count;
                offsets[i + 1] = payload;
            }
            byte[] header = new byte[(int) base];
            header[0] = 'P';
            header[1] = 'I';
            header[2] = 'G';
            header[3] = 'M';
            le32(header, 4, 1);
            le32(header, 8, ids.length);
            for (int i = 0; i <= ids.length; i++) le64(header, 12 + i * 8, offsets[i]);
            f.seek(0);
            f.write(header);
        }
        return out.length();
    }

    private static int varintBytes(byte[] out, int at, int v) {
        int n = 0;
        while (v >= 0x80) {
            out[at + n++] = (byte) ((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out[at + n++] = (byte) v;
        return n;
    }

    private static void le32(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >>> 8);
        b[at + 2] = (byte) (v >>> 16);
        b[at + 3] = (byte) (v >>> 24);
    }

    private static void le64(byte[] b, int at, long v) {
        for (int i = 0; i < 8; i++) b[at + i] = (byte) (v >>> (8 * i));
    }

    /** GTFS microdegrees, rounded half-to-even exactly as Python's round() does. */
    private static int quantize(double v) {
        return (int) Math.rint(v * 1_000_000.0);
    }

    private static void zigzag(ByteArrayOutputStream out, int v) {
        varint(out, (v << 1) ^ (v >> 31));
    }

    // ------------------------------------------------------------ fares.pifr (PIFR v1)

    private static final class FareRules {
        private int[] agency = new int[1 << 12], route = new int[1 << 12], origin = new int[1 << 12],
                dest = new int[1 << 12], price = new int[1 << 12];
        int size;

        void add(HashMap<String, int[]> attrs, String fare, String routeId, String originId,
                 String destId, String contains) throws IOException {
            if (contains != null && !contains.isEmpty()) throw new IOException("unsupported fare zone rule");
            boolean hasRoute = routeId != null && !routeId.isEmpty();
            boolean hasOrigin = originId != null && !originId.isEmpty();
            boolean hasDest = destId != null && !destId.isEmpty();
            if (hasOrigin != hasDest || (!hasRoute && !hasOrigin)) throw new IOException("unsupported fare rule");
            int[] attribute = fare == null || fare.isEmpty() ? null : attrs.get(fare);
            if (size == agency.length) {
                int n = size * 2;
                agency = Arrays.copyOf(agency, n);
                route = Arrays.copyOf(route, n);
                origin = Arrays.copyOf(origin, n);
                dest = Arrays.copyOf(dest, n);
                price = Arrays.copyOf(price, n);
            }
            agency[size] = attribute == null ? 0 : attribute[1];
            route[size] = hasRoute ? canonicalInt(routeId) : 0;
            origin[size] = hasOrigin ? canonicalInt(originId) : 0;
            dest[size] = hasDest ? canonicalInt(destId) : 0;
            price[size] = attribute == null ? 0 : attribute[0];
            size++;
        }
    }

    private static final class FareIndex {
        int attributes, groups, entries, width;
        int[] prices;
        Ints groupRows;
        Ints dests;
        Ints ids;
    }

    private static final class Ints {
        int[] a;
        int n;

        Ints(int cap) {
            a = new int[Math.max(4, cap)];
        }

        void add(int v) {
            if (n == a.length) a = Arrays.copyOf(a, Math.max(8, a.length * 2));
            a[n++] = v;
        }

        int get(int i) {
            return a[i];
        }
    }

    private static FareIndex compileFares(int attributes, int[] prices, FareRules r) throws IOException {
        FareIndex f = new FareIndex();
        f.attributes = attributes;
        f.prices = prices;
        f.entries = r.size;
        if (attributes >= 65536) throw new IOException("too many fare attributes");
        int n = r.size;
        int[] order = new int[n];
        for (int i = 0; i < n; i++) order[i] = i;
        sortRules(order, r);
        int maxDest = 0;
        for (int i = 0; i < n; i++) if (r.dest[i] > maxDest) maxDest = r.dest[i];
        f.width = maxDest <= 65535 ? 2 : 4;
        f.groupRows = new Ints(1 << 12);
        f.dests = new Ints(n);
        f.ids = new Ints(n);
        int groups = 0;
        int countIndex = -1;
        for (int k = 0; k < n; k++) {
            int i = order[k];
            int a = r.agency[i], rt = r.route[i], o = r.origin[i], d = r.dest[i], p = r.price[i];
            if (k > 0) {
                int j = order[k - 1];
                if (r.agency[j] == a && r.route[j] == rt && r.origin[j] == o && r.dest[j] == d) {
                    throw new IOException("duplicate exact fare rule");
                }
            }
            boolean fresh = k == 0 || r.agency[order[k - 1]] != a
                    || r.route[order[k - 1]] != rt || r.origin[order[k - 1]] != o;
            if (fresh) {
                f.groupRows.add(a);
                f.groupRows.add(rt);
                f.groupRows.add(o);
                f.groupRows.add(f.dests.n);
                f.groupRows.add(0);
                countIndex = f.groupRows.n - 1;
                groups++;
            }
            f.dests.add(d);
            f.ids.add(p);
            f.groupRows.a[countIndex] = f.dests.n - f.groupRows.a[countIndex - 1];
        }
        f.groups = groups;
        return f;
    }

    private static void sortRules(int[] order, FareRules r) {
        int n = order.length;
        if (n < 2) return;
        int[] tmp = new int[n];
        for (int width = 1; width < n; width *= 2) {
            for (int lo = 0; lo < n; lo += 2 * width) {
                int mid = Math.min(lo + width, n), hi = Math.min(lo + 2 * width, n);
                int i = lo, j = mid, k = lo;
                while (i < mid && j < hi) {
                    if (compareRules(r, order[i], order[j]) <= 0) tmp[k++] = order[i++];
                    else tmp[k++] = order[j++];
                }
                while (i < mid) tmp[k++] = order[i++];
                while (j < hi) tmp[k++] = order[j++];
                System.arraycopy(tmp, lo, order, lo, hi - lo);
            }
        }
    }

    private static int compareRules(FareRules r, int x, int y) {
        if (r.agency[x] != r.agency[y]) return Integer.compare(r.agency[x], r.agency[y]);
        if (r.route[x] != r.route[y]) return Integer.compare(r.route[x], r.route[y]);
        if (r.origin[x] != r.origin[y]) return Integer.compare(r.origin[x], r.origin[y]);
        return Integer.compare(r.dest[x], r.dest[y]);
    }

    private static long writeFareIndex(File out, FareIndex f) throws IOException {
        int entries = f.dests.n;
        long size = 24L + 4L * f.attributes + 20L * f.groups
                + (long) entries * f.width + 2L * entries;
        if (size > Integer.MAX_VALUE) throw new IOException("fare index too large");
        byte[] data = new byte[(int) size];
        data[0] = 'P';
        data[1] = 'I';
        data[2] = 'F';
        data[3] = 'R';
        int at = put32(data, 4, 1);
        at = put32(data, at, f.width);
        at = put32(data, at, f.attributes);
        at = put32(data, at, f.groups);
        at = put32(data, at, entries);
        for (int i = 0; i < f.attributes; i++) at = put32(data, at, f.prices[i]);
        for (int i = 0; i < f.groups * 5; i++) at = put32(data, at, f.groupRows.a[i]);
        if (f.width == 2) {
            for (int i = 0; i < entries; i++) {
                int v = f.dests.get(i);
                data[at++] = (byte) v;
                data[at++] = (byte) (v >>> 8);
            }
        } else {
            for (int i = 0; i < entries; i++) at = put32(data, at, f.dests.get(i));
        }
        for (int i = 0; i < entries; i++) {
            int v = f.ids.get(i);
            data[at++] = (byte) v;
            data[at++] = (byte) (v >>> 8);
        }
        if (at != data.length) throw new IOException("fare index size mismatch");
        try (FileOutputStream o = new FileOutputStream(out)) {
            o.write(data);
        }
        return size;
    }

    private static int put32(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >>> 8);
        b[at + 2] = (byte) (v >>> 16);
        b[at + 3] = (byte) (v >>> 24);
        return at + 4;
    }

    private static int canonicalInt(String raw) throws IOException {
        int n = raw.length();
        if (n < 1 || n > 10 || raw.charAt(0) == '0') throw new IOException("fare key is not canonical");
        long v = 0;
        for (int i = 0; i < n; i++) {
            char c = raw.charAt(i);
            if (c < '0' || c > '9') throw new IOException("fare key is not canonical");
            v = v * 10 + (c - '0');
            if (v > 0x7FFFFFFFL) throw new IOException("fare key too large");
        }
        return (int) v;
    }

    /** Source prices are exact decimal strings; convert without floating point. */
    private static int parsePrice(String raw) throws IOException {
        int dot = raw.indexOf('.');
        String whole = dot < 0 ? raw : raw.substring(0, dot);
        String frac = dot < 0 ? "" : raw.substring(dot + 1);
        if (whole.length() < 1 || whole.length() > 8) throw new IOException("invalid fare amount");
        for (int i = 0; i < whole.length(); i++) {
            char c = whole.charAt(i);
            if (c < '0' || c > '9') throw new IOException("invalid fare amount");
        }
        if (dot >= 0 && (frac.length() < 1 || frac.length() > 2)) throw new IOException("invalid fare amount");
        for (int i = 0; i < frac.length(); i++) {
            char c = frac.charAt(i);
            if (c < '0' || c > '9') throw new IOException("invalid fare amount");
        }
        int minor = Integer.parseInt(whole) * 100;
        if (frac.length() == 1) minor += (frac.charAt(0) - '0') * 10;
        else if (frac.length() == 2) minor += Integer.parseInt(frac);
        return minor;
    }

    // ------------------------------------------------------------ generation.manifest

    private static final String[] ROOT_FILES = {"timetable.sqlite", "fares.pifr", "geometry.bin"};
    private static final String[] GRAPH_FILES = {"nodes", "edges", "properties", "location_index",
            "geometry", "edgekv_keys", "edgekv_vals", "nodes_ch_foot", "shortcuts_foot"};
    private static final String[] OPTIONAL_GRAPH_FILES = {"turn_costs"};
    private static final String MANIFEST = "generation.manifest";

    /** Seals an assembled pack directory and returns the manifest's SHA-256. */
    public static String seal(File folder, String firstDay, String lastDay, long stops) throws Exception {
        HashSet<String> names = new HashSet<>();
        File[] children = folder.listFiles();
        if (children == null) throw new IOException("cannot list pack directory");
        for (File f : children) names.add(f.getName());
        HashSet<String> expected = new HashSet<>(Arrays.asList(ROOT_FILES));
        expected.add("foot");
        if (!names.equals(expected)) {
            HashSet<String> missing = new HashSet<>(expected);
            missing.removeAll(names);
            HashSet<String> extra = new HashSet<>(names);
            extra.removeAll(expected);
            throw new IOException("missing or unexpected pack components: missing=" + missing + " extra=" + extra);
        }
        File foot = new File(folder, "foot");
        if (!foot.isDirectory()) throw new IOException("invalid pedestrian graph directory");
        HashSet<String> graph = new HashSet<>();
        File[] graphFiles = foot.listFiles();
        if (graphFiles == null) throw new IOException("cannot list pedestrian graph");
        for (File f : graphFiles) graph.add(f.getName());
        HashSet<String> allowed = new HashSet<>(Arrays.asList(GRAPH_FILES));
        if (!graph.containsAll(allowed)) throw new IOException("missing pedestrian graph files");
        HashSet<String> optional = new HashSet<>(Arrays.asList(OPTIONAL_GRAPH_FILES));
        for (String name : graph) {
            if (!allowed.contains(name) && !optional.contains(name)) {
                throw new IOException("unexpected pedestrian graph file: " + name);
            }
        }
        ArrayList<String> paths = new ArrayList<>();
        for (String name : ROOT_FILES) paths.add(name);
        for (String name : graph) paths.add("foot/" + name);
        java.util.Collections.sort(paths);
        StringBuilder text = new StringBuilder();
        text.append("PocketIL-Transit-Pack 1\n");
        text.append("timetable-schema 3\n");
        text.append("coverage ").append(firstDay).append(' ').append(lastDay).append('\n');
        text.append("stops ").append(stops).append('\n');
        for (String path : paths) {
            File f = new File(folder, path);
            if (!f.isFile()) throw new IOException("not a regular pack file");
            text.append("file ").append(path).append(' ').append(f.length())
                    .append(' ').append(sha256(f)).append('\n');
        }
        byte[] data = text.toString().getBytes(StandardCharsets.US_ASCII);
        File temp = new File(folder.getParentFile(), MANIFEST + ".tmp");
        try (FileOutputStream o = new FileOutputStream(temp)) {
            o.write(data);
            o.getFD().sync();
        }
        File target = new File(folder, MANIFEST);
        if (target.exists()) throw new IOException("manifest already present");
        if (!temp.renameTo(target)) throw new IOException("cannot place manifest");
        return sha256(target);
    }

    public static String sha256(File file) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[128 * 1024];
        try (java.io.InputStream in = new java.io.FileInputStream(file)) {
            int n;
            while ((n = in.read(buffer)) > 0) md.update(buffer, 0, n);
        }
        StringBuilder out = new StringBuilder(64);
        for (byte b : md.digest()) out.append(String.format(Locale.US, "%02x", b));
        return out.toString();
    }
}
