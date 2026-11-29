package com.suraengine.android.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.suraengine.core.assets.BuiltInAssetPackGenerator
import java.nio.file.Files
import java.nio.file.Path

/**
 * Fast LRU cache decoding crisp PNG thumbnails for the Asset Browser,
 * Inspector Sprite preview, Texture Picker, and Built-in Asset Library.
 */
object TextureThumbnailCache {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun getProjectTexture(projectRoot: Path?, relativePath: String, targetSizePx: Int = 96): Bitmap? {
        if (projectRoot == null || relativePath.isBlank()) return null
        val key = "file:${projectRoot.toAbsolutePath()}|$relativePath|$targetSizePx"
        cache.get(key)?.let { return it }
        val file = projectRoot.resolve(relativePath.replace('\\', '/').trimStart('/')).normalize()
        if (!Files.exists(file) || Files.isDirectory(file)) return null
        val lower = relativePath.lowercase()
        if (!lower.endsWith(".png") && !lower.endsWith(".jpg") && !lower.endsWith(".jpeg") && !lower.endsWith(".webp")) {
            return null
        }
        return runCatching {
            val bytes = Files.readAllBytes(file)
            decodeCrisp(bytes, targetSizePx)?.also { cache.put(key, it) }
        }.getOrNull()
    }

    fun getBuiltInPreview(entryId: String, targetSizePx: Int = 96): Bitmap? {
        val key = "builtin:$entryId|$targetSizePx"
        cache.get(key)?.let { return it }
        val bytes = BuiltInAssetPackGenerator.generateBytes(entryId) ?: return null
        if (bytes.size < 8 || bytes[0] != 0x89.toByte() || bytes[1] != 0x50.toByte()) return null
        return runCatching {
            decodeCrisp(bytes, targetSizePx)?.also { cache.put(key, it) }
        }.getOrNull()
    }

    fun getDimensionsLabel(projectRoot: Path?, relativePath: String): String {
        if (projectRoot == null || relativePath.isBlank()) return ""
        val file = projectRoot.resolve(relativePath.replace('\\', '/').trimStart('/')).normalize()
        if (!Files.exists(file)) return ""
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val bytes = Files.readAllBytes(file)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) "${opts.outWidth}×${opts.outHeight}" else ""
        }.getOrDefault("")
    }

    private fun decodeCrisp(bytes: ByteArray, targetSizePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > targetSizePx * 2 && bounds.outHeight / sample > targetSizePx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        // Scale small pixel-art sprites up crisply with filter=false (nearest-neighbor)
        if (raw.width < targetSizePx && raw.height < targetSizePx) {
            val scale = minOf(targetSizePx.toFloat() / raw.width, targetSizePx.toFloat() / raw.height)
            val nw = (raw.width * scale).toInt().coerceAtLeast(1)
            val nh = (raw.height * scale).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(raw, nw, nh, false)
        }
        return raw
    }

    fun clear() {
        cache.evictAll()
    }
}
