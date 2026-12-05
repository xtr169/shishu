package cn.shishu.core

import kotlinx.serialization.Serializable
import java.lang.ref.WeakReference
import kotlin.math.pow
import kotlin.math.roundToInt

@Serializable enum class MethodOutcome { SUCCESS, BLOCKED, CALCULATION_SLIP, UNASSESSED }
@Serializable enum class Assistance { INDEPENDENT, HINT, SOLUTION, UNKNOWN }
@Serializable enum class AttemptBasis { SELF_REPORT, WORK_SHOWN }
@Serializable data class MethodPerformance(val methodId: String, val outcome: MethodOutcome, val assistance: Assistance = Assistance.INDEPENDENT,
    val basis: AttemptBasis = AttemptBasis.SELF_REPORT, val evidence: String, val confirmed: Boolean = true, val source: MethodWorkRef? = null)
@Serializable data class AttemptRevision(val revision: Int, val time: Long, val reason: String, val before: List<MethodPerformance>)
@Serializable data class MethodAttempt(val id: String = newId(), val itemId: String, val inputVersion: Long,
    val time: Long = now(), val sampleKey: String, val work: String = "", val performances: List<MethodPerformance>,
    val origin: EvidenceOrigin = EvidenceOrigin.SELF_REPORT, val analysisId: String? = null, val excluded: Boolean = false,
    val revision: Int = 1, val history: List<AttemptRevision> = emptyList(), val manualOverride: Boolean = false, val newSitting: Boolean = false,
    val lockedRows: Set<String> = emptySet())

