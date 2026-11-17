package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

@Serializable data class SavedAnswer(val text: String, val citations: List<String> = emptyList(), val review: String = "")
object TaskResults {
    fun saveStage(s: Snapshot, id: String, lease: String, artifact: String, stage: TaskStage, check: Boolean = false): Snapshot {
        if (!TaskQueue.owns(s, id, lease)) return s
        require(artifact.length <= 200000)
        val t = s.tasks.first { it.id == id }
        return TaskQueue.update(s, t.copy(artifact = if (check) t.artifact else artifact,
            checkArtifact = if (check) artifact.take(80000) else t.checkArtifact, stage = stage,
            status = TaskStatus.QUEUED, lease = "", attempts = 0, nextAttemptAt = 0, updatedAt = now()))
    }
    fun finish(s: Snapshot, id: String, lease: String): Snapshot {
        if (!TaskQueue.owns(s, id, lease)) return s
        val t = s.tasks.first { it.id == id }
        if (t.kind == TaskKind.ORGANIZE) return AnalysisPipeline.apply(s, id, lease)
        var next = s
        when(t.kind) {
            TaskKind.VARIANT -> { StructuredOutput.variant(t.artifact); require(t.checkArtifact.isNotBlank()) }
            TaskKind.MEMORY -> { val m = StructuredOutput.memory(t.artifact, s); require(m.itemId == t.itemId) }
            else -> {
                val answer = codec.decodeFromString<SavedAnswer>(t.artifact)
                require(answer.text.length in 1..80000 && answer.citations.all { c -> s.items.any { it.id == c } })
                next = s.copy(messages = s.messages.map { if (it.id == t.responseId) it.copy(text = answer.text, citations = answer.citations, status = "完成") else it })
            }
        }
        return TaskQueue.update(next, t.copy(status = TaskStatus.COMPLETED, stage = TaskStage.DONE, lease = "", updatedAt = now(), error = ""))
    }
}
