package io.github.jcool_j.pocketil.transit

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.widget.FrameLayout
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.route.RoutePanel
import io.github.jcool_j.pocketil.ui.route.TransitRoutePresentation
import java.io.File
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w393dp-h873dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransitMapGeometryTest {
    private val origin = TransitCoordinate(0.45,0.12)
    private val destination = TransitCoordinate(0.66,0.89)
    private val a = TransitCoordinate(0.67,0.30)
    private val b = TransitCoordinate(0.58,0.72)
    private val ride = TransitLeg.Ride(1,0,0,1,1,2,60,300)
    private val day = LocalDate.of(2026,12,17)
    private val estimate = TransitPlanResult.Estimated(Instant.parse("2026-12-20T22:00:00Z"),
        TransitItinerary(490,listOf(TransitLeg.Access(1,120),ride,TransitLeg.Egress(2,120))),day,setOf(day.minusDays(4)))

    private fun geometry(result: TransitPlanResult = estimate, hasRide: Boolean = true) = TransitMapGeometry.from(
        result,origin,destination,{ if (it == 1) a else b }, { if (hasRide) listOf(a,TransitCoordinate(0.67,0.52), b) else null }, { x,y ->
            listOf(x,TransitCoordinate(x.lat,y.lon),y)
        })

    @Test fun uncertainRideLeavesOnlyVerifiedWalkingWithoutConnectingTheGap() {
        val valid = geometry()
        assertEquals(1,valid.rides.size)
        assertEquals(2,valid.walks.size)
        assertTrue(valid.legend().orEmpty().contains("מקווקו"))
        val noShape = geometry(hasRide = false)
        assertTrue(noShape.rides.isEmpty())
        assertEquals(valid.walks,noShape.walks)
        assertFalse(noShape.legend().orEmpty().contains("סגול"))
        assertEquals(a,noShape.walks.first().last())
        assertEquals(b,noShape.walks.last().first())
        val itinerary = TransitRoutePresentation.from(estimate,{ "תחנה $it" }) { error("Stale fare") }
        assertNotNull(itinerary.warning)
        assertTrue(itinerary.lines.any { "התעריף לא מאומת" in it })
        assertNull(geometry(TransitPlanResult.NoWalkableStops).legend())
    }

    /** CPU preview of shared styles and real route panel, not a native MapLibre render. */
    @Test fun writeSyntheticCpuPreviewWhenRequested() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val root = FrameLayout(activity)
        val lines = geometry()
        root.addView(object : View(activity) {
            override fun onDraw(canvas: Canvas) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                canvas.drawColor(Color.parseColor("#e6eceb"))
                fun draw(paths: List<List<TransitCoordinate>>, color: Int, widthDp: Float, dash: Boolean) {
                    val widthPx = widthDp * resources.displayMetrics.density
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = widthPx; paint.color = color
                    paint.pathEffect = if (dash) DashPathEffect(floatArrayOf(widthPx*TransitMapStyle.WALK_DASH,widthPx*TransitMapStyle.WALK_GAP),0f) else null
                    for (path in paths) {
                        val vector = Path()
                        path.forEachIndexed { i,p ->
                            val x = p.lon.toFloat()*width; val y = p.lat.toFloat()*height*0.64f
                            if (i == 0) vector.moveTo(x,y) else vector.lineTo(x,y)
                        }
                        canvas.drawPath(vector,paint)
                    }
                }
                draw(lines.rides,Color.WHITE,8f,false)
                draw(lines.rides,Color.parseColor(TransitMapStyle.RIDE_COLOR),TransitMapStyle.RIDE_WIDTH,false)
                draw(lines.walks,Color.WHITE,7f,true)
                draw(lines.walks,Color.parseColor(TransitMapStyle.WALK_COLOR),TransitMapStyle.WALK_WIDTH,true)
            }
        },FrameLayout.LayoutParams(-1,-1))
        val panel = RoutePanel(activity,Fonts(activity.assets))
        root.addView(panel.buildView(),FrameLayout.LayoutParams(-1,-1))
        activity.setContentView(root)
        panel.showTransit("יעד סינתטי לבדיקה", TransitRoutePresentation.from(estimate,{ "תחנת בדיקה $it" }) { error("Stale fare") }, lines.legend())
        val w = 1179; val h = 2619
        root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
        root.layout(0,0,w,h)
        assertTrue(panel.visibleSheetHeight > 0)
        val path = System.getenv("POCKETIL_TRANSIT_CPU_PREVIEW") ?: return
        val bitmap = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(path).outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        bitmap.recycle()
    }
}
