package cn.shishu.core

import java.io.File
import java.io.OutputStream

/** Independent immutable derivative; callers change the selected DB reference only after this succeeds. */
object DerivedImageStore {
    fun write(directory: File, original: Media, spec: CropSpec, encode: (OutputStream) -> Unit): Media {
        CropGeometry.validate(spec)
        val id = newId(); val temp = File(directory, "$id.part"); val target = File(directory, "$id.png")
        try {
            temp.outputStream().use { out -> encode(out); out.fd.sync() }
            require(temp.length() in 1..25L*1024*1024) { "裁剪图为空或超过25MB，原图和先前选区保留" }
            check(temp.renameTo(target)) { "无法保存裁剪图，请检查空间" }
            return Media(id = id, file = target.name, sha256 = Backup.sha(target), size = target.length(), mime = "image/png", sourceId = original.id, crop = spec)
        } catch (e: Exception) { target.delete(); throw e } finally { temp.delete() }
    }
}
