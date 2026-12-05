package cn.shishu.core

object Validation {
    private val idPattern = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    private fun ids(values: List<String>): Set<String> {
        require(values.size <= 20_000 && values.all { idPattern.matches(it) } && values.distinct().size == values.size) { "数据 ID 重复、非法或数量过多" }
        return values.toSet()
    }
    fun snapshot(s: Snapshot) {
        require(s.schema == 7) { "不支持的数据版本 ${s.schema}，请先升级应用" }
        require(s.masteryVersion == Mastery.VERSION) { "不支持的掌握算法版本" }
        ids(s.methodAttempts.map { it.id })
        val methodIds = s.knowledgePoints.filter { it.type in setOf(KnowledgeType.METHOD, KnowledgeType.METHOD_GROUP) }.map { it.id }.toSet()
        val attemptItemIds = s.items.map { it.id }.toSet()
        s.methodAttempts.forEach { MethodLearning.validateAttempt(s, it, methodIds, attemptItemIds) }
        MethodCatalog.validate(s)
        KnowledgeChanges.validateStored(s)
        val items = ids(s.items.map { it.id }); val media = ids(s.media.map { it.id })
        ids(s.receipts.map { it.id }); Intakes.validate(s)
        MethodSourceValidation.check(s)
        TranscriptFeedback.validate(s)
        val holds = s.preferences.errorLineHolds; val digest = Regex("[a-f0-9]{64}")
        require(holds.size <= 40_000 && holds.distinctBy { it.itemLine }.size == holds.size && holds.all {
            digest.matches(it.itemLine) && digest.matches(it.pageLine) && idPattern.matches(it.receiptId) && idPattern.matches(it.fieldId) &&
                (it.operationId == null || idPattern.matches(it.operationId)) }) { "错因修订的行保护标识无效" }
        val events = ids(s.events.map { it.id }); ids(s.memories.map { it.id }); ids(s.messages.map { it.id })
        ids(s.jobs.map { it.id }); val providers = ids(s.providers.map { it.id }); ids(s.reviews.map { it.id })
        val topics = ids(s.knowledgePoints.map { it.id }); val analyses = ids(s.analyses.map { it.id }); ids(s.tasks.map { it.id })
        val dialogues = ids(s.dialogues.map { it.id }); ids(s.reviewTurns.map { it.id })
        require(s.preferences.methodConsentEpoch in 0 until Long.MAX_VALUE && s.tasks.all { task ->
            (task.methodConsentEpoch == null || task.automatic && task.kind == TaskKind.ORGANIZE && task.methodConsentEpoch in 0..s.preferences.methodConsentEpoch) &&
                task.methodScope.size <= KnowledgeChanges.MAX_NODES && (task.methodScope.isEmpty() || task.methodConsentEpoch != null && task.possiblySent) &&
                task.methodScope.all { (id, version) -> idPattern.matches(id) && version >= 1 }
        }) { "方法观察授权或派发范围无效" }
        s.dialogues.forEach { d -> ids(d.fields.map { it.id }); Dialogues.validate(d, s) }
        require(s.reviewTurns.all { it.dialogueId in dialogues && it.role in setOf("user", "assistant") && OutputPolicy.validText(it.text) }) { "核对消息无效" }
        require(s.tasks.all { (it.kind == TaskKind.REVIEW) == (it.dialogueId != null) && (it.dialogueId == null || it.dialogueId in dialogues) }) { "核对任务绑定无效" }
        require(s.tasks.all {t->t.catalogRevision>=0 && t.knowledgeRoots.size<=8 && t.knowledgeRoots.distinct().size==t.knowledgeRoots.size &&
            t.knowledgeRoots.all {idPattern.matches(it)} && t.knowledgeSources.size<=8 && t.knowledgeSources.map {it.itemId}.distinct().size==t.knowledgeSources.size &&
            t.knowledgeSources.all {it.inputVersion>=1 && idPattern.matches(it.itemId) && it.digest.matches(Regex("[a-f0-9]{64}"))}}) {"结构任务来源范围或版本非法"}
        ids(s.captures.map { it.id }); ids(s.pendingImages.map { it.id })
        require(s.captures.map { it.itemId }.distinct().size == s.captures.size && s.captures.all { it.itemId in items && it.baseVersion >= 0 && it.importTokens.size <= 100 && it.importTokens.all(idPattern::matches) && it.createdAt >= 0 }) { "收录会话无效" }
        require(s.pendingImages.all { p -> p.itemId in items && Captures.active(s, p.itemId) != null &&
            (p.originalMediaId == null || p.originalMediaId in media) && (p.state != PendingImageState.CROP || p.originalMediaId != null) &&
            p.order >= 0 && p.sourceUri.length <= 4096 && p.error.length <= 2000 }) { "待处理图片无效" }
        s.pendingImages.forEach { CropGeometry.validate(it.crop) }
        fun segments(values: List<ImageSegment>, source: String? = null) {
            require(values.size <= 100 && values.map { it.id }.distinct().size == values.size && values.all { e ->
                idPattern.matches(e.id) && e.mediaId in media && (source == null || e.mediaId == source) &&
                e.text.length <= 12000 && e.attribution.length <= 2000 && (e.problemIndex == null || e.problemIndex in 0..11) && e.cropVersion >= 0 &&
                e.role !in setOf(MediaRole.AUTO, MediaRole.MIXED) }) { "图片分段来源无效" }
        }
        s.links.forEach { l ->
            require(l.order >= 0 && l.cropVersion >= 0 && (l.effectiveMediaId == null || l.effectiveMediaId in media) &&
                (l.choice == ImageChoice.UNCONFIRMED || l.effectiveMediaId != null) &&
                (l.choice != ImageChoice.CROPPED || l.effectiveMediaId != l.mediaId)) { "图片范围确认或派生图引用无效" }
            l.crop?.let(CropGeometry::validate); segments(l.segments, l.mediaId)
        }
        s.analyses.forEach { a -> segments(a.segments)
            require((a.sourceItemId == null && a.sourceVersion == null || a.sourceItemId in items && (a.sourceVersion ?: 0) >= 1) &&
                (a.errorEventIds.isEmpty() || a.errorEventIds.size == a.errors.size && a.errorEventIds.distinct().size == a.errorEventIds.size && a.errorEventIds.all { idPattern.matches(it) })) { "分析来源版本或稳定事件ID无效" }
            require(a.imageSources.all { it.mediaId in media && it.effectiveMediaId in media && it.cropVersion >= 0 }) { "分析图片来源缺失" }
        }
        val mediaById = s.media.associateBy { it.id }
        s.media.forEach { m ->
            m.crop?.let(CropGeometry::validate)
            var id: String? = m.sourceId; val seen = mutableSetOf(m.id)
            while (id != null) { require(id in media && seen.add(id) && seen.size <= 10) { "图片来源引用无效或循环" }; id = mediaById[id]?.sourceId }
        }
        require(s.items.all { it.inputVersion >= 1 && (it.sourceProblemIndex == null || it.sourceProblemIndex in 0..11) }) { "资料版本非法" }
        require(s.knowledgePoints.all { p -> p.revision >= 1 && p.name.length in 1..60 && p.chapter.length <= 100 && p.aliases.size <= 30 && p.aliases.all { it.length in 1..60 } &&
            (p.parentId == null || p.parentId in topics && p.parentId != p.id) && listOf(p.concept, p.conditions, p.methods, p.pitfalls).all { it.length <= 12000 } && p.source.length <= 1000 }) { "知识内容或父级非法" }
        val topicMap = s.knowledgePoints.associateBy { it.id }
        s.knowledgePoints.forEach { p -> var parent = p.parentId; val seen = mutableSetOf(p.id)
            while (parent != null) { require(seen.add(parent) && seen.size < 100) { "知识父级循环或过深" }; parent = topicMap[parent]?.parentId }
        }
        require(s.knowledgeLinks.size <= 80_000 && s.knowledgeLinks.map { Triple(it.itemId, it.knowledgeId, it.role) }.distinct().size == s.knowledgeLinks.size &&
            s.knowledgeLinks.all { it.itemId in items && it.knowledgeId in topics }) { "知识关联无效" }
        require(s.analyses.all { it.itemId in items && it.inputVersion >= 1 && it.knowledgeIds.all(topics::contains) && it.errors.size <= 20 &&
            it.extractedWork.length <= 60000 && it.extractedAnnotation.length <= 30000 && it.pendingReason.length <= 3000 &&
            it.errors.all { e -> e.quote.length in 1..2000 && e.explanation.length in 1..2000 && e.knowledge.length in 1..60 && e.conditionQuote.length <= 2000 } }) { "分析证据非法" }
        require(s.tasks.all { (it.itemId == null || it.itemId in items) && it.attempts in 0..it.maxAttempts && it.maxAttempts in 1..3 &&
            OutputPolicy.bytes(it.artifact) <= OutputPolicy.ARTIFACT_BYTES && OutputPolicy.validText(it.checkArtifact) && it.request.length <= 6000 && it.error.length <= 2000 && it.generation >= 0 && it.startedAt >= 0 && it.phaseDetail.length <= 300 }) { "后台任务非法" }
        require(s.items.all { i -> i.sourceIds.all { it in items && it != i.id } && i.relatedIds.all { it in items && it != i.id } &&
            i.sourceIds.size <= 100 && i.relatedIds.size <= 200 && i.knowledge.size <= 20 && i.methods.size <= 20 && (i.knowledge + i.methods).all { it.length in 1..60 } &&
            i.title.length <= 300 && i.text.length <= 60_000 && i.originalText.length <= 60_000 && OutputPolicy.validText(i.checkReport) && i.work.length <= 60_000 && i.annotation.length <= 30_000 && i.answer.length <= 60_000 }) { "题目内容或来源引用非法" }
        val itemMap = s.items.associateBy { it.id }
        val complete = mutableSetOf<String>()
        fun visit(id: String, path: Set<String>, depth: Int) {
            if (id in complete) return
            require(depth < 100 && id !in path) { "来源关系循环或过深" }
            itemMap.getValue(id).sourceIds.forEach { visit(it, path + id, depth + 1) }
            complete += id
        }
        s.items.forEach { visit(it.id, emptySet(), 0) }
        require(s.links.size <= 40_000 && s.links.map { it.itemId to it.mediaId }.distinct().size == s.links.size && s.links.all { it.itemId in items && it.mediaId in media }) { "图片关联无效" }
        require(s.media.map { it.file }.distinct().size == s.media.size && s.media.all { m ->
            m.file.matches(Regex("[a-f0-9-]{36}\\.(jpg|png|webp)")) && m.size in 1..25L * 1024 * 1024 &&
                m.sha256.matches(Regex("[a-f0-9]{64}")) && m.mime in setOf("image/jpeg", "image/png", "image/webp")
        }) { "附件路径、大小或摘要非法" }
        require(s.events.all { it.itemId in items && it.detail.length <= 6000 && it.hintLevel in 0..10 && it.topicIds.size <= 20 &&
            it.topicIds.all(topics::contains) && (it.analysisId == null || it.analysisId in analyses) }) { "学习事件引用非法" }
        require(s.memories.all { m -> m.itemId in items && m.eventIds.isNotEmpty() && m.eventIds.size <= 20 &&
            m.eventIds.all { id -> id in events && s.events.any { it.id == id && it.itemId == m.itemId && !it.excluded } } && m.text.length <= 2000
        }) { "记忆缺少有效证据" }
        require(s.messages.all { (it.itemId == null || it.itemId in items) && it.role in setOf("user", "assistant") &&
            OutputPolicy.validText(it.text) && it.review.length <= 6000 && it.citations.all(items::contains) }) { "讨论记录或引用非法" }
        require(s.jobs.all { it.itemId in items && it.attempts in 0..1000 && it.proposal.length <= 200_000 && it.error.length <= 2000 }) { "整理任务非法" }
        require(s.preferences.defaultProviderId == null || s.preferences.defaultProviderId in providers) { "默认提供商不存在" }
        require(s.preferences.overrides.values.all(providers::contains)) { "任务提供商不存在" }
        require(s.providers.size <= 24 && s.providers.all { it.name.length <= 200 && it.baseUrl.length <= 2000 && it.capabilityReport.length <= 4000 && (it.capabilityEvidence?.let { e -> e.detail.length <= 1000 && e.kind.length <= 100 && e.config.endpoint.length <= 2000 && e.config.model.length <= 200 && e.config.effort in RequestPolicy.efforts } ?: true) }) { "提供商配置过多或过长" }
        require(s.preferences.fontScale in 0.8f..1.6f && s.preferences.reviewMinutes in 1..180 &&
            s.preferences.theme in setOf("system", "light", "dark") && s.preferences.motion in setOf("system", "standard", "reduce")) { "偏好设置非法" }
        require(s.reviews.all { r -> r.minutes in 1..180 && r.itemIds.distinct().size == r.itemIds.size &&
            r.itemIds.all(items::contains) && r.completedIds.all { it in r.itemIds } && r.skippedIds.all { it in r.itemIds } }) { "复习会话引用非法" }
    }
}
