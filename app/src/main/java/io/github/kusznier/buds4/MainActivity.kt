package io.github.kusznier.buds4

import android.Manifest
import android.annotation.SuppressLint
import android.app.StatusBarManager
import android.bluetooth.BluetoothDevice
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Buds.state.collectAsStateWithLifecycle()
    val debug by Buds.debugEnabled.collectAsStateWithLifecycle()
    val tileAdded by Buds.tileAdded.collectAsStateWithLifecycle()

    var hasPermission by remember { mutableStateOf(Buds.hasPermission()) }
    var showPicker by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        if (granted) showPicker = true
    }
    val chooseBuds: () -> Unit = {
        if (hasPermission) {
            showPicker = true
        } else {
            permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.name ?: stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_more_vert),
                            contentDescription = stringResource(R.string.more_options),
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.change_buds)) },
                            onClick = {
                                menuOpen = false
                                chooseBuds()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.debug_tools)) },
                            onClick = { Buds.setDebugEnabled(!debug) },
                            trailingIcon = { Checkbox(checked = debug, onCheckedChange = null) },
                        )
                    }
                },
            )
        },
    ) { padding ->
        if (state.address == null) {
            Onboarding(onChoose = chooseBuds, modifier = Modifier.padding(padding))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    BatteryCard(
                        state = state,
                        onConnect = { Buds.warmUp() },
                        onRefresh = { scope.launch { Buds.refreshBattery() } },
                    )
                }
                item {
                    NoiseControlCard(state = state, onSelect = { mode -> scope.launch { Buds.setMode(mode) } })
                }
                if (!tileAdded) {
                    item { AddTileCard(onAdd = { requestAddTile(context) }) }
                }
                if (debug) {
                    debugSection(context = context, onSendValue = { value ->
                        scope.launch { Buds.sendAncValue(value) }
                    }, onSendRaw = { bytes ->
                        scope.launch { Buds.sendRaw(bytes) }
                    })
                }
            }
        }
    }
}

@Composable
private fun Onboarding(onChoose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BatteryGauge(BudPart.LEFT, null, "", gaugeSize = 72.dp, showText = false)
            BatteryGauge(BudPart.CASE, null, "", gaugeSize = 72.dp, showText = false)
            BatteryGauge(BudPart.RIGHT, null, "", gaugeSize = 72.dp, showText = false)
        }
        Spacer(Modifier.height(32.dp))
        Text(
            stringResource(R.string.onboarding_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.onboarding_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(32.dp))
        Button(onClick = onChoose) { Text(stringResource(R.string.choose_buds)) }
    }
}

@Composable
private fun BatteryCard(state: BudsState, onConnect: () -> Unit, onRefresh: () -> Unit) {
    val battery = state.battery
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(state.connection)
                Spacer(Modifier.weight(1f))
                when (state.connection) {
                    Connection.READY -> TextButton(onClick = onRefresh) { Text(stringResource(R.string.refresh)) }
                    Connection.DISCONNECTED -> TextButton(onClick = onConnect) { Text(stringResource(R.string.connect)) }
                    Connection.CONNECTING -> Unit
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                BatteryGauge(BudPart.LEFT, battery?.left, stringResource(R.string.battery_left))
                BatteryGauge(BudPart.CASE, battery?.case, stringResource(R.string.battery_case))
                BatteryGauge(BudPart.RIGHT, battery?.right, stringResource(R.string.battery_right))
            }
            if (battery != null && battery.case == null) {
                Text(
                    stringResource(R.string.case_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun StatusPill(connection: Connection) {
    val colors = MaterialTheme.colorScheme
    val (dot, text) = when (connection) {
        Connection.READY -> colors.primary to R.string.status_connected
        Connection.CONNECTING -> colors.tertiary to R.string.status_connecting
        Connection.DISCONNECTED -> colors.outline to R.string.status_disconnected
    }
    Surface(shape = RoundedCornerShape(50), color = colors.secondaryContainer) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(text),
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun NoiseControlCard(state: BudsState, onSelect: (AncMode) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp)) {
            Text(
                stringResource(R.string.noise_control),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
            )
            AncMode.entries.forEach { mode ->
                ModeRow(
                    mode = mode,
                    selected = state.mode == mode,
                    pending = state.pendingMode == mode,
                    enabled = state.pendingMode == null,
                    onClick = { onSelect(mode) },
                )
            }
        }
    }
}

@Composable
private fun ModeRow(mode: AncMode, selected: Boolean, pending: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.secondaryContainer else Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(mode.iconRes),
                contentDescription = null,
                tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(mode.titleRes), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(mode.descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (pending) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    RadioButton(selected = selected, onClick = null)
                }
            }
        }
    }
}

