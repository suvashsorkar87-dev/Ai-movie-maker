package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val CinemaDarkColorScheme = darkColorScheme(
    primary = DirectorAmber,
    onPrimary = OnDirectorAmber,
    primaryContainer = DirectorAmberContainer,
    onPrimaryContainer = DirectorAmber,
    secondary = TelemetryCyan,
    onSecondary = OnTelemetryCyan,
    secondaryContainer = TelemetryCyanContainer,
    onSecondaryContainer = TelemetryCyan,
    tertiary = StudioEmerald,
    onTertiary = ObsidianBlack,
    tertiaryContainer = StudioEmeraldContainer,
    onTertiaryContainer = StudioEmerald,
    error = TallyCrimson,
    onError = ObsidianBlack,
    errorContainer = TallyCrimsonContainer,
    onErrorContainer = TallyCrimson,
    background = ObsidianBlack,
    onBackground = StudioWhite,
    surface = SoundstageCharcoal,
    onSurface = StudioWhite,
    surfaceVariant = DeckSurface,
    onSurfaceVariant = StudioMuted,
    surfaceContainerLowest = ObsidianBlack,
    surfaceContainerLow = SoundstageCharcoal,
    surfaceContainer = DeckSurface,
    surfaceContainerHigh = ElevatedDeck,
    surfaceContainerHighest = HighestDeck,
    outline = HairlineBorder,
    outlineVariant = SubtleBorder,
)

private val CinemaShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun AiMovieMakerTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = CinemaDarkColorScheme,
        typography = Typography,
        shapes = CinemaShapes,
        content = content,
    )
}
