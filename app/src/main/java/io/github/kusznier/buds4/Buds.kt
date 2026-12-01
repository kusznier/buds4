package io.github.kusznier.buds4

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Connection { DISCONNECTED, CONNECTING, READY }

data class BudsState(
    val address: String? = null,
    val name: String? = null,
    val connection: Connection = Connection.DISCONNECTED,
    val mode: AncMode? = null,
    val pendingMode: AncMode? = null,
)

/** App-wide owner of the GATT session; the tile, the screen and the ACL receiver all go through it. */
@SuppressLint("MissingPermission")
object Buds {
    private const val PREFS = "buds"
    private const val KEY_ADDRESS = "address"
    private const val KEY_NAME = "name"
    private const val HELLO_TIMEOUT_MS = 2_500L
    private const val REGISTER_SETTLE_MS = 1_500L
    private const val ANC_TIMEOUT_MS = 2_000L
    private const val MAX_LOG_LINES = 300

    private lateinit var app: Context
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(BudsState())
    val state: StateFlow<BudsState> = _state.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val sessionMutex = Mutex()
    private val commandMutex = Mutex()
    private var gatt: BudsGatt? = null
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _state.value = BudsState(
            address = prefs.getString(KEY_ADDRESS, null),
            name = prefs.getString(KEY_NAME, null),
        )
    }

    val isConfigured: Boolean get() = _state.value.address != null

    fun hasPermission(): Boolean =
        app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun bondedDevices(): List<BluetoothDevice> {
        if (!hasPermission()) return emptyList()
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        return adapter.bondedDevices.orEmpty().sortedBy { it.name ?: it.address }
    }

    fun selectDevice(device: BluetoothDevice) {
        disconnect()
        val name = if (hasPermission()) device.name else null
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ADDRESS, device.address)
            .putString(KEY_NAME, name)
            .apply()
        setState { BudsState(address = device.address, name = name) }
        addLog("Wybrano ${name ?: "?"} (${device.address})")
    }

    fun addLog(line: String) {
        val stamped = "${timeFormat.format(Date())}  $line"
        _log.update { (it + stamped).takeLast(MAX_LOG_LINES) }
    }

    fun clearLog() {
        _log.value = emptyList()
    }

    /** Tile tap: move to the next mode. Unknown current mode starts the cycle at ANC. */
    fun cycle() {
        val current = _state.value
        if (current.pendingMode != null) return
        val target = current.mode?.next() ?: AncMode.ANC
        scope.launch { setMode(target) }
    }

    fun warmUp() {
        scope.launch { ensureSession() }
    }

    suspend fun setMode(mode: AncMode): Boolean = commandMutex.withLock {
        setState { it.copy(pendingMode = mode) }
        try {
            var result = trySetMode(mode)
            if (result == SetResult.NO_RESPONSE) {
                // A stale link is the usual cause: rebuild the session once and retry.
                addLog("Ponawiam po odświeżeniu sesji")
                sessionMutex.withLock { disconnect() }
                result = trySetMode(mode)
            }
            when (result) {
                SetResult.ACCEPTED -> setState { it.copy(mode = mode) }
                SetResult.REJECTED -> setState { it.copy(mode = null) }
                SetResult.NO_RESPONSE -> Unit
            }
            result == SetResult.ACCEPTED
        } finally {
            setState { it.copy(pendingMode = null) }
        }
    }

    private enum class SetResult { ACCEPTED, REJECTED, NO_RESPONSE }

    private suspend fun trySetMode(mode: AncMode): SetResult {
        if (!ensureSession()) return SetResult.NO_RESPONSE
        val g = gatt ?: return SetResult.NO_RESPONSE
        val response = g.request(Protocol.ancSet(mode.value), ANC_TIMEOUT_MS) {
            it.isResponse(Protocol.CAT_ANC, Protocol.CMD_SET, Protocol.SEQ_ANC_SET)
        }
        return when {
            response == null -> {
                addLog("Brak odpowiedzi na ANC SET")
                SetResult.NO_RESPONSE
            }
            response.status == 0 -> {
                addLog("ANC → ${mode.label}: przyjęte")
                SetResult.ACCEPTED
            }
            else -> {
                addLog("ANC → ${mode.label}: odrzucone (status ${response.status})")
                SetResult.REJECTED
            }
        }
    }

    /** Sends an ANC SET with any mode byte (for probing Adaptive and other values). */
    suspend fun sendAncValue(value: Int): Int? = commandMutex.withLock {
        if (!ensureSession()) return@withLock null
        val g = gatt ?: return@withLock null
        val response = g.request(Protocol.ancSet(value), ANC_TIMEOUT_MS) {
            it.isResponse(Protocol.CAT_ANC, Protocol.CMD_SET, Protocol.SEQ_ANC_SET)
        }
        val status = response?.status
        addLog("ANC SET 0x%02X → %s".format(value, status?.let { "status $it" } ?: "brak odpowiedzi"))
        if (status == 0) setState { it.copy(mode = AncMode.fromValue(value)) }
        status
    }

    /** Sends any frame; responses show up in the log. */
    suspend fun sendRaw(bytes: ByteArray): Boolean = commandMutex.withLock {
        if (!ensureSession()) return@withLock false
        gatt?.write(bytes) ?: false
    }

    suspend fun ensureSession(): Boolean = sessionMutex.withLock {
        if (_state.value.connection == Connection.READY && gatt?.isConnected == true) {
            return@withLock true
        }
        val address = _state.value.address
        if (address == null) {
            addLog("Nie wybrano słuchawek")
            return@withLock false
        }
        if (!hasPermission()) {
            addLog("Brak uprawnienia BLUETOOTH_CONNECT")
            return@withLock false
        }
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            addLog("Bluetooth wyłączony")
            return@withLock false
        }

        setState { it.copy(connection = Connection.CONNECTING) }
        val started = System.currentTimeMillis()
        val g = BudsGatt(app, ::addLog) {
            setState { it.copy(connection = Connection.DISCONNECTED) }
        }
        if (!g.connect(adapter.getRemoteDevice(address))) {
            setState { it.copy(connection = Connection.DISCONNECTED) }
            return@withLock false
        }
        gatt = g

        val hello = g.request(Protocol.HELLO, HELLO_TIMEOUT_MS) {
            it.isResponse(Protocol.CAT_SYSTEM, Protocol.CMD_HELLO)
        }
        if (hello == null) addLog("Brak odpowiedzi na HELLO, kontynuuję")
        g.write(Protocol.REGISTER)
        delay(REGISTER_SETTLE_MS)

        addLog("Sesja gotowa w ${System.currentTimeMillis() - started} ms")
        setState { it.copy(connection = Connection.READY) }
        true
    }

    fun disconnect() {
        gatt?.close()
        gatt = null
        setState { it.copy(connection = Connection.DISCONNECTED) }
    }

    private fun setState(transform: (BudsState) -> BudsState) {
        _state.update(transform)
        // Lets the tile redraw even when Quick Settings is not open.
        TileService.requestListeningState(app, ComponentName(app, AncTileService::class.java))
    }
}
