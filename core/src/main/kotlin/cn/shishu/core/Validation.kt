package cn.shishu.core

object Validation {
    private val idPattern = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    private fun ids(values: List<String>): Set<String> {
        require(values.size <= 20_000 && values.all { idPattern.matches(it) } && values.distinct().size == values.size) { "数据 ID 重复、非法或数量过多" }
        return values.toSet()
    }
    fun snapshot(s: Snapshot) {
        require(s.schema == 1) { "不支持的数据版本 ${s.schema}，请先升级应用" }
        val items = ids(s.items.map { it.id }); val media = ids(s.media.map { it.id })
        val events = ids(s.events.map { it.id }); ids(s.memories.map { it.id }); ids(s.messages.map { it.id })
        ids(s.jobs.map { it.id }); val providers = ids(s.providers.map { it.id }); ids(s.reviews.map { it.id })
        require(s.items.all { i -> i.sourceIds.all { it in items && it != i.id } && i.relatedIds.all { it in items && it != i.id } &&
            i.sourceIds.size <= 100 && i.relatedIds.size <= 200 && i.knowledge.size <= 20 && i.methods.size <= 20 && (i.knowledge + i.methods).all { it.length in 1..60 } &&
            i.title.length <= 300 && i.text.length <= 60_000 && i.originalText.length <= 60_000 && i.checkReport.length <= 8000 && i.work.length <= 60_000 && i.annotation.length <= 30_000 && i.answer.length <= 60_000 }) { "题目内容或来源引用非法" }
        val itemMap = s.items.associateBy { it.id }
        val complete = mutableSetOf<String>()
        fun visit(id: String, path: Set<String>, depth: Int) {
            if (id in complete) return
            require(depth < 100 && id !in path) { "来源关系循环或过深" }
            itemMap.getValue(id).sourceIds.forEach { visit(it, path + id, depth + 1) }
            complete += id
        }
        s.items.forEach { visit(it.id, emptySet(), 0) }
        require(s.links.size <= 40_000 && s.links.distinct().size == s.links.size && s.links.all { it.itemId in items && it.mediaId in media }) { "图片关联无效" }
        require(s.media.map { it.file }.distinct().size == s.media.size && s.media.all { m ->
            m.file.matches(Regex("[a-f0-9-]{36}\\.(jpg|png|webp)")) && m.size in 1..25L * 1024 * 1024 &&
                m.sha256.matches(Regex("[a-f0-9]{64}")) && m.mime in setOf("image/jpeg", "image/png", "image/webp")
        }) { "附件路径、大小或摘要非法" }
        require(s.events.all { it.itemId in items && it.detail.length <= 6000 && it.hintLevel in 0..10 }) { "学习事件引用非法" }
        require(s.memories.all { m -> m.itemId in items && m.eventIds.isNotEmpty() && m.eventIds.size <= 20 &&
            m.eventIds.all { id -> id in events && s.events.any { it.id == id && it.itemId == m.itemId && !it.excluded } } && m.text.length <= 2000
        }) { "记忆缺少有效证据" }
        require(s.messages.all { (it.itemId == null || it.itemId in items) && it.role in setOf("user", "assistant") &&
            it.text.length <= 80_000 && it.citations.all(items::contains) }) { "讨论记录或引用非法" }
        require(s.jobs.all { it.itemId in items && it.attempts in 0..1000 && it.proposal.length <= 200_000 && it.error.length <= 2000 }) { "整理任务非法" }
        require(s.preferences.defaultProviderId == null || s.preferences.defaultProviderId in providers) { "默认提供商不存在" }
        require(s.preferences.overrides.values.all(providers::contains)) { "任务提供商不存在" }
        require(s.providers.size <= 24 && s.providers.all { it.name.length <= 200 && it.baseUrl.length <= 2000 && it.capabilityReport.length <= 4000 }) { "提供商配置过多或过长" }
        require(s.preferences.fontScale in 0.8f..1.6f && s.preferences.reviewMinutes in 1..180 &&
            s.preferences.theme in setOf("system", "light", "dark") && s.preferences.motion in setOf("system", "standard", "reduce")) { "偏好设置非法" }
        require(s.reviews.all { r -> r.minutes in 1..180 && r.itemIds.distinct().size == r.itemIds.size &&
            r.itemIds.all(items::contains) && r.completedIds.all { it in r.itemIds } && r.skippedIds.all { it in r.itemIds } }) { "复习会话引用非法" }
    }
}
