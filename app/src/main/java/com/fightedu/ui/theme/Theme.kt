package com.fightedu.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.fightedu.R

val DefaultAccent = Color(0xFFD32F2F)

/** Marka renkleri (amblem, açılış ve giriş ekranları). */
val BrandDark = Color(0xFF0E1116)
val BrandSurface = Color(0xFF181B22)
val BrandRed = Color(0xFFFF5A3C)
val BrandRedDeep = Color(0xFFB0121C)

/** Başlıklar için dar ve kalın spor yazı tipi (Barlow Condensed, OFL). */
val DisplayFont = FontFamily(
    Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_condensed_bold, FontWeight.Bold),
    Font(R.font.barlow_condensed_extrabold, FontWeight.ExtraBold),
)

/** Lottie figürleri koyu renkli çizildiği için animasyon sahnesi her temada açık renktir. */
val AnimationStage = Color(0xFFF1F4F6)
val SuccessGreen = Color(0xFF2E7D32)

fun parseColor(hex: String?): Color? = try {
    hex?.let { Color(android.graphics.Color.parseColor(it)) }
} catch (_: IllegalArgumentException) {
    null
}

private val AppTypography = Typography().let { t ->
    t.copy(
        displayLarge = t.displayLarge.copy(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold),
        displayMedium = t.displayMedium.copy(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold),
        displaySmall = t.displaySmall.copy(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold),
        headlineLarge = t.headlineLarge.copy(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold),
        headlineMedium = t.headlineMedium.copy(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 30.sp),
        headlineSmall = t.headlineSmall.copy(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 26.sp),
        titleLarge = t.titleLarge.copy(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 24.sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Uygulama teması; ana renk seçilen sporun rengidir. */
@Composable
fun FightEduTheme(
    accent: Color = DefaultAccent,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val scheme = if (darkTheme) {
        val light = lerp(accent, Color.White, 0.35f)
        // nötr yüzeyler dal rengine hafifçe boyanır; aksi hâlde Material'in varsayılan mor tonları görünür
        val tint = { base: Color, amount: Float -> lerp(base, accent, amount) }
        darkColorScheme(
            primary = light,
            onPrimary = Color.Black,
            primaryContainer = lerp(accent, Color.Black, 0.45f),
            onPrimaryContainer = Color.White,
            secondary = light,
            secondaryContainer = lerp(accent, Color.Black, 0.55f),
            onSecondaryContainer = Color.White,
            tertiary = light,
            background = BrandDark,
            surface = BrandDark,
            surfaceVariant = tint(Color(0xFF242832), 0.06f),
            onSurfaceVariant = Color(0xFFB8BCC6),
            surfaceContainerLowest = Color(0xFF0A0C10),
            surfaceContainerLow = tint(BrandSurface, 0.03f),
            surfaceContainer = tint(BrandSurface, 0.05f),
            surfaceContainerHigh = tint(Color(0xFF20242C), 0.06f),
            surfaceContainerHighest = tint(Color(0xFF292E37), 0.07f),
            outline = Color(0xFF4A505C),
            outlineVariant = Color(0xFF2E333D),
        )
    } else {
        // kartlar, alt çubuk ve seçili sekme göstergesi dal rengiyle uyumlu nötr tonlardan gelir
        val tint = { amount: Float -> lerp(Color(0xFFF4F4F5), accent, amount) }
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = lerp(accent, Color.White, 0.85f),
            onPrimaryContainer = lerp(accent, Color.Black, 0.55f),
            secondary = lerp(accent, Color.DarkGray, 0.4f),
            secondaryContainer = lerp(accent, Color.White, 0.82f),
            onSecondaryContainer = lerp(accent, Color.Black, 0.6f),
            tertiary = lerp(accent, Color.DarkGray, 0.4f),
            background = Color(0xFFFAFAFA),
            surface = Color(0xFFFAFAFA),
            surfaceVariant = tint(0.06f),
            onSurfaceVariant = Color(0xFF4A4F59),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = tint(0.02f),
            surfaceContainer = tint(0.04f),
            surfaceContainerHigh = tint(0.06f),
            surfaceContainerHighest = tint(0.08f),
            outline = Color(0xFF7A7F89),
            outlineVariant = Color(0xFFD5D7DC),
        )
    }
    MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
}

/** Açılış, hoş geldin, kayıt/giriş ve dal seçimi: her zaman koyu marka teması. */
@Composable
fun BrandTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = BrandRed,
        onPrimary = Color.White,
        primaryContainer = BrandRedDeep,
        onPrimaryContainer = Color.White,
        secondary = BrandRed,
        background = BrandDark,
        onBackground = Color(0xFFF2F3F5),
        surface = BrandSurface,
        onSurface = Color(0xFFF2F3F5),
        surfaceVariant = Color(0xFF242832),
        onSurfaceVariant = Color(0xFFB8BCC6),
        outline = Color(0xFF4A505C),
        error = Color(0xFFFF6B6B),
    )
    MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
}
