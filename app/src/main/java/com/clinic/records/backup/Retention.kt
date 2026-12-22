package com.clinic.records.backup

import java.time.LocalDate
import java.time.YearMonth

data class RemoteBackup(val id: String, val name: String, val date: LocalDate, val createdAt: Long, val size: Long)

object Retention {
    /** Keeps the newest file of each of the last 14 backup days and of each of the last 12 months. */
    fun toDelete(files: List<RemoteBackup>): List<RemoteBackup> {
        val newestFirst = files.sortedByDescending { it.createdAt }
        val daily = newestFirst.distinctBy { it.date }.take(14)
        val monthly = newestFirst.distinctBy { YearMonth.from(it.date) }.take(12)
        val keep = (daily + monthly).map { it.id }.toSet()
        return newestFirst.filterNot { it.id in keep }
    }
}
