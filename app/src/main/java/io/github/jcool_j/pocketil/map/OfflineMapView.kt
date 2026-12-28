package io.github.jcool_j.pocketil.map

import android.content.Context
import android.widget.ImageView
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.ripple
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.widgets.CompassView

/** Keep MapLibre's attribution dialog, artwork and compass behavior. Its stock
 * attribution image is only 21dp across. Grow the target without stretching it. */
internal class OfflineMapView(context: Context) : MapView(context) {
    override fun initialiseAttributionView(): ImageView = super.initialiseAttributionView().apply {
        adjustViewBounds = false
        scaleType = ImageView.ScaleType.CENTER
        minimumWidth = context.dp(48)
        minimumHeight = context.dp(48)
        contentDescription = "מקורות המפה ורישיונות"
        foreground = context.ripple()
    }

    override fun initialiseCompassView(): CompassView = super.initialiseCompassView().apply {
        minimumWidth = context.dp(48)
        minimumHeight = context.dp(48)
    }
}
