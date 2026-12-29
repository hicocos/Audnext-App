package com.audnext.reader.feature

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import coil.compose.AsyncImage
import com.audnext.reader.R
import com.audnext.reader.artwork.*
import com.audnext.reader.data.SYSTEM_ACCENT
import com.audnext.reader.data.supportedAccent
import com.audnext.reader.domain.Book
import kotlin.math.roundToInt

private val day =
    lightColorScheme(
        primary = Color(0xFF00695C),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFD7F0E5),
        onPrimaryContainer = Color(0xFF003E35),
        secondary = Color(0xFF38796A),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFDDEEE6),
        onSecondaryContainer = Color(0xFF19443B),
        tertiary = Color(0xFFA44922),
        tertiaryContainer = Color(0xFFFFE4CD),
        onTertiaryContainer = Color(0xFF7F3512),
        background = Color(0xFFF9FBF8),
        onBackground = Color(0xFF162D28),
        surface = Color(0xFFF9FBF8),
        onSurface = Color(0xFF162D28),
        surfaceVariant = Color(0xFFE9F0EC),
        onSurfaceVariant = Color(0xFF596D67),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF1F6F2),
        surfaceContainer = Color(0xFFEAF1ED),
        surfaceContainerHigh = Color(0xFFE4EDE8),
        surfaceContainerHighest = Color(0xFFDFE9E4),
        outline = Color(0xFF73867F),
        outlineVariant = Color(0xFFDAE5DF),
        inverseSurface = Color(0xFF183E35),
        inverseOnSurface = Color.White,
        inversePrimary = Color(0xFF8EE2CA),
    )
private val night =
    darkColorScheme(
        primary = Color(0xFF83DCC6),
        onPrimary = Color(0xFF00382F),
        primaryContainer = Color(0xFF164A40),
        onPrimaryContainer = Color(0xFFB8F0DB),
        secondary = Color(0xFFA3D1C4),
        onSecondary = Color(0xFF133931),
        secondaryContainer = Color(0xFF24483F),
        onSecondaryContainer = Color(0xFFCAF3E6),
        tertiary = Color(0xFFFFAE7B),
        tertiaryContainer = Color(0xFF5A331F),
        onTertiaryContainer = Color(0xFFFFDCC7),
        background = Color(0xFF0F1917),
        onBackground = Color(0xFFE5F2EC),
        surface = Color(0xFF0F1917),
        onSurface = Color(0xFFE5F2EC),
        surfaceVariant = Color(0xFF22332F),
        onSurfaceVariant = Color(0xFFA7BEB6),
        surfaceContainerLowest = Color(0xFF14221F),
        surfaceContainerLow = Color(0xFF192A25),
        surfaceContainer = Color(0xFF20312C),
        surfaceContainerHigh = Color(0xFF273D36),
        surfaceContainerHighest = Color(0xFF30463F),
        outline = Color(0xFF92ACA2),
        outlineVariant = Color(0xFF314740),
        inverseSurface = Color(0xFFD6EEE3),
        inverseOnSurface = Color(0xFF0D2B24),
        inversePrimary = Color(0xFF006857),
    )

internal val nightPlayerColors = readingColors(night, "forest", dark = true, black = true, bedtime = true)

// Desktop v0.3 pairs the tide with blue ink and mint glass. Explicit theme
// colours, true black and the warm night player keep their own palettes.
private fun coastalColors(base: ColorScheme, dark: Boolean): ColorScheme =
    if (dark)
        base.copy(
            primary = Color(0xFF6BE5CF),
            onPrimary = Color(0xFF003932),
            primaryContainer = Color(0xFF124D4B),
            onPrimaryContainer = Color(0xFFBCF9EC),
            secondaryContainer = Color(0xFF21465A),
            onSecondaryContainer = Color(0xFFD9F3FF),
            surface = Color(0xFF0B1C2D),
            background = Color(0xFF0B1C2D),
            onSurface = Color(0xFFF0F8FF),
            onBackground = Color(0xFFF0F8FF),
            onSurfaceVariant = Color(0xFFA8C4D6),
            surfaceVariant = Color(0xFF213549),
            surfaceContainerLowest = Color(0xFF102134),
            surfaceContainerLow = Color(0xFF13283A),
            surfaceContainer = Color(0xFF192F43),
            surfaceContainerHigh = Color(0xFF1C364B),
            surfaceContainerHighest = Color(0xFF294459),
            outline = Color(0xFF8CA9BA),
            outlineVariant = Color(0xFF36566C),
        )
    else
        base.copy(
            primary = Color(0xFF007569),
            primaryContainer = Color(0xFFB1F4E5),
            onPrimaryContainer = Color(0xFF00433B),
            secondaryContainer = Color(0xFFDCF3FA),
            onSecondaryContainer = Color(0xFF183D52),
            surface = Color(0xFFF2F9FC),
            background = Color(0xFFF2F9FC),
            onSurface = Color(0xFF112D3C),
            onBackground = Color(0xFF112D3C),
            onSurfaceVariant = Color(0xFF49677B),
            surfaceVariant = Color(0xFFDEEAF0),
            surfaceContainerLow = Color(0xFFEEF7FB),
            surfaceContainer = Color(0xFFE7F2F7),
            surfaceContainerHigh = Color(0xFFDCEBF3),
            surfaceContainerHighest = Color(0xFFCEE1EC),
            outline = Color(0xFF668898),
            outlineVariant = Color(0xFFCADFE9),
        )

