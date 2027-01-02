package io.github.jcool_j.pocketil.map

import io.github.jcool_j.pocketil.data.Place
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.maplibre.geojson.FeatureCollection

class ProgressiveMarkersTest {
    private fun nearest(n: Int) = List(n) { i ->
        Place(i.toLong(), "מקום $i", if (i % 2 == 0) "cafe" else null, null, null, null,
            null, 32.0 + i / 1_000_000.0, 34.0, i.toDouble())
    }

    @Test fun denseViewportPreviewsNearestAndKeepsSnapshotsIndependent() = runBlocking {
        val batches = mutableListOf<FeatureCollection>()
        val main = Thread.currentThread()
        var frames = 0
        MarkerManager().prepare(nearest(400), nextFrame = {
            assertEquals(1, batches.size)
            frames++
        }) { snapshot ->
            assertSame(main, Thread.currentThread())
            batches.add(snapshot)
        }
        assertEquals(1, frames)
        assertEquals(listOf(32, 400), batches.map { it.features()!!.size })
        for (batch in batches) {
            val features = batch.features()!!
            assertEquals(features.indices.toList(), features.map { it.getNumberProperty("place_id").toInt() })
            assertEquals(CategoryIcons.FOOD, features.first().getStringProperty("icon"))
            assertEquals(CategoryIcons.DEFAULT, features[1].getStringProperty("icon"))
        }
    }

    @Test fun smallAndEmptyViewportsReplaceExistingSourceOnce() = runBlocking {
        val sizes = mutableListOf<Int>()
        val manager = MarkerManager()
        for (count in listOf(63, 8, 0)) manager.prepare(nearest(count), nextFrame = {
            error("unexpected preview")
        }) { sizes.add(it.features()!!.size) }
        assertEquals(listOf(63, 8, 0), sizes)
    }

    @Test fun cancelledCameraCannotReplaceNewerResults() = runBlocking {
        val sizes = mutableListOf<Int>()
        val manager = MarkerManager()
        val first = launch {
            manager.prepare(nearest(150), nextFrame = { cancel() }) { sizes.add(it.features()!!.size) }
        }
        first.join()
        assertTrue(first.isCancelled)
        manager.prepare(nearest(5)) { sizes.add(it.features()!!.size) }
        assertEquals(listOf(32, 5), sizes)
    }
}
