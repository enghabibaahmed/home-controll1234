package com.example.homecontrol

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) { HomeScreen() }
            }
        }
    }
}

@Composable
fun HomeScreen(vm: HomeViewModel = viewModel()) {
    val context = LocalContext.current
    var showPicker by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf(emptyList<PairedDevice>()) }
    var limitText by remember { mutableStateOf("30") }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) { devices = vm.pairedDevices(); showPicker = true }
        else vm.showStatus("Bluetooth permission was denied")
    }

    // Android 13+: ask once for permission to show alarm notifications.
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* if denied, alarms still show inside the app */ }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // One-shot messages from the board (for example "Close the door first").
    LaunchedEffect(vm.notice) {
        vm.notice?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.clearNotice()
        }
    }

    fun openPicker() {
        val needsRuntimePermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        if (needsRuntimePermission) {
            permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            devices = vm.pairedDevices(); showPicker = true
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---- Connection ----
        item {
            Card(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Bluetooth", fontWeight = FontWeight.Bold)
                        Text(vm.status)
                    }
                    if (vm.connected) Button(onClick = { vm.disconnect() }) { Text("Disconnect") }
                    else Button(onClick = { openPicker() }) { Text("Connect") }
                }
            }
        }

        // ---- Door stuck alert ----
        if (vm.doorStuck) {
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Row(
                        Modifier.padding(16.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "The door did not move. Check that nothing blocks it.",
                            Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onError,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(onClick = { vm.dismissDoorStuck() }) {
                            Text("Dismiss", color = MaterialTheme.colorScheme.onError)
                        }
                    }
                }
            }
        }

        // ---- Temperature alert ----
        if (vm.alarm) {
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Text(
                        "ALERT: temperature is above the limit!",
                        Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // ---- Temperature ----
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Room temperature")
                    Text("${vm.temperature} °C", fontSize = 40.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // ---- Lamp and plug ----
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    SwitchRow("Lamp", vm.lampOn, vm.connected) { vm.setLamp(it) }
                    SwitchRow("Power plug", vm.plugOn, vm.connected) { vm.setPlug(it) }
                }
            }
        }

        // ---- Door and door motor ----
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Door (magnetic switch)")
                    Text(
                        when (vm.doorOpen) { true -> "OPEN"; false -> "CLOSED"; null -> "Unknown" },
                        fontSize = 28.sp, fontWeight = FontWeight.Bold
                    )
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Door motor")
                            Text(
                                when (vm.motorOpen) { true -> "OPEN"; false -> "CLOSED"; null -> "Unknown" },
                                fontSize = 24.sp, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Button(
                            onClick = { vm.toggleMotor() },
                            enabled = vm.connected
                        ) { Text(if (vm.motorOpen == true) "Close door" else "Open door") }
                    }
                    SwitchRow("Auto-close (10 s after opening)", vm.autoClose, vm.connected) { vm.sendAutoClose(it) }
                }
            }
        }

        // ---- Temperature limit ----
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Temperature limit (°C)")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = limitText,
                            onValueChange = { limitText = it },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { vm.setLimit(limitText) }, enabled = vm.connected) { Text("Set") }
                    }
                    vm.limitConfirmed?.let { Text("Board confirmed limit: $it °C") }
                }
            }
        }

        // ---- Door log ----
        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Door and motor history", fontWeight = FontWeight.Bold)
                TextButton(onClick = { vm.clearDoorLog() }) { Text("Clear") }
            }
        }
        if (vm.doorLog.isEmpty()) {
            item { Text("No events yet.") }
        } else {
            items(vm.doorLog) { entry -> Text(entry) }
        }
    }

    // ---- Paired device picker ----
    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("Choose your HC-05") },
            text = {
                if (devices.isEmpty()) {
                    Text("No paired devices. Pair the HC-05 in Android Settings > Bluetooth first (PIN 1234 or 0000).")
                } else {
                    Column {
                        devices.forEach { d ->
                            TextButton(onClick = { showPicker = false; vm.connect(d.address) }) {
                                Text("${d.name}\n${d.address}")
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPicker = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 18.sp)
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
