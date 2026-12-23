package com.boat

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TARGET_DEVICE_NAME = "ESP32_LAUNCH"
private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

private data class BoatTheme(
    val id: String,
    val label: String,
    val bg: Color,
    val panel: Color,
    val accent: Color
)

private data class PairedBtItem(
    val name: String,
    val address: String,
    val device: BluetoothDevice
)

private val BOAT_THEMES = listOf(
    BoatTheme("slate", "Slate", Color(0xFF0F172A), Color(0xFF1E293B), Color(0xFF38BDF8)),
    BoatTheme("oled", "OLED", Color(0xFF050505), Color(0xFF141414), Color(0xFF22D3EE)),
    BoatTheme("marine", "Marine", Color(0xFF06283D), Color(0xFF0B3B59), Color(0xFF47B5FF)),
    BoatTheme("carbon", "Carbon", Color(0xFF18181B), Color(0xFF27272A), Color(0xFFF59E0B))
)

private val COLOR_SWATCHES = listOf(
    Color(0xFF0F172A), Color(0xFF050505), Color(0xFF06283D), Color(0xFF18181B),
    Color(0xFF1E293B), Color(0xFF27272A), Color(0xFF0B3B59), Color(0xFF1F2937),
    Color(0xFF312E81), Color(0xFF134E4A), Color(0xFF3F1D2B), Color(0xFF334155)
)

class MainActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null

    private var statusState by mutableStateOf("Disconnected")
    private var connectedDeviceName by mutableStateOf<String?>(null)
    private var connectedState by mutableStateOf(false)

    private var showDevicePicker by mutableStateOf(false)
    private var pairedDevices by mutableStateOf<List<PairedBtItem>>(emptyList())

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            openPairedDevicePicker()
        }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("boat_settings", Context.MODE_PRIVATE)

        setContent {
            var throttle by remember { mutableFloatStateOf(0f) }
            var steeringDeg by remember { mutableFloatStateOf(0f) }
            var lastPacket by remember { mutableStateOf("S") }

            var maxSteerDeg by remember { mutableFloatStateOf(prefs.getFloat("max_steer", 60f)) }
            var txDelayMs by remember { mutableLongStateOf(prefs.getLong("tx_delay", 80L)) }
            var autoCenter by remember { mutableStateOf(prefs.getBoolean("auto_center", true)) }
            var themeId by remember { mutableStateOf(prefs.getString("theme_id", "slate") ?: "slate") }

            var customBg by remember { mutableStateOf(Color(prefs.getLong("custom_bg", 0xFF0B1320L))) }
            var customPanel by remember { mutableStateOf(Color(prefs.getLong("custom_panel", 0xFF1C2536L))) }

            var customBgHex by remember { mutableStateOf(colorToHex(customBg)) }
            var customPanelHex by remember { mutableStateOf(colorToHex(customPanel)) }

            var showSettings by remember { mutableStateOf(false) }

            val currentTheme = if (themeId == "custom") {
                BoatTheme(
                    id = "custom",
                    label = "Custom",
                    bg = customBg,
                    panel = customPanel,
                    accent = Color(0xFFCBD5E1)
                )
            } else {
                BOAT_THEMES.firstOrNull { it.id == themeId } ?: BOAT_THEMES.first()
            }

            LaunchedEffect(maxSteerDeg) {
                steeringDeg = steeringDeg.coerceIn(-maxSteerDeg, maxSteerDeg)
            }

            LaunchedEffect(connectedState, throttle, steeringDeg, maxSteerDeg, txDelayMs) {
                if (!connectedState) return@LaunchedEffect
                while (isActive) {
                    val pkt = buildPacket(throttle, steeringDeg, maxSteerDeg)
                    lastPacket = pkt
                    sendPacket(pkt)
                    delay(txDelayMs)
                }
            }

            val steerLimitInt = maxSteerDeg.roundToInt().coerceAtLeast(1)
            val steerMag = abs(steeringDeg).roundToInt().coerceIn(0, steerLimitInt)
            val steerDir = when {
                steerMag == 0 -> "C"
                steeringDeg > 0f -> "R"
                else -> "L"
            }

            Surface(
                modifier = Modifier.fillMaxSize(),
                color = currentTheme.bg
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AlwaysMetalThrottleSlider(
                        value = throttle,
                        onValueChange = { throttle = it },
                        panelColor = currentTheme.panel,
                        modifier = Modifier
                            .width(120.dp)
                            .fillMaxHeight()
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (connectedState && connectedDeviceName != null) {
                                "$statusState • $connectedDeviceName"
                            } else {
                                statusState
                            },
                            color = if (connectedState) Color(0xFF4ADE80) else Color(0xFFF87171),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "STEER: $steerDir $steerMag / $steerLimitInt",
                            color = currentTheme.accent,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "TX: $lastPacket",
                            color = Color(0xFFCBD5E1),
                            fontSize = 16.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { ensurePermissionsAndPickDevice() }) {
                                Text("CONNECT")
                            }
                            Button(
                                onClick = {
                                    throttle = 0f
                                    steeringDeg = 0f
                                    sendPacket("S")
                                    disconnect()
                                    connectedState = false
                                    connectedDeviceName = null
                                    statusState = "Disconnected"
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                            ) {
                                Text("STOP")
                            }
                            Button(
                                onClick = { showSettings = true },
                                colors = ButtonDefaults.buttonColors(containerColor = currentTheme.panel)
                            ) {
                                Text("SETTINGS")
                            }
                        }
                    }

                    AlwaysMetalSteeringWheel(
                        angleDeg = steeringDeg,
                        maxAngleDeg = maxSteerDeg,
                        autoCenter = autoCenter,
                        onAngleChange = { steeringDeg = it.coerceIn(-maxSteerDeg, maxSteerDeg) },
                        modifier = Modifier.size(220.dp)
                    )
                }
            }

            if (showDevicePicker) {
                AlertDialog(
                    onDismissRequest = { showDevicePicker = false },
                    containerColor = currentTheme.panel,
                    titleContentColor = Color.White,
                    textContentColor = Color(0xFFE2E8F0),
                    title = { Text("Paired Bluetooth Devices") },
                    text = {
                        if (pairedDevices.isEmpty()) {
                            Text("Kono paired device pawa jayni. Phone-er Bluetooth settings theke age pair korun.")
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(pairedDevices, key = { it.address }) { item ->
                                    val isTarget = item.name == TARGET_DEVICE_NAME
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isTarget) Color(0xFF334155) else currentTheme.bg)
                                            .border(
                                                width = 1.dp,
                                                color = if (isTarget) Color(0xFFE2E8F0) else Color(0xFF475569),
                                                shape = RoundedCornerShape(10.dp)
                                            )
                                            .clickable {
                                                showDevicePicker = false
                                                connectToDevice(item.device)
                                            }
                                            .padding(12.dp)
                                    ) {
                                        Column {
                                            Text(
                                                text = if (isTarget) "${item.name} (Default)" else item.name,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                            Text(
                                                text = item.address,
                                                fontSize = 12.sp,
                                                color = Color(0xFF94A3B8)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { openPairedDevicePicker() }) {
                            Text("REFRESH")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDevicePicker = false }) {
                            Text("CLOSE")
                        }
                    }
                )
            }

            if (showSettings) {
                ModalBottomSheet(
                    onDismissRequest = { showSettings = false },
                    containerColor = currentTheme.panel,
                    contentColor = Color.White
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Controller Settings", fontSize = 20.sp, fontWeight = FontWeight.Bold)

                        Text("Max Steering Angle: ${maxSteerDeg.roundToInt()}°")
                        Slider(
                            value = maxSteerDeg,
                            onValueChange = { maxSteerDeg = it.roundToInt().toFloat() },
                            valueRange = 30f..90f
                        )

                        Text("TX Send Interval: ${txDelayMs} ms")
                        Slider(
                            value = txDelayMs.toFloat(),
                            onValueChange = { txDelayMs = (it / 10f).roundToInt().toLong().coerceIn(40L, 250L) * 10L },
                            valueRange = 40f..250f
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Auto-Center Steering")
                            Switch(checked = autoCenter, onCheckedChange = { autoCenter = it })
                        }

                        Text("Background Theme")
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            (BOAT_THEMES + BoatTheme("custom", "Custom", customBg, customPanel, Color(0xFFCBD5E1))).forEach { theme ->
                                FilterChip(
                                    selected = theme.id == themeId,
                                    onClick = { themeId = theme.id },
                                    label = { Text(theme.label) }
                                )
                            }
                        }

                        if (themeId == "custom") {
                            ColorPickerRow(
                                label = "Background (Faka Space)",
                                selectedColor = customBg,
                                hexText = customBgHex,
                                onHexChange = { raw ->
                                    customBgHex = raw
                                    parseHexColor(raw)?.let { customBg = it }
                                },
                                onSelectSwatch = { c ->
                                    customBg = c
                                    customBgHex = colorToHex(c)
                                }
                            )
                            ColorPickerRow(
                                label = "Panel / Card",
                                selectedColor = customPanel,
                                hexText = customPanelHex,
                                onHexChange = { raw ->
                                    customPanelHex = raw
                                    parseHexColor(raw)?.let { customPanel = it }
                                },
                                onSelectSwatch = { c ->
                                    customPanel = c
                                    customPanelHex = colorToHex(c)
                                }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Button(onClick = {
                                prefs.edit()
                                    .putFloat("max_steer", maxSteerDeg)
                                    .putLong("tx_delay", txDelayMs)
                                    .putBoolean("auto_center", autoCenter)
                                    .putString("theme_id", themeId)
                                    .putLong("custom_bg", customBg.value.toLong())
                                    .putLong("custom_panel", customPanel.value.toLong())
                                    .apply()
                                showSettings = false
                            }) {
                                Text("SAVE")
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun ColorPickerRow(
        label: String,
        selectedColor: Color,
        hexText: String,
        onHexChange: (String) -> Unit,
        onSelectSwatch: (Color) -> Unit
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(label, fontSize = 14.sp)
                OutlinedTextField(
                    value = hexText,
                    onValueChange = onHexChange,
                    singleLine = true,
                    modifier = Modifier.width(130.dp),
                    label = { Text("HEX") }
                )
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                COLOR_SWATCHES.forEach { swatch ->
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .border(
                                width = if (swatch == selectedColor) 2.5.dp else 1.dp,
                                color = if (swatch == selectedColor) Color.White else Color.Gray,
                                shape = CircleShape
                            )
                            .clickable { onSelectSwatch(swatch) }
                    )
                }
            }
        }
    }

    private fun ensurePermissionsAndPickDevice() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )
        } else {
            listOf(Manifest.permission.BLUETOOTH)
        }.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            openPairedDevicePicker()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openPairedDevicePicker() {
        val manager = getSystemService(BluetoothManager::class.java)
        val adapter: BluetoothAdapter? = manager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            statusState = "BT Off"
            return
        }

        val bonded = adapter.bondedDevices.orEmpty()
            .map { dev ->
                PairedBtItem(
                    name = dev.name ?: "Unknown Device",
                    address = dev.address,
                    device = dev
                )
            }
            .sortedByDescending { it.name == TARGET_DEVICE_NAME }

        pairedDevices = bonded
        showDevicePicker = true
    }

    @SuppressLint("MissingPermission")
    private fun connectToDevice(device: BluetoothDevice) {
        val deviceLabel = device.name ?: device.address
        scope.launch {
            withContext(Dispatchers.Main) {
                statusState = "Connecting..."
                connectedDeviceName = deviceLabel
                connectedState = false
            }
            try {
                disconnect()
                val manager = getSystemService(BluetoothManager::class.java)
                val adapter = manager?.adapter
                val btSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                adapter?.cancelDiscovery()
                btSocket.connect()

                socket = btSocket
                outputStream = btSocket.outputStream

                withContext(Dispatchers.Main) {
                    connectedState = true
                    statusState = "Connected"
                }
            } catch (_: Exception) {
                disconnect()
                withContext(Dispatchers.Main) {
                    connectedState = false
                    connectedDeviceName = null
                    statusState = "Connect Failed"
                }
            }
        }
    }

    private fun sendPacket(packet: String) {
        scope.launch {
            try {
                outputStream?.write(packet.toByteArray(Charsets.US_ASCII))
                outputStream?.flush()
            } catch (_: Exception) {
                disconnect()
                withContext(Dispatchers.Main) {
                    connectedState = false
                    connectedDeviceName = null
                    statusState = "Disconnected"
                }
            }
        }
    }

    private fun disconnect() {
        try { outputStream?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        outputStream = null
        socket = null
    }

    override fun onDestroy() {
        sendPacket("S")
        disconnect()
        scope.cancel()
        super.onDestroy()
    }
}

