package app.tvremote.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Something didn't load: what, why in a line, and Try again. Used in place of bare red text. */
@Composable
fun ErrorCard(title: String, reason: String?, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().clip(Corners.Large).background(Palette.Surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(Palette.Red))
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        if (!reason.isNullOrBlank()) Text(reason, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
        if (onRetry != null) {
            Spacer(Modifier.height(8.dp))
            AppButton("Try again", style = ButtonStyle.Secondary, small = true, icon = AppIcons.Refresh) { Haptics.click(); onRetry() }
        }
    }
}

/**
 * The app's text box (the setup wizard's style): a rounded field with a small label on top,
 * an accent outline while you type in it. Replaces Android's outlined fields.
 */
@Composable
fun AppTextField(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    autoFocus: Boolean = false,
    onDone: (() -> Unit)? = null,
) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val shape = Corners.Card
    Column(
        modifier.fillMaxWidth().clip(shape).background(Palette.SurfaceHigh)
            .border(1.5.dp, if (focused) Palette.Accent else Color.Transparent, shape)
            .clickable { requester.requestFocus() }
            .padding(horizontal = 14.dp, vertical = if (label != null) 10.dp else 14.dp),
    ) {
        if (label != null) Text(label, color = Palette.TextDim, fontSize = 12.sp)
        Box {
            if (value.isEmpty() && placeholder != null) Text(placeholder, color = Palette.TextDim, style = MaterialTheme.typography.bodyLarge)
            BasicTextField(
                value, onChange, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
                cursorBrush = SolidColor(Palette.Accent),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); onDone?.invoke() }),
                modifier = Modifier.fillMaxWidth().focusRequester(requester)
                    .onFocusChanged { focused = it.isFocused },
            )
        }
    }
    if (autoFocus) LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
}

/** One box per digit for a pairing code: the box you're on is outlined. Types into a hidden field. */
@Composable
fun PinField(value: String, onChange: (String) -> Unit, length: Int = 4, onDone: (() -> Unit)? = null) {
    val requester = remember { FocusRequester() }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    BasicTextField(
        value, { v -> onChange(v.filter(Char::isDigit).take(length)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); onDone?.invoke() }),
        modifier = Modifier.focusRequester(requester),
        decorationBox = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                repeat(length) { i ->
                    val shape = Corners.Card
                    Box(
                        Modifier.size(width = 52.dp, height = 62.dp).clip(shape).background(Palette.SurfaceHigh)
                            .border(1.5.dp, if (i == value.length.coerceAtMost(length - 1)) Palette.Accent else Color.Transparent, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(value.getOrNull(i)?.toString() ?: "", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Palette.Text)
                    }
                }
            }
        },
    )
    LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
}

/**
 * The app's bottom sheet: rounded top, a small grab bar, a title, and rows. Replaces Android's
 * dropdown menus (room picker, sort).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheet(
    title: String?,
    onDismiss: () -> Unit,
    /** Something small at the title's right, like Clear. */
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Palette.Surface,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 36.dp, height = 4.dp).clip(Corners.Pill).background(Palette.SurfaceHighest))
        },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (title != null) Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                action?.invoke()
            }
            content()
        }
    }
}

/** A small grey label over a group of rows in [AppSheet] (a house's name). */
@Composable
fun SheetLabel(text: String) {
    Text(text.uppercase(), style = SectionLabel, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
}

/** One choice in [AppSheet]: a rounded card, an optional leading icon, a subtitle, and a check when it's the current one. */
@Composable
fun SheetRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean = false,
    icon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    subtitleDot: Color? = null,
    dim: Boolean = false,
    /** Something small at the row's right, before the check (the room sheet's Move here). */
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val shape = Corners.Card
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Palette.SurfaceHigh)
            .border(1.5.dp, if (selected) Palette.Accent else Color.Transparent, shape)
            .clickable { Haptics.tick(); onClick() }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(12.dp)) }
        else if (icon != null) {
            Box(Modifier.size(34.dp).clip(Corners.Small).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = if (dim) Palette.TextDim else Palette.Text, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = if (dim) Palette.TextDim else Palette.Text)
            if (subtitle != null) Row(verticalAlignment = Alignment.CenterVertically) {
                if (subtitleDot != null) {
                    Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(subtitleDot))
                    Spacer(Modifier.width(5.dp))
                }
                Text(subtitle, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
        if (selected) Icon(AppIcons.Check, "Selected", tint = Palette.Accent, modifier = Modifier.size(20.dp))
    }
}

/** A loading placeholder shape: the shared shimmer (see [skeleton]), sweeping with everything else on screen. */
@Composable
fun Placeholder(modifier: Modifier, radius: Dp = 14.dp) {
    Box(modifier.skeleton(RoundedCornerShape(radius)))
}

/** Working on it: a small accent dot that softly pulses (the app's stand-in for a spinner). */
@Composable
fun BusyDot(size: Dp = 10.dp) {
    val pulse = rememberInfiniteTransition(label = "busy")
    val scale by pulse.animateFloat(0.6f, 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "scale")
    Box(Modifier.size(size * 1.8f), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size * scale).clip(RoundedCornerShape(50)).background(Palette.Accent.copy(alpha = 0.5f + 0.5f * scale)))
    }
}

/**
 * Setup progress as step segments: done steps blue, the current one filling, the rest grey.
 * Replaces Material's progress bar (its gap and end dot read as stock Android).
 */
@Composable
fun StepBar(progress: Float, segments: Int, modifier: Modifier = Modifier) {
    val p by androidx.compose.animation.core.animateFloatAsState(progress.coerceIn(0f, 1f) * segments, label = "steps")
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(segments.coerceAtLeast(1)) { i ->
            val fill = (p - i).coerceIn(0f, 1f)
            Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(50)).background(Palette.SurfaceHighest)) {
                if (fill > 0f) Box(Modifier.fillMaxWidth(fill).fillMaxHeight().clip(RoundedCornerShape(50)).background(Palette.Accent))
            }
        }
    }
}

/**
 * The one choice chip (filters, genres, seasons, houses): white when picked, grey otherwise,
 * with the app's press feel. Every picker of this kind uses it, so they all match.
 */
@Composable
fun AppChip(label: String, on: Boolean, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val bg by androidx.compose.animation.animateColorAsState(if (on) Palette.Text else Palette.SurfaceHigh, label = "chip")
    val fg by androidx.compose.animation.animateColorAsState(if (on) Palette.Background else Palette.Text, label = "chipText")
    Text(
        label,
        color = fg,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        modifier = modifier.tactile(RoundedCornerShape(50)) { Haptics.tick(); onClick() }.background(bg)
            .padding(horizontal = if (compact) 12.dp else 14.dp, vertical = if (compact) 6.dp else 8.dp),
    )
}

/**
 * The one look for "nothing here": an icon in a soft circle, a short title, a line saying what to
 * do, and the button that does it. Used for an empty My List, a room with no devices, and every
 * "no results" spot, so none of them is a lone grey sentence.
 */
@Composable
fun EmptyState(
    title: String,
    text: String? = null,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 28.dp),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) {
            Box(Modifier.size(52.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Palette.SurfaceHigh), contentAlignment = androidx.compose.ui.Alignment.Center) {
                androidx.compose.material3.Icon(icon, null, tint = Palette.TextDim, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.height(2.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, color = Palette.Text, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = Palette.TextDim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(4.dp))
            AppButton(action, small = true, onClick = onAction)
        }
    }
}
