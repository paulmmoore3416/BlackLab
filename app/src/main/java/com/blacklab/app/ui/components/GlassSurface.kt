package com.blacklab.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blacklab.app.ui.theme.LocalBlColors
import com.blacklab.app.ui.theme.LocalCorners
import com.blacklab.app.ui.theme.LocalGlass
import com.blacklab.app.ui.theme.Motion
import com.blacklab.app.ui.theme.readable

/**
 * The one surface every panel, banner and tile is drawn on, so the whole app shares a single material:
 * frosted glass with a light-catching edge and a soft top sheen when glass is on, a raised card with a
 * hairline border when it's off. [tint] washes the glass with a color (status banners); [onClick] adds a
 * gentle press-in.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(LocalCorners.current.card.dp),
    tint: Color? = null,
    /** 0–1: how strongly [tint] colors the panel. */
    tintStrength: Float = 1f,
    content: @Composable () -> Unit,
) {
    val glass = LocalGlass.current
    val light = !LocalBlColors.current.isDark
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && onClick != null) 0.98f else 1f, spring(dampingRatio = 0.7f, stiffness = 600f), label = "glassPress")
    val fill: Color
    val border: BorderStroke
    if (glass.enabled) {
        val base = glass.cardFill(null)
        fill = if (tint == null) base else tint.copy(alpha = (if (light) 0.10f else 0.14f) * tintStrength).compositeOn(base)
        border = BorderStroke(1.dp, glass.edge(tint?.copy(alpha = 0.9f)))
    } else {
        val base = MaterialTheme.colorScheme.surfaceContainer
        fill = if (tint == null) base else tint.copy(alpha = 0.12f * tintStrength).compositeOn(base)
        border = BorderStroke(1.dp, tint?.copy(alpha = 0.35f) ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (light) 1f else 0.7f))
    }
    val sheen = glass.enabled && !glass.fluent
    val sheenTop = Color.White.copy(alpha = if (light) 0.45f else 0.07f)
    val fx = Modifier
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .then(if (sheen) Modifier.clip(shape).drawBehind {
            drawRect(Brush.verticalGradient(listOf(sheenTop, Color.Transparent), endY = size.height * 0.55f))
        } else Modifier)
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier.then(fx), shape = shape, color = fill, border = border, interactionSource = interaction, content = content)
    } else {
        Surface(modifier = modifier.then(fx), shape = shape, color = fill, border = border, content = content)
    }
}

/**
 * A one-line status panel: a colored dot, a title and a detail line, and an optional trailing label.
 * Used for live states on Home (recording, dictation, rounds, facility, weather) so they all look alike.
 */
@Composable
fun StatusBanner(
    title: String,
    color: Color,
    modifier: Modifier = Modifier,
    detail: String? = null,
    detailColor: Color? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    live: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    GlassSurface(modifier.fillMaxWidth(), onClick = onClick, tint = color) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) leading() else LiveDot(color, live)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = detailColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
        }
    }
}

/** A status dot; with [live] it breathes gently (still with Reduce motion). */
@Composable
fun LiveDot(color: Color, live: Boolean = false, size: Dp = 10.dp) {
    val pulse = if (live && !Motion.reduced) {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "dot").animateFloat(
            0.35f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse), label = "dotPulse",
        ).value
    } else 1f
    Box(Modifier.size(size * 2), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size * 2).graphicsLayer { alpha = (1f - pulse) * 0.6f; scaleX = 0.6f + 0.4f * pulse; scaleY = scaleX }.clip(CircleShape).background(color.copy(alpha = 0.35f)))
        Box(Modifier.size(size).clip(CircleShape).background(color))
    }
}

