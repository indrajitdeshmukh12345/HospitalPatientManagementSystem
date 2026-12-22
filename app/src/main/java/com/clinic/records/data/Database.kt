package com.clinic.records.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Serializable
@Entity(tableName = "patients", indices = [Index("phoneDigits"), Index("updatedAt")])
data class Patient(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val phone: String = "",
    /** Last ten digits, so +91 and leading zeros do not hide a match. */
    val phoneDigits: String = "",
    /** Lower case with a leading space, so a search can match the start of any word. */
    val searchName: String = "",
    val birthEpochDay: Long? = null,
    val sex: String = "",
    val allergies: String = "",
    val conditions: String = "",
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
@Entity(
    tableName = "visits",
    foreignKeys = [ForeignKey(Patient::class, ["id"], ["patientId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("patientId", "visitedAt")],
)
data class Visit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val patientId: Long,
    val visitedAt: Long,
    val contentJson: String,
    val updatedAt: Long,
    /** 0 until the visit is corrected. */
    val corrections: Int = 0,
)

/** What a visit said before a correction replaced it. Rows here are never changed or deleted. */
@Serializable
@Entity(
    tableName = "visit_versions",
    foreignKeys = [ForeignKey(Visit::class, ["id"], ["visitId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("visitId")],
)
data class VisitVersion(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val visitId: Long,
    val contentJson: String,
    /** When this wording was written. */
    val writtenAt: Long,
    val replacedAt: Long,
)

/** An unfinished visit. [visitId] is 0 for a new visit, or the saved visit being corrected. */
@Serializable
@Entity(
    tableName = "drafts",
    primaryKeys = ["patientId", "visitId"],
    foreignKeys = [ForeignKey(Patient::class, ["id"], ["patientId"], onDelete = ForeignKey.CASCADE)],
)
data class Draft(val patientId: Long, val visitId: Long, val contentJson: String, val updatedAt: Long)

@Serializable
@Entity(tableName = "quick_picks", indices = [Index("kind", "text", unique = true)])
data class QuickPick(@PrimaryKey(autoGenerate = true) val id: Long = 0, val kind: String, val text: String, val position: Int) {
    companion object {
        const val COMPLAINT = "complaint"
        const val DIAGNOSIS = "diagnosis"
    }
}

@Serializable
@Entity(tableName = "medicines", indices = [Index("name", unique = true)])
data class Medicine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    /** Separated by "|". */
    val strengths: String = "",
    val timesUsed: Int = 0,
) {
    val strengthList: List<String> get() = strengths.split("|").map { it.trim() }.filter { it.isNotEmpty() }
}

data class PatientRow(@Embedded val patient: Patient, val lastVisitAt: Long?)
data class DraftRow(@Embedded val draft: Draft, val name: String)

@Dao
interface ClinicDao {
    @Query(
        """
        SELECT p.*, (SELECT MAX(visitedAt) FROM visits v WHERE v.patientId = p.id) AS lastVisitAt
        FROM patients p
        WHERE p.searchName LIKE '% ' || :first || '%' ESCAPE '\'
          AND p.searchName LIKE '% ' || :second || '%' ESCAPE '\'
        ORDER BY p.name COLLATE NOCASE LIMIT 60
        """,
    )
    fun searchByName(first: String, second: String): Flow<List<PatientRow>>

    @Query(
        """
        SELECT p.*, (SELECT MAX(visitedAt) FROM visits v WHERE v.patientId = p.id) AS lastVisitAt
        FROM patients p WHERE p.phoneDigits LIKE '%' || :digits || '%'
        ORDER BY p.name COLLATE NOCASE LIMIT 60
        """,
    )
    fun searchByPhone(digits: String): Flow<List<PatientRow>>

    @Query(
        """
        SELECT p.*, (SELECT MAX(visitedAt) FROM visits v WHERE v.patientId = p.id) AS lastVisitAt
        FROM patients p ORDER BY MAX(p.updatedAt, COALESCE(lastVisitAt, 0)) DESC LIMIT 30
        """,
    )
    fun recentPatients(): Flow<List<PatientRow>>

    @Query("SELECT * FROM patients WHERE id = :id") fun patient(id: Long): Flow<Patient?>
    @Query("SELECT * FROM patients WHERE id = :id") suspend fun patientOnce(id: Long): Patient?
    @Query("SELECT * FROM patients WHERE phoneDigits = :digits AND id != :exceptId ORDER BY name")
    suspend fun patientsWithPhone(digits: String, exceptId: Long): List<Patient>
    @Insert suspend fun insertPatient(p: Patient): Long
    @Update suspend fun updatePatient(p: Patient)

    @Query("SELECT * FROM visits WHERE patientId = :patientId ORDER BY visitedAt DESC, id DESC")
    fun visits(patientId: Long): Flow<List<Visit>>
    @Query("SELECT * FROM visits WHERE patientId = :patientId ORDER BY visitedAt DESC, id DESC")
    suspend fun visitsOnce(patientId: Long): List<Visit>
    @Query("SELECT * FROM visits WHERE id = :id") suspend fun visit(id: Long): Visit?
    @Insert suspend fun insertVisit(v: Visit): Long
    @Update suspend fun updateVisit(v: Visit)
    @Insert suspend fun insertVersion(v: VisitVersion)
    @Query("SELECT * FROM visit_versions WHERE visitId = :visitId ORDER BY replacedAt DESC, id DESC")
    suspend fun versions(visitId: Long): List<VisitVersion>

    @Upsert suspend fun upsertDraft(d: Draft)
    @Query("SELECT * FROM drafts WHERE patientId = :patientId AND visitId = :visitId")
    suspend fun draft(patientId: Long, visitId: Long): Draft?
    @Query("DELETE FROM drafts WHERE patientId = :patientId AND visitId = :visitId")
    suspend fun deleteDraft(patientId: Long, visitId: Long)
    @Query("SELECT d.*, p.name AS name FROM drafts d JOIN patients p ON p.id = d.patientId ORDER BY d.updatedAt DESC")
    fun drafts(): Flow<List<DraftRow>>

    @Query("SELECT * FROM quick_picks ORDER BY kind, position, id") fun quickPicks(): Flow<List<QuickPick>>
    @Query("SELECT COALESCE(MAX(position), 0) + 1 FROM quick_picks WHERE kind = :kind") suspend fun nextPosition(kind: String): Int
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertQuickPicks(p: List<QuickPick>)
    @Delete suspend fun deleteQuickPick(p: QuickPick)

    @Query("SELECT * FROM medicines ORDER BY name COLLATE NOCASE") fun medicines(): Flow<List<Medicine>>
    @Query("SELECT * FROM medicines WHERE name = :name COLLATE NOCASE") suspend fun medicineNamed(name: String): Medicine?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertMedicines(m: List<Medicine>)
    @Update suspend fun updateMedicine(m: Medicine)
    @Delete suspend fun deleteMedicine(m: Medicine)

    // Backup reads in pages, so a few years of records never have to fit in memory.
    @Query("SELECT * FROM patients WHERE id > :after ORDER BY id LIMIT :limit") suspend fun patientPage(after: Long, limit: Int): List<Patient>
    @Query("SELECT * FROM visits WHERE id > :after ORDER BY id LIMIT :limit") suspend fun visitPage(after: Long, limit: Int): List<Visit>
    @Query("SELECT * FROM visit_versions WHERE id > :after ORDER BY id LIMIT :limit") suspend fun versionPage(after: Long, limit: Int): List<VisitVersion>
    @Query("SELECT * FROM drafts") suspend fun allDrafts(): List<Draft>
    @Query("SELECT * FROM quick_picks") suspend fun allQuickPicks(): List<QuickPick>
    @Query("SELECT * FROM medicines") suspend fun allMedicines(): List<Medicine>
    @Query("SELECT COUNT(*) FROM patients") suspend fun patientCount(): Int
    @Query("SELECT COUNT(*) FROM visits") suspend fun visitCount(): Int
    @Query("DELETE FROM quick_picks") suspend fun clearQuickPicks()
    @Query("DELETE FROM medicines") suspend fun clearMedicines()
}

@Database(
    entities = [Patient::class, Visit::class, VisitVersion::class, Draft::class, QuickPick::class, Medicine::class],
    version = 1,
    exportSchema = true,
)
abstract class ClinicDatabase : RoomDatabase() {
    abstract fun dao(): ClinicDao

    companion object {
        const val FILE = "clinic.db"

        /** [key] is 32 random bytes. Passed as a raw key, so opening the database is fast. */
        fun openEncrypted(context: Context, key: ByteArray): ClinicDatabase {
            System.loadLibrary("sqlcipher")
            val hex = key.joinToString("") { "%02x".format(it) }
            return Room.databaseBuilder(context, ClinicDatabase::class.java, FILE)
                .openHelperFactory(SupportOpenHelperFactory("x'$hex'".toByteArray(Charsets.US_ASCII)))
                .build()
        }
    }
}
