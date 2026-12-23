package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Makes a button feel pressed: it shrinks a little and dims while your finger is on it, with a
 * click you can feel the moment you touch it. [press] goes first in the modifier chain (so the
 * whole button shrinks) and [pressClick] after its clip and background (so the dimming is clipped
 * to its shape).
 */
class Press(val source: MutableInteractionSource)

@Composable
fun rememberPress() = remember { Press(MutableInteractionSource()) }

fun Modifier.press(p: Press): Modifier = composed {
    val pressed by p.source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, spring(dampingRatio = 0.6f, stiffness = 900f), label = "press")
    LaunchedEffect(pressed) { if (pressed) Haptics.click() }
    graphicsLayer { scaleX = scale; scaleY = scale }
}

fun Modifier.pressClick(p: Press, enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val pressed by p.source.collectIsPressedAsState()
    clickable(interactionSource = p.source, indication = null, enabled = enabled, onClick = onClick)
        .drawWithContent { drawContent(); if (pressed) drawRect(Color(0x33808080)) }
}

/** Both at once, first in a button's modifier chain; [shape] is the button's shape. */
@Composable
fun Modifier.tactile(shape: androidx.compose.ui.graphics.Shape, enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val p = rememberPress()
    return press(p).clip(shape).pressClick(p, enabled, onClick)
}

/**
 * The app's buttons. Every tappable action is a shaped button, never bare text:
 * - Primary: white, the one obvious thing to tap (like the Play buttons).
 * - Secondary: a raised grey button.
 * - Quiet: a low grey button for Back, Cancel, Skip and the like.
 * - Danger: tinted red, for Remove.
 */
enum class ButtonStyle { Primary, Secondary, Quiet, Danger }

/** Inside [AppDialog]: buttons fill their half of the row, and the confirm button is Primary. */
private val LocalDialogSlot = compositionLocalOf<ButtonStyle?> { null }

@Composable
fun AppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: ButtonStyle = ButtonStyle.Primary,
    small: Boolean = false,
    /** Kept so older call sites with Material colors still read the same: their colors win. */
    colors: ButtonColors? = null,
    /** Round ends, to sit with chips (the season chips on a title page). */
    pill: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val slot = LocalDialogSlot.current
    // In a dialog, a plain Cancel/OK pair becomes Quiet + Primary; Danger stays Danger.
    val s = if (slot != null && style != ButtonStyle.Danger) slot else style
    val (bg, fg) = when {
        colors != null -> colors.containerColor to colors.contentColor
        s == ButtonStyle.Primary -> Palette.Text to Palette.Background
        s == ButtonStyle.Secondary -> Palette.SurfaceHighest to Palette.Text
        s == ButtonStyle.Danger -> Palette.Red.copy(alpha = 0.16f) to Palette.Red
        else -> Palette.SurfaceHigh to Palette.Text
    }
    val shape = if (pill) Corners.Pill else if (small) Corners.Control else Corners.Card
    val fill = if (slot != null) Modifier.fillMaxWidth() else Modifier
    val p = rememberPress()
    Row(
        // Disabled dims the whole button (fill and label together), so a button is either plainly
        // there or plainly waiting; a bright fill with a faded label read as a broken button.
        modifier.then(fill).press(p).alpha(if (enabled) 1f else 0.4f)
            .heightIn(min = if (small) 38.dp else 50.dp).clip(shape).background(bg)
            .then(if (s == ButtonStyle.Quiet && colors == null) Modifier.border(1.dp, Palette.Outline, shape) else Modifier)
            .pressClick(p, enabled, onClick)
            .padding(horizontal = if (small) 14.dp else 18.dp, vertical = if (small) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides fg,
            LocalTextStyle provides (if (small) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall)
                .copy(fontWeight = FontWeight.SemiBold, color = fg),
            LocalDialogSlot provides null,
        ) { content() }
    }
}

