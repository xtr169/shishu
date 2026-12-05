package cn.shishu.core

object Learning {
    fun append(s: Snapshot, e: LearningEvent, forSitting: String? = null): Snapshot {
        s.item(e.itemId)
        require(e.detail.isNotBlank() && e.detail.length <= 6000 && e.hintLevel in 0..10 && s.events.none { it.id == e.id }) { "学习记录内容或 ID 无效" }
        require(e.methodSittingId == null && (forSitting == null || forSitting == AutomaticMethods.currentSitting(s, e.itemId) && e.hintLevel > 0 &&
            e.origin == EvidenceOrigin.SELF_REPORT && e.analysisId == null)) { "作答或授权已变化，不能把提示关联到另一次作答" }
        var next = s.copy(events = s.events + e.copy(methodSittingId = forSitting))
        if (!s.preferences.memoryEnabled || e.excluded) return next
        if (s.memories.any { it.itemId == e.itemId && it.userEdited }) return next
        val evidence = next.evidenceEvents().filter { it.itemId == e.itemId }.sortedBy { it.time }.takeLast(8)
        if (evidence.isEmpty()) return next
        val latest = evidence.last()
        val description = when(latest.kind) {
            EvidenceKind.STUCK -> if (evidence.count { it.kind == EvidenceKind.STUCK } > 1) "本题多次记录卡点，建议再次独立尝试；这不是长期能力结论。" else "本题这次出现卡点，仍需进一步验证。"
            EvidenceKind.SELF_UNDERSTOOD -> "已自述理解本题，尚不能据此判断独立掌握。"
            EvidenceKind.INDEPENDENT_CORRECT -> "最近一次记录为独立做对，本题旧卡点的推荐权重已降低。"
            EvidenceKind.CORRECTION -> "已记录一次修正，以用户修订和后续独立表现为准。"
            EvidenceKind.ATTEMPT -> "已记录一次尝试；暂不据此推断掌握程度。"
        }
        val old = next.memories.find { it.itemId == e.itemId && !it.userEdited }
        val candidate = Memory(id = old?.id ?: newId(), itemId = e.itemId, text = description, eventIds = evidence.map { it.id })
        next = next.copy(memories = next.memories.filterNot { it.id == candidate.id } + candidate)
        return next
    }
    fun validateCandidate(s: Snapshot, m: Memory) {
        require(s.preferences.memoryEnabled) { "个性化记忆已关闭" }
        require(m.text.isNotBlank() && m.text.length <= 2000 && !Regex("人格|智商|懒惰|勤奋程度|天赋|掌握率|\\d+(\\.\\d+)?%").containsMatchIn(m.text)) { "记忆不能包含人格评价或伪精确掌握率" }
        require(m.eventIds.isNotEmpty() && m.eventIds.size <= 20 && m.eventIds.all { id ->
            id !in s.preferences.suppressedEventIds && s.evidenceEvents().any { it.id == id && it.itemId == m.itemId }
        }) { "记忆来源无效、已排除或已删除" }
    }
    fun removeMemory(s: Snapshot, id: String): Snapshot {
        val m = s.memories.first { it.id == id }
        return s.copy(memories = s.memories.filterNot { it.id == id || it.eventIds.any(m.eventIds::contains) }, messages = invalidateSummaries(s),
            preferences = s.preferences.copy(suppressedEventIds = s.preferences.suppressedEventIds + m.eventIds, contextEpoch = maxOf(now(), s.preferences.contextEpoch + 1)))
    }
    fun excludeEvent(s: Snapshot, id: String): Snapshot = excludeEvents(s, setOf(id))
    internal fun excludeEvents(s: Snapshot, ids: Set<String>): Snapshot = if (ids.isEmpty()) s else s.copy(
        events = s.events.map { if (it.id in ids) it.copy(excluded = true) else it },
        memories = s.memories.filterNot { it.eventIds.any(ids::contains) },
        messages = invalidateSummaries(s),
        preferences = s.preferences.copy(suppressedEventIds = s.preferences.suppressedEventIds + ids, contextEpoch = maxOf(now(), s.preferences.contextEpoch + 1)))
    fun invalidateSummaries(s: Snapshot): List<Message> = s.messages.map { if (it.task == TaskKind.SUMMARY) it.copy(status = "来源已变更，历史总结已失效") else it }
    fun relevant(s: Snapshot, itemId: String?, query: String): List<Memory> {
        if (!s.preferences.memoryEnabled) return emptyList()
        val related = s.search(SearchFilter(query = query)).take(4).map { it.id }.toSet()
        return s.memories.filter { m -> (m.itemId == itemId || m.itemId in related) &&
            m.eventIds.all { id -> id !in s.preferences.suppressedEventIds && s.evidenceEvents().any { it.id == id } }
        }.sortedByDescending { it.updatedAt }.take(5)
    }
}

