package com.clinic.records.ui

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clinic.records.ClinicApp
import com.clinic.records.backup.BackupSummary
import com.clinic.records.backup.RemoteBackup
import com.clinic.records.data.Age
import com.clinic.records.data.Medicine
import com.clinic.records.data.Patient
import com.clinic.records.data.QuickPick
import com.clinic.records.data.Visit
import com.clinic.records.data.VisitContent
import com.clinic.records.data.VisitRules
import com.clinic.records.data.VisitVersion
import com.clinic.records.security.PinResult
import com.clinic.records.security.RecoveryKey
import com.clinic.records.voice.Audio
import com.clinic.records.voice.SpeechException
import com.clinic.records.voice.SpeechStage
import com.clinic.records.voice.SpokenLanguage
import com.clinic.records.voice.SpokenText
import com.clinic.records.voice.VoiceAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Stage { SETUP, LOCKED, OPEN }
enum class SetupStep { WELCOME, SHOW_KEY, RESTORE, PIN }

sealed interface Screen {
    data object Home : Screen
    data object PatientEdit : Screen
    data class History(val patientId: Long) : Screen
    data object VisitEdit : Screen
    data object Review : Screen
    data object Settings : Screen
}

data class PatientForm(
    val original: Patient? = null,
    val name: String = "",
    val phone: String = "",
    val years: String = "",
    val months: String = "",
    val sex: String = "",
    val allergies: String = "",
    val conditions: String = "",
    val sharesPhoneWith: List<Patient> = emptyList(),
) {
    val problem: String?
        get() = when {
            name.isBlank() -> "Enter the patient's name."
            years.isBlank() && months.isBlank() -> "Enter the patient's age."
            (years.ifBlank { "0" }.toIntOrNull() ?: 999) !in 0..120 -> "Check the age in years."
            (months.ifBlank { "0" }.toIntOrNull() ?: 99) !in 0..11 -> "Months should be 0 to 11."
            sex.isBlank() -> "Choose the patient's sex."
            else -> null
        }

    companion object {
        fun of(p: Patient): PatientForm {
            val age = p.birthEpochDay?.let { Age.yearsAndMonths(it) }
            return PatientForm(
                p, p.name, p.phone, age?.first?.toString().orEmpty(),
                age?.second?.takeIf { it > 0 && (age.first < 5) }?.toString().orEmpty(), p.sex, p.allergies, p.conditions,
            )
        }
    }
}

enum class VoiceTarget { COMPLAINT, DIAGNOSIS, MEDICINE, NOTES, TEST }

sealed interface VoiceState {
    data object Idle : VoiceState
    data class Listening(val target: VoiceTarget, val seconds: Int) : VoiceState
    data class Writing(val target: VoiceTarget, val stage: SpeechStage, val seconds: Int) : VoiceState
    data class Failed(val target: VoiceTarget, val message: String, val canRetry: Boolean) : VoiceState
}

