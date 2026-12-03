package io.github.kusznier.buds4

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private const val REPO_URL = "https://github.com/kusznier/buds4"
private const val OPENBUDS_URL = "https://github.com/Yashasewi/openbuds"
private const val QUICKBUDS_URL = "https://github.com/spizganed/QuickBuds"
private const val CRACKED_URL = "https://github.com/AasheeshLikePanner/cracked-oneplus-buds"

private val BudsState.ready get() = connection == Connection.READY && !busy

// region Sound

@Composable
fun SoundPage(state: BudsState, onBack: () -> Unit) {
    SubPage(stringResource(R.string.cat_sound), onBack) {
        item {
            Panel(title = stringResource(R.string.eq_title), contentPadding = 12.dp) {
                val ids = Presets.builtIn.map { it.first } + state.customPresets.map { it.id }
                ids.distinct().forEach { id ->
                    RadioRow(presetName(id, state), selected = state.eq == id, enabled = state.ready) {
                        act { Buds.setEq(id) }
                    }
                }
            }
        }
        item {
            Panel(title = stringResource(R.string.enhancements)) {
                FeatureToggle(state, Feature.BASS_WAVE)
                if (state.isOn(Feature.BASS_WAVE) == true) {
                    StepSliderRow(
                        title = stringResource(R.string.bass_strength),
                        value = state.bass,
                        range = -5..5,
                        format = { if (it > 0) "+$it" else "$it" },
                        enabled = state.ready,
                        onCommit = { level -> act { Buds.setBass(level) } },
                    )
                }
                FeatureToggle(state, Feature.SPATIAL)
            }
        }
    }
}

@Composable
private fun FeatureToggle(state: BudsState, feature: Feature) {
    ToggleRow(
        title = stringResource(feature.titleRes),
        description = stringResource(feature.descriptionRes),
        checked = state.isOn(feature),
        enabled = state.ready,
        onChange = { on -> act { Buds.setFeature(feature, on) } },
    )
}

// endregion

