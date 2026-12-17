package me.rerere.ai.provider

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

internal fun Context.visualInput(url: String): ByteArray {
    val uri = Uri.parse(url)
    fun stream() = when (uri.scheme) {
        "data" -> {
            require(url.startsWith("data:image/") && url.length <= 24000000)
            Base64.decode(url.substringAfter("base64,"), Base64.DEFAULT).inputStream()
        }
        "content" -> requireNotNull(contentResolver.openInputStream(uri))
        "file", null -> {
            val file = File(requireNotNull(uri.path)).canonicalFile
            require(listOf(filesDir,cacheDir).any { file.startsWith(it.canonicalFile) })
            file.inputStream()
        }
        else -> error("Local images only")
    }
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    stream().use { BitmapFactory.decodeStream(it,null,opts) }
    val size = maxOf(opts.outWidth,opts.outHeight)
    require(size in 1..32768)
    opts.inJustDecodeBounds = false
    while (size / opts.inSampleSize.coerceAtLeast(1) > 1280) opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1)*2
    val bitmap = stream().use { requireNotNull(BitmapFactory.decodeStream(it,null,opts)) }
    return try {
        val bytes = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG,90,bytes))
        bytes.toByteArray()
    } finally { bitmap.recycle() }
}

internal data class DeviceTurn(val role: String, val body: String, val images: List<String>)

internal fun DeviceWeight.turns(messages: List<UIMessage>): MutableList<DeviceTurn> {
    val lastImage = messages.indexOfLast { m -> m.parts.any { it is UIMessagePart.Image } }
    return messages.mapIndexedNotNull { i, msg ->
        val images = if (projector != null && i == lastImage)
            msg.parts.filterIsInstance<UIMessagePart.Image>().map { it.url } else emptyList()
        require(images.size <= 2) { "Maximum 2 images" }
        val body = msg.toText().replace("<|","< |").replace("<｜","< ｜")
            .replace("<__media__>","< __media__>").replace("<end_of_utterance>","< end_of_utterance>")
        if (body.isBlank() && images.isEmpty()) null else DeviceTurn(msg.role.name.lowercase(),body,images)
    }.toMutableList()
}

internal fun DeviceWeight.prompt(turns: List<DeviceTurn>) = buildString {
    if (family == "SmolVLM2") append("<|im_start|>")
    for ((role,body,images) in turns) {
        val text = "<__media__>".repeat(images.size) + body
        when (family) {
            "SmolVLM2" -> append("${role.replaceFirstChar { it.uppercase() }}: $text<end_of_utterance>\n")
            "DeepSeek" -> append(when (role) {
                "system" -> "$text\n"
                "assistant" -> "<｜Assistant｜>$text<｜end▁of▁sentence｜>"
                else -> "<｜User｜>$text"
            })
            else -> append("<|im_start|>$role\n$text<|im_end|>\n")
        }
    }
    append(when (family) {
        "DeepSeek" -> "<｜Assistant｜><think>\n"
        "SmolVLM2" -> "Assistant:"
        "Qwen" -> "<|im_start|>assistant\n<think>\n\n</think>\n\n"
        else -> "<|im_start|>assistant\n"
    })
}
