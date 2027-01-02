package io.github.jcool_j.pocketil.places

import android.app.Activity
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.TextView
import androidx.core.view.descendants
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.Fonts
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 33], qualifiers = "iw-rIL-ldrtl-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaceDisclosureTest {
    private val shop = Place(1, "בית קפה", "cafe", "ירושלים", "רחוב הדקל 6", "02-555-1234",
        "24/7", 31.8, 35.2, 55.0, "https://example.org/")

    private class Fixture(context: Activity) {
        val panel = PlaceBottomSheet(context, Fonts(context.assets)).apply {
            onRouteTo = {}
            onSaveToggle = { true }
            isSaved = { false }
        }
        val host = FrameLayout(context).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(panel.buildView(), FrameLayout.LayoutParams(-1, -2))
        }
        init { context.setContentView(host) }

        fun layout(width: Int = 360, height: Int = 640) {
            host.layoutParams = FrameLayout.LayoutParams(width, height)
            panel.layoutInHost(width, 64, side = width > height)
            repeat(4) {
                shadowOf(Looper.getMainLooper()).idle()
                host.forceLayout()
                host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, width, height)
            }
        }

        fun action(description: String) = panel.card.descendants.single { it.isShown && it.contentDescription == description }
        fun text(value: String) = panel.card.descendants.filterIsInstance<TextView>().single { it.isShown && it.text == value }
        fun fullyVisible(view: View) {
            val bounds = Rect()
            assertTrue("clipped ${view.contentDescription}", view.getGlobalVisibleRect(bounds))
            assertEquals(view.width, bounds.width())
            assertEquals(view.height, bounds.height())
            assertTrue("small action $bounds", bounds.width() >= 48 && bounds.height() >= 48)
        }
    }

    private fun verify(block: Fixture.() -> Unit) {
        Robolectric.buildActivity(Activity::class.java).setup().use { Fixture(it.get()).block() }
    }

    @Test fun compactExpandedCardShowsTheLastContactWithoutScrolling() = verify {
        val name = "סופר פארם תל אביב"
        panel.showPlace(shop.copy(name = name, category = "supermarket", street = "דיזנגוף", city = "תל אביב",
            phone = "03-5551234", openingHours = "Mo-Su 07:00-23:00", website = null))
        // A 360 × 640 dp display with 24 dp status and navigation insets.
        layout(360, 592)
        (text(name).parent as View).performClick()
        layout(360, 592)
        assertEquals(PlaceBottomSheet.State.HALF, panel.state)
        fullyVisible(action("טלפון: 03-5551234"))
        fullyVisible(action("חיוג לעסק"))
        assertTrue(panel.card.top >= 260)
    }

    @Test fun unknownHoursDialAndCorrectionRequiresPreviewAndApproval() = verify {
        var saved: String? = null
        panel.onReport = { place -> PlaceCorrection.show(host.context, place) { saved = it } }
        panel.showPlace(shop.copy(openingHours = " UNKNOWN "))
        layout()
        panel.setState(PlaceBottomSheet.State.FULL, false)
        layout()
        action("שעות הפתיחה אינן ידועות: חיוג לבירור").performClick()
        val dial = shadowOf(host.context as Activity).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_DIAL, dial.action)
        assertEquals(shop.phone, dial.data?.schemeSpecificPart)
        fun latest(): android.app.AlertDialog {
            shadowOf(Looper.getMainLooper()).idle()
            return org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        }
        fun preview(): android.app.AlertDialog {
            action("תיקון פרטי המקום: הכנת דיווח מקומי").performClick()
            shadowOf(latest()).clickOnItem(1)
            val form = latest()
            val views = (form.window!!.decorView as android.view.ViewGroup).descendants
            assertFalse(views.filterIsInstance<android.widget.CheckBox>().single().isChecked)
            views.filterIsInstance<android.widget.EditText>().single().setText("שינוי\nבשעות")
            form.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            return latest()
        }
        preview().getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(saved)
        val dialog = preview()
        val shown = dialog.findViewById<TextView>(android.R.id.message).text.toString()
        assertTrue(shown.contains("שעות פתיחה") && shown.contains("שינוי בשעות"))
        for (privateValue in listOf(shop.street!!, shop.phone!!, shop.city!!, shop.website!!, "31.8", "35.2"))
            assertFalse(shown.contains(privateValue))
        assertNull(saved)
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(shown, saved)
    }

    @Test fun correctionAddressIsExplicitAndControlCharactersAreStripped() {
        val text = PlaceCorrection.draft(shop, PlaceCorrection.Issue.ADDRESS, "\u202eabc\u0000def", true)
        assertTrue(text.contains(shop.street!!) && text.contains("abc def"))
        assertFalse(text.contains('\u202e'))
    }

    @Test fun accessibilityClickExpandsNameAndShowsOnlyRecordedDetails() = verify {
        val name = "מאפיית השכונה • Bread & Coffee סניף מרכז העיר ירושלים"
        panel.showPlace(shop.copy(name = name))
        layout()
        val header = text(name).parent as View
        fullyVisible(header)
        assertTrue(header.isFocusable)
        assertTrue(text(name).lineCount <= 2)
        assertTrue(header.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        layout()
        assertEquals(PlaceBottomSheet.State.HALF, panel.state)
        assertTrue(text(name).lineCount > 2)
        assertEquals(name.length, text(name).layout.getLineEnd(text(name).lineCount - 1))
        text("שעות פתיחה במאגר")
        text("24 שעות ביממה, כל השבוע")
        assertEquals(View.TEXT_DIRECTION_LTR, text("02-555-1234").textDirection)
        header.performClick()
        layout()
        assertEquals(PlaceBottomSheet.State.PEEK, panel.state)
    }

    @Test fun actionsAreReachableInRtlAndNewBusinessRestartsAtDirections() = verify {
        panel.showPlace(shop)
        layout()
        listOf("שמירת מקום", "שיתוף המקום", "סגירת כרטיס מקום", "חישוב מסלול אופליין", "חיוג לעסק").forEach {
            fullyVisible(action(it))
        }
        val row = panel.card.descendants.filterIsInstance<HorizontalScrollView>().single()
        assertEquals(View.LAYOUT_DIRECTION_RTL, row.layoutDirection)
        assertTrue(row.canScrollHorizontally(-1))
        row.scrollTo(0, 0)
        fullyVisible(action("פתיחת אתר העסק בדפדפן"))
        panel.showPlace(shop.copy(id = 2))
        layout()
        fullyVisible(action("חישוב מסלול אופליין"))
        // Reparenting into a larger-text/narrow card must not lose actions.
        layout(320, 570)
        fullyVisible(action("שמירת מקום"))
        layout()
        fullyVisible(action("שיתוף המקום"))
    }

    @Test fun missingDataLeavesNoEmptyDisclosureOrStaleSaveIcon() = verify {
        panel.isSaved = { true }
        panel.showPlace(shop)
        layout()
        assertTrue(action("הסרה מהמקומות השמורים").isSelected)
        panel.isSaved = { throw IOException() }
        panel.showPlace(shop.copy(id = 2, phone = " ", openingHours = null, website = "ftp://example.org",
            street = "", city = null))
        layout()
        // Name and reported category are identical, so the header says it once.
        assertFalse((text(shop.name).parent as View).isClickable)
        val save = action("לא ניתן לקרוא את המקומות השמורים")
        assertFalse(save.isEnabled)
        assertFalse(save.isSelected)
        panel.setState(PlaceBottomSheet.State.FULL, animate = false)
        layout()
        assertEquals(PlaceBottomSheet.State.PEEK, panel.state)
        assertFalse(panel.card.descendants.any { it.isShown && (it.contentDescription == "חיוג לעסק" ||
            it.contentDescription == "פתיחת אתר העסק בדפדפן" || (it as? TextView)?.text == "שעות פתיחה במאגר") })
        panel.showPoint(org.maplibre.android.geometry.LatLng(32.0, 34.0))
        layout()
        text("32.00000, 34.00000")
    }

    // Use an actual wide window. Measuring a 640dp RTL child in the portrait
    // activity also clips it against that activity's 360dp decor view.
    @Config(qualifiers = "iw-rIL-ldrtl-w640dp-h360dp-land-mdpi")
    @Test fun sideCardShowsBothDirectionsButtonsWithoutScrolling() = verify {
        panel.showPlace(shop.copy(name = "סופר דוד", category = "supermarket",
            phone = null, openingHours = null, website = null))
        layout(640, 360)
        fullyVisible(action("חישוב מסלול אופליין"))
        fullyVisible(action("פתיחת היעד באפליקציית ניווט חיצונית"))
    }
}
