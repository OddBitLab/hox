package com.oddbitlab.hox

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oddbitlab.hox.speech.Spoken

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

/** Tonal secondary button with a centered label (used for card actions, checklist items and secondary CTAs). */
@Composable
internal fun HoxTonalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val bg = colorResource(R.color.sheet)
    val fg = colorResource(R.color.ink)
    val disabledBg = colorResource(R.color.sheet)
    val disabledFg = colorResource(R.color.quiet)
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = if (compact) 40.dp else 48.dp),
        shape = RoundedCornerShape(HoxRadius.md),
        colors = ButtonDefaults.buttonColors(
            containerColor = bg,
            contentColor = fg,
            disabledContainerColor = disabledBg,
            disabledContentColor = disabledFg,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        contentPadding = if (compact) PaddingValues(horizontal = 14.dp, vertical = 8.dp)
        else PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    ) {
        Text(
            text = text,
            fontFamily = inter,
            fontSize = if (compact) 14.sp else 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = if (enabled) fg else disabledFg,
        )
    }
}

/** Quiet outlined button with a centered label. */
@Composable
internal fun HoxOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val ink = colorResource(R.color.ink)
    val quiet = colorResource(R.color.quiet)
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(HoxRadius.button),
        border = BorderStroke(1.dp, colorResource(R.color.rule)),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = ink,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = quiet,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = text,
            fontFamily = inter,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = if (enabled) ink else quiet,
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
    val offThumb = colorResource(R.color.clipboard_toggle_off_thumb)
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
            uncheckedThumbColor = offThumb,
            uncheckedTrackColor = modifierTrack,
            uncheckedBorderColor = rule,
            disabledCheckedTrackColor = accent.copy(alpha = 0.4f),
            disabledUncheckedTrackColor = modifierTrack.copy(alpha = 0.5f),
            disabledUncheckedThumbColor = quiet.copy(alpha = 0.6f),
        ),
    )
}

/** Leading rounded icon tile for settings rows and setup cards. */
@Composable
internal fun LeadingIconBadge(
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    tinted: Boolean = false,
) {
    val bg = colorResource(if (tinted) R.color.sheet else R.color.page)
    val fg = colorResource(if (tinted) R.color.ink else R.color.ink)
    Box(
        modifier = modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            colorFilter = ColorFilter.tint(fg),
        )
    }
}

/** Animated accent check circle used when a setup step or checklist item completes. */
@Composable
internal fun AnimatedCheckBadge(
    visible: Boolean,
    size: Dp = 28.dp,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = scaleIn(tween(240)) + fadeIn(tween(200)),
        exit = scaleOut(tween(180)) + fadeOut(tween(150)),
    ) {
        Box(
            modifier = Modifier.size(size).clip(CircleShape).background(colorResource(R.color.ink)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                modifier = Modifier.size(size * 0.58f),
                colorFilter = ColorFilter.tint(colorResource(R.color.page)),
            )
        }
    }
}

/** Miniature top-letter-row keycap preview for keyboard layout cards in setup and Settings. */
@Composable
internal fun LayoutTopRowPreview(
    spoken: Spoken,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val keys = setupLayoutTopRow(spoken)
    val capBg = colorResource(if (selected) R.color.menu else R.color.key)
    val capBorder = colorResource(if (selected) R.color.ink else R.color.rule)
    val ink = colorResource(R.color.ink)
    // The keyboard itself is always left-to-right (KeyboardView forces LAYOUT_DIRECTION_LTR), so the preview
    // must not mirror under a right-to-left system language: Q stays at the left edge, as on the real keys.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            keys.forEach { ch ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(capBg)
                        .border(0.75.dp, capBorder.copy(alpha = if (selected) 0.45f else 0.9f), RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = ch.toString(),
                        fontFamily = inter,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ink,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }
    }
}

/** Compact tinted pill badge (used for Active, Recommended, Wi-Fi state, etc.). */
@Composable
internal fun StatusPill(
    text: String,
    accent: Boolean = true,
    @DrawableRes icon: Int? = null,
    modifier: Modifier = Modifier,
) {
    val bg = colorResource(if (accent) R.color.sheet else R.color.page)
    val fg = colorResource(if (accent) R.color.ink else R.color.quiet)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            Image(
                painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                colorFilter = ColorFilter.tint(fg),
            )
        }
        Text(
            text = text,
            fontFamily = inter,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
        )
    }
}
