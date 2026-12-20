package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R

@Composable
internal fun LoginAppearance(vm: ReaderModel) {
    var show by rememberSaveable { mutableStateOf(false) }
    IconButton({ show = true }, Modifier.size(48.dp).liquid(reactive = true)) {
        Icon(Icons.Outlined.Palette, "主题与外观", Modifier.size(24.dp))
    }
    if (show) {
        val theme by vm.settings.theme.collectAsStateWithLifecycle("system")
        Sheet("主题与外观", { show = false }) {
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
                Box(
                    Modifier.fillMaxWidth()
                        .height(76.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceContainerLowest),
                    contentAlignment = Alignment.Center,
                ) {
                    if (liquid)
                        Image(
                            painterResource(
                                if (glass.dark) R.drawable.tide_night else R.drawable.tide_day
                            ),
                            null,
                            Modifier.matchParentSize(),
                            contentScale = ContentScale.Crop,
                            alignment = androidx.compose.ui.BiasAlignment(0f, .62f),
                        )
                    Row(
                        Modifier.fillMaxWidth(.83f)
                            .height(34.dp)
                            .background(
                                if (liquid) colors.surface.copy(.52f) else colors.surfaceContainer,
                                CircleShape,
                            )
                            .border(
                                1.dp,
                                if (liquid) Color.White.copy(.65f) else Color.Transparent,
                                CircleShape,
                            )
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(Modifier.size(18.dp).background(colors.primary, CircleShape))
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                Modifier.fillMaxWidth(.86f)
                                    .height(4.dp)
                                    .background(colors.onSurface.copy(.74f), CircleShape)
                            )
                            Box(
                                Modifier.fillMaxWidth(.55f)
                                    .height(3.dp)
                                    .background(colors.onSurface.copy(.42f), CircleShape)
                            )
                        }
                    }
                }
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
                        Icon(
                            Icons.Rounded.Check,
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
        SwitchRow("降低透明度", material.reduceTransparency) { value ->
            vm.launch { vm.settings.changeMaterial { it.copy(reduceTransparency = value) } }
        }
        SwitchRow("减弱动效", material.reduceMotion) { value ->
            vm.launch { vm.settings.changeMaterial { it.copy(reduceMotion = value) } }
        }
    }
}
