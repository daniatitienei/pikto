package pikto.images

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The mark that tells a Live Photo (a Motion Photo, on Android) from a still: a dot inside a ring
 * inside a dotted ring, followed by `LIVE`, on a translucent pill, the way Photos labels them.
 *
 * [PhotoImage] draws it for you when given a [pikto.PhotoAsset]. Use this directly to place it
 * yourself, for instance under a viewer's top bar rather than over the photo.
 *
 * @param showLabel `false` for the mark alone, which is what fits on a grid thumbnail.
 */
@Composable
public fun LivePhotoBadge(
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
    contentColor: Color = Color.White,
    backgroundColor: Color = Color.Black.copy(alpha = 0.38f),
) {
    Row(
        modifier = modifier
            .semantics { contentDescription = "Live Photo" }
            .clip(RoundedCornerShape(percent = 50))
            .background(backgroundColor)
            .padding(horizontal = if (showLabel) 7.dp else 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(14.dp)) { drawLiveMark(contentColor) }
        if (showLabel) {
            BasicText(
                text = "LIVE",
                style = TextStyle(
                    color = contentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                ),
            )
        }
    }
}

/** Centre dot, solid ring, then a ring of dots, scaled to whatever square it is drawn in. */
private fun DrawScope.drawLiveMark(color: Color) {
    val radius = size.minDimension / 2f
    drawCircle(color, radius = radius * 0.22f, center = center)
    drawCircle(color, radius = radius * 0.52f, center = center, style = Stroke(width = radius * 0.12f))
    val dotRadius = radius * 0.065f
    val ringRadius = radius - dotRadius
    repeat(OUTER_DOTS) { index ->
        val angle = 2 * PI * index / OUTER_DOTS
        drawCircle(
            color = color,
            radius = dotRadius,
            center = Offset(
                center.x + (ringRadius * cos(angle)).toFloat(),
                center.y + (ringRadius * sin(angle)).toFloat(),
            ),
        )
    }
}

private const val OUTER_DOTS = 24
