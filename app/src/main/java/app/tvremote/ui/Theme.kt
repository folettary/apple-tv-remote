package app.tvremote.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import app.tvremote.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Palette {
    val Background = Color(0xFF09090B)
    val Surface = Color(0xFF151518)
    val SurfaceHigh = Color(0xFF1E1E22)
    val SurfaceHighest = Color(0xFF2A2A30)
    val Outline = Color(0xFF2E2E34)
    val Text = Color(0xFFF5F5F7)
    val TextDim = Color(0xFF9A9AA3)
    val Accent = Color(0xFF0A84FF)
    val Green = Color(0xFF30D158)
    val Red = Color(0xFFFF453A)
    val Amber = Color(0xFFFFD60A)
}

private val Colors = darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0B2A4D),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Palette.TextDim,
    secondaryContainer = Palette.SurfaceHighest,
    onSecondaryContainer = Palette.Text,
    background = Palette.Background,
    onBackground = Palette.Text,
    surface = Palette.Background,
    onSurface = Palette.Text,
    surfaceVariant = Palette.SurfaceHigh,
    onSurfaceVariant = Palette.TextDim,
    surfaceContainer = Palette.Surface,
    surfaceContainerHigh = Palette.SurfaceHigh,
    surfaceContainerHighest = Palette.SurfaceHighest,
    surfaceContainerLow = Palette.Surface,
    outline = Palette.Outline,
    outlineVariant = Palette.Outline,
    error = Palette.Red,
)

/** Inter (bundled, SIL Open Font License): close to Apple's San Francisco, less "Android" than Roboto. */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
    Font(R.font.inter_extrabold, FontWeight.ExtraBold),
)

/**
 * Inter's tabular digits everywhere: every digit is the same width, so volume, times, counts and
 * progress never shift the words beside them as they change ("11 TO WATCH" and "18 TO WATCH" line up).
 */
internal const val NumberFeatures = "tnum"

private fun TextStyle.inter() = copy(fontFamily = Inter, fontFeatureSettings = NumberFeatures)

private val Type = Typography().run {
    copy(
        displayLarge = displayLarge.inter(),
        displayMedium = displayMedium.inter(),
        displaySmall = displaySmall.inter().copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineLarge = headlineLarge.inter(),
        headlineMedium = headlineMedium.inter().copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp),
        // Long titles use this smaller size: bold like every other title, never a thinner weight.
        headlineSmall = headlineSmall.inter().copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleLarge = titleLarge.inter().copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.inter().copy(fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.inter(),
        bodyLarge = bodyLarge.inter(),
        bodyMedium = bodyMedium.inter(),
        bodySmall = bodySmall.inter(),
        labelLarge = labelLarge.inter().copy(fontWeight = FontWeight.SemiBold),
        labelMedium = labelMedium.inter(),
        labelSmall = labelSmall.inter(),
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TvRemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Colors,
        typography = Type,
        shapes = Shapes(
            small = Corners.Control,
            medium = Corners.Card,
            large = Corners.Large,
        ),
    ) {
        // Default text/icon color for every screen, including ones not inside a Scaffold
        // (setup wizard, quick remote); without this, plain Text falls back to black.
        // No ripple anywhere: Material's ripple is switched off and every plain clickable gets the
        // app's own soft press wash instead (see PressIndication).
        CompositionLocalProvider(
            LocalContentColor provides Palette.Text,
            androidx.compose.material3.LocalRippleConfiguration provides null,
            androidx.compose.foundation.LocalIndication provides PressIndication,
            content = content,
        )
    }
}

/**
 * The app's corner sizes; nothing else is used (the Apple TV touchpad keeps its remote-like shape).
 * Tag: tags and strips on posters. Small: logo tiles, small icon boxes, tap highlights.
 * Control: small buttons, chips that aren't pills, posters. Card: buttons, Play, fields, rows
 * inside a card. Large: cards on a page, sheets, dialogs. Pill: chips, tags with a dot, bars.
 */
object Corners {
    val Tag = RoundedCornerShape(6.dp)
    val Small = RoundedCornerShape(10.dp)
    val Control = RoundedCornerShape(12.dp)
    val Card = RoundedCornerShape(16.dp)
    val Large = RoundedCornerShape(22.dp)
    val Pill = RoundedCornerShape(50)
}

/**
 * The one style for small tags and strips: NEW, 3 TO WATCH, dates on posters, LIVE TV. Never
 * smaller than this, so a tag is always readable at a glance.
 */
val TagText = TextStyle(fontFamily = Inter, fontFeatureSettings = NumberFeatures, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)

/** Page titles (Settings, a room, My apps): one size everywhere. */
val PageTitle: TextStyle
    @Composable get() = MaterialTheme.typography.headlineMedium

/** My List section titles, and the quieter ones at the end of the page. */
val SectionTitle = TextStyle(fontFamily = Inter, fontFeatureSettings = NumberFeatures, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
val QuietSectionTitle = TextStyle(fontFamily = Inter, fontFeatureSettings = NumberFeatures, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

/** The lines under a poster: the first one bolder, the second plain. */
val CaptionStrong = TextStyle(fontFamily = Inter, fontFeatureSettings = NumberFeatures, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
val CaptionText = TextStyle(fontFamily = Inter, fontFeatureSettings = NumberFeatures, fontSize = 12.sp)

/** Small capitals over a card's main line ("FIND IN NETFLIX"). */
val KickerText = TextStyle(fontFamily = Inter, fontFeatureSettings = NumberFeatures, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)

val SectionLabel: TextStyle
    @Composable get() = MaterialTheme.typography.labelMedium.copy(color = Palette.TextDim, letterSpacing = 0.8.sp)
