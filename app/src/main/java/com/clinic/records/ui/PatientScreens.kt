package com.clinic.records.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.clinic.records.data.Age
import com.clinic.records.data.Patient
import com.clinic.records.data.Visit
import com.clinic.records.data.VisitContent
import com.clinic.records.data.VisitVersion

private fun Patient.line() = listOfNotNull(
    sex.ifBlank { null }, Age.label(birthEpochDay), if (phoneDigits.length >= 4) "phone ending ${phoneDigits.takeLast(4)}" else "no phone",
).joinToString(", ")

@Composable
fun HomeScreen(model: AppViewModel) {
    val query by model.query.collectAsState()
    val rows by model.patients.collectAsState(null)
    val drafts by remember { model.drafts }.collectAsState(emptyList())
    val backup by model.backupStatus.collectAsState()
    Page("Patients", model, actions = {
        Quiet(backup.lastSuccessAt?.let { "Last backup: ${dateTimeText(it)}" } ?: "Never backed up")
        SideButton("Settings") { model.open(Screen.Settings) }
        SideButton("Lock") { model.lock() }
    }) {
        val now = System.currentTimeMillis()
        when {
            backup.lastError != null && backup.hasNewRecords -> Notice("The last backup failed. ${backup.lastError}", true)
            backup.isOverdue(now) -> Notice("New records have not been backed up for more than 2 days. Connect to the internet, or open Settings and back up now.", true)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Field("Name or phone number", query, Modifier.weight(1f)) { model.query.value = it }
            if (query.isNotEmpty()) SideButton("Clear") { model.query.value = "" }
            MainButton("+ New patient", onClick = model::newPatient)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (query.isBlank() && drafts.isNotEmpty()) {
                item { SectionTitle("Unfinished visits") }
                items(drafts, key = { "d${it.draft.patientId}-${it.draft.visitId}" }) { d ->
                    ListRow(d.name, if (d.draft.visitId == 0L) "New visit, not saved yet" else "Correction, not saved yet", dateTimeText(d.draft.updatedAt)) {
                        model.open(Screen.History(d.draft.patientId))
                        model.startVisit(d.draft.patientId, d.draft.visitId)
                    }
                }
            }
            val found = rows
            if (found != null) {
                if (query.isBlank() && found.isNotEmpty()) item { SectionTitle("Recent patients") }
                items(found, key = { "p${it.patient.id}" }) { r ->
                    ListRow(r.patient.name, r.patient.line(), r.lastVisitAt?.let { "Last visit ${dateText(it)}" } ?: "No visits yet") {
                        model.open(Screen.History(r.patient.id))
                    }
                }
                if (found.isEmpty()) item {
                    Quiet(if (query.isBlank()) "No patients yet. Add the first one with New patient." else "No patient matches \"$query\". New patient will use what you typed.", Modifier.padding(vertical = 24.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) =
    Text(text, Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun ListRow(title: String, detail: String, right: String, onClick: () -> Unit) = Column(Modifier.clickable(onClick = onClick)) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Quiet(detail)
        }
        Quiet(right)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PatientEditScreen(model: AppViewModel) {
    val f = model.patientForm
    var tried by remember { mutableStateOf(false) }
    Page(if (f.original == null) "New patient" else "Edit patient", model, actions = {
        MainButton("Save patient") { tried = true; model.savePatient() }
    }) {
        Column(Modifier.widthIn(max = 900.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            if (tried) f.problem?.let { Notice(it, true) }
            Field("Name", f.name, error = tried && f.name.isBlank()) { model.changePatient(f.copy(name = it)) }
            Field("Phone number (optional)", f.phone) { t -> model.changePatient(f.copy(phone = t.filter { it.isDigit() || it in "+- " }.take(18))) }
            if (f.sharesPhoneWith.isNotEmpty()) Panel("This phone number is already used") {
                Quiet("Family members can share a number. If this is the same person, open their record instead.")
                f.sharesPhoneWith.forEach { p -> SideButton("Open ${p.name}, ${p.line()}") { model.openInstead(p) } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Field("Age, years", f.years, Modifier.widthIn(max = 140.dp), number = true) { model.changePatient(f.copy(years = it)) }
                Field("Months", f.months, Modifier.widthIn(max = 140.dp), number = true) { model.changePatient(f.copy(months = it)) }
                listOf("F" to "Female", "M" to "Male", "Other" to "Other").forEach { (v, label) ->
                    Pick(label, f.sex == v) { model.changePatient(f.copy(sex = v)) }
                }
            }
            Field("Allergies", f.allergies) { model.changePatient(f.copy(allergies = it)) }
            FlowRow { Pick(NO_ALLERGIES, f.allergies == NO_ALLERGIES) { model.changePatient(f.copy(allergies = if (f.allergies == NO_ALLERGIES) "" else NO_ALLERGIES)) } }
            Field("Ongoing conditions", f.conditions, lines = 2) { model.changePatient(f.copy(conditions = it)) }
        }
    }
}

@Composable
fun HistoryScreen(model: AppViewModel, patientId: Long) {
    val patient by remember(patientId) { model.patient(patientId) }.collectAsState(null)
    val visits by remember(patientId) { model.visits(patientId) }.collectAsState(null)
    val p = patient ?: return
    Page(p.name, model, actions = {
        SideButton("Edit patient") { model.editPatient(p) }
        MainButton("+ New visit") { model.startVisit(p.id) }
    }) {
        Quiet(p.line() + if (p.conditions.isNotBlank()) ". Ongoing: ${p.conditions}" else "")
        AllergyBanner(p)
        val list = visits ?: return@Page
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (list.isEmpty()) item { Quiet("No visits yet.", Modifier.padding(vertical = 24.dp)) }
            items(list, key = { it.id }) { v -> VisitCard(model, v) }
        }
    }
}

@Composable
private fun VisitCard(model: AppViewModel, visit: Visit) {
    val c = remember(visit.contentJson) { VisitContent.fromJson(visit.contentJson) }
    var showEarlier by remember(visit.id) { mutableStateOf(false) }
    Panel("${dateTimeText(visit.visitedAt)}: ${c.diagnosis.ifBlank { c.complaint }}", action = {
        if (visit.corrections > 0) LinkButton(if (showEarlier) "Hide earlier versions" else "Corrected ${visit.corrections} times".replace(" 1 times", " once")) { showEarlier = !showEarlier }
        LinkButton("Correct") { model.startVisit(visit.patientId, visit.id) }
    }) {
        VisitText(c)
        if (showEarlier) {
            val versions by produceState<List<VisitVersion>>(emptyList(), visit) { value = model.versions(visit.id) }
            versions.forEach { old ->
                HorizontalDivider()
                Quiet("Written ${dateTimeText(old.writtenAt)}, replaced ${dateTimeText(old.replacedAt)}")
                VisitText(remember(old.id) { VisitContent.fromJson(old.contentJson) })
            }
        }
    }
}

@Composable
fun VisitText(c: VisitContent) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    @Composable fun part(label: String, text: String) {
        if (text.isNotBlank()) Row {
            Quiet(label, Modifier.widthIn(min = 110.dp))
            Text(text, Modifier.weight(1f))
        }
    }
    part("Complaint", c.complaint)
    part("Vitals", c.vitals.summary())
    part("Diagnosis", c.diagnosis)
    part("Medicines", c.medicines.joinToString("\n") { it.summary() })
    part("Notes", c.notes)
    part("Follow-up", c.followUpEpochDay?.let(::dayText).orEmpty())
}
