package cn.shishu.core

object Assessments {
    fun evidence(s: Snapshot, topicId: String): List<LearningEvent> {
        if (!s.preferences.memoryEnabled) return emptyList()
        return s.evidenceEvents().filter { topicId in it.topicIds }.sortedBy { it.time }
    }
    fun topic(s: Snapshot, id: String): TopicAssessment {
        val evidence = evidence(s, id)
        // One latest meaningful performance per distinct item; attempts/understanding never erase failure or prove mastery.
        val performances = evidence.filter { it.kind in setOf(EvidenceKind.STUCK, EvidenceKind.INDEPENDENT_CORRECT, EvidenceKind.CORRECTION) }
        val latestByItem = performances.groupBy { sampleKey(s, it.itemId) }.values.mapNotNull { it.maxByOrNull { e -> e.time } }
        val successes = latestByItem.filter { it.kind == EvidenceKind.INDEPENDENT_CORRECT && it.hintLevel == 0 }
        val failures = latestByItem.filter { it.kind == EvidenceKind.STUCK }
        val lastSuccess = successes.maxOfOrNull { it.time }
        val lastFailure = failures.maxOfOrNull { it.time }
        val days = successes.map { it.time / 86_400_000 }.distinct().size
        val state = when {
            successes.size >= 2 && days >= 2 && (lastFailure == null || lastSuccess!! > lastFailure) -> TopicState.REPEATEDLY_VERIFIED
            successes.isNotEmpty() && (lastFailure == null || lastSuccess!! > lastFailure) -> TopicState.IMPROVING
            failures.isNotEmpty() -> TopicState.CONSOLIDATE
            else -> TopicState.INSUFFICIENT
        }
        val reason = when(state) {
            TopicState.INSUFFICIENT -> "还没有足够的具体作答证据；涉及知识或自述看懂不代表掌握。"
            TopicState.CONSOLIDATE -> "${failures.size} 道不同题目有有效卡点证据；只指向此知识，不扩展到整个章节。"
            TopicState.IMPROVING -> "近期 ${successes.size} 道不同题目记录独立做对，建议换题再验证。"
            TopicState.REPEATEDLY_VERIFIED -> "${successes.size} 道不同题目、${days} 个日期记录无提示独立做对。"
        }
        val provenance = if (successes.any { it.origin in setOf(EvidenceOrigin.SELF_REPORT, EvidenceOrigin.LEGACY) }) " 含用户自述独立做对，未经模型阅卷。" else ""
        return TopicAssessment(id, state, evidence.map { it.id }, evidence.map { sampleKey(s, it.itemId) }.distinct().size,
            successes.size, lastSuccess, reason + provenance,
            if (lastSuccess != null && performances.any { it.kind == EvidenceKind.STUCK && it.time < lastSuccess }) "新独立表现已降低旧卡点的影响" else "继续积累可核对表现")
    }
    private fun sampleKey(s: Snapshot, itemId: String): String {
        val item = s.item(itemId)
        val mediaIds = s.links.filter { it.itemId == itemId }.map { it.mediaId }.toSet()
        val hashes = s.media.filter { it.id in mediaIds }.map { it.sha256 }.sorted()
        // Same original image upload remains one sample even if OCR wording varies. Split children use their distinct text.
        if (hashes.isNotEmpty() && item.sourceIds.isEmpty()) return "images:" + hashes.joinToString()
        if (item.text.isNotBlank()) return "text:" + normalize(item.text).replace(Regex("\\s+"), "")
        return "item:$itemId"
    }
    fun all(s: Snapshot): List<TopicAssessment> = if (!s.preferences.memoryEnabled) emptyList() else s.knowledgePoints.map { topic(s, it.id) }
    fun removeEvent(s: Snapshot, id: String): Snapshot = Learning.excludeEvent(s, id).let { next -> next.copy(events = next.events.filterNot { it.id == id }) }
    fun reviseEvent(s: Snapshot, id: String, topicIds: List<String>, kind: EvidenceKind, detail: String): Snapshot {
        require(detail.isNotBlank() && detail.length <= 6000 && topicIds.all { t -> s.knowledgePoints.any { it.id == t } })
        return s.copy(events = s.events.map { if (it.id == id) it.copy(topicIds = topicIds.distinct(), kind = kind, detail = detail,
            origin = EvidenceOrigin.USER_CORRECTION, analysisId = null, inputVersion = null, time = now()) else it },
            memories = s.memories.filterNot { id in it.eventIds }, messages = Learning.invalidateSummaries(s),
            preferences = s.preferences.copy(contextEpoch = maxOf(now(), s.preferences.contextEpoch + 1)))
    }
}
