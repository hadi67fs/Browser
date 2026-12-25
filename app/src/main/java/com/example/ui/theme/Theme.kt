package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.db.ThemePreference

data class StatusColors(
  val success: Color,
  val successContainer: Color,
  val warning: Color,
  val warningContainer: Color,
  val borderSubtle: Color
)

val LocalStatusColors = staticCompositionLocalOf {
  StatusColors(
    success = EmeraldOk,
    successContainer = EmeraldContainerDark,
    warning = AmberWarn,
    warningContainer = AmberContainerDark,
    borderSubtle = ObsidianBorder
  )
}

private val DarkColorScheme = darkColorScheme(
  primary = CyanElectric,
  onPrimary = Color(0xFF00252C),
  primaryContainer = CyanContainerDark,
  onPrimaryContainer = Color(0xFFA5F3FC),
  secondary = IndigoAccent,
  onSecondary = Color(0xFF0F0D3E),
  secondaryContainer = IndigoContainerDark,
  onSecondaryContainer = Color(0xFFC7D2FE),
  tertiary = EmeraldOk,
  onTertiary = Color(0xFF00291D),
  background = ObsidianBg,
  onBackground = SlateTextPrimary,
  surface = ObsidianSurface,
  onSurface = SlateTextPrimary,
  surfaceVariant = ObsidianCard,
  surfaceContainerLow = ObsidianCard,
  surfaceContainer = ObsidianCardElevated,
  surfaceContainerHigh = Color(0xFF243247),
  onSurfaceVariant = SlateTextSecondary,
  outline = ObsidianBorder,
  outlineVariant = Color(0xFF1F2B3D),
  error = RoseError,
  onError = Color.White,
  errorContainer = RoseContainerDark,
  onErrorContainer = Color(0xFFFDA4AF)
)

private val LightColorScheme = lightColorScheme(
  primary = CyanDeep,
  onPrimary = Color.White,
  primaryContainer = CyanContainerLight,
  onPrimaryContainer = Color(0xFF0C4A6E),
  secondary = IndigoDeep,
  onSecondary = Color.White,
  secondaryContainer = IndigoContainerLight,
  onSecondaryContainer = Color(0xFF312E81),
  tertiary = EmeraldDeep,
  onTertiary = Color.White,
  background = LabBg,
  onBackground = LabTextPrimary,
  surface = LabSurface,
  onSurface = LabTextPrimary,
  surfaceVariant = LabCardVariant,
  surfaceContainerLow = LabCard,
  surfaceContainer = Color(0xFFF8FAFC),
  surfaceContainerHigh = Color(0xFFE2E8F0),
  onSurfaceVariant = LabTextSecondary,
  outline = LabBorder,
  outlineVariant = Color(0xFFE2E8F0),
  error = RoseDeep,
  onError = Color.White,
  errorContainer = Color(0xFFFFE4E6),
  onErrorContainer = Color(0xFF881337)
)

private val AppShapes = Shapes(
  extraSmall = RoundedCornerShape(6.dp),
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(14.dp),
  large = RoundedCornerShape(18.dp),
  extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun ProxyBrowserTheme(
  themePreference: ThemePreference = ThemePreference.SYSTEM,
  content: @Composable () -> Unit
) {
  val useDark = when (themePreference) {
    ThemePreference.DARK -> true
    ThemePreference.LIGHT -> false
    ThemePreference.SYSTEM -> isSystemInDarkTheme()
  }

  val colorScheme = if (useDark) DarkColorScheme else LightColorScheme
  val statusColors = if (useDark) {
    StatusColors(
      success = EmeraldOk,
      successContainer = EmeraldContainerDark,
      warning = AmberWarn,
      warningContainer = AmberContainerDark,
      borderSubtle = ObsidianBorder
    )
  } else {
    StatusColors(
      success = EmeraldDeep,
      successContainer = Color(0xFFD1FAE5),
      warning = AmberDeep,
      warningContainer = Color(0xFFFEF3C7),
      borderSubtle = LabBorder
    )
  }

  CompositionLocalProvider(LocalStatusColors provides statusColors) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = AppTypography,
      shapes = AppShapes,
      content = content
    )
  }
}
