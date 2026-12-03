package io.github.kusznier.buds4

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.service.quicksettings.TileService
import androidx.annotation.StringRes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

enum class Connection { DISCONNECTED, CONNECTING, READY }

data class BudsState(
    val address: String? = null,
    val name: String? = null,
    val connection: Connection = Connection.DISCONNECTED,
    val noise: NoiseMode? = null,
    val ancLevel: AncLevel? = null,
    val pendingNoise: NoiseMode? = null,
    val battery: Battery? = null,
    val wearing: Wearing? = null,
    val holdCycle: List<NoiseMode>? = null,
    val eq: Int? = null,
    val customPresets: List<Preset> = emptyList(),
    val gestures: List<Gesture> = emptyList(),
    val features: Map<Int, Int> = emptyMap(),
    val devices: List<HostDevice> = emptyList(),
    val bass: Int? = null,
    val promptVolume: Int? = null,
    val codec: String? = null,
    val firmware: String? = null,
    val fit: Map<Int, FitResult>? = null,
    val fitRunning: Boolean = false,
    val ringing: Boolean = false,
    val busy: Boolean = false,
) {
    fun isOn(feature: Feature): Boolean? = features[feature.id]?.let { it == 1 }

    /** Modes the tile cycles through: the buds' touch-and-hold cycle, or ANC → Transparency → Off. */
    val tileCycle: List<NoiseMode>
        get() = holdCycle?.takeIf { it.isNotEmpty() } ?: NoiseMode.DEFAULT_CYCLE
}

/**
 * App-wide owner of the GATT session. Every change waits for the buds' acknowledgement and then
 * reads the setting back, so the state shown is what the buds report.
 */
@SuppressLint("MissingPermission")
object Buds {
    private const val PREFS = "buds"
    private const val KEY_ADDRESS = "address"
    private const val KEY_NAME = "name"
    private const val KEY_TRANSPORT = "transport"
    private const val KEY_NOISE = "noise"
    private const val KEY_DEBUG = "debug"
    private const val KEY_TILE_ADDED = "tile_added"
    private const val KEY_NOTIFICATION = "notification"
    private const val LE_CONNECT_TIMEOUT_MS = 5_000L
    private const val BREDR_CONNECT_TIMEOUT_MS = 8_000L
    private const val REPLY_TIMEOUT_MS = 2_000L
    private const val FIT_TIMEOUT_MS = 20_000L
    private const val MAX_LOG_LINES = 400
    private val SUBSCRIBE_EVENTS = listOf(
        Protocol.EVENT_BATTERY,
        Protocol.EVENT_WEARING,
        Protocol.EVENT_NOISE,
        Protocol.EVENT_FIT,
    )

    private lateinit var app: Context
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(BudsState())
    val state: StateFlow<BudsState> = _state.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    /** Short user-facing messages (errors, refusals) for a snackbar. */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _debugEnabled = MutableStateFlow(false)
    val debugEnabled: StateFlow<Boolean> = _debugEnabled.asStateFlow()

    private val _tileAdded = MutableStateFlow(false)
    val tileAdded: StateFlow<Boolean> = _tileAdded.asStateFlow()

    /** Ongoing notification with the mode buttons while the buds are connected. */
    private val _notificationEnabled = MutableStateFlow(true)
    val notificationEnabled: StateFlow<Boolean> = _notificationEnabled.asStateFlow()

    private val sessionMutex = Mutex()
    private val requestMutex = Mutex()
    private var gatt: BudsGatt? = null
    private var eventJob: Job? = null
    private var seq = 0
    private val busyCount = AtomicInteger(0)
    private var fitWaiter: CompletableDeferred<Map<Int, FitResult>>? = null

    /** Transport that worked last time; tried first on the next connect. BR/EDR by default. */
    @Volatile private var lastTransport = BluetoothDevice.TRANSPORT_BREDR
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        app = context.applicationContext
        val prefs = prefs()
        lastTransport = prefs.getInt(KEY_TRANSPORT, BluetoothDevice.TRANSPORT_BREDR)
        _debugEnabled.value = prefs.getBoolean(KEY_DEBUG, false)
        _tileAdded.value = prefs.getBoolean(KEY_TILE_ADDED, false)
        _notificationEnabled.value = prefs.getBoolean(KEY_NOTIFICATION, true)
        _state.value = BudsState(
            address = prefs.getString(KEY_ADDRESS, null),
            name = prefs.getString(KEY_NAME, null),
            noise = prefs.getString(KEY_NOISE, null)?.let { saved ->
                NoiseMode.entries.firstOrNull { it.name == saved }
            },
        )
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // region Settings and device selection

