package io.github.jcool_j.pocketil.map

/** Double-tap policy: at street-level zoom a double-tap returns to the full map area
 *  instead of zooming in further. Pure logic so the threshold is unit-testable. */
object DoubleTapZoom {
    const val RESET_ZOOM = 16.5

    /** Full data area (Israel): south, west, north, east. */
    val FULL_AREA = doubleArrayOf(29.45, 34.2, 33.35, 35.9)

    fun shouldReset(zoom: Double): Boolean = zoom >= RESET_ZOOM
}