object MethodLearning {
    private fun invalidate(s: Snapshot) = s.copy(messages = Learning.invalidateSummaries(s),
        preferences = s.preferences.copy(contextEpoch = maxOf(now(), s.preferences.contextEpoch + 1)))
    internal fun sampleKey(s: Snapshot, itemId: String): String {
        val images = s.links.filter { it.itemId == itemId }.map { it.mediaId }.toSet()
        return transcriptDigest(s.item(itemId).sampleIdentity(s.media.filter { it.id in images }.map { it.sha256 }))
    }
    fun record(s: Snapshot, itemId: String, performances: List<MethodPerformance>, work: String = "", time: Long = now(), attemptId: String = newId(), anotherSitting: Boolean = false): Snapshot {
        val item = s.item(itemId)
        require(s.preferences.memoryEnabled) { "记忆关闭时不记录个人方法表现" }
        require(item.kind == ItemKind.QUESTION && !item.archived && !Captures.blocked(s, itemId)) { "请先完成题目收录；笔记只作整理" }
        require(time in 0..now() && attemptId !in s.preferences.suppressedEventIds) { "尝试时间或排除状态无效" }
        require(performances.all { it.source == null }) { "手工补录不能指定自动来源" }
        val sitting = methodSitting(s, item); val id = if (anotherSitting) attemptId else sitting?.id ?: attemptId
        require(id !in s.preferences.suppressedEventIds) { "这次作答已主动排除" }
        val existing = s.methodAttempts.singleOrNull { it.id == id }
        if (existing != null) {
            if (id == attemptId) return s
            require(!existing.excluded && existing.itemId == itemId && performances.none { AutomaticMethods.held(s, id, it.methodId) }) { "这条表现已排除或不属于当前题目" }
            val added = performances.filter { row -> existing.performances.none { it.methodId == row.methodId } }
            require(performances.all { row -> row in added || row in existing.performances }) { "已有此方法的表现；请从原记录纠正，不重复补录" }
            if (added.isEmpty()) return s
            val stored = existing.work.ifEmpty { work }
            val base = if (stored == existing.work) s else s.copy(methodAttempts = s.methodAttempts.map { if (it.id == id) it.copy(work = stored) else it })
            return revise(base, id, existing.performances + added, "手工补录同次作答的其他方法")
        }
        val attempt = MethodAttempt(id, itemId, item.inputVersion, if (!anotherSitting && sitting != null) sitting.time else time,
            sitting?.sampleKey ?: sampleKey(s, itemId), work, performances, newSitting = anotherSitting)
        require(performances.all { p -> s.knowledgePoints.any { it.id == p.methodId && it.scorable } }) { "只能为活动的具体方法记录新尝试" }
        validateAttempt(s, attempt)
        var next = invalidate(s.copy(methodAttempts = s.methodAttempts + attempt))
        performances.forEach { next = MethodCatalog.link(next, itemId, it.methodId, true) }
        return next
    }
    fun revise(s: Snapshot, id: String, performances: List<MethodPerformance>, reason: String, groupMerge: Boolean = false): Snapshot {
        val old = s.methodAttempts.first { it.id == id }
        require(!old.excluded && id !in s.preferences.suppressedEventIds && old.history.size < 100 && reason.length in 1..1000) { "已排除记录不能复活，或修订次数已达上限" }
        require(performances.mapNotNull { it.source }.all { ref -> old.performances.any { it.source == ref } }) { "人工修订不得伪造来源" }
        if (old.performances == performances) return s
        val added = performances.map {it.methodId}.toSet() - old.performances.map {it.methodId}.toSet()
        require(added.all {id->s.knowledgePoints.any {it.id==id && (it.scorable || groupMerge && it.active && it.type==KnowledgeType.METHOD_GROUP)}}) {"新归属必须是活动的具体方法；归档身份不能从旧提议复活"}
        val retained = performances.mapNotNull { it.source?.methodId }.toSet()
        val removed = old.performances.mapNotNull { it.source?.methodId }.toSet() - retained
        val locks = old.lockedRows.intersect(retained) + performances.filterNot { it in old.performances }.mapNotNull { it.source?.methodId }
        val next = old.copy(performances = performances, manualOverride = old.manualOverride || old.origin == EvidenceOrigin.AI_INFERENCE, lockedRows = locks, revision = old.revision + 1,
            history = old.history + AttemptRevision(old.revision, now(), reason, old.performances))
        validateAttempt(s, next)
        var updated = invalidate(s.copy(methodAttempts = s.methodAttempts.map { if(it.id == id) next else it },
            preferences = s.preferences.copy(suppressedEventIds = s.preferences.suppressedEventIds + removed.map { AutomaticMethods.suppression(id,it) })))
        (performances.map { it.methodId } - old.performances.map { it.methodId }.toSet()).forEach { updated = MethodCatalog.link(updated,old.itemId,it,true) }
        return updated
    }
    fun exclude(s: Snapshot, id: String, delete: Boolean = false): Snapshot {
        val old = s.methodAttempts.singleOrNull { it.id == id }
        if (id in s.preferences.suppressedEventIds && (old == null || old.excluded && !delete)) return s
        val attempts = if (delete) s.methodAttempts.filterNot { it.id == id } else s.methodAttempts.map { attempt ->
            if (attempt.id != id) attempt else if (attempt.performances.any { it.source != null } && attempt.history.size < 100)
                attempt.copy(excluded = true, manualOverride = true, revision = attempt.revision + 1,
                    history = attempt.history + AttemptRevision(attempt.revision, now(), "用户排除此作答，停止回放", attempt.performances)) else attempt.copy(excluded = true) }
        return invalidate(s.copy(methodAttempts = attempts, preferences = s.preferences.copy(suppressedEventIds = s.preferences.suppressedEventIds + id)))
    }
    fun validateAttempt(s: Snapshot, a: MethodAttempt, methods: Set<String> = s.knowledgePoints.filter { it.type in setOf(KnowledgeType.METHOD, KnowledgeType.METHOD_GROUP) }.map { it.id }.toSet(), itemIds: Set<String> = s.items.map { it.id }.toSet()) {
        require(a.inputVersion >= 1 && a.time >= 0 && a.sampleKey.length in 1..100000 && a.work.length <= 12000 && a.revision >= 1 && a.history.size < 101 &&
            a.itemId in itemIds && (a.analysisId == null || s.analyses.any { it.id == a.analysisId && it.itemId == a.itemId })) { "方法尝试来源或版本非法" }
        fun check(ps: List<MethodPerformance>) {
            require(ps.size in 1..12 && ps.map { it.methodId }.distinct().size == ps.size && ps.all { p -> p.methodId in methods && p.evidence.length in 1..2000 &&
                (if (p.source == null) p.basis != AttemptBasis.WORK_SHOWN || a.work.isNotBlank() && p.evidence in a.work
                else a.origin == EvidenceOrigin.AI_INFERENCE && p.basis == AttemptBasis.WORK_SHOWN && p.evidence == p.source.quote) }) { "只能记录具体方法；作答依据须逐字来自本次保存过程" }
        }
        check(a.performances); a.history.forEach { check(it.before); require(it.reason.length in 1..1000 && it.time >= 0 && it.revision in 1 until a.revision) }
        require(a.lockedRows.all { id -> a.manualOverride && a.performances.any { it.source?.methodId == id } }) { "方法行接管标识无效" }
        require(a.history.map { it.revision }.distinct().size == a.history.size)
    }
}

