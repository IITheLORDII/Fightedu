package com.fightedu.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * assets içindeki görseller için bellek önbelleği. Sınır adet değil BAYT üzerinden konur (büyük kahraman
 * görselleri küçük kapaklarla aynı sayılmaz) ve görsel, ekranda gösterileceği genişlikten çok büyükse
 * küçültülerek çözülür.
 */
internal class AssetImageCache(maxBytes: Int) {
    private val cache = object : LruCache<String, ImageBitmap>(maxBytes) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    fun cached(asset: String): ImageBitmap? = cache.get(asset)

    /** [maxWidthPx]: görselin ekrandaki en geniş hâli; 0 ise küçültme yapılmaz. */
    fun load(context: Context, asset: String, maxWidthPx: Int = 0): ImageBitmap? {
        cache.get(asset)?.let { return it }
        val bitmap = runCatching {
            val sample = if (maxWidthPx > 0) sampleSize(context, asset, maxWidthPx) else 1
            context.assets.open(asset).use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        }.getOrNull() ?: return null
        return bitmap.asImageBitmap().also { cache.put(asset, it) }
    }

    private fun sampleSize(context: Context, asset: String, maxWidthPx: Int): Int {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.assets.open(asset).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidthPx) sample *= 2
        return sample
    }

    companion object {
        /** Uygulama belleğinin en fazla [fraction]'ı; küçük bellekli cihazlarda da makul kalır. */
        fun budget(fraction: Int, capBytes: Int): Int =
            minOf((Runtime.getRuntime().maxMemory() / fraction).toInt(), capBytes)
    }
}
