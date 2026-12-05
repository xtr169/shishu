package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable data class MethodObservation(val problemIndex: Int, val printedNumber: String? = null, val methodId: String,
    val segmentId: String, val quote: String, val outcome: MethodOutcome, val reason: String, val assistanceQuote: String = "")

internal object MethodObservationInput {
    val uuid = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    const val TYPED = "work"
    fun enabled(s: Snapshot) = s.preferences.run { memoryEnabled && autoMethodEvidence && autoConsent && autoAnalysis }
    fun allowed(s: Snapshot, task: StudyTask) = enabled(s) && task.automatic && task.kind == TaskKind.ORGANIZE &&
        task.methodConsentEpoch == s.preferences.methodConsentEpoch && s.receipts.any { it.taskId == task.id && it.transcriptionAllowed && it.sourceId == task.itemId }

    fun scope(s: Snapshot, task: StudyTask) = if (!allowed(s, task)) emptyMap() else KnowledgeRequests.nodes(s, task)
        .filter { it.scorable }.associate { it.id to it.revision }

    fun read(document: JsonObject, count: Int): List<MethodObservation> {
        val entries = document["methodObservations"] as? JsonArray ?: return emptyList()
        if (entries.size > 12 * 8) return emptyList()
        return entries.mapNotNull { entry -> runCatching { codec.decodeFromJsonElement<MethodObservation>(entry) }.getOrNull()?.takeIf {
            it.problemIndex in 0 until count && (it.printedNumber == null || it.printedNumber.matches(Regex("[0-9]{1,4}"))) && uuid.matches(it.methodId) &&
                (uuid.matches(it.segmentId) || it.segmentId == TYPED) && it.quote.isNotBlank() && it.quote.length in 2..2000 &&
                it.reason.isNotBlank() && it.reason.length in 4..1000 && it.assistanceQuote.length <= 160
        } }.groupBy { it.problemIndex }.values.filter { it.size <= 8 }.flatten()
    }

    fun checkpoint(raw: String, scope: Set<String>): String {
        if (raw.isBlank()) return raw
        val document = codec.parseToJsonElement(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()).jsonObject
        if ("methodObservations" !in document) return raw
        val rows = if (scope.isEmpty()) emptyList() else read(document, (document["items"] as? JsonArray)?.size ?: 0).filter { it.methodId in scope }
        return JsonObject((document - "methodObservations") + if (rows.isEmpty()) emptyMap() else mapOf("methodObservations" to codec.encodeToJsonElement(rows))).toString()
    }

    fun revoke(before: Snapshot, s: Snapshot): Snapshot {
        val epoch = maxOf(before.preferences.methodConsentEpoch, s.preferences.methodConsentEpoch) + 1
        val receipts = s.receipts.mapNotNull { it.taskId }.toSet()
        val observedReviews = s.dialogues.filter { dialogue -> dialogue.fields.any { it.kind == ReviewKind.METHOD_ATTEMPT && it.value.performances.any { row -> row.source != null } } }.map { it.id }.toSet()
        val previous = s.tasks.associateBy { it.id }
        val tasks = s.tasks.map { task -> when {
            task.dialogueId in observedReviews -> task.copy(artifact = "", checkArtifact = "")
            task.id in receipts -> task.copy(methodConsentEpoch = null, methodScope = emptyMap(), artifact = runCatching { checkpoint(task.artifact, emptySet()) }.getOrDefault(""))
            else -> task
        } }
        val byTask = tasks.associateBy { it.id }; val messages = s.tasks.filter { it.id in receipts && it.methodConsentEpoch != null || it.dialogueId in observedReviews }.map { it.responseId }.toSet()
        return s.copy(tasks = tasks, preferences = s.preferences.copy(methodConsentEpoch = epoch), messages = Learning.invalidateSummaries(s).filterNot { it.id in messages },
            receipts = s.receipts.map { receipt -> val task = byTask[receipt.taskId]
                val old = previous[receipt.taskId]
                if (receipt.responseDigest.isEmpty() || task == null || old == null || old.artifact == task.artifact || receipt.responseDigest != transcriptDigest(old.artifact)) receipt
                else receipt.copy(responseDigest = transcriptDigest(task.artifact)) },
            dialogues = s.dialogues.map { dialogue -> dialogue.copy(invalidReason = if (dialogue.id in observedReviews) "方法观察授权已撤回，旧提议不可应用" else dialogue.invalidReason,
                edits = if (dialogue.id in observedReviews) dialogue.edits.filterNot { edit -> dialogue.fields.any { it.kind == ReviewKind.METHOD_ATTEMPT && it.id == edit.change.fieldId } } else dialogue.edits,
                fields = dialogue.fields.map { field ->
                if (field.kind == ReviewKind.WORK || field.kind == ReviewKind.METHOD_ATTEMPT) field.copy(evidenceAllowed = false) else field }) })
    }
}