data class ReviewChoice(val item: Item, val reason: String, val priority: Int)
object ReviewPlanner {
    fun choose(s: Snapshot, minutes: Int, topic: String = "", time: Long = now(), excluded: Set<String> = emptySet()): List<ReviewChoice> {
        require(minutes in 1..180) { "可用时间应为 1–180 分钟" }
        val index = LibraryIndex(LibraryInputs(s))
        val assessments = index.assessments
        val mastery = Mastery.all(s,time)
        val methodLinks = s.methodLinks.filter { it.active }.groupBy { it.itemId }
        val matching = if(topic.isBlank()) null else index.search(SearchFilter(knowledge = topic)).map { it.item.id }.toHashSet()
        val pages = s.receipts.filter { it.targets.size > 1 }.map { it.sourceId }.toSet()
        return s.items.filter { it.id !in pages && !it.archived && !Captures.blocked(s, it.id) && it.kind == ItemKind.QUESTION && it.id !in excluded && it.deferredUntil <= time &&
            (!it.generated || it.verification == "用户已核验") && (matching == null || it.id in matching)
        }.map { item ->
            val events = index.eventsByItem[item.id].orEmpty().filter { s.preferences.memoryEnabled }.sortedBy { it.time }
            val state = if (s.preferences.memoryEnabled) index.rows.getValue(item.id).state else LearningState.UNASSESSED
            val reason = when { state == LearningState.STUCK -> "最近仍有卡点"; state == LearningState.UNDERSTOOD -> "自述理解后还未独立验证"
                state == LearningState.VERIFIED -> "独立做对后的间隔回看"; item.reason == "不会" -> "你标注了收录原因：不会"; item.reason == "课堂重点" -> "你标注的课堂重点"; else -> "尚未评估，可选一次尝试" }
            val base = when(state) { LearningState.STUCK -> 90; LearningState.UNDERSTOOD -> 70; LearningState.VERIFIED -> 10; else -> if (item.reason == "不会") 80 else if (item.reason == "课堂重点") 45 else 30 }
            val repeated = if (state == LearningState.STUCK) events.takeLast(5).count { it.kind == EvidenceKind.STUCK } * 3 else 0
            val interval = ((time - (events.lastOrNull()?.time ?: item.createdAt)).coerceAtLeast(0) / 86_400_000).coerceAtMost(14).toInt()
            val weak = s.knowledgeLinks.filter { it.itemId == item.id }.mapNotNull { assessments[it.knowledgeId] }.firstOrNull { it.state == TopicState.CONSOLIDATE }
            val profileReason = weak?.let { a -> "关联知识需巩固：${s.knowledgePoints.first { it.id == a.knowledgeId }.name}（${a.sampleCount}题证据）" }
            val method = methodLinks[item.id].orEmpty().mapNotNull { mastery[it.methodId] }.maxByOrNull {
                (100 - (it.score ?: 45)) + it.unresolved.coerceAtMost(10) * 3
            }
            val methodPriority = method?.let { (100 - (it.score ?: 45)) / 2 + if((it.halfLife ?: 0.0) < 7.0) 10 else 0 } ?: 0
            val methodReason = method?.let { a -> "具体方法「${s.knowledgePoints.first { it.id == a.methodId }.name}」：${a.score?.let { "掌握估计$it" } ?: "证据不足，可补充验证"}；按当前时间与稳定度选题，非逾期任务" }
            ReviewChoice(item, methodReason ?: profileReason ?: reason, base + repeated + interval + methodPriority + if (weak != null && method == null) 55 else 0)
        }.sortedWith(compareByDescending<ReviewChoice> { it.priority }.thenBy { it.item.id }).take((minutes / 5).coerceIn(1, 20))
    }
    fun evidenceSummary(s: Snapshot, since: Long, maxEvents: Int = 30, until: Long = Long.MAX_VALUE): List<LearningEvent> =
        s.evidenceEvents().filter { s.preferences.memoryEnabled && it.time in since..until }
            .sortedByDescending { it.time }.take(maxEvents.coerceIn(1, 60))
}
