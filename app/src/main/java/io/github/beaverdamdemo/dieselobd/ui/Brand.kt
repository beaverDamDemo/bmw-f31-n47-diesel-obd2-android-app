package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beaverdamdemo.dieselobd.R

/** Slim header shown on every tab: gauge mark + "DIESELSCOPE" wordmark + the current tab's name. */
@Composable
fun BrandHeader(section: String) {
    Row(
        Modifier.fillMaxWidth().background(AppColors.Background).statusBarsPadding()
            .height(40.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(R.drawable.ic_brand_mark), contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = AppColors.Text, fontWeight = FontWeight.Bold)) { append("DIESEL") }
                withStyle(SpanStyle(color = AppColors.Accent, fontWeight = FontWeight.Medium)) { append("SCOPE") }
            },
            fontSize = 15.sp, letterSpacing = 2.sp,
        )
        Spacer(Modifier.weight(1f))
        Text(section.uppercase(), fontSize = 11.sp, letterSpacing = 1.5.sp, color = AppColors.Dim, fontWeight = FontWeight.Medium)
    }
}

/** Small line icons for the bottom bar, drawn in the same style as the gauge mark. */
object NavIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.stroke(d: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) =
        path(
            stroke = SolidColor(Color.White), strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = d,
        )

    private fun ImageVector.Builder.dot(x: Float, y: Float, r: Float) =
        path(fill = SolidColor(Color.White)) {
            moveTo(x - r, y); arcToRelative(r, r, 0f, true, true, 2 * r, 0f); arcToRelative(r, r, 0f, true, true, -2 * r, 0f); close()
        }

    /** Gauge with needle. */
    val Live: ImageVector = icon("live") {
        stroke { moveTo(5.6f, 17.4f); arcTo(9f, 9f, 0f, true, true, 18.4f, 17.4f) }
        stroke { moveTo(12f, 13f); lineTo(15.5f, 7.5f) }
        dot(12f, 13f, 1.8f)
    }

    /** List of values. */
    val Data: ImageVector = icon("data") {
        dot(5f, 6f, 1.3f); dot(5f, 12f, 1.3f); dot(5f, 18f, 1.3f)
        stroke { moveTo(9f, 6f); lineTo(20f, 6f) }
        stroke { moveTo(9f, 12f); lineTo(20f, 12f) }
        stroke { moveTo(9f, 18f); lineTo(16f, 18f) }
    }

    /** Map pin (recorded rides with GPS route). */
    val Rides: ImageVector = icon("rides") {
        stroke {
            moveTo(12f, 21f)
            curveTo(12f, 21f, 5f, 14.6f, 5f, 9.5f)
            arcTo(7f, 7f, 0f, false, true, 19f, 9.5f)
            curveTo(19f, 14.6f, 12f, 21f, 12f, 21f)
            close()
        }
        dot(12f, 9.5f, 2.4f)
    }

    /** Warning triangle (fault codes). */
    val Diagnostics: ImageVector = icon("diagnostics") {
        stroke { moveTo(12f, 3.8f); lineTo(21f, 19.5f); lineTo(3f, 19.5f); close() }
        stroke { moveTo(12f, 9.5f); lineTo(12f, 13.5f) }
        dot(12f, 16.6f, 1.2f)
    }

    /** Sliders (settings). */
    val App: ImageVector = icon("app") {
        stroke { moveTo(4f, 7f); lineTo(20f, 7f) }
        stroke { moveTo(4f, 17f); lineTo(20f, 17f) }
        path(fill = SolidColor(Color.White)) {
            moveTo(9f, 4.5f); lineTo(11f, 4.5f); lineTo(11f, 9.5f); lineTo(9f, 9.5f); close()
            moveTo(14f, 14.5f); lineTo(16f, 14.5f); lineTo(16f, 19.5f); lineTo(14f, 19.5f); close()
        }
        stroke { moveTo(4f, 12f); lineTo(20f, 12f) }
        path(fill = SolidColor(Color.White)) { moveTo(6f, 9.5f); lineTo(8f, 9.5f); lineTo(8f, 14.5f); lineTo(6f, 14.5f); close() }
    }
}
