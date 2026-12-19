package com.example.homecontrol

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

// The standard "Serial Port Profile" id. HC-05 modules use it by default.
private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

data class PairedDevice(val name: String, val address: String)

class HomeViewModel(app: Application) : AndroidViewModel(app) {

    // ---------- State the screen shows (Compose redraws when these change) ----------
    var connected by mutableStateOf(false)
        private set
    var status by mutableStateOf("Not connected")
        private set
    var lampOn by mutableStateOf(false)
        private set
    var plugOn by mutableStateOf(false)
        private set
    var doorOpen by mutableStateOf<Boolean?>(null)   // null = unknown yet
        private set
    var temperature by mutableStateOf("--")
        private set
    var alarm by mutableStateOf(false)
        private set
    var limitConfirmed by mutableStateOf<String?>(null)
        private set
    var motorOpen by mutableStateOf<Boolean?>(null)   // servo target: true = open, null = unknown
        private set
    var autoClose by mutableStateOf(false)
        private set
    var doorStuck by mutableStateOf(false)            // servo moved but the door did not follow
        private set
    var notice by mutableStateOf<String?>(null)       // one-shot message (shown as a toast)
        private set
    val doorLog = mutableStateListOf<String>()        // door + motor history, newest first

    // ---------- Internals ----------
    private var socket: BluetoothSocket? = null
    private var output: OutputStream? = null
    private var appMotorPending = false  // true after the user pressed Open/Close in the app
    private val prefs = app.getSharedPreferences("home", 0)
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    init {
        // Door log must be SAVED: reload it when the app starts.
        prefs.getString("doorlog", "")
            ?.split("\n")?.filter { it.isNotBlank() }
            ?.let { doorLog.addAll(it) }
    }

    fun showStatus(text: String) { status = text }

    // ---------- Paired devices (pair the HC-05 in Android Settings first) ----------
    @SuppressLint("MissingPermission") // the screen asks for BLUETOOTH_CONNECT before calling this
    fun pairedDevices(): List<PairedDevice> {
        val adapter: BluetoothAdapter? =
            getApplication<Application>().getSystemService(BluetoothManager::class.java)?.adapter
        return adapter?.bondedDevices?.map { PairedDevice(it.name ?: "Unknown", it.address) }
            ?: emptyList()
    }

    // ---------- Connect ----------
    @SuppressLint("MissingPermission")
    fun connect(address: String) {
        if (connected) return
        val adapter =
            getApplication<Application>().getSystemService(BluetoothManager::class.java)?.adapter
                ?: run { status = "No Bluetooth on this phone"; return }
        status = "Connecting..."

        // connect() blocks, so it must NOT run on the UI thread.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val device = adapter.getRemoteDevice(address)
                val s = device.createRfcommSocketToServiceRecord(SPP_UUID)
                s.connect()
                socket = s
                output = s.outputStream
                withContext(Dispatchers.Main) {
                    connected = true
                    status = "Connected to ${device.name}"
                }
                writeLine("STATUS?")           // ask the board for the current state

                // Reader loop: one line at a time (the protocol ends every line with \n)
                val reader = BufferedReader(InputStreamReader(s.inputStream))
                while (true) {
                    val line = reader.readLine() ?: break
                    withContext(Dispatchers.Main) { handleLine(line) }
                }
            } catch (e: IOException) {
                withContext(Dispatchers.Main) { status = "Connection failed: ${e.message}" }
            } finally {
                closeSocket()
                withContext(Dispatchers.Main) {
                    connected = false
                    doorOpen = null      // unknown while disconnected, so no fake log entries later
                    motorOpen = null
                    if (!status.startsWith("Connection failed")) status = "Disconnected"
                }
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch(Dispatchers.IO) { closeSocket() }
    }

    private fun closeSocket() {
        try { socket?.close() } catch (e: IOException) {}
        socket = null
        output = null
    }

    // ---------- Sending commands ----------
    private fun writeLine(text: String) {
        try {
            output?.write((text + "\n").toByteArray())
            output?.flush()
        } catch (e: IOException) { /* reader loop will notice the drop */ }
    }

