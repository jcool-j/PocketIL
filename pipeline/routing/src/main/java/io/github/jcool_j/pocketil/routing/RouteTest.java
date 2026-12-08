package io.github.jcool_j.pocketil.routing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.graphhopper.GHRequest;
import com.graphhopper.GHResponse;
import com.graphhopper.GraphHopper;
import com.graphhopper.config.Profile;
import com.graphhopper.config.TurnCostsConfig;
import com.graphhopper.jackson.Jackson;
import com.graphhopper.util.CustomModel;
import com.graphhopper.util.Instruction;
import com.graphhopper.util.Translation;

import java.util.Locale;

/** Validates the exact on-device flow on the JVM: load the graph, route with
 * the car profile, print Hebrew instructions. Run WITHOUT janino on the
 * classpath to prove the CH load+query path never compiles the custom model
 * (janino cannot work on Android). */
public final class RouteTest {

    public static void main(String[] args) throws Exception {
        String graphDir = args[0];
        ObjectMapper om = Jackson.newObjectMapper();
        CustomModel model = om.readValue(BuildGraph.CAR_MODEL_JSON, CustomModel.class);

        GraphHopper hopper = new GraphHopper() {
            // The stock factory compiles the custom model with janino, which
            // cannot run on Android. On-device queries use the prepared CH
            // graph; this factory mirrors the app's DeviceGraphHopper exactly.
            @Override
            protected com.graphhopper.routing.WeightingFactory createWeightingFactory() {
                return (profile, hints, disableTurnCosts) -> new DeviceCarWeighting(
                        getEncodingManager().getBooleanEncodedValue("car_access"),
                        getEncodingManager().getDecimalEncodedValue("car_average_speed"),
                        new com.graphhopper.routing.weighting.DefaultTurnCostProvider(
                                getEncodingManager().getTurnBooleanEncodedValue("car_turn_restriction"),
                                getBaseGraph().getTurnCostStorage()));
            }
        };
        hopper.setGraphHopperLocation(graphDir);
        hopper.setProfiles(new Profile("car")
                .setCustomModel(model)
                .setTurnCostsConfig(TurnCostsConfig.car()));
        hopper.setAllowWrites(false);
        if (!hopper.load()) {
            throw new IllegalStateException("graph load failed");
        }
        System.out.println("LOADED OK");

        // Tel Aviv (Azrieli) -> Jerusalem (Central Bus Station)
        GHResponse rsp = hopper.route(new GHRequest(32.0743, 34.7918, 31.7890, 35.2028)
                .setProfile("car"));
        if (rsp.hasErrors()) {
            throw new IllegalStateException("route failed: " + rsp.getErrors());
        }
        System.out.printf("TA->JLM: %.1f km, %d min, %d points%n",
                rsp.getBest().getDistance() / 1000.0,
                rsp.getBest().getTime() / 60000,
                rsp.getBest().getPoints().size());

        Translation tr = hopper.getTranslationMap().getWithFallBack(new Locale("he"));
        int n = 0;
        for (Instruction i : rsp.getBest().getInstructions()) {
            System.out.println("  " + i.getTurnDescription(tr));
            if (++n == 6) break;
        }
        hopper.close();
        System.out.println("ROUTE OK");
    }
}
