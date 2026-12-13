package io.github.jcool_j.pocketil.routing;

import com.graphhopper.GraphHopper;
import com.graphhopper.config.CHProfile;
import com.graphhopper.config.Profile;
import com.graphhopper.jackson.Jackson;
import com.graphhopper.util.CustomModel;

/** Separate, optional OSM pedestrian graph. Never substitutes the car graph. */
public final class BuildFootGraph {
    private static final String FOOT_MODEL = """
        {
          "priority": [{"if":"!foot_access || hike_rating >= 2", "multiply_by":"0"}],
          "speed": [{"if":"true", "limit_to":"foot_average_speed"}]
        }
        """;

    public static GraphHopper configure(String graphDir) throws Exception {
        GraphHopper hopper = new GraphHopper();
        hopper.setGraphHopperLocation(graphDir);
        hopper.setEncodedValuesString("foot_access, foot_average_speed, hike_rating");
        hopper.setMinNetworkSize(0);
        hopper.setProfiles(new Profile("foot").setCustomModel(
                Jackson.newObjectMapper().readValue(FOOT_MODEL, CustomModel.class)));
        hopper.getCHPreparationHandler().setCHProfiles(new CHProfile("foot"));
        return hopper;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("BuildFootGraph <osm input> <foot graph dir>");
        GraphHopper hopper = configure(args[1]);
        try {
            hopper.setOSMFile(args[0]);
            hopper.importOrLoad();
        } finally {
            hopper.close();
        }
    }
}