    fun setDebugEnabled(enabled: Boolean) {
        _debugEnabled.value = enabled
        prefs().edit().putBoolean(KEY_DEBUG, enabled).apply()
    }

    fun setTileAdded(added: Boolean) {
        _tileAdded.value = added
        prefs().edit().putBoolean(KEY_TILE_ADDED, added).apply()
    }

    fun setNotificationEnabled(enabled: Boolean) {
        _notificationEnabled.value = enabled
        prefs().edit().putBoolean(KEY_NOTIFICATION, enabled).apply()
        if (enabled) {
            if (_state.value.connection == Connection.READY) BudsService.start(app)
        } else {
            BudsService.stop(app)
        }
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
        prefs().edit()
            .putString(KEY_ADDRESS, device.address)
            .putString(KEY_NAME, name)
            .remove(KEY_NOISE)
            .apply()
        setState { BudsState(address = device.address, name = name) }
        addLog("Selected ${name ?: "?"} (${device.address})")
    }

    // endregion

    // region Log and messages

    fun addLog(line: String) {
        val stamped = "${timeFormat.format(Date())}  $line"
        _log.update { (it + stamped).takeLast(MAX_LOG_LINES) }
    }

    fun clearLog() {
        _log.value = emptyList()
    }

    private fun notify(@StringRes res: Int, vararg args: Any) {
        val text = app.getString(res, *args)
        addLog("Message: $text")
        _messages.tryEmit(text)
    }

    // endregion

    // region Session

    fun warmUp() {
        scope.launch { ensureSession() }
    }

    fun refresh() {
        scope.launch { if (ensureSession()) refreshAll() }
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
            setState { it.copy(connection = Connection.DISCONNECTED, ringing = false, fitRunning = false) }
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
            prefs().edit().putInt(KEY_TRANSPORT, transport).apply()
        }
        gatt = g
        eventJob?.cancel()
        eventJob = scope.launch { g.frames.collect { handleFrame(it) } }

        if (query(Protocol.HANDSHAKE) == null) addLog("No handshake reply, continuing")
        query(Protocol.IDENTITY)?.let { p ->
            if (p.size == 4 && p[0].toInt() == 0) {
                addLog("Model %06X".format(p.u(1) or (p.u(2) shl 8) or (p.u(3) shl 16)))
            }
        }
        subscribeEvents()

