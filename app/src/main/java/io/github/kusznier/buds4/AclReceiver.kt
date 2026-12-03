package io.github.kusznier.buds4

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Opens the GATT session and shows the controls notification when the selected buds connect;
 * removes the notification when they disconnect.
 */
class AclReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            ?: return
        val selected = Buds.state.value.address ?: return
        if (!device.address.equals(selected, ignoreCase = true)) return

        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                Buds.addLog("Buds connected (ACL)")
                Buds.warmUp()
                BudsService.start(context)
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                Buds.addLog("Buds disconnected (ACL)")
                BudsService.stop(context)
                Buds.disconnect()
            }
        }
    }
}
