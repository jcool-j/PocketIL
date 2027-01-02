package io.github.jcool_j.pocketil.transit

import java.io.File
import java.util.zip.ZipInputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TransitFootAccessTest {
    @get:Rule val tmp = TemporaryFolder()
    @Test fun prebuiltPedestrianGraphWorksWithoutJaninoAndCannotCrossNoFootRoad() {
        val pack = tmp.newFolder()
        assertNull(TransitFootAccess.open(pack))
        ZipInputStream(requireNotNull(javaClass.getResourceAsStream("/staged-transit/foot-barrier.synthetic.zip"))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "properties.txt") continue
                require(entry.name.matches(Regex("[a-zA-Z0-9_]+")))
                File(pack, entry.name).outputStream().use { zip.copyTo(it) }
            }
        }
        val start = TransitCoordinate(32.080, 34.780)
        val stops = listOf(TransitStopPoint(1, TransitCoordinate(32.080, 34.782)),
            TransitStopPoint(2, TransitCoordinate(32.080, 34.786)))
        requireNotNull(TransitFootAccess.open(pack)).use { foot ->
            assertNull(foot.transferSeconds(start, stops[1].coordinate))
            assertTrue(foot.transferSeconds(start, stops[0].coordinate)!! in 60..240)
            assertEquals(listOf(1), foot.access(start, stops).map { it.stop })
            assertEquals(listOf(1), foot.egress(start, stops).map { it.stop })
            assertTrue(foot.access(start, stops).single().seconds in 60..240)
        }
    }
}
