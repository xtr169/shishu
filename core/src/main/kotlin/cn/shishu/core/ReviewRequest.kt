package cn.shishu.core

import kotlinx.serialization.encodeToString

/** Shared by Android Worker and the real HTTP integration tests; one complete() per explicit send. */
object ReviewRequest {
    suspend fun run(s: Snapshot, task: StudyTask, api: ProviderApi, key: String,
        images: List<String>, onDelta: (String) -> Unit): String {
        require(task.kind == TaskKind.REVIEW && TaskQueue.validInput(s, task)) { "核对请求已过期" }
        val d = Dialogues.get(s, requireNotNull(task.dialogueId))
        require(ImageInputs.sources(s, d.itemId) == d.images && images.size == d.images.size) { "必须提供完整当前有效裁剪输入" }
        val provider = s.provider(TaskKind.REVIEW)
        require(images.isEmpty() || provider.vision) { "此核对含题图，请为核对任务配置支持图片的模型；未省略图片" }
        val input = Dialogues.context(s, task) + "\n当前原始资料：\n" + ImageInputs.fullText(s, d.itemId)
        require(input.length <= OutputPolicy.CONTEXT_CHARS) { "完整核对上下文超过80000字符；未截断历史、来源或已确认事实，请手动逐项核对" }
        val reply = api.complete(provider, key, Prompts.forTask(TaskKind.REVIEW), listOf(Turn("user", input, images)), onDelta = onDelta)
        require(reply.calls.isEmpty()) { "核对不允许工具调用" }
        return codec.encodeToString(Dialogues.checkReply(s, task, Dialogues.parse(reply.text)))
    }
}
