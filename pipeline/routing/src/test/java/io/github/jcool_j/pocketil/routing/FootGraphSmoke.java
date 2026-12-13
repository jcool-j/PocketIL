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
            var stops = java.util.List.of(new FootTransfers.Stop(10, 32.080, 34.780),
                new FootTransfers.Stop(11, 32.080, 34.782), new FootTransfers.Stop(12, 32.080, 34.786));
            var links = FootTransfers.build(foot, stops, 650, 30);
            if (links.size() != 2 || links.get(0).from() != 10 || links.get(0).to() != 11 ||
                    links.get(1).from() != 11 || links.get(1).to() != 10 || links.get(0).seconds() < 90)
                throw new AssertionError(links);
            System.out.println("FOOT_TRANSFER_OK only permitted directed stop links, walk time plus slack");
            System.out.println("FOOT_GRAPH_OK pedestrian access supported, prohibited crossing excluded");
        } finally {
            foot.close();
        }
    }
}
