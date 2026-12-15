package ai.shiftlabs.shmex.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// ── Theme ────────────────────────────────────────────────────────────────

internal val Eggplant = Color(0xFF2D1B4E)
internal val Good = Color(0xFF2E9E6B)
internal val Warn = Color(0xFFD9822B)

private val LightColors = lightColorScheme(
    primary = Eggplant, onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE3F8), onPrimaryContainer = Eggplant,
    secondary = Color(0xFFB4535F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFBE4E6), onSecondaryContainer = Color(0xFF4A1820),
    background = Color(0xFFFCFAFD), onBackground = Color(0xFF1B1524),
    surface = Color.White, onSurface = Color(0xFF1B1524),
    surfaceVariant = Color(0xFFF2EDF6), onSurfaceVariant = Color(0xFF5E5669),
    outline = Color(0xFFB9B0C6), outlineVariant = Color(0xFFE6DFEE),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFD9C4F4), onPrimary = Eggplant,
    primaryContainer = Color(0xFF45316C), onPrimaryContainer = Color(0xFFEDE3F8),
    secondary = Color(0xFFF0B8BE), onSecondary = Color(0xFF4A1820),
    secondaryContainer = Color(0xFF5E2A33), onSecondaryContainer = Color(0xFFFBE4E6),
    background = Color(0xFF14101C), onBackground = Color(0xFFEDE7F3),
    surface = Color(0xFF1D1728), onSurface = Color(0xFFEDE7F3),
    surfaceVariant = Color(0xFF2A2337), onSurfaceVariant = Color(0xFFC9C1D6),
    outline = Color(0xFF6C6379), outlineVariant = Color(0xFF3A3249),
)

@Composable
internal fun ShmexTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}

// ── Shared pieces ────────────────────────────────────────────────────────

/** A titled card: the unit every screen is built from. */
@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp))
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
    }
}

/** Quiet explanatory text. */
@Composable
internal fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
