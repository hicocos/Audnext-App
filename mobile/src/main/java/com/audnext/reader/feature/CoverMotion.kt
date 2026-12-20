package com.audnext.reader.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.audnext.reader.domain.Book
import kotlin.math.abs
import kotlinx.coroutines.delay

/** Feedback is local to a single open book. The service alone moves the playhead. */
@Stable
internal class JumpFeedback {
    var delta by mutableIntStateOf(0)
        private set

    var taps by mutableIntStateOf(0)
        private set

    fun report(seconds: Int) {
        delta = seconds
        taps++
    }

    fun clear() {
        delta = 0
    }
}

internal val LocalJumpFeedback = compositionLocalOf<JumpFeedback?> { null }

@Composable
internal fun CoverFeedback() {
    val receipt = LocalJumpFeedback.current ?: return
    val moving = glass.motion
    val count = receipt.taps
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(count) {
        if (count == 0) return@LaunchedEffect
        if (moving) {
            pulse.snapTo(1f)
            pulse.animateTo(0f, tween(260, easing = LinearOutSlowInEasing))
        }
        delay(if (moving) 520 else 780)
        receipt.clear()
    }
    AnimatedContent(
        targetState = receipt.delta,
        contentAlignment = Alignment.Center,
        transitionSpec = {
            val fade =
                if (moving)
                    (fadeIn(tween(95)) + scaleIn(tween(155), initialScale = .86f)) togetherWith
                        (fadeOut(tween(130)) + scaleOut(tween(160), targetScale = .94f))
                else fadeIn(snap()) togetherWith fadeOut(snap())
            fade.using(null)
        },
        label = "skip feedback",
    ) { seconds ->
        if (seconds != 0) {
            Row(
                Modifier.clearAndSetSemantics {}
                    .graphicsLayer {
                        val value = if (moving) pulse.value else 0f
                        translationX = value * (if (seconds > 0) 5.dp else (-5).dp).toPx()
                        scaleX = 1f + .075f * value
                        scaleY = 1f + .075f * value
                    }
                    .background(Color(0xCA0C2526), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (seconds > 0) Icons.Rounded.FastForward else Icons.Rounded.FastRewind,
                    if (seconds > 0) "快进" else "后退",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    "${abs(seconds)} 秒",
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun TransitionArt(book: Book, large: Boolean) {
    if (!glass.motion) {
        BookArt(book, Modifier.fillMaxSize(), large)
        return
    }
    AnimatedContent(
        book,
        modifier = Modifier.fillMaxSize(),
        contentKey = { it.itemId },
        transitionSpec = {
            (fadeIn(tween(235)) + scaleIn(tween(290), initialScale = .9f)) togetherWith
                (fadeOut(tween(145)) + scaleOut(tween(205), targetScale = 1.085f))
        },
        label = "book artwork",
    ) { current ->
        BookArt(current, Modifier.fillMaxSize(), large)
    }
}
