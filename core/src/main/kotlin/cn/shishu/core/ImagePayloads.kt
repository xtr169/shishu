package cn.shishu.core

import java.util.Base64
import java.security.MessageDigest

object ImagePayloads {
    const val MAX_IMAGE_BYTES = 12 * 1024 * 1024
    const val MAX_TOTAL_BYTES = 16 * 1024 * 1024
    fun encode(s: Snapshot, itemId: String, read: (Media) -> ByteArray): List<String> {
        var total = 0L
        return ImageInputs.selected(s, itemId).map { (_, media) ->
            require(media.size <= MAX_IMAGE_BYTES) { "有效图片超过12MB网络上限，请重新裁剪；未上传原图" }
            total += media.size; require(total <= MAX_TOTAL_BYTES) { "完整图片总量超过16MB，请明确拆分；没有省略图片" }
            val bytes = read(media)
            require(bytes.size.toLong() == media.size && MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } == media.sha256) {
                "有效图片缺失或损坏，请重新裁剪；不会回退发送原图"
            }
            "data:${media.mime};base64," + Base64.getEncoder().encodeToString(bytes)
        }
    }
}
