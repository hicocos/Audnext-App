package com.audnext.reader.feature

import android.animation.ValueAnimator
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.withContext

// Only decode on interaction. Each strip is 24 square alpha masks, under 600 KiB decoded.
private val clips = LruCache<Int, ImageBitmap>(6)

@Composable
internal fun ReaderIcon(
    @DrawableRes icon: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    input: InteractionSource? = null,
) {
    val enabled = !glass.options.reduceMotion && ValueAnimator.areAnimatorsEnabled()
    val clip = remember(icon, enabled) { if (enabled) iconClip(icon) else null }
    val animated = if (clip != null) modifier.iconMotion(icon, clip, tint, input) else modifier
    Icon(painterResource(icon), contentDescription, animated, tint)
}

@Composable
private fun Modifier.iconMotion(
    icon: Int,
    clip: IconClip,
    tint: Color,
    input: InteractionSource?,
): Modifier {
    val resources = LocalResources.current
    var previous by remember { mutableIntStateOf(icon) }
    var press by remember(icon) { mutableIntStateOf(0) }
    val frame = remember { Animatable(0f) }
    var strip by remember(icon) { mutableStateOf<ImageBitmap?>(null) }
    val target =
        if (input != null) {
            LaunchedEffect(input, icon) {
                input.interactions.filterIsInstance<PressInteraction.Press>().collect { press++ }
            }
            this
        } else {
            // Observe the existing touch target. Never consume a tap, long press or drag.
            pointerInput(icon) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    press++
                }
            }
        }
    LaunchedEffect(icon, press) {
        val changed = previous != icon
        previous = icon
        if (!changed && press == 0) return@LaunchedEffect
        val image =
            clips.get(clip.resource)
                ?: withContext(Dispatchers.Default) {
                    BitmapFactory.decodeResource(resources, clip.resource)?.asImageBitmap()?.also {
                        clips.put(clip.resource, it)
                    }
                }
                ?: return@LaunchedEffect
        frame.snapTo(0f)
        strip = image
        try {
            frame.animateTo(1f, tween(clip.duration, easing = LinearEasing))
        } finally {
            strip = null
        }
    }
    return target.drawWithContent {
        val image = strip
        if (image == null) {
            drawContent()
        } else {
            val side = image.height
            val count = image.width / side
            val index = (frame.value * count).toInt().coerceIn(0, count - 1)
            val mirror = clip.mirror && layoutDirection == LayoutDirection.Rtl
            scale(if (mirror) -1f else 1f, 1f) {
                drawImage(
                    image,
                    srcOffset = IntOffset(index * side, 0),
                    srcSize = IntSize(side, side),
                    dstSize = size.toIntSize(),
                    colorFilter = if (tint.isSpecified) ColorFilter.tint(tint) else null,
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
    }
}