// region Controls

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlsPage(state: BudsState, onBack: () -> Unit) {
    var side by remember { mutableIntStateOf(Gestures.LEFT) }
    val sides = listOf(Gestures.LEFT to R.string.battery_left, Gestures.RIGHT to R.string.battery_right)

    SubPage(stringResource(R.string.cat_controls), onBack) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                sides.forEachIndexed { index, (id, label) ->
                    SegmentedButton(
                        selected = side == id,
                        onClick = { side = id },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = sides.size),
                    ) { Text(stringResource(label)) }
                }
            }
        }
        item {
            Panel(contentPadding = 12.dp) {
                val slots = Gestures.actionOrder.mapNotNull { action ->
                    state.gestures.firstOrNull {
                        it.device == side && it.action == action && it.button != Gestures.CALL_BUTTON
                    }
                }
                if (slots.isEmpty()) {
                    Text(
                        stringResource(R.string.no_controls),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(4.dp),
                    )
                }
                slots.forEach { slot ->
                    val menu = Gestures.menus[slot.action].orEmpty()
                    val options = (if (slot.function in menu) menu else listOf(slot.function) + menu)
                        .map { it to functionName(it) }
                    MenuRow(
                        label = actionName(slot.action),
                        current = functionName(slot.function),
                        options = options,
                        selected = slot.function,
                        enabled = state.ready,
                        onPick = { fn -> act { Buds.setGesture(side, slot.action, fn) } },
                    )
                }
            }
        }
        state.holdCycle?.let { cycle ->
            item { HoldCyclePanel(state, cycle) }
        }
        val calls = Gestures.callMenus.keys.sorted().mapNotNull { action ->
            state.gestures.firstOrNull { it.button == Gestures.CALL_BUTTON && it.action == action }
        }
        if (calls.isNotEmpty()) {
            item {
                Panel(title = stringResource(R.string.during_calls), contentPadding = 12.dp) {
                    calls.forEach { slot ->
                        val menu = Gestures.callMenus[slot.action].orEmpty()
                        val options = (if (slot.function in menu) menu else listOf(slot.function) + menu)
                            .map { it to functionName(it) }
                        MenuRow(
                            label = actionName(slot.action),
                            current = functionName(slot.function),
                            options = options,
                            selected = slot.function,
                            enabled = state.ready,
                            onPick = { fn -> act { Buds.setCallGesture(slot.action, fn) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HoldCyclePanel(state: BudsState, cycle: List<NoiseMode>) {
    Panel(title = stringResource(R.string.hold_cycle_title)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NoiseMode.entries.forEach { mode ->
                val selected = mode in cycle
                FilterChip(
                    selected = selected,
                    // At least one mode must stay in the cycle.
                    enabled = state.ready && !(selected && cycle.size == 1),
                    onClick = {
                        val next = if (selected) cycle - mode else cycle + mode
                        act { Buds.setHoldCycle(next) }
                    },
                    label = { Text(stringResource(mode.shortRes), maxLines = 1) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun actionName(action: Int): String =
    Gestures.actions[action]?.let { stringResource(it) } ?: "#$action"

@Composable
private fun functionName(function: Int): String =
    Gestures.functions[function]?.let { stringResource(it) } ?: stringResource(R.string.fn_unknown, function)

// endregion

// region Features

@Composable
fun FeaturesPage(state: BudsState, onBack: () -> Unit) {
    SubPage(stringResource(R.string.cat_features), onBack) {
        item {
            Panel(title = stringResource(R.string.listening)) {
                FeatureToggle(state, Feature.WEAR_DETECTION)
                FeatureToggle(state, Feature.SMART_VOLUME)
                FeatureToggle(state, Feature.GAME_MODE)
                StepSliderRow(
                    title = stringResource(R.string.prompt_volume),
                    value = state.promptVolume,
                    range = 1..10,
                    format = { "$it" },
                    enabled = state.ready,
                    onCommit = { volume -> act { Buds.setPromptVolume(volume) } },
                )
            }
        }
        item {
            Panel(title = stringResource(R.string.connections)) {
                FeatureToggle(state, Feature.DUAL_CONNECTION)
                state.devices.forEach { device -> DeviceRow(device) }
            }
        }
    }
}

@Composable
private fun DeviceRow(device: HostDevice) {
    val parts = buildList {
        add(stringResource(if (device.connected) R.string.device_connected else R.string.device_not_connected))
        if (device.thisDevice) add(stringResource(R.string.device_this))
        if (device.playing) add(stringResource(R.string.device_playing))
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            device.name.ifBlank { stringResource(R.string.unnamed_device) },
            style = MaterialTheme.typography.bodyLarge,
            color = if (device.connected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            parts.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// endregion

// region Tools

private enum class ToolConfirm { FIND, FIT }

@Composable
fun ToolsPage(state: BudsState, onBack: () -> Unit) {
    var confirm by remember { mutableStateOf<ToolConfirm?>(null) }
    val fitText = state.fit?.let { fit ->
        stringResource(R.string.fit_result, fitName(fit[Gestures.LEFT]), fitName(fit[Gestures.RIGHT]))
    } ?: stringResource(R.string.fit_desc)

    SubPage(stringResource(R.string.cat_tools), onBack) {
        item {
            Panel {
                ToolRow(R.drawable.ic_tools, Palette.find, stringResource(R.string.find_title), stringResource(R.string.find_desc)) {
                    Button(
                        enabled = state.connection == Connection.READY,
                        onClick = {
                            if (state.ringing) {
                                act { Buds.ring(false) }
                            } else {
                                confirm = ToolConfirm.FIND
                            }
                        },
                    ) { Text(stringResource(if (state.ringing) R.string.stop else R.string.ring)) }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                ToolRow(R.drawable.ic_controls, Palette.fit, stringResource(R.string.fit_title), fitText) {
                    FilledTonalButton(
                        enabled = state.ready && !state.fitRunning,
                        onClick = { confirm = ToolConfirm.FIT },
                    ) { Text(stringResource(if (state.fitRunning) R.string.fit_running else R.string.fit_check)) }
                }
            }
        }
    }

    val pending = confirm
    if (pending != null) {
        val find = pending == ToolConfirm.FIND
        AlertDialog(
            onDismissRequest = { confirm = null },
            text = { Text(stringResource(if (find) R.string.find_confirm else R.string.fit_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    act { if (find) Buds.ring(true) else Buds.fitTest() }
                }) { Text(stringResource(if (find) R.string.ring else R.string.start)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun fitName(result: FitResult?): String = stringResource(
    when (result) {
        FitResult.GOOD -> R.string.fit_good
        FitResult.AVERAGE -> R.string.fit_average
        FitResult.POOR -> R.string.fit_poor
        FitResult.NOT_MEASURED, null -> R.string.fit_not_measured
    },
)

@Composable
private fun ToolRow(
    @DrawableRes icon: Int,
    color: Color,
    title: String,
    description: String,
    control: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        CircleIcon(icon, color, Color.White, size = 36.dp, iconSize = 20.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        control()
    }
}

// endregion

// region About and debug

@Composable
fun AboutPage(state: BudsState, versionName: String, onChooseBuds: () -> Unit, onBack: () -> Unit) {
    val debug by Buds.debugEnabled.collectAsStateWithLifecycle()
    val notification by Buds.notificationEnabled.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current

    SubPage(stringResource(R.string.about), onBack) {
        item {
            Panel {
                InfoRow(stringResource(R.string.about_version), versionName)
                InfoRow(stringResource(R.string.about_firmware), state.firmware ?: "–")
                InfoRow(stringResource(R.string.about_codec), state.codec ?: "–")
            }
        }
        item {
            Panel(title = stringResource(R.string.credits), contentPadding = 12.dp) {
                LinkRow(stringResource(R.string.source_code)) { uri.openUri(REPO_URL) }
                LinkRow(stringResource(R.string.credit_openbuds)) { uri.openUri(OPENBUDS_URL) }
                LinkRow(stringResource(R.string.credit_quickbuds)) { uri.openUri(QUICKBUDS_URL) }
                LinkRow(stringResource(R.string.credit_cracked)) { uri.openUri(CRACKED_URL) }
            }
        }
        item {
            Panel(contentPadding = 12.dp) {
                LinkRow(stringResource(R.string.change_buds), onChooseBuds)
                Column(Modifier.padding(horizontal = 4.dp)) {
                    ToggleRow(
                        title = stringResource(R.string.notif_toggle),
                        description = stringResource(R.string.notif_toggle_desc),
                        checked = notification,
                        enabled = true,
                        onChange = { Buds.setNotificationEnabled(it) },
                    )
                    ToggleRow(
                        title = stringResource(R.string.debug_tools),
                        description = null,
                        checked = debug,
                        enabled = true,
                        onChange = { Buds.setDebugEnabled(it) },
                    )
                }
            }
        }
        if (debug) {
            item { DebugTools() }
            item { DebugLog() }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LinkRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun DebugTools() {
    var command by remember { mutableStateOf("010C") }
    var payload by remember { mutableStateOf("01 01") }
    var raw by remember { mutableStateOf("") }
    Panel(title = stringResource(R.string.debug_tools)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it.take(4) },
                label = { Text(stringResource(R.string.debug_command)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = payload,
                onValueChange = { payload = it },
                label = { Text(stringResource(R.string.debug_payload)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.weight(1.4f),
            )
        }
        Button(
            onClick = {
                val cmd = command.toIntOrNull(16)
                val bytes = runCatching { Protocol.hex(payload) }.getOrNull()
                if (cmd == null || bytes == null) Buds.addLog("Invalid command or payload") else act { Buds.debugQuery(cmd, bytes) }
            },
            modifier = Modifier.padding(top = 8.dp),
        ) { Text(stringResource(R.string.debug_send)) }
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        OutlinedTextField(
            value = raw,
            onValueChange = { raw = it },
            label = { Text(stringResource(R.string.debug_raw_frame)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                val bytes = runCatching { Protocol.hex(raw) }.getOrNull()
                if (bytes == null || bytes.isEmpty()) Buds.addLog("Invalid hex frame") else act { Buds.sendRaw(bytes) }
            },
            modifier = Modifier.padding(top = 8.dp),
        ) { Text(stringResource(R.string.debug_send_frame)) }
    }
}

@Composable
private fun DebugLog() {
    val context = LocalContext.current
    val log by Buds.log.collectAsStateWithLifecycle()
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.debug_log), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { copyLog(context, log) }) { Text(stringResource(R.string.debug_copy)) }
            TextButton(onClick = { Buds.clearLog() }) { Text(stringResource(R.string.debug_clear)) }
        }
        log.asReversed().take(200).forEach { line ->
            Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
        }
    }
}

private fun copyLog(context: Context, log: List<String>) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("buds4 log", log.joinToString("\n")))
}

// endregion
