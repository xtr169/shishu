package cn.shishu.study.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.room.Room
import androidx.room.withTransaction
import cn.shishu.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.io.File
import java.security.MessageDigest

class StudyRepository(val context: Context) {
    private val db = Room.databaseBuilder(context, StudyDatabase::class.java, "shishu.db").addMigrations(StudyDatabase.MIGRATION_1_2).build()
    private val mutex = Mutex()
    private val encoder = RecordCodec.Encoder()
    private var persisted = emptyMap<Pair<String, String>, StoredRecord>()
    private val mutable = MutableStateFlow(Snapshot())
    val state = mutable.asStateFlow()
    val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
    var ready = false; private set

    suspend fun initialize() = withContext(Dispatchers.IO) { mutex.withLock {
        if (ready) return@withLock
        val rows = db.records().all()
        persisted = rows.associateBy { it.type to it.id }
        val loaded = decode(rows)
        val recovered = TaskQueue.recover(loaded).copy(messages = TaskQueue.recover(loaded).messages.map { if (it.status == "进行中") it.copy(status = "上次请求中断，可重新发送", text = it.text.ifBlank { "未收到完整回应" }) else it }, jobs = loaded.jobs.map {
            if (it.state == JobState.RUNNING) it.copy(state = JobState.FAILED, error = "上次整理中断，原图已保存，可重试") else it
        })
        Validation.snapshot(recovered)
        persist(recovered); mutable.value = recovered; ready = true
    } }