@Composable
private fun AddTileCard(onAdd: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.add_tile_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.add_tile_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            FilledTonalButton(onClick = onAdd) { Text(stringResource(R.string.add_tile)) }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.debugSection(
    context: Context,
    onSendValue: (Int) -> Unit,
    onSendRaw: (ByteArray) -> Unit,
) {
    item { DebugTools(onSendValue = onSendValue, onSendRaw = onSendRaw) }
    item { DebugLogHeader(context) }
    item { DebugLog() }
}

@Composable
private fun DebugTools(onSendValue: (Int) -> Unit, onSendRaw: (ByteArray) -> Unit) {
    var modeHex by remember { mutableStateOf("08") }
    var rawHex by remember { mutableStateOf("") }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.debug_tools), style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = modeHex,
                    onValueChange = { modeHex = it.take(2) },
                    label = { Text(stringResource(R.string.debug_mode_byte)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    val value = modeHex.toIntOrNull(16)
                    if (value == null) Buds.addLog("Invalid byte: $modeHex") else onSendValue(value)
                }) { Text(stringResource(R.string.debug_send)) }
            }
            Text(
                stringResource(R.string.debug_mode_byte_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            OutlinedTextField(
                value = rawHex,
                onValueChange = { rawHex = it },
                label = { Text(stringResource(R.string.debug_raw_frame)) },
                placeholder = { Text("AA 0A 00 00 04 04 42 03 00 01 01 08") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = {
                val bytes = runCatching { Protocol.hex(rawHex) }.getOrNull()
                if (bytes == null || bytes.isEmpty()) Buds.addLog("Invalid hex frame") else onSendRaw(bytes)
            }) { Text(stringResource(R.string.debug_send_frame)) }
        }
    }
}

@Composable
private fun DebugLogHeader(context: Context) {
    val log by Buds.log.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.debug_log),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { copyLog(context, log) }) { Text(stringResource(R.string.debug_copy)) }
        TextButton(onClick = { Buds.clearLog() }) { Text(stringResource(R.string.debug_clear)) }
    }
}

@Composable
private fun DebugLog() {
    val log by Buds.log.collectAsStateWithLifecycle()
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            log.asReversed().take(150).forEach { line ->
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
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
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.paired_devices)) },
        text = {
            if (devices.isEmpty()) {
                Text(stringResource(R.string.no_paired_devices))
            } else {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(devices) { device ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(device) }
                                .padding(vertical = 12.dp),
                        ) {
                            Text(
                                device.name ?: stringResource(R.string.unnamed_device),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                device.address,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
    )
}

private fun requestAddTile(context: Context) {
    val statusBar = context.getSystemService(StatusBarManager::class.java) ?: return
    statusBar.requestAddTileService(
        ComponentName(context, AncTileService::class.java),
        context.getString(R.string.tile_label),
        Icon.createWithResource(context, R.drawable.ic_buds),
        context.mainExecutor,
    ) { result ->
        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
            result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
        ) {
            Buds.setTileAdded(true)
        }
    }
}

private fun copyLog(context: Context, log: List<String>) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("buds4 log", log.joinToString("\n")))
}
