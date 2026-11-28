package app.tubehaus.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The look of the TubeHaus web app 1.0 (web/y/app.css, "Flow look"): one calm background, soft grey
// boxes instead of lines, big round corners, pill buttons and tabs, a soft teal for "you are here",
// bolder titles, and the Pretendard font.
val Red = Color(0xFFFF0033)
val Blue = Color(0xFFA1491F)
/** the TubeHaus teal (the house in the logo); on a TV it marks what the remote has selected */
val Teal = Color(0xFF2DD4BF)

data class AccentOption(val id: String, val label: String, val light: Color, val dark: Color)

val AccentOptions = listOf(
    AccentOption("ember", "Ember", Color(0xFFA1491F), Color(0xFFFFBB80)),
    AccentOption("violet", "Violet", Color(0xFF6542A7), Color(0xFFC2A7FF)),
    AccentOption("sakura", "Sakura", Color(0xFFA02E71), Color(0xFFFF9ED3)),
    AccentOption("cyan", "Cyan", Color(0xFF006A80), Color(0xFF78DAF2)),
    AccentOption("mint", "Mint", Color(0xFF006C55), Color(0xFF73E3B9)),
    AccentOption("ice", "Ice", Color(0xFF465D9A), Color(0xFFB6C8FF)),
)

val accent: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.secondary

val accentSoft: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)

/** Settings → Design: 0 classic, 1 cards, 2 glass, 3 TubeHaus 1.5 */
val LocalLook = androidx.compose.runtime.compositionLocalOf { 0 }

// the cards look: violet-tinted greys; the glass look: lavender behind the see-through cards. The
// containers stay opaque (menus, sheets and dialogs are drawn with them); only the cards are see-through
private val cardsDark by lazy { dark.copy(
    background = Color(0xFF141218), surface = Color(0xFF141218), surfaceContainerLowest = Color(0xFF141218),
    surfaceContainerLow = Color(0xFF1B1922), surfaceContainer = Color(0xFF211E29), surfaceContainerHigh = Color(0xFF2B2734),
    surfaceContainerHighest = Color(0xFF35303F), surfaceVariant = Color(0xFF2A2633), onSurfaceVariant = Color(0xFFB9B2C8),
    outline = Color(0xFF332E3D), outlineVariant = Color(0xFF332E3D), secondaryContainer = Color(0x33A99BFF),
) }
private val cardsLight by lazy { light.copy(
    background = Color(0xFFFDFBFF), surface = Color(0xFFFDFBFF), surfaceContainerLowest = Color(0xFFFDFBFF),
    surfaceContainerLow = Color(0xFFF7F3FC), surfaceContainer = Color(0xFFF1ECF8), surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE4DEEE), surfaceVariant = Color(0xFFECE6F4), onSurfaceVariant = Color(0xFF5E5869),
    outline = Color(0xFFE4DEEE), outlineVariant = Color(0xFFE4DEEE), secondaryContainer = Color(0x296750A4),
) }
// TubeHaus 1.5: YouTube's own greys, a near-black night (dark) or plain white (light), with YouTube's
// blue for "you are here" (it was a blue-tinted night with periwinkle, which looked unlike YouTube)
private val auroraDark by lazy { dark.copy(
    background = Color(0xFF171413), surface = Color(0xFF171413), surfaceContainerLowest = Color(0xFF171413),
    surfaceContainerLow = Color(0xFF201B19), surfaceContainer = Color(0xFF1E1E1E), surfaceContainerHigh = Color(0xFF302723),
    surfaceContainerHighest = Color(0xFF3A3A3A), surfaceVariant = Color(0xFF302723), onSurfaceVariant = Color(0xFFAAAAAA),
    outline = Color(0xFF362B25), outlineVariant = Color(0xFF362B25), secondaryContainer = Color(0x333EA6FF),
    secondary = Color(0xFFFFBB80),
) }
private val auroraLight by lazy { light.copy(
    background = Color.White, surface = Color.White, surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF9F9F9), surfaceContainer = Color(0xFFF2F2F2), surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE5E5E5), surfaceVariant = Color(0xFFF2F2F2), onSurfaceVariant = Color(0xFF606060),
    outline = Color(0xFFE5E5E5), outlineVariant = Color(0xFFE5E5E5), secondaryContainer = Color(0x29065FD4),
    secondary = Color(0xFFA1491F),
) }
private val glassDark by lazy { cardsDark.copy(
    background = Color(0xFF121118), surface = Color(0xFF121118), surfaceContainerLowest = Color(0xFF121118),
    surfaceContainerLow = Color(0xFF19171F), surfaceContainer = Color(0xFF1E1C25),
) }
private val glassLight by lazy { cardsLight.copy(
    background = Color(0xFFE9E6F2), surface = Color(0xFFE9E6F2), surfaceContainerLowest = Color(0xFFE9E6F2),
    surfaceContainerLow = Color(0xFFF1EFF7), surfaceContainer = Color(0xFFF5F3FA), surfaceVariant = Color(0xFFDFDBEA),
    outline = Color(0xFFD9D4E6), outlineVariant = Color(0xFFD9D4E6),
) }

