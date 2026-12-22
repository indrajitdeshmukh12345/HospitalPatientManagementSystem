package com.clinic.records.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }

/**
 * Everything the doctor writes for one visit.
 *
 * It is stored as JSON in a single column, so sections can be added to the form without a database
 * migration. Give every new field a default value, and never reuse a removed field's name.
 */
@Serializable
data class VisitContent(
    val complaint: String = "",
    val vitals: Vitals = Vitals(),
    val diagnosis: String = "",
    val medicines: List<Prescription> = emptyList(),
    val notes: String = "",
    val followUpEpochDay: Long? = null,
) {
    val isBlank: Boolean get() = this == VisitContent()

    fun toJson(): String = AppJson.encodeToString(serializer(), this)

    companion object {
        fun fromJson(json: String): VisitContent = AppJson.decodeFromString(serializer(), json)
    }
}

/** Kept as typed, so a half-finished value survives in a draft. */
@Serializable
data class Vitals(
    val systolic: String = "",
    val diastolic: String = "",
    val pulse: String = "",
    val temperatureF: String = "",
    val weightKg: String = "",
    val spo2: String = "",
)

@Serializable
data class Prescription(
    val name: String,
    val strength: String = "",
    val frequency: String = "",
    val days: Int? = null,
    val instructions: String = "",
    /** False for medicines copied from an earlier visit, until the doctor taps to confirm them. */
    val confirmed: Boolean = true,
) {
    val gaps: List<String>
        get() = buildList {
            if (strength.isBlank()) add("strength")
            if (frequency.isBlank()) add("how often")
            if (days == null) add("days")
        }
}

object Frequencies {
    val all = listOf("Once a day", "Twice a day", "3 times a day", "4 times a day", "At bedtime", "When needed")
}
