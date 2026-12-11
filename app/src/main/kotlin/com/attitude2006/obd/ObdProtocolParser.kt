package com.attitude2006.obd

object ObdProtocolParser {

    fun cleanHexBytes(raw: String): List<Int> {
        val normalized = raw.uppercase()
            .replace(">", " ")
            .replace("SEARCHING...", " ")
            .replace("BUS INIT:", " ")
            .replace("OK", " ")
            .replace("NO DATA", " ")
            .replace("ERROR", " ")
            .replace("?", " ")
            .replace(Regex("[^0-9A-F]"), " ")
            .trim()
        if (normalized.isEmpty()) return emptyList()
        return normalized.split(Regex("\\s+"))
            .filter { it.length == 2 }
            .mapNotNull { it.toIntOrNull(16) }
    }

    fun parsePid(pid: String, rawResponse: String): PidReading {
        val upper = rawResponse.uppercase()
        if (upper.contains("NO DATA") || upper.contains("ERROR") || upper.contains("UNABLE")) {
            return PidReading(
                code = pid,
                name = pidName(pid),
                valueText = "Sin respuesta",
                noResponse = true
            )
        }
        val bytes = cleanHexBytes(rawResponse)
        val idx = bytes.indexOf(0x41)
        val data = if (idx >= 0 && idx + 2 < bytes.size) {
            bytes.subList(idx + 2, bytes.size)
        } else if (bytes.size >= 2) {
            bytes.drop(2)
        } else {
            emptyList()
        }

        if (data.isEmpty()) {
            return PidReading(
                code = pid,
                name = pidName(pid),
                valueText = "--",
                noResponse = true
            )
        }

        return when (pid.uppercase()) {
            "0104" -> {
                val load = (data[0] * 100.0) / 255.0
                PidReading("0104", "Carga Calculada", String.format("%.1f %%", load), load)
            }
            "0105" -> {
                val temp = data[0] - 40.0
                val warn = when {
                    temp >= 105.0 -> "TEMP ALTA (${String.format("%.0f", temp)}°C)"
                    temp < 65.0 -> "TEMP BAJA (${String.format("%.0f", temp)}°C)"
                    else -> null
                }
                PidReading("0105", "Temp. Refrigerante", String.format("%.0f °C", temp), temp, warn)
            }
            "0106" -> {
                val stft = ((data[0] - 128) * 100.0) / 128.0
                val warn = if (kotlin.math.abs(stft) > 15.0) "STFT fuera rango" else null
                PidReading("0106", "Fuel Trim Corto (STFT)", String.format("%+.1f %%", stft), stft, warn)
            }
            "0107" -> {
                val ltft = ((data[0] - 128) * 100.0) / 128.0
                val warn = if (kotlin.math.abs(ltft) > 15.0) "LTFT fuera rango" else null
                PidReading("0107", "Fuel Trim Largo (LTFT)", String.format("%+.1f %%", ltft), ltft, warn)
            }
            "010B" -> {
                val mapKpa = data[0].toDouble()
                PidReading("010B", "Presión Múltiple (MAP)", String.format("%.0f kPa", mapKpa), mapKpa)
            }
            "010C" -> {
                if (data.size < 2) return PidReading("010C", "RPM Motor", "--", noResponse = true)
                val rpm = ((data[0] * 256) + data[1]) / 4.0
                val warn = if (rpm > 6500.0) "RPM elevadas" else null
                PidReading("010C", "RPM Motor", String.format("%.0f RPM", rpm), rpm, warn)
            }
            "010D" -> {
                val kmh = data[0].toDouble()
                PidReading("010D", "Velocidad Vehículo", String.format("%.0f km/h", kmh), kmh)
            }
            "010E" -> {
                val adv = (data[0] / 2.0) - 64.0
                PidReading("010E", "Avance Encendido", String.format("%+.1f °", adv), adv)
            }
            "010F" -> {
                val iat = data[0] - 40.0
                PidReading("010F", "Temp. Admisión (IAT)", String.format("%.0f °C", iat), iat)
            }
            "0110" -> {
                if (data.size < 2) return PidReading("0110", "Flujo Aire (MAF)", "N/A (MAP)", noResponse = true)
                val maf = ((data[0] * 256) + data[1]) / 100.0
                PidReading("0110", "Flujo Aire (MAF)", String.format("%.2f g/s", maf), maf)
            }
            "0111" -> {
                val tps = (data[0] * 100.0) / 255.0
                PidReading("0111", "Posición TPS", String.format("%.1f %%", tps), tps)
            }
            "0114" -> {
                val volts = data[0] / 200.0
                val trim = if (data.size >= 2 && data[1] != 0xFF) ((data[1] - 128) * 100.0) / 128.0 else null
                val txt = if (trim != null) {
                    String.format("%.2f V (%+.1f%%)", volts, trim)
                } else {
                    String.format("%.2f V", volts)
                }
                PidReading("0114", "Sensor O2 B1S1", txt, volts)
            }
            else -> PidReading(pid, pidName(pid), rawResponse.trim())
        }
    }