        addLog("Session ready in ${System.currentTimeMillis() - started} ms")
        setState { it.copy(connection = Connection.READY) }
        scope.launch { refreshAll() }
        true
    }

    private suspend fun subscribeEvents() {
        val offered = query(Protocol.EVENTS_OFFERED) ?: return
        if (offered.size < 2 || offered[0].toInt() != 0 || offered.size != offered.u(1) + 2) return
        val available = (2 until offered.size).map { offered.u(it) }.toSet()
        val ids = SUBSCRIBE_EVENTS.filter { it in available }
        if (ids.isEmpty()) return
        val payload = byteArrayOf(ids.size.toByte()) + ids.map { it.toByte() }.toByteArray()
        query(Protocol.SUBSCRIBE, payload)
        addLog("Subscribed to events $ids")
    }

    fun disconnect() {
        eventJob?.cancel()
        eventJob = null
        gatt?.close()
        gatt = null
        setState { it.copy(connection = Connection.DISCONNECTED, ringing = false, fitRunning = false) }
    }

    @Synchronized
    private fun nextSeq(): Int {
        seq = if (seq >= 254) 1 else seq + 1
        return seq
    }

    /** Sends [command] and returns the reply payload (status byte first), or null without a reply. */
    private suspend fun query(command: Int, payload: ByteArray = ByteArray(0)): ByteArray? {
        val g = gatt ?: return null
        return requestMutex.withLock {
            val s = nextSeq()
            val reply = g.request(Protocol.encode(command, s, payload), REPLY_TIMEOUT_MS) { it.isReplyTo(command, s) }
            if (reply == null) addLog("No reply to %04X".format(command))
            reply?.payload
        }
    }

    /** A write is accepted only with status 00; refusals become a message for the user. */
    private suspend fun write(command: Int, payload: ByteArray): Boolean {
        val reply = query(command, payload)
        val status = reply?.firstOrNull()?.toInt()?.and(0xFF)
        return when (status) {
            null -> {
                notify(R.string.error_no_reply)
                false
            }
            Protocol.STATUS_OK -> true
            Protocol.STATUS_NOT_WORN -> {
                notify(R.string.error_not_worn)
                false
            }
            else -> {
                notify(R.string.error_refused, status)
                false
            }
        }
    }

    /** Runs [block] with a live session, marking the app busy meanwhile. */
    private suspend fun <T> operation(block: suspend () -> T): T? {
        if (!ensureSession()) {
            notify(R.string.error_not_connected)
            return null
        }
        if (busyCount.incrementAndGet() == 1) setState { it.copy(busy = true) }
        return try {
            block()
        } finally {
            if (busyCount.decrementAndGet() == 0) setState { it.copy(busy = false) }
        }
    }

    // endregion

    // region Reads

    suspend fun refreshAll() {
        readNoise()
        readHoldCycle()
        readBattery()
        readWearing()
        readEq()
        readCustomPresets()
        readGestures()
        readFeatures()
        readDevices()
        readBass()
        readPromptVolume()
        readCodec()
        readFirmware()
    }

    private suspend fun readNoise() {
        val raw = query(Protocol.READ_STATE, byteArrayOf(Protocol.STATE_NOISE.toByte(), 1))?.let(Parse::noiseRaw) ?: return
        applyNoise(raw)
    }

    private fun applyNoise(raw: Int) {
        val mode = NoiseMode.fromReport(raw)
        addLog("Noise state raw $raw → ${mode ?: "unknown"}")
        setState { s ->
            s.copy(noise = mode, ancLevel = AncLevel.fromReport(raw) ?: s.ancLevel.takeIf { mode == NoiseMode.ANC })
        }
        prefs().edit().putString(KEY_NOISE, mode?.name).apply()
    }

    private suspend fun readHoldCycle() {
        val mask = query(Protocol.READ_STATE, byteArrayOf(Protocol.STATE_HOLD_CYCLE.toByte(), 1))
            ?.let(Parse::holdCycleMask) ?: return
        setState { it.copy(holdCycle = NoiseMode.fromCycleMask(mask)) }
    }

    suspend fun readBattery() {
        val battery = query(Protocol.BATTERY)?.let { Parse.battery(it, statusFirst = true) } ?: return
        setState { it.copy(battery = (it.battery ?: Battery()).merge(battery)) }
    }

    private suspend fun readWearing() {
        val wearing = query(Protocol.WEARING)?.let(Parse::wearing) ?: return
        setState { it.copy(wearing = (it.wearing ?: Wearing()).merge(wearing)) }
    }

    private suspend fun readEq() {
        val eq = query(Protocol.EQ)?.let(Parse::byteValue) ?: return
        setState { it.copy(eq = eq) }
    }

    private suspend fun readCustomPresets() {
        val presets = query(Protocol.CUSTOM_PRESETS)?.let(Parse::customPresets) ?: return
        setState { it.copy(customPresets = presets) }
    }

    private suspend fun readGestures() {
        val gestures = query(Protocol.GESTURES)?.let(Parse::gestures) ?: return
        setState { it.copy(gestures = gestures) }
    }

    private suspend fun readFeatures() {
        val ids = Protocol.FEATURE_QUERY
        val payload = byteArrayOf(ids.size.toByte()) + ids.map { it.toByte() }.toByteArray()
        val features = query(Protocol.FEATURES, payload)?.let(Parse::features) ?: return
        setState { it.copy(features = features) }
    }

    private suspend fun readDevices() {
        val devices = query(Protocol.DEVICES)?.let(Parse::devices) ?: return
        setState { it.copy(devices = devices) }
    }

    private suspend fun readBass() {
        val bass = query(Protocol.BASS)?.let(Parse::bass) ?: return
        setState { it.copy(bass = bass) }
    }

    private suspend fun readPromptVolume() {
        val volume = query(Protocol.PROMPT_VOLUME)?.let(Parse::byteValue) ?: return
        setState { it.copy(promptVolume = volume) }
    }

    private suspend fun readCodec() {
        val codec = query(Protocol.CODEC)?.let(Parse::byteValue) ?: return
        setState { it.copy(codec = CODECS[codec]) }
    }

    private suspend fun readFirmware() {
        val firmware = query(Protocol.FIRMWARE)?.let(Parse::firmware) ?: return
        setState { it.copy(firmware = firmware) }
    }

    // endregion

    // region Changes

    /** Tile tap: next mode in the tile cycle; an unknown or off-cycle mode starts at the first one. */
    fun cycle() {
        val current = _state.value
        if (current.pendingNoise != null) return
        val modes = current.tileCycle
        val index = modes.indexOf(current.noise)
        val target = if (index < 0) modes.first() else modes[(index + 1) % modes.size]
        scope.launch { setNoise(target) }
    }

    suspend fun setNoise(mode: NoiseMode): Boolean {
        setState { it.copy(pendingNoise = mode) }
        try {
            return operation {
                if (!write(Protocol.SET_NOISE, mode.setPayload())) return@operation false
                readNoise()
                val applied = _state.value.noise == mode
                if (!applied) notify(R.string.error_not_applied)
                applied
            } ?: false
        } finally {
            setState { it.copy(pendingNoise = null) }
        }
    }

    suspend fun setAncLevel(level: AncLevel) = operation {
        if (write(Protocol.SET_NOISE, level.setPayload())) readNoise()
    }

    suspend fun setHoldCycle(modes: Collection<NoiseMode>) = operation {
        if (modes.isEmpty()) return@operation
        val payload = byteArrayOf(Protocol.STATE_HOLD_CYCLE.toByte(), 1) +
            Protocol.minimalLe(NoiseMode.cycleMask(modes))
        if (write(Protocol.SET_NOISE, payload)) readHoldCycle()
    }

    /** Rewrites every non-call slot of the table for ([device], [action]); other entries are sent back unchanged. */
    suspend fun setGesture(device: Int, action: Int, function: Int) = operation {
        val table = _state.value.gestures
        var matched = 0
        val entries = table.map { e ->
            if (e.device == device && e.action == action && e.button != Gestures.CALL_BUTTON) {
                matched++
                e.copy(function = function)
            } else {
                e
            }
        }
        if (matched == 0) return@operation
        val payload = byteArrayOf(entries.size.toByte()) + entries.flatMap { it.bytes().toList() }.toByteArray()
        if (write(Protocol.SET_GESTURES, payload)) readGestures()
    }

    suspend fun setCallGesture(action: Int, function: Int) = operation {
        val payload = byteArrayOf(1, 4, Gestures.CALL_BUTTON.toByte(), action.toByte(), function.toByte())
        if (write(Protocol.SET_GESTURES, payload)) readGestures()
    }

    suspend fun setFeature(feature: Feature, on: Boolean) = operation {
        if (!write(Protocol.SET_SWITCH, byteArrayOf(feature.id.toByte(), if (on) 1 else 0))) return@operation
        readFeatures()
        if (feature == Feature.DUAL_CONNECTION) {
            // The vendor app sends this state frame after every dual-connection toggle.
            query(Protocol.DUAL_FOLLOW_UP, byteArrayOf(8, 0, if (on) 0 else 1))
            readDevices()
        }
        if (_state.value.isOn(feature) != on) notify(R.string.error_not_applied)
    }

    suspend fun setEq(id: Int) = operation {
        if (write(Protocol.SET_EQ, byteArrayOf(id.toByte()))) readEq()
    }

    suspend fun setBass(level: Int) = operation {
        if (write(Protocol.SET_BASS, byteArrayOf(0xFB.toByte(), 5, level.coerceIn(-5, 5).toByte()))) readBass()
    }

    suspend fun setPromptVolume(volume: Int) = operation {
        if (write(Protocol.SET_PROMPT_VOLUME, byteArrayOf(volume.coerceIn(1, 10).toByte()))) readPromptVolume()
    }

    suspend fun ring(on: Boolean) = operation {
        if (write(Protocol.FIND, byteArrayOf(if (on) 1 else 0))) setState { it.copy(ringing = on) }
    }

    suspend fun fitTest() = operation {
        val waiter = CompletableDeferred<Map<Int, FitResult>>()
        fitWaiter = waiter
        setState { it.copy(fit = null, fitRunning = true) }
        try {
            if (!write(Protocol.FIT_TEST, byteArrayOf(1))) return@operation
            val result = withTimeoutOrNull(FIT_TIMEOUT_MS) { waiter.await() }
            if (result == null) notify(R.string.error_no_reply)
            setState { it.copy(fit = result) }
        } finally {
            fitWaiter = null
            query(Protocol.FIT_TEST, byteArrayOf(0))
            setState { it.copy(fitRunning = false) }
        }
    }

    /** Debug: sends any command with any payload and logs the reply. */
    suspend fun debugQuery(command: Int, payload: ByteArray) = operation {
        val reply = query(command, payload)
        addLog("Reply %04X: %s".format(command, reply?.toHex() ?: "none"))
    }

    /** Debug: writes raw bytes; replies show up in the log. */
    suspend fun sendRaw(bytes: ByteArray) = operation { gatt?.write(bytes) }

    // endregion

    // region Events

    private fun handleFrame(frame: Frame) {
        if (frame.command and Protocol.REPLY != 0) return
        val p = frame.payload
        when (frame.command) {
            Protocol.EVENT -> if (p.isNotEmpty()) handleEvent(p.u(0), p.copyOfRange(1, p.size))
            Protocol.EQ_EVENT -> if (p.size == 1) setState { it.copy(eq = p.u(0)) }
            else -> addLog("Unhandled frame %04X".format(frame.command))
        }
    }

    private fun handleEvent(type: Int, body: ByteArray) {
        when (type) {
            Protocol.EVENT_BATTERY -> Parse.battery(body, statusFirst = false)?.let { b ->
                setState { it.copy(battery = (it.battery ?: Battery()).merge(b)) }
            }
            Protocol.EVENT_WEARING -> Parse.wearing(body)?.let { w ->
                val before = _state.value.wearing
                val after = (before ?: Wearing()).merge(w)
                setState { it.copy(wearing = after) }
                // The case reports its battery only with the lid open, and opening it does not always push one.
                if (caseVisible(after) && !caseVisible(before)) {
                    scope.launch {
                        delay(800)
                        readBattery()
                    }
                }
            }
            Protocol.EVENT_NOISE -> {
                val withStatus = byteArrayOf(0) + body
                if (body.size >= 3 && body.u(0) == Protocol.STATE_NOISE) {
                    Parse.noiseRaw(withStatus)?.let(::applyNoise)
                } else if (body.size >= 3 && body.u(0) == Protocol.STATE_HOLD_CYCLE) {
                    Parse.holdCycleMask(withStatus)?.let { mask ->
                        setState { it.copy(holdCycle = NoiseMode.fromCycleMask(mask)) }
                    }
                }
            }
            Protocol.EVENT_FIT -> {
                val result = Parse.fit(body)
                setState { it.copy(fit = result) }
                fitWaiter?.complete(result)
            }
            Protocol.EVENT_GAME_MODE -> if (body.size == 1) {
                setState { it.copy(features = it.features + (Feature.GAME_MODE.id to body.u(0))) }
            }
            Protocol.EVENT_DEVICES -> Parse.devices(byteArrayOf(0) + body)?.let { d ->
                setState { it.copy(devices = d) }
            }
            else -> addLog("Unhandled event type %02X: %s".format(type, body.toHex()))
        }
    }

    private fun caseVisible(w: Wearing?): Boolean {
        if (w == null) return false
        val left = w.left
        val right = w.right
        return w.case?.lidOpen == true ||
            (left != null && left.inCase && left.lidOpen) ||
            (right != null && right.inCase && right.lidOpen)
    }

    // endregion

    private fun setState(transform: (BudsState) -> BudsState) {
        _state.update(transform)
        // Lets the tile redraw even when Quick Settings is not open.
        TileService.requestListeningState(app, ComponentName(app, AncTileService::class.java))
    }
}
