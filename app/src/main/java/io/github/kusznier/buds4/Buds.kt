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
import kotlinx.coroutines.Job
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

/** Battery levels in percent; null when the buds have not reported that part yet. */
data class Battery(val left: Int?, val right: Int?, val case: Int?)

data class BudsState(
    val address: String? = null,
    val name: String? = null,
    val connection: Connection = Connection.DISCONNECTED,
    val mode: AncMode? = null,
    val pendingMode: AncMode? = null,
    val battery: Battery? = null,
)

/** App-wide owner of the GATT session; the tile, the screen and the ACL receiver all go through it. */
@SuppressLint("MissingPermission")
object Buds {
    private const val PREFS = "buds"
    private const val KEY_ADDRESS = "address"
    private const val KEY_NAME = "name"
    private const val KEY_TRANSPORT = "transport"
    private const val KEY_MODE = "mode"
    private const val KEY_DEBUG = "debug"
    private const val KEY_TILE_ADDED = "tile_added"
    private const val STATUS_NOT_READY = 0x0E
    private const val HELLO_TIMEOUT_MS = 2_500L
    private const val REGISTER_SETTLE_MS = 1_500L
    private const val ANC_TIMEOUT_MS = 2_000L
    private const val LE_CONNECT_TIMEOUT_MS = 5_000L
    private const val BREDR_CONNECT_TIMEOUT_MS = 8_000L
    private const val PUSH_SEQ = 0xFF
    private const val BATTERY_TIMEOUT_MS = 2_000L
    private const val CMD_PUSH = 0x02
    private const val MAX_LOG_LINES = 300

    private lateinit var app: Context
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(BudsState())
    val state: StateFlow<BudsState> = _state.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val _debugEnabled = MutableStateFlow(false)
    val debugEnabled: StateFlow<Boolean> = _debugEnabled.asStateFlow()

    private val _tileAdded = MutableStateFlow(false)
    val tileAdded: StateFlow<Boolean> = _tileAdded.asStateFlow()

    private val sessionMutex = Mutex()
    private val commandMutex = Mutex()
    private var gatt: BudsGatt? = null
    private var pushJob: Job? = null

