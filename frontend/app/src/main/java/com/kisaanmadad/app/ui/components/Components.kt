package com.kisaanmadad.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kisaanmadad.app.data.AppState
import com.kisaanmadad.app.ui.theme.*

// ---------------------------------------------------------------------------------------------
// Screen scaffolding
// ---------------------------------------------------------------------------------------------

/** Standard page: status-bar safe top bar + scrolling content on the canvas background. */
@Composable
fun KmPage(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    showNavInset: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Backdrop)
            .statusBarsPadding()
    ) {
        KmTopBar(title, subtitle, onBack, actions)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .then(if (showNavInset) Modifier.navigationBarsPadding() else Modifier)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

@Composable
fun KmTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = if (onBack != null) 8.dp else 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Paper)
                        .border(1.dp, Line, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Ink, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(4.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        actions()
    }
}

@Composable
fun CircleAction(icon: ImageVector, contentDescription: String, badge: Boolean = false, onClick: () -> Unit) {
    Box {
        Box(
            Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(Paper)
                .border(1.dp, Line, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) { Icon(icon, contentDescription, tint = Ink, modifier = Modifier.size(20.dp)) }
        if (badge) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 9.dp)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(Danger)
                    .border(1.5.dp, Paper, CircleShape)
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Cards & surfaces
// ---------------------------------------------------------------------------------------------

@Composable
fun KmCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = 18.dp,
    color: Color = Paper,
    border: Color? = Line,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(color)
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

@Composable
fun GradientCard(
    brush: Brush,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier
            .clip(shape)
            .background(brush)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        // Decorative rings
        Canvas(Modifier.matchParentSize()) {
            drawCircle(Color.White.copy(alpha = 0.07f), radius = size.minDimension * 0.55f, center = Offset(size.width * 0.95f, size.height * 0.05f))
            drawCircle(Color.White.copy(alpha = 0.05f), radius = size.minDimension * 0.35f, center = Offset(size.width * 0.82f, size.height * 1.05f))
        }
        Column(Modifier.padding(padding), content = content)
    }
}

@Composable
fun IconBadge(icon: ImageVector, tint: Color, bg: Color = tint.copy(alpha = 0.12f), size: Dp = 40.dp, iconSize: Dp = 20.dp, shapeRadius: Dp = 12.dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(shapeRadius))
            .background(bg),
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize)) }
}

@Composable
fun Monogram(text: String, color: Color, size: Dp = 44.dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.32f))
            .background(color.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = color, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.36f).sp)
    }
}

@Composable
fun SectionHeader(title: String, action: String? = null, onAction: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Ink, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(
                action,
                style = MaterialTheme.typography.labelLarge,
                color = Forest600,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onAction?.invoke() }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
fun Eyebrow(text: String, color: Color = InkMuted) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = color)
}

