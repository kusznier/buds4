package io.github.kusznier.buds4

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Quick Settings tile. Title: current noise-control mode with its icon. Subtitle: battery.
 * Each tap moves to the next mode of the buds' touch-and-hold cycle; a long-press opens the app.
 */
class AncTileService : TileService() {
    private var job: Job? = null

    override fun onTileAdded() {
        Buds.setTileAdded(true)
    }

    override fun onTileRemoved() {
        Buds.setTileAdded(false)
    }

    override fun onStartListening() {
        job?.cancel()
        job = Buds.scope.launch(Dispatchers.Main) {
            Buds.state.collect { render(it) }
        }
    }

    override fun onStopListening() {
        job?.cancel()
        job = null
    }

    override fun onClick() {
        if (!Buds.isConfigured || !Buds.hasPermission()) {
            openApp()
            return
        }
        Buds.cycle()
    }

    private fun render(state: BudsState) {
        val tile = qsTile ?: return
        val pending = state.pendingNoise
        val mode = state.noise

        when {
            !Buds.isConfigured || !Buds.hasPermission() -> {
                tile.label = getString(R.string.tile_label)
                tile.subtitle = getString(R.string.tile_setup)
                tile.icon = Icon.createWithResource(this, R.drawable.ic_buds)
                tile.state = Tile.STATE_INACTIVE
            }
            pending != null -> {
                tile.label = getString(pending.titleRes)
                tile.subtitle = getString(R.string.tile_switching)
                tile.icon = Icon.createWithResource(this, pending.iconRes)
                tile.state = Tile.STATE_ACTIVE
            }
            else -> {
                tile.label = mode?.let { getString(it.titleRes) } ?: getString(R.string.tile_label)
                tile.subtitle = batteryText(this, state.battery) ?: connectionText(state.connection)
                tile.icon = Icon.createWithResource(this, mode?.iconRes ?: R.drawable.ic_buds)
                tile.state = if (mode == null || mode == NoiseMode.OFF) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            }
        }
        tile.updateTile()
    }

    private fun connectionText(connection: Connection): String = getString(
        when (connection) {
            Connection.READY -> R.string.status_connected
            Connection.CONNECTING -> R.string.status_connecting
            Connection.DISCONNECTED -> R.string.status_disconnected
        },
    )

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** "100%", "L 90 · R 85%", plus "· case 60%" when the case level is known. */
        fun batteryText(context: Context, battery: Battery?): String? {
            if (battery == null) return null
            val left = battery.left?.percent
            val right = battery.right?.percent
            val buds = when {
                left != null && right != null && left == right ->
                    context.getString(R.string.battery_single, left)
                left != null && right != null ->
                    context.getString(R.string.battery_left_right, left, right)
                left != null -> context.getString(R.string.battery_single, left)
                right != null -> context.getString(R.string.battery_single, right)
                else -> null
            }
            val case = battery.case?.percent
            return when {
                buds != null && case != null -> context.getString(R.string.battery_with_case, buds, case)
                buds != null -> buds
                case != null -> context.getString(R.string.battery_with_case, "–", case)
                else -> null
            }
        }
    }
}