object Mastery {
    const val VERSION = 2
    const val DAY = 86_400_000L
    const val MIN_H = 0.5
    const val MAX_H = 180.0
    fun elapsedDays(later: Long, earlier: Long): Double = ((later.toDouble() - earlier.toDouble()).coerceAtLeast(0.0) / DAY).coerceAtMost(365000.0)
    fun decay(anchor: Double, days: Double, h: Double): Double {
        require(anchor.isFinite() && anchor in 0.0..100.0 && days.isFinite() && h.isFinite() && h > 0)
        return (anchor * 2.0.pow(-days.coerceAtLeast(0.0) / h)).coerceIn(0.0, 100.0)
    }
    fun all(s: Snapshot, time: Long = now()): Map<String, MasteryEstimate> = MasteryIndex(MasteryInputs(s)).at(time)
    fun estimate(s: Snapshot, methodId: String, time: Long = now()) = all(s, time)[methodId]
    internal fun replay(id: String, evidence: List<Pair<MethodAttempt, MethodPerformance>>, time: Long): MasteryEstimate {
        var anchor = 50.0; var h = 3.0; var t0 = 0L; var success = 0.0; var failure = 0.0; var total = 0.0
        val effective = mutableListOf<MasteryStep>(); val lastSample = mutableMapOf<String, Long>()
        val difficulties = mutableSetOf<String>(); var independent = 0; var observed = 0
        val reasons = mutableListOf<String>()
        evidence.sortedWith(compareBy<Pair<MethodAttempt, MethodPerformance>> { it.first.time }.thenBy { it.first.id }).forEach { (a,p) ->
            if (a.time > time) { reasons += "未来时间记录暂不参与"; return@forEach }
            if (!p.confirmed && p.source == null || p.outcome !in setOf(MethodOutcome.SUCCESS, MethodOutcome.BLOCKED) ||
                p.assistance !in setOf(Assistance.INDEPENDENT, Assistance.HINT)) return@forEach
            // Same problem within a rolling day is a single opportunity, regardless of click count or recropping.
            val priorSample = lastSample[a.sampleKey]
            if (priorSample != null && elapsedDays(a.time, priorSample) < 1.0) return@forEach
            val gap = if(effective.isEmpty()) 0.0 else elapsedDays(a.time,t0)
            val spacing = (gap / h).coerceIn(0.0, 1.5)
            val reliability = if (!p.confirmed) 0.5 else if(p.basis == AttemptBasis.WORK_SHOWN) 1.0 else 0.6
            val cluster = if(effective.isNotEmpty() && gap < 0.25) 0.35 else 1.0
            val repeat = if(priorSample == null) 1.0 else 0.55
            val support = if(p.assistance == Assistance.HINT) 0.55 else 1.0
            val weight = reliability * cluster * repeat * support
            val previous = if(effective.isEmpty()) anchor else decay(anchor, elapsedDays(a.time,t0), h)
            if(p.outcome == MethodOutcome.SUCCESS) success += weight else failure += weight
            total += weight
            // Beta(2,2) shrinkage is a smoothing prior on performance evidence, not a probability interpretation.
            val target = (100.0 * (2.0 + success) / (4.0 + success + failure)).coerceAtMost(95.0)
            val step = (weight / (2.0 + weight)).coerceAtMost(0.34)
            anchor = if(effective.isEmpty()) target else previous + (target - previous) * step
            if(p.outcome == MethodOutcome.BLOCKED) { anchor = minOf(anchor, previous); difficulties += a.sampleKey; h *= 1.0 - 0.10 * weight }
            else {
                difficulties -= a.sampleKey
                if(p.assistance == Assistance.INDEPENDENT && p.confirmed) independent++
                if(gap >= 0.25) h *= 1.0 + (if(p.assistance == Assistance.INDEPENDENT) 0.55 else 0.10) * spacing * reliability * repeat
            }
            if(effective.isEmpty()) h = if(p.outcome == MethodOutcome.SUCCESS) 3.0 + reliability * support else 2.0 + reliability * 0.5
            h = h.coerceIn(MIN_H,MAX_H); anchor = anchor.coerceIn(0.0,95.0); t0 = a.time
            lastSample[a.sampleKey] = a.time
            if(p.basis == AttemptBasis.WORK_SHOWN) observed++
            val enough = effective.size + 1 >= 2 && total >= 1.2 - 1e-9
            val reason = when {
                p.outcome == MethodOutcome.BLOCKED -> "明确方法卡点，保守降低锚点与稳定度；保留长期证据"
                gap < 0.25 && effective.isNotEmpty() -> "同一时段练习限权，未增加稳定度"
                p.assistance == Assistance.HINT -> "提示后成功，按提示依赖降低权重"
                priorSample != null -> "间隔后重复同题，较换题限权"
                effective.isNotEmpty() -> "间隔后不同题独立成功，稳定度增长"
                else -> "首条有效表现，仍需补充证据"
            }
            effective += MasteryStep(a.id, a.itemId, a.time, anchor, h, enough, if (p.confirmed) reason else "AI 观察（未人工确认，半权）：$reason", p.outcome, p.basis, weight)
        }
        val last = effective.lastOrNull()
        val value = if(last?.enough == true) decay(anchor, elapsedDays(time,t0),h).roundToInt() else null
        return MasteryEstimate(id, value, if(last?.enough == true) h else null, time, effective, lastSample.size, independent, observed,
            difficulties.size, last?.reason ?: reasons.firstOrNull() ?: "没有实际方法表现；收题、OCR确认和自述看懂不计强化")
    }
}
data class MasteryStep(val attemptId: String, val itemId: String, val time: Long, val anchor: Double, val halfLife: Double,
    val enough: Boolean, val reason: String, val outcome: MethodOutcome, val basis: AttemptBasis, val weight: Double)
