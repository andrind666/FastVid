package com.fast.vid.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Geometric FastVid brand mark matching the launcher icon: crisp white play triangle
 * sliced by an electric cyan film-cut diagonal.
 */
@Composable
fun FastVidMark(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    primaryColor: Color = MaterialTheme.colorScheme.onBackground,
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height

        // Play triangle outline path
        val triangle = Path().apply {
            moveTo(w * 0.22f, h * 0.14f)
            lineTo(w * 0.86f, h * 0.50f)
            lineTo(w * 0.22f, h * 0.86f)
            close()
        }
        drawPath(
            path = triangle,
            color = primaryColor,
            style = Stroke(width = w * 0.12f, cap = StrokeCap.Square),
        )

        // Diagonal cyan film-cut slash
        drawLine(
            color = accentColor,
            start = Offset(w * 0.18f, h * 0.88f),
            end = Offset(w * 0.78f, h * 0.12f),
            strokeWidth = w * 0.12f,
            cap = StrokeCap.Butt,
        )
    }
}

@Composable
fun FastVidLogo(
    modifier: Modifier = Modifier,
    markSize: Dp = 32.dp,
) {
    val accent = MaterialTheme.colorScheme.primary
    val textPrimary = MaterialTheme.colorScheme.onBackground

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FastVidMark(size = markSize)
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = textPrimary, fontWeight = FontWeight.Bold)) {
                    append("Fast")
                }
                withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) {
                    append("Vid")
                }
            },
            style = MaterialTheme.typography.headlineMedium.copy(
                fontSize = 24.sp,
                letterSpacing = (-0.5).sp,
            ),
        )
    }
}
