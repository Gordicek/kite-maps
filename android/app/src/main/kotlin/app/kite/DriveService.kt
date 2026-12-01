package app.kite

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.kite.core.ManeuverType
import java.util.UUID

/**
 * Keeps Kite running with the screen off or another app on top while a drive is going, the way
 * the iPhone keeps GPS on in the background. It shows a quiet "Driving with Kite" notification.
 */
class DriveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == END) {
            if (running && intent.data?.lastPathSegment == sessionId) MainActivity.model.endNavigation()
            else if (!running) stopSelf(startId)
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, kt("Driving", "Navigace"), NotificationManager.IMPORTANCE_LOW).apply {
                description = kt("Shown while Kite is guiding you", "Zobrazuje se při navigaci v Kite")
                setShowBadge(false)
            })
        }
        val n = build(this, title, text)
        // Always go foreground first, even when this start is only to stop: Android ends the app if a
        // service started with startForegroundService() stops before it calls startForeground().
        val foreground = runCatching {
            ServiceCompat.startForeground(this, 1, n,
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        }.isSuccess
        if (!foreground || intent?.action == STOP) {
            running = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "drive"
        private const val STOP = "app.kite.STOP_DRIVE"
        private const val END = "app.kite.END_GUIDANCE"
        private var running = false
        private var sessionId = ""
        private var title = "Driving with Kite"
        private var text = "Tap to go back to the map"
        private var shownAt = 0L
        private var critical: String? = null
        private var trip: LiveTripProgress? = null
        private var nextTurn: ManeuverType? = null
        private var mapVisible = true
        private var pipVisible = false

        /** The ordinary foreground notification stays up while Android owns the location service. */
        fun surface(visible: Boolean, pip: Boolean) {
            if (mapVisible == visible && pipVisible == pip) return
            mapVisible = visible
            pipVisible = pip
            if (running) publish(KiteApp.app)
        }

        private val notifyExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

        private fun publish(c: Context) {
            val snapTitle = title
            val snapText = text
            notifyExecutor.execute {
                runCatching { c.getSystemService(NotificationManager::class.java).notify(1, build(c, snapTitle, snapText)) }
            }
        }

        private fun turnIcon(type: ManeuverType?) = when (type) {
            ManeuverType.TURN_LEFT, ManeuverType.SHARP_LEFT, ManeuverType.RAMP_LEFT -> R.drawable.ic_nav_left
            ManeuverType.TURN_RIGHT, ManeuverType.SHARP_RIGHT, ManeuverType.RAMP_RIGHT -> R.drawable.ic_nav_right
            ManeuverType.SLIGHT_LEFT, ManeuverType.KEEP_LEFT, ManeuverType.FORK_LEFT -> R.drawable.ic_nav_keep_left
            ManeuverType.SLIGHT_RIGHT, ManeuverType.KEEP_RIGHT, ManeuverType.FORK_RIGHT -> R.drawable.ic_nav_keep_right
            ManeuverType.ROUNDABOUT -> R.drawable.ic_nav_roundabout
            ManeuverType.UTURN -> R.drawable.ic_nav_uturn
            ManeuverType.DEPART, ManeuverType.ARRIVE, null -> R.drawable.ic_shortcut_car
            else -> R.drawable.ic_nav_straight
        }

        private fun build(c: Context, title: String, text: String): Notification {
            val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val end = PendingIntent.getService(c, 0,
                Intent(c, DriveService::class.java).setAction(END)
                    .setData(Uri.Builder().scheme("kite-guidance").authority("session").appendPath(sessionId).build()),
                PendingIntent.FLAG_IMMUTABLE)
            val route = trip
            val standard = NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(if (critical != null && !mapVisible && !pipVisible) turnIcon(nextTurn) else R.drawable.ic_shortcut_car)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setSubText(route?.destination)
                .addAction(0, kt("End", "Ukončit"), end)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            val summary = critical ?: return standard
            if (Build.VERSION.SDK_INT < 36 || mapVisible || pipVisible || route == null) return standard
            val style = Notification.ProgressStyle()
                .setStyledByProgress(false)
                .setProgressSegments(route.segments.map { segment ->
                    Notification.ProgressStyle.Segment(segment.length).setColor(when (segment.trafficLevel) {
                        3 -> 0xFFD83946.toInt()
                        2 -> 0xFFDF742F.toInt()
                        1 -> 0xFFDCA53B.toInt()
                        else -> 0xFF008C82.toInt()
                    })
                })
                .setProgressPoints(route.stopsAhead.map { Notification.ProgressStyle.Point(it) })
                .setProgressTrackerIcon(Icon.createWithResource(c, R.drawable.ic_nav_location))
                .setProgress(route.position)
            return Notification.Builder.recoverBuilder(c, standard)
                .setRequestPromotedOngoing(true)
                .setShortCriticalText(summary)
                .setStyle(style)
                .build()
        }

        /**
         * The next turn and the arrival time on the notification, so they're on the lock screen and
         * over another app. Quiet: it never sounds or buzzes, and changes at most every two seconds.
         */
        internal fun show(c: Context, title: String, text: String, chip: String? = null, maneuver: ManeuverType? = null,
                          routeProgress: (() -> LiveTripProgress?)? = null) {
            if (!running) return
            val now = android.os.SystemClock.elapsedRealtime()
            val minInterval = if (mapVisible && !pipVisible) 12_000L else 2_000L
            if (nextTurn == maneuver && (critical == null) == (chip == null) &&
                title.substringAfter(" · ") == this.title.substringAfter(" · ") && now - shownAt < minInterval) return
            val needFullProgress = (!mapVisible && !pipVisible && Build.VERSION.SDK_INT >= 36) || trip == null
            val progress = if (needFullProgress) routeProgress?.invoke() else trip
            if (title == this.title && text == this.text && chip == critical && progress == trip && nextTurn == maneuver) return
            this.title = title
            this.text = text
            shownAt = now
            critical = chip
            nextTurn = maneuver
            trip = progress
            publish(c)
        }

        fun start(c: Context, initialTitle: String = kt("Driving with Kite", "Navigace v Kite")) {
            // Without location access Android refuses a location service, and that refusal ends the app.
            if (ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
            sessionId = UUID.randomUUID().toString()
            title = initialTitle; text = kt("Tap to go back to the map", "Klepnutím se vrátíte na mapu")
            critical = null
            nextTurn = null
            trip = null
            shownAt = 0L
            running = runCatching { c.startForegroundService(Intent(c, DriveService::class.java)) }.isSuccess
        }

        /**
         * Stops through the service itself rather than stopService(), so a drive ended straight after it
         * began (already at the destination) still goes foreground first, in order.
         */
        fun stop(c: Context) {
            if (!running) return
            running = false
            runCatching { c.startService(Intent(c, DriveService::class.java).setAction(STOP)) }
                .onFailure { runCatching { c.stopService(Intent(c, DriveService::class.java)) } }
        }
    }
}
