package com.audnext.reader.feature

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.audnext.reader.R
import com.audnext.reader.domain.SoundEffect

@Composable
internal fun SoundEffectSetting(open: () -> Unit) {
    RowItem(R.drawable.ic_equalizer, "音效", value = reader.prefs.soundEffect.label, onClick = open)
}

@Composable
internal fun SoundEffectsSheet(close: () -> Unit) {
    val r = reader
    Sheet("音效", close) {
        SoundEffectOptions(
            r.prefs.soundEffect,
            r.prefs.skipSilence,
            select = { effect -> r.preferences { it.copy(soundEffectKey = effect.key) } },
            skip = { enabled -> r.preferences { it.copy(skipSilence = enabled) } },
        )
    }
}

@Composable
private fun SoundEffectOptions(
    current: SoundEffect,
    skipSilence: Boolean,
    select: (SoundEffect) -> Unit,
    skip: (Boolean) -> Unit,
) {
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    ) {
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val short = maxHeight < 300.dp * fontScale
        val tight = maxWidth < 248.dp * fontScale
        val quick: @Composable () -> Unit = {
            SwitchRow("快节奏", skipSilence, "跳过静音，可与音效同时开启", skip)
        }
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!tight) ReaderIcon(R.drawable.ic_equalizer, null, tint = colors.primary)
                Text(
                    if (tight) current.label else "当前 · ${current.label}",
                    Modifier.weight(1f),
                    color = colors.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(
                    { select(SoundEffect.ORIGINAL) },
                    enabled = current != SoundEffect.ORIGINAL,
                ) {
                    Text("恢复原声")
                }
            }
            val highlight = rememberHighlight()
            LazyVerticalGrid(
                columns = GridCells.Adaptive(264.dp),
                modifier = Modifier.weight(1f, fill = false).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                items(SoundEffect.presets, key = { it.key }) { effect ->
                    EffectRow(effect, current == effect, highlight) { select(effect) }
                }
                if (short) item(key = "skip", span = { GridItemSpan(maxLineSpan) }) { quick() }
            }
            if (!short) {
                HorizontalDivider(color = colors.outlineVariant)
                quick()
            }
        }
    }
}

@Composable
private fun EffectRow(
    effect: SoundEffect,
    selected: Boolean,
    highlight: ChoiceHighlight,
    select: () -> Unit,
) {
    val ink = if (selected) colors.onPrimaryContainer else colors.onSurface
    Surface(
        modifier = with(highlight) { Modifier.highlight(effect.key, selected, 16.dp) },
        shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceContainer,
    ) {
        Row(
            Modifier.fillMaxWidth()
                .selectable(selected, role = Role.RadioButton, onClick = select)
                .heightIn(min = 76.dp)
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(effect.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ink)
                Hint(effect.tip, color = if (selected) ink else muted)
            }
            Surface(
                shape = CircleShape,
                border = if (selected) null else BorderStroke(1.dp, colors.outline),
                color = if (selected) colors.primary else colors.surfaceContainer,
                contentColor = if (selected) colors.onPrimary else ink,
            ) {
                Row(
                    Modifier.widthIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (selected) {
                        ReaderIcon(R.drawable.ic_check, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                    }
                    Text(
                        if (selected) "使用中" else "使用",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}