val colors: ColorScheme
    @Composable get() = MaterialTheme.colorScheme
val muted: Color
    @Composable get() = colors.onSurfaceVariant
internal val wordmarkColor: Color
    @Composable get() = lerp(colors.primary, muted, .25f)
val indent = 19.dp
val round = RoundedCornerShape(20.dp)

@Composable
fun ReaderTheme(
    mode: String,
    accent: String,
    black: Boolean,
    bedtime: Boolean,
    liquid: Boolean,
    artworkStatusBar: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark =
        bedtime ||
            when (mode) {
                "light" -> false
                "dark" -> true
                else -> isSystemInDarkTheme()
            }
    val view = LocalView.current
    val activity = LocalActivity.current
    SideEffect {
        activity?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark && !artworkStatusBar
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    val base = if (dark) night else day
    val selected = supportedAccent(accent, android.os.Build.VERSION.SDK_INT)
    val context = androidx.compose.ui.platform.LocalContext.current
    val source =
        if (!bedtime && selected == SYSTEM_ACCENT && android.os.Build.VERSION.SDK_INT >= 31) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else base
    val scheme =
        remember(source, dark, selected, black, bedtime, liquid) {
            val baseColors =
                if (liquid && selected == "forest" && !bedtime) coastalColors(source, dark)
                else source
            val palette = readingColors(baseColors, selected, dark, black, bedtime)
            if (liquid && !bedtime)
                palette.copy(
                    onSurfaceVariant =
                        lerp(palette.onSurfaceVariant, palette.onSurface, if (dark) .32f else .44f),
                    primary =
                        if (dark) palette.primary
                        else lerp(palette.primary, palette.onSurface, .15f),
                )
            else palette
        }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun Logo(size: Dp = 35.dp, word: Boolean = true, ink: Color = wordmarkColor) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Image(
            painterResource(R.drawable.brand),
            if (word) null else "Audnext",
            Modifier.size(size),
        )
        if (word)
            Text(
                "Audnext",
                color = ink,
                fontSize = 23.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-.7).sp,
                maxLines = 1,
            )
    }
}

@Composable
internal fun coverSource(book: Book, large: Boolean): Any? {
    val r = reader
    val url =
        remember(book.cover, r.connection, large) {
            book.cover?.let {
                runCatching { r.connection.coverUrl(it.url, large) }.getOrNull()
            }
        }
    return r.offlineCovers[book.itemId]?.takeIf {
        r.local(book.itemId)?.let { row ->
            row.valid() && (book.mediaVersionId == null || row.version == book.mediaVersionId)
        } == true
    } ?: url
}

