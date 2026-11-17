package cn.shishu.core

import kotlinx.coroutines.runBlocking

/** Never run by normal tests. No request/response, URL or credential is logged. */
object LiveSmoke {
    @JvmStatic fun main(args: Array<String>) = runBlocking {
        val key = System.getenv("OPENAI_API_KEY")?.takeIf { it.isNotBlank() } ?: error("Smoke credential unavailable")
        val base = System.getenv("OPENAI_BASE_URL")?.takeIf { it.isNotBlank() } ?: error("Smoke base URL unavailable")
        val api = ProviderApi()
        for (protocol in Protocol.entries.filter { args.isEmpty() || it.name in args }) {
            val provider = Provider(baseUrl = base, model = "gpt-6-astra", protocol = protocol, effort = "max",
                supportedEfforts = listOf("max"), stream = false, outputTokens = 256, timeoutSeconds = 60)
            try {
                val reply = api.complete(provider, key, "这是无个人数据的接口能力冒烟测试。", listOf(Turn("user", "只回复 OK。")))
                println("$protocol: successful response; model=gpt-6-astra; effort=max; characters=${reply.text.length}")
            } catch (e: Exception) {
                println("$protocol: not verified; ${if (e is ProviderFailure) e.message else e.javaClass.simpleName}")
            }
        }
    }
}