private fun colorToHex(color: Color): String {
    val r = (color.red * 255f).roundToInt().coerceIn(0, 255)
    val g = (color.green * 255f).roundToInt().coerceIn(0, 255)
    val b = (color.blue * 255f).roundToInt().coerceIn(0, 255)
    return String.format("#%02X%02X%02X", r, g, b)
}

private fun parseHexColor(raw: String): Color? {
    val cleaned = raw.trim().removePrefix("#")
    if (cleaned.length != 6) return null
    return try {
        val rgb = cleaned.toLong(16)
        Color(0xFF000000 or rgb)
    } catch (_: Exception) {
        null
    }
}

private fun buildPacket(throttle: Float, steeringDeg: Float, maxSteerDeg: Float): String {
    val tMag = (abs(throttle) * 99f).roundToInt().coerceIn(0, 99)
    val denom = maxSteerDeg.coerceAtLeast(1f)
    val sMag = ((abs(steeringDeg) / denom) * 99f).roundToInt().coerceIn(0, 99)
    if (tMag == 0 && sMag == 0) return "S"

    val dirFB = if (throttle >= 0f) 'F' else 'B'
    val dirLR = if (steeringDeg >= 0f) 'R' else 'L'
    return "$dirFB${tMag.toString().padStart(2, '0')}$dirLR${sMag.toString().padStart(2, '0')}"
}

