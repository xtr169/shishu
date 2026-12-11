package cn.shishu.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.sql.DriverManager

internal class IntakeSqliteStore(initial: Snapshot) : AutoCloseable {
    private val file = Files.createTempFile("intake-", ".sqlite").toFile()
    private fun connection() = DriverManager.getConnection("jdbc:sqlite:${file.path}")
    var writes = 0; private set
    var fail = false
    init {
        connection().use { it.createStatement().execute("CREATE TABLE records(type TEXT,id TEXT,owner TEXT,payload TEXT,PRIMARY KEY(type,id))") }
        persist(initial)
    }
    private fun persist(snapshot: Snapshot) = connection().use { db ->
        db.autoCommit = false
        db.createStatement().execute("DELETE FROM records")
        db.prepareStatement("INSERT INTO records VALUES(?,?,?,?)").use { statement ->
            for (row in RecordCodec.encode(snapshot)) {
                statement.setString(1,row.type); statement.setString(2,row.id); statement.setString(3,row.owner); statement.setString(4,row.payload); statement.addBatch()
            }
            statement.executeBatch()
        }
        check(!fail) { "模拟事务提交失败" }; db.commit(); writes++
    }
    fun read(): Snapshot = connection().use { db -> db.createStatement().executeQuery("SELECT * FROM records").use { rows ->
        RecordCodec.decode(buildList { while (rows.next()) add(LogicalRecord(rows.getString(1),rows.getString(2),rows.getString(3),rows.getString(4))) })
    } }
    private fun commit(candidate: Snapshot) = persist(TaskQueue.reconcile(read(), candidate).also(Validation::snapshot))
    fun change(command: (Snapshot) -> Snapshot): Snapshot { commit(command(read())); return read() }
    fun confirm(request: ReviewConfirmation) = runBlocking { request.submit(::read) { commit(it) } }
    fun correct(request: IntakeCorrection) = runBlocking { request.submit(::read) { commit(it) } }
    override fun close() { file.delete() }
}
