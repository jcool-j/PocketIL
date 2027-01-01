import io.github.jcool_j.pocketil.data.Place;
import io.github.jcool_j.pocketil.search.SearchRanker;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Synthetic host-side probe. Measures scoring and ordering in isolation. */
public final class RankBench {
    public static void main(String[] args) {
        List<Place> places = new ArrayList<>();
        String[] names = {"קפה השכונה", "קפה מרכז", "קָפֶה  אדום", "בית קפה מרכזי",
                "בית קפה", "מרכז קפה", "דוכן השוק", "קפה מרכז העיר"};
        for (int i = 0; i < 100; i++) {
            places.add(new Place(i, names[i % names.length], "cafe", null, null, null, null,
                    32.0, 34.8, (37 * i) % 101, null));
        }
        long[] times = new long[501];
        long ids = 0;
        for (int i = -240; i < times.length; i++) {
            long start = System.nanoTime();
            List<Place> top = SearchRanker.INSTANCE.rank(places, "קפה מרכז", 20);
            if (i >= 0) times[i] = System.nanoTime() - start;
            for (Place p : top) ids = ids * 31 + p.getId();
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "median %.1fus p90 %.1fus ids %d%n",
                times[250] / 1000., times[450] / 1000., ids);
    }
}
