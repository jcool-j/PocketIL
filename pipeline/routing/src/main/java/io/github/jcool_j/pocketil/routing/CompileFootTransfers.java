package io.github.jcool_j.pocketil.routing;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;

/** The input is the exact v3 timetable stop ID space, not original GTFS IDs. */
public final class CompileFootTransfers {
    public static void main(String[] args) throws Exception {
        if (args.length != 5) throw new IllegalArgumentException(
            "CompileFootTransfers <foot graph dir> <stop TSV> <link TSV> <walk meters> <slack seconds>");
        int radius = Integer.parseInt(args[3]), slack = Integer.parseInt(args[4]);
        var stops = new ArrayList<FootTransfers.Stop>();
        try (var reader = Files.newBufferedReader(Path.of(args[1]))) {
            String line;
            while ((line = reader.readLine()) != null) {
                var parts = line.split("\\t", -1);
                if (parts.length != 3) throw new IllegalArgumentException("Invalid stop TSV");
                stops.add(new FootTransfers.Stop(Integer.parseInt(parts[0]), Double.parseDouble(parts[1]), Double.parseDouble(parts[2])));
            }
        }
        var graph = BuildFootGraph.configure(args[0]);
        graph.setAllowWrites(false);
        try {
            if (!graph.load()) throw new IllegalStateException("Could not load pedestrian graph");
            var links = FootTransfers.build(graph, stops, radius, slack);
            try (var write = Files.newBufferedWriter(Path.of(args[2]), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                for (var link : links) write.write(link.from() + "\t" + link.to() + "\t" + link.seconds() + "\n");
            }
            System.out.printf("stops=%d directed_links=%d max_m=%d slack_s=%d%n", stops.size(), links.size(), radius, slack);
        } finally {
            graph.close();
        }
    }
}