/** The visit being written. [visitId] is 0 for a new visit, or the saved visit being corrected. */
data class VisitForm(val patient: Patient, val visitId: Long, val content: VisitContent, val fromDraft: Boolean)

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ClinicApp
    val repo get() = app.repository
    val backups get() = app.backups
    val backupStatus get() = app.backupState.status

    var stage by mutableStateOf(if (app.vault.isSetUp) Stage.LOCKED else Stage.SETUP)
        private set
    private val stack: SnapshotStateList<Screen> = mutableStateListOf(Screen.Home)
    val screen: Screen get() = stack.last()
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)
        private set

    // --- Setup -------------------------------------------------------------------------------

    var setupStep by mutableStateOf(SetupStep.WELCOME)
        private set
    var newKey by mutableStateOf<RecoveryKey?>(null)
        private set
    var restored by mutableStateOf<BackupSummary?>(null)
        private set
    var driveFiles by mutableStateOf<List<RemoteBackup>?>(null)
        private set
    private var driveToken: String? = null

    fun startNew() { newKey = newKey ?: RecoveryKey.generate(); setupStep = SetupStep.SHOW_KEY }
    fun startRestore() { setupStep = SetupStep.RESTORE }
    fun backInSetup() { setupStep = SetupStep.WELCOME; driveFiles = null }

    fun keyWrittenDown() = run("Preparing") {
        app.vault.recoveryKey = checkNotNull(newKey)
        if (repo.dao.allMedicines().isEmpty()) repo.addStarterLists()
        setupStep = SetupStep.PIN
    }

    fun restoreFromFile(source: Uri, key: RecoveryKey) = run("Restoring records") { restoredWith(backups.restoreFile(source, key), key) }
    fun loadDriveFiles(token: String) = run("Looking for backups") { driveToken = token; driveFiles = backups.driveBackups(token) }
    fun restoreFromDrive(file: RemoteBackup, key: RecoveryKey) = run("Restoring records") {
        restoredWith(backups.restoreDrive(checkNotNull(driveToken), file.id, key), key)
        app.backupState.setDriveOn(true)
        backups.schedule()
    }

    private fun restoredWith(summary: BackupSummary, key: RecoveryKey) {
        app.vault.recoveryKey = key
        restored = summary
        setupStep = SetupStep.PIN
    }

    fun finishSetup(pin: String) = run("Saving PIN") {
        withContext(Dispatchers.Default) { app.vault.setPin(pin) }
        app.vault.finishSetup()
        newKey = null
        opened()
    }

    // --- Lock --------------------------------------------------------------------------------

    private var lastTouch = SystemClock.elapsedRealtime()
    fun touched() { lastTouch = SystemClock.elapsedRealtime() }

    /** The visit being written is already kept as a draft, so locking never loses anything. */
    fun lock() { if (stage == Stage.OPEN) { cancelVoice(); flushDraft(); stage = Stage.LOCKED } }
    fun lockIfIdle(limitMs: Long = IDLE_LOCK_MS) { if (SystemClock.elapsedRealtime() - lastTouch >= limitMs && busy == null) lock() }

    private fun opened() { touched(); voiceReady = app.vault.voiceAccount != null; stage = Stage.OPEN }

    var pinMessage by mutableStateOf<String?>(null)
        private set

    fun unlock(pin: String) = run(null) {
        when (val r = withContext(Dispatchers.Default) { app.vault.checkPin(pin) }) {
            PinResult.Ok -> { pinMessage = null; opened() }
            is PinResult.Wrong -> pinMessage = "Wrong PIN. ${r.triesLeft} ${if (r.triesLeft == 1) "try" else "tries"} left before a pause."
            is PinResult.Wait -> pinMessage = "Too many wrong PINs. Try again in ${waitText(r.seconds)}."
        }
    }

    private fun waitText(s: Long) = if (s < 90) "$s seconds" else "${(s + 59) / 60} minutes"

    fun resetPin(key: RecoveryKey, newPin: String) = run(null) {
        if (withContext(Dispatchers.Default) { app.vault.recoveryKey } != key) {
            pinMessage = "That is not this tablet's recovery key."
        } else {
            withContext(Dispatchers.Default) { app.vault.setPin(newPin) }
            pinMessage = null
            opened()
        }
    }

    /** Checks the PIN again before a sensitive step, such as showing the recovery key. */
    fun withPin(pin: String, onWrong: (String) -> Unit, action: () -> Unit) = run(null) {
        when (val r = withContext(Dispatchers.Default) { app.vault.checkPin(pin) }) {
            PinResult.Ok -> action()
            is PinResult.Wrong -> onWrong("Wrong PIN.")
            is PinResult.Wait -> onWrong("Try again in ${waitText(r.seconds)}.")
        }
    }

    fun recoveryKeyText(): String = app.vault.recoveryKey?.text.orEmpty()
    fun changePin(pin: String) = run(null) { withContext(Dispatchers.Default) { app.vault.setPin(pin) }; message = "PIN changed." }

    // --- Moving around -----------------------------------------------------------------------

    /** A double tap must not open the same screen twice. */
    fun open(s: Screen) { if (screen != s) stack.add(s) }

    fun back(): Boolean {
        if (stack.size <= 1) return false
        cancelVoice()
        if (screen == Screen.VisitEdit) flushDraft()
        stack.removeAt(stack.lastIndex)
        return true
    }

    private fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }

    // --- Patients ----------------------------------------------------------------------------

    val query = MutableStateFlow("")
    val patients = query.flatMapLatest { repo.search(it) }
    val drafts get() = repo.dao.drafts()
    fun patient(id: Long): Flow<Patient?> = repo.dao.patient(id)
    fun visits(id: Long): Flow<List<Visit>> = repo.dao.visits(id)

    var patientForm by mutableStateOf(PatientForm())
        private set

    fun newPatient() {
        val typed = query.value.trim()
        val isPhone = typed.any { it.isDigit() } && typed.none { it.isLetter() }
        patientForm = PatientForm(name = if (isPhone) "" else typed, phone = if (isPhone) typed else "")
        open(Screen.PatientEdit)
        checkPhone()
    }

    fun editPatient(p: Patient) { patientForm = PatientForm.of(p); open(Screen.PatientEdit); checkPhone() }

    fun changePatient(f: PatientForm) {
        touched()
        val phoneChanged = f.phone != patientForm.phone
        patientForm = f
        if (phoneChanged) checkPhone()
    }

    private var phoneJob: Job? = null
    private fun checkPhone() {
        phoneJob?.cancel()
        phoneJob = viewModelScope.launch {
            val others = repo.othersWithPhone(patientForm.phone, patientForm.original?.id ?: 0)
            patientForm = patientForm.copy(sharesPhoneWith = others)
        }
    }

    fun openInstead(p: Patient) { home(); open(Screen.History(p.id)) }

    fun savePatient() = run("Saving") {
        val f = patientForm
        if (f.problem != null) return@run
        val old = f.original
        val unchangedAge = old != null && PatientForm.of(old).let { it.years == f.years && it.months == f.months }
        val birth = if (unchangedAge) old.birthEpochDay else Age.birthEpochDay(f.years.toIntOrNull() ?: 0, f.months.toIntOrNull() ?: 0)
        val base = old ?: Patient(name = "", createdAt = 0, updatedAt = 0)
        val id = repo.savePatient(
            base.copy(name = f.name, phone = f.phone, birthEpochDay = birth, sex = f.sex, allergies = f.allergies, conditions = f.conditions),
        )
        if (old == null) { query.value = ""; home(); open(Screen.History(id)) } else back()
    }

    // --- Visits ------------------------------------------------------------------------------

    var visitForm by mutableStateOf<VisitForm?>(null)
        private set
    val quickPicks get() = repo.dao.quickPicks()
    val medicines get() = repo.dao.medicines()
    private var draftJob: Job? = null

    /** What is typed or said in the medicine search box. */
    var medicineQuery by mutableStateOf("")

    fun startVisit(patientId: Long, visitId: Long = 0) = run(null) {
        medicineQuery = ""
        val patient = checkNotNull(repo.dao.patientOnce(patientId))
        val draft = repo.dao.draft(patientId, visitId)
        val content = when {
            draft != null -> VisitContent.fromJson(draft.contentJson)
            visitId != 0L -> VisitContent.fromJson(checkNotNull(repo.dao.visit(visitId)).contentJson)
            else -> VisitContent()
        }
        visitForm = VisitForm(patient, visitId, content, draft != null)
        open(Screen.VisitEdit)
    }

    fun changeVisit(change: (VisitContent) -> VisitContent) {
        touched()
        val f = visitForm ?: return
        visitForm = f.copy(content = change(f.content))
        draftJob?.cancel()
        draftJob = viewModelScope.launch { delay(400); storeDraft() }
    }

    private suspend fun storeDraft() { visitForm?.let { repo.saveDraft(it.patient.id, it.visitId, it.content) } }

    fun flushDraft() {
        if (draftJob?.isActive != true) return
        draftJob?.cancel()
        draftJob = viewModelScope.launch { storeDraft() }
    }

    fun discardDraft() = run(null) {
        cancelVoice()
        val f = visitForm ?: return@run
        draftJob?.cancelAndJoin()
        repo.saveDraft(f.patient.id, f.visitId, VisitContent())
        visitForm = null
        back()
    }

    fun repeatLastPrescription() = run(null) {
        val f = visitForm ?: return@run
        val last = repo.lastPrescription(f.patient.id, f.visitId)
        val have = f.content.medicines.map { it.name.lowercase() }.toSet()
        val added = last.filterNot { it.name.lowercase() in have }
        if (added.isEmpty()) message = "There is no earlier prescription to repeat."
        else changeVisit { it.copy(medicines = it.medicines + added) }
    }

    fun saveVisit() = run("Saving") {
        val f = visitForm ?: return@run
        if (VisitRules.check(f.content).blocking.isNotEmpty()) return@run
        draftJob?.cancelAndJoin()
        repo.saveVisit(f.patient.id, f.visitId, f.content)
        visitForm = null
        home()
        open(Screen.History(f.patient.id))
        message = if (f.visitId == 0L) "Visit saved." else "Correction saved. The earlier version is kept."
    }

    suspend fun versions(visitId: Long): List<VisitVersion> = repo.dao.versions(visitId)

    // --- Voice -------------------------------------------------------------------------------

    var voice by mutableStateOf<VoiceState>(VoiceState.Idle)
        private set
    var voiceReady by mutableStateOf(false)
        private set
    var language by mutableStateOf(SpokenLanguage.ENGLISH)
    /** The box that last received spoken words, so the screen can ask the doctor to read them. */
    var lastSpoken by mutableStateOf<VoiceTarget?>(null)
        private set
    var voiceTestText by mutableStateOf<String?>(null)
        private set
    private var voiceJob: Job? = null
    private var recording: ShortArray? = null
    @Volatile private var listening = false

    fun startVoice(target: VoiceTarget) {
        if (voice is VoiceState.Listening || voice is VoiceState.Writing) return
        recording = null
        listening = true
        voice = VoiceState.Listening(target, 0)
        voiceJob = viewModelScope.launch {
            voiceStep(target) {
                val sound = app.recorder.record({ listening }) { s ->
                    viewModelScope.launch { touched(); if (listening) voice = VoiceState.Listening(target, s) }
                }
                listening = false
                if (!Audio.hasSound(sound)) throw SpeechException("No speech was heard. Speak closer to the tablet.", false)
                recording = sound
                write(target, sound)
            }
        }
    }

    /** Android silences the microphone in the background, so a recording cannot go on there. */
    fun leftScreen() { if (voice is VoiceState.Listening) cancelVoice(); flushDraft() }

    /** Ends the recording and turns it into text. */
    fun stopVoice() { listening = false }

    fun retryVoice() {
        val failed = voice as? VoiceState.Failed ?: return
        val sound = recording ?: return
        voiceJob = viewModelScope.launch { voiceStep(failed.target) { write(failed.target, sound) } }
    }

    /** Drops the recording. Text that arrives late can then never land in another patient's visit. */
    fun cancelVoice() {
        listening = false
        voiceJob?.cancel()
        voiceJob = null
        recording = null
        voice = VoiceState.Idle
        lastSpoken = null
    }

    private suspend fun voiceStep(target: VoiceTarget, work: suspend () -> Unit) {
        try {
            work()
            recording = null
            voice = VoiceState.Idle
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            listening = false
            voice = VoiceState.Failed(target, e.message ?: "Voice did not work.", (e as? SpeechException)?.canRetry == true && recording != null)
        }
    }

    private suspend fun write(target: VoiceTarget, sound: ShortArray) {
        voice = VoiceState.Writing(target, SpeechStage.Connecting, 0)
        // Medicine names are searched in English letters, whatever language the notes are in.
        val spokenIn = if (target == VoiceTarget.MEDICINE) SpokenLanguage.ENGLISH else language
        val hint = hintFor(target, spokenIn)
        val stage = MutableStateFlow<SpeechStage>(SpeechStage.Connecting)
        val text = coroutineScope {
            val progress = launch {
                val start = SystemClock.elapsedRealtime()
                while (true) {
                    voice = VoiceState.Writing(target, stage.value, ((SystemClock.elapsedRealtime() - start) / 1000).toInt())
                    delay(250)
                }
            }
            try {
                withContext(Dispatchers.IO) {
                    val account = app.vault.voiceAccount ?: throw SpeechException("Voice is not set up. Open Settings, Voice.", false)
                    app.speech.toText(account, Audio.wav(sound), spokenIn, hint) { stage.value = it }
                }
            } finally {
                progress.cancel()
            }
        }
        touched()
        if (text.isBlank()) throw SpeechException("No words were recognised. Please say it again.", false)
        when (target) {
            VoiceTarget.COMPLAINT -> changeVisit { it.copy(complaint = SpokenText.append(it.complaint, text, ", ")) }
            VoiceTarget.DIAGNOSIS -> changeVisit { it.copy(diagnosis = SpokenText.append(it.diagnosis, text, ", ")) }
            VoiceTarget.NOTES -> changeVisit { it.copy(notes = SpokenText.append(it.notes, text, " ")) }
            VoiceTarget.MEDICINE -> medicineQuery = text.trimEnd('.')
            VoiceTarget.TEST -> voiceTestText = text
        }
        lastSpoken = target
    }

    /** Built only from the clinic's own word lists, never from a patient's record. */
    private suspend fun hintFor(target: VoiceTarget, language: SpokenLanguage): String {
        if (language != SpokenLanguage.ENGLISH) return ""
        return when (target) {
            VoiceTarget.MEDICINE -> SpokenText.hint("Prescription in an Indian clinic.", repo.dao.allMedicines().sortedByDescending { it.timesUsed }.map { it.name })
            VoiceTarget.COMPLAINT -> SpokenText.hint("Complaint in an Indian clinic.", repo.dao.allQuickPicks().filter { it.kind == QuickPick.COMPLAINT }.map { it.text })
            VoiceTarget.DIAGNOSIS -> SpokenText.hint("Diagnosis in an Indian clinic.", repo.dao.allQuickPicks().filter { it.kind == QuickPick.DIAGNOSIS }.map { it.text })
            else -> "Doctor's note in an Indian clinic."
        }
    }

    fun saveVoiceAccount(id: String, token: String): Boolean {
        val account = VoiceAccount.parse(id, token) ?: return false
        app.vault.voiceAccount = account
        voiceReady = true
        voiceTestText = null
        message = "Voice is set up. Try it now."
        return true
    }

    fun removeVoiceAccount() { cancelVoice(); app.vault.voiceAccount = null; voiceReady = false; voiceTestText = null }

    // --- Settings ----------------------------------------------------------------------------

    fun addQuickPick(kind: String, text: String) = run(null) { repo.addQuickPick(kind, text) }
    fun deleteQuickPick(p: QuickPick) = run(null) { repo.deleteQuickPick(p) }
    fun saveMedicine(m: Medicine) = run(null) { repo.saveMedicine(m) }
    fun deleteMedicine(m: Medicine) = run(null) { repo.deleteMedicine(m) }

    fun driveConnected() {
        app.backupState.setDriveOn(true)
        backups.schedule()
        backUpNow()
    }

    fun disconnectDrive() { app.backupState.setDriveOn(false); backups.unschedule() }
    fun backUpNow() = run("Backing up") { backups.toDrive(); message = "Backup finished." }
    fun backUpTo(target: Uri) = run("Backing up") { backups.toFile(target); message = "Backup copy saved." }

    /** Runs [work] one at a time and shows any failure, so nothing fails silently. */
    private fun run(label: String?, work: suspend () -> Unit): Job = viewModelScope.launch {
        if (busy != null) return@launch
        if (label != null) busy = label
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = e.message ?: "Something went wrong. Nothing was saved."
        } finally {
            if (label != null) busy = null
        }
    }

    companion object {
        const val IDLE_LOCK_MS = 5 * 60_000L
        const val AWAY_LOCK_MS = 60_000L
    }
}
