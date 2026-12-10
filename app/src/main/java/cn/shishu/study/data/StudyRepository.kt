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
    private val db = Room.databaseBuilder(context, StudyDatabase::class.java, "shishu.db").addMigrations(StudyDatabase.MIGRATION_1_2, StudyDatabase.MIGRATION_2_3, StudyDatabase.MIGRATION_3_4, StudyDatabase.MIGRATION_4_5, StudyDatabase.MIGRATION_5_6, StudyDatabase.MIGRATION_6_7).build()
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
        val safe = ErrorEvidence.withdrawInvalid(TaskQueue.recover(loaded))
        val recovered = safe.copy(messages = safe.messages.map { if (it.status == "进行中") it.copy(status = "上次请求中断，可重新发送", text = it.text.ifBlank { "未收到完整回应" }) else it }, jobs = loaded.jobs.map {
            if (it.state == JobState.RUNNING) it.copy(state = JobState.FAILED, error = "上次整理中断，原图已保存，可重试") else it
        })
        Validation.snapshot(recovered)
        persist(recovered); mutable.value = recovered; ready = true
        recovered.receipts.filter { it.targets.any { target -> target.body == BodyState.SAVED } }.forEach { resumeDirectory(it.id) }
    } }

    suspend fun change(transform: (Snapshot) -> Snapshot) = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready) { "资料正在加载，请稍后" }
        commit(transform(mutable.value))
    } }
    suspend fun applyReview(request: ReviewConfirmation): ReviewApplication = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready) { "资料正在加载，请稍后" }
        request.submit({ mutable.value }, ::commit)
    } }
    suspend fun readStudentWork(itemId: String) = localReading { IntakeBodies.reuseSaved(it, itemId) }
    suspend fun readTranscriptPreview(dialogueId: String) = localReading { IntakeBodies.refreshPreview(it, dialogueId) }
    private suspend fun localReading(read: (Snapshot) -> Snapshot) = withContext(Dispatchers.IO) { mutex.withLock {
        if (ready) {
            val before = mutable.value
            val next = read(before)
            if (next !== before) commit(next)
        }
    } }
    suspend fun saveBodies(receiptId: String, revision: Long, selected: Set<String>, operation: String): List<String> = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready)
        val result = IntakeBodies.saveBodies(mutable.value, receiptId, revision, selected, operation)
        commit(result.snapshot)
        resumeDirectory(receiptId)
        result.ids
    } }
    private suspend fun resumeDirectory(id: String) {
        val initial = mutable.value
        val next = try { IntakeDirectory.continueLocal(initial,id) } catch (failure: IllegalArgumentException) {
            val receipt = initial.receipts.single { it.id == id }
            Intakes.put(initial,receipt.copy(directoryNote = "正文已保留；关联与当前目录冲突，未应用"))
        }
        if (next != initial) commit(next)
    }
    private suspend fun commit(candidate: Snapshot) {
        val next = TaskQueue.reconcile(mutable.value, candidate, { kind -> configured(candidate, kind) }, online())
        Validation.snapshot(next)
        withContext(NonCancellable) { persist(next); mutable.value = next }
    }

    /** Entire logical snapshot is committed atomically; no uncheckpointed database file copies. */
    private fun configured(s: Snapshot, task: TaskKind): Boolean = runCatching { val p = s.provider(task); p.model.isNotBlank() && KeyVault(context).has(p.id) }.getOrDefault(false)
    private fun online(): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
    suspend fun refreshTasks() = change { it }
    suspend fun authorizeDispatch(id:String, lease:String, expected:Provider, credential:String, prepared:StudyTask) = change { current ->
        val task=current.tasks.single { it.id==id };val provider=current.provider(task.kind)
        require(provider==expected && configured(current,task.kind) && KeyVault(context).get(provider.id)==credential && online()) { "模型配置、网络或密钥已变化，未发送" }
        require(ImageInputs.sources(current,requireNotNull(task.itemId)).isEmpty() || provider.vision) { "配置不支持图片" }
        RequestPolicy.requestMillis(provider)
        TaskQueue.markDispatch(current,id,lease,prepared)
    }
    private suspend fun persist(s: Snapshot) {
        val next = encoder.encode(s).map { StoredRecord(it.type, it.id, it.owner, it.payload) }.associateBy { it.type to it.id }
        db.withTransaction {
            (persisted.keys - next.keys).forEach { (type, id) -> db.records().delete(type, id) }
            val changed = next.filter { (key, value) -> persisted[key] != value }.values.toList()
            if (changed.isNotEmpty()) db.records().insert(changed)
        }
        persisted = next
    }
    suspend fun addImages(uris: List<Uri>, ticket: ImportTicket): String = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready) { "资料正在加载" }
        val id = ticket.itemId
        val beforeIds = mutable.value.pendingImages.map { it.id }.toSet()
        commit(Captures.reserveImport(mutable.value, ticket, uris.map { it.toString() }))
        val pending = mutable.value.pendingImages.filter { it.id !in beforeIds }
        pending.forEach { p -> copyPending(p) }
        id
    } }
    fun newCaptureItem(id: String = newId()) = Captures.newItem(mutable.value.preferences, id)
    private suspend fun copyPending(p: PendingImage) {
        var created: Media? = null
        try {
            created = copyImage(Uri.parse(p.sourceUri))
            commit(Captures.copied(mutable.value, p.id, created))
        } catch (e: Exception) {
            created?.let { if (mutable.value.media.none { m -> m.id == it.id }) File(mediaDir, it.file).delete() }
            commit(mutable.value.copy(pendingImages = mutable.value.pendingImages.map { if (it.id == p.id) it.copy(state = PendingImageState.FAILED,
                error = if (e is IllegalArgumentException || e is IllegalStateException) e.message.orEmpty().take(200) else "图片保存失败，原有资料未受影响，请重新选择") else it }))
        }
    }
    suspend fun retryImage(id: String) = withContext(Dispatchers.IO) { mutex.withLock {
        val p = mutable.value.pendingImages.first { it.id == id }
        require(p.sourceUri.isNotBlank()) { "请重新选择此图片" }
        copyPending(p)
    } }
    suspend fun confirmCrop(id: String, spec: CropSpec, whole: Boolean) = withContext(Dispatchers.IO) { mutex.withLock {
        val p = mutable.value.pendingImages.first { it.id == id }
        val original = mutable.value.media.first { it.id == p.originalMediaId }
        val chosen = if (whole) spec.copy(rect = CropRect()) else spec
        val derived = AndroidCrop.write(original, File(mediaDir, original.file), mediaDir, chosen)
        try { commit(Captures.confirmImage(mutable.value, id, derived, chosen, whole)) }
        finally { if (mutable.value.media.none { it.id == derived.id }) File(mediaDir, derived.file).delete() }
    } }
    private fun copyImage(uri: Uri): Media {
        require(uri.scheme in setOf("content", "file")) { "图片来源无效，请通过系统相册或相机选择" }
        if (uri.scheme == "file") {
            val capture = File(context.filesDir, "capture").canonicalFile
            val file = File(requireNotNull(uri.path)).canonicalFile
            require(file.parentFile == capture && file.name.matches(Regex("[a-f0-9-]{36}\\.jpg"))) { "仅能读取本次相机输出" }
        }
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
            val hash = Backup.sha(temp)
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
            val original = KnowledgeRestoration.prepare(Captures.fromBackup(Migrations.upgrade(staged.snapshot)),mutable.value)
            val restored = original.copy(knowledgeProposals = original.knowledgeProposals.map { if(it.state == ProposalState.PENDING) it.copy(state = ProposalState.STALE, result = "从备份恢复；旧提案需重新核对，未自动联网") else it }, media = restoredMedia, providers = original.providers.map { it.copy(id = idMap.getValue(it.id), capabilityReport = "从备份恢复；需重新填写密钥并测试") },
                preferences = original.preferences.copy(defaultProviderId = original.preferences.defaultProviderId?.let(idMap::getValue),
                    overrides = original.preferences.overrides.mapValues { idMap.getValue(it.value) }, contextEpoch = maxOf(now(), mutable.value.preferences.contextEpoch + 1, original.preferences.contextEpoch + 1), autoAnalysis = false, autoConsent = false),
                tasks = original.tasks.map { if (it.status !in TaskQueue.terminal) it.copy(status = TaskStatus.PAUSED, lease = "", error = "从备份恢复；重新确认输入、提供商和用量后发起任务") else it },
                messages = original.messages.map { if (it.status != "完成") it.copy(status = "备份中的未完成内容") else it },
                jobs = original.jobs.map { if (it.state == JobState.RUNNING) it.copy(state = JobState.FAILED, error = "备份中的任务中断，请重试") else it })
            Validation.snapshot(restored)
            withContext(NonCancellable) { persist(restored); committed = true; mutable.value = restored }
        } finally { if (!committed) created.forEach { it.delete() } }
    } }

    suspend fun clearUnusedMedia(): Long = withContext(Dispatchers.IO) { mutex.withLock {
        check(ready)
        val used = mutable.value.referencedMedia()
        val next = mutable.value.copy(media = mutable.value.media.filter { it.id in used })
        val files = next.media.map { it.file }.toSet()
        persist(next); mutable.value = next
        var bytes = 0L
        mediaDir.listFiles()?.filter { it.name !in files }?.forEach { file -> val size = file.length(); if (file.delete()) bytes += size }
        bytes
    } }

    private fun decode(rows: List<StoredRecord>): Snapshot = RecordCodec.decode(rows.map { LogicalRecord(it.type, it.id, it.owner, it.payload) })
}
