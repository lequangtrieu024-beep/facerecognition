package com.example.facerecognition.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "persons")
data class PersonEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB)
    val embedding: ByteArray,
    @ColumnInfo(name = "sample_count")
    val sampleCount: Int,
    @ColumnInfo(name = "avatar_jpeg", typeAffinity = ColumnInfo.BLOB)
    val avatarJpeg: ByteArray? = null,
)

@Entity(tableName = "recognition_logs")
data class RecognitionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,
    @ColumnInfo(name = "person_name")
    val personName: String,
    @ColumnInfo(name = "cosine_score")
    val cosineScore: Float,
    @ColumnInfo(name = "is_match")
    val isMatch: Boolean,
    @ColumnInfo(name = "is_spoof")
    val isSpoof: Boolean,
    @ColumnInfo(name = "spoof_label")
    val spoofLabel: String = "",
    @ColumnInfo(name = "source_mode")
    val sourceMode: String = "CAMERA",
)

@Dao
interface PersonDao {
    @Query("SELECT * FROM persons ORDER BY id DESC")
    fun getAllFlow(): Flow<List<PersonEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(person: PersonEntity): Long

    @Query("UPDATE persons SET name = :newName WHERE id = :id")
    suspend fun updateName(id: Long, newName: String)

    @Query("UPDATE persons SET embedding = :embedding, sample_count = :sampleCount, avatar_jpeg = :avatarJpeg WHERE id = :id")
    suspend fun updateTemplates(id: Long, embedding: ByteArray, sampleCount: Int, avatarJpeg: ByteArray?)

    @Query("DELETE FROM persons WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface RecognitionLogDao {
    @Query("SELECT * FROM recognition_logs ORDER BY timestamp_ms DESC LIMIT :limit")
    fun getRecentFlow(limit: Int = 200): Flow<List<RecognitionLogEntity>>

    @Insert
    suspend fun insert(log: RecognitionLogEntity): Long

    @Query("DELETE FROM recognition_logs")
    suspend fun clearAll()
}

@Database(
    entities = [PersonEntity::class, RecognitionLogEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun personDao(): PersonDao
    abstract fun recognitionLogDao(): RecognitionLogDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE persons ADD COLUMN avatar_jpeg BLOB")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recognition_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timestamp_ms` INTEGER NOT NULL,
                        `person_name` TEXT NOT NULL,
                        `cosine_score` REAL NOT NULL,
                        `is_match` INTEGER NOT NULL,
                        `is_spoof` INTEGER NOT NULL,
                        `spoof_label` TEXT NOT NULL,
                        `source_mode` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "face_recognition.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
