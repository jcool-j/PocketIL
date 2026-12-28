package io.github.jcool_j.pocketil.ui.route

import android.app.Activity
import android.graphics.Rect
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.descendants
import io.github.jcool_j.pocketil.nav.NavigationSession
import io.github.jcool_j.pocketil.ui.Fonts
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 33], qualifiers = "iw-rIL-ldrtl-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrivingSurfacesTest {
    private val trip = RouteUiState.Ready("הספרייה · Library", "12 דקות", "5 ק״מ", List(22) { "פנו ימינה לרחוב $it" })

    private fun FrameLayout.layoutAt(w: Int, h: Int) {
        measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        layout(0, 0, w, h)
    }

    private fun FrameLayout.label(name: String): View = descendants.first {
        it.isShown && (it.contentDescription == name || (it as? TextView)?.text == name)
    }

    private fun visible(v: View) {
        val r = Rect()
        assertTrue(v.getGlobalVisibleRect(r))
        assertTrue(r.width() >= 48 && r.height() >= 48)
        assertEquals(v.width, r.width())
        assertEquals(v.height, r.height())
    }

    @Test fun doesNotStartOrClearWhileInspectingStepsOrDismissing() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val panel = RoutePanel(c.get(), Fonts(c.get().assets))
            val root = panel.buildView()
            c.get().setContentView(root)
            val actions = mutableListOf<String>()
            panel.onStartNavigation = { actions.add("start") }
            panel.onClearRoute = { actions.add("clear") }
            panel.onDismiss = { actions.add("dismiss") }
            panel.onOverview = { actions.add("overview") }
            panel.show(trip)
            root.layoutAt(360, 640)
            val destination = "נהיגה אופליין · יעד: \u2068הספרייה · Library\u2069"
            assertTrue(root.label(destination).isShown)
            val collapsed = panel.visibleSheetHeight
            assertTrue(collapsed in 100..235)
            visible(root.label("התחלת ניווט"))
            assertFalse(root.isClickable)
            panel.offerOverview()
            root.layoutAt(360, 640)
            root.label("הצגת כל המסלול").performClick()
            root.label("הוראות").performClick()
            root.layoutAt(360, 640)
            assertTrue(panel.expanded && panel.visibleSheetHeight > collapsed)
            assertTrue(root.descendants.filterIsInstance<ScrollView>().single().canScrollVertically(1))
            panel.back()
            root.layoutAt(360, 640)
            assertFalse(panel.expanded)
            assertEquals(collapsed, panel.visibleSheetHeight)
            panel.back()
            assertEquals(listOf("overview", "dismiss"), actions)
            panel.show(trip)
            assertTrue(root.label(destination).isShown)
            root.label("התחלת ניווט").performClick()
            assertEquals(listOf("dismiss", "start"), actions.takeLast(2))
            panel.show(trip)
            root.label("הוראות").performClick()
            root.label("ניקוי המסלול מהמפה").performClick()
            assertEquals(listOf("clear", "dismiss"), actions.takeLast(2))
        }
    }

    @Test fun failureActionsMatchAvailableDataAndNeverPretendToNavigate() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val panel = RoutePanel(c.get(), Fonts(c.get().assets))
            val root = panel.buildView()
            c.get().setContentView(root)
            var retries = 0
            var settings = 0
            panel.onStartNavigation = { fail("missing steps") }
            panel.onRetry = { retries++ }
            panel.onOpenSettings = { settings++ }
            panel.show(trip.copy(canNavigate = false))
            assertFalse(root.descendants.filterIsInstance<TextView>().any { it.text == "התחלת ניווט" })
            for (reason in RouteUiState.Failure.Reason.entries) {
                panel.show(RouteUiState.Failure("יעד", reason))
                root.layoutAt(320, 568)
                val button = if (reason == RouteUiState.Failure.Reason.OFFLINE_DATA_MISSING)
                    "פתיחת ההגדרות" else "ניסיון חוזר"
                visible(root.label(button))
                root.label(button).performClick()
            }
            assertEquals(1, settings)
            assertEquals(2, retries)
        }
    }

    @Config(qualifiers = "iw-rIL-ldrtl-w640dp-h360dp-land-night-mdpi")
    @Test fun landscapeKeepsMapAndExitAvailableAndDoesNotReuseAnOldEta() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val fonts = Fonts(c.get().assets)
            val panel = RoutePanel(c.get(), fonts)
            val preview = panel.buildView()
            panel.onStartNavigation = {}
            c.get().setContentView(preview)
            panel.show(trip)
            preview.layoutAt(640, 320)
            assertTrue(panel.sideWidth in 280..320)
            assertEquals(0, panel.visibleSheetHeight)
            visible(preview.label("התחלת ניווט"))
            val guide = GuidanceView(c.get(), fonts)
            val root = guide.build()
            c.get().setContentView(root)
            var centered = 0
            guide.onRecenter = { centered++ }
            guide.show(0, 0)
            guide.bind(NavigationSession.State(32.0, 34.0, 1, "המשיכו", "פנו ימינה ".repeat(40), 150.0,
                5200.0, 720000, false, false, NavigationSession.Maneuver.RIGHT), "12 דקות · 5 ק״מ")
            guide.pauseFollowing()
            root.layoutAt(640, 320)
            visible(root.label("סיום הניווט"))
            visible(root.label("חזרה למיקום שלי בניווט"))
            val banner = root.descendants.filterIsInstance<ScrollView>().single()
            assertTrue(banner.canScrollVertically(1))
            assertTrue(banner.bottom + guide.bottomOcclusion + 48 <= root.height)
            root.label("חזרה למיקום שלי בניווט").performClick()
            assertTrue(guide.following && centered == 1)
            root.label("12 דקות")
            guide.showRerouting()
            guide.showArrived()
            root.label("הגעתם ליעד")
            assertFalse(root.descendants.filterIsInstance<TextView>().any { it.isShown && it.text == "12 דקות" })
        }
    }
}
