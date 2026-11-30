package com.downloader.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.downloader.core.download.model.DownloadCategory

// Fallback palette from docs/downloader-blueprint.html; Android 12+ uses the wallpaper colours.
private val LightColors = lightColorScheme(
    primary = Color(0xFF0B6E99),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC6E7F7),
    onPrimaryContainer = Color(0xFF002434),
    secondary = Color(0xFF4E616C),
    secondaryContainer = Color(0xFFD1E5F2),
    background = Color(0xFFF6F9FB),
    surface = Color(0xFFF6F9FB),
    surfaceContainer = Color(0xFFEAEFF3),
    surfaceContainerHigh = Color(0xFFE4EAEE),
    error = Color(0xFFC0392F),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF82CFF4),
    onPrimary = Color(0xFF003549),
    primaryContainer = Color(0xFF004D68),
    onPrimaryContainer = Color(0xFFC6E7F7),
    secondary = Color(0xFFB5C9D6),
    secondaryContainer = Color(0xFF364954),
    background = Color(0xFF0F1418),
    surface = Color(0xFF0F1418),
    surfaceContainer = Color(0xFF1B2228),
    surfaceContainerHigh = Color(0xFF252D33),
    error = Color(0xFFEF6F66),
)

/** One colour per file type, for the badges in the list. Tuned to read on both themes. */
@Immutable
data class CategoryColors(
    val image: Color,
    val video: Color,
    val audio: Color,
    val document: Color,
    val archive: Color,
    val apk: Color,
    val other: Color,
) {
    fun of(category: DownloadCategory) = when (category) {
        DownloadCategory.IMAGE -> image
        DownloadCategory.VIDEO -> video
        DownloadCategory.AUDIO -> audio
        DownloadCategory.DOCUMENT -> document
        DownloadCategory.ARCHIVE -> archive
        DownloadCategory.APK -> apk
        DownloadCategory.OTHER -> other
    }
}

private val LightCategoryColors = CategoryColors(
    image = Color(0xFF2F7FD1),
    video = Color(0xFFB34FC4),
    audio = Color(0xFF1F9A85),
    document = Color(0xFFD0532F),
    archive = Color(0xFF8A6D2F),
    apk = Color(0xFF3F8F3A),
    other = Color(0xFF66737F),
)
private val DarkCategoryColors = CategoryColors(
    image = Color(0xFF3D86D6),
    video = Color(0xFFA65AB8),
    audio = Color(0xFF23907D),
    document = Color(0xFFC65A38),
    archive = Color(0xFF8C7038),
    apk = Color(0xFF3E8A3A),
    other = Color(0xFF5E6B77),
)

val LocalCategoryColors = staticCompositionLocalOf { LightCategoryColors }

@Composable
fun DownloaderTheme(darkTheme: Boolean = isSystemInDarkTheme(), dynamicColor: Boolean = true, content: @Composable () -> Unit) {
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColors

        else -> LightColors
    }
    androidx.compose.runtime.CompositionLocalProvider(
        LocalCategoryColors provides if (darkTheme) DarkCategoryColors else LightCategoryColors,
    ) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
