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
    private val db = Room.databaseBuilder(context, StudyDatabase::class.java, "shishu.db").build()
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(Snapshot())
    val state = mutable.asStateFlow()
    val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
    var ready = false; private set

    suspend fun initialize() = withContext(Dispatchers.IO) { mutex.withLock {
        val loaded = decode(db.records().all())
        val recovered = loaded.copy(messages = loaded.messages.map { if (it.status == "进行中") it.copy(status = "上次请求中断，可重新发送", text = it.text.ifBlank { "未收到完整回应" }) else it }, jobs = loaded.jobs.map {
            if (it.state == JobState.RUNNING) it.copy(state = JobState.FAILED, error = "上次整理中断，原图已保存，可重试") else it
        })
        Validation.snapshot(recovered)
        persist(recovered); mutable.value = recovered; ready = true
    } }

    suspend fun change(transform: (Snapshot) -> Snapshot) = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready) { "资料正在加载，请稍后" }
        val next = transform(mutable.value)
        Validation.snapshot(next)
        withContext(NonCancellable) { persist(next); mutable.value = next }
    } }

    /** Entire logical snapshot is committed atomically; no uncheckpointed database file copies. */
    private suspend fun persist(s: Snapshot) = db.withTransaction {
        db.records().clear(); db.records().insert(encode(s))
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
                val target = if (itemId == null) Item(id = id, title = "待整理资料", needsCheck = true) else s.item(id)
                val next = s.copy(items = if (itemId == null) s.items + target else s.items,
                    media = s.media + added, links = s.links + added.map { ItemMedia(id, it.id) },
                    jobs = s.jobs + ImportJob(itemId = id))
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
            val original = staged.snapshot
            val restored = original.copy(media = restoredMedia, providers = original.providers.map { it.copy(id = idMap.getValue(it.id), capabilityReport = "从备份恢复；需重新填写密钥并测试") },
                preferences = original.preferences.copy(defaultProviderId = original.preferences.defaultProviderId?.let(idMap::getValue),
                    overrides = original.preferences.overrides.mapValues { idMap.getValue(it.value) }, contextEpoch = now()),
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

    private fun encode(s: Snapshot): List<StoredRecord> = buildList {
        s.items.forEach { add(StoredRecord("item", it.id, null, codec.encodeToString(it))) }
        s.media.forEach { add(StoredRecord("media", it.id, null, codec.encodeToString(it))) }
        s.links.forEach { add(StoredRecord("link", "${it.itemId}/${it.mediaId}/${it.role}", it.itemId, codec.encodeToString(it))) }
        s.events.forEach { add(StoredRecord("event", it.id, it.itemId, codec.encodeToString(it))) }
        s.memories.forEach { add(StoredRecord("memory", it.id, it.itemId, codec.encodeToString(it))) }
        s.messages.forEach { add(StoredRecord("message", it.id, it.itemId, codec.encodeToString(it))) }
        s.jobs.forEach { add(StoredRecord("job", it.id, it.itemId, codec.encodeToString(it))) }
        s.providers.forEach { add(StoredRecord("provider", it.id, null, codec.encodeToString(it))) }
        s.reviews.forEach { add(StoredRecord("review", it.id, null, codec.encodeToString(it))) }
        add(StoredRecord("preferences", "settings", null, codec.encodeToString(s.preferences)))
    }
    private fun decode(rows: List<StoredRecord>): Snapshot {
        fun payloads(type: String) = rows.filter { it.type == type }.map { it.payload }
        require(rows.all { it.type in setOf("item", "media", "link", "event", "memory", "message", "job", "provider", "review", "preferences") }) { "未知数据库记录版本" }
        return Snapshot(items = payloads("item").map { codec.decodeFromString(it) }, media = payloads("media").map { codec.decodeFromString(it) },
            links = payloads("link").map { codec.decodeFromString(it) }, events = payloads("event").map { codec.decodeFromString(it) },
            memories = payloads("memory").map { codec.decodeFromString(it) }, messages = payloads("message").map { codec.decodeFromString(it) },
            jobs = payloads("job").map { codec.decodeFromString(it) }, providers = payloads("provider").map { codec.decodeFromString(it) },
            reviews = payloads("review").map { codec.decodeFromString(it) },
            preferences = payloads("preferences").firstOrNull()?.let { codec.decodeFromString(it) } ?: Preferences())
    }
}