@Composable
internal fun BookArt(
    book: Book,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    onInk: ((Color) -> Unit)? = null,
    fitJacket: Boolean = false,
    aspect: Float = 1f,
    anchor: JacketAnchor? = null,
) {
    val r = reader
    val source = coverSource(book, large)
    val target =
        LocalJacket.current?.takeIf {
            it.item == book.itemId && it.version == book.mediaVersionId && it.model == source
        }
    val clear = glass.clear
    val fitted = fitJacket && clear
    key(r.connection, book.itemId, book.mediaVersionId, source) {
        var failed by remember { mutableStateOf(false) }
        val carried =
            if (anchor != null)
                LocalJacketTransition.current?.let { rememberVisit(it, book)?.print }
            else null
        var ratio by remember {
            val incoming = carried?.let { it.width.toFloat() / it.height }
            mutableFloatStateOf(incoming?.coerceIn(.25f, 4f) ?: aspect)
        }
        val shelf = aspect != 1f && !fitted
        var print by remember { mutableStateOf<ImageBitmap?>(null) }
        Box(
            modifier
                .then(if (fitted) Modifier.wrapContentSize() else Modifier)
                .aspectRatio(if (fitted) ratio else aspect)
                .jacketFrame(book, print, anchor)
                .glassJacket(large, target, print, shelf)
                .background(colors.surfaceContainerHigh)
        ) {
            if (source == null || failed) {
                if (target != null) LaunchedEffect(target, book.title) { target.fallback(book.title) }
                IllustratedBookTitle(book, Modifier.matchParentSize())
            } else {
                // Share the decoded print between the cover, touch lens and colour sampling.
                val context = androidx.compose.ui.platform.LocalContext.current
                val request =
                    if (onInk == null && target == null && !clear) source
                    else
                        remember(context, source, large, target?.player) {
                            coil.request.ImageRequest.Builder(context)
                                .data(source)
                                .allowHardware(false)
                                .apply {
                                    // Use the tapped row's decoded thumbnail while the larger
                                    // jacket loads. This lookup never starts a second request.
                                    if (
                                        large &&
                                            target?.player == true &&
                                            source is String &&
                                            source.endsWith("/480")
                                    )
                                        placeholderMemoryCacheKey(
                                            source.removeSuffix("/480") + "/240"
                                        )
                                }
                                .build()
                        }
                if (print == null && carried != null && !carried.asAndroidBitmap().isRecycled) {
                    Image(
                        carried,
                        null,
                        Modifier.matchParentSize(),
                        contentScale = if (shelf) ContentScale.Fit else ContentScale.Crop,
                    )
                }
                AsyncImage(
                    model = request,
                    contentDescription = book.title,
                    onError = { failed = true },
                    imageLoader = r.connection.images,
                    onSuccess = { result ->
                        val bitmap =
                            (result.result.drawable as? android.graphics.drawable.BitmapDrawable)
                                ?.bitmap
                        if (bitmap != null && !bitmap.isRecycled) {
                            if (clear && bitmap.config != android.graphics.Bitmap.Config.HARDWARE)
                                print = bitmap.asImageBitmap()
                            if (fitted)
                                ratio = (bitmap.width.toFloat() / bitmap.height).coerceIn(.25f, 4f)
                            onInk?.invoke(coverInk(bitmap))
                            target?.sample(bitmap, if (fitted) ratio else aspect)
                        }
                    },
                    modifier = Modifier.matchParentSize().extendPrint(if (shelf) print else null),
                    contentScale = if (shelf) ContentScale.Fit else ContentScale.Crop,
                )
            }
        }
    }
}

// Keep a fixed grid baseline without clipping lettering on square or unusually
// tall books. Only the empty margins use the outermost texels of this decode.
private fun Modifier.extendPrint(image: ImageBitmap?): Modifier {
    if (image == null) return this
    return drawWithCache {
        val w = size.width.roundToInt()
        val h = size.height.roundToInt()
        val scale = minOf(size.width / image.width, size.height / image.height)
        val x = ((size.width - image.width * scale) / 2).roundToInt()
        val y = ((size.height - image.height * scale) / 2).roundToInt()
        onDrawBehind {
            if (y > 0) {
                val edge = IntSize(image.width, 1)
                val band = IntSize(w, y + 1)
                drawImage(image, srcSize = edge, dstSize = band)
                drawImage(
                    image,
                    IntOffset(0, image.height - 1),
                    edge,
                    IntOffset(0, h - y - 1),
                    band,
                )
            } else if (x > 0) {
                val edge = IntSize(1, image.height)
                val band = IntSize(x + 1, h)
                drawImage(image, srcSize = edge, dstSize = band)
                drawImage(image, IntOffset(image.width - 1, 0), edge, IntOffset(w - x - 1, 0), band)
            }
        }
    }
}

@Composable
private fun IllustratedBookTitle(book: Book, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val seed = remember(book.title) { illustrationSeed(book.title) }
        IllustratedCover(seed, Modifier.matchParentSize())
        val chars = book.title.codePointCount(0, book.title.length)
        val scale =
            when {
                chars <= 5 -> 6.3f
                chars <= 12 -> 7.7f
                else -> 10f
            }
        // This lettering is drawn on the illustration. The title beside it follows system text
        // size.
        val font = with(LocalDensity.current) { (maxWidth / scale).coerceIn(7.dp, 36.dp).toSp() }
        Text(
            book.title,
            color = titleInk(seed),
            textAlign = TextAlign.Center,
            modifier =
                Modifier.fillMaxWidth()
                    .padding(horizontal = maxWidth * .065f, vertical = maxWidth * .075f),
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            fontSize = font,
            lineHeight = font * 1.18f,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
