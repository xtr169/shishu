package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.io.*
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable data class BackupEntry(val size: Long, val sha256: String)
@Serializable data class BackupManifest(val format: Int = 1, val schema: Int = 2, val entries: Map<String, BackupEntry>)
data class StagedBackup(val snapshot: Snapshot, val directory: File) : Closeable { override fun close() { directory.deleteRecursively() } }

object Backup {
    const val MAX_TOTAL = 256L * 1024 * 1024
    private const val MAX_METADATA = 8L * 1024 * 1024
    private const val MAX_MEDIA = 25L * 1024 * 1024
    fun sha(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256"); val buffer = ByteArray(64 * 1024)
        while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        digest.digest().joinToString("") { "%02x".format(it) }
    }
    private fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    fun write(snapshot: Snapshot, mediaDir: File, output: OutputStream) {
        val used = snapshot.links.map { it.mediaId }.toSet()
        val s = snapshot.copy(media = snapshot.media.filter { it.id in used })
        Validation.snapshot(s)
        val data = codec.encodeToString(s).toByteArray(Charsets.UTF_8)
        require(data.size <= MAX_METADATA) { "逻辑数据超过备份大小限制" }
        val entries = linkedMapOf("data.json" to BackupEntry(data.size.toLong(), sha(data)))
        var total = data.size.toLong()
        s.media.forEach { media ->
            val file = File(mediaDir, media.file)
            require(file.isFile && file.length() == media.size && sha(file) == media.sha256) { "附件缺失或损坏：无法生成完整备份" }
            total += file.length(); require(total <= MAX_TOTAL) { "备份超过 256 MB 首版限制" }
            entries["media/${media.file}"] = BackupEntry(media.size, media.sha256)
        }
        val manifest = codec.encodeToString(BackupManifest(schema = s.schema, entries = entries)).toByteArray()
        require(manifest.size <= MAX_METADATA && total + manifest.size <= MAX_TOTAL) { "备份包含清单后的大小超过安全限制" }
        ZipOutputStream(BufferedOutputStream(LimitedOutputStream(output))).use { zip ->
            fun bytes(name: String, value: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(value); zip.closeEntry() }
            bytes("manifest.json", manifest); bytes("data.json", data)
            s.media.forEach { media -> zip.putNextEntry(ZipEntry("media/${media.file}")); File(mediaDir, media.file).inputStream().use { it.copyTo(zip) }; zip.closeEntry() }
        }
    }
    fun inspect(input: InputStream, stagingRoot: File): StagedBackup {
        stagingRoot.mkdirs()
        val temp = Files.createTempDirectory(stagingRoot.toPath(), "restore-").toFile()
        try {
            val seen = linkedSetOf<String>(); var total = 0L
            ZipInputStream(BufferedInputStream(LimitedInputStream(input, MAX_TOTAL))).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break; val name = entry.name
                    require(!entry.isDirectory && name.length <= 100 && validName(name) && seen.add(name) && seen.size <= 20_002) { "备份包含重复、非法路径或过多条目" }
                    val limit = if (name.startsWith("media/")) MAX_MEDIA else MAX_METADATA
                    require(entry.size <= limit) { "备份条目过大" }
                    val file = File(temp, name); file.parentFile?.mkdirs(); var entrySize = 0L
                    file.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) { val n = zip.read(buffer); if (n < 0) break
                            entrySize += n; total += n
                            require(entrySize <= limit && total <= MAX_TOTAL) { "备份解压大小超过安全限制" }; out.write(buffer, 0, n)
                        }
                    }
                    zip.closeEntry()
                }
            }
            require(seen.containsAll(listOf("manifest.json", "data.json"))) { "备份缺少清单或数据文件" }
            val manifest = codec.decodeFromString<BackupManifest>(File(temp, "manifest.json").readText())
            require(manifest.format == 1 && manifest.schema in 1..2) { "不支持此备份版本，请先升级应用" }
            require(manifest.entries.keys + "manifest.json" == seen) { "清单与归档文件不一致" }
            manifest.entries.forEach { (name, expected) ->
                require(validName(name) && name != "manifest.json" && expected.size >= 0 && expected.sha256.matches(Regex("[a-f0-9]{64}"))) { "备份清单非法" }
                val file = File(temp, name)
                require(file.length() == expected.size && sha(file) == expected.sha256) { "备份校验失败，原资料不会被覆盖" }
            }
            val original = codec.decodeFromString<Snapshot>(File(temp, "data.json").readText())
            require(original.schema == manifest.schema) { "清单与数据版本不一致" }
            val s = Migrations.upgrade(original)
            Validation.snapshot(s)
            s.providers.forEach { ProtocolAdapter.base(it); ProtocolAdapter.validate(it) }
            val mediaNames = s.media.map { "media/${it.file}" }.toSet()
            require(mediaNames + setOf("data.json", "manifest.json") == seen) { "附件与数据库引用不一致" }
            s.media.forEach { m -> val manifestEntry = manifest.entries.getValue("media/${m.file}")
                require(manifestEntry.size == m.size && manifestEntry.sha256 == m.sha256) { "附件元数据与清单不一致" }
            }
            return StagedBackup(s, temp)
        } catch (e: Exception) { temp.deleteRecursively(); throw IllegalArgumentException(e.message?.take(200) ?: "备份无效", e) }
    }
    private fun validName(name: String) = name in setOf("manifest.json", "data.json") || name.matches(Regex("media/[a-f0-9-]{36}\\.(jpg|png|webp)"))
    private class LimitedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var count = 0L
        override fun read(): Int { val n = `in`.read(); if (n >= 0) checkSize(1); return n }
        override fun read(b: ByteArray, off: Int, len: Int): Int { val n = `in`.read(b, off, len); if (n > 0) checkSize(n); return n }
        private fun checkSize(n: Int) { count += n; require(count <= limit) { "备份压缩大小超过安全限制" } }
    }
    private class LimitedOutputStream(output: OutputStream) : FilterOutputStream(output) {
        private var count = 0L
        override fun write(b: Int) { checkSize(1); out.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { checkSize(len); out.write(b, off, len) }
        private fun checkSize(n: Int) { count += n; require(count <= MAX_TOTAL) { "备份归档超过 256 MB，导出未完成" } }
    }
}
