package io.github.jcool_j.pocketil.routing;

import com.graphhopper.routing.ev.BooleanEncodedValue;
import com.graphhopper.routing.ev.DecimalEncodedValue;
import com.graphhopper.routing.weighting.AbstractWeighting;
import com.graphhopper.routing.weighting.TurnCostProvider;
import com.graphhopper.util.EdgeIteratorState;

/**
 * Test-scope copy of the on-device weighting (nav/RoutingManager.kt ships the
 * Kotlin original). RouteTest uses it to prove the app's janino-free weighting
 * reproduces the custom model's travel times against the real graph.
 */
public final class DeviceCarWeighting extends AbstractWeighting {

    public DeviceCarWeighting(BooleanEncodedValue accessEnc, DecimalEncodedValue speedEnc,
                              TurnCostProvider turnCostProvider) {
        super(accessEnc, speedEnc, turnCostProvider);
    }

    @Override
    public double calcMinWeightPerDistance() {
        return 3.6 / 140.0;
    }

    @Override
    public double calcEdgeWeight(EdgeIteratorState edge, boolean reverse) {
        if (reverse ? !edge.getReverse(accessEnc) : !edge.get(accessEnc))
            return Double.POSITIVE_INFINITY;
        double speed = reverse ? edge.getReverse(speedEnc) : edge.get(speedEnc);
        if (speed <= 0) return Double.POSITIVE_INFINITY;
        return edge.getDistance() / (speed / 3.6);
    }

    @Override
    public long calcEdgeMillis(EdgeIteratorState edge, boolean reverse) {
        double speed = reverse ? edge.getReverse(speedEnc) : edge.get(speedEnc);
        if (speed <= 0) return Long.MAX_VALUE / 4;
        return Math.round(edge.getDistance() / (speed / 3.6) * 1000.0);
    }

    @Override
    public String getName() {
        return "custom";
    }
}
