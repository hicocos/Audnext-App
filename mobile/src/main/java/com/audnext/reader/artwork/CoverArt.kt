package com.audnext.reader.artwork

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import kotlin.math.*
import kotlin.random.Random

/** Stable local illustrations for titles without an original image. */
internal fun illustrationSeed(title: String): Int {
    val raw = title.hashCode()
    val base = raw xor (raw ushr 16)
    val kind =
        when {
            listOf("宇宙", "星", "太空", "银河", "星球", "行星", "space", "cosmos").any { title.contains(it, true) } -> 11
            listOf("雨", "湿", "伞", "rain").any { title.contains(it, true) } -> 14
            listOf("林", "树", "山谷", "森林", "forest").any { title.contains(it, true) } -> 12
            listOf("信", "邮", "寄", "letter").any { title.contains(it, true) } -> 6
            listOf("夜", "岛", "灯塔", "night").any { title.contains(it, true) } -> 7
            listOf("草", "麦", "叶", "花").any { title.contains(it) } -> if (raw % 2 == 0) 1 else 0
            listOf("云", "风", "山", "雪").any { title.contains(it) } -> 3
            else -> return base
        }
    return (base / 15).coerceIn(-143165575, 143165575) * 15 + kind
}

internal fun titleInk(seed: Int) =
    when (Math.floorMod(seed, 15)) {
        0,
        2,
        5,
        7,
        11,
        13 -> Color(0xFFFFF4D6)
        4,
        9 -> Color(0xFF672C23)
        else -> Color(0xFF10392F)
    }

private val ivory = Color(0xFFFFEAC6)

private fun DrawScope.polygon(color: Color, vararg values: Int) {
    val shape = Path()
    shape.moveTo(values[0].toFloat(), values[1].toFloat())
    for (i in 2 until values.size step 2) shape.lineTo(values[i].toFloat(), values[i + 1].toFloat())
    shape.close()
    drawPath(shape, color)
}

private fun DrawScope.sky(top: Color, bottom: Color) {
    drawRect(Brush.verticalGradient(listOf(top, bottom), endY = 200f), size = Size(200f, 200f))
}

private fun DrawScope.band(color: Color, top: Int, left: Int = 0, width: Int = 200, height: Int = 200 - top) {
    drawRect(color, Offset(left.toFloat(), top.toFloat()), Size(width.toFloat(), height.toFloat()))
}

private fun DrawScope.ocean(seed: Int, night: Boolean) {
    val random = Random(seed)
    val ink = if (night) Color(0xFF071932) else Color(0xFF0C515C)
    sky(
        if (night) Color(0xFF06142F) else Color(0xFFBCE6E5),
        if (night) Color(0xFF24507B) else Color(0xFFF6EDD1),
    )
    if (night) {
        repeat(64) {
            val star = Offset(random.nextFloat() * 200f, 66f + random.nextFloat() * 60f)
            drawCircle(ivory.copy(alpha = random.nextFloat()), .45f + random.nextFloat() * .62f, star)
        }
        drawCircle(ivory, 15f, Offset(150f, 84f))
        drawCircle(Color(0xFF152D51), 14.5f, Offset(143f, 79f))
    } else {
        drawCircle(Color(0xFFFFCA70), 21f, Offset(59f, 92f))
        polygon(Color(0xFF6DADAC), 0, 109, 17, 96, 30, 101, 37, 98, 70, 128, 0, 130)
        polygon(Color(0xFF34787B), 104, 132, 147, 107, 162, 113, 200, 91, 200, 145)
    }
    for (row in 0..5) {
        val y = 120f + row * 14f
        val wave =
            Path().apply {
                moveTo(-1f, y)
                cubicTo(34f, y - 23f, 118f, y + 19f, 201f, y - 4f)
                lineTo(201f, 206f)
                lineTo(-1f, 206f)
                close()
            }
        val tint = lerp(if (night) Color(0xFF325784) else Color(0xFF59BFC4), ink, row / 5f)
        drawPath(wave, tint)
    }
    repeat(42) {
        val start = Offset(random.nextFloat() * 200f, 123f + random.nextFloat() * 75f)
        drawLine(ivory.copy(alpha = .46f), start, start + Offset(random.nextFloat() * 20f, 0f), .7f)
    }
    if (night) {
        polygon(ivory.copy(alpha = .35f), 54, 101, 210, 83, 210, 123, 54, 105)
        polygon(ivory, 44, 105, 55, 105, 62, 153, 38, 153)
        polygon(Color(0xFFE56536), 42, 120, 57, 120, 59, 131, 41, 131)
        band(Color(0xFFE4552A), 104, 39, 21, 4)
        band(Color(0xFFFFD37E), 96, 44, 11, 8)
        polygon(Color(0xFFF18042), 38, 96, 50, 86, 61, 96)
        polygon(ink, 0, 151, 27, 143, 63, 149, 90, 161, 144, 179, 200, 193, 200, 200, 0, 200)
    } else {
        rotate(-11f, Offset(107f, 151f)) {
            band(ivory, 135, 70, 76, 45)
            polygon(Color(0xFFF0CF9E), 70, 180, 108, 151, 146, 180)
            polygon(Color(0xFFFFF9E9), 70, 135, 108, 163, 146, 135)
            drawCircle(Color(0xFFD05F3A), 5f, Offset(108f, 160f))
        }
    }
}

