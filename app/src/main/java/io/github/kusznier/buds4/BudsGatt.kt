package io.github.kusznier.buds4

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One LE GATT link to the buds. Android allows a single outstanding GATT operation,
 * so every write goes through [op], which waits for its callback before the next one starts.
 */
@SuppressLint("MissingPermission")
class BudsGatt(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onDisconnected: () -> Unit,
) {
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null

    @Volatile var isConnected = false
        private set

    @Volatile private var connectSignal: CompletableDeferred<Boolean>? = null
    @Volatile private var servicesSignal: CompletableDeferred<Int>? = null
    @Volatile private var pendingOp: CompletableDeferred<Int>? = null
    private val opMutex = Mutex()
    private val assembler = FrameAssembler(log)

    /** Every AA-frame received on the 079A notify characteristic. */
    val frames = MutableSharedFlow<Frame>(extraBufferCapacity = 64)

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                isConnected = true
                connectSignal?.complete(true)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val wasConnected = isConnected
                isConnected = false
                log("GATT rozłączony (status $status)")
                connectSignal?.complete(false)
                servicesSignal?.complete(-1)
                pendingOp?.complete(OP_DISCONNECTED)
                g.close()
                if (gatt === g) gatt = null
                if (wasConnected) onDisconnected()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            servicesSignal?.complete(status)
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            pendingOp?.complete(status)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            pendingOp?.complete(status)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            log("MTU $mtu (status $status)")
            pendingOp?.complete(status)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            val shortId = characteristic.uuid.toString().substring(0, 8).uppercase()
            log("RX $shortId: ${value.toHex()}")
            if (characteristic.uuid == Protocol.NOTIFY_CHAR) {
                assembler.feed(value).forEach { frame ->
                    if (frame.raw.size != value.size) log("Złożona ramka: ${frame.raw.toHex()}")
                    frames.tryEmit(frame)
                }
            }
        }
    }

    /** Connects over [transport], discovers services and subscribes to the 079A notify characteristic. */
    suspend fun connect(device: BluetoothDevice, transport: Int, timeoutMs: Long): Boolean {
        close()
        assembler.reset()
        val connected = CompletableDeferred<Boolean>()
        connectSignal = connected
        val transportName = if (transport == BluetoothDevice.TRANSPORT_LE) "LE" else "BR/EDR"
        log("Łączenie GATT ($transportName) z ${device.address}…")
        val g = device.connectGatt(context, false, callback, transport)
        if (g == null) {
            log("connectGatt zwrócił null")
            return false
        }
        gatt = g

        if (withTimeoutOrNull(timeoutMs) { connected.await() } != true) {
            log("Nie udało się połączyć ($transportName)")
            close()
            return false
        }

        // Default ATT MTU (23) cuts notifications to 20 bytes; the buds send frames up to ~60.
        if (transport == BluetoothDevice.TRANSPORT_LE) {
            val mtuResult = op(MTU_TIMEOUT_MS) { g.requestMtu(REQUESTED_MTU) }
            if (mtuResult != BluetoothGatt.GATT_SUCCESS) log("Negocjacja MTU nieudana ($mtuResult)")
        }

        val services = CompletableDeferred<Int>()
        servicesSignal = services
        if (!g.discoverServices()) {
            log("discoverServices nie wystartował")
            close()
            return false
        }
        val status = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { services.await() }
        if (status != BluetoothGatt.GATT_SUCCESS) {
            log("Odkrywanie usług nieudane: $status")
            close()
            return false
        }

        val service = g.getService(Protocol.SERVICE)
        if (service == null) {
            log("Brak usługi 079A na urządzeniu")
            close()
            return false
        }
        writeChar = service.getCharacteristic(Protocol.WRITE_CHAR)
            ?: service.characteristics.firstOrNull {
                it.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
            }
        val notifyChar = service.getCharacteristic(Protocol.NOTIFY_CHAR)
            ?: service.characteristics.firstOrNull {
                it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
            }
        if (writeChar == null || notifyChar == null) {
            log("Brak charakterystyk zapisu/notyfikacji w 079A")
            close()
            return false
        }
        if (!enableNotifications(notifyChar)) {
            log("Nie udało się włączyć notyfikacji")
            close()
            return false
        }
        log("GATT gotowy ($transportName)")
        return true
    }

    private suspend fun enableNotifications(characteristic: BluetoothGattCharacteristic): Boolean {
        val g = gatt ?: return false
        if (!g.setCharacteristicNotification(characteristic, true)) return false
        val cccd = characteristic.getDescriptor(Protocol.CCCD) ?: return false
        val result = op(DESCRIPTOR_TIMEOUT_MS) {
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                BluetoothStatusCodes.SUCCESS
        }
        return result == BluetoothGatt.GATT_SUCCESS
    }

    /** Write-without-response; a missing write callback is not treated as a failure. */
    suspend fun write(bytes: ByteArray): Boolean {
        val g = gatt ?: return false
        val c = writeChar ?: return false
        log("TX: ${bytes.toHex()}")
        val result = op(WRITE_TIMEOUT_MS) {
            g.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) ==
                BluetoothStatusCodes.SUCCESS
        }
        return when (result) {
            BluetoothGatt.GATT_SUCCESS, OP_TIMEOUT -> true
            else -> {
                log("Zapis nieudany ($result)")
                false
            }
        }
    }

    /** Writes [bytes] and waits for the first frame matching [match]; null on timeout. */
    suspend fun request(bytes: ByteArray, timeoutMs: Long, match: (Frame) -> Boolean): Frame? =
        coroutineScope {
            // Subscribe before writing so a fast response cannot be missed.
            val waiter = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(timeoutMs) { frames.first(match) }
            }
            if (!write(bytes)) {
                waiter.cancel()
                null
            } else {
                waiter.await()
            }
        }

    private suspend fun op(timeoutMs: Long, start: () -> Boolean): Int = opMutex.withLock {
        val done = CompletableDeferred<Int>()
        pendingOp = done
        val started = try {
            start()
        } catch (e: SecurityException) {
            log("Brak uprawnień: ${e.message}")
            false
        }
        if (!started) {
            pendingOp = null
            return@withLock OP_NOT_STARTED
        }
        val result = withTimeoutOrNull(timeoutMs) { done.await() } ?: OP_TIMEOUT
        pendingOp = null
        result
    }

    fun close() {
        val g = gatt ?: return
        gatt = null
        writeChar = null
        isConnected = false
        try {
            g.disconnect()
            g.close()
        } catch (_: SecurityException) {
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val DESCRIPTOR_TIMEOUT_MS = 3_000L
        const val WRITE_TIMEOUT_MS = 1_000L
        const val MTU_TIMEOUT_MS = 3_000L
        const val REQUESTED_MTU = 247
        const val OP_NOT_STARTED = -1
        const val OP_TIMEOUT = -2
        const val OP_DISCONNECTED = -3
    }
}
