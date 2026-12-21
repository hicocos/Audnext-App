package com.audnext.reader.feature

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*

private const val digits = 6

// The server accepts six ASCII digits. Normalise pasted digits before applying the length cap.
internal fun emailDigits(raw: String): String = buildString {
    for (c in raw) {
        val digit = c.digitToIntOrNull() ?: continue
        append(digit)
        if (length == digits) break
    }
}

internal fun editEmailCode(previous: TextFieldValue, next: TextFieldValue): TextFieldValue {
    // Pasting a whole code replaces any partial entry, even when pasted at its end.
    val insertion = next.selection.end - previous.selection.min
    if (insertion >= digits && previous.selection.min <= next.text.length) {
        val pasted = emailDigits(next.text.substring(previous.selection.min, next.selection.end))
        if (pasted.length == digits) return TextFieldValue(pasted, TextRange(digits))
    }
    if (
        previous.text.length == digits &&
            previous.selection.collapsed &&
            next.text.length > digits &&
            insertion == 1
    )
        return previous
    val text = emailDigits(next.text)
    if (text == next.text) return next
    fun cursor(position: Int) = emailDigits(next.text.take(position)).length
    return TextFieldValue(text, TextRange(cursor(next.selection.start), cursor(next.selection.end)))
}

/** One real editor retains native paste, cursor selection, IME and TalkBack behaviour. */
@Composable
internal fun EmailCode(value: String, enabled: Boolean, change: (String) -> Unit) {
    val label = "6 位邮箱验证码"
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val active = if (field.text == value) field else TextFieldValue(value, TextRange(value.length))
    SideEffect { if (active != field) field = active }
    var focused by remember { mutableStateOf(false) }
    var pasteStart by remember { mutableIntStateOf(digits) }
    val motion = glass.animate
    Column(Modifier.padding(vertical = 7.dp)) {
        Text(
            label,
            color = if (focused) colors.primary else muted,
            fontSize = 14.sp,
            modifier = Modifier.clearAndSetSemantics {}.padding(bottom = 7.dp),
        )
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            BoxWithConstraints(Modifier.widthIn(max = 360.dp).fillMaxWidth()) {
                val spacing = with(LocalDensity.current) { (maxWidth / digits).toSp() }
                val font = minOf(22f, spacing.value * .76f).sp
                val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = font)
                val glyph = rememberTextMeasurer().measure("0", style).size.width
                val gap = with(LocalDensity.current) { (spacing.value - glyph.toSp().value).sp }
                BasicTextField(
                    value = active,
                    onValueChange = { proposed ->
                        val edit = editEmailCode(active, proposed)
                        field = edit
                        if (edit.text != value) {
                            pasteStart =
                                if (edit.text.length > value.length + 1) active.selection.min
                                else digits
                            change(edit.text)
                        }
                    },
                    modifier =
                        Modifier.fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused }
                            .semantics {
                                contentDescription = label
                                contentType = ContentType.SmsOtpCode
                                password()
                            },
                    enabled = enabled,
                    singleLine = true,
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            autoCorrectEnabled = false,
                        ),
                    textStyle = style.copy(color = Color.Transparent, letterSpacing = gap),
                    cursorBrush = SolidColor(Color.Transparent),
                    decorationBox = { editor ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
                                repeat(digits) { index ->
                                    val selected =
                                        if (active.selection.collapsed)
                                            active.selection.start.coerceAtMost(digits - 1) == index
                                        else
                                            index in active.selection.min until active.selection.max
                                    CodeDigit(
                                        value.getOrNull(index),
                                        enabled && focused && selected,
                                        motion,
                                        Modifier.weight(1f).padding(horizontal = 2.dp),
                                        font,
                                        (index - pasteStart).coerceAtLeast(0) * 22L,
                                    )
                                }
                            }
                            Box(Modifier.graphicsLayer { alpha = 0f }) { editor() }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun CodeDigit(
    digit: Char?,
    focus: Boolean,
    motion: Boolean,
    modifier: Modifier,
    font: TextUnit,
    delayMs: Long,
) {
    val shape = RoundedCornerShape(12.dp)
    val stroke by
        animateColorAsState(
            if (focus) colors.primary
            else if (digit != null) colors.primary.copy(alpha = .48f) else colors.outlineVariant,
            if (motion) tween(125) else snap(),
            label = "验证码焦点",
        )
    val appear = remember { Animatable(1f) }
    LaunchedEffect(digit, motion) {
        if (motion && digit != null) {
            appear.snapTo(0f)
            if (delayMs > 0L) kotlinx.coroutines.delay(delayMs)
            appear.animateTo(1f, spring(.88f, 570f))
        } else appear.snapTo(1f)
    }
    Box(
        modifier
            .heightIn(min = 50.dp)
            .background(if (focus) colors.primaryContainer else colors.surfaceContainerLow, shape)
            .border(if (focus) 2.dp else 1.dp, stroke, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (focus && digit == null) Box(Modifier.size(2.dp, 19.dp).background(colors.primary))
        Text(
            digit?.toString().orEmpty(),
            Modifier.graphicsLayer {
                val shown = appear.value
                alpha = .35f + .65f * shown
                scaleX = .78f + .22f * shown
                scaleY = scaleX
                translationY = (1f - shown) * 6.dp.toPx()
            },
            color = if (focus) colors.onPrimaryContainer else colors.onSurface,
            fontWeight = FontWeight.SemiBold,
            fontSize = font,
        )
    }
}
