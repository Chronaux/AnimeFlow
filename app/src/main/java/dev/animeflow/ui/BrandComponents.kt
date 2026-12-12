package dev.animeflow.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.animeflow.R

@Composable
internal fun FlowMark(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.af_mark), contentDescription = null, modifier = modifier)
}

@Composable
internal fun Wordmark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowMark(Modifier.size(39.dp, 30.dp))
        val wordmarkSize = (24f / LocalDensity.current.fontScale.coerceAtLeast(1f)).sp
        Text(buildAnnotatedString {
            append("Anime")
            withStyle(SpanStyle(color = Accent)) { append("Flow") }
        }, color = Ink, fontWeight = FontWeight.ExtraBold, fontStyle = FontStyle.Italic,
            fontSize = wordmarkSize, lineHeight = wordmarkSize * 1.25f, letterSpacing = wordmarkSize * -.036f, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 3.dp))
    }
}

/** Recurring folded curves for empty states and missing artwork. No extra image requests. */
@Composable
internal fun FlowWaves(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val back = Path().apply {
            moveTo(0f, .84f*h)
            cubicTo(.23f*w, .08f*h, .61f*w, 1.17f*h, w, .15f*h)
            cubicTo(.62f*w, .99f*h, .3f*w, .59f*h, 0f, .84f*h)
        }
        drawPath(back, Brush.horizontalGradient(listOf(Color.Transparent, Indigo.copy(alpha = .85f), Aqua.copy(alpha = .12f))))
        val front = Path().apply {
            moveTo(0f, .94f*h)
            cubicTo(.41f*w, .82f*h, .51f*w, .02f*h, w, .48f*h)
            cubicTo(.58f*w, .18f*h, .55f*w, 1.06f*h, 0f, .94f*h)
        }
        drawPath(front, Brush.horizontalGradient(listOf(Aqua.copy(alpha = .08f), Accent.copy(alpha = .72f), Color.Transparent)))
    }
}

@Composable
internal fun StateArtwork(icon: ImageVector, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        FlowWaves(Modifier.fillMaxSize())
        Box(Modifier.size(74.dp).background(Brush.linearGradient(listOf(Selection, SurfaceTwo)), RadiusLarge)
            .border(1.dp, Brush.linearGradient(listOf(Accent.copy(.5f), Indigo.copy(.5f))), RadiusLarge),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(34.dp), tint = Accent)
        }
    }
}

@Composable
internal fun FlowTitle(title: String, modifier: Modifier = Modifier, count: Int? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Ink,
            modifier = Modifier.weight(1f, fill = false))
        if (count != null) Text(count.toString(), color = Iris, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.background(Indigo.copy(.14f), RadiusSmall).padding(horizontal = 8.dp, vertical = 2.dp))
    }
}

@Composable
internal fun FlowTabs(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val state = rememberScrollState()
    Row(modifier.drawWithContent {
        drawContent()
        val edge = 26.dp.toPx().coerceAtMost(size.width / 2)
        if (edge > 0 && state.canScrollBackward) drawRect(
            Brush.horizontalGradient(listOf(PageBg, Color.Transparent), endX = edge))
        if (edge > 0 && state.canScrollForward) drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, PageBg), startX = size.width - edge, endX = size.width))
    }.horizontalScroll(state).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
internal fun FlowTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.clip(RadiusSmall).selectable(selected, role = Role.Tab, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.Center) {
        Text(label, color = if (selected) Accent else Muted, maxLines = 1,
            style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.size(26.dp, 3.dp)) {
            if (selected) drawLine(Brush.horizontalGradient(listOf(Accent, Aqua)),
                Offset(2.dp.toPx(), size.height / 2), Offset(size.width, size.height / 2), size.height, StrokeCap.Round)
        }
    }
}

@Composable
internal fun FlowChip(label: String, selected: Boolean, onClick: () -> Unit, icon: ImageVector? = null) {
    FilterChip(selected, onClick, label = { Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1) },
        leadingIcon = if (icon == null) null else { { Icon(icon, null, Modifier.size(17.dp)) } },
        shape = RadiusSmall, border = null,
        colors = FilterChipDefaults.filterChipColors(containerColor = SurfaceTwo, labelColor = Ink, iconColor = Muted,
            selectedContainerColor = Selection, selectedLabelColor = Accent, selectedLeadingIconColor = Accent))
}

@Composable
internal fun FlowTool(icon: ImageVector, description: String, action: () -> Unit, selected: Boolean = false) {
    IconButton(onClick = action, modifier = Modifier.size(48.dp)) {
        Box(Modifier.size(38.dp).background(if (selected) Selection else SurfaceOne, CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(icon, description, Modifier.size(21.dp), tint = if (selected) Accent else Ink)
        }
    }
}

@Composable
internal fun flowFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = SurfaceOne, unfocusedContainerColor = SurfaceOne,
    focusedBorderColor = Accent, unfocusedBorderColor = Hairline,
    focusedLeadingIconColor = Accent, unfocusedLeadingIconColor = Muted,
    unfocusedPlaceholderColor = Muted, focusedPlaceholderColor = Muted)

@Composable
internal fun RatingLabel(value: Int, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(Icons.Default.Star, "Рейтинг", Modifier.size(15.dp), tint = Rating)
        Text("%.1f".format(value / 10.0), color = Rating, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun FlowProgress(fraction: Float, modifier: Modifier = Modifier) {
    Canvas(modifier.clip(CircleShape).background(SurfaceTwo)) {
        drawRect(Brush.horizontalGradient(listOf(Indigo, Aqua, Accent), endX = (size.width * fraction).coerceAtLeast(1f)),
            size = size.copy(width = size.width * fraction.coerceIn(0f, 1f)))
    }
}
