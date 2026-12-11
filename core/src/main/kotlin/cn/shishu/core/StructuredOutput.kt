package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString

@Serializable data class OrganizedItem(val title: String, val text: String, val kind: ItemKind = ItemKind.QUESTION,
    val knowledge: List<String> = emptyList(), val methods: List<String> = emptyList(), val uncertainty: String = "", val printedNumber: String? = null,
    val bodyConfidence: Confidence? = null, val boundaryClear: Boolean = true)
@Serializable data class Organization(val items: List<OrganizedItem>)
@Serializable data class Variant(val title: String, val text: String, val trainingGoal: String, val answer: String)
@Serializable data class MemoryProposal(val itemId: String, val text: String, val eventIds: List<String>)

object StructuredOutput {
    fun memory(text: String, s: Snapshot): Memory {
        val proposal = codec.decodeFromString<MemoryProposal>(unwrap(text))
        return Memory(itemId = proposal.itemId, text = proposal.text, eventIds = proposal.eventIds).also { Learning.validateCandidate(s, it) }
    }
    private fun unwrap(text: String): String {
        require(text.length <= 200_000) { "结构化响应过大" }
        val value = text.trim()
        return if (value.startsWith("```json\n") && value.endsWith("```")) value.removePrefix("```json\n").removeSuffix("```").trim()
            else if (value.startsWith("```\n") && value.endsWith("```")) value.removePrefix("```\n").removeSuffix("```").trim() else value
    }
    fun organization(text: String, intake: Boolean = false): Organization = codec.decodeFromString<Organization>(unwrap(text)).also { result ->
        require(result.items.size in 1..12 && result.items.all { it.title.length <= 300 && (it.text.isNotBlank() || intake && !it.boundaryClear) && it.text.length <= 60_000 &&
            it.bodyConfidence != Confidence.CONFIRMED && (it.printedNumber == null || it.printedNumber.matches(Regex("[0-9]{1,4}"))) && it.knowledge.size <= 20 && it.methods.size <= 20 && (it.knowledge + it.methods).all { label -> label.length in 1..60 && label.isNotBlank() } && it.uncertainty.length <= 3000 }) { "整理结果缺少正文、超出范围或包含不允许的确认" }
    }
    fun variant(text: String): Variant = codec.decodeFromString<Variant>(unwrap(text)).also {
        require(it.title.isNotBlank() && it.title.length <= 300 && it.text.isNotBlank() && it.text.length <= 60_000 &&
            it.trainingGoal.isNotBlank() && it.trainingGoal.length <= 2000 && it.answer.isNotBlank() && it.answer.length <= 60_000) { "变式条件、目标或答案不完整" }
    }
    fun apply(s: Snapshot, jobId: String, proposal: Organization): Snapshot {
        require(s.jobs.firstOrNull { it.id == jobId }?.itemId?.let { !Captures.blocked(s, it) } == true) { "请先完成收录再应用整理结果" }
        val job = s.jobs.first { it.id == jobId }; val original = s.item(job.itemId)
        require(job.state == JobState.SUCCEEDED) { "整理任务尚未完成" }
        val result = if (proposal.items.size == 1) {
            val p = proposal.items.single()
            s.saveItem(original.copy(title = p.title, text = p.text, kind = p.kind, knowledge = p.knowledge, methods = p.methods,
                needsCheck = true, uncertainty = p.uncertainty.ifBlank { "模型整理完成，仍需对照原图人工校正" }))
        } else {
            val children = proposal.items.map { p -> Item(title = p.title, text = p.text, kind = p.kind, knowledge = p.knowledge,
                methods = p.methods, needsCheck = true, uncertainty = p.uncertainty, sourceIds = listOf(original.id),
                source = original.source, reason = original.reason, work = if (original.autoOwns(ReviewKind.WORK)) "" else original.work,
                annotation = if (original.autoOwns(ReviewKind.ANNOTATION)) "" else original.annotation) }
            s.copy(items = s.items.map { if (it.id == original.id) it.copy(archived = true) else it } + children,
                links = s.links + children.flatMap { child -> s.links.filter { it.itemId == original.id }.map { it.copy(itemId = child.id) } })
        }
        return result.copy(jobs = result.jobs.map { if (it.id == jobId) it.copy(proposal = "", error = "已由用户确认应用") else it })
    }
}
