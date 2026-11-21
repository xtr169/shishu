package cn.shishu.core

/** UI projection built off the main thread, keyed only on this dialogue's fields/edits. */
data class ReviewRow(val field: ReviewField, val edit: ReviewEdit?, val before: String, val after: String?)
fun ReviewField.problemIndex(): Int? = when(kind) { ReviewKind.SEGMENT -> value.segment?.problemIndex; ReviewKind.ERROR -> value.error?.problemIndex; else -> problem }
private fun MediaRole.reviewLabel() = when(this) { MediaRole.WORK -> "学生过程"; MediaRole.ANNOTATION -> "批注"; MediaRole.QUESTION -> "题干"; MediaRole.NOTE -> "笔记"; MediaRole.UNKNOWN -> "未知角色"; else -> "待分段" }
private fun ImageAuthor.reviewLabel() = when(this) { ImageAuthor.STUDENT -> "学生"; ImageAuthor.TEACHER -> "教师"; ImageAuthor.UNKNOWN -> "作者待核对" }
private fun ErrorCategory.reviewLabel() = when(this) { ErrorCategory.CONCEPT -> "概念与条件"; ErrorCategory.METHOD -> "方法"; ErrorCategory.REASONING -> "推理"; ErrorCategory.CALCULATION -> "计算"; ErrorCategory.READING -> "审题" }
private fun QuoteSource.reviewLabel() = when(this) { QuoteSource.STUDENT_WORK -> "文字作答"; QuoteSource.STUDENT_REPORT -> "学生自述"; QuoteSource.TEACHER_ANNOTATION -> "教师批注"; QuoteSource.EXTRACTED_WORK -> "图片学生片段" }
fun ReviewValue.readable(): String = when {
    performances.isNotEmpty() -> performances.joinToString("\n") { "方法ID：${it.methodId} · ${it.outcome} · ${it.assistance}\n依据：${it.evidence}\n来源：${it.basis}（原尝试时间不变）" }
    segment != null -> "${segment.role.reviewLabel()} · ${segment.author.reviewLabel()} · ${segment.problemIndex?.plus(1)?.let { "本页第${it}处" } ?: "归属待定"}${if (segment.confidence == Confidence.PENDING) " · 片段待核验" else ""}\n${segment.text}\n归属依据：${segment.attribution}"
    error != null -> "${error.knowledge} · ${error.category.reviewLabel()} · ${error.problemIndex?.plus(1)?.let { "本页第${it}处" } ?: "归属待定"}\n引用：${error.quote}\n解释：${error.explanation}\n引用类型：${error.source.reviewLabel()} · ${error.segmentIds.size}个片段"
    labels.isNotEmpty() -> labels.joinToString("、")
    else -> text.ifEmpty { "（空）" }
}
fun ReviewDialogue.rows(): List<ReviewRow> {
    val pending = edits.associateBy { it.change.fieldId }
    return fields.map { f -> val e = pending[f.id]; ReviewRow(f, e, f.value.readable(), e?.change?.after?.readable()) }
}
