package io.github.jcool_j.pocketil.routing;

import com.graphhopper.GHRequest;
import com.graphhopper.GraphHopper;
import com.graphhopper.ResponsePath;
import com.graphhopper.util.DistanceCalcEarth;
import com.graphhopper.util.PointList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Compile directed transfer links using the pedestrian graph. Straight-line
 * distance only filters impossible candidates, never supplies a link cost. */
public final class FootTransfers {
    public record Stop(int id, double lat, double lon) {
        public Stop {
            if (id < 0 || !Double.isFinite(lat) || !Double.isFinite(lon)
                    || lat < -60 || lat > 60 || lon < -180 || lon > 180)
                throw new IllegalArgumentException("Invalid regional stop coordinate or ID");
        }
    }
    public record Link(int from, int to, int seconds) {}
    private record Cell(int lat, int lon) {}
    private static final double CELL_DEGREES = 0.01;
    private static final double MAX_SNAP_METERS = 35;

    public static List<Link> build(GraphHopper foot, List<Stop> stops, int maxWalkMeters, int slackSeconds) {
        if (maxWalkMeters < 1 || maxWalkMeters > 1000 || slackSeconds < 0 || slackSeconds > 300)
            throw new IllegalArgumentException("Invalid transfer budget");
        if (foot.getProfiles().size() != 1 || !foot.getProfiles().get(0).getName().equals("foot"))
            throw new IllegalArgumentException("Expected a dedicated foot graph");
        Map<Cell, List<Stop>> index = new HashMap<>();
        HashSet<Integer> ids = new HashSet<>();
        for (Stop s : stops) {
            if (!ids.add(s.id())) throw new IllegalArgumentException("Duplicate stop ID");
            index.computeIfAbsent(cell(s), k -> new ArrayList<>()).add(s);
        }
        List<Link> links = new ArrayList<>();
        // With |lat| <= 60 and 1000 m max, +/- 2 buckets cover both axes.
        for (Stop from : stops) {
            Cell c = cell(from);
            for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++) {
                for (Stop to : index.getOrDefault(new Cell(c.lat() + dy, wrap(c.lon() + dx)), List.of())) {
                    if (from.id() != to.id() && distance(from.lat(), from.lon(), to.lat(), to.lon()) <= maxWalkMeters) {
                        Integer seconds = route(foot, from, to, maxWalkMeters);
                        if (seconds != null) links.add(new Link(from.id(), to.id(), seconds + slackSeconds));
                    }
                }
            }
        }
        links.sort(java.util.Comparator.comparingInt(Link::from).thenComparingInt(Link::to));
        return List.copyOf(links);
    }

    private static Integer route(GraphHopper foot, Stop from, Stop to, int maxWalkMeters) {
        var result = foot.route(new GHRequest(from.lat(), from.lon(), to.lat(), to.lon()).setProfile("foot"));
        if (result.hasErrors()) return null;
        ResponsePath path = result.getBest();
        PointList snapped = path.getWaypoints();
        if (snapped.size() != 2) return null;
        double startSnap = distance(from.lat(), from.lon(), snapped.getLat(0), snapped.getLon(0));
        double endSnap = distance(to.lat(), to.lon(), snapped.getLat(1), snapped.getLon(1));
        // A nonzero snap can cross an unmapped fence. Keep this conservative
        // and account for the connector budget; verify real station access
        // and add authoritative platform pathways when the feed provides them.
        if (startSnap > MAX_SNAP_METERS || endSnap > MAX_SNAP_METERS
                || path.getDistance() + startSnap + endSnap > maxWalkMeters) return null;
        double seconds = path.getTime() / 1000.0 + startSnap + endSnap; // 1 m/s conservative connector
        return Double.isFinite(seconds) && seconds >= 0 && seconds <= 6900 ? (int) Math.ceil(seconds) : null;
    }

    private static Cell cell(Stop s) {
        return new Cell((int) Math.floor(s.lat() / CELL_DEGREES), wrap((int) Math.floor((s.lon() + 180) / CELL_DEGREES)));
    }
    private static int wrap(int longitude) { return Math.floorMod(longitude, 36000); }
    private static double distance(double a, double b, double c, double d) {
        return DistanceCalcEarth.DIST_EARTH.calcDist(a, b, c, d);
    }
}
