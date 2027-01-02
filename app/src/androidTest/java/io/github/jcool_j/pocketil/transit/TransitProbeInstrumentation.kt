package io.github.jcool_j.pocketil.transit

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/** Trigger the non-exported debug-only screen from inside the app process. */
class TransitProbeInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            val activity = startActivitySync(Intent().setClassName(targetContext.packageName,
                "io.github.jcool_j.pocketil.transit.TransitProbeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val deadline = SystemClock.elapsedRealtime() + 45_000
            var summary = ""
            var mapReady = false
            while (SystemClock.elapsedRealtime() < deadline) {
                runOnMainSync {
                    summary = visibleText(activity.window.decorView)
                    mapReady = (activity as TransitProbeActivity).transitLayersReady
                }
                if ((mapReady && "התעריף לא מאומת" in summary) || "probe failed" in summary) break
                SystemClock.sleep(200)
            }
            check(listOf("בערך 00:01 עד 00:05", "תוקף הנתונים הסתיים ב־2026-12-17", "התעריף לא מאומת", "יעד סינתטי לבדיקה", "הליכה לתחנת", "הליכה מהתחנה ליעד")
                .all { it in summary }) { "Unexpected synthetic probe screen" }
            check(mapReady && "קו ירוק מקווקו" in summary) { "Synthetic transit map layers or legend missing" }
            SystemClock.sleep(350)
            val image = checkNotNull(uiAutomation.takeScreenshot()) { "No emulator screenshot" }
            java.io.File(targetContext.filesDir, "synthetic-transit-result.png").outputStream().use {
                check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
            image.recycle()
            result.putString("stream", "\nTRANSIT_PROBE_OK: overnight route, exact fare, estimated after expiry, private synthetic fixture\n")
            finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("stream", "\nTRANSIT_PROBE_FAILED: ${e::class.java.simpleName}: ${e.message}\n")
            finish(Activity.RESULT_CANCELED, result)
        }
    }

    private fun visibleText(view: View): String = when (view) {
        is TextView -> view.text.toString()
        is ViewGroup -> (0 until view.childCount).joinToString("\n") { visibleText(view.getChildAt(it)) }
        else -> ""
    }
}
