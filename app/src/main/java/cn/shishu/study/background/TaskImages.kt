package cn.shishu.study.background

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import cn.shishu.core.*
import cn.shishu.study.data.StudyRepository
import java.io.ByteArrayOutputStream

object TaskImages {
    fun imageData(repo: StudyRepository, s: Snapshot, itemId: String): List<String> {
        val media = s.links.filter { it.itemId == itemId }.distinctBy { it.mediaId }
        require(media.size <= 8) { "单次模型整理最多 8 张图，可先手动拆分；原图均已保存" }
        return media.map { link ->
            val file = requireNotNull(repo.mediaFile(link.mediaId)) { "原图文件缺失，请从备份恢复" }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1; while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2200) sample *= 2
            val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })) { "图片无法读取" }
            val output = ByteArrayOutputStream(); bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output); bitmap.recycle()
            require(output.size() <= 3 * 1024 * 1024) { "发送的图片过大，请手动拆分" }
            "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        }
    }
}
