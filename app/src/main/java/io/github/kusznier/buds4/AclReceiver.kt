package io.github.kusznier.buds4

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Opens the GATT session when the selected buds connect, so the first tile tap is fast. */
class AclReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            ?: return
        val selected = Buds.state.value.address ?: return
        if (!device.address.equals(selected, ignoreCase = true)) return

        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                Buds.addLog("Słuchawki połączone (ACL)")
                Buds.warmUp()
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                Buds.addLog("Słuchawki rozłączone (ACL)")
                Buds.disconnect()
            }
        }
    }
}