    fun parseVoltage(raw: String): PidReading {
        val match = Regex("([0-9]+\\.?[0-9]*)").find(raw)
        val v = match?.value?.toDoubleOrNull()
        if (v == null) {
            return PidReading("ATRV", "Voltaje Batería", "Sin respuesta", noResponse = true)
        }
        val warn = when {
            v < 11.8 -> "Voltaje bajo (${String.format("%.1f", v)}V)"
            v > 14.8 -> "Sobrecarga (${String.format("%.1f", v)}V)"
            else -> null
        }
        return PidReading("ATRV", "Voltaje Batería", String.format("%.1f V", v), v, warn)
    }

    fun parseDtcs(raw: String, modePrefix: Char): List<String> {
        val upper = raw.uppercase()
        if (upper.contains("NO DATA") || upper.contains("NODATA")) return emptyList()
        val bytes = cleanHexBytes(raw)
        val dtcCodes = mutableListOf<String>()
        var i = 0
        while (i + 1 < bytes.size) {
            val b1 = bytes[i]
            val b2 = bytes[i + 1]
            if (b1 == 0x00 && b2 == 0x00) {
                i += 2
                continue
            }
            val systemChar = when ((b1 and 0xC0) ushr 6) {
                0 -> 'P'
                1 -> 'C'
                2 -> 'B'
                else -> 'U'
            }
            val d1 = ((b1 and 0x30) ushr 4).toString(16).uppercase()
            val d2 = (b1 and 0x0F).toString(16).uppercase()
            val d3 = ((b2 and 0xF0) ushr 4).toString(16).uppercase()
            val d4 = (b2 and 0x0F).toString(16).uppercase()
            val code = "$systemChar$d1$d2$d3$d4"
            if (code.matches(Regex("[PCBU][0-9A-F]{4}")) && code !in dtcCodes) {
                dtcCodes.add(code)
            }
            i += 2
        }
        return if (modePrefix == '7') dtcCodes.map { "$it (Pend)" } else dtcCodes
    }

    fun calculateFuel(
        mafGs: Double?,
        mapKpa: Double?,
        iatC: Double?,
        rpm: Double?,
        speedKmh: Double?
    ): Pair<Double?, Double?> {
        val fuelDensityGPerL = 745.0
        val afr = 14.7

        val massAirGs: Double? = when {
            mafGs != null && mafGs > 0.0 -> mafGs
            mapKpa != null && rpm != null && rpm > 300.0 -> {
                val tempK = ((iatC ?: 25.0) + 273.15).coerceAtLeast(220.0)
                val displacementL = 1.599
                val ve = 0.80
                val imap = (rpm * mapKpa) / tempK
                imap * displacementL * ve * 0.003466
            }
            else -> null
        }

        if (massAirGs == null || massAirGs <= 0.0) {
            return null to null
        }

        val fuelGramsPerSec = massAirGs / afr
        val litersPerHour = (fuelGramsPerSec * 3600.0) / fuelDensityGPerL
        val litersPer100Km = if (speedKmh != null && speedKmh > 2.0) {
            (litersPerHour / speedKmh) * 100.0
        } else {
            null
        }
        return litersPerHour to litersPer100Km
    }

    private fun pidName(pid: String): String = when (pid.uppercase()) {
        "0104" -> "Carga Calculada"
        "0105" -> "Temp. Refrigerante"
        "0106" -> "STFT Banco 1"
        "0107" -> "LTFT Banco 1"
        "010B" -> "Presión MAP"
        "010C" -> "RPM Motor"
        "010D" -> "Velocidad"
        "010E" -> "Avance Encendido"
        "010F" -> "Temp. Admisión (IAT)"
        "0110" -> "Flujo Aire (MAF)"
        "0111" -> "Posición TPS"
        "0114" -> "Sensor O2 B1S1"
        else -> "PID $pid"
    }
}
