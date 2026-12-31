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
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "ניווט בתחבורה ציבורית"
        val detail = intent?.getStringExtra(EXTRA_DETAIL).orEmpty()
        startForeground(NOTIFICATION_ID, notification(title, detail))
        return START_STICKY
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
        return builder
            .setContentTitle(title)
            .setContentText(detail)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "transit-guidance"
        private const val NOTIFICATION_ID = 42
        const val EXTRA_TITLE = "title"
        const val EXTRA_DETAIL = "detail"

        /** Starts or updates the notification; safe to call on every step. */
        fun update(context: Context, title: String, detail: String) {
            val intent = Intent(context, TransitGuidanceService::class.java)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_DETAIL, detail)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                // A background start can be refused; the in-app card still works.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TransitGuidanceService::class.java))
        }
    }
}
