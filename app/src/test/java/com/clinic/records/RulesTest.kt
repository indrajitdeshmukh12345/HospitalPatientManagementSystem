package com.clinic.records

import com.clinic.records.backup.RemoteBackup
import com.clinic.records.backup.Retention
import com.clinic.records.data.Age
import com.clinic.records.data.ClinicRepository
import com.clinic.records.data.Medicine
import com.clinic.records.data.Prescription
import com.clinic.records.data.VisitContent
import com.clinic.records.data.VisitRules
import com.clinic.records.data.Vitals
import com.clinic.records.security.RecoveryKey
import com.clinic.records.ui.togglePick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RulesTest {
    @Test fun `a visit needs a complaint and confirmed medicines`() {
        assertEquals(1, VisitRules.check(VisitContent()).blocking.size)
        val copied = VisitContent("Fever", medicines = listOf(Prescription("Metformin", "500 mg", "Twice a day", 30, confirmed = false)))
        assertTrue(VisitRules.check(copied).blocking.single().contains("Metformin"))
        assertTrue(VisitRules.check(VisitContent("Fever")).let { it.blocking.isEmpty() && it.warnings.isEmpty() })
    }

    @Test fun `gaps, repeats and typing slips are pointed out but do not stop the save`() {
        val c = VisitContent(
            "Fever", Vitals(systolic = "80", diastolic = "120", temperatureF = "996", spo2 = "9."),
            medicines = listOf(Prescription("Paracetamol", "500 mg", "3 times a day", 3), Prescription("paracetamol")),
        )
        val r = VisitRules.check(c)
        assertTrue(r.blocking.isEmpty())
        listOf("strength, how often, days", "listed 2 times", "Temperature", "SpO2", "not below").forEach { w -> assertTrue(w, r.warnings.any { w in it }) }
    }

    @Test fun `age stays current`() {
        val then = LocalDate.of(2024, 1, 15)
        val birth = Age.birthEpochDay(46, 0, then)
        assertEquals("46", Age.label(birth, then))
        assertEquals("48", Age.label(birth, LocalDate.of(2026, 12, 22)))
        assertEquals("8 months", Age.label(Age.birthEpochDay(0, 8, then), then))
        assertEquals("1 y 3 m", Age.label(Age.birthEpochDay(1, 3, then), then))
    }

    @Test fun `recovery key survives handwriting and catches mistakes`() {
        repeat(200) {
            val k = RecoveryKey.generate()
            assertEquals(k, RecoveryKey.parse(k.text))
            assertEquals(k, RecoveryKey.parse(k.text.lowercase().replace("-", " ").replace('0', 'o').replace('1', 'l')))
            val chars = k.text.replace("-", "").toCharArray()
            val at = it % 36
            chars[at] = if (chars[at] == '7') '8' else '7'
            assertNull(RecoveryKey.parse(String(chars)))
        }
        assertNull(RecoveryKey.parse(""))
    }

    @Test fun `old backups are thinned out but recent and monthly ones stay`() {
        val start = LocalDate.of(2026, 12, 22)
        val files = (0 until 500).flatMap { d ->
            (0..1).map { n -> start.minusDays(d.toLong()).let { RemoteBackup("$d-$n", "", it, it.toEpochDay() * 10 + n, 1) } }
        }
        val kept = files - Retention.toDelete(files).toSet()
        assertTrue(kept.size in 24..26)
        assertTrue((0 until 14).all { d -> kept.any { it.id == "$d-1" } })
        assertTrue(kept.none { it.id.endsWith("-0") })
        assertTrue(Retention.toDelete(files.take(1)).isEmpty())
    }

    @Test fun `medicine matches put name starts and frequent ones first`() {
        val all = listOf(Medicine(1, "Amoxicillin"), Medicine(2, "Paracetamol", timesUsed = 1), Medicine(3, "Pantoprazole", timesUsed = 9), Medicine(4, "Propantheline"))
        assertEquals(listOf("Pantoprazole", "Paracetamol", "Propantheline"), ClinicRepository.matchMedicines(all, "pa").map { it.name })
        assertEquals(listOf("Pantoprazole", "Paracetamol"), ClinicRepository.matchMedicines(all, "").map { it.name })
    }

    @Test fun `quick picks add and remove without touching typed words`() {
        assertEquals("Fever, Cough", togglePick("Fever", "Cough"))
        assertEquals("mild fever for 3 days", togglePick("mild fever for 3 days, Cough", "Cough"))
    }
}
