package io.mo.xatype.keyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import android.util.LruCache
import io.mo.xatype.provider.LogContentProvider
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.roundToInt

internal object KeycapImages {
    private const val KEY_DIMENSION = 384
    private const val COLLAGE_DIMENSION = 1440
    private const val MAX_ASSET_BYTES = 9 * 1024 * 1024

    private fun directory(context: Context) = File(context.filesDir, "keycap_images")

    fun file(context: Context, id: String): File {
        require(KeycapStyles.isImageId(id)) { "键帽图片标识无效" }
        return File(directory(context), "$id.png")
    }

    fun fromUri(context: Context, uri: Uri, collage: Boolean = false): String {
        val limit = if (collage) COLLAGE_DIMENSION else KEY_DIMENSION
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val (width, height) = size(info.size.width, info.size.height, limit)
                decoder.setTargetSize(width, height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
            }
        } else decodeLegacy(context, uri, limit)
        val bytes = java.io.ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "无法保存键帽图片" }
            output.toByteArray()
        }
        return store(context, bytes)
    }

    fun readAsset(input: InputStream): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            require(output.size() + read <= MAX_ASSET_BYTES) { "键帽图片文件过大" }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    @Synchronized
    fun store(context: Context, bytes: ByteArray, expectedId: String? = null): String {
        require(bytes.size <= MAX_ASSET_BYTES) { "键帽图片文件过大" }
        val id = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        require(expectedId == null || expectedId == id) { "键帽图片内容校验失败" }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outMimeType == "image/png" && options.outWidth in 1..COLLAGE_DIMENSION &&
            options.outHeight in 1..COLLAGE_DIMENSION) { "键帽图片无效" }
        val file = file(context, id)
        if (file.isFile) return id
        check(file.parentFile?.let { it.isDirectory || it.mkdirs() } == true) { "无法创建键帽图片目录" }
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (failure: Exception) {
            atomic.failWrite(stream)
            throw failure
        }
        return id
    }

    private fun size(w: Int, h: Int, limit: Int): Pair<Int, Int> {
        require(w > 0 && h > 0) { "图片尺寸无效" }
        val ratio = (limit.toFloat() / max(w, h)).coerceAtMost(1f)
        return (w * ratio).roundToInt().coerceAtLeast(1) to (h * ratio).roundToInt().coerceAtLeast(1)
    }

    private fun decodeLegacy(context: Context, uri: Uri, limit: Int): Bitmap {
        val resolver = context.contentResolver
        fun stream() = checkNotNull(resolver.openInputStream(uri)) { "无法读取图片" }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        stream().use { BitmapFactory.decodeStream(it, null, options) }
        val (width, height) = size(options.outWidth, options.outHeight, limit)
        var sample = 1
        while (max(options.outWidth, options.outHeight) / sample / 2 >= limit) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        val decoded = checkNotNull(stream().use { BitmapFactory.decodeStream(it, null, options) }) { "无法解码图片" }
        val scaled = Bitmap.createScaledBitmap(decoded, width, height, true)
        val orientation = runCatching { stream().use { ExifInterface(it).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } }.getOrDefault(1)
        return orient(scaled, orientation)
    }

    private fun orient(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            2 -> matrix.setScale(-1f, 1f)
            3 -> matrix.setRotate(180f)
            4 -> matrix.setScale(1f, -1f)
            5 -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            6 -> matrix.setRotate(90f)
            7 -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
            8 -> matrix.setRotate(270f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    class Cache(private val context: Context, private val remote: Boolean = false, private val thumbnail: Boolean = false) {
        private val bitmaps = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
        }

        fun get(id: String?): Bitmap? {
            if (id == null || !KeycapStyles.isImageId(id)) return null
            return bitmaps.get(id) ?: runCatching {
                if (remote) {
                    val uri = LogContentProvider.keycapUri(id)
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                } else {
                    val path = file(context, id).path
                    BitmapFactory.decodeFile(path, if (thumbnail) BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                        BitmapFactory.decodeFile(path, this)
                        inJustDecodeBounds = false
                        inSampleSize = Integer.highestOneBit((max(outWidth, outHeight) / KEY_DIMENSION).coerceAtLeast(1))
                    } else null)
                }
            }.getOrNull()?.also { bitmaps.put(id, it) }
        }
    }
}