@Composable
private fun AlwaysMetalThrottleSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    panelColor: Color,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val shape = RoundedCornerShape(16.dp)
    val steelKnobBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFF8FAFC),
            Color(0xFF94A3B8),
            Color(0xFF475569),
            Color(0xFFE2E8F0),
            Color(0xFF64748B)
        )
    )
    val steelTrackBrush = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF334155),
            Color(0xFFCBD5E1),
            Color(0xFF1E293B)
        )
    )

    BoxWithConstraints(
        modifier = modifier
            .clip(shape)
            .background(panelColor)
            .border(1.dp, Color(0xFF94A3B8).copy(alpha = 0.55f), shape)
            .padding(12.dp)
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val norm = 1f - (change.position.y / h) * 2f
                    onValueChange(norm.coerceIn(-1f, 1f))
                }
            }
    ) {
        val trackHeightPx = with(density) { maxHeight.toPx() }
        val knobY = ((1f - value) / 2f) * trackHeightPx

        Box(
            modifier = Modifier
                .width(12.dp)
                .fillMaxHeight()
                .align(Alignment.Center)
                .clip(RoundedCornerShape(6.dp))
                .background(steelTrackBrush)
        )
        Box(
            modifier = Modifier
                .offset(y = with(density) { (knobY - 24.dp.toPx()).toDp() })
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(steelKnobBrush)
                .border(1.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "${(value * 100).roundToInt()}%",
                color = Color(0xFF0F172A),
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
private fun AlwaysMetalSteeringWheel(
    angleDeg: Float,
    maxAngleDeg: Float,
    autoCenter: Boolean,
    onAngleChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var isDragging by remember { mutableStateOf(false) }
    val latestAngle by rememberUpdatedState(angleDeg)
    val latestOnChange by rememberUpdatedState(onAngleChange)

    LaunchedEffect(isDragging, autoCenter) {
        if (!isDragging && autoCenter) {
            while (abs(latestAngle) > 0.8f) {
                latestOnChange(latestAngle * 0.72f)
                delay(16L)
            }
            latestOnChange(0f)
        }
    }

    Canvas(
        modifier = modifier
            .pointerInput(maxAngleDeg) {
                var lastTouchAngleDeg: Float? = null
                detectDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val rad = atan2(offset.y - center.y, offset.x - center.x)
                        lastTouchAngleDeg = Math.toDegrees(rad.toDouble()).toFloat()
                    },
                    onDragEnd = {
                        lastTouchAngleDeg = null
                        isDragging = false
                    },
                    onDragCancel = {
                        lastTouchAngleDeg = null
                        isDragging = false
                    }
                ) { change, _ ->
                    change.consume()
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val rad = atan2(change.position.y - center.y, change.position.x - center.x)
                    val currentDeg = Math.toDegrees(rad.toDouble()).toFloat()

                    val prevDeg = lastTouchAngleDeg
                    if (prevDeg != null) {
                        var delta = currentDeg - prevDeg
                        if (delta > 180f) delta -= 360f
                        if (delta < -180f) delta += 360f
                        latestOnChange((latestAngle + delta).coerceIn(-maxAngleDeg, maxAngleDeg))
                    }
                    lastTouchAngleDeg = currentDeg
                }
            }
    ) {
        val radius = size.minDimension / 2f - 18f
        val center = Offset(size.width / 2f, size.height / 2f)
        val angleRad = angleDeg * (PI / 180.0)

        val chromeRingBrush = Brush.sweepGradient(
            colors = listOf(
                Color(0xFFF8FAFC),
                Color(0xFF94A3B8),
                Color(0xFF334155),
                Color(0xFFE2E8F0),
                Color(0xFF64748B),
                Color(0xFFF8FAFC)
            ),
            center = center
        )

        drawCircle(
            brush = chromeRingBrush,
            radius = radius,
            center = center,
            style = Stroke(width = 20f)
        )

        val spokeEnd = Offset(
            x = center.x + (radius * cos(angleRad - PI / 2)).toFloat(),
            y = center.y + (radius * sin(angleRad - PI / 2)).toFloat()
        )
        drawLine(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFFF8FAFC), Color(0xFF64748B)),
                start = center,
                end = spokeEnd
            ),
            start = center,
            end = spokeEnd,
            strokeWidth = 14f,
            cap = StrokeCap.Round
        )

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFF8FAFC), Color(0xFF475569)),
                center = center,
                radius = 18f
            ),
            radius = 14f,
            center = center
        )
    }
}
