package cn.shishu.study.data

import androidx.room.*

/** Typed logical records; Repository validates cross-record references before every transaction. */
@Entity(tableName = "records", primaryKeys = ["type", "id"], indices = [Index("type"), Index("owner")])
data class StoredRecord(val type: String, val id: String, val owner: String?, val payload: String)

@Dao interface StudyDao {
    @Query("SELECT * FROM records") suspend fun all(): List<StoredRecord>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(rows: List<StoredRecord>)
    @Query("DELETE FROM records") suspend fun clear()
}

@Database(entities = [StoredRecord::class], version = 1, exportSchema = true)
abstract class StudyDatabase : RoomDatabase() { abstract fun records(): StudyDao }
