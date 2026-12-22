package com.clinic.records.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.clinic.records.data.ClinicRepository
import com.clinic.records.data.Frequencies
import com.clinic.records.data.Medicine
import com.clinic.records.data.Prescription
import com.clinic.records.data.QuickPick
import com.clinic.records.data.VisitContent
import com.clinic.records.data.VisitRules
import com.clinic.records.data.Vitals
import com.clinic.records.voice.SpokenLanguage
import java.time.LocalDate

/** Adds a quick pick to what is already typed, or takes it out again. */
fun togglePick(text: String, pick: String): String {
    val parts = text.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    return if (parts.any { it.equals(pick, true) }) parts.filterNot { it.equals(pick, true) }.joinToString(", ")
    else (parts + pick).joinToString(", ")
}

private fun hasPick(text: String, pick: String) = text.split(",").any { it.trim().equals(pick, true) }

@Composable
fun VisitEditScreen(model: AppViewModel) {
    val f = model.visitForm ?: return
    val c = f.content
    var discarding by remember { mutableStateOf(false) }
    Page("${f.patient.name}: ${if (f.visitId == 0L) "new visit" else "correct visit"}", model, actions = {
        if (discarding) {
            Text("Discard what you wrote?")
            SideButton("Discard") { model.discardDraft() }
            LinkButton("Keep") { discarding = false }
        } else LinkButton("Discard") { discarding = true }
        // Waits for speech to finish, so nothing can change after the doctor has checked it.
        MainButton("Check and save", enabled = !model.voiceBusy) { model.open(Screen.Review) }
    }) {
        AllergyBanner(f.patient)
        BoxWithConstraints {
            val wide = maxWidth > 900.dp
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
                if (f.fromDraft) Quiet("Continuing the unfinished visit.")
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) { Findings(model, c) }
                    Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) { Plan(model, c) }
                } else { Findings(model, c); Plan(model, c) }
            }
        }
    }
}

