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
    val shape = RoundedCornerShape(if (small) 12.dp else 16.dp)
    val fill = if (slot != null) Modifier.fillMaxWidth() else Modifier
    Row(
        modifier.then(fill).heightIn(min = if (small) 38.dp else 50.dp).clip(shape).background(bg)
            .then(if (s == ButtonStyle.Quiet && colors == null) Modifier.border(1.dp, Palette.Outline, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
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
    onClick: () -> Unit,
) = AppButton(onClick = onClick, modifier = modifier, enabled = enabled, style = style, small = small) {
    if (icon != null) {
        Icon(icon, null, Modifier.size(if (small) 16.dp else 18.dp))
        Spacer(Modifier.width(if (small) 6.dp else 8.dp))
    }
    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    Dialog(onDismissRequest = onDismissRequest) {
        Column(
            modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Palette.Surface)
                .border(1.dp, Palette.Outline, RoundedCornerShape(28.dp)).padding(22.dp),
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
