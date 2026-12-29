@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

private data class Accent(val key: String, val name: String, val day: Color, val night: Color)

private val accents =
    listOf(
        Accent("forest", "松绿", Color(0xFF00695C), Color(0xFF83DCC6)),
        Accent("ocean", "海蓝", Color(0xFF175E95), Color(0xFF92CAFF)),
        Accent("iris", "紫藤", Color(0xFF6950A3), Color(0xFFCDBAFF)),
        Accent("maple", "秋枫", Color(0xFF944927), Color(0xFFFFB58F)),
    )

internal fun readingColors(
    base: ColorScheme,
    accent: String,
    dark: Boolean,
    black: Boolean,
    bedtime: Boolean,
): ColorScheme {
    val palette = accents.firstOrNull { it.key == accent }
    val scheme =
        if (palette == null || palette.key == "forest") base
        else {
            val main = if (dark) palette.night else palette.day
            val paper = if (dark) Color(0xFF111114) else Color(0xFFFFFEFE)
            val ink = if (dark) Color(0xFFF1F0F2) else Color(0xFF191B21)
            fun tint(alpha: Float) = lerp(paper, main, alpha)
            val container = tint(if (dark) .22f else .15f)
            val readable = lerp(ink, main, .45f)
            val neutral = lerp(ink, tint(.07f), .26f)
            base.copy(
                primary = main,
                onPrimary = if (dark) tint(.1f) else Color.White,
                primaryContainer = container,
                onPrimaryContainer = readable,
                secondary = lerp(main, ink, .17f),
                onSecondary = paper,
                secondaryContainer = tint(.13f),
                onSecondaryContainer = readable,
                surface = tint(.026f),
                onSurface = ink,
                background = tint(.026f),
                onBackground = ink,
                surfaceVariant = tint(.12f),
                onSurfaceVariant = neutral,
                surfaceContainerLowest = if (dark) tint(.05f) else paper,
                surfaceContainerLow = tint(.055f),
                surfaceContainer = tint(.084f),
                surfaceContainerHigh = tint(.11f),
                surfaceContainerHighest = tint(.16f),
                surfaceTint = main,
                outline = lerp(ink, paper, .5f),
                outlineVariant = tint(.2f),
                inverseSurface = ink,
                inverseOnSurface = paper,
                inversePrimary = if (dark) palette.day else palette.night,
            )
        }
    if (bedtime)
        return scheme.copy(
            primary = Color(0xFFE1B483),
            onPrimary = Color(0xFF30200F),
            primaryContainer = Color(0xFF251F19),
            onPrimaryContainer = Color(0xFFF1D8B8),
            secondary = Color(0xFFD6B699),
            secondaryContainer = Color(0xFF30271F),
            onSecondaryContainer = Color(0xFFE7C8A5),
            surface = Color.Black,
            background = Color.Black,
            onSurface = Color(0xFFDFD4C9),
            surfaceVariant = Color(0xFF302820),
            onSurfaceVariant = Color(0xFFB7AB9F),
            surfaceContainerLowest = Color(0xFF11100E),
            surfaceContainerLow = Color(0xFF151310),
            surfaceContainer = Color(0xFF1E1B18),
            surfaceContainerHigh = Color(0xFF251F1B),
            surfaceContainerHighest = Color(0xFF332C25),
            outlineVariant = Color(0xFF40362C),
            surfaceTint = Color(0xFFECB77C),
            inverseSurface = Color(0xFF3D3226),
            inverseOnSurface = Color(0xFFEBD4B9),
            inversePrimary = Color(0xFFF3C28E),
        )
    return if (dark && black)
        scheme.copy(
            surface = Color.Black,
            background = Color.Black,
            surfaceContainerLowest = Color(0xFF0C0C0C),
            surfaceContainerLow = Color(0xFF111111),
        )
    else scheme
}

@Composable
internal fun AppearanceOptions() {
    val r = reader
    val choices =
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val context = LocalContext.current
            listOf(
                Accent(
                    SYSTEM_ACCENT,
                    "动态取色",
                    dynamicLightColorScheme(context).primary,
                    dynamicDarkColorScheme(context).primary,
                )
            ) + accents
        } else accents
    val selected = supportedAccent(r.prefs.accent, android.os.Build.VERSION.SDK_INT)
    Hint("主题色", Modifier.padding(start = 10.dp, top = 4.dp))
    Row(
        Modifier.widthIn(max = 376.dp)
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        for (accent in choices) {
            val current = accent.key == selected
            Column(
                Modifier.widthIn(min = 48.dp)
                    .clip(round)
                    .selectable(
                        current,
                        role = Role.RadioButton,
                        onClick = {
                            r.preferences { it.copy(accent = accent.key) }
                        },
                    )
                    .padding(horizontal = 2.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(35.dp)
                        .background(if (glass.dark) accent.night else accent.day, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (current)
                        ReaderIcon(
                            R.drawable.ic_check,
                            null,
                            tint = if (glass.dark) Color.Black else Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                }
                Hint(accent.name, color = if (current) colors.primary else muted, maxLines = 1)
            }
        }
    }
    SwitchRow("深色模式使用纯黑背景", r.prefs.trueBlack) { value ->
        r.preferences { it.copy(trueBlack = value) }
    }
    PlayerColorSwitch()
    NightPlayerSwitch()
    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.outlineVariant)
}

@Composable
internal fun PlayerColorSwitch() {
    val r = reader
    SwitchRow(
        "播放器跟随封面取色",
        r.prefs.playerCoverColors,
        if (r.prefs.nightPlayer && r.prefs.playerCoverColors) "夜间播放器开启时暂停取色" else null,
    ) { value ->
        r.preferences { it.copy(playerCoverColors = value) }
    }
}

@Composable
internal fun NightPlayerSwitch() {
    val r = reader
    SwitchRow("夜间播放器", r.prefs.nightPlayer) { value ->
        r.preferences { it.copy(nightPlayer = value) }
    }
}
