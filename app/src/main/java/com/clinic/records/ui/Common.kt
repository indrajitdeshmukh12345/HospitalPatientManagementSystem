package com.clinic.records.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.clinic.records.data.Patient
import com.clinic.records.data.Prescription
import com.clinic.records.data.Vitals
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Light = lightColorScheme(
    primary = Color(0xFF0B6B5D), onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBE4), onPrimaryContainer = Color(0xFF00201B),
    secondaryContainer = Color(0xFFCDEBE4), onSecondaryContainer = Color(0xFF00201B),
    background = Color(0xFFF6F8F7), onBackground = Color(0xFF17201E),
    surface = Color(0xFFF6F8F7), onSurface = Color(0xFF17201E), onSurfaceVariant = Color(0xFF4A5754),
    surfaceContainerLowest = Color.White, outline = Color(0xFF74827E), outlineVariant = Color(0xFFD3DBD8),
    error = Color(0xFFB3261E), errorContainer = Color(0xFFFBE3E1), onErrorContainer = Color(0xFF5C100B),
    tertiaryContainer = Color(0xFFFFE9C2), onTertiaryContainer = Color(0xFF3F2A00),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF7FD6C5), onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF0E4F45), onPrimaryContainer = Color(0xFFCDEBE4),
    secondaryContainer = Color(0xFF0E4F45), onSecondaryContainer = Color(0xFFCDEBE4),
    background = Color(0xFF101514), surface = Color(0xFF101514), surfaceContainerLowest = Color(0xFF192120),
    outlineVariant = Color(0xFF37423F),
    tertiaryContainer = Color(0xFF5A3F00), onTertiaryContainer = Color(0xFFFFE9C2),
)

@Composable
fun ClinicTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)

/** Every button is at least 48 dp high, so it is easy to hit between patients. */
private val Tap = Modifier.heightIn(min = 48.dp)

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.then(Tap), enabled, shape = RoundedCornerShape(10.dp)) { Text(text) }

@Composable
fun SideButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.then(Tap), enabled, shape = RoundedCornerShape(10.dp)) { Text(text) }

@Composable
fun LinkButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    TextButton(onClick, modifier.then(Tap)) { Text(text) }

@Composable
fun Pick(text: String, selected: Boolean, onClick: () -> Unit) =
    FilterChip(selected, onClick, { Text(text, Modifier.padding(vertical = 6.dp)) }, Tap)

@Composable
fun Field(
    label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), number: Boolean = false, decimal: Boolean = false,
    lines: Int = 1, error: Boolean = false, onChange: (String) -> Unit,
) = OutlinedTextField(
    value = value,
    onValueChange = { typed ->
        onChange(
            when {
                decimal -> typed.filter { it in '0'..'9' || it == '.' }.take(6)
                number -> typed.filter { it in '0'..'9' }.take(3)
                else -> typed
            },
        )
    },
    modifier = modifier,
    label = { Text(label) },
    singleLine = lines == 1,
    minLines = lines,
    isError = error,
    keyboardOptions = KeyboardOptions(
        capitalization = if (number || decimal) KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
        keyboardType = when { decimal -> KeyboardType.Decimal; number -> KeyboardType.Number; else -> KeyboardType.Text },
    ),
)

@Composable
fun Panel(title: String? = null, modifier: Modifier = Modifier, action: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) =
    Surface(
        modifier.fillMaxWidth(), RoundedCornerShape(12.dp), MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
            if (title != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                action()
            }
            content()
        }
    }

@Composable
fun Notice(text: String, serious: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(8.dp), if (serious) c.errorContainer else c.tertiaryContainer) {
        Text(text, Modifier.padding(12.dp), color = if (serious) c.onErrorContainer else c.onTertiaryContainer, fontWeight = FontWeight.Medium)
    }
}

const val NO_ALLERGIES = "No known allergies"

/** Always on screen while a patient is open. "Not recorded" is shown apart from "none", because they mean different things. */
@Composable
fun AllergyBanner(p: Patient, modifier: Modifier = Modifier) = when {
    p.allergies.isBlank() -> Notice("Allergies not recorded. Ask the patient.", false, modifier)
    p.allergies.equals(NO_ALLERGIES, true) -> Text(NO_ALLERGIES, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant)
    else -> Notice("Allergy: ${p.allergies}", true, modifier)
}

@Composable
fun Quiet(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy")
private val timeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a")
fun dayText(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).format(dayFormat)
fun dateText(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(dayFormat)
fun dateTimeText(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(timeFormat)

fun Vitals.summary(): String = buildList {
    if (systolic.isNotBlank() || diastolic.isNotBlank()) add("BP ${systolic.ifBlank { "?" }}/${diastolic.ifBlank { "?" }}")
    if (pulse.isNotBlank()) add("Pulse $pulse")
    if (temperatureF.isNotBlank()) add("Temp $temperatureF F")
    if (weightKg.isNotBlank()) add("Weight $weightKg kg")
    if (spo2.isNotBlank()) add("SpO2 $spo2%")
}.joinToString(", ")

fun Prescription.summary(): String = listOfNotNull(
    "$name $strength".trim(), frequency.ifBlank { null }, days?.let { if (it == 1) "1 day" else "$it days" }, instructions.ifBlank { null },
).joinToString(", ")
