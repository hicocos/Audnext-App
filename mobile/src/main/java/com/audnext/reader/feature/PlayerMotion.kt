package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal fun glide(start: Float, end: Float, value: Float): Float {
    val p = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return p * p * (3f - 2f * p)
}

/**
 * Distances are directed towards the requested destination in dp. Flicks need a minimum deliberate
 * movement. Reversing before release cancels.
 */
internal fun commitPlayerPull(distance: Float, speed: Float, height: Float): Boolean {
    val threshold = (height * .107f).coerceIn(48f, 96f)
    if (distance < 16f) return false
    if (speed < -550f && distance < threshold * 2.4f) return false
    return distance >= threshold || speed > 720f
}

internal fun pullTravel(height: Float): Float = (height * .56f).coerceIn(220f, 485f)

internal val LocalPlayerMotion = compositionLocalOf<PlayerMotion?> { null }

/**
 * Presentation state belongs to the entry under the player. Never use this controller to start,
 * pause or seek. Only the final open/closed state is saved across configuration changes.
 */
@Stable
internal class PlayerMotion(
    private val scope: CoroutineScope,
    initial: Boolean,
    private val save: (Boolean) -> Unit,
) {
    var expanded by mutableStateOf(initial)
        private set

    var visible by mutableStateOf(initial)
        private set

    var amount by mutableFloatStateOf(if (initial) 1f else 0f)
        private set

    var pulling by mutableStateOf(false)
        private set

    var dock by mutableStateOf(Rect.Zero)
    var cover by mutableStateOf(Rect.Zero)
    var face by mutableStateOf<androidx.compose.ui.graphics.layer.GraphicsLayer?>(null)
    var stageOrigin by mutableStateOf(Offset.Zero)
    var animated = true
    var viewportHeight = 0f
    private var job: Job? = null
    private var from = 0f
    private var generation = 0

    fun show() {
        if (!expanded || pulling) settle(true)
    }

    fun close() {
        if (expanded || pulling) settle(false)
    }

    fun dispose() {
        generation++
        job?.cancel()
    }

    fun begin() {
        job?.cancel()
        from = amount
        pulling = true
        visible = true
    }

    fun drag(up: Boolean, distanceDp: Float) {
        if (!pulling || !animated) return
        val delta = distanceDp / pullTravel(viewportHeight)
        amount = (from + if (up) delta else -delta).coerceIn(0f, 1f)
    }

    fun backProgress(value: Float) {
        if (pulling && animated) amount = from * (1f - .72f * value.coerceIn(0f, 1f))
    }

    fun finish(up: Boolean, distance: Float, velocity: Float) {
        if (!pulling) return
        val commit = commitPlayerPull(distance, velocity, viewportHeight)
        val speed = (if (up) velocity else -velocity) / pullTravel(viewportHeight)
        settle(if (commit) up else !up, speed)
    }

    fun cancel() {
        if (pulling) settle(expanded)
    }

    fun settle(open: Boolean, speed: Float = 0f) {
        pulling = false
        val token = ++generation
        job?.cancel()
        val target = if (open) 1f else 0f
        if (expanded != open) {
            expanded = open
            save(open)
        }
        if (!animated || abs(target - amount) < .001f) {
            amount = target
            visible = open
            return
        }
        visible = true
        val initialVelocity = speed.coerceIn(-4f, 4f)
        job = scope.launch {
            AnimationState(amount, initialVelocity).animateTo(
                target,
                spring(
                    dampingRatio = .91f,
                    stiffness = if (open) 275f else 320f,
                    visibilityThreshold = .002f,
                ),
            ) {
                if (generation == token) amount = value.coerceIn(0f, 1f)
            }
            if (generation == token) {
                amount = target
                visible = open
            }
        }
    }
}

@Composable
internal fun Modifier.playerPull(
    up: Boolean,
    canExpand: Boolean = true,
    fallback: () -> Unit,
): Modifier {
    val motion = LocalPlayerMotion.current
    val action by rememberUpdatedState(fallback)
    if (motion == null || !canExpand || !glass.motion) return verticalAction(up) { action() }
    return pointerInput(motion, up) {
        val velocity = VelocityTracker()
        val direction = if (up) -1f else 1f
        var origin = 0f
        var started = false
        fun travel(y: Float) = ((y - origin) * direction / density).coerceAtLeast(0f)
        try {
            detectDragGestures(
                orientationLock = Orientation.Vertical,
                shouldAwaitTouchSlop = { true },
                onDragStart = { down, first, _ ->
                    origin = down.position.y
                    velocity.resetTracking()
                    velocity.addPosition(down.uptimeMillis, down.position)
                    started = (first.position.y - origin) * direction > 0
                    if (started) motion.begin()
                },
                onDrag = { change, _ ->
                    if (started) {
                        velocity.addPosition(change.uptimeMillis, change.position)
                        motion.drag(up, travel(change.position.y))
                    }
                },
                onDragEnd = { release ->
                    if (started) {
                        velocity.addPosition(release.uptimeMillis, release.position)
                        val speed = velocity.calculateVelocity().y * direction / density
                        motion.finish(up, travel(release.position.y), speed)
                        started = false
                    }
                },
                onDragCancel = {
                    if (started) motion.cancel()
                    started = false
                },
            )
        } finally {
            if (started) motion.cancel()
        }
    }
}