// surfaceVariant: chips, pills, picture placeholders (--chip); surfaceContainer: the boxes that hold
// rows, settings and descriptions (--box); surfaceContainerHigh: what sits on a box, such as the circle
// behind a row's icon (--box2); secondaryContainer: the pill behind the open tab (--acc-soft)
private val light = lightColorScheme(
    primary = Color(0xFF171413), onPrimary = Color.White,
    secondary = Blue, onSecondary = Color.White,
    secondaryContainer = Color(0x2914B8A6), onSecondaryContainer = Color(0xFF171413),
    background = Color.White, onBackground = Color(0xFF171413),
    surface = Color.White, onSurface = Color(0xFF171413),
    surfaceVariant = Color(0xFFEEF0F2), onSurfaceVariant = Color(0xFF5F6368),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F8F9),
    surfaceContainer = Color(0xFFF2F3F5), surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE1E4E8),
    outline = Color(0xFFE6E8EB), outlineVariant = Color(0xFFE6E8EB), error = Color(0xFFCC0000),
)

private val dark = darkColorScheme(
    primary = Color(0xFFF1F1F1), onPrimary = Color(0xFF171413),
    secondary = Color(0xFFFFBB80), onSecondary = Color(0xFF171413),
    secondaryContainer = Color(0x2E2DD4BF), onSecondaryContainer = Color(0xFFF1F1F1),
    background = Color(0xFF171413), onBackground = Color(0xFFF1F1F1),
    surface = Color(0xFF171413), onSurface = Color(0xFFF1F1F1),
    surfaceVariant = Color(0xFF232428), onSurfaceVariant = Color(0xFFA7ABB2),
    surfaceContainerLowest = Color(0xFF171413), surfaceContainerLow = Color(0xFF16171A),
    surfaceContainer = Color(0xFF1C1D20), surfaceContainerHigh = Color(0xFF2B2D31), surfaceContainerHighest = Color(0xFF303237),
    outline = Color(0xFF2A2C30), outlineVariant = Color(0xFF2A2C30), error = Color(0xFFFF4E45),
)

/** dark with pure black behind everything: the pixels of an AMOLED screen switch off */
private val black by lazy {
    dark.copy(
        background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0B0B0C),
        surfaceVariant = Color(0xFF1C1D20), surfaceContainer = Color(0xFF141517), surfaceContainerHigh = Color(0xFF232428),
    )
}