private fun DrawScope.pavilion(night: Boolean) {
    val roof = if (night) Color(0xFF221E30) else Color(0xFF6A2C24)
    sky(if (night) Color(0xFF202841) else Color(0xFFA43523), if (night) Color(0xFF975062) else Color(0xFFE1713C))
    drawCircle(if (night) Color(0xFFFFE7B0) else Color(0xFFF7AF5B), 53f, Offset(100f, 127f))
    listOf(0, 1, 2).forEach { level ->
        val y = 87 + level * 28
        val span = 32 + level * 15
        polygon(roof, 100 - span, y + 9, 100 + span, y + 9, 100 + span, y + 35, 100 - span, y + 35)
        for (x in (100 - span + 5)..(100 + span - 4) step 9) {
            band(ivory, y + 9, x, 4, 15)
        }
        val reach = span + 28f
        val tile =
            Path().apply {
                moveTo(100f, y - 8f)
                quadraticTo(100 + reach * .7f, y + 15f, 100 + reach, y + 2f)
                quadraticTo(100 + reach * .90f, y + 15f, 100f, y + 11f)
                quadraticTo(100 - reach * .90f, y + 15f, 100 - reach, y + 2f)
                quadraticTo(100 - reach * .70f, y + 15f, 100f, y - 8f)
                close()
            }
        drawPath(tile, roof)
        drawPath(tile, ivory.copy(alpha = .85f), style = Stroke(1.45f))
    }
    band(roof, 170, 0, 200, 30)
    band(ivory, 167, 16, 168, 2)
    band(Color(0xFFDA7839), 171, 19, 162, 2)
    drawCircle(ivory, 10f, Offset(100f, 190f))
    band(ivory, 190, 90, 20)
    band(roof, 68, 99, 2, 14)
    drawCircle(roof, 3f, Offset(100f, 71f))
}

private fun DrawScope.leaves(seed: Int, pale: Boolean) {
    val green = if (pale) Color(0xFF35544B) else Color(0xFFDFEAAC)
    val warm = if (pale) Color(0xFFBC6339) else Color(0xFFFFCC74)
    sky(if (pale) Color(0xFFF1EDDA) else Color(0xFF133D33), if (pale) Color(0xFFCFDABF) else Color(0xFF35542D))
    val random = Random(seed)
    for (i in 0..9) {
        val x = i * 25f - 9f
        val length = 62f + random.nextFloat() * 74f
        rotate((random.nextFloat() - .5f) * 57f, Offset(x, 205f)) {
            val tint = lerp(green, warm, random.nextFloat() * .6f)
            val top = 206f - length
            drawLine(tint, Offset(x, 205f), Offset(x, top), 1.2f)
            for (j in 1..6) {
                val sign = if (j % 2 == 1) -1f else 1f
                val y = top + j * length * .14f
                val leaf =
                    Path().apply {
                        moveTo(x, y)
                        quadraticTo(x + sign * 5, y - 17, x + sign * 22, y - 18)
                        quadraticTo(x + sign * 16, y - 1, x, y)
                    }
                drawPath(leaf, tint.copy(alpha = if (i % 2 == 0) .82f else .62f))
            }
            if (i % 4 == 0) drawCircle(warm, 4f, Offset(x, top))
        }
    }
}

