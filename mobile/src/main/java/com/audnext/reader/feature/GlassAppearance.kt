package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.GlassBackground
import kotlin.math.roundToInt

@Composable
internal fun LoginAppearance(vm: ReaderModel, close: () -> Unit) {
    val theme by vm.settings.theme.collectAsStateWithLifecycle("system")
    Sheet("主题与外观", close) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            MaterialOptions(vm)
            Spacer(Modifier.height(10.dp))
            val modes = listOf("system", "light", "dark")
            ChipLine(listOf("跟随系统", "浅色", "深色"), modes.indexOf(theme)) { index ->
                vm.launch { vm.settings.theme(modes[index]) }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun MaterialOptions(vm: ReaderModel) {
    val material = glass.options
    Row(
        Modifier.fillMaxWidth().selectableGroup().padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for (liquid in listOf(true, false)) {
            val selected = material.liquidGlass == liquid
            val shape = RoundedCornerShape(19.dp)
            Column(
                Modifier.weight(1f)
                    .clip(shape)
                    .background(
                        if (selected) colors.primary.copy(.085f) else colors.surfaceContainer
                    )
                    .border(
                        if (selected) 1.8.dp else 1.dp,
                        if (selected) colors.primary else colors.outlineVariant,
                        shape,
                    )
                    .selectable(selected, role = Role.RadioButton) {
                        vm.launch { vm.settings.changeMaterial { it.copy(liquidGlass = liquid) } }
                    }
                    .padding(8.dp)
            ) {
                MaterialPreview(liquid)
                Row(
                    Modifier.fillMaxWidth().padding(start = 3.dp, top = 8.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (liquid) "液态玻璃" else "经典",
                        Modifier.weight(1f),
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) colors.primary else colors.onSurface,
                        fontSize = 14.sp,
                    )
                    if (selected)
                        ReaderIcon(
                            R.drawable.ic_check,
                            null,
                            Modifier.size(20.dp)
                                .background(colors.primary, CircleShape)
                                .padding(3.dp),
                            tint = colors.onPrimary,
                        )
                }
            }
        }
    }
    if (material.liquidGlass) {
        if (!material.reduceTransparency) {
            Text(
                "背景",
                modifier = Modifier.padding(top = 5.dp, bottom = 8.dp),
                fontWeight = FontWeight.SemiBold,
            )
            ChipLine(listOf("网格", "点阵", "波纹"), material.background.ordinal) { index ->
                val selected = GlassBackground.entries[index]
                vm.launch { vm.settings.changeMaterial { it.copy(background = selected) } }
            }
            Spacer(Modifier.height(7.dp))
        }
        SwitchRow("降低透明度", material.reduceTransparency) { value ->
            vm.launch { vm.settings.changeMaterial { it.copy(reduceTransparency = value) } }
        }
        SwitchRow("减弱动效", material.reduceMotion) { value ->
            vm.launch { vm.settings.changeMaterial { it.copy(reduceMotion = value) } }
        }
        if (!material.reduceMotion && !material.reduceTransparency) {
            SwitchRow("播放时的声音光效", material.soundLight) { value ->
                vm.launch { vm.settings.changeMaterial { it.copy(soundLight = value) } }
            }
        }
    }
}

private val sampleWave =
    intArrayOf(
        3,
        7,
        10,
        6,
        12,
        17,
        14,
        22,
        14,
        9,
        6,
        11,
        14,
        9,
        7,
        6,
        9,
        13,
        16,
        9,
        5,
        8,
        4,
    )

/** The preview samples only its illustrated row. Dragging the lens has no playback side effects. */
@Composable
private fun MaterialPreview(liquid: Boolean) {
    val ui = glass
    val clear = liquid && !ui.options.reduceTransparency
    val background = rememberGlassSource(clear)
    val controls = rememberGlassSource(clear)
    var focus by remember { mutableFloatStateOf(.46f) }
    val drag =
        if (clear && ui.animate)
            Modifier.pointerInput(Unit) {
                fun move(x: Float) {
                    focus = (x / size.width.coerceAtLeast(1)).coerceIn(.16f, .84f)
                }
                detectHorizontalDragGestures(
                    onDragStart = { move(it.x) },
                    onHorizontalDrag = { event, _ -> move(event.position.x) },
                )
            }
        else Modifier
    val scene =
        ui.copy(
            options = ui.options.copy(liquidGlass = liquid),
            wallpaper = background,
            softWallpaper = null,
            page = null,
        )
    val paper = colors.surfaceContainerLow
    val tint = colors.primary
    val ghost = muted.copy(.57f)
    CompositionLocalProvider(LocalGlass provides scene) {
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .height(76.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(paper)
                .then(drag),
            contentAlignment = Alignment.Center,
        ) {
            if (clear) {
                val field = ui.field
                if (field != null) {
                    Image(
                        field,
                        null,
                        Modifier.matchParentSize().glassSource(background),
                        contentScale = ContentScale.Crop,
                        alignment = androidx.compose.ui.BiasAlignment(0f, .37f),
                    )
                } else {
                    val accent = colors.primary
                    Canvas(Modifier.matchParentSize().glassSource(background)) {
                        drawField(ui.dark, GlassBackground.GRID, 16.dp.toPx(), accent)
                    }
                }
            }
            val width = maxWidth
            Row(
                Modifier.fillMaxWidth(.91f)
                    .height(40.dp)
                    .glassSource(controls)
                    .then(
                        if (liquid) Modifier.liquid(GlassKind.Control)
                        else
                            Modifier.background(
                                colors.surfaceContainerLowest,
                                RoundedCornerShape(10.dp),
                            )
                    )
                    .padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_play_arrow),
                    null,
                    Modifier.size(22.dp).background(tint, CircleShape).padding(4.dp),
                    tint = colors.onPrimary,
                )
                Canvas(Modifier.weight(1f).height(24.dp)) {
                    val pitch = size.width / sampleWave.size
                    val stroke = minOf(pitch * .68f, 2.5.dp.toPx())
                    sampleWave.forEachIndexed { index, value ->
                        val x = pitch * (index + .5f)
                        val half = value.dp.toPx() * .47f
                        drawLine(
                            if (index < 12) tint else ghost,
                            Offset(x, center.y - half),
                            Offset(x, center.y + half),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    }
                }
                Icon(painterResource(R.drawable.ic_skip_next), null, Modifier.size(15.dp))
            }
            if (clear) {
                Box(
                    Modifier.offset { IntOffset(((focus - .5f) * width.toPx()).roundToInt(), 0) }
                        .size(34.dp)
                        .liquid(GlassKind.Sample, source = controls)
                )
            }
        }
    }
}
