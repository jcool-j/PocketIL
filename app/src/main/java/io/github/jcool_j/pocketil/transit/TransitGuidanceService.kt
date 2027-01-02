package io.github.jcool_j.pocketil.transit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import io.github.jcool_j.pocketil.MainActivity

/**
 * Keeps a trip being followed while the screen is off or PocketIL is in the
 * background, and shows the current step in its notification. Without a
 * foreground service Android stops the location updates the moment the app
 * leaves the foreground, and the get-off prompt would never arrive.
 *
 * It owns no guidance logic: the activity decides what the current step is and
 * hands the text over, so there is one source of truth for the trip.
 */
class TransitGuidanceService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val step = latest
        if (step == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification(step.first, step.second))
            running = this
        } catch (_: SecurityException) {
            // Location access may have been revoked since the Start tap.
            stopSelf(startId)
        }
        // No saved session to resume after process death.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (running === this) running = null
        super.onDestroy()
    }

    private fun notification(title: String, detail: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "ניווט בתחבורה ציבורית", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "מציג את השלב הנוכחי בנסיעה"
                    setShowBadge(false)
                })
        }
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return builder
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(Notification.BigTextStyle().bigText(detail))
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "transit-guidance"
        private const val NOTIFICATION_ID = 42
        // The activity and service share the main thread and process.
        private var latest: Pair<String, String>? = null
        private var running: TransitGuidanceService? = null

        internal fun start(context: Context, state: TransitGuidance.State): Boolean {
            latest = state.title to state.detail
            return try {
                context.startForegroundService(Intent(context, TransitGuidanceService::class.java)) != null
            } catch (_: IllegalStateException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }

        internal fun update(state: TransitGuidance.State) {
            val step = state.title to state.detail
            if (latest == step) return
            latest = step
            refresh()
        }

        internal fun refresh() {
            val service = running ?: return
            val step = latest ?: return
            val manager = service.getSystemService(NotificationManager::class.java)
            if (manager.areNotificationsEnabled()) {
                manager.notify(NOTIFICATION_ID, service.notification(step.first, step.second))
            }
        }

        fun stop(context: Context) {
            latest = null
            running = null
            context.stopService(Intent(context, TransitGuidanceService::class.java))
        }
    }
}
