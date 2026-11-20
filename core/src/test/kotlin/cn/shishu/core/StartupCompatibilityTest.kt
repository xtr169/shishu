package cn.shishu.core

import org.junit.Test

/** The same synthetic scenarios also run after R8 in tools/test_optimized_core.py. */
class StartupCompatibilityTest {
    @Test fun firstOpenRoundTrip() = StartupProbe.fresh()
    @Test fun existingSchemaAndProviderSurviveUpgrade() = StartupProbe.upgrade()
    @Test fun interruptedWorkSurvivesSerializationAndRecovery() = StartupProbe.recovery()
}

object StartupProbe {
    fun fresh() {
        val loaded = RecordCodec.decode(emptyList())
        check(loaded.schema == 6 && loaded.items.isEmpty() && loaded.providers.isEmpty())
        check(loaded.events.isEmpty() && loaded.tasks.isEmpty() && loaded.knowledgePoints.isEmpty())
        val recovered = TaskQueue.recover(loaded)
        check(RecordCodec.decode(RecordCodec.encode(recovered)) == recovered)
        LibraryProjector().update(recovered)
    }

    fun upgrade() {
        val provider = Provider(id = "00000000-0000-4000-8000-000000000001", model = "offline-fixture", effort = "max", timeoutSeconds = 6000)
        val item = Item(title = "合成升级资料", text = "x² − 1 = 0", work = "x = ±1")
        val old = Snapshot(schema = 3, items = listOf(item), providers = listOf(provider),
            preferences = Preferences(defaultProviderId = provider.id, autoAnalysis = false))
        val loaded = RecordCodec.decode(RecordCodec.encode(old))
        check(loaded.schema == 6 && loaded.items.single().id == item.id)
        check(loaded.items.single().text == item.text && loaded.items.single().work == item.work)
        check(loaded.providers.single() == provider && loaded.preferences.defaultProviderId == provider.id)
        check(!loaded.preferences.autoAnalysis && loaded.events.isEmpty())
        check(RecordCodec.decode(RecordCodec.encode(loaded)) == loaded)
        LibraryProjector().update(loaded)
    }

    fun recovery() {
        val item = Item(title = "合成恢复资料", text = "求函数定义域")
        val queued = TaskQueue.enqueue(Snapshot(items = listOf(item)), TaskKind.HINT, item.id, "仅提示")
        val id = queued.tasks.single().id
        val running = TaskQueue.partial(TaskQueue.claim(queued, id, "synthetic-lease"), id, "synthetic-lease", "合成未完成前缀")
        val loaded = RecordCodec.decode(RecordCodec.encode(running))
        val recovered = TaskQueue.recover(loaded)
        check(recovered.tasks.single().status == TaskStatus.INTERRUPTED && recovered.tasks.single().lease.isEmpty())
        check(recovered.messages.last().text == "合成未完成前缀" && recovered.messages.last().status.contains("不完整"))
        check(!TaskQueue.owns(recovered, id, "synthetic-lease"))
        val manual = loaded.copy(tasks = loaded.tasks.map { it.copy(manualRetry = true) })
        check(TaskQueue.recover(RecordCodec.decode(RecordCodec.encode(manual))).tasks.single().status == TaskStatus.FAILED)
        val cancelled = TaskQueue.stop(running, id)
        check(TaskQueue.recover(RecordCodec.decode(RecordCodec.encode(cancelled))).tasks.single().status == TaskStatus.CANCELLED)
        check(RecordCodec.decode(RecordCodec.encode(recovered)) == recovered)
        LibraryProjector().update(recovered)
    }

    @JvmStatic fun main(args: Array<String>) {
        fresh(); upgrade(); recovery()
        println("PASS 3 synthetic startup data scenarios; no Android Room, Keystore, network or device execution")
    }
}
