package com.attitude2006.obd

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.attitude2006.obd.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var elmClient: Elm327Client
    private val adapter = PidAdapter()
    private var pollingJob: Job? = null

    private val pidSequence = listOf(
        "010C", "010D", "0105", "0104", "0111", "010B",
        "010F", "0110", "0106", "0107", "010E", "0114"
    )

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.all { it }) {
            connectToScanner()
        } else {
            Toast.makeText(this, "Se requieren permisos Bluetooth para conectar al OBDII", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val btManager = getSystemService(BluetoothManager::class.java)
        elmClient = Elm327Client(btManager?.adapter)

        binding.rvTelemetry.layoutManager = LinearLayoutManager(this)
        binding.rvTelemetry.adapter = adapter

        binding.btnConnect.setOnClickListener {
            if (elmClient.isConnected()) {
                disconnectScanner()
            } else {
                ensurePermissionsAndConnect()
            }
        }

        binding.btnReadDtc.setOnClickListener {
            if (!elmClient.isConnected()) {
                Toast.makeText(this, "Conecta primero al escáner OBDII", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            readDiagnostics()
        }

        binding.btnClearDtc.setOnClickListener {
            if (!elmClient.isConnected()) {
                Toast.makeText(this, "Conecta primero al escáner OBDII", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AlertDialog.Builder(this)
                .setTitle("Borrar códigos DTC")
                .setMessage("¿Deseas borrar los códigos de falla y datos congelados de la ECU?")
                .setPositiveButton("Borrar") { _, _ -> clearDiagnostics() }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun ensurePermissionsAndConnect() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )
        } else {
            listOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN
            )
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            connectToScanner()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun connectToScanner() {
        val device = elmClient.findTargetDevice("OBDII")
        if (device == null) {
            binding.tvStatus.text = "Estado: Empareja tu escáner 'OBDII' en ajustes Bluetooth"
            return
        }

        binding.tvStatus.text = "Estado: Conectando a ${device.name ?: "OBDII"}..."
        lifecycleScope.launch {
            val res = elmClient.connect(device)
            res.onSuccess { proto ->
                binding.tvStatus.text = "Estado: Conectado | Protocolo: $proto"
                binding.btnConnect.text = "Desconectar"
                startPolling()
            }.onFailure { err ->
                binding.tvStatus.text = "Estado: Error (${err.message ?: "fallo conexión"})"
            }
        }
    }

    private fun disconnectScanner() {
        pollingJob?.cancel()
        pollingJob = null
        elmClient.disconnect()
        binding.btnConnect.text = "Conectar"
        binding.tvStatus.text = "Estado: Desconectado | Protocolo: --"
        binding.tvFuel.text = "Consumo: -- L/h | -- L/100km"
        binding.tvAlerts.text = "Alertas: Sin alertas activas"
    }

    private fun startPolling() {
        pollingJob?.cancel()
        pollingJob = lifecycleScope.launch {
            while (isActive && elmClient.isConnected()) {
                val readings = mutableListOf<PidReading>()
                val voltageRaw = elmClient.sendCommand("ATRV", delayMs = 120)
                val voltageReading = ObdProtocolParser.parseVoltage(voltageRaw)
                readings.add(voltageReading)

                for (pid in pidSequence) {
                    if (!isActive || !elmClient.isConnected()) break
                    val raw = elmClient.sendCommand(pid, delayMs = 130)
                    readings.add(ObdProtocolParser.parsePid(pid, raw))
                }

                val mapVal = readings.find { it.code == "010B" }?.numericValue
                val mafVal = readings.find { it.code == "0110" }?.numericValue
                val iatVal = readings.find { it.code == "010F" }?.numericValue
                val rpmVal = readings.find { it.code == "010C" }?.numericValue
                val spdVal = readings.find { it.code == "010D" }?.numericValue

                val (lph, lp100) = ObdProtocolParser.calculateFuel(mafVal, mapVal, iatVal, rpmVal, spdVal)
                val fuelSource = if (mafVal != null && mafVal > 0.0) "MAF" else "MAP est."
                val lphStr = lph?.let { String.format("%.2f L/h", it) } ?: "-- L/h"
                val lp100Str = lp100?.let { String.format("%.1f L/100km", it) } ?: "-- L/100km"
                binding.tvFuel.text = "Consumo ($fuelSource): $lphStr | $lp100Str"

                val warnings = readings.mapNotNull { it.warning }
                val noResp = readings.filter { it.noResponse && it.code != "0110" }.map { it.code }
                val alertParts = mutableListOf<String>()
                if (warnings.isNotEmpty()) alertParts.add("Rango: ${warnings.joinToString(", ")}")
                if (noResp.isNotEmpty()) alertParts.add("Sin resp: ${noResp.joinToString(", ")}")
                binding.tvAlerts.text = if (alertParts.isEmpty()) {
                    "Alertas: Sin alertas activas"
                } else {
                    "Alertas: ${alertParts.joinToString(" | ")}"
                }

                adapter.submitList(readings)
                delay(250)
            }
        }
    }

    private fun readDiagnostics() {
        pollingJob?.cancel()
        lifecycleScope.launch {
            val storedRaw = elmClient.sendCommand("03", delayMs = 300)
            val pendingRaw = elmClient.sendCommand("07", delayMs = 300)
            val permanentRaw = elmClient.sendCommand("0A", delayMs = 300)
            val freezeRaw = elmClient.sendCommand("020200", delayMs = 300)

            val stored = ObdProtocolParser.parseDtcs(storedRaw, '3')
            val pending = ObdProtocolParser.parseDtcs(pendingRaw, '7')
            val permanent = ObdProtocolParser.parseDtcs(permanentRaw, 'A')

            val msg = buildString {
                appendLine("DTC Almacenados: ${if (stored.isEmpty()) "Ninguno" else stored.joinToString(", ")}")
                appendLine("DTC Pendientes: ${if (pending.isEmpty()) "Ninguno" else pending.joinToString(", ")}")
                appendLine("DTC Permanentes: ${if (permanent.isEmpty()) "Ninguno" else permanent.joinToString(", ")}")
                appendLine("Freeze Frame (020200): ${freezeRaw.ifBlank { "Sin datos" }}")
            }

            AlertDialog.Builder(this@MainActivity)
                .setTitle("Diagnóstico OBD-II")
                .setMessage(msg)
                .setPositiveButton("Aceptar", null)
                .show()

            if (elmClient.isConnected()) startPolling()
        }
    }

    private fun clearDiagnostics() {
        pollingJob?.cancel()
        lifecycleScope.launch {
            val res = elmClient.sendCommand("04", delayMs = 500)
            Toast.makeText(
                this@MainActivity,
                "Comando 04 enviado: ${res.trim().ifEmpty { "OK" }}",
                Toast.LENGTH_LONG
            ).show()
            if (elmClient.isConnected()) startPolling()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        pollingJob?.cancel()
        elmClient.disconnect()
    }
}