/** A button with a label and an optional icon. */
@Composable
fun AppButton(
    label: String,
    modifier: Modifier = Modifier,
    style: ButtonStyle = ButtonStyle.Primary,
    small: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    pill: Boolean = false,
    onClick: () -> Unit,
) = AppButton(onClick = onClick, modifier = modifier, enabled = enabled, style = style, small = small, pill = pill) {
    if (icon != null) {
        Icon(icon, null, Modifier.size(if (small) 16.dp else 18.dp))
        Spacer(Modifier.width(if (small) 6.dp else 8.dp))
    }
    // Wraps to a second line with large text rather than ending in "…".
    Text(label, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f, fill = false))
}

/**
 * The app's dialog: a rounded card with the title, the message, and the two choices as
 * buttons side by side (Cancel on the left, the action on the right, filled).
 */
@Composable
fun AppDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") containerColor: Color = Palette.SurfaceHigh,
) {
    val exit = LocalLeaving.current
    val leaving = exit?.leaving == true
    Dialog(onDismissRequest = onDismissRequest) {
        // Eases in (a slight grow and fade) instead of Android's plain pop, and back out once
        // it's answered (see [Leaving]).
        val shown = remember { androidx.compose.animation.core.MutableTransitionState(false) }.apply { targetState = !leaving }
        LaunchedEffect(exit, shown.isIdle) { if (leaving && shown.isIdle && !shown.currentState) exit?.done() }
        androidx.compose.animation.AnimatedVisibility(
            visibleState = shown,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(160)) +
                androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 700f), initialScale = 0.92f),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)) +
                androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(180, easing = Motion.Glide), targetScale = 0.92f),
        ) {
        CompositionLocalProvider(LocalLeaving provides null, LocalLightBoard provides null) {
        Column(
            modifier.deafWhile(leaving).fillMaxWidth().clip(Corners.Large).background(Palette.Surface)
                .border(1.dp, Palette.Outline, Corners.Large).padding(22.dp),
        ) {
            if (title != null) {
                CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold, color = Palette.Text)) { title() }
                Spacer(Modifier.height(10.dp))
            }
            if (text != null) {
                CompositionLocalProvider(
                    LocalContentColor provides Palette.TextDim,
                    LocalTextStyle provides MaterialTheme.typography.bodyMedium.copy(color = Palette.TextDim),
                ) { text() }
            }
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                if (dismissButton != null) Box(Modifier.weight(1f)) {
                    CompositionLocalProvider(LocalDialogSlot provides ButtonStyle.Quiet) { dismissButton() }
                }
                Box(Modifier.weight(1f)) {
                    CompositionLocalProvider(LocalDialogSlot provides ButtonStyle.Primary) { confirmButton() }
                }
            }
        }
        }
        }
    }
}

/** Frosted dark glass, for round buttons that sit over artwork (the title page's poster art). */
val GlassFill = Color(0xC21E1E22)

/**
 * The app's icon-only button: a round chip with a hairline edge that shrinks a little and
 * clicks when pressed, the same feel as [AppButton]. Replaces Material's bare IconButton and its
 * grey ripple circle everywhere (back, close, clear, mic, edit, expand, add).
 */
@Composable
fun AppIconButton(
    icon: ImageVector,
    label: String?,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 40.dp,
    iconSize: androidx.compose.ui.unit.Dp = 20.dp,
    tint: Color = Palette.Text,
    background: Color = Palette.SurfaceHigh,
    enabled: Boolean = true,
    /** Drawn instead of [icon], for an icon that changes shape (Play and Pause). */
    glyph: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val p = rememberPress()
    val shape = androidx.compose.foundation.shape.CircleShape
    Box(
        modifier.press(p).alpha(if (enabled) 1f else 0.4f).size(size).clip(shape).background(background)
            .border(1.dp, Color.White.copy(alpha = 0.06f), shape)
            .pressClick(p, enabled, onClick)
            .then(
                if (label != null) Modifier.semantics { contentDescription = label; role = Role.Button }
                else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (glyph != null) glyph() else Icon(icon, null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/** The one Back button: top left of every page that has one (title pages, Settings pages, setup). */
@Composable
fun BackButton(modifier: Modifier = Modifier, overArt: Boolean = false, onClick: () -> Unit) =
    AppIconButton(AppIcons.ArrowBack, "Back", modifier, background = if (overArt) GlassFill else Palette.SurfaceHigh, onClick = onClick)
