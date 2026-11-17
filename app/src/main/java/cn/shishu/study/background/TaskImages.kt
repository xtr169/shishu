package cn.shishu.study.background

import cn.shishu.core.*
import cn.shishu.study.data.StudyRepository
import java.io.File

object TaskImages {
    fun imageData(repo: StudyRepository, s: Snapshot, itemId: String): List<String> = ImagePayloads.encode(s, itemId) { media ->
        val file = File(repo.mediaDir, media.file)
        require(file.isFile && file.length() == media.size) { "有效裁剪图片缺失，请重新裁剪；不会发送原图" }
        file.readBytes()
    }
}
