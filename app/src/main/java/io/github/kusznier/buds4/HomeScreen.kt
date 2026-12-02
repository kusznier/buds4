package io.github.kusznier.buds4

import android.media.AudioManager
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

enum class Page { HOME, SOUND, CONTROLS, FEATURES, TOOLS, ABOUT }

@Composable
fun HomeScreen(
    state: BudsState,
    tileAdded: Boolean,
    versionName: String,
    onOpen: (Page) -> Unit,
    onAddTile: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Header(state) }
        item { BatteryPanel(state) }
        item { NoisePanel(state) }
        item { VolumePanel() }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CategoryTile(
                    icon = R.drawable.ic_sound,
                    color = Palette.sound,
                    title = stringResource(R.string.cat_sound),
                    subtitle = state.eq?.let { presetName(it, state) } ?: "–",
                    onClick = { onOpen(Page.SOUND) },
                    modifier = Modifier.weight(1f),
                )
                CategoryTile(
                    icon = R.drawable.ic_controls,
                    color = Palette.controls,
                    title = stringResource(R.string.cat_controls),
                    subtitle = stringResource(R.string.cat_controls_sub),
                    onClick = { onOpen(Page.CONTROLS) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item {
            val onCount = FEATURES_PAGE.count { state.isOn(it) == true }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CategoryTile(
                    icon = R.drawable.ic_features,
                    color = Palette.features,
                    title = stringResource(R.string.cat_features),
                    subtitle = stringResource(R.string.cat_features_sub, onCount),
                    onClick = { onOpen(Page.FEATURES) },
                    modifier = Modifier.weight(1f),
                )
                CategoryTile(
                    icon = R.drawable.ic_tools,
                    color = Palette.tools,
                    title = stringResource(R.string.cat_tools),
                    subtitle = stringResource(R.string.cat_tools_sub),
                    onClick = { onOpen(Page.TOOLS) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (!tileAdded) {
            item { AddTilePanel(onAddTile) }
        }
        item { AboutRow(versionName) { onOpen(Page.ABOUT) } }
    }
}

@Composable
private fun Header(state: BudsState) {
    val status = when (state.connection) {
        Connection.READY -> state.codec?.let { stringResource(R.string.status_connected_codec, it) }
            ?: stringResource(R.string.status_connected)
        Connection.CONNECTING -> stringResource(R.string.status_connecting)
        Connection.DISCONNECTED -> stringResource(R.string.status_disconnected)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                state.name ?: "OnePlus Buds 4",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val ready = state.connection == Connection.READY
        Surface(
            onClick = { if (ready) Buds.disconnect() else Buds.refresh() },
            enabled = state.connection != Connection.CONNECTING,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                if (state.connection == Connection.CONNECTING || state.busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        painterResource(R.drawable.ic_power),
                        contentDescription = stringResource(if (ready) R.string.disconnect else R.string.connect),
                        tint = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun BatteryPanel(state: BudsState) {
    val battery = state.battery
    val wearing = state.wearing
    Panel(contentPadding = 16.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            BudRing(
                part = BudPart.LEFT,
                level = battery?.left,
                caption = sideCaption(R.string.battery_left, wearing?.left),
                modifier = Modifier.weight(1f),
            )
            BudRing(
                part = BudPart.RIGHT,
                level = battery?.right,
                caption = sideCaption(R.string.battery_right, wearing?.right),
                modifier = Modifier.weight(1f),
            )
            BudRing(
                part = BudPart.CASE,
                level = battery?.case,
                caption = stringResource(if (battery?.case != null) R.string.battery_case else R.string.case_put_bud),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun sideCaption(side: Int, wear: Wear?): String {
    val name = stringResource(side)
    return when {
        wear == null -> name
        wear.inEar -> stringResource(R.string.side_with_state, name, stringResource(R.string.wear_in_ear))
        wear.inCase -> stringResource(R.string.side_with_state, name, stringResource(R.string.wear_in_case))
        else -> name
    }
}

@Composable
private fun NoisePanel(state: BudsState) {
    val connected = state.connection == Connection.READY
    Panel(title = stringResource(R.string.noise_control)) {
        Row(Modifier.fillMaxWidth()) {
            NoiseMode.entries.forEach { mode ->
                NoiseButton(
                    mode = mode,
                    selected = state.noise == mode,
                    pending = state.pendingNoise == mode,
                    enabled = state.pendingNoise == null,
                    modifier = Modifier.weight(1f),
                    onClick = { act { Buds.setNoise(mode) } },
                )
            }
        }
        if (state.noise == NoiseMode.ANC && connected) {
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.anc_strength),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AncLevel.entries.forEach { level ->
                    FilterChip(
                        selected = state.ancLevel == level,
                        onClick = { act { Buds.setAncLevel(level) } },
                        enabled = !state.busy,
                        label = {
                            Text(
                                stringResource(level.titleRes),
                                maxLines = 1,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun NoiseButton(
    mode: NoiseMode,
    selected: Boolean,
    pending: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = if (selected) colors.primary else colors.surfaceContainerHigh,
            modifier = Modifier.size(60.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (pending) {
                    CircularProgressIndicator(
                        Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = if (selected) colors.onPrimary else colors.primary,
                    )
                } else {
                    Icon(
                        painterResource(mode.iconRes),
                        contentDescription = null,
                        tint = if (selected) colors.onPrimary else colors.onSurface,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(mode.shortRes),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Phone media volume, like the Mac output volume in OpenBuds. */
@Composable
private fun VolumePanel() {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    val max = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var volume by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_volume_down),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Slider(
                value = volume,
                onValueChange = {
                    volume = it
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, it.roundToInt(), 0)
                },
                valueRange = 0f..max.toFloat(),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            Icon(
                painterResource(R.drawable.ic_volume_up),
                contentDescription = stringResource(R.string.volume),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun AddTilePanel(onAdd: () -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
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

@Composable
private fun AboutRow(versionName: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            CircleIcon(
                R.drawable.ic_info,
                MaterialTheme.colorScheme.surfaceContainerHigh,
                MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.about), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    stringResource(R.string.about_sub, versionName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
fun Onboarding(onChoose: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BudRing(BudPart.LEFT, null, "", ringSize = 68.dp, showText = false)
            BudRing(BudPart.RIGHT, null, "", ringSize = 68.dp, showText = false)
            BudRing(BudPart.CASE, null, "", ringSize = 68.dp, showText = false)
        }
        Spacer(Modifier.height(32.dp))
        Text(
            stringResource(R.string.onboarding_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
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

/** Switches listed on the Features page; the home tile counts how many are on. */
val FEATURES_PAGE = listOf(Feature.WEAR_DETECTION, Feature.SMART_VOLUME, Feature.GAME_MODE, Feature.DUAL_CONNECTION)

@Composable
fun presetName(id: Int, state: BudsState): String {
    val builtIn = Presets.builtIn.firstOrNull { it.first == id }
    if (builtIn != null) return stringResource(builtIn.second)
    val custom = state.customPresets.firstOrNull { it.id == id }?.name
    return if (custom.isNullOrBlank()) stringResource(R.string.eq_custom, id) else custom
}
