package cn.shishu.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

/** Room's stable records table format, also exercised against a host SQLite database. */
data class LogicalRecord(val type: String, val id: String, val owner: String?, val payload: String)
object RecordCodec {
    fun encode(s: Snapshot): List<LogicalRecord> = buildList {
        s.items.forEach { add(LogicalRecord("item", it.id, null, codec.encodeToString(it))) }
        s.media.forEach { add(LogicalRecord("media", it.id, null, codec.encodeToString(it))) }
        s.links.forEach { add(LogicalRecord("link", "${it.itemId}/${it.mediaId}/${it.role}", it.itemId, codec.encodeToString(it))) }
        s.events.forEach { add(LogicalRecord("event", it.id, it.itemId, codec.encodeToString(it))) }
        s.memories.forEach { add(LogicalRecord("memory", it.id, it.itemId, codec.encodeToString(it))) }
        s.messages.forEach { add(LogicalRecord("message", it.id, it.itemId, codec.encodeToString(it))) }
        s.jobs.forEach { add(LogicalRecord("job", it.id, it.itemId, codec.encodeToString(it))) }
        s.providers.forEach { add(LogicalRecord("provider", it.id, null, codec.encodeToString(it))) }
        s.reviews.forEach { add(LogicalRecord("review", it.id, null, codec.encodeToString(it))) }
        s.knowledgePoints.forEach { add(LogicalRecord("knowledge", it.id, null, codec.encodeToString(it))) }
        s.knowledgeLinks.forEach { add(LogicalRecord("knowledge_link", "${it.itemId}/${it.knowledgeId}/${it.role}", it.itemId, codec.encodeToString(it))) }
        s.analyses.forEach { add(LogicalRecord("analysis", it.id, it.itemId, codec.encodeToString(it))) }
        s.tasks.forEach { add(LogicalRecord("task", it.id, it.itemId, codec.encodeToString(it))) }
        add(LogicalRecord("preferences", "settings", null, codec.encodeToString(s.preferences)))
        add(LogicalRecord("schema", "version", null, s.schema.toString()))
    }
    fun decode(rows: List<LogicalRecord>): Snapshot {
        fun payloads(type: String) = rows.filter { it.type == type }.map { it.payload }
        require(rows.all { it.type in setOf("item", "media", "link", "event", "memory", "message", "job", "provider", "review", "preferences", "knowledge", "knowledge_link", "analysis", "task", "schema") }) { "未知数据库记录版本" }
        require(rows.map { it.type to it.id }.distinct().size == rows.size) { "重复数据库记录" }
        val s = Snapshot(schema = payloads("schema").singleOrNull()?.toInt() ?: 1,
            items = payloads("item").map { codec.decodeFromString(it) }, media = payloads("media").map { codec.decodeFromString(it) },
            links = payloads("link").map { codec.decodeFromString(it) }, events = payloads("event").map { codec.decodeFromString(it) },
            memories = payloads("memory").map { codec.decodeFromString(it) }, messages = payloads("message").map { codec.decodeFromString(it) },
            jobs = payloads("job").map { codec.decodeFromString(it) }, providers = payloads("provider").map { codec.decodeFromString(it) },
            reviews = payloads("review").map { codec.decodeFromString(it) },
            preferences = payloads("preferences").singleOrNull()?.let { codec.decodeFromString(it) } ?: Preferences(),
            knowledgePoints = payloads("knowledge").map { codec.decodeFromString(it) }, knowledgeLinks = payloads("knowledge_link").map { codec.decodeFromString(it) },
            analyses = payloads("analysis").map { codec.decodeFromString(it) }, tasks = payloads("task").map { codec.decodeFromString(it) })
        return Migrations.upgrade(s).also(Validation::snapshot)
    }
}
