package cn.shishu.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

/** Room's stable records table format, also exercised against a host SQLite database. */
data class LogicalRecord(val type: String, val id: String, val owner: String?, val payload: String)
object RecordCodec {
    fun encode(s: Snapshot): List<LogicalRecord> = Encoder().encode(s)
    /** Reuses unchanged logical records, avoiding whole-library JSON serialization per checkpoint. */
    class Encoder {
        private val cache = mutableMapOf<Pair<String, String>, Pair<Any, List<LogicalRecord>>>()
        fun encode(s: Snapshot): List<LogicalRecord> = buildList {
            val used = mutableSetOf<Pair<String, String>>()
            fun row(type: String, id: String, owner: String?, value: Any, payload: () -> String) {
                val key = type to id; used += key
                val entry = cache[key]?.takeIf { it.first == value } ?: (value to split(LogicalRecord(type, id, owner, payload()))).also { cache[key] = it }
                addAll(entry.second)
            }
            row("catalog_revision", "version", null, s.catalogRevision) { s.catalogRevision.toString() }
            s.knowledgeProposals.forEach { row("knowledge_proposal", it.id, it.taskId, it) { codec.encodeToString(it) } }
            s.knowledgeHistory.forEach { row("knowledge_history", it.id, it.proposalId, it) { codec.encodeToString(it) } }
            s.items.forEach { row("item", it.id, null, it) { codec.encodeToString(it) } }
            s.media.forEach { row("media", it.id, null, it) { codec.encodeToString(it) } }
            s.links.forEach { row("link", "${it.itemId}/${it.mediaId}/${it.role}", it.itemId, it) { codec.encodeToString(it) } }
            s.methodAttempts.forEach { row("method_attempt", it.id, it.itemId, it) { codec.encodeToString(it) } }
            s.methodLinks.forEach { row("method_link", "${it.itemId}/${it.methodId}", it.itemId, it) { codec.encodeToString(it) } }
            row("mastery_version", "version", null, s.masteryVersion) { s.masteryVersion.toString() }
            s.events.forEach { row("event", it.id, it.itemId, it) { codec.encodeToString(it) } }
            s.memories.forEach { row("memory", it.id, it.itemId, it) { codec.encodeToString(it) } }
            s.messages.forEach { row("message", it.id, it.itemId, it) { codec.encodeToString(it) } }
            s.jobs.forEach { row("job", it.id, it.itemId, it) { codec.encodeToString(it) } }
            s.providers.forEach { row("provider", it.id, null, it) { codec.encodeToString(it) } }
            s.reviews.forEach { row("review", it.id, null, it) { codec.encodeToString(it) } }
            s.knowledgePoints.forEach { row("knowledge", it.id, null, it) { codec.encodeToString(it) } }
            s.knowledgeLinks.forEach { row("knowledge_link", "${it.itemId}/${it.knowledgeId}/${it.role}", it.itemId, it) { codec.encodeToString(it) } }
            s.analyses.forEach { row("analysis", it.id, it.itemId, it) { codec.encodeToString(it) } }
            s.receipts.forEach { row("intake", it.id, it.sourceId, it) { codec.encodeToString(it) } }
            s.captures.forEach { row("capture", it.id, it.itemId, it) { codec.encodeToString(it) } }
            s.pendingImages.forEach { row("pending_image", it.id, it.itemId, it) { codec.encodeToString(it) } }
            s.dialogues.forEach { row("dialogue", it.id, it.itemId, it) { codec.encodeToString(it) } }
            s.reviewTurns.forEach { row("review_turn", it.id, it.dialogueId, it) { codec.encodeToString(it) } }
            s.tasks.forEach { row("task", it.id, it.itemId, it) { codec.encodeToString(it) } }
            row("preferences", "settings", null, s.preferences) { codec.encodeToString(s.preferences) }
            row("schema", "version", null, s.schema) { s.schema.toString() }
            cache.keys.retainAll(used)
        }
    }
    private fun split(row: LogicalRecord): List<LogicalRecord> {
        if (row.payload.length <= OutputPolicy.RECORD_CHARS) return listOf(row)
        val parts = mutableListOf<LogicalRecord>(); var start = 0
        while (start < row.payload.length) {
            var end = (start + OutputPolicy.RECORD_CHARS).coerceAtMost(row.payload.length)
            if (end < row.payload.length && row.payload[end - 1].isHighSurrogate()) end--
            parts += LogicalRecord("chunk:" + row.type, "${row.id}#${parts.size}", row.owner, row.payload.substring(start, end)); start = end
        }
        return parts
    }
    private fun join(rows: List<LogicalRecord>): List<LogicalRecord> {
        val regular = rows.filterNot { it.type.startsWith("chunk:") }
        val chunks = rows.filter { it.type.startsWith("chunk:") }.groupBy { it.type.removePrefix("chunk:") to it.id.substringBeforeLast('#') }
        return regular + chunks.map { (key, parts) ->
            val sorted = parts.sortedBy { it.id.substringAfterLast('#').toInt() }
            require(sorted.withIndex().all { (index, part) -> part.id.substringAfterLast('#').toInt() == index && part.owner == sorted.first().owner && part.payload.length <= OutputPolicy.RECORD_CHARS }) { "分块记录缺失或重复" }
            require(sorted.sumOf { OutputPolicy.bytes(it.payload) } <= OutputPolicy.WIRE_BYTES) { "分块记录过大" }
            LogicalRecord(key.first, key.second, sorted.first().owner, sorted.joinToString("") { it.payload })
        }
    }
    fun decode(stored: List<LogicalRecord>): Snapshot {
        val rows = join(stored)
        fun payloads(type: String) = rows.filter { it.type == type }.map { it.payload }
        require(rows.all { it.type in setOf("item", "media", "link", "event", "memory", "message", "job", "provider", "review", "preferences", "knowledge", "knowledge_link", "analysis", "task", "schema", "capture", "pending_image", "dialogue", "review_turn", "method_attempt", "method_link", "mastery_version", "catalog_revision", "knowledge_proposal", "knowledge_history", "intake") }) { "未知数据库记录版本" }
        require(rows.map { it.type to it.id }.distinct().size == rows.size) { "重复数据库记录" }
        val s = Snapshot(receipts = payloads("intake").map { codec.decodeFromString(it) }, catalogRevision = payloads("catalog_revision").singleOrNull()?.toLong() ?: 0,
            knowledgeProposals = payloads("knowledge_proposal").map { codec.decodeFromString(it) },
            knowledgeHistory = payloads("knowledge_history").map { codec.decodeFromString(it) }, methodAttempts = payloads("method_attempt").map { codec.decodeFromString(it) },
            methodLinks = payloads("method_link").map { codec.decodeFromString(it) },
            masteryVersion = payloads("mastery_version").singleOrNull()?.toInt() ?: 1, schema = payloads("schema").singleOrNull()?.toInt() ?: 1,
            items = payloads("item").map { codec.decodeFromString(it) }, media = payloads("media").map { codec.decodeFromString(it) },
            links = payloads("link").map { codec.decodeFromString(it) }, events = payloads("event").map { codec.decodeFromString(it) },
            memories = payloads("memory").map { codec.decodeFromString(it) }, messages = payloads("message").map { codec.decodeFromString(it) },
            jobs = payloads("job").map { codec.decodeFromString(it) }, providers = payloads("provider").map { codec.decodeFromString(it) },
            reviews = payloads("review").map { codec.decodeFromString(it) },
            preferences = payloads("preferences").singleOrNull()?.let { codec.decodeFromString(it) } ?: Preferences(),
            knowledgePoints = payloads("knowledge").map { codec.decodeFromString(it) }, knowledgeLinks = payloads("knowledge_link").map { codec.decodeFromString(it) },
            captures = payloads("capture").map { codec.decodeFromString(it) }, pendingImages = payloads("pending_image").map { codec.decodeFromString(it) },
            dialogues = payloads("dialogue").map { codec.decodeFromString(it) }, reviewTurns = payloads("review_turn").map { codec.decodeFromString(it) },
            analyses = payloads("analysis").map { codec.decodeFromString(it) }, tasks = payloads("task").map { codec.decodeFromString(it) })
        return Migrations.upgrade(s).also(Validation::snapshot)
    }
}
