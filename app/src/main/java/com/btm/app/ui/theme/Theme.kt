package com.btm.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Calm, high-contrast colours designed for long counter use and bright shop lighting.
private val Primary = Color(0xFF155EEF)
private val OnPrimary = Color.White
private val PrimaryContainer = Color(0xFFE8F0FF)
private val OnPrimaryContainer = Color(0xFF102A56)
private val Secondary = Color(0xFF087F5B)
private val OnSecondary = Color.White
private val SecondaryContainer = Color(0xFFDDF8ED)
private val OnSecondaryContainer = Color(0xFF003826)
private val Tertiary = Color(0xFFB54708)
private val Error = Color(0xFFBA1A1A)

private val LightColors = lightColorScheme(
    primary = Primary,
    onPrimary = OnPrimary,
    primaryContainer = PrimaryContainer,
    onPrimaryContainer = OnPrimaryContainer,
    secondary = Secondary,
    onSecondary = OnSecondary,
    secondaryContainer = SecondaryContainer,
    onSecondaryContainer = OnSecondaryContainer,
    tertiary = Tertiary,
    error = Error,
    surface = Color(0xFFFFFBFF),
    surfaceVariant = Color(0xFFF1F4F9),
    outline = Color(0xFF74777F)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB4C5FF),
    onPrimary = Color(0xFF003B90),
    primaryContainer = Color(0xFF004FAF),
    onPrimaryContainer = Color(0xFFE8F0FF),
    secondary = Color(0xFFA5F3CD),
    onSecondary = Color(0xFF004D37),
    secondaryContainer = Color(0xFF006B4C),
    onSecondaryContainer = Color(0xFFDDF8ED),
    tertiary = Color(0xFFFFB78D),
    error = Color(0xFFFFB4AB)
)

private val BtmTypography = Typography(
    headlineLarge = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
)

private val BtmShapes = Shapes(
    extraSmall = RoundedCornerShape(8),
    small = RoundedCornerShape(12),
    medium = RoundedCornerShape(16),
    large = RoundedCornerShape(24),
    extraLarge = RoundedCornerShape(28)
)

@Composable
fun BtmTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = BtmTypography,
        shapes = BtmShapes,
        content = content
    )
}

val StatusActive = Color(0xFF155EEF)
val StatusNeedsAttention = Color(0xFFB54708)
val StatusFinalDay = Color(0xFFBA1A1A)
val StatusCompleted = Color(0xFF087F5B)
val StatusExpired = Color(0xFF667085)
