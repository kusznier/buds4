package io.github.kusznier.buds4

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Quick Settings tile: each tap moves ANC → Transparency → Off → ANC. Long-press opens the app. */
class AncTileService : TileService() {
    private var job: Job? = null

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
        tile.label = getString(R.string.tile_label)
        when {
            !Buds.isConfigured || !Buds.hasPermission() -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = "Skonfiguruj"
            }
            state.pendingMode != null -> {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = "→ ${state.pendingMode.label}…"
            }
            state.connection == Connection.CONNECTING -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = "Łączenie…"
            }
            state.mode != null -> {
                tile.state = if (state.mode == AncMode.OFF) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
                tile.subtitle = withBattery(state.mode.label, state)
            }
            state.connection == Connection.READY -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = withBattery("Połączono", state)
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = "Stuknij, aby ustawić"
            }
        }
        tile.updateTile()
    }

    private fun withBattery(text: String, state: BudsState): String {
        val battery = state.battery?.short().orEmpty()
        return if (battery.isEmpty()) text else "$text · $battery"
    }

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
}
