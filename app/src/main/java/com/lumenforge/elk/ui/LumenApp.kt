package com.lumenforge.elk.ui

import android.graphics.Color as AndroidColor
import androidx.camera.view.PreviewView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lumenforge.elk.audio.MusicReactMode
import com.lumenforge.elk.ble.ConnectionState
import com.lumenforge.elk.camera.CameraColorPicker
import com.lumenforge.elk.effects.KeyframeStep
import com.lumenforge.elk.effects.SoftwareScene
import com.lumenforge.elk.protocol.DimmingCurve
import com.lumenforge.elk.protocol.ElkDialect
import com.lumenforge.elk.protocol.ElkProtocol
import com.lumenforge.elk.protocol.MelkMusicIcMode
import com.lumenforge.elk.protocol.OnboardMicEq
import com.lumenforge.elk.protocol.PinOrder
import com.lumenforge.elk.service.ActiveEngineMode
import com.lumenforge.elk.system.OemBatteryGuard
import com.lumenforge.elk.update.InAppUpdateInstaller
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

private enum class StudioTab(val label: String) {
    COLOR("Color"), MUSIC("Music"), FX("FX"), SYNC("Sync"), TIMER("Timer"), DEVICES("Lab")
}

private fun rgbHexToComposeColor(hex: Int): Color =
    Color(0xFF000000L or (hex.toLong() and 0xFFFFFFL))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LumenApp(
    viewModel: LumenViewModel,
    onRequestBlePermissions: (() -> Unit) -> Unit,
    onRequestMicPermission: (() -> Unit) -> Unit,
    onRequestCameraPermission: (() -> Unit) -> Unit,
    onRequestSystemAudioProjection: () -> Unit,
    onRequestScreenSyncProjection: () -> Unit
) {
    val ui by viewModel.ui.collectAsState()
    var activeTab by remember { mutableStateOf(StudioTab.COLOR) }
    val readyCount = ui.connected.values.count { it.state == ConnectionState.READY }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF5B93FF),
            secondary = Color(0xFF14D4E0),
            tertiary = Color(0xFFFF3DA5),
            background = Color(0xFF0A0D14),
            surface = Color(0xFF131926),
            surfaceVariant = Color(0xFF1E2638)
        )
    ) {
        Scaffold(
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Column {
                                Text("LumenForge Pro", fontWeight = FontWeight.ExtraBold)
                                Text(
                                    text = if (readyCount > 0) {
                                        "$readyCount strip(s) ready • ${ui.activeMode.name}"
                                    } else {
                                        "No strip connected • Tap Lab to scan"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (readyCount > 0) Color(0xFF6CF0A4) else Color(0xFFFFA74A)
                                )
                            }
                        },
                        actions = {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(rgbHexToComposeColor(ui.liveColorHex))
                                    .border(1.5.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                            )
                            Spacer(Modifier.width(8.dp))
                            IconButton(onClick = { viewModel.setPower(!ui.persisted.isPowerOn) }) {
                                Icon(
                                    Icons.Rounded.PowerSettingsNew,
                                    contentDescription = "Power",
                                    tint = if (ui.persisted.isPowerOn) Color(0xFF6CF0A4) else Color(0xFFFF5252)
                                )
                            }
                        }
                    )
                    // Thin live glow bar right under the header
                    val glowStrip = if (ui.activeMode == ActiveEngineMode.MUSIC_SYNC && ui.audioTelemetry.virtualStripColors.isNotEmpty()) {
                        ui.audioTelemetry.virtualStripColors.map(::rgbHexToComposeColor)
                    } else {
                        val base = rgbHexToComposeColor(ui.liveColorHex)
                        listOf(base.copy(alpha = 0.55f), base, base.copy(alpha = 0.55f))
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(Brush.horizontalGradient(glowStrip))
                    )
                }
            },
            bottomBar = {
                NavigationBar {
                    StudioTab.entries.forEach { tab ->
                        val icon = when (tab) {
                            StudioTab.COLOR -> Icons.Rounded.Palette
                            StudioTab.MUSIC -> Icons.Rounded.GraphicEq
                            StudioTab.FX -> Icons.Rounded.AutoAwesome
                            StudioTab.SYNC -> Icons.Rounded.Tv
                            StudioTab.TIMER -> Icons.Rounded.Schedule
                            StudioTab.DEVICES -> Icons.Rounded.Bluetooth
                        }
                        NavigationBarItem(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            icon = { Icon(icon, contentDescription = tab.label) },
                            label = { Text(tab.label, maxLines = 1) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 14.dp)
            ) {
                when (activeTab) {
                    StudioTab.COLOR -> ColorControlScreen(ui, viewModel)
                    StudioTab.MUSIC -> MusicStudioScreen(
                        ui = ui,
                        viewModel = viewModel,
                        onStartPhoneMic = { onRequestMicPermission { viewModel.startPhoneMic() } },
                        onStartSystemAudio = { onRequestMicPermission { onRequestSystemAudioProjection() } }
                    )
                    StudioTab.FX -> EffectsStudioScreen(ui, viewModel)
                    StudioTab.SYNC -> SyncToolsScreen(
                        ui = ui,
                        viewModel = viewModel,
                        onStartScreenSync = onRequestScreenSyncProjection,
                        onRequestCamera = onRequestCameraPermission
                    )
                    StudioTab.TIMER -> ScheduleScreen(ui, viewModel)
                    StudioTab.DEVICES -> DevicesAndLabScreen(
                        ui = ui,
                        viewModel = viewModel,
                        onScanRequested = { showAll -> onRequestBlePermissions { viewModel.startScan(showAll) } }
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorControlScreen(ui: LumenUiState, viewModel: LumenViewModel) {
    val scroll = rememberScrollState()
    val rVal = ((ui.liveColorHex shr 16) and 0xFF).toFloat()
    val gVal = ((ui.liveColorHex shr 8) and 0xFF).toFloat()
    val bVal = (ui.liveColorHex and 0xFF).toFloat()
    var brightness by remember(ui.persisted.brightness) { mutableFloatStateOf(ui.persisted.brightness) }
    var nativeCct by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        // Quick 1-tap mood bar
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(selected = false, onClick = { viewModel.startSoftwareScene(SoftwareScene.RAINBOW_FLOW) }, label = { Text("Rainbow") })
            FilterChip(selected = false, onClick = { viewModel.startSoftwareScene(SoftwareScene.CYBER_PULSE) }, label = { Text("Gaming") })
            FilterChip(selected = false, onClick = { viewModel.startSoftwareScene(SoftwareScene.AURORA) }, label = { Text("Chill") })
            FilterChip(selected = false, onClick = { viewModel.startSoftwareScene(SoftwareScene.DISCO_PARTY) }, label = { Text("Party") })
            FilterChip(selected = false, onClick = { viewModel.setKelvin(2700, false) }, label = { Text("Warm 2700K") })
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                HsvColorWheel(
                    modifier = Modifier.size(216.dp),
                    onColorSelected = { r, g, b -> viewModel.setRgb(r, g, b) }
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ui.persisted.favoriteSwatches.forEach { swatch ->
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(rgbHexToComposeColor(swatch))
                                .border(1.5.dp, Color.White.copy(alpha = 0.65f), CircleShape)
                                .clickable {
                                    viewModel.setRgb((swatch shr 16) and 0xFF, (swatch shr 8) and 0xFF, swatch and 0xFF)
                                }
                        )
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Perceptual Brightness: ${(brightness * 100).toInt()}%", fontWeight = FontWeight.SemiBold)
                Slider(
                    value = brightness,
                    onValueChange = { brightness = it; viewModel.setBrightness(it) },
                    valueRange = 0.01f..1f
                )
                Text(
                    "RGB Fine Tuning (#%06X)".format(ui.liveColorHex and 0xFFFFFF),
                    style = MaterialTheme.typography.labelMedium
                )
                RgbSliderRow("R", rVal, Color(0xFFFF4B5C)) { viewModel.setRgb(it.toInt(), gVal.toInt(), bVal.toInt()) }
                RgbSliderRow("G", gVal, Color(0xFF4CE08A)) { viewModel.setRgb(rVal.toInt(), it.toInt(), bVal.toInt()) }
                RgbSliderRow("B", bVal, Color(0xFF4C9BFF)) { viewModel.setRgb(rVal.toInt(), gVal.toInt(), it.toInt()) }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Tunable White: ${ui.kelvinTemp}K", fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Hardware CCT", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.width(6.dp))
                        Switch(checked = nativeCct, onCheckedChange = { nativeCct = it })
                    }
                }
                Slider(
                    value = ui.kelvinTemp.toFloat(),
                    onValueChange = { viewModel.setKelvin(it.toInt(), nativeCct) },
                    valueRange = 2000f..7000f
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun RgbSliderRow(label: String, value: Float, tint: Color, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(26.dp), color = tint, fontWeight = FontWeight.Bold)
        Slider(value = value, onValueChange = onChange, valueRange = 0f..255f, modifier = Modifier.weight(1f))
        Text(value.toInt().toString(), modifier = Modifier.width(34.dp), fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun HsvColorWheel(modifier: Modifier, onColorSelected: (Int, Int, Int) -> Unit) {
    fun pickAt(offset: Offset, size: Size) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = min(cx, cy)
        val dx = offset.x - cx
        val dy = offset.y - cy
        val dist = hypot(dx, dy).coerceAtMost(radius)
        val angle = ((Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 360.0) % 360.0).toFloat()
        val sat = (dist / radius).coerceIn(0f, 1f)
        val c = AndroidColor.HSVToColor(floatArrayOf(angle, sat, 1f))
        onColorSelected(AndroidColor.red(c), AndroidColor.green(c), AndroidColor.blue(c))
    }

    var marker by remember { mutableStateOf(Offset.Unspecified) }

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    marker = pos
                    pickAt(pos, Size(size.width.toFloat(), size.height.toFloat()))
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    marker = change.position
                    pickAt(change.position, Size(size.width.toFloat(), size.height.toFloat()))
                }
            }
    ) {
        val radius = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(
            brush = Brush.sweepGradient(
                listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red),
                center = center
            ),
            radius = radius,
            center = center
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(Color.White, Color.Transparent), center = center, radius = radius),
            radius = radius,
            center = center
        )
        if (marker != Offset.Unspecified) {
            drawCircle(Color.Black, radius = 11f, center = marker, style = Stroke(3f))
            drawCircle(Color.White, radius = 8f, center = marker, style = Stroke(3f))
        }
    }
}

@Composable
private fun MusicStudioScreen(
    ui: LumenUiState,
    viewModel: LumenViewModel,
    onStartPhoneMic: () -> Unit,
    onStartSystemAudio: () -> Unit
) {
    val cfg = ui.persisted.musicConfig
    val tel = ui.audioTelemetry
    val anySupportsOnboardMic = ui.connected.values.any { it.calibration.dialect.supportsOnboardMic }
    var onboardEq by remember { mutableStateOf(OnboardMicEq.DYNAMIC) }
    var onboardSens by remember { mutableIntStateOf(70) }
    val bandLabels = listOf("Sub 20-60Hz", "Bass 60-250Hz", "Lo-Mid 250-500Hz", "Vocals 0.5-2kHz", "Presence 2-4kHz", "Air 4-16kHz")

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Live 6-Band FFT Studio", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (tel.estimatedBpm > 0) {
                            Text("${tel.estimatedBpm} BPM", color = Color(0xFF14D4E0), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        }
                        if (tel.beatFlash) {
                            Text("BEAT!", color = Color(0xFFFF3DA5), fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
                // Virtual per-pixel rainbow strip visualizer
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(
                            Brush.horizontalGradient(
                                tel.virtualStripColors.ifEmpty { List(8) { 0x1E2638 } }.map(::rgbHexToComposeColor)
                            )
                        )
                )
                val shortNames = listOf("Sub", "Bass", "LoM", "Mid", "HiM", "Air")
                val barColors = listOf(
                    Color(0xFFFF1744), Color(0xFFFF3DA5), Color(0xFFFFA74A),
                    Color(0xFF6CF0A4), Color(0xFF14D4E0), Color(0xFF5B93FF)
                )
                Canvas(modifier = Modifier.fillMaxWidth().height(98.dp)) {
                    val gap = 14f
                    val barW = (size.width - gap * 7) / 6f
                    tel.bands.forEachIndexed { idx, lvl ->
                        val h = lvl.coerceIn(0.05f, 1f) * size.height
                        drawRoundRect(
                            color = barColors[idx],
                            topLeft = Offset(gap + idx * (barW + gap), size.height - h),
                            size = Size(barW, h),
                            cornerRadius = CornerRadius(10f, 10f)
                        )
                        val peak = tel.peaks.getOrElse(idx) { 0f }.coerceIn(0.06f, 1f)
                        val peakY = (size.height - peak * size.height).coerceIn(2f, size.height - 4f)
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.85f),
                            topLeft = Offset(gap + idx * (barW + gap), peakY),
                            size = Size(barW, 5f),
                            cornerRadius = CornerRadius(3f, 3f)
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    shortNames.forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
                }
            }
        }

        if (tel.drmSilenceWarning) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF442228))) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Silent System Audio Detected (DRM / Spotify Oboe)", fontWeight = FontWeight.Bold, color = Color(0xFFFF8A80))
                    Text(
                        "Apple Music and recent Spotify builds can block internal capture. Switch to Phone Mic for universal reactivity.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(onClick = onStartPhoneMic) { Text("Switch to Phone Microphone") }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Audio Source", fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onStartSystemAudio, modifier = Modifier.weight(1f)) { Text("System Audio") }
                    Button(onClick = onStartPhoneMic, modifier = Modifier.weight(1f)) { Text("Phone Mic") }
                }
                if (ui.activeMode == ActiveEngineMode.MUSIC_SYNC) {
                    OutlinedButton(onClick = { viewModel.stopDynamic() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Stop Music Sync")
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-fallback to Phone Mic on screen lock", style = MaterialTheme.typography.bodySmall)
                    Switch(
                        checked = cfg.autoMicFallbackOnLock,
                        onCheckedChange = { viewModel.updateMusicConfig(cfg.copy(autoMicFallbackOnLock = it)) }
                    )
                }
            }
        }

        // Per-LED Rainbow Music Modes for MELK-OA / IC strips
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1F33))) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Per-LED Rainbow Music (MELK / IC Strips)", fontWeight = FontWeight.Bold, color = Color(0xFF14D4E0))
                Text(
                    "Triggers your strip's built-in multi-LED chasing music chip so every LED lights up a different color. Uniform RGB strips will cycle whole-strip instead.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.LightGray
                )
                MelkMusicIcMode.entries.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { icMode ->
                            OutlinedButton(
                                onClick = { viewModel.startMelkIcMusic(icMode, onboardSens) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(icMode.label, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }

        val packMusicItems = ui.installedPacks.flatMap { pack -> pack.musicPresets.map { pack.name to it } }
        if (packMusicItems.isNotEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF182036))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pack Music Presets (${packMusicItems.size})", fontWeight = FontWeight.Bold, color = Color(0xFFFF3DA5))
                    Text(
                        "Tap any preset from your imported packs to apply it right away.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.LightGray
                    )
                    packMusicItems.forEach { (packName, mp) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                .clickable {
                                    viewModel.applyPackMusicPreset(mp)
                                    if (ui.activeMode != ActiveEngineMode.MUSIC_SYNC) {
                                        onStartPhoneMic()
                                    }
                                }
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(mp.name, fontWeight = FontWeight.SemiBold)
                                Text(mp.subtitle, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                                Text("From: $packName • Mode: ${mp.baseMode}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF14D4E0))
                            }
                            Text("APPLY", color = Color(0xFF6CF0A4), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Phone FFT Reaction Style", fontWeight = FontWeight.SemiBold)
                MusicReactMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (cfg.mode == mode) MaterialTheme.colorScheme.primary.copy(alpha = 0.24f) else Color.Transparent)
                            .clickable { viewModel.updateMusicConfig(cfg.copy(mode = mode)) }
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(mode.label, fontWeight = FontWeight.SemiBold)
                            Text(mode.subtitle, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                        }
                        if (cfg.mode == mode) Text("ACTIVE", color = Color(0xFF6CF0A4), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        if (cfg.mode == MusicReactMode.CUSTOM_6BAND) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("6-Band Custom Gain Matrix", fontWeight = FontWeight.SemiBold)
                    bandLabels.forEachIndexed { idx, title ->
                        val weight = cfg.bandWeights.getOrElse(idx) { 1.0f }
                        Text("$title: ${"%.2f".format(weight)}x", style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = weight,
                            onValueChange = { newVal ->
                                val updated = List(6) { i -> if (i == idx) newVal else cfg.bandWeights.getOrElse(i) { 1.0f } }
                                viewModel.updateMusicConfig(cfg.copy(bandWeights = updated))
                            },
                            valueRange = 0.0f..2.0f
                        )
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Custom Band Colors & DSP Tuning", fontWeight = FontWeight.SemiBold)
                BandColorRow("Bass Color", cfg.bassColorHex) { viewModel.updateMusicConfig(cfg.copy(bassColorHex = it)) }
                BandColorRow("Mid Color", cfg.midColorHex) { viewModel.updateMusicConfig(cfg.copy(midColorHex = it)) }
                BandColorRow("High Color", cfg.highColorHex) { viewModel.updateMusicConfig(cfg.copy(highColorHex = it)) }

                Text("Rainbow Flow Speed: ${"%.1f".format(cfg.rainbowSpeed)}x", style = MaterialTheme.typography.labelMedium)
                Slider(value = cfg.rainbowSpeed, onValueChange = { viewModel.updateMusicConfig(cfg.copy(rainbowSpeed = it)) }, valueRange = 0.2f..3.0f)

                Text("Input Gain / Sensitivity: ${"%.2f".format(cfg.sensitivity)}x", style = MaterialTheme.typography.labelMedium)
                Slider(value = cfg.sensitivity, onValueChange = { viewModel.updateMusicConfig(cfg.copy(sensitivity = it)) }, valueRange = 0.3f..3.0f)

                Text("Beat Trigger Threshold: ${"%.2f".format(cfg.beatThreshold)}x", style = MaterialTheme.typography.labelMedium)
                Slider(value = cfg.beatThreshold, onValueChange = { viewModel.updateMusicConfig(cfg.copy(beatThreshold = it)) }, valueRange = 1.1f..2.2f)

                Text("Release Decay Speed: ${(cfg.smoothingRelease * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                Slider(value = cfg.smoothingRelease, onValueChange = { viewModel.updateMusicConfig(cfg.copy(smoothingRelease = it)) }, valueRange = 0.05f..0.75f)

                Text("Ambient Floor Brightness: ${(cfg.minBrightnessFloor * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                Slider(value = cfg.minBrightnessFloor, onValueChange = { viewModel.updateMusicConfig(cfg.copy(minBrightnessFloor = it)) }, valueRange = 0.0f..0.45f)
            }
        }

        if (anySupportsOnboardMic || ui.connected.isEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Controller On-Board Hardware Mic", fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OnboardMicEq.entries.forEach { eq ->
                            FilterChip(selected = onboardEq == eq, onClick = { onboardEq = eq }, label = { Text(eq.label) })
                        }
                    }
                    Text("Hardware Mic Sensitivity: $onboardSens%")
                    Slider(value = onboardSens.toFloat(), onValueChange = { onboardSens = it.toInt() }, valueRange = 0f..100f)
                    Button(onClick = { viewModel.startOnboardMic(onboardEq, onboardSens) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Activate Strip Built-In Mic (Phone-Free)")
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun BandColorRow(label: String, selectedHex: Int, onPick: (Int) -> Unit) {
    val choices = listOf(0xFF003C, 0xFF6D00, 0xFFD600, 0x00FF88, 0x00E5FF, 0x2979FF, 0xAA00FF, 0xFFFFFF)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(80.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { hex ->
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(rgbHexToComposeColor(hex))
                        .border(if (selectedHex == hex) 2.5.dp else 1.dp, Color.White, CircleShape)
                        .clickable { onPick(hex) }
                )
            }
        }
    }
}

@Composable
private fun EffectsStudioScreen(ui: LumenUiState, viewModel: LumenViewModel) {
    var swSpeed by remember { mutableFloatStateOf(1.0f) }
    var fxMode by remember { mutableIntStateOf(0) } // 0 = Phone 30 FPS, 1 = Chip & IC Rainbow, 2 = 0-234 Explorer
    var selectedCategory by remember { mutableStateOf("All") }
    val packPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importPack(uri)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = fxMode == 0, onClick = { fxMode = 0 }, label = { Text("Phone 30 FPS") })
            FilterChip(selected = fxMode == 1, onClick = { fxMode = 1 }, label = { Text("IC Rainbow & Chip FX") })
            FilterChip(selected = fxMode == 2, onClick = { fxMode = 2 }, label = { Text("IC 0-234 Explorer") })
            FilterChip(selected = fxMode == 3, onClick = { fxMode = 3 }, label = { Text("Packs (${ui.installedPacks.size})") })
        }

        when (fxMode) {
            0 -> {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Animation Speed: ${"%.1f".format(swSpeed)}x", fontWeight = FontWeight.SemiBold)
                        Slider(value = swSpeed, onValueChange = { swSpeed = it; viewModel.setSoftwareSpeed(it) }, valueRange = 0.2f..3.5f)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { viewModel.recordTapTempo() }, modifier = Modifier.weight(1f)) {
                                Text("TAP BPM (${ui.tapTempoBpm.toInt()})")
                            }
                            OutlinedButton(onClick = { viewModel.stopDynamic() }) { Text("Stop") }
                        }
                    }
                }

                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Custom Keyframe Timeline (${ui.persisted.customKeyframes.size} steps)", fontWeight = FontWeight.SemiBold)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ui.persisted.customKeyframes.forEachIndexed { idx, step ->
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(rgbHexToComposeColor(step.colorHex))
                                        .clickable {
                                            if (ui.persisted.customKeyframes.size > 2) {
                                                val copy = ui.persisted.customKeyframes.toMutableList()
                                                copy.removeAt(idx)
                                                viewModel.updateKeyframes(copy)
                                            }
                                        }
                                )
                            }
                            OutlinedButton(onClick = {
                                viewModel.updateKeyframes(ui.persisted.customKeyframes + KeyframeStep(ui.liveColorHex, 500L, 700L))
                            }) { Text("+ Add Current") }
                        }
                    }
                }

                SoftwareScene.entries.forEach { scene ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { viewModel.startSoftwareScene(scene) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Row(Modifier.padding(12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(scene.title, fontWeight = FontWeight.SemiBold)
                                Text(scene.subtitle, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                            }
                            Text(scene.badge, color = Color(0xFF14D4E0), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                val packEffects = ui.installedPacks.flatMap { pack -> pack.effects.map { pack.name to it } }
                if (packEffects.isNotEmpty()) {
                    Text("From Your Packs", fontWeight = FontWeight.Bold, color = Color(0xFF14D4E0), style = MaterialTheme.typography.labelLarge)
                    packEffects.forEach { (packName, fx) ->
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { viewModel.startPackEffect(fx) },
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF182036))
                        ) {
                            Row(Modifier.padding(12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(fx.name, fontWeight = FontWeight.SemiBold)
                                    Text("${fx.subtitle} • $packName", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                                }
                                Text(fx.badge, color = Color(0xFFFF3DA5), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
            1 -> {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Hardware Effect Speed: ${ui.fxSpeedPercent}%", fontWeight = FontWeight.SemiBold)
                        Slider(
                            value = ui.fxSpeedPercent.toFloat(),
                            onValueChange = { viewModel.setFirmwareSpeed(it.toInt()) },
                            valueRange = 0f..100f
                        )
                        Text("IC Rainbow / Meteor / Wave presets run per-LED chasing patterns on MELK-OA / Magic Lantern IC chips.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    }
                }
                val packChipFx = ui.installedPacks.flatMap { pack -> pack.chipEffects.map { it.toFirmwareEffect() } }
                val allFw = packChipFx + ElkProtocol.MELK_PRESET_EFFECTS + ElkProtocol.STANDARD_EFFECTS
                val cats = listOf("All") + allFw.map { it.category }.distinct()
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    cats.forEach { cat ->
                        FilterChip(selected = selectedCategory == cat, onClick = { selectedCategory = cat }, label = { Text(cat) })
                    }
                }
                allFw.filter { selectedCategory == "All" || it.category == selectedCategory }.forEach { fx ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { viewModel.startFirmwareEffect(fx) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Row(Modifier.padding(12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(fx.name, fontWeight = FontWeight.Medium)
                                Text(fx.category, style = MaterialTheme.typography.labelSmall, color = if (fx.isMelkExtended) Color(0xFF14D4E0) else Color.Gray)
                            }
                            Text(
                                if (fx.isMelkExtended) "IC 0x%02X".format(fx.code) else "ELK 0x%02X".format(fx.code),
                                fontFamily = FontFamily.Monospace,
                                color = Color.LightGray
                            )
                        }
                    }
                }
            }
            2 -> {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Magic Lantern IC Mode Explorer (0–234)", fontWeight = FontWeight.Bold)
                        Text(
                            "Scrub through all 235 possible MELK-OA / Magic Lantern IC chasing patterns directly on your strip chip. (Code: #${ui.melkExplorerCode} / 0x%02X)".format(ui.melkExplorerCode),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.LightGray
                        )
                        Slider(
                            value = ui.melkExplorerCode.toFloat(),
                            onValueChange = { viewModel.setMelkExplorerCode(it.toInt(), sendImmediately = true) },
                            valueRange = 0f..234f
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { viewModel.setMelkExplorerCode(ui.melkExplorerCode - 1) }, modifier = Modifier.weight(1f)) { Text("Prev Mode") }
                            Button(onClick = { viewModel.setMelkExplorerCode(ui.melkExplorerCode + 1) }, modifier = Modifier.weight(1f)) { Text("Next Mode") }
                        }
                        Text("Speed: ${ui.fxSpeedPercent}%", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = ui.fxSpeedPercent.toFloat(),
                            onValueChange = { viewModel.setFirmwareSpeed(it.toInt()) },
                            valueRange = 0f..100f
                        )
                    }
                }
            }
                    3 -> {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF182036))) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Instant Feature Packs (.lumen.json / .zip)", fontWeight = FontWeight.Bold, color = Color(0xFF14D4E0))
                        Text(
                            "Import a .lumen.json pack or a .zip bundle of packs to add new scenes, music presets, IC chip FX, and BLE hex macros instantly — no APK rebuild needed. (Source-code .kt patch ZIPs still require building via Termux & GitHub Actions.)",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.LightGray
                        )
                        Button(
                            onClick = { packPicker.launch(arrayOf("application/zip", "application/json", "*/*")) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Import Pack (.lumen.json or .zip)") }
                        ui.packStatusMessage?.let { msg ->
                            Text(msg, style = MaterialTheme.typography.labelSmall, color = Color(0xFF6CF0A4))
                        }
                    }
                }

                if (ui.installedPacks.isEmpty()) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Text(
                            "No packs installed yet. Tap 'Import .lumen.json Pack' above and select a pack file from Downloads.",
                            modifier = Modifier.padding(14.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.Gray
                        )
                    }
                }

                ui.installedPacks.forEach { pack ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(pack.name, fontWeight = FontWeight.Bold)
                                    if (pack.description.isNotBlank()) {
                                        Text(pack.description, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                                    }
                                }
                                TextButton(onClick = { viewModel.deletePack(pack.id) }) { Text("Remove", color = Color(0xFFFF8A80)) }
                            }

                            if (pack.effects.isNotEmpty()) {
                                Text("Scenes", style = MaterialTheme.typography.labelSmall, color = Color(0xFF14D4E0))
                                pack.effects.forEach { fx ->
                                    OutlinedButton(onClick = { viewModel.startPackEffect(fx) }, modifier = Modifier.fillMaxWidth()) {
                                        Text("${fx.name} • ${fx.badge}")
                                    }
                                }
                            }

                            if (pack.musicPresets.isNotEmpty()) {
                                Text("Music Presets", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFF3DA5))
                                pack.musicPresets.forEach { mp ->
                                    OutlinedButton(onClick = { viewModel.applyPackMusicPreset(mp) }, modifier = Modifier.fillMaxWidth()) {
                                        Text("${mp.name} (${mp.baseMode}) — Also in Music tab")
                                    }
                                }
                            }

                            if (pack.chipEffects.isNotEmpty()) {
                                Text("Chip / IC Effects", style = MaterialTheme.typography.labelSmall, color = Color(0xFF6CF0A4))
                                pack.chipEffects.forEach { cfx ->
                                    OutlinedButton(onClick = { viewModel.startPackChipEffect(cfx) }, modifier = Modifier.fillMaxWidth()) {
                                        Text("${cfx.name} (0x%02X)".format(cfx.code))
                                    }
                                }
                            }

                            if (pack.hexMacros.isNotEmpty()) {
                                Text("BLE Hex Macros", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFA74A))
                                pack.hexMacros.forEach { macro ->
                                    OutlinedButton(onClick = { viewModel.runPackHexMacro(macro) }, modifier = Modifier.fillMaxWidth()) {
                                        Text(macro.name)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun SyncToolsScreen(
    ui: LumenUiState,
    viewModel: LumenViewModel,
    onStartScreenSync: () -> Unit,
    onRequestCamera: (() -> Unit) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraActive by remember { mutableStateOf(false) }
    var screenSmooth by remember { mutableFloatStateOf(0.22f) }
    val picker = remember { CameraColorPicker(context) }

    DisposableEffect(Unit) {
        onDispose { picker.shutdown() }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Real-Time Screen Ambilight", fontWeight = FontWeight.Bold)
                Text(
                    "Mirrors the saturation-weighted dominant color of your screen at up to 30 FPS.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.LightGray
                )
                Text("Responsiveness: ${if (screenSmooth < 0.14f) "Cinema Smooth" else "Gaming Snappy"} (${"%.2f".format(screenSmooth)})")
                Slider(value = screenSmooth, onValueChange = { screenSmooth = it; viewModel.setScreenSmoothing(it) }, valueRange = 0.07f..0.40f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onStartScreenSync, modifier = Modifier.weight(1f)) { Text("Start Screen Sync") }
                    if (ui.activeMode == ActiveEngineMode.SCREEN_SYNC) {
                        OutlinedButton(onClick = { viewModel.stopDynamic() }) { Text("Stop") }
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Live Camera Color Eyedropper", fontWeight = FontWeight.Bold)
                Text(
                    "Point your camera at a poster, sunset, or room accent to stream its live color straight to your strip.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.LightGray
                )
                Button(
                    onClick = {
                        if (cameraActive) {
                            cameraActive = false
                            picker.unbind()
                            viewModel.stopDynamic()
                        } else {
                            onRequestCamera { cameraActive = true }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.CameraAlt, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (cameraActive) "Stop Camera Eyedropper" else "Open Live Eyedropper")
                }
                if (cameraActive) {
                    Box(modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp))) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                PreviewView(ctx).also { pv ->
                                    picker.bind(lifecycleOwner, pv) { r, g, b ->
                                        viewModel.setCameraRgb(r, g, b)
                                    }
                                }
                            }
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(28.dp)
                                .border(2.dp, Color.White, CircleShape)
                        )
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(
                Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Shake Phone to Shuffle Color", fontWeight = FontWeight.SemiBold)
                    Text("Uses accelerometer jerk detection.", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                }
                Switch(checked = ui.persisted.shakeToShuffle, onCheckedChange = { viewModel.setShakeEnabled(it) })
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ScheduleScreen(ui: LumenUiState, viewModel: LumenViewModel) {
    var sched by remember(ui.persisted.schedule) { mutableStateOf(ui.persisted.schedule) }
    val dayLabels = listOf("M", "T", "W", "T", "F", "S", "S")

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Controller Real-Time Clock (RTC)", fontWeight = FontWeight.Bold)
                Text(
                    "Autonomous schedules execute inside the LED chip. Re-sync the clock after losing power for >30 seconds.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.LightGray
                )
                OutlinedButton(onClick = { viewModel.syncClockNow() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Sync Phone Time to Strip Now (7E 06 83)")
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto Turn ON — %02d:%02d".format(sched.onHour, sched.onMinute), fontWeight = FontWeight.Bold)
                    Switch(checked = sched.onEnabled, onCheckedChange = { sched = sched.copy(onEnabled = it) })
                }
                Slider(value = sched.onHour.toFloat(), onValueChange = { sched = sched.copy(onHour = it.toInt()) }, valueRange = 0f..23f)
                Slider(value = sched.onMinute.toFloat(), onValueChange = { sched = sched.copy(onMinute = it.toInt()) }, valueRange = 0f..59f)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    dayLabels.forEachIndexed { bit, label ->
                        val active = (sched.onDaysMask and (1 shl bit)) != 0
                        FilterChip(
                            selected = active,
                            onClick = { sched = sched.copy(onDaysMask = sched.onDaysMask xor (1 shl bit)) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto Turn OFF — %02d:%02d".format(sched.offHour, sched.offMinute), fontWeight = FontWeight.Bold)
                    Switch(checked = sched.offEnabled, onCheckedChange = { sched = sched.copy(offEnabled = it) })
                }
                Slider(value = sched.offHour.toFloat(), onValueChange = { sched = sched.copy(offHour = it.toInt()) }, valueRange = 0f..23f)
                Slider(value = sched.offMinute.toFloat(), onValueChange = { sched = sched.copy(offMinute = it.toInt()) }, valueRange = 0f..59f)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    dayLabels.forEachIndexed { bit, label ->
                        val active = (sched.offDaysMask and (1 shl bit)) != 0
                        FilterChip(
                            selected = active,
                            onClick = { sched = sched.copy(offDaysMask = sched.offDaysMask xor (1 shl bit)) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        Button(onClick = { viewModel.applyHardwareSchedule(sched) }, modifier = Modifier.fillMaxWidth()) {
            Text("Write Clock & Schedules to Strip (7E 08 82)")
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DevicesAndLabScreen(
    ui: LumenUiState,
    viewModel: LumenViewModel,
    onScanRequested: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val oem = remember { OemBatteryGuard.inspect(context) }
    var showAllBle by remember { mutableStateOf(false) }
    var rawHexInput by remember { mutableStateOf("7E 07 05 03 00 FF 88 10 EF") }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    val updatePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            InAppUpdateInstaller.prepareAndInstall(context, uri)
                .onSuccess { msg -> updateStatus = msg }
                .onFailure { err -> updateStatus = err.message ?: "Update failed" }
        }
    }
    var pendingFlashPinOrder by remember { mutableStateOf<PinOrder?>(null) }

    pendingFlashPinOrder?.let { targetOrder ->
        AlertDialog(
            onDismissRequest = { pendingFlashPinOrder = null },
            title = { Text("Write Pin Order to Strip Flash?") },
            text = {
                Text("Writing hardware pin order (${targetOrder.label}) alters controller flash memory and may behave unpredictably on unfamiliar clone revisions. Software Pin Remapping above is reversible and safer. Proceed anyway?")
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.flashHardwarePinOrder(targetOrder, legacy08 = false)
                    pendingFlashPinOrder = null
                }) { Text("Write Flash") }
            },
            dismissButton = {
                TextButton(onClick = { pendingFlashPinOrder = null }) { Text("Cancel") }
            }
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("BLE Strip Scanner", fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Show All BLE", style = MaterialTheme.typography.labelSmall)
                        Checkbox(checked = showAllBle, onCheckedChange = { showAllBle = it })
                    }
                }
                Button(
                    onClick = { if (ui.isScanning) viewModel.stopScan() else onScanRequested(showAllBle) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (ui.isScanning) "Stop Scanning..." else "Scan for ELK / MELK / LEDBLE Strips")
                }
                if (ui.scanned.isEmpty() && !ui.isScanning) {
                    Text(
                        "Tip: Force-close Magic Lantern / Lotus Lantern or unplug the strip for 10s if it does not appear.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                }
                ui.scanned.forEach { dev ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(dev.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${dev.address} • ${dev.rssi} dBm • ${dev.inferredDialect.displayName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Gray
                            )
                            if (dev.isEncryptedAsterisk) {
                                Text(
                                    "Warning: Literal 'ELK-*' encrypted variant detected.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFF8A80)
                                )
                            }
                        }
                        Button(onClick = { viewModel.connectStrip(dev) }) { Text("Connect") }
                    }
                }
            }
        }

        ui.connected.values.forEach { strip ->
            val cal = strip.calibration
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${strip.name} (${strip.state.name})", fontWeight = FontWeight.Bold)
                            Text(
                                "Char 0x${strip.writeCharUuid} • ${strip.txFps} FPS • ${strip.address}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF6CF0A4)
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = strip.inActiveGroup, onCheckedChange = { viewModel.toggleGroup(strip.address, it) })
                            TextButton(onClick = { viewModel.disconnectStrip(strip.address) }) { Text("Drop") }
                        }
                    }
                    strip.lastError?.let { Text(it, color = Color(0xFFFF8A80), style = MaterialTheme.typography.bodySmall) }

                    Text("Protocol Dialect", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ElkDialect.entries.forEach { d ->
                            FilterChip(
                                selected = cal.dialect == d,
                                onClick = { viewModel.updateCalibration(strip.address, cal.copy(dialect = d)) },
                                label = { Text(d.displayName) }
                            )
                        }
                    }

                    Text("Software Pin Order (Instant, Reversible)", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PinOrder.entries.forEach { po ->
                            FilterChip(
                                selected = cal.softwarePinOrder == po,
                                onClick = { viewModel.updateCalibration(strip.address, cal.copy(softwarePinOrder = po)) },
                                label = { Text(po.label) }
                            )
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Software Perceptual Dimming (Recommended)", style = MaterialTheme.typography.labelMedium)
                        Switch(
                            checked = cal.useSoftwareBrightness,
                            onCheckedChange = { viewModel.updateCalibration(strip.address, cal.copy(useSoftwareBrightness = it)) }
                        )
                    }

                    Text("Dimming Curve", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DimmingCurve.entries.forEach { curve ->
                            FilterChip(
                                selected = cal.dimmingCurve == curve,
                                onClick = { viewModel.updateCalibration(strip.address, cal.copy(dimmingCurve = curve)) },
                                label = { Text(curve.label) }
                            )
                        }
                    }

                    Text("White-Balance Gain", style = MaterialTheme.typography.labelMedium)
                    RgbSliderRow("R%", cal.rGain * 100f, Color(0xFFFF4B5C)) {
                        viewModel.updateCalibration(strip.address, cal.copy(rGain = (it / 100f).coerceIn(0.2f, 1f)))
                    }
                    RgbSliderRow("G%", cal.gGain * 100f, Color(0xFF4CE08A)) {
                        viewModel.updateCalibration(strip.address, cal.copy(gGain = (it / 100f).coerceIn(0.2f, 1f)))
                    }
                    RgbSliderRow("B%", cal.bGain * 100f, Color(0xFF4C9BFF)) {
                        viewModel.updateCalibration(strip.address, cal.copy(bGain = (it / 100f).coerceIn(0.2f, 1f)))
                    }

                    Text("BLE Streaming Pacing: ${cal.pacingIntervalMs} ms (~${1000 / cal.pacingIntervalMs} FPS)", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = cal.pacingIntervalMs.toFloat(),
                        onValueChange = { viewModel.updateCalibration(strip.address, cal.copy(pacingIntervalMs = it.toLong())) },
                        valueRange = 15f..150f
                    )

                    OutlinedButton(
                        onClick = { pendingFlashPinOrder = cal.softwarePinOrder },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Flash Pin Order (${cal.softwarePinOrder.label}) to Controller EEPROM") }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF182036))) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("In-App Update (.apk or .zip)", fontWeight = FontWeight.Bold, color = Color(0xFF14D4E0))
                Text(
                    "Pick a LumenForge .apk or a .zip containing the .apk to extract and install in place — no Termux or file manager needed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.LightGray
                )
                Button(
                    onClick = { updatePicker.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Install Update (.apk / .zip)") }
                updateStatus?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.labelSmall, color = Color(0xFF6CF0A4))
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Background BLE Keep-Alive (${oem.manufacturer})", fontWeight = FontWeight.Bold)
                Text(
                    text = if (oem.isIgnoringOptimizations) "Battery optimization exemption: GRANTED" else oem.instructions,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (oem.isIgnoringOptimizations) Color(0xFF6CF0A4) else Color(0xFFFFA74A)
                )
                OutlinedButton(onClick = { OemBatteryGuard.openBatterySettings(context) }) {
                    Text("Open App Battery Settings")
                }
            }
        }

        val packMacros = ui.installedPacks.flatMap { pack -> pack.hexMacros.map { pack.name to it } }
        if (packMacros.isNotEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF182036))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pack BLE Hex Macros (${packMacros.size})", fontWeight = FontWeight.Bold, color = Color(0xFFFFA74A))
                    packMacros.forEach { (packName, macro) ->
                        OutlinedButton(
                            onClick = { viewModel.runPackHexMacro(macro) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(macro.name, fontWeight = FontWeight.SemiBold)
                                Text("${macro.subtitle} • $packName", style = MaterialTheme.typography.labelSmall, color = Color.LightGray)
                            }
                        }
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Raw BLE Hex Console & Telemetry Log", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = rawHexInput,
                    onValueChange = { rawHexInput = it },
                    label = { Text("9-Byte Hex Frame (e.g. 7E 07 05 03 FF 00 00 10 EF)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Button(onClick = { viewModel.sendRawHex(rawHexInput) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Transmit Raw Hex Frame")
                }
                ui.logs.takeLast(8).forEach { entry ->
                    Text(entry, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, color = Color.LightGray)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
