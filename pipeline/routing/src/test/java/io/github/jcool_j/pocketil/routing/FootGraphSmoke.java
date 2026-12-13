package io.github.jcool_j.pocketil.routing;

import com.graphhopper.GHRequest;
import com.graphhopper.GHResponse;
import com.graphhopper.GraphHopper;

/** Synthetic fixture smoke; no upstream transit or OSM download. */
public final class FootGraphSmoke {
    public static void main(String[] args) throws Exception {
        BuildFootGraph.main(new String[] {args[0], args[1]});
        GraphHopper foot = BuildFootGraph.configure(args[1]);
        try {
            if (!foot.load()) throw new AssertionError("Foot graph did not load");
            GHResponse allowed = foot.route(new GHRequest(32.080, 34.780, 32.080, 34.782).setProfile("foot"));
            if (allowed.hasErrors() || allowed.getBest().getDistance() < 100 || allowed.getBest().getTime() < 60_000)
                throw new AssertionError(allowed);
            GHResponse barrier = foot.route(new GHRequest(32.080, 34.780, 32.080, 34.786).setProfile("foot"));
            if (!barrier.hasErrors()) throw new AssertionError("Unexpected pedestrian crossing of foot=no barrier");
            System.out.println("FOOT_GRAPH_OK pedestrian access supported, prohibited crossing excluded");
        } finally {
            foot.close();
        }
    }
}
