package cn.shishu.study.data

import androidx.room.*

/** Typed logical records; Repository validates cross-record references before every transaction. */
@Entity(tableName = "records", primaryKeys = ["type", "id"], indices = [Index("type"), Index("owner")])
data class StoredRecord(val type: String, val id: String, val owner: String?, val payload: String)

@Dao interface StudyDao {
    @Query("SELECT * FROM records") suspend fun all(): List<StoredRecord>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(rows: List<StoredRecord>)
    @Query("DELETE FROM records WHERE type = :type AND id = :id") suspend fun delete(type: String, id: String)
}

@Database(entities = [StoredRecord::class], version = 7, exportSchema = true)
abstract class StudyDatabase : RoomDatabase() {
    abstract fun records(): StudyDao
    companion object {
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
        }
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
        }
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
        }
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
        }
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
        }
        // Physical records schema is unchanged. Logical payload migration runs atomically at initialize.
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
        }
    }
}
