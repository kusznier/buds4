package io.github.kusznier.buds4

import android.Manifest
import android.annotation.SuppressLint
import android.app.StatusBarManager
import android.bluetooth.BluetoothDevice
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BudsTheme { AppRoot() }
        }
    }
}

@Composable
private fun AppRoot() {
    val context = LocalContext.current
    val state by Buds.state.collectAsStateWithLifecycle()
    val tileAdded by Buds.tileAdded.collectAsStateWithLifecycle()
    val versionName = remember { appVersion(context) }

    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var hasPermission by remember { mutableStateOf(Buds.hasPermission()) }
    var showPicker by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val notificationsEnabled by Buds.notificationEnabled.collectAsStateWithLifecycle()
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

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

    LaunchedEffect(Unit) {
        if (Buds.isConfigured) Buds.refresh()
    }
    LaunchedEffect(Unit) {
        Buds.messages.collect { snackbar.showSnackbar(it) }
    }
    // Without this permission the controls notification stays hidden; ask once the buds are set up.
    LaunchedEffect(state.address, notificationsEnabled) {
        if (state.address != null && notificationsEnabled &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // Starting from the visible app is always allowed, which covers buds connected before install.
    LaunchedEffect(state.connection) {
        if (state.connection == Connection.READY) BudsService.start(context)
    }
    BackHandler(enabled = page != Page.HOME) { page = Page.HOME }

    if (showPicker) {
        DevicePicker(
            devices = Buds.bondedDevices(),
            onPick = {
                Buds.selectDevice(it)
                showPicker = false
                page = Page.HOME
                Buds.refresh()
            },
            onDismiss = { showPicker = false },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val back = { page = Page.HOME }
            when {
                state.address == null -> Onboarding(onChoose = chooseBuds)
                page == Page.SOUND -> SoundPage(state, back)
                page == Page.CONTROLS -> ControlsPage(state, back)
                page == Page.FEATURES -> FeaturesPage(state, back)
                page == Page.TOOLS -> ToolsPage(state, back)
                page == Page.ABOUT -> AboutPage(state, versionName, chooseBuds, back)
                else -> HomeScreen(
                    state = state,
                    tileAdded = tileAdded,
                    versionName = versionName,
                    onOpen = { page = it },
                    onAddTile = { requestAddTile(context) },
                )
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
                LazyColumn {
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

private fun appVersion(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        .getOrNull() ?: "?"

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
