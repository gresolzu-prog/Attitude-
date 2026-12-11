package com.attitude2006.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

class Elm327Client(private val bluetoothAdapter: BluetoothAdapter?) {

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val ioMutex = Mutex()

    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    var detectedProtocol: String = "Auto"
        private set

    fun isConnected(): Boolean = socket?.isConnected == true

    @SuppressLint("MissingPermission")
    fun findTargetDevice(preferredName: String = "OBDII"): BluetoothDevice? {
        val paired = bluetoothAdapter?.bondedDevices ?: return null
        return paired.firstOrNull { it.name?.equals(preferredName, ignoreCase = true) == true }
            ?: paired.firstOrNull {
                val n = it.name?.uppercase() ?: ""
                n.contains("OBD") || n.contains("ELM") || n.contains("V-LINK") || n.contains("CAR")
            }
            ?: paired.firstOrNull()
    }

    @SuppressLint("MissingPermission")
    suspend fun connect(device: BluetoothDevice): Result<String> = withContext(Dispatchers.IO) {
        disconnect()
        try {
            bluetoothAdapter?.cancelDiscovery()
            val sock = device.createRfcommSocketToServiceRecord(sppUuid)
            sock.connect()
            socket = sock
            input = sock.inputStream
            output = sock.outputStream

            sendCommandInternal("ATZ", delayMs = 800)
            sendCommandInternal("ATE0")
            sendCommandInternal("ATL0")
            sendCommandInternal("ATS0")
            sendCommandInternal("ATH0")
            sendCommandInternal("ATST32")
            sendCommandInternal("ATSP0")

            val probe = sendCommandInternal("0100", delayMs = 600)
            if (probe.uppercase().contains("NO DATA") || probe.uppercase().contains("UNABLE")) {
                sendCommandInternal("ATSP5", delayMs = 400)
                val probeKwp = sendCommandInternal("0100", delayMs = 700)
                if (probeKwp.uppercase().contains("NO DATA") || probeKwp.uppercase().contains("UNABLE")) {
                    sendCommandInternal("ATSP3", delayMs = 400)
                    sendCommandInternal("0100", delayMs = 700)
                }
            }

            val protoRaw = sendCommandInternal("ATDPN")
            detectedProtocol = protoRaw.replace(">", "").trim().ifEmpty { "Auto" }
            Result.success(detectedProtocol)
        } catch (e: Exception) {
            disconnect()
            Result.failure(e)
        }
    }

    suspend fun sendCommand(cmd: String, delayMs: Long = 180): String = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            sendCommandInternal(cmd, delayMs)
        }
    }

    private fun sendCommandInternal(cmd: String, delayMs: Long = 180): String {
        val out = output ?: return "NO DATA"
        val inp = input ?: return "NO DATA"

        while (inp.available() > 0) {
            inp.read()
        }

        out.write("${cmd.trim()}\r".toByteArray(Charsets.US_ASCII))
        out.flush()
        Thread.sleep(delayMs)

        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + 2500L
        val buffer = ByteArray(256)

        while (System.currentTimeMillis() < deadline) {
            if (inp.available() > 0) {
                val readCount = inp.read(buffer)
                if (readCount > 0) {
                    val chunk = String(buffer, 0, readCount, Charsets.US_ASCII)
                    sb.append(chunk)
                    if (chunk.contains(">")) break
                }
            } else {
                Thread.sleep(25)
            }
        }
        return sb.toString().replace("\r", "\n").trim()
    }

    fun disconnect() {
        try { input?.close() } catch (_: Exception) {}
        try { output?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        input = null
        output = null
        socket = null
    }
}
