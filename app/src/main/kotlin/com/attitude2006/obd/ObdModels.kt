package com.attitude2006.obd

data class PidReading(
    val code: String,
    val name: String,
    val valueText: String,
    val numericValue: Double? = null,
    val warning: String? = null,
    val noResponse: Boolean = false
)

data class DiagnosticReport(
    val storedDtcs: List<String>,
    val pendingDtcs: List<String>,
    val permanentDtcs: List<String>,
    val freezeFrameSummary: String
)