@Composable
fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tint: Color = Forest600,
    caption: String? = null,
    captionColor: Color = InkMuted,
) {
    KmCard(modifier, padding = 14.dp) {
        if (icon != null) {
            IconBadge(icon, tint, size = 32.dp, iconSize = 17.dp, shapeRadius = 10.dp)
            Spacer(Modifier.height(10.dp))
        }
        Eyebrow(label)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleLarge, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (caption != null) {
            Text(caption, style = MaterialTheme.typography.bodySmall, color = captionColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun StatusPill(text: String, color: Color, bg: Color = color.copy(alpha = 0.12f), icon: ImageVector? = null) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, null, tint = color, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, color = color, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun DeltaPill(pct: Float, onDark: Boolean = false) {
    val up = pct >= 0
    val c = if (up) Success else Danger
    StatusPill(
        text = (if (up) "+" else "") + "%.1f%%".format(pct),
        color = if (onDark) Color.White else c,
        bg = if (onDark) Color.White.copy(alpha = 0.18f) else c.copy(alpha = 0.12f),
        icon = if (up) Icons.Rounded.NorthEast else Icons.Rounded.SouthEast,
    )
}

@Composable
fun InfoBanner(
    text: String,
    icon: ImageVector = Icons.Rounded.Info,
    color: Color = Water,
    title: String? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, color = Ink)
            Text(text, style = MaterialTheme.typography.bodySmall, color = InkSoft)
            if (action != null) {
                Spacer(Modifier.height(6.dp))
                Text(action, style = MaterialTheme.typography.labelLarge, color = color, modifier = Modifier.clickable { onAction?.invoke() })
            }
        }
    }
}

/** Banner shown on data screens when the app is serving cached data (offline-first strategy). */
@Composable
fun OfflineBanner() {
    AnimatedVisibility(AppState.offlineMode) {
        InfoBanner(
            title = "Offline — showing cached data",
            text = "Last synchronised ${AppState.lastSync}. Calculations continue locally; results refresh when you're back online.",
            icon = Icons.Rounded.CloudOff,
            color = Warning,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Inputs & controls
// ---------------------------------------------------------------------------------------------

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    loading: Boolean = false,
    enabled: Boolean = true,
    container: Color = Forest600,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = Color.White, disabledContainerColor = container.copy(alpha = 0.45f), disabledContentColor = Color.White),
    ) {
        if (loading) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(icon, null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, color: Color = Forest600) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(50.dp),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Line),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Paper, contentColor = color),
    ) {
        if (icon != null) {
            Icon(icon, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Pill-style segmented control. */
@Composable
fun SegmentedControl(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, accent: Color = Forest600) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFFE9EEEA))
            .padding(4.dp)
    ) {
        options.forEachIndexed { i, label ->
            val isSel = i == selected
            val bg by animateColorAsState(if (isSel) Paper else Color.Transparent, label = "seg")
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg)
                    .clickable { onSelect(i) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (isSel) accent else InkSoft, maxLines = 1)
            }
        }
    }
}

@Composable
fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit, accent: Color = Forest600, leading: (@Composable () -> Unit)? = null) {
    val bg by animateColorAsState(if (selected) accent else Paper, label = "chipBg")
    val fg by animateColorAsState(if (selected) Color.White else Ink, label = "chipFg")
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, if (selected) accent else Line, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
fun FieldLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = InkSoft, modifier = Modifier.padding(bottom = 6.dp, start = 2.dp))
}

@Composable
fun KmTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    leading: ImageVector? = null,
    suffix: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    supporting: String? = null,
) {
    Column(modifier) {
        FieldLabel(label)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            placeholder = { Text(placeholder, color = InkMuted) },
            leadingIcon = leading?.let { { Icon(it, null, tint = InkMuted, modifier = Modifier.size(20.dp)) } },
            suffix = suffix?.let { { Text(it, color = InkMuted, style = MaterialTheme.typography.bodyMedium) } },
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            supportingText = supporting?.let { { Text(it, color = InkMuted) } },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Forest600,
                unfocusedBorderColor = Line,
                focusedContainerColor = Paper,
                unfocusedContainerColor = Paper,
                cursorColor = Forest600,
            ),
        )
    }
}

/** Read-only field that opens a dropdown — avoids the experimental ExposedDropdownMenu API. */
@Composable
fun <T> KmDropdown(
    label: String,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    display: (T) -> String,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        FieldLabel(label)
        Box {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Paper)
                    .border(1.dp, if (open) Forest600 else Line, RoundedCornerShape(14.dp))
                    .clickable { open = true }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (leading != null) {
                    Icon(leading, null, tint = InkMuted, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Text(display(selected), style = MaterialTheme.typography.bodyLarge, color = Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Rounded.KeyboardArrowDown, null, tint = InkMuted)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.background(Paper)) {
                options.forEach { o ->
                    DropdownMenuItem(
                        text = { Text(display(o), fontWeight = if (o == selected) FontWeight.SemiBold else FontWeight.Normal) },
                        onClick = { onSelect(o); open = false },
                        trailingIcon = if (o == selected) ({ Icon(Icons.Rounded.Check, null, tint = Forest600) }) else null,
                    )
                }
            }
        }
    }
}

@Composable
fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    accent: Color = Forest600,
    steps: Int = 0,
    minLabel: String? = null,
    maxLabel: String? = null,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = InkSoft, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.titleSmall, color = Ink)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = accent.copy(alpha = 0.15f), activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
        )
        if (minLabel != null && maxLabel != null) {
            Row(Modifier.fillMaxWidth().offset(y = (-6).dp)) {
                Text(minLabel, style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.weight(1f))
                Text(maxLabel, style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
        }
    }
}

