package io.github.jcool_j.pocketil.places

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.Palette
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.rounded
import org.maplibre.android.geometry.LatLng
import java.util.Locale

/** Owns the bottom business card: place details, opening hours, and the
 * navigate/call actions. The three-state Bottom Sheet (report stage 4)
 * replaces this class without touching the map or search code. */
class PlaceCardController(
    private val context: Context,
    private val fonts: Fonts,
) {
    var shownBusiness: Place? = null
        private set

    /** Called when a place is shown, so the map can center on it. */
    var onFocusPlace: ((Place) -> Unit)? = null

    /** Called when the card appears, so overlapping UI (results list) hides. */
    var onShown: (() -> Unit)? = null

    /** Called when the user taps "מסלול": in-app route to this place. */
    var onRouteTo: ((Place) -> Unit)? = null

    /** Card view contract: child 0 = name, 1 = subtitle, 2 = hours, 3 = buttons. */
    lateinit var card: LinearLayout
        private set

    fun buildView(): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
            background = context.rounded(Color.WHITE, 20f)
            elevation = context.dp(6).toFloat()
        }
        card.addView(TextView(context).apply {
            textSize = 18f; typeface = fonts.bold; setTextColor(Palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        card.addView(TextView(context).apply {
            textSize = 14f; typeface = fonts.regular; setTextColor(Palette.textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        // Opening hours row (hidden when the business has none in the data)
        card.addView(TextView(context).apply {
            textSize = 13f; typeface = fonts.medium; setTextColor(Palette.googleBlue)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(0, context.dp(4), 0, 0)
        })
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        buttons.addView(actionButton("ניווט", R.drawable.ic_navigation_24, true) { p -> openNavigation(p) })
        buttons.addView(actionButton("מסלול", R.drawable.ic_route_24, false) { p -> onRouteTo?.invoke(p) })
        buttons.addView(actionButton("חיוג", R.drawable.ic_call_24, false) { p -> callBusiness(p) })
        card.addView(buttons)
        this.card = card
        return card
    }

    /** Google-Maps style chip button: icon + label, filled or outlined. */
    private fun actionButton(label: String, iconRes: Int, filled: Boolean, onTap: (Place) -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            typeface = fonts.medium
            if (filled) {
                setTextColor(Color.WHITE)
                background = context.rounded(Palette.googleBlue, 24f)
                compoundDrawableTintList = ColorStateList.valueOf(Color.WHITE)
            } else {
                setTextColor(Palette.googleBlue)
                background = context.rounded(Palette.googleBlue, 24f).apply {
                    setColor(Color.WHITE)
                    setStroke(context.dp(1), Palette.googleBlue)
                }
                compoundDrawableTintList = ColorStateList.valueOf(Palette.googleBlue)
            }
            setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
            compoundDrawablePadding = context.dp(8)
            val lp = LinearLayout.LayoutParams(0, context.dp(44), 1f)
            lp.setMargins(context.dp(6), context.dp(10), context.dp(6), 0)
            layoutParams = lp
            setOnClickListener { shownBusiness?.let(onTap) }
        }

    /** Shows a business: name, address/phone, opening hours, actions. */
    fun showPlace(p: Place) {
        shownBusiness = p
        onShown?.invoke()
        (card.getChildAt(0) as TextView).text = p.name
        (card.getChildAt(1) as TextView).text = listOfNotNull(
            p.street?.takeIf { it.isNotBlank() },
            p.city?.takeIf { it.isNotBlank() },
            p.phone?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        val hoursView = card.getChildAt(2) as TextView
        val hours = p.openingHours?.takeIf { it.isNotBlank() }
        if (hours != null) {
            hoursView.text = "שעות פתיחה: $hours"
            hoursView.visibility = View.VISIBLE
        } else {
            hoursView.visibility = View.GONE
        }
        card.visibility = View.VISIBLE
        onFocusPlace?.invoke(p)
    }

    /** Shows a bare map point (no business): coordinates only, no actions. */
    fun showPoint(point: LatLng) {
        shownBusiness = null
        (card.getChildAt(0) as TextView).text = "נקודה במפה"
        (card.getChildAt(1) as TextView).text = String.format(
            Locale.US, "%.5f, %.5f", point.latitude, point.longitude)
        (card.getChildAt(2) as TextView).visibility = View.GONE
        card.visibility = View.VISIBLE
    }

    /** Navigate: opens the user's installed navigation app (Waze/Google Maps). */
    private fun openNavigation(p: Place) {
        val uri = Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode(p.name)})")
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    }

    /** Call: dials the business. Direct call if CALL_PHONE granted, else dialer. */
    private fun callBusiness(p: Place) {
        val phone = p.phone?.takeIf { it.isNotBlank() } ?: run {
            Toast.makeText(context, "אין מספר טלפון לעסק הזה", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = Uri.parse("tel:$phone")
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE)
            == PackageManager.PERMISSION_GRANTED) {
            context.startActivity(Intent(Intent.ACTION_CALL, uri))
        } else {
            context.startActivity(Intent(Intent.ACTION_DIAL, uri))
        }
    }
}
