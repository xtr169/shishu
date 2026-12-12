package cn.shishu.study.ui

import cn.shishu.core.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.net.InetAddress
import java.sql.DriverManager

internal class ReaderStoreProbe(seed: Snapshot) : AutoCloseable {
    private val db = DriverManager.getConnection("jdbc:sqlite::memory:")
    private val server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0); enqueue(MockResponse().setBody("ok")) }
    init { db.createStatement().use { it.execute("CREATE TABLE records(type TEXT,id TEXT,owner TEXT,payload TEXT)") }; write(seed) }
    val before = read()
    val baseline = changes()
    val requests get() = server.requestCount
    private fun write(snapshot: Snapshot) {
        db.createStatement().use { it.executeUpdate("DELETE FROM records") }
        db.prepareStatement("INSERT INTO records VALUES(?,?,?,?)").use { statement ->
            for (row in RecordCodec.encode(snapshot)) {
                statement.setString(1, row.type); statement.setString(2, row.id); statement.setString(3, row.owner)
                statement.setString(4, row.payload); statement.executeUpdate()
            }
        }
    }
    fun read() = RecordCodec.decode(db.createStatement().use { statement -> statement.executeQuery("SELECT * FROM records").use { rows ->
        buildList { while (rows.next()) add(LogicalRecord(rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4))) }
    } })
    fun changes() = db.createStatement().use { it.executeQuery("SELECT total_changes()").use { rows -> rows.next(); rows.getInt(1) } }
    fun resend(message: Message) {
        server.url("/synthetic").toUrl().openStream().use { it.readBytes() }
        write(before.copy(messages = before.messages + message.copy(id = newId())))
    }
    override fun close() { db.close(); server.shutdown() }
}
