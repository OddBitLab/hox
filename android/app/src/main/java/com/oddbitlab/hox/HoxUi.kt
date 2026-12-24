package com.oddbitlab.hox

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared 8 dp spacing scale, corner radii and Material 3 controls used across setup and settings. */
internal object HoxSpace {
    val xs = 4.dp
    val sm = 8.dp
    val md = 16.dp
    val lg = 24.dp
}

internal object HoxRadius {
    val sm = 8.dp
    val md = 12.dp
    val button = 14.dp
    val card = 16.dp
    val hero = 28.dp
}

/** Full-width filled accent button with a centered label that wraps cleanly at large font sizes. */
@Composable
internal fun HoxPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    @DrawableRes leadingIcon: Int? = null,
) {
    val accent = colorResource(R.color.ink)
    val onAccent = colorResource(R.color.page)
    val disabledBg = colorResource(R.color.sheet)
    val disabledFg = colorResource(R.color.quiet)
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(HoxRadius.button),
        colors = ButtonDefaults.buttonColors(
            containerColor = accent,
            contentColor = onAccent,
            disabledContainerColor = disabledBg,
            disabledContentColor = disabledFg,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
    ) {
        if (leadingIcon != null) {
            Image(
                painterResource(leadingIcon),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                colorFilter = ColorFilter.tint(if (enabled) onAccent else disabledFg),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            fontFamily = inter,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = if (enabled) onAccent else disabledFg,
        )
    }
}

/** Centered secondary text button (Skip / Not now / Cancel). */
@Composable
internal fun HoxTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    val fg = colorResource(if (accent) R.color.ink else R.color.quiet)
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        shape = RoundedCornerShape(HoxRadius.md),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            fontFamily = inter,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            color = fg,
        )
    }
}

/** Consistent Material 3 switch styled with Hox's accent and surface tokens. */
@Composable
internal fun HoxSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val accent = colorResource(R.color.ink)
    val onAccent = colorResource(R.color.page)
    val modifierTrack = colorResource(R.color.modifier)
    val rule = colorResource(R.color.rule)
    val quiet = colorResource(R.color.quiet)
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = onAccent,
            checkedTrackColor = accent,
            checkedBorderColor = accent,
            uncheckedThumbColor = quiet,
            uncheckedTrackColor = modifierTrack,
            uncheckedBorderColor = rule,
            disabledCheckedTrackColor = accent.copy(alpha = 0.4f),
            disabledUncheckedTrackColor = modifierTrack.copy(alpha = 0.5f),
            disabledUncheckedThumbColor = quiet.copy(alpha = 0.6f),
        ),
    )
}
