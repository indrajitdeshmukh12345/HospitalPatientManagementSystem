package com.clinic.records.data

import java.time.LocalDate
import java.time.Period

/** Patients give an age, not a birth date, so an approximate birth date is stored and the age stays current. */
object Age {
    fun birthEpochDay(years: Int, months: Int, today: LocalDate = LocalDate.now()): Long =
        today.minusYears(years.toLong()).minusMonths(months.toLong()).toEpochDay()

    fun yearsAndMonths(birthEpochDay: Long, today: LocalDate = LocalDate.now()): Pair<Int, Int> {
        val p = Period.between(LocalDate.ofEpochDay(birthEpochDay), today)
        return maxOf(p.years, 0) to maxOf(p.months, 0)
    }

    fun label(birthEpochDay: Long?, today: LocalDate = LocalDate.now()): String {
        if (birthEpochDay == null) return "age not recorded"
        val (years, months) = yearsAndMonths(birthEpochDay, today)
        return when {
            years >= 5 -> "$years"
            years >= 1 -> if (months == 0) "$years" else "$years y $months m"
            else -> "$months months"
        }
    }
}
