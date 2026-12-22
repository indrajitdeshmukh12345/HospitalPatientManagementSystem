package com.clinic.records.data

/** What the review screen shows before a visit is saved. [blocking] items stop the save. */
data class VisitCheck(val blocking: List<String>, val warnings: List<String>)

object VisitRules {
    fun check(visit: VisitContent): VisitCheck {
        val blocking = buildList {
            if (visit.complaint.isBlank()) add("Complaint is empty.")
            visit.medicines.filterNot { it.confirmed }.forEach {
                add("${it.name} was copied from an earlier visit. Confirm or remove it.")
            }
        }
        val warnings = buildList {
            visit.medicines.filter { it.gaps.isNotEmpty() }.forEach {
                add("${it.name}: ${it.gaps.joinToString(", ")} not filled in.")
            }
            visit.medicines.groupBy { it.name.trim().lowercase() }.values
                .filter { it.size > 1 }
                .forEach { add("${it.first().name} is listed ${it.size} times.") }
            addAll(vitalWarnings(visit.vitals))
        }
        return VisitCheck(blocking, warnings)
    }

    /** Catches typing slips only. These are wide input limits, not clinical ranges. */
    private fun vitalWarnings(v: Vitals): List<String> = buildList {
        fun range(label: String, value: String, limits: ClosedFloatingPointRange<Double>) {
            if (value.isBlank()) return
            val number = value.toDoubleOrNull()
            if (number == null || number !in limits) add("$label \"$value\" looks like a typing mistake.")
        }
        range("Upper BP", v.systolic, 50.0..300.0)
        range("Lower BP", v.diastolic, 20.0..200.0)
        range("Pulse", v.pulse, 20.0..300.0)
        range("Temperature", v.temperatureF, 85.0..113.0)
        range("Weight", v.weightKg, 0.4..400.0)
        range("SpO2", v.spo2, 30.0..100.0)
        if (v.systolic.isBlank() != v.diastolic.isBlank()) add("Only one BP number is filled in.")
        val upper = v.systolic.toDoubleOrNull()
        val lower = v.diastolic.toDoubleOrNull()
        if (upper != null && lower != null && lower >= upper) add("Lower BP is not below upper BP.")
    }
}
