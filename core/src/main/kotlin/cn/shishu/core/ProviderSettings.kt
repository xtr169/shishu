package cn.shishu.core

import kotlinx.serialization.Serializable
import java.util.Locale

data class TaskModelChoice(val configId: String?, val title: String, val detail: String)

fun Snapshot.taskModelChoices(): List<TaskModelChoice> {
    val configs = providers.mapIndexed { index, provider ->
        TaskModelChoice(provider.id, provider.model.ifBlank { "未填写模型 ID" }, "配置 ${index + 1} · ${provider.name}")
    }
    val default = configs.find { it.configId == preferences.defaultProviderId }
    return listOf(TaskModelChoice(null, "跟随默认 · ${default?.title ?: "未配置默认模型"}", default?.detail.orEmpty())) + configs
}

fun Snapshot.withTaskModel(task: TaskKind, configId: String?): Snapshot {
    require(configId == null || providers.any { it.id == configId }) { "所选配置已不存在，请重新选择" }
    return copy(preferences = preferences.copy(overrides = if (configId == null) preferences.overrides - task else preferences.overrides + (task to configId)))
}

fun Snapshot.withProvider(provider: Provider) = copy(providers = providers.filterNot { it.id == provider.id } + provider,
    preferences = if (preferences.defaultProviderId == null) preferences.copy(defaultProviderId = provider.id) else preferences)

fun Snapshot.withoutProvider(configId: String): Snapshot {
    val remaining = providers.filterNot { it.id == configId }
    return copy(providers = remaining, preferences = preferences.copy(
        defaultProviderId = if (preferences.defaultProviderId == configId) remaining.firstOrNull()?.id else preferences.defaultProviderId,
        overrides = preferences.overrides.filterValues { it != configId }))
}

/** Persisted Provider defaults deliberately stay compatible with old backups. */
object RequestPolicy {
    const val MIN_TOKENS = 128
    const val MAX_TOKENS = 524288
    const val MIN_TIMEOUT_SECONDS = 10
    const val MAX_TIMEOUT_SECONDS = 6000
    const val CONNECT_SECONDS = 20L
    const val WRITE_SECONDS = 30L
    const val TEST_SECONDS = 30
    const val TEST_TOKENS = 128
    const val AGENT_ROUNDS = 4
    val efforts = listOf("", "none", "minimal", "low", "medium", "high", "xhigh", "max")
    fun isLong(p: Provider) = p.timeoutSeconds > 300 || p.outputTokens > 32768
    fun newProvider() = Provider(outputTokens = MAX_TOKENS)
    fun requestMillis(p: Provider): Long {
        require(p.timeoutSeconds in MIN_TIMEOUT_SECONDS..MAX_TIMEOUT_SECONDS) { "单次请求超时需为 10–6000 秒" }
        return p.timeoutSeconds.toLong() * 1000L
    }
    fun agentMillis(p: Provider, task: TaskKind): Long = requestMillis(p) *
        (AGENT_ROUNDS + if (task in setOf(TaskKind.HINT, TaskKind.EXPLAIN, TaskKind.ANALYZE)) 1 else 0) + 30_000L
    fun stageMillis(s: Snapshot, t: StudyTask): Long = when (t.stage) {
        TaskStage.CHECK -> requestMillis(s.provider(TaskKind.CHECK)) + 60_000L
        TaskStage.REQUEST -> if (t.kind in setOf(TaskKind.ORGANIZE, TaskKind.VARIANT, TaskKind.MEMORY, TaskKind.SUMMARY, TaskKind.REVIEW))
            requestMillis(s.provider(t.kind)) + 60_000L else agentMillis(s.provider(t.kind), t.kind) + 60_000L
        else -> 60_000L
    }
    fun testProvider(p: Provider) = p.copy(stream = false, outputTokens = TEST_TOKENS, timeoutSeconds = TEST_SECONDS)
}

data class ModelCatalog(val ids: List<String>, val omitted: Int = 0) {
    fun search(query: String): List<String> = ids.filter { it.contains(query.trim(), ignoreCase = true) }
    companion object {
        const val MAX_MODELS = 10_000
        const val MAX_ID_LENGTH = 200
        fun from(values: List<String>): ModelCatalog {
            val valid = values.filter { it.isNotBlank() && it.length <= MAX_ID_LENGTH && it.none(Char::isISOControl) }
                .distinct().sortedWith(compareBy<String> { it.lowercase(Locale.ROOT) }.thenBy { it })
            return ModelCatalog(valid.take(MAX_MODELS), values.count { it.isBlank() || it.length > MAX_ID_LENGTH || it.any(Char::isISOControl) } +
                (valid.size - MAX_MODELS).coerceAtLeast(0))
        }
    }
}

/** A changed endpoint (including a change back) invalidates every pending callback. */
class RequestGuard {
    private var revision = 0L
    fun invalidate() { revision++ }
    fun begin(): Long { invalidate(); return revision }
    fun accepts(ticket: Long) = ticket == revision
}

@Serializable data class CapabilityConfig(val endpoint: String, val protocol: Protocol, val model: String, val effort: String,
    val vision: Boolean, val tools: Boolean) {
    companion object { fun of(p: Provider) = CapabilityConfig(p.baseUrl, p.protocol, p.model, p.effort, p.vision, p.tools) }
}
@Serializable enum class CapabilityStatus { ACCEPTED, REJECTED, UNCONFIRMED }
@Serializable data class CapabilityEvidence(val config: CapabilityConfig, val kind: String, val status: CapabilityStatus, val detail: String) {
    fun matches(p: Provider) = config == CapabilityConfig.of(p)
}