data class CurvePoint(val time: Long, val value: Double, val future: Boolean)
data class MasteryEstimate(val methodId: String, val score: Int?, val halfLife: Double?, val asOf: Long,
    val steps: List<MasteryStep>, val samples: Int, val independent: Int, val observed: Int, val unresolved: Int, val reason: String) {
    fun curve(): List<CurvePoint> {
        val visible = steps.filter { it.enough }; if(visible.isEmpty()) return emptyList()
        val start = maxOf(visible.first().time, asOf - 30 * Mastery.DAY)
        val end = (asOf.toDouble() + 30 * Mastery.DAY).coerceAtMost(Long.MAX_VALUE.toDouble()).toLong()
        val times = (0..60).map { n -> (start.toDouble() + (end.toDouble()-start) * n / 60).toLong() } +
            visible.filter { it.time in start..asOf }.takeLast(60).flatMap { listOf((it.time-1).coerceAtLeast(start),it.time) } + asOf
        return times.distinct().sorted().mapNotNull { t ->
            val step = visible.lastOrNull { it.time <= t } ?: return@mapNotNull null
            CurvePoint(t, Mastery.decay(step.anchor, Mastery.elapsedDays(t,step.time),step.halfLife), t > asOf)
        }
    }
}
/** Inputs deliberately exclude messages, task deltas and dialogue drafts. Bounded one-generation index. */
data class MasteryInputs(val points: List<KnowledgePoint>, val attempts: List<MethodAttempt>, val items: List<Item>,
    val analyses: List<ItemAnalysis>, val enabled: Boolean, val suppressed: Set<String>, val version: Int) {
    constructor(s: Snapshot) : this(s.knowledgePoints,AutomaticMethods.visible(s),s.items,s.analyses,s.preferences.memoryEnabled,s.preferences.suppressedEventIds,s.masteryVersion)
}
class MasteryIndex(private val input: MasteryInputs) {
    private val items = input.items.associateBy { it.id }
    private val analyses = input.analyses.associateBy { it.id }
    private val grouped = if(!input.enabled) emptyMap() else input.attempts.filter { a ->
        !a.excluded && a.id !in input.suppressed && items[a.itemId]?.let { !it.archived && it.kind == ItemKind.QUESTION } == true &&
            (a.analysisId == null || analyses[a.analysisId]?.let { it.inputVersion == items[a.itemId]?.inputVersion &&
                it.confidence != Confidence.PENDING && (it.sourceItemId == null || items[it.sourceItemId]?.inputVersion == it.sourceVersion) } == true)
    }.flatMap { a -> a.performances.map { it.methodId to (a to it) } }.groupBy({it.first},{it.second})
    fun at(time: Long): Map<String, MasteryEstimate> {
        require(input.version == Mastery.VERSION) { "不支持的掌握算法版本，需升级后回放" }
        if(!input.enabled) return emptyMap()
        return input.points.filter { it.scorable }.associate { it.id to Mastery.replay(it.id,grouped[it.id].orEmpty(),time.coerceAtLeast(0)) }
    }
}
class MasteryProjector {
    private var input: MasteryInputs? = null; private var index: MasteryIndex? = null
    private var checked = WeakReference<Snapshot>(null)
    var builds = 0; private set
    fun update(s: Snapshot): MasteryIndex {
        val prior = checked.get(); checked = WeakReference(s)
        if (prior != null && prior.preferences === s.preferences && prior.items === s.items && prior.knowledgePoints === s.knowledgePoints &&
            prior.methodAttempts === s.methodAttempts && prior.analyses === s.analyses && prior.masteryVersion == s.masteryVersion && prior.events === s.events &&
            prior.links === s.links && prior.media === s.media && prior.receipts === s.receipts && prior.dialogues === s.dialogues && prior.tasks === s.tasks &&
            prior.captures === s.captures && prior.pendingImages === s.pendingImages) return requireNotNull(index)
        val next = MasteryInputs(s)
        if(next != input) { input = next; index = MasteryIndex(next); builds++ }; return requireNotNull(index)
    }
}
