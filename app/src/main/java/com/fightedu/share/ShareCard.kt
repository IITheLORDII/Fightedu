package com.fightedu.share

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import com.fightedu.R
import java.io.File

/** Paylaşım kartında gösterilenler (yalnızca antrenman özeti; kişisel bilgi yok). */
data class ShareSummary(
    /** Ör. "GÜN 5 / 30" ya da "BAKIM ANTRENMANI". */
    val label: String,
    val title: String,
    /** Ör. "Boks". */
    val sport: String,
    val duration: String,
    val rounds: Int,
)

/**
 * Antrenman bitişinde paylaşılan hikâye görseli (1080×1920). Görsel cihazda çizilir ve uygulamanın önbelleğine
 * yazılır; paylaşım telefonun kendi paylaşım menüsüyle yapılır (uygulamanın internet izni yoktur).
 */
object ShareCard {
    private const val W = 1080
    private const val H = 1920
    private const val DIR = "shares"
    private const val FILE = "fightedu-antrenman.png"

    fun render(context: Context, s: ShareSummary, accent: Int): Bitmap {
        val bmp = createBitmap(W, H)
        val c = Canvas(bmp)
        val res = context.resources
        val display: Typeface = runCatching { ResourcesCompat.getFont(context, R.font.barlow_condensed_extrabold) }
            .getOrNull() ?: Typeface.DEFAULT_BOLD
        val semi: Typeface = runCatching { ResourcesCompat.getFont(context, R.font.barlow_condensed_semibold) }
            .getOrNull() ?: Typeface.DEFAULT

        // arka plan: koyu marka zemini, ortada dal renginde hale
        c.drawColor(0xFF0E1116.toInt())
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint().apply {
            shader = RadialGradient(W / 2f, H * 0.42f, W * 0.9f, (accent and 0x00FFFFFF) or 0x66000000, 0, Shader.TileMode.CLAMP)
        })
        c.drawRect(0f, H * 0.7f, W.toFloat(), H.toFloat(), Paint().apply {
            shader = LinearGradient(0f, H * 0.7f, 0f, H.toFloat(), 0x000E1116, 0xFF0E1116.toInt(), Shader.TileMode.CLAMP)
        })

        // amblem ve marka
        ContextCompat.getDrawable(context, R.drawable.ic_emblem)?.let { d ->
            d.setBounds(W / 2 - 110, 180, W / 2 + 110, 400)
            d.draw(c)
        }
        val center = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        center.typeface = display
        center.textSize = 96f
        center.color = 0xFFFFFFFF.toInt()
        val fight = "FIGHT"
        val edu = "EDU"
        val total = center.measureText(fight + edu)
        val left = Paint(center).apply { textAlign = Paint.Align.LEFT }
        left.color = 0xFFFFFFFF.toInt()
        c.drawText(fight, (W - total) / 2f, 520f, left)
        left.color = 0xFFFF5A3C.toInt()
        c.drawText(edu, (W - total) / 2f + left.measureText(fight), 520f, left)

        // ana mesaj
        center.typeface = semi
        center.textSize = 54f
        center.color = accent
        c.drawText(s.sport.uppercase(res.configuration.locales[0]), W / 2f, 760f, center)
        center.typeface = display
        center.color = 0xFFFFFFFF.toInt()
        center.textSize = if (s.label.length > 12) 120f else 190f
        c.drawText(s.label, W / 2f, 960f, center)
        center.textSize = 92f
        center.color = 0xFFF2F3F5.toInt()
        c.drawText("TAMAMLANDI", W / 2f, 1080f, center)
        center.typeface = semi
        center.textSize = 58f
        center.color = 0xFFC9CCD3.toInt()
        drawFitted(c, s.title, W / 2f, 1190f, center, W - 160f)

        // istatistikler
        val y = 1420f
        if (s.rounds > 0) {
            stat(c, s.duration, "süre", W * 0.3f, y, display, semi, accent)
            stat(c, s.rounds.toString(), "raunt", W * 0.7f, y, display, semi, accent)
        } else {
            stat(c, s.duration, "süre", W / 2f, y, display, semi, accent)
        }

        center.typeface = semi
        center.textSize = 44f
        center.color = 0xFFB8BCC6.toInt()
        c.drawText("30 günde dövüş sporu · FightEdu", W / 2f, H - 160f, center)
        return bmp
    }

    /** Görseli önbelleğe yazar ve paylaşım menüsünü açar. Başarılıysa true. */
    fun share(context: Context, bitmap: Bitmap, text: String): Boolean {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        val file = File(dir, FILE)
        runCatching { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            .onFailure { return false }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".share", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "Antrenmanını paylaş").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(chooser)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private fun stat(c: Canvas, value: String, label: String, x: Float, y: Float, display: Typeface, semi: Typeface, accent: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        p.typeface = display
        p.textSize = 150f
        p.color = accent
        c.drawText(value, x, y, p)
        p.typeface = semi
        p.textSize = 52f
        p.color = 0xFFC9CCD3.toInt()
        c.drawText(label, x, y + 80f, p)
    }

    private fun drawFitted(c: Canvas, text: String, x: Float, y: Float, p: Paint, maxWidth: Float) {
        val paint = Paint(p)
        while (paint.measureText(text) > maxWidth && paint.textSize > 28f) paint.textSize -= 2f
        c.drawText(text, x, y, paint)
    }
}