/** YouTube's type: Roboto at its sizes (titles 14 to 20sp in medium and bold, details 12sp), no tightening */
private fun type(f: FontFamily?): Typography {
    val d = Typography()
    fun TextStyle.f() = if (f != null) copy(fontFamily = f) else this
    val bold = FontWeight.Bold
    val medium = FontWeight.Medium
    return Typography(
        displayLarge = d.displayLarge.f(), displayMedium = d.displayMedium.f(), displaySmall = d.displaySmall.f(),
        headlineLarge = d.headlineLarge.copy(fontWeight = bold, letterSpacing = 0.sp).f(),
        headlineMedium = d.headlineMedium.copy(fontWeight = bold, letterSpacing = 0.sp).f(),
        headlineSmall = d.headlineSmall.copy(fontWeight = bold, letterSpacing = 0.sp).f(),
        titleLarge = TextStyle(fontSize = 20.sp, fontWeight = bold, lineHeight = 28.sp, letterSpacing = 0.sp).f(),
        titleMedium = TextStyle(fontSize = 16.sp, fontWeight = medium, lineHeight = 22.sp, letterSpacing = 0.sp).f(),
        titleSmall = TextStyle(fontSize = 14.sp, fontWeight = medium, lineHeight = 20.sp, letterSpacing = 0.sp).f(),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.sp).f(),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp).f(),
        bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.sp).f(),
        labelLarge = TextStyle(fontSize = 14.sp, fontWeight = medium, lineHeight = 20.sp, letterSpacing = 0.sp).f(),
        labelMedium = TextStyle(fontSize = 12.sp, fontWeight = medium, lineHeight = 16.sp, letterSpacing = 0.sp).f(),
        labelSmall = TextStyle(fontSize = 11.sp, fontWeight = medium, lineHeight = 14.sp, letterSpacing = 0.sp).f(),
    )
}

/** rounder everything: menus 16, cards 18, sheets and dialogs 24 */
private val shapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/**
 * How things move (the Material 3 motion tokens): short for presses and small things, medium for
 * pages, long for big surfaces. Pages arrive on the emphasized curve: quick out, a soft landing.
 */
object Motion {
    const val SHORT = 150
    const val MEDIUM = 250
    const val LONG = 350
    val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val emphasizedIn = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val emphasizedOut = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    /** the web's --e-out: things that arrive (pages, cards) */
    val out = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
}

@Composable
fun TubeTheme(mode: Int, wallpaper: ((Boolean) -> ColorScheme?)? = null, font: FontFamily? = null, look: Int = 0, night: Int = 2, accentName: String = "ember", content: @Composable () -> Unit) {
    // 0 follow the system, 1 light, 2 dark, 3 black (pure black for AMOLED screens),
    // 4 the wallpaper's colours (Material You, Android 12+), light or dark with the system
    val darkOn = when (mode) { 1 -> false; 2, 3 -> true; else -> isSystemInDarkTheme() }
    val scheme = when {
        mode == 3 -> black
        // following the system, its dark side can be the black one (#78)
        mode == 0 && darkOn && night == 3 -> black
        mode == 4 -> wallpaper?.invoke(darkOn) ?: if (darkOn) dark else light
        look == 1 -> if (darkOn) cardsDark else cardsLight
        look == 2 -> if (darkOn) glassDark else glassLight
        look == 3 -> if (darkOn) auroraDark else auroraLight
        darkOn -> dark
        else -> light
    }
    val preset = AccentOptions.firstOrNull { it.id == accentName } ?: AccentOptions.first()
    val color = if (darkOn) preset.dark else preset.light
    val themed = if (mode == 4) scheme else scheme.copy(
        secondary = color,
        onSecondary = if (darkOn) Color(0xFF171413) else Color.White,
        secondaryContainer = color.copy(alpha = 0.18f),
        onSecondaryContainer = color,
    )
    val typography = androidx.compose.runtime.remember(font) { type(font) }
    androidx.compose.runtime.CompositionLocalProvider(LocalLook provides look) {
        MaterialTheme(colorScheme = themed, typography = typography, shapes = shapes, content = content)
    }
}
