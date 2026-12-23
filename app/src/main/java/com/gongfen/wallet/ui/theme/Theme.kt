package com.gongfen.wallet.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// MollyPaw BRAND.md · old green* aliases are retained for existing screens.
private val LightColors = lightColorScheme(
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFFAF5),
    surfaceContainer = Color(0xFFFFF8F0),
    surfaceContainerHigh = Color(0xFFF5EDE3),
    surfaceContainerHighest = Color(0xFFF0E3D4),
    inverseSurface = Color(0xFF3A2A1A),
    inverseOnSurface = Color(0xFFFFF8F0),
    inversePrimary = Color(0xFFFFCA94),
    tertiary = Color(0xFFA67B5B),
    primary = Color(0xFFD4823A),
    onPrimary = Color(0xFF271709),
    primaryContainer = Color(0xFFF5E6D5),
    onPrimaryContainer = Color(0xFF6B4226),
    secondary = Color(0xFF8B5E3C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFE5C7),
    onSecondaryContainer = Color(0xFF6B4226),
    background = Color(0xFFFFF8F0),
    onBackground = Color(0xFF6B4226),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF6B4226),
    surfaceVariant = Color(0xFFF5EDE3),
    onSurfaceVariant = Color(0xFF79573F),
    outline = Color(0xFFE5D3BF),
    error = Color(0xFFC43D32),
    onError = Color.White,
    errorContainer = Color(0xFFFFEDEA),
    onErrorContainer = Color(0xFF7A1E16)
)

private val DarkColors = darkColorScheme(
    surfaceContainerLowest = Color(0xFF21170F),
    surfaceContainerLow = Color(0xFF302116),
    surfaceContainer = Color(0xFF3A2A1A),
    surfaceContainerHigh = Color(0xFF493527),
    surfaceContainerHighest = Color(0xFF574130),
    inverseSurface = Color(0xFFFFF8F0),
    inverseOnSurface = Color(0xFF3A2A1A),
    inversePrimary = Color(0xFF6B4226),
    tertiary = Color(0xFFD2B48C),
    primary = Color(0xFFF2AB68),
    onPrimary = Color(0xFF3A2A1A),
    primaryContainer = Color(0xFF543823),
    onPrimaryContainer = Color(0xFFFFE4C5),
    secondary = Color(0xFFD2B48C),
    onSecondary = Color(0xFF3A2A1A),
    secondaryContainer = Color(0xFF573C22),
    onSecondaryContainer = Color(0xFFFFE5C7),
    background = Color(0xFF241A13),
    onBackground = Color(0xFFFFF8F0),
    surface = Color(0xFF3A2A1A),
    onSurface = Color(0xFFFFF8F0),
    surfaceVariant = Color(0xFF493527),
    onSurfaceVariant = Color(0xFFE1C7AD),
    outline = Color(0xFF70523C),
    error = Color(0xFFFFB4A8),
    onError = Color(0xFF3A0A06),
    errorContainer = Color(0xFF5C1A14),
    onErrorContainer = Color(0xFFFFDAD4)
)

/** 深色标记，由 GongfenTheme 提供。 */
val LocalIsDark = staticCompositionLocalOf { false }

/** 统一语义色；页面不再直接写死浅色。 */
object AppColors {
    val bg: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background
    val card: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surface
    val ink: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onBackground
    val inkSoft: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurface
    val muted: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val border: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.outline
    val surfaceVariant: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceVariant
    val green: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
    val greenDeep: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onPrimaryContainer
    val greenSoft: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primaryContainer
    val gold: Color @Composable @ReadOnlyComposable get() = if (isDark) MaterialTheme.colorScheme.secondary else Color(0xFF774313)
    val goldSoft: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.secondaryContainer
    val danger: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.error
    val dangerSoft: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.errorContainer

    /** hero / 计时页的浅绿顶渐变起点，深色下自动换成深底，不再写死浅色。 */
    val mintWash: Color @Composable @ReadOnlyComposable
        get() = if (isDark) Color(0xFF3A2A1A) else Color(0xFFFFF8F0)

    /** 计时圆环的底槽色。 */
    val ringTrack: Color @Composable @ReadOnlyComposable
        get() = if (isDark) Color(0xFF58402C) else Color(0xFFF5EDE3)

    /** 社区封面的摩尼棕渐变（两种主题共用，本来就是深色）。 */
    val heroGradient: List<Color>
        @Composable @ReadOnlyComposable
        get() = listOf(Color(0xFF8B5E3C), Color(0xFF6B4226), Color(0xFF52331F))

    /** 禁用图标使用暖灰白或深棕。 */
    val tileOff: Color @Composable @ReadOnlyComposable
        get() = if (isDark) Color(0xFF4B3829) else Color(0xFFF5EDE3)
}

/** 当前是不是深色主题；只给 AppColors 内部和需要按主题分叉的少数页面用。 */
val isDark: Boolean
    @Composable @ReadOnlyComposable
    get() = LocalIsDark.current

@Composable
fun GongfenTheme(darkTheme: Boolean = false, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalIsDark provides darkTheme) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = WalletTypography,
            content = content
        )
    }
}
