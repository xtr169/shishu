package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

@Serializable data class SavedAnswer(val text: String, val citations: List<String> = emptyList(), val review: String = "")
object TaskResults {
    fun variantItemId(taskId: String): String = java.util.UUID.nameUUIDFromBytes("variant-result:$taskId".toByteArray()).toString()
    fun saveVariant(s: Snapshot, id: String): Snapshot {
        val task = s.tasks.first { it.id == id }
        val generatedId = variantItemId(id)
        if (s.items.any { it.id == generatedId }) return s
        require(task.kind == TaskKind.VARIANT && task.status == TaskStatus.COMPLETED && TaskQueue.validInput(s, task)) { "结果尚未完成或来源已变更，请重新生成" }
        val variant = StructuredOutput.variant(task.artifact)
        val source = s.item(requireNotNull(task.itemId))
        val item = Item(id = generatedId, title = variant.title, text = variant.text, answer = variant.answer, generated = true, needsCheck = true,
            trainingGoal = variant.trainingGoal, verification = "模型复核过，待人工核验", checkReport = task.checkArtifact,
            sourceIds = listOf(source.id), knowledge = source.knowledge, methods = source.methods, collection = ItemCollection.SAVED)
        return TaskQueue.update(s.saveItem(item), task.copy(artifact = "", checkArtifact = ""))
    }
    fun acceptMemory(s: Snapshot, id: String): Snapshot {
        val task = s.tasks.first { it.id == id }
        require(task.kind == TaskKind.MEMORY && task.status == TaskStatus.COMPLETED && TaskQueue.validInput(s, task)) { "候选来源已变化，请重新生成" }
        val candidate = StructuredOutput.memory(task.artifact, s).copy(userEdited = true)
        require(candidate.itemId == task.itemId)
        return TaskQueue.update(s.copy(memories = s.memories + candidate,
            preferences = s.preferences.copy(contextEpoch = maxOf(now(), s.preferences.contextEpoch + 1))), task.copy(artifact = ""))
    }

    fun saveStage(s: Snapshot, id: String, lease: String, artifact: String, stage: TaskStage, check: Boolean = false): Snapshot {
        if (!TaskQueue.owns(s, id, lease)) return s
        OutputPolicy.requireArtifact(artifact)
        if (check) OutputPolicy.requireText(artifact)
        val t = s.tasks.first { it.id == id }
        val saved = if (t.kind in setOf(TaskKind.ORGANIZE, TaskKind.VARIANT, TaskKind.MEMORY, TaskKind.REVIEW, TaskKind.KNOWLEDGE)) s.copy(messages = s.messages.map {
            if (it.id == t.responseId) it.copy(status = "本阶段原始回应已接收；非辅导讲解") else it
        }) else s
        val stored = if (!check && t.kind == TaskKind.ORGANIZE && s.receipts.any { it.taskId == id })
            MethodObservationInput.checkpoint(artifact, if (MethodObservationInput.allowed(s, t)) t.methodScope.keys else emptySet()) else artifact
        return TaskQueue.update(saved, t.copy(artifact = if (check) t.artifact else stored,
            checkArtifact = if (check) artifact else t.checkArtifact, stage = stage,
            status = TaskStatus.QUEUED, lease = "", attempts = 0, nextAttemptAt = 0, updatedAt = now()))
    }
    fun finish(s: Snapshot, id: String, lease: String): Snapshot {
        if (!TaskQueue.owns(s, id, lease)) return s
        val t = s.tasks.first { it.id == id }
        if (t.kind == TaskKind.ORGANIZE) return AnalysisPipeline.apply(s, id, lease)
        if (t.kind == TaskKind.KNOWLEDGE) return KnowledgeRequests.finish(s, t, lease)
        if (t.kind == TaskKind.REVIEW) return Dialogues.finish(s, t, lease)
        var next = s
        when(t.kind) {
            TaskKind.VARIANT -> { StructuredOutput.variant(t.artifact); require(t.checkArtifact.isNotBlank()) }
            TaskKind.MEMORY -> { val m = StructuredOutput.memory(t.artifact, s); require(m.itemId == t.itemId) }
            else -> {
                val answer = codec.decodeFromString<SavedAnswer>(t.artifact)
                require(answer.text.isNotEmpty() && OutputPolicy.validText(answer.text) && answer.citations.all { c -> s.items.any { it.id == c } })
                next = s.copy(messages = s.messages.map { if (it.id == t.responseId) it.copy(text = answer.text, citations = answer.citations, review = answer.review, status = "完成") else it })
            }
        }
        return TaskQueue.update(next, t.copy(artifact = if (t.kind in setOf(TaskKind.VARIANT, TaskKind.MEMORY)) t.artifact else "", status = TaskStatus.COMPLETED, stage = TaskStage.DONE, lease = "", updatedAt = now(), error = ""))
    }
}
