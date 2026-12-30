package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.*
import com.audnext.reader.domain.Book
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Only the tapped thumbnail may start a transition. Album artwork is fetched normally. */
internal class JacketAnchor(
    private val host: JacketTransition,
    private val book: Book,
    private val route: String,
) {
    var bounds = Rect.Zero
    var image: ImageBitmap? = null

    fun open() {
        val print = image ?: return
        if (bounds.isEmpty || print.asAndroidBitmap().isRecycled) return
        host.visit = JacketVisit(book.itemId, book.mediaVersionId, route, print, bounds)
    }
}

internal class JacketVisit(
    val item: String,
    val version: String?,
    val route: String,
    val print: ImageBitmap,
    val origin: Rect,
) {
    var target by mutableStateOf(Rect.Zero)
    var measured by mutableStateOf(false)
    var returning by mutableStateOf(false)
    var moving by mutableStateOf(true)
    var entered = false
    val fraction = Animatable(0f)

    fun matches(book: Book) =
        book.itemId == item &&
            (book.mediaVersionId == null || version == null || version == book.mediaVersionId)
}

internal class JacketTransition {
    var visit by mutableStateOf<JacketVisit?>(null)
}

internal val LocalJacketTransition = compositionLocalOf<JacketTransition?> { null }

@Composable
internal fun rememberVisit(host: JacketTransition, book: Book): JacketVisit? =
    remember(host, book.itemId, book.mediaVersionId) {
            derivedStateOf { host.visit?.takeIf { it.matches(book) } }
        }
        .value

@Composable
internal fun rememberJacketAnchor(book: Book): JacketAnchor? {
    val host = LocalJacketTransition.current ?: return null
    val route = reader.nav.currentDestination?.route ?: return null
    if (route == "book/{id}") return null
    return remember(host, book.itemId, book.mediaVersionId, route) {
        JacketAnchor(host, book, route)
    }
}

@Composable
internal fun Modifier.albumFrame(book: Book): Modifier {
    val host = LocalJacketTransition.current ?: return this
    val visit = rememberVisit(host, book) ?: return this
    return onGloballyPositioned { position ->
        if (!position.isAttached || visit.returning) return@onGloballyPositioned
        val rect = position.boundsInRoot()
        visit.target = if (rect.height >= position.size.height * .9f) rect else Rect.Zero
        visit.measured = true
    }
}

@Composable
internal fun Modifier.jacketFrame(
    book: Book,
    print: ImageBitmap?,
    anchor: JacketAnchor?,
): Modifier {
    if (anchor == null) return this
    val host = LocalJacketTransition.current ?: return this
    val visit = rememberVisit(host, book)
    SideEffect { anchor.image = print }
    return onGloballyPositioned { position ->
        if (!position.isAttached) return@onGloballyPositioned
        val rect = position.boundsInRoot()
        val visible =
            !rect.isEmpty &&
                rect.width >= position.size.width * .9f &&
                rect.height >= position.size.height * .9f
        anchor.bounds = if (visible) rect else Rect.Zero
    }
        .drawWithContent {
            if (
                visit == null ||
                    !visit.moving ||
                    (anchor.bounds.center - visit.origin.center).getDistance() > 8.dp.toPx()
            )
                drawContent()
        }
}

/**
 * Keep just one thumbnail, scoped to this account and viewport. The preview header can receive it
 * before the detail request completes. A reversal picks up at the last displayed fraction.
 */
@Composable
internal fun JacketOverlay(host: JacketTransition, route: String, albumId: String?) {
    val visit = host.visit ?: return
    var offset by remember { mutableStateOf(Offset.Zero) }
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val status = WindowInsets.safeDrawing.getTop(density)
    val landing =
        with(density) {
            val hero = albumHeroHeight(window.width.toDp(), fontScale)
            Rect(0f, 0f, window.width.toFloat(), status + (56.dp + hero).toPx())
        }
    LaunchedEffect(visit, route, albumId) {
        if (route == "book/{id}" && albumId == visit.item) {
            visit.entered = true
            // Begin with the album's resting geometry; its measured frame takes
            // over as soon as the title and artwork are laid out.
            visit.moving = true
            visit.fraction.animateTo(1f, tween(410, easing = FastOutSlowInEasing))
            val ready = withTimeoutOrNull(950L) { snapshotFlow { visit.measured }.first { it } }
            visit.moving = false
            if (ready == null && host.visit === visit) host.visit = null
        } else {
            // Navigation publishes its destination after the click. Keep the anchor
            // while the old entry is current, but never hold onto a cancelled click.
            if (!visit.entered && route == visit.route) delay(500)
            if (
                route == visit.route &&
                    (!visit.measured || !visit.target.isEmpty) &&
                    visit.fraction.value > 0f
            ) {
                visit.returning = true
                visit.moving = true
                visit.fraction.animateTo(0f, tween(315, easing = FastOutSlowInEasing))
            }
            if (host.visit === visit) host.visit = null
        }
    }
    if (!visit.moving) return
    val path = remember { Path() }
    val mesh = remember(visit) { GlassMesh(Size(240f, 300f), 8f) }
    // Fade the travelling print into the shaded header before it can cover the toolbar.
    Canvas(
        Modifier.fillMaxSize()
            .onGloballyPositioned { offset = it.positionInRoot() }
            .graphicsLayer { alpha = 1f - glide(.48f, .96f, visit.fraction.value) }
    ) {
        if (visit.print.asAndroidBitmap().isRecycled) return@Canvas
        val t = visit.fraction.value.coerceIn(0f, 1f)
        val destination = visit.target.takeUnless { it.isEmpty } ?: landing
        val frame =
            androidx.compose.ui.geometry.lerp(visit.origin, destination, t).translate(-offset)
        if (frame.isEmpty) return@Canvas
        val arc = t * (1f - t)
        val rect = frame.translate(Offset(0f, -arc * 56.dp.toPx()))
        val corner = CornerRadius(rect.minDimension * (.09f * (1f - t)))
        drawRoundRect(Color(0x26071B2F), rect.topLeft + Offset(0f, 7.dp.toPx()), rect.size, corner)
        path.reset()
        path.addRoundRect(RoundRect(rect, corner))
        clipPath(path) {
            translate(rect.left, rect.top) {
                // Centre crop to the moving frame. Keep the print's aspect throughout.
                val scale = maxOf(rect.width / visit.print.width, rect.height / visit.print.height)
                val w = scale * visit.print.width
                val h = scale * visit.print.height
                translate((rect.width - w) / 2f, (rect.height - h) / 2f) {
                    scale(w / 240f, h / 300f, Offset.Zero) {
                        mesh.draw(this, visit.print, Offset.Zero, 1f, 0f, t)
                    }
                }
                inset(0f, 0f, size.width - rect.width, size.height - rect.height) {
                    jacketSweep(t)
                }
            }
        }
        drawPath(path, Color.White.copy(.76f), style = Stroke(1.dp.toPx()))
    }
}
