package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.OfflineFiles
import io.github.jcool_j.pocketil.data.SavedStore
import io.github.jcool_j.pocketil.ui.route.GuidanceView
import io.github.jcool_j.pocketil.ui.route.RoutePanel
import io.github.jcool_j.pocketil.ui.route.RouteUiState
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Walks real views: every tappable view needs a spoken label and a 48dp target.
 *  Runs at normal and large font scale; renders PNGs for inspection. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccessibilityAuditTest {
    private fun label(v: View): String {
        v.contentDescription?.let { if (it.isNotBlank()) return it.toString() }
        if (v is TextView && v.text.isNotBlank()) return v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) {
            val l = label(v.getChildAt(i)); if (l.isNotBlank()) return l
        }
        return ""
    }

    private fun audit(name: String, root: View): List<String> {
        val problems = mutableListOf<String>()
        fun walk(v: View) {
            if (v.visibility == View.VISIBLE && v.isClickable && v.isEnabled &&
                v.importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO) {
                val d = v.resources.displayMetrics.density
                if (label(v).isBlank()) problems += "$name: clickable ${v.javaClass.simpleName} has no label"
                if (v.width < 48 * d - 0.5 || v.height < 48 * d - 0.5)
                    problems += "$name: '${label(v).take(24)}' target ${(v.width / d).toInt()}x${(v.height / d).toInt()}dp"
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return problems
    }

    private fun layoutAndRender(host: View, scale: Float, file: String) {
        host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, 360, 640)
        val bmp = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
        host.draw(Canvas(bmp))
        val out = File("build/outputs/ui-screenshots/a11y-$file-x$scale.png")
        out.parentFile!!.mkdirs()
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun audit() {
        val all = mutableListOf<String>()
        for (scale in listOf(1f, 2f)) {
            Robolectric.buildActivity(Activity::class.java).setup().use { c ->
                val ctx = c.get()
                @Suppress("DEPRECATION")
                ctx.resources.displayMetrics.scaledDensity = ctx.resources.displayMetrics.density * scale
                ctx.resources.configuration.fontScale = scale
                val fonts = Fonts(ctx.assets)
                fun host(v: View) = FrameLayout(ctx).apply {
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    setBackgroundColor(android.graphics.Color.WHITE)
                    addView(v, FrameLayout.LayoutParams(-1, -1))
                }

                val g = GuidanceView(ctx, fonts); val gh = host(g.build()); ctx.setContentView(gh)
                g.show(0, 0); g.showWaiting("ממתין לאות GPS…")
                layoutAndRender(gh, scale, "guidance"); all += audit("guidance@$scale", gh)

                val rp = RoutePanel(ctx, fonts); val rh = host(rp.buildView())
                rp.onStartNavigation = {}; rp.onClearRoute = {}
                rp.show(RouteUiState.Ready("תל אביב", "כ-13 דקות", "8.4 ק״מ", listOf("צאו לדרך", "פנו ימינה", "הגעתם")))
                ctx.setContentView(rh); layoutAndRender(rh, scale, "route"); all += audit("route@$scale", rh)

                val saved = SavedPanel(ctx, fonts, SavedStore(ctx), onOpen = {})
                val sh = host(saved.buildView()); saved.open()
                ctx.setContentView(sh); layoutAndRender(sh, scale, "saved-empty"); all += audit("saved@$scale", sh)

                val s = SettingsPanel(ctx, fonts, ScreenState(), { OfflineFiles() }, {}, {}, {})
                val seth = host(s.buildView()); s.open()
                ctx.setContentView(seth); layoutAndRender(seth, scale, "settings"); all += audit("settings@$scale", seth)

                val bar = BottomNavBar(ctx, fonts).apply {
                    build(listOf(
                        BottomNavBar.TabSpec(BottomNavBar.Tab.EXPLORE, "גילוי", R.drawable.ic_explore_24),
                        BottomNavBar.TabSpec(BottomNavBar.Tab.SAVED, "שמורים", R.drawable.ic_bookmark_24),
                        BottomNavBar.TabSpec(BottomNavBar.Tab.SETTINGS, "הגדרות", R.drawable.ic_settings_24)))
                }
                val bh = host(bar.view); ctx.setContentView(bh); layoutAndRender(bh, scale, "bottombar"); all += audit("bottombar@$scale", bh)
            }
        }
        File("build/outputs/ui-screenshots/a11y-report.txt").writeText(all.distinct().joinToString("\n"))
        assertTrue("a11y problems:\n" + all.distinct().joinToString("\n"), all.isEmpty())
    }
}
