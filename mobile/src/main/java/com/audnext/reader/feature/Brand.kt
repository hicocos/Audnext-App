package com.audnext.reader.feature

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.audnext.reader.domain.Book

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
    val context = androidx.compose.ui.platform.LocalContext.current
    val source =
        if (!bedtime && accent == "wallpaper" && android.os.Build.VERSION.SDK_INT >= 31) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else base
    val scheme =
        remember(source, dark, accent, black, bedtime, liquid) {
            val palette = readingColors(source, accent, dark, black, bedtime)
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
fun Logo(size: Dp = 35.dp, word: Boolean = true) {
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
                color = wordmarkColor,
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
fun BookArt(
    book: Book,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    onInk: ((Color) -> Unit)? = null,
) {
    val r = reader
    val source = coverSource(book, large)
    var failed by remember(r.connection, source) { mutableStateOf(false) }
    Box(
        modifier.aspectRatio(1f)
            .clip(RoundedCornerShape(if (large) 21.dp else 11.dp))
            .background(colors.surfaceContainerHigh)
    ) {
        // The illustrated cover includes text measurement and many paths. Only build it
        // when the book actually needs a fallback.
        if (source == null || failed) {
            IllustratedBookTitle(book, Modifier.matchParentSize())
        } else {
            // Only the two backgrounds that sample the thumbnail need CPU-readable pixels.
            val context = androidx.compose.ui.platform.LocalContext.current
            val request =
                if (onInk == null) source
                else
                    remember(context, source) {
                        coil.request.ImageRequest.Builder(context)
                            .data(source)
                            .allowHardware(false)
                            .build()
                    }
            AsyncImage(
                model = request,
                contentDescription = book.title,
                onError = { failed = true },
                imageLoader = r.connection.images,
                onSuccess = { result ->
                    if (onInk != null) {
                        (result.result.drawable as? android.graphics.drawable.BitmapDrawable)
                            ?.bitmap
                            ?.let {
                                onInk(coverInk(it))
                            }
                    }
                },
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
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