@Composable
fun ProgressRow(label: String, value: Float, color: Color, trailing: String, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(value.coerceIn(0f, 1f), tween(700), label = "progress")
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = InkSoft, modifier = Modifier.weight(1f))
            Text(trailing, style = MaterialTheme.typography.labelMedium, color = Ink)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(50))
                .background(color.copy(alpha = 0.13f))
        ) {
            Box(
                Modifier
                    .fillMaxWidth(animated)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(color)
            )
        }
    }
}

@Composable
fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tint: Color = Forest600,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(icon, tint, size = 38.dp, iconSize = 19.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Ink)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = InkMuted)
        }
        if (trailing != null) trailing()
        else if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, tint = InkMuted)
    }
}

@Composable
fun KmSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = Forest600,
            uncheckedThumbColor = Color.White,
            uncheckedTrackColor = Color(0xFFD5DDD8),
            uncheckedBorderColor = Color.Transparent,
        ),
    )
}

@Composable
fun KmDivider() = HorizontalDivider(color = Line, thickness = 1.dp)

@Composable
fun KeyValueRow(key: String, value: String, valueColor: Color = Ink, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(key, style = MaterialTheme.typography.bodyMedium, color = InkSoft, modifier = Modifier.weight(1f))
        Text(value, style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium, color = valueColor, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium)
    }
}

/** Formula display box used to explain methodology (FAO-56, EMI, MCDM). */
@Composable
fun FormulaCard(title: String, formula: String, legend: String, accent: Color = Forest600) {
    KmCard(color = accent.copy(alpha = 0.06f), border = accent.copy(alpha = 0.18f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Functions, null, tint = accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, color = Ink)
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Paper)
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            Text(formula, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = Ink)
        }
        Spacer(Modifier.height(8.dp))
        Text(legend, style = MaterialTheme.typography.bodySmall, color = InkSoft)
    }
}

// ---------------------------------------------------------------------------------------------
// Brand
// ---------------------------------------------------------------------------------------------

/** Vector logo: leaf with mid-rib and a wheat-gold "growth" dot inside a gradient tile. */
@Composable
fun KisaanLogo(size: Dp = 56.dp, onDark: Boolean = false) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .background(if (onDark) Brush.linearGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.08f))) else KmBrush.hero),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(size * 0.62f)) {
            val w = this.size.width
            val h = this.size.height
            val leaf = Path().apply {
                moveTo(w * 0.08f, h * 0.92f)
                cubicTo(w * 0.02f, h * 0.45f, w * 0.38f, h * 0.06f, w * 0.95f, h * 0.05f)
                cubicTo(w * 0.95f, h * 0.60f, w * 0.60f, h * 0.95f, w * 0.08f, h * 0.92f)
                close()
            }
            drawPath(leaf, Color.White)
            drawLine(Forest700, Offset(w * 0.16f, h * 0.84f), Offset(w * 0.78f, h * 0.20f), strokeWidth = w * 0.06f, cap = StrokeCap.Round)
            drawCircle(Wheat, radius = w * 0.12f, center = Offset(w * 0.88f, h * 0.84f))
        }
    }
}

@Composable
fun ScoreRing(score: Float, color: Color, size: Dp = 64.dp, stroke: Dp = 7.dp, label: String? = null, textColor: Color = Ink, trackColor: Color = color.copy(alpha = 0.14f)) {
    val anim by animateFloatAsState(score.coerceIn(0f, 100f) / 100f, tween(900), label = "ring")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = stroke.toPx()
            drawArc(trackColor, -90f, 360f, false, style = Stroke(s, cap = StrokeCap.Round), topLeft = Offset(s / 2, s / 2), size = androidx.compose.ui.geometry.Size(this.size.width - s, this.size.height - s))
            drawArc(color, -90f, 360f * anim, false, style = Stroke(s, cap = StrokeCap.Round), topLeft = Offset(s / 2, s / 2), size = androidx.compose.ui.geometry.Size(this.size.width - s, this.size.height - s))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(score.toInt().toString(), fontWeight = FontWeight.Bold, fontSize = (size.value * 0.30f).sp, color = textColor)
            if (label != null) Text(label, fontSize = (size.value * 0.13f).sp, color = textColor.copy(alpha = 0.7f))
        }
    }
}
