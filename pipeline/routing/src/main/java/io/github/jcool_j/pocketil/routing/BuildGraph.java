package io.github.jcool_j.pocketil.routing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.graphhopper.GraphHopper;
import com.graphhopper.config.CHProfile;
import com.graphhopper.config.Profile;
import com.graphhopper.config.TurnCostsConfig;
import com.graphhopper.jackson.Jackson;
import com.graphhopper.util.CustomModel;

/**
 * Builds the offline routing graph the app ships as israel_routing.zip.
 *
 * Usage: BuildGraph <osm.pbf path> <output graph dir>
 *
 * One car profile (custom model = the bundled car.json, turn costs) with
 * Contraction Hierarchies so on-device queries answer in milliseconds without
 * ever compiling the model (janino stays a build-time-only dependency).
 *
 * The graph directory format is version-locked to graphhopper-core, and the
 * profile must match what the app configures at load - keep CAR_MODEL_JSON in
 * sync with RoutingManager.kt and graphhopper.version in app/build.gradle.kts.
 */
public final class BuildGraph {

    /** GraphHopper's bundled car.json, WITHOUT distance_influence: CH cannot
     * reconstruct travel times when weight != pure time (observed: ETA ~4x
     * too low), so this model is pure fastest-time. Keep in sync with
     * RoutingManager.kt. */
    static final String CAR_MODEL_JSON = "{"
            + " \"priority\": [ { \"if\": \"!car_access\", \"multiply_by\": \"0\" } ],"
            + " \"speed\": [ { \"if\": \"true\", \"limit_to\": \"car_average_speed\" } ]"
            + "}";

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) {
            System.err.println("Usage: BuildGraph <osm.pbf> <output-dir> [noch]");
            System.exit(2);
        }
        String osmFile = args[0];
        String graphDir = args[1];
        // "noch": import the base graph only (local validation in short-lived
        // sandboxes); a second run without it loads the graph and prepares CH.
        boolean skipCh = args.length == 3 && args[2].equals("noch");

        ObjectMapper om = Jackson.newObjectMapper();
        CustomModel model = om.readValue(CAR_MODEL_JSON, CustomModel.class);

        GraphHopper hopper = new GraphHopper();
        hopper.setOSMFile(osmFile);
        hopper.setGraphHopperLocation(graphDir);
        // GH 9.x: vehicles are encoded-value pairs, routing is custom-model only.
        hopper.setEncodedValuesString("car_access, car_average_speed");
        hopper.setProfiles(new Profile("car")
                .setCustomModel(model)
                .setTurnCostsConfig(TurnCostsConfig.car()));
        if (!skipCh) {
            hopper.getCHPreparationHandler().setCHProfiles(new CHProfile("car"));
        }
        hopper.importOrLoad();
        hopper.close();
        System.out.println("Routing graph written to " + graphDir);
    }
}