    /** Transport that worked last time; tried first on the next connect. BR/EDR by default. */
    @Volatile private var lastTransport = BluetoothDevice.TRANSPORT_BREDR
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        lastTransport = prefs.getInt(KEY_TRANSPORT, BluetoothDevice.TRANSPORT_BREDR)
        _debugEnabled.value = prefs.getBoolean(KEY_DEBUG, false)
        _tileAdded.value = prefs.getBoolean(KEY_TILE_ADDED, false)
        _state.value = BudsState(
            address = prefs.getString(KEY_ADDRESS, null),
            name = prefs.getString(KEY_NAME, null),
            // The buds keep their mode through the case, and only this app changes it here.
            mode = AncMode.fromValue(prefs.getInt(KEY_MODE, -1)),
        )
    }

    private fun rememberMode(mode: AncMode?) {
        val edit = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (mode == null) edit.remove(KEY_MODE) else edit.putInt(KEY_MODE, mode.value)
        edit.apply()
        setState { it.copy(mode = mode) }
    }

    fun setDebugEnabled(enabled: Boolean) {
        _debugEnabled.value = enabled
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DEBUG, enabled).apply()
    }

    fun setTileAdded(added: Boolean) {
        _tileAdded.value = added
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_TILE_ADDED, added).apply()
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
            .remove(KEY_MODE)
            .apply()
        setState { BudsState(address = device.address, name = name) }
        addLog("Selected ${name ?: "?"} (${device.address})")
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
                addLog("Retrying with a fresh session")
                sessionMutex.withLock { disconnect() }
                result = trySetMode(mode)
            }
            if (result == SetResult.ACCEPTED) rememberMode(mode)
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
                addLog("No response to ANC SET")
                SetResult.NO_RESPONSE
            }
            response.status == 0 -> {
                addLog("ANC → ${mode.name}: accepted")
                SetResult.ACCEPTED
            }
            response.status == STATUS_NOT_READY -> {
                addLog("ANC → ${mode.name}: buds not ready (0x0E), put them in your ears")
                SetResult.REJECTED
            }
            else -> {
                addLog("ANC → ${mode.name}: rejected (status ${response.status})")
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
        addLog("ANC SET 0x%02X → %s".format(value, status?.let { "status $it" } ?: "no response"))
        if (status == 0) rememberMode(AncMode.fromValue(value))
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
            addLog("No buds selected")
            return@withLock false
        }
        if (!hasPermission()) {
            addLog("BLUETOOTH_CONNECT permission missing")
            return@withLock false
        }
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            addLog("Bluetooth is off")
            return@withLock false
        }

        setState { it.copy(connection = Connection.CONNECTING) }
        val started = System.currentTimeMillis()
        val g = BudsGatt(app, ::addLog) {
            setState { it.copy(connection = Connection.DISCONNECTED) }
        }
        val device = adapter.getRemoteDevice(address)
        // LE is only reachable shortly after the buds connect; GATT over BR/EDR rides the audio link.
        val order = if (lastTransport == BluetoothDevice.TRANSPORT_BREDR) {
            listOf(BluetoothDevice.TRANSPORT_BREDR, BluetoothDevice.TRANSPORT_LE)
        } else {
            listOf(BluetoothDevice.TRANSPORT_LE, BluetoothDevice.TRANSPORT_BREDR)
        }
        val transport = order.firstOrNull { t ->
            val timeout = if (t == BluetoothDevice.TRANSPORT_LE) LE_CONNECT_TIMEOUT_MS else BREDR_CONNECT_TIMEOUT_MS
            g.connect(device, t, timeout)
        }
        if (transport == null) {
            setState { it.copy(connection = Connection.DISCONNECTED) }
            return@withLock false
        }
        if (transport != lastTransport) {
            lastTransport = transport
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_TRANSPORT, transport)
                .apply()
        }
        gatt = g
        pushJob?.cancel()
        pushJob = scope.launch { g.frames.collect { handlePush(it) } }

        val hello = g.request(Protocol.HELLO, HELLO_TIMEOUT_MS) {
            it.isResponse(Protocol.CAT_SYSTEM, Protocol.CMD_HELLO)
        }
        if (hello == null) addLog("No HELLO response, continuing")
        g.write(Protocol.REGISTER)
        delay(REGISTER_SETTLE_MS)

        addLog("Session ready in ${System.currentTimeMillis() - started} ms")
        setState { it.copy(connection = Connection.READY) }
        scope.launch { refreshBattery() }
        true
    }

    /** Unsolicited reports: category 04, command 02, seq FF; the first payload byte is the report type. */
    private fun handlePush(frame: Frame) {
        if (frame.category != Protocol.CAT_ANC || frame.command != CMD_PUSH || frame.seq != PUSH_SEQ) return
        val p = frame.payload
        if (p.isEmpty()) return
        when (p[0].toInt() and 0xFF) {
            0x01 -> Protocol.parseLevels(p, 1)?.let { updateBattery(it, "report") }
            0x02 -> addLog("Bud state (02): " + pairs(p).entries.joinToString { "${it.key}=%02X".format(it.value) })
        }
    }

    private fun updateBattery(levels: Map<Int, Int>, source: String) {
        // Merge: a report may cover only the buds or only the case.
        val old = _state.value.battery
        val battery = Battery(
            left = levels[1] ?: old?.left,
            right = levels[2] ?: old?.right,
            case = levels[3] ?: old?.case,
        )
        setState { it.copy(battery = battery) }
        addLog("Battery ($source): L ${battery.left ?: "?"}%, R ${battery.right ?: "?"}%, case ${battery.case ?: "?"}%")
    }

    /** Asks the buds for battery levels; logs the raw answer so its format can be confirmed. */
    suspend fun refreshBattery() = commandMutex.withLock {
        if (!ensureSession()) return@withLock
        val g = gatt ?: return@withLock
        val response = g.request(Protocol.BATTERY_QUERY, BATTERY_TIMEOUT_MS) {
            it.category == Protocol.CAT_BATTERY && (it.command and 0x80) != 0
        }
        if (response == null) {
            addLog("No response to battery query")
            return@withLock
        }
        val levels = Protocol.parseLevels(response.payload, 0)
        if (levels == null) {
            addLog("Unknown battery format: ${response.payload.toHex()}")
        } else {
            updateBattery(levels, "query")
        }
    }

    /** Decodes "<type> <count> (<id> <value>)*". */
    private fun pairs(p: ByteArray): Map<Int, Int> {
        if (p.size < 2) return emptyMap()
        val count = p[1].toInt() and 0xFF
        val result = mutableMapOf<Int, Int>()
        for (i in 0 until count) {
            val at = 2 + i * 2
            if (at + 1 >= p.size) break
            result[p[at].toInt() and 0xFF] = p[at + 1].toInt() and 0xFF
        }
        return result
    }

    fun disconnect() {
        pushJob?.cancel()
        pushJob = null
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
