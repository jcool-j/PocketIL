package io.github.jcool_j.pocketil.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.jcool_j.pocketil.R

/** Loads the category marker bitmaps used by [MarkerManager].
 *
 * Each marker is a filled category-colored circle with a white glyph, so a
 * category is readable from the glyph alone and never from color only
 * (color-blind safe). The glyphs come from Maki (https://github.com/mapbox/maki,
 * CC0 1.0, see res/raw/map_icons_license.txt), rasterized per density as
 * map_marker_* drawables.
 *
 * Style images are declared in logical pixels. MapLibre's addImage reads
 * Bitmap.getDensity() for the image pixel ratio, and BitmapFactory sets that
 * density from the drawable bucket, so the rendered marker stays at its
 * designed 26dp on every screen. */
object CategoryIcons {

    const val FOOD = "map-marker-food"
    const val HEALTH = "map-marker-health"
    const val MONEY = "map-marker-money"
    const val LODGING = "map-marker-lodging"
    const val EDUCATION = "map-marker-education"
    const val WORSHIP = "map-marker-worship"
    const val CIVIC = "map-marker-civic"
    const val TRANSPORT = "map-marker-transport"
    const val RETAIL = "map-marker-retail"
    const val LEISURE = "map-marker-leisure"
    const val DEFAULT = "map-marker-default"

    class CategoryIconSet(
        val images: Map<String, Bitmap>,
    )

    fun load(context: Context): CategoryIconSet {
        val images = linkedMapOf(
            FOOD to decode(context, R.drawable.map_marker_food),
            HEALTH to decode(context, R.drawable.map_marker_health),
            MONEY to decode(context, R.drawable.map_marker_money),
            LODGING to decode(context, R.drawable.map_marker_lodging),
            EDUCATION to decode(context, R.drawable.map_marker_education),
            WORSHIP to decode(context, R.drawable.map_marker_worship),
            CIVIC to decode(context, R.drawable.map_marker_civic),
            TRANSPORT to decode(context, R.drawable.map_marker_transport),
            RETAIL to decode(context, R.drawable.map_marker_retail),
            LEISURE to decode(context, R.drawable.map_marker_leisure),
            DEFAULT to decode(context, R.drawable.map_marker_default),
        )
        return CategoryIconSet(images)
    }

    private fun decode(context: Context, resId: Int): Bitmap =
        BitmapFactory.decodeResource(context.resources, resId)
}
