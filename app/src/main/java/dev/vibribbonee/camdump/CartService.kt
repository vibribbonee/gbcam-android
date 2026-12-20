package dev.vibribbonee.camdump

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Keeps GBCam running while it talks to the cartridge (a read, QuickDump, a write), so the job finishes with the
 * screen off or another app in front: a foreground service with a progress notification and a wake lock. The work
 * itself stays in [CamViewModel.runOp]; this only keeps the process awake around it. When a job ends while GBCam
 * isn't on screen, a "done" notification says how it went.
 */
class CartService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Ten minutes at most, in case something hangs: a whole read takes about five seconds.
        lock = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GBCam:cart").apply { acquire(10 * 60_000L) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = progress(this, intent?.getStringExtra(EXTRA_LABEL) ?: "Working with the cartridge…", null)
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(ID_PROGRESS, n)
        } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        // The job may already be over (a quick failure): Android wants startForeground first, then it can stop.
        running = true
        if (!wanted) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        lock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val CH_PROGRESS = "cart"
        private const val CH_DONE = "cart_done"
        private const val ID_PROGRESS = 41
        private const val ID_DONE = 42
        private const val EXTRA_LABEL = "label"
        /** GBCam's screen is showing (set by [MainActivity]): no "done" notification needed then. */
        @Volatile var onScreen = false
        @Volatile private var wanted = false
        @Volatile private var running = false
        private var lastUpdate = 0L

        private fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH_PROGRESS, "Working with the cartridge", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "While GBCam reads or writes the cartridge." })
            nm.createNotificationChannel(NotificationChannel(CH_DONE, "Camera jobs done", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "When a read or QuickDump finishes while GBCam isn't on screen." })
        }

        private fun open(ctx: Context) = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

        private fun progress(ctx: Context, label: String, p: Float?): Notification {
            channels(ctx)
            return Notification.Builder(ctx, CH_PROGRESS)
                .setSmallIcon(R.drawable.ic_stat_cam).setContentTitle(label).setOngoing(true).setOnlyAlertOnce(true)
                .setContentIntent(open(ctx)).setCategory(Notification.CATEGORY_PROGRESS)
                .apply { if (p == null) setProgress(0, 0, true) else setProgress(100, (p * 100).toInt(), false) }
                .build()
        }

        private fun canNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun start(ctx: Context, label: String) {
            try {
                ctx.getSystemService(NotificationManager::class.java).cancel(ID_DONE)
                wanted = true
                ctx.startForegroundService(Intent(ctx, CartService::class.java).putExtra(EXTRA_LABEL, label))
            } catch (_: Exception) {
                // Not allowed from the background (started by plugging in with the screen off): the job still runs
                // while Android lets it.
            }
        }

        /** The progress notification follows the job's label and bar, a few times a second at most. */
        fun update(ctx: Context, label: String, p: Float?) {
            // Only while a job runs: a late update would leave an "ongoing" notification behind.
            if (!wanted) return
            val now = System.currentTimeMillis()
            if (now - lastUpdate < 300 && p != null && p < 1f) return
            lastUpdate = now
            if (canNotify(ctx)) try { ctx.getSystemService(NotificationManager::class.java).notify(ID_PROGRESS, progress(ctx, label, p)) } catch (_: Exception) {}
        }

        /** The job ended: stop keeping the app awake, and if nobody's looking, say how it went. */
        fun stop(ctx: Context, done: String?) {
            wanted = false
            if (running) ctx.stopService(Intent(ctx, CartService::class.java))
            // If Android didn't let the service start (plugged in with the screen off), the progress was posted
            // as a plain notification: take it away too.
            try { ctx.getSystemService(NotificationManager::class.java).cancel(ID_PROGRESS) } catch (_: Exception) {}
            if (done == null || onScreen || !canNotify(ctx)) return
            channels(ctx)
            val n = Notification.Builder(ctx, CH_DONE).setSmallIcon(R.drawable.ic_stat_cam).setContentTitle(APP_NAME)
                .setContentText(done).setStyle(Notification.BigTextStyle().bigText(done))
                .setContentIntent(open(ctx)).setAutoCancel(true).build()
            try { ctx.getSystemService(NotificationManager::class.java).notify(ID_DONE, n) } catch (_: Exception) {}
        }
    }
}

/**
 * Runs an action, asking once first (Android 13+) whether GBCam may post notifications: the progress while a job
 * runs with the screen off, and "done" afterwards. The action runs whatever the answer.
 */
@androidx.compose.runtime.Composable
fun rememberAskNotify(): (() -> Unit) -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val then = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<(() -> Unit)?>(null) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {
        then.value?.invoke(); then.value = null
    }
    return { action ->
        val prefs = ctx.getSharedPreferences("asked", Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("notify", false) &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("notify", true).apply()
            then.value = action; ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else action()
    }
}
