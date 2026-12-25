package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val SadaDarkColorScheme = darkColorScheme(
    primary = RoyalPurple,
    onPrimary = PureWhite,
    primaryContainer = DeepPurple,
    onPrimaryContainer = SoftLavender,
    secondary = ElectricViolet,
    onSecondary = PureWhite,
    secondaryContainer = ObsidianCardElevated,
    onSecondaryContainer = LavenderMist,
    tertiary = SoftLavender,
    onTertiary = ObsidianBlack,
    background = ObsidianBlack,
    onBackground = SoftWhite,
    surface = ObsidianSurface,
    onSurface = SoftWhite,
    surfaceVariant = ObsidianCard,
    onSurfaceVariant = MutedGray,
    surfaceContainerLowest = ObsidianBlack,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianCard,
    surfaceContainerHigh = ObsidianCardElevated,
    surfaceContainerHighest = ObsidianBorder,
    outline = ObsidianBorder,
    outlineVariant = SubtleGray,
    error = StatusOffline,
    onError = PureWhite,
)

private val SadaShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun SadaTheme(
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = SadaDarkColorScheme,
            typography = Typography,
            shapes = SadaShapes,
            content = content,
        )
    }
}
