@file:OptIn(com.google.ai.edge.litertlm.ExperimentalApi::class)

package me.rerere.ai.provider

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.Modality as NativeModality
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

internal data class VisionProfile(val tokens: Int, val gpuOnly: Boolean = false)
private val profiles = ConcurrentHashMap<String, VisionProfile>()

internal fun LiteWeights.visionProfile(dir: File): VisionProfile {
    val fallback = VisionProfile(if (vision) 512 else 0)
    if (!installed(dir)) return fallback
    profiles[sha]?.let { return it }
    val profile = try {
        ModelInfo.from(file(dir).absolutePath).use { info ->
            if (!info.inputModalities().vision) return@use VisionProfile(0)
            val backends = info.supportedBackends(NativeModality.VISION)
            if (backends.isNotEmpty() && backends.none { it == BackendType.CPU || it == BackendType.GPU }) {
                return@use VisionProfile(0)
            }
            VisionProfile(
                info.maxVisionTokenBudget().takeIf { it > 0 } ?: 512,
                BackendType.GPU in backends && BackendType.CPU !in backends
            )
        }
    } catch (_: Exception) {
        return fallback
    } catch (_: LinkageError) {
        return fallback
    }
    profiles[sha] = profile
    return profile
}

internal fun imageFile(uploads: File, url: String): File {
    val uri = URI(url)
    require(uri.scheme == "file" && uri.authority == null)
    val file = File(uri).canonicalFile
    require(file.parentFile == uploads.canonicalFile && file.isFile && file.length() in 1L..32L * 1024 * 1024)
    return file
}

internal fun imageSample(width: Int, height: Int): Int {
    require(width > 0 && height > 0 && width.toLong() * height <= 128_000_000)
    var sample = 1
    while (maxOf(width, height) / sample > 1280) sample *= 2
    return sample
}

internal fun readLiteImage(uploads: File, url: String): ByteArray {
    val file = imageFile(uploads, url)
    val bitmap = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(imageSample(info.size.width, info.size.height))
        }
    } else {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        options.inJustDecodeBounds = false
        options.inSampleSize = imageSample(options.outWidth, options.outHeight)
        requireNotNull(BitmapFactory.decodeFile(file.path, options))
    }
    return try {
        val out = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out))
        out.toByteArray()
    } finally {
        bitmap.recycle()
    }
}

internal fun liteContents(prompt: String, image: ByteArray?): Contents =
    if (image == null) Contents.of(prompt)
    else Contents.of(Content.ImageBytes(image), Content.Text(prompt))