private fun DrawScope.city(seed: Int) {
    sky(Color(0xFFFFE4B7), Color(0xFFF5AB63))
    val random = Random(seed)
    drawCircle(Color(0xFFEF743A), 28f, Offset(104f, 109f))
    for (level in 0..2) {
        val tint = listOf(Color(0xFFD78751), Color(0xFFA85335), Color(0xFF6D3629))[level]
        for (i in -1..8) {
            val x = (i * 26 + level * 12)
            val top = 109 + level * 22 - random.nextInt(29)
            band(tint, top, x, 24)
            polygon(tint, x - 5, top, x + 13, top - 13, x + 30, top)
            for (window in 0..1) band(ivory.copy(alpha = .75f), top + 7, x + window * 10 + 4, 5, 8)
        }
    }
    polygon(Color(0xFFDA8E5F), 0, 180, 127, 174, 200, 186, 200, 200, 0, 200)
    val wire =
        Path().apply {
            moveTo(0f, 62f)
            quadraticTo(90f, 112f, 200f, 66f)
        }
    drawPath(wire, Color(0xFF6D3629), style = Stroke(1.6f))
    for (i in 1..5) {
        val x = i * 33f
        val y = 65f + (x / 200f) * (1 - x / 200f) * 95f
        drawOval(Color(0xFFE34D2D), Offset(x - 5f, y), Size(10f, 14f))
    }
}

private data class Palette(val sky: Color, val near: Color, val ridge: Color, val sun: Color)

private val palettes =
    listOf(
        Palette(Color(0xFFFBF1D9), Color(0xFF123E34), Color(0xFF4A9180), Color(0xFFEF7941)),
        Palette(Color(0xFFDFE9F1), Color(0xFF122D45), Color(0xFF50799B), Color(0xFFDF834A)),
        Palette(Color(0xFFFFE7CE), Color(0xFF702F22), Color(0xFFB96343), Color(0xFFE69832)),
        Palette(Color(0xFFDAF1EC), Color(0xFF0F424D), Color(0xFF3F8994), Color(0xFFE7943A)),
        Palette(Color(0xFFE7EACA), Color(0xFF28402B), Color(0xFF758F56), Color(0xFFDA732C)),
        Palette(Color(0xFFEEE4E8), Color(0xFF472B45), Color(0xFF956483), Color(0xFFDD7559)),
    )

