package cn.shishu.core

data class ReviewConfirmation(val dialogueId: String, val operationId: String, val revision: Long, val fieldIds: Set<String>) {
    suspend fun submit(read: () -> Snapshot, commit: suspend (Snapshot) -> Unit): ReviewApplication {
        val before = read()
        val after = Dialogues.apply(before, dialogueId, operationId, revision, fieldIds)
        if (after !== before) commit(after)
        return Dialogues.get(read(), dialogueId).applications.single { it.id == operationId }
    }

    companion object {
        fun freeze(dialogue: ReviewDialogue, selected: Set<String>) = ReviewConfirmation(dialogue.id, newId(), dialogue.revision, selected.toSet())
    }
}

fun ReviewResult.label() = when (disposition) {
    ReviewDisposition.WRITTEN -> "已写入"
    ReviewDisposition.UNCHANGED -> "原已一致，未改写"
    ReviewDisposition.RECORDED -> "仅记录判断"
    ReviewDisposition.BLOCKED -> "未执行，待处理"
}

fun ReviewApplication.summary(): String {
    if (results.isEmpty()) return "历史核对 ${decisions.size} 项；无逐项写入明细"
    val counts = results.values.groupingBy { it.disposition }.eachCount()
    val written = counts[ReviewDisposition.WRITTEN] ?: 0
    return listOfNotNull(if (written > 0) "本次已写入 $written 项" else "本次未写入题目或关联",
        counts[ReviewDisposition.UNCHANGED]?.let { "原已一致 $it 项" }, counts[ReviewDisposition.RECORDED]?.let { "仅记录判断 $it 项" },
        counts[ReviewDisposition.BLOCKED]?.let { "待处理 $it 项" }).joinToString("；")
}