    suspend fun change(transform: (Snapshot) -> Snapshot) = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready) { "资料正在加载，请稍后" }
        val before = mutable.value
        val candidate = transform(before)
        val next = TaskQueue.reconcile(before, candidate, { kind -> configured(candidate, kind) }, online())
        Validation.snapshot(next)
        withContext(NonCancellable) { persist(next); mutable.value = next }
    } }

    /** Entire logical snapshot is committed atomically; no uncheckpointed database file copies. */
    private fun configured(s: Snapshot, task: TaskKind): Boolean = runCatching { val p = s.provider(task); p.model.isNotBlank() && KeyVault(context).has(p.id) }.getOrDefault(false)
    private fun online(): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
    suspend fun refreshTasks() = change { it }
    private suspend fun persist(s: Snapshot) {
        val next = encoder.encode(s).map { StoredRecord(it.type, it.id, it.owner, it.payload) }.associateBy { it.type to it.id }
        db.withTransaction {
            (persisted.keys - next.keys).forEach { (type, id) -> db.records().delete(type, id) }
            val changed = next.filter { (key, value) -> persisted[key] != value }.values.toList()
            if (changed.isNotEmpty()) db.records().insert(changed)
        }
        persisted = next
    }
    suspend fun addImages(uris: List<Uri>, itemId: String? = null): String = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready) { "资料正在加载" }
        require(uris.isNotEmpty() && uris.size <= 12) { "每次选择 1–12 张图片" }
        val added = mutableListOf<Media>()
        var committed = false
        try {
            for (uri in uris) added += copyImage(uri)
            val id = itemId ?: newId()
            run {
                val s = mutable.value
                val target = if (itemId == null) Item(id = id, title = "待整理资料", needsCheck = true,
                    collection = s.preferences.importCollection, kind = if (s.preferences.importCollection == ItemCollection.NOTE) ItemKind.NOTE else ItemKind.QUESTION,
                    reason = when(s.preferences.importCollection) { ItemCollection.WRONG -> "不会"; ItemCollection.CLASSROOM -> "课堂重点"; ItemCollection.NOTE -> "笔记"; else -> "收藏" }) else s.item(id)
                val saved = s.copy(items = if (itemId == null) s.items + target else s.items,
                    media = s.media + added, links = s.links + added.map { ItemMedia(id, it.id) },
                    jobs = s.jobs)
                val next = TaskQueue.reconcile(s, saved, { kind -> configured(saved, kind) }, online())
                Validation.snapshot(next)
                withContext(NonCancellable) { persist(next); mutable.value = next; committed = true }
            }
            id
        } catch (e: Exception) { if (!committed) added.forEach { File(mediaDir, it.file).delete() }; throw e }
    } }
    private fun copyImage(uri: Uri): Media {
        val id = newId(); val temp = File(mediaDir, "$id.part")
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "无法读取图片，请重新选择" }
                temp.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024); var total = 0L
                    while (true) { val n = input.read(buf); if (n == -1) break
                        total += n; require(total <= 25L * 1024 * 1024) { "单张图片不能超过 25 MB" }; output.write(buf, 0, n)
                    }
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(temp.path, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 100_000_000) { "图片格式不支持或像素过大" }
            val mime = bounds.outMimeType
            val ext = when (mime) { "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; else -> error("请使用 JPEG、PNG 或 WebP 图片") }
            val hash = MessageDigest.getInstance("SHA-256").digest(temp.readBytes()).joinToString("") { "%02x".format(it) }
            val target = File(mediaDir, "$id.$ext")
            check(temp.renameTo(target)) { "无法保存图片，检查存储空间" }
            return Media(id, target.name, hash, target.length(), mime)
        } finally { temp.delete() }
    }
    fun mediaFile(mediaId: String): File? = state.value.media.find { it.id == mediaId }?.let { File(mediaDir, it.file) }

    suspend fun export(output: java.io.OutputStream) = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready); Backup.write(mutable.value, mediaDir, output)
    } }

    /** New unique media filenames make the old database/media safe at every crash boundary. */
    suspend fun restore(staged: StagedBackup) = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready)
        val created = mutableListOf<File>()
        var committed = false
        try {
            val restoredMedia = staged.snapshot.media.map { media ->
                val source = File(staged.directory, "media/${media.file}")
                require(source.length() == media.size && Backup.sha(source) == media.sha256) { "待恢复文件发生变化，请重新选择备份" }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(source.path, bounds)
                require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 100_000_000) { "备份包含无法读取的图片" }
                val name = "${newId()}.${media.file.substringAfterLast('.')}"
                val target = File(mediaDir, name); created += target; source.copyTo(target, overwrite = false)
                media.copy(file = name)
            }
            val idMap = staged.snapshot.providers.associate { it.id to newId() }
            val original = Migrations.upgrade(staged.snapshot)
            val restored = original.copy(media = restoredMedia, providers = original.providers.map { it.copy(id = idMap.getValue(it.id), capabilityReport = "从备份恢复；需重新填写密钥并测试") },
                preferences = original.preferences.copy(defaultProviderId = original.preferences.defaultProviderId?.let(idMap::getValue),
                    overrides = original.preferences.overrides.mapValues { idMap.getValue(it.value) }, contextEpoch = maxOf(now(), mutable.value.preferences.contextEpoch + 1), autoAnalysis = false, autoConsent = false),
                tasks = original.tasks.map { if (it.status !in TaskQueue.terminal) it.copy(status = TaskStatus.PAUSED, lease = "", error = "从备份恢复；重新确认输入、提供商和用量后发起任务") else it },
                messages = original.messages.map { if (it.status != "完成") it.copy(status = "备份中的未完成内容") else it },
                jobs = original.jobs.map { if (it.state == JobState.RUNNING) it.copy(state = JobState.FAILED, error = "备份中的任务中断，请重试") else it })
            Validation.snapshot(restored)
            withContext(NonCancellable) { persist(restored); committed = true; mutable.value = restored }
        } finally { if (!committed) created.forEach { it.delete() } }
    } }

    suspend fun clearUnusedMedia(): Long = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready)
        val used = mutable.value.links.map { it.mediaId }.toSet()
        val next = mutable.value.copy(media = mutable.value.media.filter { it.id in used })
        val files = next.media.map { it.file }.toSet()
        persist(next); mutable.value = next
        var bytes = 0L
        mediaDir.listFiles()?.filter { it.name !in files }?.forEach { file -> val size = file.length(); if (file.delete()) bytes += size }
        bytes
    } }

    private fun decode(rows: List<StoredRecord>): Snapshot = RecordCodec.decode(rows.map { LogicalRecord(it.type, it.id, it.owner, it.payload) })
}
