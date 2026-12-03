package io.github.kusznier.buds4

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.IBinder
import android.widget.RemoteViews
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service that runs while the buds are connected: keeps the GATT session open and shows
 * an ongoing notification with the noise-control buttons and the battery.
 */
class BudsService : Service() {
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel(this)
        startForeground(
            NOTIFICATION_ID,
            build(this, NotificationModel.from(this, Buds.state.value)),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        if (job == null) {
            val manager = getSystemService(NotificationManager::class.java)
            job = Buds.scope.launch {
                Buds.state
                    .map { NotificationModel.from(this@BudsService, it) }
                    .distinctUntilChanged()
                    .collect { manager.notify(NOTIFICATION_ID, build(this@BudsService, it)) }
            }
        }
        Buds.warmUp()
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Light and dark notification backgrounds need different button colors.
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, build(this, NotificationModel.from(this, Buds.state.value)))
    }

    override fun onDestroy() {
        job?.cancel()
        job = null
        super.onDestroy()
    }

    /** Only what the notification shows, so unrelated state changes do not re-post it. */
    data class NotificationModel(
        val highlighted: NoiseMode?,
        val subtitle: String?,
        val connection: Connection,
    ) {
        companion object {
            fun from(context: Context, state: BudsState) = NotificationModel(
                highlighted = state.pendingNoise ?: state.noise,
                subtitle = AncTileService.batteryText(context, state.battery),
                connection = state.connection,
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "controls"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_MODE = "mode"

        /** Modes shown as buttons, in this order. */
        private val BUTTONS = listOf(
            NoiseMode.ANC to Triple(R.id.btn_anc, R.id.icon_anc, R.id.label_anc),
            NoiseMode.TRANSPARENCY to Triple(R.id.btn_transparency, R.id.icon_transparency, R.id.label_transparency),
            NoiseMode.OFF to Triple(R.id.btn_off, R.id.icon_off, R.id.label_off),
        )

        fun start(context: Context) {
            if (!Buds.notificationEnabled.value || !Buds.isConfigured || !Buds.hasPermission()) return
            try {
                context.startForegroundService(Intent(context, BudsService::class.java))
            } catch (e: Exception) {
                // Android may refuse a background start; the tile and the app still work.
                Buds.addLog("Notification service not started: ${e.javaClass.simpleName}")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BudsService::class.java))
        }

        private fun createChannel(context: Context) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        private fun build(context: Context, model: NotificationModel): Notification {
            val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
            val idle = if (night) 0xFFE6E6EA.toInt() else 0xFF1C1C1E.toInt()
            val active = 0xFFFFFFFF.toInt()

            val views = RemoteViews(context.packageName, R.layout.notification_controls)
            BUTTONS.forEach { (mode, ids) ->
                val (button, icon, label) = ids
                val selected = model.highlighted == mode
                views.setInt(button, "setBackgroundResource", if (selected) R.drawable.notif_pill_selected else R.drawable.notif_pill)
                views.setImageViewResource(icon, mode.iconRes)
                views.setInt(icon, "setColorFilter", if (selected) active else idle)
                views.setTextViewText(label, context.getString(mode.shortRes))
                views.setTextColor(label, if (selected) active else idle)
                views.setOnClickPendingIntent(button, modeIntent(context, mode))
            }

            val subtitle = model.subtitle ?: context.getString(
                when (model.connection) {
                    Connection.READY -> R.string.status_connected
                    Connection.CONNECTING -> R.string.status_connecting
                    Connection.DISCONNECTED -> R.string.status_disconnected
                },
            )
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

            return Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(model.highlighted?.iconRes ?: R.drawable.ic_buds)
                .setSubText(subtitle)
                .setStyle(Notification.DecoratedCustomViewStyle())
                .setCustomContentView(views)
                .setCustomBigContentView(views)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }

        private fun modeIntent(context: Context, mode: NoiseMode): PendingIntent = PendingIntent.getBroadcast(
            context,
            mode.ordinal,
            Intent(context, NotificationActionReceiver::class.java).putExtra(EXTRA_MODE, mode.name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun modeFrom(intent: Intent): NoiseMode? =
            intent.getStringExtra(EXTRA_MODE)?.let { name -> NoiseMode.entries.firstOrNull { it.name == name } }
    }
}

/** Handles taps on the notification's mode buttons. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val mode = BudsService.modeFrom(intent) ?: return
        val state = Buds.state.value
        if (state.pendingNoise != null || state.noise == mode) return
        Buds.scope.launch { Buds.setNoise(mode) }
    }
}