    private fun send(text: String) {
        viewModelScope.launch(Dispatchers.IO) { writeLine(text) }
    }

    // We do NOT flip the switch here. We wait for the board's ACK, so the screen
    // always shows what the board really did.
    fun setLamp(on: Boolean) = send("LAMP:${if (on) 1 else 0}")
    fun setPlug(on: Boolean) = send("PLUG:${if (on) 1 else 0}")

    // Same rule as the lamp: the screen changes only when the board confirms.
    fun setMotor(open: Boolean) {
        appMotorPending = true
        send("DOORMOTOR:${if (open) 1 else 0}")
    }
    fun toggleMotor() = setMotor(motorOpen != true)
    fun sendAutoClose(on: Boolean) = send("AUTOCLOSE:${if (on) 1 else 0}")

    fun clearNotice() { notice = null }
    fun dismissDoorStuck() { doorStuck = false }

    fun setLimit(text: String) {
        val n = text.trim().toIntOrNull()
        if (n == null) { status = "Limit must be a whole number"; return }
        send("LIMIT:$n")
    }

    fun requestStatus() = send("STATUS?")

    // ---------- Receiving: turn text lines into state ----------
    private fun handleLine(raw: String) {
        val line = raw.trim()
        if (line.isEmpty()) return
        // "ACK:LAMP:1" repeats the command; treat it like "LAMP:1"
        apply(if (line.startsWith("ACK:")) line.removePrefix("ACK:") else line)
    }

    private fun apply(msg: String) {
        val parts = msg.split(":", limit = 2)
        if (parts.size < 2) return
        val value = parts[1].trim()
        when (parts[0].trim().uppercase()) {
            "TEMP"  -> temperature = value
            "ALARM" -> {
                val now = (value == "1")
                if (now && !alarm) {
                    Notifier.beep()
                    Notifier.alert(getApplication(), 2, "Temperature alert",
                        "Temperature is above the limit")
                }
                alarm = now
            }
            "LAMP"  -> lampOn = (value == "1")
            "PLUG"  -> plugOn = (value == "1")
            "LIMIT" -> limitConfirmed = value
            "AUTOCLOSE" -> autoClose = (value == "1")
            "DOORMOTOR" -> {
                val now = (value == "1")
                val before = motorOpen
                motorOpen = now
                // Log real changes only. "(app)" if the user asked for it, else the board did it.
                if (before != null && before != now) {
                    val who = if (appMotorPending) "app" else "auto"
                    addLog(if (now) "Motor OPEN ($who)" else "Motor CLOSE ($who)")
                }
                if (appMotorPending || before != now) doorStuck = false   // a new move clears the fault
                appMotorPending = false
            }
            "ERR" -> {
                appMotorPending = false
                when (value.uppercase()) {
                    "DOOR_STUCK" -> {
                        doorStuck = true
                        notice = "The door did not move"
                        addLog("DOOR STUCK (servo moved, door did not follow)")
                        Notifier.alert(getApplication(), 1, "Door did not move",
                            "Check that nothing blocks the door")
                    }
                    else -> notice = "Board error: $value"
                }
            }
            "DOOR"  -> {
                val nowOpen = value.equals("OPEN", ignoreCase = true)
                val before = doorOpen
                doorOpen = nowOpen
                // Log only real changes (so a STATUS? reply does not create fake entries).
                if (before != null && before != nowOpen) addLog(if (nowOpen) "Door OPENED" else "Door CLOSED")
                if (nowOpen == (motorOpen == true)) doorStuck = false     // the door followed the servo
            }
        }
    }

    private fun addLog(event: String) {
        // The phone's clock stamps the event (the board has no clock).
        doorLog.add(0, "${timeFormat.format(Date())}  -  $event")
        while (doorLog.size > 200) doorLog.removeAt(doorLog.lastIndex)
        prefs.edit().putString("doorlog", doorLog.joinToString("\n")).apply()
    }

    fun clearDoorLog() {
        doorLog.clear()
        prefs.edit().remove("doorlog").apply()
    }

    override fun onCleared() {
        closeSocket()
        super.onCleared()
    }
}