/** A local fallback for server records without cover art. */
internal fun DrawScope.drawHills(seed: Int) {
    val palette = palettes[if (Math.floorMod(seed, 11) == 10) 0 else abs(seed % palettes.size)]
    val w = size.width
    val h = size.height
    val rand = Random(seed)
    drawRect(Brush.verticalGradient(listOf(palette.sky, lerp(palette.sky, palette.ridge, .22f))))
    val sun = Offset(.70f * w, h * .44f)
    drawCircle(palette.sun, minOf(w, h) * .098f, sun)
    fun land(color: Color, top: Float, bottom: Float, dip: Float) {
        val path = Path()
        path.moveTo(0f, h * bottom)
        for (i in 0..30) {
            val x = i / 30f
            val y = top + (.48f - abs(x - dip)) * .5f + rand.nextFloat() * .058f
            path.lineTo(w * x, y.coerceAtMost(bottom) * h)
        }
        path.lineTo(w, h * bottom)
        path.close()
        drawPath(path, color)
    }
    land(lerp(palette.ridge, palette.sky, .48f), .38f, .71f, .42f)
    land(palette.ridge, .47f, .73f, .61f)
    land(lerp(palette.ridge, palette.near, .48f), .56f, .76f, .5f)
    drawRect(
        Brush.verticalGradient(listOf(palette.sky, palette.ridge), h * .76f, h),
        Offset(0f, .76f * h),
        androidx.compose.ui.geometry.Size(w, .24f * h),
    )
    for (i in 0 until 24) {
        val x = w * rand.nextFloat()
        val y = h * (.77f + rand.nextFloat() * .21f)
        drawLine(palette.sky.copy(alpha = .52f), Offset(x, y), Offset(x + w * .09f, y), h * .004f)
    }
    land(palette.near, .713f, 1f, .56f)
    val sail =
        Path().apply {
            moveTo(.53f * w, .64f * h)
            lineTo(.53f * w, .81f * h)
            lineTo(.46f * w, .81f * h)
            close()
        }
    drawPath(sail, Color(0xFFFFF7E1))
    drawLine(palette.near, Offset(w * .45f, h * .826f), Offset(w * .58f, h * .826f), h * .015f, StrokeCap.Round)
    for (i in 0..1) {
        val x = (.29f + .09f * i) * w
        val y = (.42f - .034f * i) * h
        drawPath(
            Path().apply {
                moveTo(x - w * .035f, y)
                quadraticTo(x, y, x, y + h * .02f)
                quadraticTo(x, y, x + w * .035f, y - h * .005f)
            },
            palette.near,
            style = Stroke(h * .006f),
        )
    }
}

@Composable
internal fun IllustratedCover(seed: Int, modifier: Modifier) {
    Canvas(modifier) { drawIllustration(seed) }
}

internal fun DrawScope.drawIllustration(seed: Int) {
    val kind = Math.floorMod(seed, 15)
    if (kind in setOf(3, 8, 10)) {
        drawHills(seed)
    } else {
        scale(size.width / 200f, size.height / 200f, pivot = Offset.Zero) {
            when (kind) {
                0,
                1 -> leaves(seed, kind == 1)
                2,
                5 -> pavilion(kind == 2)
                6,
                7 -> ocean(seed, kind == 7)
                11 -> rings(seed)
                12,
                13 -> grove(seed, kind == 13)
                14 -> umbrella(seed)
                else -> city(seed)
            }
        }
    }
}

// Compose the illustration inside a 200-by-200 artboard. The top third stays free for the title.
private fun DrawScope.rings(seed: Int) {
    sky(Color(0xFF151332), Color(0xFF645B95))
    val random = Random(seed)
    repeat(80) {
        val p = Offset(random.nextFloat() * 204f, 61f + random.nextFloat() * 140f)
        drawCircle(ivory.copy(alpha = .35f + random.nextFloat() * .6f), random.nextFloat() * .85f + .35f, p)
    }
    val center = Offset(104f, 133f)
    rotate(-18f, center) {
        val edge = Color(0xFFFFC579)
        val ring = Offset(8f, 115f)
        drawOval(ivory, ring, Size(192f, 36f), style = Stroke(.8f))
        drawCircle(
            Brush.linearGradient(
                listOf(Color(0xFFFFCE98), Color(0xFFF58858), Color(0xFFA2445C)),
                Offset(100f, 90f),
                Offset(89f, 176f),
            ),
            44f,
            center,
        )
        drawArc(
            Color(0xFF9D485A).copy(alpha = .36f),
            21f,
            138f,
            false,
            Offset(60f, 92f),
            Size(88f, 40f),
            style = Stroke(6f),
        )
        drawArc(edge, 0f, 180f, false, ring, Size(192f, 36f), style = Stroke(3.5f))
        drawArc(ivory, 0f, 180f, false, Offset(16f, 120f), Size(176f, 26f), style = Stroke(1.4f))
        drawCircle(ivory, 7f, Offset(29f, 91f))
        drawCircle(Color(0xFFF89175), 5f, Offset(169f, 183f))
    }
    val gleam =
        Path().apply {
            moveTo(146f, 65f)
            lineTo(149f, 73f)
            lineTo(156f, 76f)
            lineTo(149f, 78f)
            lineTo(146f, 86f)
            lineTo(144f, 78f)
            lineTo(136f, 76f)
            lineTo(144f, 73f)
            close()
        }
    drawPath(gleam, ivory)
}