@Composable
private fun Findings(model: AppViewModel, c: VisitContent) {
    val picks by remember { model.quickPicks }.collectAsState(emptyList())
    if (model.voiceReady) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Quiet("Speaking in")
        SpokenLanguage.entries.forEach { Pick(it.label, model.language == it) { model.language = it } }
    }
    Panel("Complaint", action = { SpeakButton(model, VoiceTarget.COMPLAINT) }) {
        VoiceNote(model, VoiceTarget.COMPLAINT)
        Field("What the patient says", c.complaint, lines = 2) { t -> model.changeVisit { it.copy(complaint = t) } }
        Picks(picks.filter { it.kind == QuickPick.COMPLAINT }, c.complaint) { p -> model.changeVisit { it.copy(complaint = togglePick(it.complaint, p)) } }
    }
    Panel("Vitals") {
        fun set(change: (Vitals) -> Vitals) = model.changeVisit { it.copy(vitals = change(it.vitals)) }
        val v = c.vitals
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("BP upper", v.systolic, Modifier.weight(1f), number = true) { t -> set { it.copy(systolic = t) } }
            Field("BP lower", v.diastolic, Modifier.weight(1f), number = true) { t -> set { it.copy(diastolic = t) } }
            Field("Pulse", v.pulse, Modifier.weight(1f), number = true) { t -> set { it.copy(pulse = t) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Temp, F", v.temperatureF, Modifier.weight(1f), decimal = true) { t -> set { it.copy(temperatureF = t) } }
            Field("Weight, kg", v.weightKg, Modifier.weight(1f), decimal = true) { t -> set { it.copy(weightKg = t) } }
            Field("SpO2, %", v.spo2, Modifier.weight(1f), number = true) { t -> set { it.copy(spo2 = t) } }
        }
    }
    Panel("Diagnosis", action = { SpeakButton(model, VoiceTarget.DIAGNOSIS) }) {
        VoiceNote(model, VoiceTarget.DIAGNOSIS)
        Field("Diagnosis", c.diagnosis) { t -> model.changeVisit { it.copy(diagnosis = t) } }
        Picks(picks.filter { it.kind == QuickPick.DIAGNOSIS }, c.diagnosis) { p -> model.changeVisit { it.copy(diagnosis = togglePick(it.diagnosis, p)) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Picks(picks: List<QuickPick>, text: String, onPick: (String) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (if (all) picks else picks.take(8)).forEach { p -> Pick(p.text, hasPick(text, p.text)) { onPick(p.text) } }
        if (picks.size > 8) LinkButton(if (all) "Fewer" else "More") { all = !all }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun Plan(model: AppViewModel, c: VisitContent) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    Panel("Medicines", action = {
        if (c.medicines.any { !it.confirmed }) LinkButton("Confirm all") { model.changeVisit { v -> v.copy(medicines = v.medicines.map { it.copy(confirmed = true) }) } }
        LinkButton("Repeat last") { model.repeatLastPrescription() }
    }) {
        fun change(i: Int, new: Prescription?) = model.changeVisit { v ->
            v.copy(medicines = v.medicines.mapIndexedNotNull { at, old -> if (at == i) new else old })
        }
        c.medicines.forEachIndexed { i, m -> MedicineEditor(m) { change(i, it) }; HorizontalDivider() }
        MedicineSearch(model, c.medicines.isEmpty()) { picked -> model.changeVisit { it.copy(medicines = it.medicines + picked) } }
    }
    Panel("Notes", action = { SpeakButton(model, VoiceTarget.NOTES) }) {
        VoiceNote(model, VoiceTarget.NOTES)
        Field("Notes and advice", c.notes, lines = 3) { t -> model.changeVisit { it.copy(notes = t) } }
    }
    Panel("Follow-up") {
        val today = LocalDate.now().toEpochDay()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(3L, 5L, 7L, 15L).forEach { d ->
                val on = c.followUpEpochDay == today + d
                Pick("$d days", on) { model.changeVisit { it.copy(followUpEpochDay = if (on) null else today + d) } }
            }
            LinkButton("Pick a date") { choosing = true }
            if (c.followUpEpochDay != null) LinkButton("Remove") { model.changeVisit { it.copy(followUpEpochDay = null) } }
        }
        c.followUpEpochDay?.let { Text(dayText(it), fontWeight = FontWeight.SemiBold) }
    }
    if (choosing) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (c.followUpEpochDay ?: (LocalDate.now().toEpochDay() + 7)) * DAY_MS)
        DatePickerDialog(
            onDismissRequest = { choosing = false },
            confirmButton = {
                LinkButton("Set date") {
                    state.selectedDateMillis?.let { ms -> model.changeVisit { it.copy(followUpEpochDay = ms / DAY_MS) } }
                    choosing = false
                }
            },
            dismissButton = { LinkButton("Cancel") { choosing = false } },
        ) { DatePicker(state) }
    }
}

private const val DAY_MS = 86_400_000L

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MedicineSearch(model: AppViewModel, first: Boolean, onPick: (Prescription) -> Unit) {
    val all by remember { model.medicines }.collectAsState(emptyList())
    val typed = model.medicineQuery
    VoiceNote(model, VoiceTarget.MEDICINE)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Field(if (first) "Type a medicine, then tap the right one" else "Add another medicine", typed, Modifier.weight(1f)) { model.medicineQuery = it; model.touched() }
        SpeakButton(model, VoiceTarget.MEDICINE)
    }
    val found = remember(all, typed) { ClinicRepository.matchMedicines(all, typed) }
    if (typed.isNotBlank()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        found.take(6).flatMap { m: Medicine -> ClinicRepository.orderStrengths(m.strengthList, typed).ifEmpty { listOf("") }.map { m.name to it } }.forEach { (name, strength) ->
            Pick("$name $strength".trim(), false) { onPick(Prescription(name, strength)); model.medicineQuery = "" }
        }
        if (typed.trim().split(" ").size <= 4 && all.none { it.name.equals(typed.trim(), true) }) {
            Pick("Add \"${typed.trim()}\" as a new medicine", false) { onPick(Prescription(typed.trim())); model.medicineQuery = "" }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MedicineEditor(m: Prescription, onChange: (Prescription?) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text("${m.name} ${m.strength}".trim(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (!m.confirmed) MainButton("Confirm") { onChange(m.copy(confirmed = true)) }
        LinkButton("Remove") { onChange(null) }
    }
    if (!m.confirmed) {
        Notice("From the last prescription: ${m.summary()}. Tap Confirm if it is still right.", false)
        return@Column
    }
    if (m.gaps.isNotEmpty()) Text("Still to fill in: ${m.gaps.joinToString(", ")}", color = MaterialTheme.colorScheme.error)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Frequencies.all.forEach { Pick(it, m.frequency == it) { onChange(m.copy(frequency = it)) } }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
        listOf(3, 5, 7, 15, 30).forEach { Pick("$it days", m.days == it) { onChange(m.copy(days = it)) } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Strength", m.strength, Modifier.widthIn(max = 150.dp)) { onChange(m.copy(strength = it)) }
        Field("Days", m.days?.toString().orEmpty(), Modifier.widthIn(max = 90.dp), number = true) { onChange(m.copy(days = it.toIntOrNull()?.takeIf { d -> d > 0 })) }
        Field("Instructions, e.g. after food", m.instructions, Modifier.weight(1f)) { onChange(m.copy(instructions = it)) }
    }
}

@Composable
fun ReviewScreen(model: AppViewModel) {
    val f = model.visitForm ?: return
    val check = VisitRules.check(f.content)
    Page("Check before saving", model, actions = {
        SideButton("Change something") { model.back() }
        MainButton(if (check.warnings.isEmpty()) "Save visit" else "Save anyway", enabled = check.blocking.isEmpty()) { model.saveVisit() }
    }) {
        Column(Modifier.widthIn(max = 900.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            Text(f.patient.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            AllergyBanner(f.patient)
            check.blocking.forEach { Notice(it, true) }
            check.warnings.forEach { Notice(it, false) }
            Panel { VisitText(f.content) }
            Quiet("Nothing is saved to the patient's history until you tap Save.")
        }
    }
}
