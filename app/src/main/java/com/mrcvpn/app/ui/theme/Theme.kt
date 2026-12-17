package com.mrcvpn.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.mrcvpn.app.R

// Brand palette: deep navy-black blues with gold accents.
val Gold = Color(0xFFE3B341)
val GoldDeep = Color(0xFF9A6B12)
val NavyDeep = Color(0xFF060B18)
val NavySurface = Color(0xFF0C1426)
val NavySurfaceHigh = Color(0xFF141E36)
val SkyAccent = Color(0xFF4CC3FF)
val ConnectedGreen = Color(0xFF34D399)

private val DarkScheme = darkColorScheme(
    primary = Gold,
    onPrimary = Color(0xFF1A1405),
    secondary = SkyAccent,
    onSecondary = Color(0xFF04121F),
    tertiary = ConnectedGreen,
    background = NavyDeep,
    onBackground = Color(0xFFE8ECF5),
    surface = NavySurface,
    onSurface = Color(0xFFE8ECF5),
    surfaceVariant = NavySurfaceHigh,
    onSurfaceVariant = Color(0xFF9AA6BE),
    outline = Color(0xFF2A3A5C),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF2B0505),
)

private val LightScheme = lightColorScheme(
    primary = GoldDeep,
    onPrimary = Color.White,
    secondary = Color(0xFF0369A1),
    onSecondary = Color.White,
    tertiary = Color(0xFF047857),
    background = Color(0xFFF2F5FA),
    onBackground = Color(0xFF0B1220),
    surface = Color.White,
    onSurface = Color(0xFF0B1220),
    surfaceVariant = Color(0xFFE6ECF5),
    onSurfaceVariant = Color(0xFF51607A),
    outline = Color(0xFFC3CEDF),
    error = Color(0xFFC81E1E),
    onError = Color.White,
)

val Vazirmatn = FontFamily(
    Font(R.font.vazirmatn_regular, FontWeight.Normal),
    Font(R.font.vazirmatn_medium, FontWeight.Medium),
    Font(R.font.vazirmatn_semibold, FontWeight.SemiBold),
    Font(R.font.vazirmatn_bold, FontWeight.Bold),
)

private fun appTypography(): Typography {
    val base = Typography()
    fun style(
        weight: FontWeight,
        size: Float,
        lineHeight: Float = size * 1.35f,
    ) = TextStyle(
        fontFamily = Vazirmatn,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = lineHeight.sp,
    )
    return Typography(
        displayLarge = style(FontWeight.Bold, 40f),
        headlineLarge = style(FontWeight.Bold, 28f),
        headlineMedium = style(FontWeight.SemiBold, 22f),
        titleLarge = style(FontWeight.SemiBold, 19f),
        titleMedium = style(FontWeight.SemiBold, 16f),
        titleSmall = style(FontWeight.Medium, 14f),
        bodyLarge = style(FontWeight.Normal, 16f),
        bodyMedium = style(FontWeight.Normal, 14f),
        bodySmall = style(FontWeight.Normal, 12f),
        labelLarge = style(FontWeight.SemiBold, 14f),
        labelMedium = style(FontWeight.Medium, 12f),
        labelSmall = style(FontWeight.Medium, 11f),
    ).let { typo ->
        // Keep Material defaults for display/headline metrics where present.
        typo.copy(
            displayMedium = base.displayMedium.copy(fontFamily = Vazirmatn, fontWeight = FontWeight.Bold),
            displaySmall = base.displaySmall.copy(fontFamily = Vazirmatn, fontWeight = FontWeight.Bold),
            headlineSmall = base.headlineSmall.copy(fontFamily = Vazirmatn, fontWeight = FontWeight.SemiBold),
        )
    }
}

@Composable
fun MrcTheme(themeMode: String, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        typography = appTypography(),
        content = content,
    )
}