/** A square glass tile with a tinted icon and a caption under it (Home quick actions). */
@Composable
fun GlassIconTile(icon: ImageVector, label: String, color: Color, modifier: Modifier = Modifier, tileSize: Dp = 54.dp) {
    val glass = LocalGlass.current
    val light = !LocalBlColors.current.isDark
    val shape = RoundedCornerShape(tileSize * 0.32f)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(tileSize).clip(shape)
                .background(if (glass.enabled) color.copy(alpha = if (light) 0.10f else 0.13f).compositeOn(glass.cardFill(null)) else color.copy(alpha = 0.14f).compositeOn(MaterialTheme.colorScheme.surfaceContainer))
                .border(1.dp, if (glass.enabled) glass.edge() else Brush.linearGradient(listOf(color.copy(alpha = 0.3f), color.copy(alpha = 0.3f))), shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = color.readable(), modifier = Modifier.size(24.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
    }
}

/** A compact glass chip with a big number and a caption ("3 due today"); used in Home's at-a-glance row. */
@Composable
fun GlanceChip(value: String, label: String, icon: ImageVector, color: Color, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    GlassSurface(modifier, onClick = onClick, shape = RoundedCornerShape(LocalCorners.current.md.dp)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = color.readable(), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                CountUpText(value, MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The bottom navigation: a floating glass bar inset from the screen edges, with a highlight that
 * glides to the tab you pick. Icons switch from outlined to filled and the label turns the main color.
 */
@Composable
fun FloatingNavBar(
    tabs: List<String>,
    selected: String,
    label: (String) -> String,
    icon: (String, Boolean) -> ImageVector,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val glass = LocalGlass.current
    val scheme = MaterialTheme.colorScheme
    val corners = LocalCorners.current
    val radius = (corners.xl + 6).dp
    val shape = RoundedCornerShape(radius)
    // Frostier than a top bar: the page shows through, lifted a touch so the bar reads as a floating sheet
    val fill = when {
        !glass.enabled -> scheme.surfaceContainerHigh
        glass.fluent -> glass.barFill(scheme.surface)
        LocalBlColors.current.isDark -> Color.White.copy(alpha = 0.07f).compositeOn(scheme.surface.copy(alpha = 0.62f))
        else -> Color.White.copy(alpha = 0.78f)
    }
    val edge = if (glass.enabled) glass.edge() else Brush.linearGradient(listOf(scheme.outlineVariant, scheme.outlineVariant))
    val light = !LocalBlColors.current.isDark
    Box(modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 10.dp)) {
        Box(
            Modifier.fillMaxWidth().height(66.dp)
                // A soft drop shadow painted outside the bar, so it never darkens the see-through fill
                .drawBehind {
                    if (!light) return@drawBehind
                    val r = radius.toPx()
                    for (i in 1..4) {
                        val spread = i * 3.dp.toPx()
                        drawRoundRect(Color.Black.copy(alpha = 0.025f), topLeft = androidx.compose.ui.geometry.Offset(-spread / 2, spread / 2 + 2.dp.toPx()),
                            size = androidx.compose.ui.geometry.Size(size.width + spread, size.height + spread / 2), cornerRadius = CornerRadius(r + spread / 2))
                    }
                }
                .clip(shape).background(fill).border(1.dp, edge, shape),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().fillMaxHeight()) {
                val n = tabs.size.coerceAtLeast(1)
                val itemW = maxWidth / n
                val index = tabs.indexOf(selected)
                val x by animateDpAsState(itemW * index.coerceAtLeast(0), if (Motion.reduced) androidx.compose.animation.core.snap() else spring(dampingRatio = 0.78f, stiffness = 420f), label = "navX")
                val indicatorAlpha by animateFloatAsState(if (index >= 0) 1f else 0f, Motion.enter(200), label = "navA")
                // The gliding highlight behind the current tab
                Box(
                    Modifier.offset(x = x).width(itemW).fillMaxHeight().padding(horizontal = 6.dp, vertical = 7.dp)
                        .graphicsLayer { alpha = indicatorAlpha }
                        .clip(RoundedCornerShape(radius - 7.dp)).background(scheme.primary.copy(alpha = if (light) 0.12f else 0.18f)),
                )
                Row(Modifier.fillMaxWidth().fillMaxHeight(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    tabs.forEach { r -> NavItem(r == selected, label(r), icon(r, r == selected)) { onSelect(r) } }
                }
            }
        }
    }
}

@Composable
private fun RowScope.NavItem(selected: Boolean, label: String, icon: ImageVector, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tint by animateColorAsState(if (selected) scheme.primary else scheme.onSurfaceVariant, Motion.enter(220), label = "navTint")
    val lift by animateFloatAsState(if (selected) 1f else 0f, Motion.settle(), label = "navLift")
    Column(
        Modifier.weight(1f).fillMaxHeight()
            .selectable(selected = selected, onClick = onClick, role = Role.Tab, interactionSource = remember { MutableInteractionSource() }, indication = null),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp).graphicsLayer { scaleX = 1f + 0.06f * lift; scaleY = scaleX; translationY = -1.5f * lift * density })
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp, start = 2.dp, end = 2.dp))
    }
}

/** [this] (possibly see-through) laid over [bg], keeping [bg]'s transparency where this is clear. */
internal fun Color.compositeOn(bg: Color): Color {
    val a = alpha + bg.alpha * (1 - alpha)
    if (a <= 0f) return Color.Transparent
    return Color((red * alpha + bg.red * bg.alpha * (1 - alpha)) / a, (green * alpha + bg.green * bg.alpha * (1 - alpha)) / a,
        (blue * alpha + bg.blue * bg.alpha * (1 - alpha)) / a, a)
}
