package dev.devinknox.mijiameshbridge.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BackgroundDark = Color(0xFF0B0F17)
val SurfaceDark = Color(0xFF111621)
val SurfaceVariantDark = Color(0xFF192130)
val PrimaryBlue = Color(0xFF3B82F6)
val PrimaryContainerDark = Color(0xFF1E3A5F)
val SecondaryAmber = Color(0xFFF59E0B)
val TertiarySky = Color(0xFF38BDF8)
val ErrorRed = Color(0xFFEF4444)
val ErrorContainerDark = Color(0xFF3B181C)
val OutlineSlate = Color(0xFF2A3548)
val TextPrimary = Color(0xFFF1F5F9)
val TextSecondary = Color(0xFF94A3B8)

val StatusSuccess = Color(0xFF22C55E)
val StatusSuccessContainer = Color(0xFF132D22)
val WarmAmber = Color(0xFFFBBF24)
val CoolSky = Color(0xFF7DD3FC)

private val BridgeDarkColorScheme = darkColorScheme(
    primary = PrimaryBlue,
    onPrimary = Color.White,
    primaryContainer = PrimaryContainerDark,
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = SecondaryAmber,
    onSecondary = Color(0xFF1F1300),
    tertiary = TertiarySky,
    onTertiary = Color(0xFF06202E),
    background = BackgroundDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = TextSecondary,
    outline = OutlineSlate,
    outlineVariant = Color(0xFF1E293B),
    error = ErrorRed,
    onError = Color.White,
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFEE2E2)
)

@Composable
fun MijiaMeshBridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = BridgeDarkColorScheme,
        typography = Typography(),
        content = content
    )
}
