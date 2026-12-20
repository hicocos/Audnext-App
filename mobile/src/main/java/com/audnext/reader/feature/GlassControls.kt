package com.audnext.reader.feature

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.*
import com.audnext.reader.R

/** Keep Material click handling, keyboard focus, interaction source and disabled semantics. */
@Composable
internal fun ReaderButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val liquid = glass.enabled
    val tint = if (enabled) colors.primary else colors.surfaceContainerHigh.copy(alpha = .78f)
    val ink = if (enabled) colors.onPrimary else colors.onSurface.copy(alpha = .57f)
    val buttonColors =
        if (liquid)
            ButtonDefaults.buttonColors(
                containerColor = Color.Transparent,
                contentColor = ink,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = ink,
            )
        else ButtonDefaults.buttonColors()
    Button(
        onClick = onClick,
        modifier = modifier.liquid(GlassKind.Tinted, tint = tint, reactive = enabled),
        enabled = enabled,
        colors = buttonColors,
        contentPadding = contentPadding,
        content = content,
    )
}

@Composable
internal fun SiteField(
    value: String,
    update: (String) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    label: String,
    leadingIcon: @Composable () -> Unit,
    trailingIcon: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    placeholder: (@Composable () -> Unit)? = null,
) {
    if (!glass.enabled) {
        OutlinedTextField(
            value,
            update,
            modifier,
            enabled = enabled,
            label = { Text(label) },
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            placeholder = placeholder,
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
        )
        return
    }
    val focusSource = remember {
        androidx.compose.foundation.interaction.MutableInteractionSource()
    }
    val focused by focusSource.collectIsFocusedAsState()
    val shape = CircleShape
    OutlinedTextField(
        value,
        update,
        modifier.heightIn(min = 58.dp).liquid(GlassKind.Field, reactive = enabled).semantics {
            contentDescription = label
        },
        enabled = enabled,
        placeholder = {
            if (focused && placeholder != null) placeholder() else Text(label)
        },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        singleLine = true,
        shape = shape,
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.primary.copy(alpha = .52f),
                unfocusedBorderColor = Color.Transparent,
                disabledBorderColor = Color.Transparent,
                focusedLeadingIconColor = colors.primary,
                unfocusedLeadingIconColor = colors.primary,
                focusedPlaceholderColor = muted,
                unfocusedPlaceholderColor = muted,
            ),
        interactionSource = focusSource,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
    )
}

@Composable
internal fun GlassMark(size: Dp) {
    val night = glass.dark
    val movement = glass.motion
    val arrival = remember { Animatable(if (movement) 0f else 1f) }
    LaunchedEffect(movement) {
        if (movement) arrival.animateTo(1f, tween(750, easing = FastOutSlowInEasing))
        else arrival.snapTo(1f)
    }
    Box(
        Modifier.size(size)
            .graphicsLayer {
                scaleX = .93f + .07f * arrival.value
                scaleY = scaleX
                translationY = (1f - arrival.value) * 8.dp.toPx()
            }
            .liquid(GlassKind.Orb, radius = size * .315f, reactive = true)
            .drawWithContent {
                drawContent()
                val t = arrival.value
                if (t > 0f && t < 1f) {
                    val start = (2.3f * t - .72f) * this.size.width
                    drawRect(
                        Brush.linearGradient(
                            listOf(Color.Transparent, Color.White.copy(.26f), Color.Transparent),
                            Offset(start, 0f),
                            Offset(start + this.size.width * .47f, this.size.height * .18f),
                        )
                    )
                }
            }
            .padding(size * .071f)
            .clip(RoundedCornerShape(size * .255f))
            .background(
                Brush.linearGradient(
                    if (night) listOf(Color(0xFF37CCC1), Color(0xFF007667), Color(0xFF034553))
                    else listOf(Color(0xFF37BFB1), Color(0xFF008775), Color(0xFF005061))
                )
            )
            .border(
                1.dp,
                Brush.linearGradient(listOf(Color.White.copy(.6f), Color.White.copy(.1f))),
                RoundedCornerShape(size * .255f),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.matchParentSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(.17f), Color.Transparent, Color(0x21003535))
                    )
                )
        )
        Image(painterResource(R.drawable.brand), null, Modifier.fillMaxSize(.79f))
    }
}
