package dev.doorman.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.doorman.R

val Bottle = Color(0xFF12463B)
val Lamp = Color(0xFFFFC857)
val Plaster = Color(0xFFEEF2EC)
val Night = Color(0xFF0B1F1A)
val Brick = Color(0xFFB3412E)

// Every role is set: Material fills the ones left out with its own purple.
private val light = lightColorScheme(
    primary = Bottle, onPrimary = Color(0xFFF3F7F1), primaryContainer = Color(0xFFCFE3D8), onPrimaryContainer = Color(0xFF0A2E26), inversePrimary = Color(0xFF9BD0BD),
    secondary = Color(0xFF4B635A), onSecondary = Color.White, secondaryContainer = Color(0xFFD7E3DB), onSecondaryContainer = Color(0xFF12291F),
    tertiary = Color(0xFF7A5700), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFE3A6), onTertiaryContainer = Color(0xFF332300),
    error = Brick, onError = Color.White, errorContainer = Color(0xFFF8DCD5), onErrorContainer = Color(0xFF5A1B10),
    background = Plaster, onBackground = Color(0xFF14211C), surface = Plaster, onSurface = Color(0xFF14211C),
    surfaceVariant = Color(0xFFDCE5DD), onSurfaceVariant = Color(0xFF47564E), surfaceTint = Bottle,
    inverseSurface = Color(0xFF22322B), inverseOnSurface = Color(0xFFE9F0EA), outline = Color(0xFF718077), outlineVariant = Color(0xFFC3CFC6), scrim = Color.Black,
    surfaceBright = Color(0xFFFAFCF8), surfaceDim = Color(0xFFD6DDD5), surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7FAF5),
    surfaceContainer = Color(0xFFFAFCF8), surfaceContainerHigh = Color(0xFFE4EBE3), surfaceContainerHighest = Color(0xFFDCE4DB),
)

private val dark = darkColorScheme(
    primary = Color(0xFF9BD0BD), onPrimary = Color(0xFF06291F), primaryContainer = Color(0xFF1D5848), onPrimaryContainer = Color(0xFFCDEBDF), inversePrimary = Bottle,
    secondary = Color(0xFFB3CCC0), onSecondary = Color(0xFF1E352C), secondaryContainer = Color(0xFF2A443A), onSecondaryContainer = Color(0xFFD0E6DB),
    tertiary = Lamp, onTertiary = Color(0xFF3D2A00), tertiaryContainer = Color(0xFF5A4000), onTertiaryContainer = Color(0xFFFFE3A6),
    error = Color(0xFFF2A494), onError = Color(0xFF561A0F), errorContainer = Color(0xFF6E2719), onErrorContainer = Color(0xFFFBDCD5),
    background = Night, onBackground = Color(0xFFE1EBE4), surface = Night, onSurface = Color(0xFFE1EBE4),
    surfaceVariant = Color(0xFF2A3D35), onSurfaceVariant = Color(0xFFB0C1B7), surfaceTint = Color(0xFF9BD0BD),
    inverseSurface = Color(0xFFE1EBE4), inverseOnSurface = Color(0xFF1B2A24), outline = Color(0xFF7F9087), outlineVariant = Color(0xFF344A41), scrim = Color.Black,
    surfaceBright = Color(0xFF29433A), surfaceDim = Color(0xFF091914), surfaceContainerLowest = Color(0xFF071713), surfaceContainerLow = Color(0xFF10271F),
    surfaceContainer = Color(0xFF142D25), surfaceContainerHigh = Color(0xFF1C382F), surfaceContainerHighest = Color(0xFF25433A),
)

@OptIn(ExperimentalTextApi::class)
private fun bricolage(weight: Int) = Font(R.font.bricolage, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
val Headings = FontFamily(bricolage(500), bricolage(650), bricolage(750))

private val type = Typography().run {
    fun TextStyle.head(weight: Int = 650) = copy(fontFamily = Headings, fontWeight = FontWeight(weight), letterSpacing = (-0.01).em)
    copy(
        displayLarge = displayLarge.head(750), displayMedium = displayMedium.head(750), displaySmall = displaySmall.head(750),
        headlineLarge = headlineLarge.head(), headlineMedium = headlineMedium.head(), headlineSmall = headlineSmall.head(),
        titleLarge = titleLarge.head(), titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Times and counts that change shouldn't make the text beside them jump. */
val TextStyle.numbers get() = copy(fontFeatureSettings = "tnum")

/** Doorman's own colours, not the wallpaper's: the door has to look like a door, and brick red only ever means refused. */
@Composable
fun DoormanTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors: ColorScheme = if (darkTheme) dark else light
    MaterialExpressiveTheme(
        colorScheme = colors, typography = type, motionScheme = MotionScheme.standard(), content = content,
        shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp)),
    )
}
