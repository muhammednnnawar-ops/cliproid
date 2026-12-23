package com.cliproid.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.cliproid.app.CliproidApp
import com.cliproid.app.R
import com.cliproid.app.data.ClipDatabase
import com.cliproid.app.data.Prefs
import com.cliproid.app.shizuku.ShizukuClipboardBridge
import com.cliproid.app.ui.MainActivity
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class ClipboardMonitorService : Service() {

    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var db: ClipDatabase
    private lateinit var prefs: Prefs
    private lateinit var bridge: ShizukuClipboardBridge

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        worker.execute { tryAttachShizuku() }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        worker.execute {
            bridge.detach()
            updateState(MonitorState.SHIZUKU_NOT_RUNNING, null)
        }
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                worker.execute { tryAttachShizuku() }
            } else {
                updateState(MonitorState.PERMISSION_DENIED, null)
            }
        }

    override fun onCreate() {
        super.onCreate()
        db = ClipDatabase.getInstance(this)
        prefs = Prefs(this)
        bridge = ShizukuClipboardBridge(this) {
            worker.execute { onClipboardChanged() }
        }

        startForegroundSafely(buildNotification("جاري الاتصال بـ Shizuku..."))

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)

        worker.execute { tryAttachShizuku() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REATTACH) {
            worker.execute { tryAttachShizuku() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        bridge.detach()
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun tryAttachShizuku() {
        if (!Shizuku.pingBinder()) {
            updateState(MonitorState.SHIZUKU_NOT_RUNNING, null)
            return
        }

        val granted = try {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }

        if (!granted) {
            updateState(MonitorState.PERMISSION_REQUIRED, null)
            return
        }

        val ok = bridge.attach()
        if (ok) {
            // Also grab whatever is currently on the clipboard once upon connecting
            onClipboardChanged()
            updateState(MonitorState.ACTIVE, null)
        } else {
            updateState(MonitorState.ERROR, bridge.lastError)
        }
    }

    private fun onClipboardChanged() {
        val text = bridge.readCurrentClip(prefs.skipSensitive) ?: return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        if (isSelfCopied(trimmed)) return

        val saved = db.insertOrBump(trimmed, prefs.deduplicate)
        if (saved) {
            updateNotificationCount()
            sendBroadcast(Intent(ACTION_CLIP_SAVED).setPackage(packageName))
        }
    }

    private fun updateState(state: MonitorState, error: String?) {
        currentState = state
        currentError = error
        val text = when (state) {
            MonitorState.ACTIVE -> "شغال تلقائياً عبر Shizuku • ${db.getTotalCount()} نسخة"
            MonitorState.SHIZUKU_NOT_RUNNING -> "في انتظار تشغيل Shizuku"
            MonitorState.PERMISSION_REQUIRED,
            MonitorState.PERMISSION_DENIED -> "مطلوب السماح بصلاحية Shizuku"
            MonitorState.ERROR -> "خطأ Shizuku: ${error ?: "غير معروف"}"
        }
        notifyUpdate(text)
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
    }

    private fun updateNotificationCount() {
        if (currentState == MonitorState.ACTIVE) {
            notifyUpdate("شغال تلقائياً عبر Shizuku • ${db.getTotalCount()} نسخة")
        }
    }

    private fun notifyUpdate(contentText: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIF_ID, buildNotification(contentText))
    }

    private fun startForegroundSafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CliproidApp.MONITOR_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_clip)
            .setContentTitle("Cliproid")
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(pi)
            .build()
    }

    enum class MonitorState {
        SHIZUKU_NOT_RUNNING,
        PERMISSION_REQUIRED,
        PERMISSION_DENIED,
        ACTIVE,
        ERROR
    }

    companion object {
        const val ACTION_CLIP_SAVED = "com.cliproid.app.ACTION_CLIP_SAVED"
        const val ACTION_STATE_CHANGED = "com.cliproid.app.ACTION_STATE_CHANGED"
        const val ACTION_REATTACH = "com.cliproid.app.ACTION_REATTACH"
        private const val NOTIF_ID = 1001

        @Volatile
        var currentState: MonitorState = MonitorState.SHIZUKU_NOT_RUNNING
            private set

        @Volatile
        var currentError: String? = null
            private set

        @Volatile
        private var lastSelfHash: String? = null

        @Volatile
        private var lastSelfTimeMs: Long = 0L

        fun markSelfCopied(text: String) {
            lastSelfHash = ClipDatabase.sha256(text.trim())
            lastSelfTimeMs = System.currentTimeMillis()
        }

        private fun isSelfCopied(trimmedText: String): Boolean {
            val hash = lastSelfHash ?: return false
            val elapsed = System.currentTimeMillis() - lastSelfTimeMs
            return elapsed in 0..2000L && ClipDatabase.sha256(trimmedText) == hash
        }

        fun start(context: Context, reattach: Boolean = false) {
            val intent = Intent(context, ClipboardMonitorService::class.java).apply {
                if (reattach) action = ACTION_REATTACH
            }
            context.startForegroundService(intent)
        }
    }
}