private fun DrawScope.grove(seed: Int, twilight: Boolean) {
    val random = Random(seed)
    val near = if (twilight) Color(0xFF13283C) else Color(0xFF103E35)
    val far = if (twilight) Color(0xFF9F82A4) else Color(0xFF93BBA3)
    sky(if (twilight) Color(0xFF292D51) else Color(0xFFCEF0DA), if (twilight) Color(0xFFFD9E7F) else Color(0xFFFFEEB5))
    drawCircle(if (twilight) ivory else Color(0xFFEF9155), 24f, Offset(96f, 103f))
    fun pine(x: Int, base: Int, h: Int, ink: Color) {
        band(ink, base - h, x - 1, 2, h)
        for (k in 0..3) {
            val y = base - h + k * h / 6
            val w = h * (k + 3) / 24
            polygon(ink, x - w, y + h / 3, x, y, x + w, y + h / 3, x, y + h / 4)
        }
    }
    for (layer in 0..3) {
        val tint = lerp(far, near, layer / 3f)
        val y = 120 + layer * 22
        val step = 12 + layer * 6
        for (x in -6..221 step step) {
            val base = y + (13f * sin(x * .036f + layer * 2.01f)).toInt()
            val h = random.nextInt(18, 41) + if (layer == 3) (abs(100 - x) * .69f).toInt() else 0
            band(tint, base - 4, x, step + 1)
            pine(x, base + 4, h, tint)
        }
    }
    repeat(14) {
        val dot = Offset(random.nextFloat() * 175f + 12f, 143f + random.nextFloat() * 45f)
        drawCircle(Color(0xFFFFD984).copy(alpha = .2f), 3f, dot)
        drawCircle(ivory, .94f, dot)
    }
}

private fun DrawScope.umbrella(seed: Int) {
    val random = Random(seed)
    sky(Color(0xFFD5E4E9), Color(0xFF748CAF))
    for (i in 0..10) {
        val x = i * 20
        val y = 80 + random.nextInt(46)
        band(Color(0xFF5F7B94).copy(alpha = .5f), y, x, 21, 163 - y)
        for (k in 0..3) band(ivory.copy(alpha = .6f), y + 6 + k * 10, x + 4, 9, 3)
    }
    band(Color(0xFF4B647E), 154)
    repeat(43) {
        val drop = Offset(random.nextFloat() * 204f, 65f + random.nextFloat() * 105f)
        drawLine(Color.White.copy(alpha = .48f), drop, drop + Offset(-4f, 9f), .7f)
    }
    repeat(17) {
        val offset = Offset(random.nextFloat() * 205f - 15, 159f + random.nextFloat() * 40f)
        drawLine(ivory.copy(alpha = .6f), offset, offset + Offset(random.nextFloat() * 27f, 0f), .8f)
    }
    rotate(12f, Offset(100f, 132f)) {
        val dark = Color(0xFF18344A)
        drawLine(dark, Offset(100f, 81f), Offset(100f, 164f), 3.8f)
        drawArc(dark, 0f, 180f, false, Offset(84f, 156f), Size(16f, 16f), style = Stroke(4f))
        val top =
            Path().apply {
                moveTo(27f, 135f)
                cubicTo(53f, 70f, 147f, 70f, 173f, 135f)
                quadraticTo(150f, 124f, 137f, 134f)
                quadraticTo(100f, 121f, 63f, 134f)
                quadraticTo(48f, 125f, 27f, 135f)
                close()
            }
        drawPath(top, Color(0xFFB83236))
        val stripe =
            Path().apply {
                moveTo(63f, 134f)
                quadraticTo(80f, 40f, 137f, 134f)
                quadraticTo(101f, 122f, 63f, 134f)
            }
        drawPath(stripe, Color(0xFFF66446))
    }
}
