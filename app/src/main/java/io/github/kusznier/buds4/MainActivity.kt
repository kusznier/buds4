package io.github.kusznier.buds4

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val colors = if (isSystemInDarkTheme()) {
                dynamicDarkColorScheme(context)
            } else {
                dynamicLightColorScheme(context)
            }
            MaterialTheme(colorScheme = colors) {
                MainScreen()
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Buds.state.collectAsStateWithLifecycle()
    val log by Buds.log.collectAsStateWithLifecycle()

    var hasPermission by remember { mutableStateOf(Buds.hasPermission()) }
    var showPicker by remember { mutableStateOf(false) }
    var modeHex by remember { mutableStateOf("08") }
    var rawHex by remember { mutableStateOf("") }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        if (granted) showPicker = true
    }

    if (showPicker) {
        DevicePicker(
            devices = Buds.bondedDevices(),
            onPick = {
                Buds.selectDevice(it)
                showPicker = false
                Buds.warmUp()
            },
            onDismiss = { showPicker = false },
        )
    }

    Scaffold { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text("Buds 4", style = MaterialTheme.typography.headlineMedium)
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            state.name ?: state.address ?: "Nie wybrano słuchawek",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            when (state.connection) {
                                Connection.DISCONNECTED -> "Rozłączono"
                                Connection.CONNECTING -> "Łączenie…"
                                Connection.READY -> "Sesja gotowa"
                            } + (state.mode?.let { " · ${it.label}" } ?: ""),
                        )
                        state.battery?.let { b ->
                            Text(
                                "Bateria: L ${b.left?.let { "$it%" } ?: "?"} · " +
                                    "P ${b.right?.let { "$it%" } ?: "?"}" +
                                    (b.case?.let { " · etui $it%" } ?: ""),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                if (hasPermission) {
                                    showPicker = true
                                } else {
                                    permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                }
                            }) { Text(if (state.address == null) "Wybierz słuchawki" else "Zmień") }
                            if (state.address != null) {
                                OutlinedButton(onClick = { Buds.warmUp() }) { Text("Połącz") }
                                OutlinedButton(onClick = { scope.launch { Buds.refreshBattery() } }) {
                                    Text("Bateria")
                                }
                            }
                        }
                    }
                }
            }

            if (state.address != null) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Tryb", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AncMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = state.mode == mode,
                                    enabled = state.pendingMode == null,
                                    onClick = { scope.launch { Buds.setMode(mode) } },
                                    label = { Text(mode.label) },
                                )
                            }
                        }
                    }
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Test wartości trybu (ANC SET)", style = MaterialTheme.typography.titleMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = modeHex,
                                onValueChange = { modeHex = it.take(2) },
                                label = { Text("Bajt hex") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                                modifier = Modifier.width(120.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = {
                                val value = modeHex.toIntOrNull(16)
                                if (value == null) {
                                    Buds.addLog("Niepoprawny bajt: $modeHex")
                                } else {
                                    scope.launch { Buds.sendAncValue(value) }
                                }
                            }) { Text("Wyślij") }
                        }
                    }
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Surowa ramka", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = rawHex,
                            onValueChange = { rawHex = it },
                            label = { Text("np. AA 0A 00 00 04 04 42 03 00 01 01 08") },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                val bytes = runCatching { Protocol.hex(rawHex) }.getOrNull()
                                if (bytes == null || bytes.isEmpty()) {
                                    Buds.addLog("Niepoprawna ramka hex")
                                } else {
                                    scope.launch { Buds.sendRaw(bytes) }
                                }
                            },
                            modifier = Modifier.padding(top = 8.dp),
                        ) { Text("Wyślij ramkę") }
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Log", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { copyLog(context, log) }) { Text("Kopiuj") }
                    TextButton(onClick = { Buds.clearLog() }) { Text("Wyczyść") }
                }
            }

            items(log.asReversed()) { line ->
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun DevicePicker(
    devices: List<BluetoothDevice>,
    onPick: (BluetoothDevice) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } },
        title = { Text("Sparowane urządzenia") },
        text = {
            if (devices.isEmpty()) {
                Text("Brak sparowanych urządzeń. Sparuj słuchawki w ustawieniach Bluetooth.")
            } else {
                LazyColumn {
                    items(devices) { device ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(device) }
                                .padding(vertical = 10.dp),
                        ) {
                            Text(device.name ?: "Bez nazwy", style = MaterialTheme.typography.bodyLarge)
                            Text(device.address, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
    )
}

private fun copyLog(context: Context, log: List<String>) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("buds4 log", log.joinToString("\n")))
}
