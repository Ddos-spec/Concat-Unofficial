package org.standalones.concat.spike

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Pure Geometric Vector Icon System (Zero Emoji, Zero AI Slop).
 * Crafted to match CapCut 20.0.0 & Apple Design Award linear stroke iconography.
 */
object CapCutIcons {

    @Composable
    fun PlusBoxFilled(size: Dp = 36.dp, boxColor: Color = Color(0xFF161823), plusColor: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val r = w * 0.28f
            drawRoundRect(
                color = boxColor,
                size = Size(w, w),
                cornerRadius = CornerRadius(r, r),
            )
            val stroke = w * 0.095f
            val pad = w * 0.28f
            drawLine(
                color = plusColor,
                start = Offset(w / 2f, pad),
                end = Offset(w / 2f, w - pad),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = plusColor,
                start = Offset(pad, w / 2f),
                end = Offset(w - pad, w / 2f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }

    @Composable
    fun PhotoFrameFilled(size: Dp = 36.dp, boxColor: Color = Color(0xFF161823), fgColor: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val r = w * 0.28f
            drawRoundRect(
                color = boxColor,
                size = Size(w, w),
                cornerRadius = CornerRadius(r, r),
            )
            drawCircle(
                color = fgColor,
                radius = w * 0.09f,
                center = Offset(w * 0.34f, w * 0.34f),
            )
            val mountain = Path().apply {
                moveTo(w * 0.18f, w * 0.76f)
                lineTo(w * 0.45f, w * 0.46f)
                lineTo(w * 0.64f, w * 0.65f)
                lineTo(w * 0.74f, w * 0.54f)
                lineTo(w * 0.86f, w * 0.76f)
                close()
            }
            drawPath(mountain, color = fgColor)
        }
    }

    @Composable
    fun AutoCut(size: Dp = 26.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.10f, w * 0.16f),
                size = Size(w * 0.74f, w * 0.62f),
                cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
                style = s,
            )
            val play = Path().apply {
                moveTo(w * 0.38f, w * 0.35f)
                lineTo(w * 0.58f, w * 0.47f)
                lineTo(w * 0.38f, w * 0.59f)
                close()
            }
            drawPath(play, color = color)
            // Lightning bolt at bottom right
            val bolt = Path().apply {
                moveTo(w * 0.78f, w * 0.56f)
                lineTo(w * 0.66f, w * 0.74f)
                lineTo(w * 0.78f, w * 0.74f)
                lineTo(w * 0.70f, w * 0.92f)
            }
            drawPath(bolt, color = color, style = s)
        }
    }

    @Composable
    fun RetouchFace(size: Dp = 26.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            // Face U-curve and hair arch
            drawArc(
                color = color,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(w * 0.18f, w * 0.18f),
                size = Size(w * 0.56f, w * 0.56f),
                style = s,
            )
            drawArc(
                color = color,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(w * 0.26f, w * 0.36f),
                size = Size(w * 0.40f, w * 0.44f),
                style = s,
            )
            // Sparkle star top-right
            val cx = w * 0.80f
            val cy = w * 0.24f
            val sr = w * 0.11f
            drawLine(color, Offset(cx - sr, cy), Offset(cx + sr, cy), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
            drawLine(color, Offset(cx, cy - sr), Offset(cx, cy + sr), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun AiMaker(size: Dp = 26.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.14f, w * 0.20f),
                size = Size(w * 0.68f, w * 0.60f),
                cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
                style = s,
            )
            drawLine(color, Offset(w * 0.32f, w * 0.42f), Offset(w * 0.58f, w * 0.42f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            // Sparkle
            val cx = w * 0.82f
            val cy = w * 0.22f
            val sr = w * 0.10f
            drawLine(color, Offset(cx - sr, cy), Offset(cx + sr, cy), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
            drawLine(color, Offset(cx, cy - sr), Offset(cx, cy + sr), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun CaptionsCc(size: Dp = 26.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            // Corner brackets
            val b = w * 0.14f
            val l = w * 0.28f
            // Top-left
            drawLine(color, Offset(b, l), Offset(b, b), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            drawLine(color, Offset(b, b), Offset(l, b), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            // Bottom-left
            drawLine(color, Offset(b, w - l), Offset(b, w - b), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            drawLine(color, Offset(b, w - b), Offset(l, w - b), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            // Bottom-right
            drawLine(color, Offset(w - l, w - b), Offset(w - b, w - b), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            drawLine(color, Offset(w - b, w - l), Offset(w - b, w - b), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            // Two 'C' arcs inside
            drawArc(
                color = color,
                startAngle = 45f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(w * 0.26f, w * 0.36f),
                size = Size(w * 0.20f, w * 0.28f),
                style = s,
            )
            drawArc(
                color = color,
                startAngle = 45f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(w * 0.52f, w * 0.36f),
                size = Size(w * 0.20f, w * 0.28f),
                style = s,
            )
        }
    }

    @Composable
    fun PhotoEditor(size: Dp = 26.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.14f, w * 0.16f),
                size = Size(w * 0.66f, w * 0.66f),
                cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
                style = s,
            )
            val m = Path().apply {
                moveTo(w * 0.22f, w * 0.68f)
                lineTo(w * 0.40f, w * 0.48f)
                lineTo(w * 0.56f, w * 0.64f)
            }
            drawPath(m, color = color, style = s)
            // Pencil slash at bottom right
            drawLine(color, Offset(w * 0.64f, w * 0.84f), Offset(w * 0.86f, w * 0.62f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun CoverMaker(size: Dp = 26.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.22f, w * 0.14f),
                size = Size(w * 0.50f, w * 0.72f),
                cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                style = s,
            )
            drawLine(color, Offset(w * 0.38f, w * 0.56f), Offset(w * 0.56f, w * 0.40f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun DesktopCut(size: Dp = 26.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.12f, w * 0.18f),
                size = Size(w * 0.72f, w * 0.50f),
                cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                style = s,
            )
            drawLine(color, Offset(w * 0.30f, w * 0.80f), Offset(w * 0.64f, w * 0.80f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun GridFour(size: Dp = 26.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f)
            val r = w * 0.13f
            drawCircle(color, r, Offset(w * 0.33f, w * 0.33f), style = s)
            drawCircle(color, r, Offset(w * 0.67f, w * 0.33f), style = s)
            drawCircle(color, r, Offset(w * 0.33f, w * 0.67f), style = s)
            drawCircle(color, r, Offset(w * 0.67f, w * 0.67f), style = s)
        }
    }

    @Composable
    fun ScissorsNav(size: Dp = 24.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round)
            drawCircle(color, w * 0.14f, Offset(w * 0.28f, w * 0.72f), style = s)
            drawCircle(color, w * 0.14f, Offset(w * 0.72f, w * 0.72f), style = s)
            drawLine(color, Offset(w * 0.38f, w * 0.62f), Offset(w * 0.76f, w * 0.18f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.62f, w * 0.62f), Offset(w * 0.24f, w * 0.18f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun TemplateCardsNav(size: Dp = 24.dp, color: Color = Color(0xFF161823), filled: Boolean = false) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            if (filled) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.14f, w * 0.16f),
                    size = Size(w * 0.48f, w * 0.68f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                )
                val play = Path().apply {
                    moveTo(w * 0.31f, w * 0.38f)
                    lineTo(w * 0.49f, w * 0.50f)
                    lineTo(w * 0.31f, w * 0.62f)
                    close()
                }
                drawPath(play, color = Color.White)
            } else {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.14f, w * 0.16f),
                    size = Size(w * 0.48f, w * 0.68f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                    style = s,
                )
            }
            drawLine(color, Offset(w * 0.74f, w * 0.24f), Offset(w * 0.74f, w * 0.76f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.88f, w * 0.32f), Offset(w * 0.88f, w * 0.68f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun BellNav(size: Dp = 24.dp, color: Color = Color(0xFF8A8B91)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawArc(
                color = color,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(w * 0.22f, w * 0.18f),
                size = Size(w * 0.56f, w * 0.52f),
                style = s,
            )
            drawLine(color, Offset(w * 0.22f, w * 0.44f), Offset(w * 0.18f, w * 0.72f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.78f, w * 0.44f), Offset(w * 0.82f, w * 0.72f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.14f, w * 0.72f), Offset(w * 0.86f, w * 0.72f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            drawArc(
                color = color,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(w * 0.40f, w * 0.72f),
                size = Size(w * 0.20f, w * 0.14f),
                style = s,
            )
        }
    }

    @Composable
    fun UserNav(size: Dp = 24.dp, color: Color = Color(0xFF8A8B91)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round)
            drawCircle(color, w * 0.18f, Offset(w * 0.50f, w * 0.34f), style = s)
            drawArc(
                color = color,
                startAngle = 195f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(w * 0.18f, w * 0.58f),
                size = Size(w * 0.64f, w * 0.44f),
                style = s,
            )
        }
    }

    @Composable
    fun SearchMagnifier(size: Dp = 20.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.095f, cap = StrokeCap.Round)
            drawCircle(color, w * 0.28f, Offset(w * 0.44f, w * 0.44f), style = s)
            drawLine(color, Offset(w * 0.65f, w * 0.65f), Offset(w * 0.86f, w * 0.86f), strokeWidth = w * 0.095f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun EmptyProjectGraphic(size: Dp = 76.dp) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.035f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = Color(0xFF161823),
                topLeft = Offset(w * 0.08f, w * 0.16f),
                size = Size(w * 0.72f, w * 0.52f),
                cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                style = s,
            )
            val play = Path().apply {
                moveTo(w * 0.38f, w * 0.33f)
                lineTo(w * 0.53f, w * 0.42f)
                lineTo(w * 0.38f, w * 0.51f)
                close()
            }
            drawPath(play, color = Color(0xFFD0D2D8))
            // Small scissors at bottom-right corner
            drawCircle(Color(0xFF161823), w * 0.06f, Offset(w * 0.72f, w * 0.75f), style = s)
            drawCircle(Color(0xFF161823), w * 0.06f, Offset(w * 0.90f, w * 0.75f), style = s)
            drawLine(Color(0xFF161823), Offset(w * 0.76f, w * 0.70f), Offset(w * 0.90f, w * 0.50f), strokeWidth = w * 0.035f, cap = StrokeCap.Round)
            drawLine(Color(0xFF161823), Offset(w * 0.86f, w * 0.70f), Offset(w * 0.72f, w * 0.50f), strokeWidth = w * 0.035f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun ListManageIcon(size: Dp = 24.dp, color: Color = Color(0xFF161823)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val sw = w * 0.085f
            drawLine(color, Offset(w * 0.14f, w * 0.28f), Offset(w * 0.76f, w * 0.28f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.14f, w * 0.52f), Offset(w * 0.62f, w * 0.52f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.14f, w * 0.76f), Offset(w * 0.50f, w * 0.76f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.66f, w * 0.82f), Offset(w * 0.88f, w * 0.60f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun HeartOutline(size: Dp = 28.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val path = Path().apply {
                moveTo(w * 0.50f, w * 0.82f)
                cubicTo(w * 0.15f, w * 0.56f, w * 0.10f, w * 0.26f, w * 0.31f, w * 0.20f)
                cubicTo(w * 0.42f, w * 0.17f, w * 0.50f, w * 0.28f, w * 0.50f, w * 0.33f)
                cubicTo(w * 0.50f, w * 0.28f, w * 0.58f, w * 0.17f, w * 0.69f, w * 0.20f)
                cubicTo(w * 0.90f, w * 0.26f, w * 0.85f, w * 0.56f, w * 0.50f, w * 0.82f)
                close()
            }
            drawPath(path, color = color, style = s)
        }
    }

    @Composable
    fun CommentBubbleOutline(size: Dp = 28.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawCircle(color, radius = w * 0.34f, center = Offset(w * 0.50f, w * 0.48f), style = s)
            val tail = Path().apply {
                moveTo(w * 0.68f, w * 0.74f)
                lineTo(w * 0.80f, w * 0.84f)
                lineTo(w * 0.58f, w * 0.80f)
            }
            drawPath(tail, color = color, style = s)
        }
    }

    @Composable
    fun BookmarkRibbonOutline(size: Dp = 28.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val path = Path().apply {
                moveTo(w * 0.24f, w * 0.16f)
                lineTo(w * 0.76f, w * 0.16f)
                lineTo(w * 0.76f, w * 0.84f)
                lineTo(w * 0.50f, w * 0.68f)
                lineTo(w * 0.24f, w * 0.84f)
                close()
            }
            drawPath(path, color = color, style = s)
        }
    }

    @Composable
    fun ThreeDotsHorizontal(size: Dp = 24.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val r = w * 0.08f
            drawCircle(color, r, Offset(w * 0.25f, w * 0.50f))
            drawCircle(color, r, Offset(w * 0.50f, w * 0.50f))
            drawCircle(color, r, Offset(w * 0.75f, w * 0.50f))
        }
    }

    @Composable
    fun ExpandFrameSmall(size: Dp = 18.dp) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            drawRoundRect(
                color = Color(0x88000000),
                size = Size(w, w),
                cornerRadius = CornerRadius(w * 0.22f, w * 0.22f),
            )
            val sw = w * 0.09f
            // Top-right corner bracket
            drawLine(Color.White, Offset(w * 0.52f, w * 0.26f), Offset(w * 0.74f, w * 0.26f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(Color.White, Offset(w * 0.74f, w * 0.26f), Offset(w * 0.74f, w * 0.48f), strokeWidth = sw, cap = StrokeCap.Round)
            // Bottom-left corner bracket
            drawLine(Color.White, Offset(w * 0.26f, w * 0.52f), Offset(w * 0.26f, w * 0.74f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(Color.White, Offset(w * 0.26f, w * 0.74f), Offset(w * 0.48f, w * 0.74f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun CloudSpaceBadgeIcon(size: Dp = 15.dp, color: Color = Color(0xFF00C2D1)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val cloud = Path().apply {
                moveTo(w * 0.25f, w * 0.74f)
                lineTo(w * 0.76f, w * 0.74f)
                cubicTo(w * 0.92f, w * 0.74f, w * 0.94f, w * 0.48f, w * 0.78f, w * 0.44f)
                cubicTo(w * 0.74f, w * 0.22f, w * 0.42f, w * 0.20f, w * 0.34f, w * 0.40f)
                cubicTo(w * 0.14f, w * 0.40f, w * 0.10f, w * 0.74f, w * 0.25f, w * 0.74f)
                close()
            }
            drawPath(cloud, color = color, style = s)
        }
    }

    @Composable
    fun QuestionCircleOutline(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawCircle(color, radius = w * 0.40f, center = Offset(w * 0.50f, w * 0.50f), style = s)
            val q = Path().apply {
                moveTo(w * 0.40f, w * 0.38f)
                cubicTo(w * 0.40f, w * 0.26f, w * 0.62f, w * 0.26f, w * 0.60f, w * 0.40f)
                cubicTo(w * 0.59f, w * 0.48f, w * 0.50f, w * 0.50f, w * 0.50f, w * 0.58f)
            }
            drawPath(q, color = color, style = s)
            drawCircle(color, radius = w * 0.045f, center = Offset(w * 0.50f, w * 0.70f))
        }
    }

    @Composable
    fun EditorActionIcon(action: String, size: Dp = 24.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
                drawLine(color, Offset(w * x1, w * y1), Offset(w * x2, w * y2), strokeWidth = s.width, cap = StrokeCap.Round)
            }
            fun path(vararg points: Pair<Float, Float>, closed: Boolean = false) {
                val p = Path().apply {
                    points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(w * x, w * y) else lineTo(w * x, w * y) }
                    if (closed) close()
                }
                drawPath(p, color, style = s)
            }
            when (action) {
                "volume" -> {
                    path(.12f to .38f, .28f to .38f, .48f to .20f, .48f to .80f, .28f to .62f, .12f to .62f, closed = true)
                    drawArc(color, -55f, 110f, false, Offset(w * .44f, w * .24f), Size(w * .42f, w * .52f), style = s)
                }
                "filter" -> {
                    drawCircle(color, w * .22f, Offset(w * .40f, w * .39f), style = s)
                    drawCircle(color, w * .22f, Offset(w * .60f, w * .39f), style = s)
                    drawCircle(color, w * .22f, Offset(w * .50f, w * .61f), style = s)
                }
                "adjust" -> {
                    line(.18f, .25f, .82f, .25f); line(.18f, .50f, .82f, .50f); line(.18f, .75f, .82f, .75f)
                    drawCircle(color, w * .085f, Offset(w * .37f, w * .25f))
                    drawCircle(color, w * .085f, Offset(w * .65f, w * .50f))
                    drawCircle(color, w * .085f, Offset(w * .43f, w * .75f))
                }
                "transform" -> {
                    drawRoundRect(color, Offset(w * .26f, w * .26f), Size(w * .48f, w * .48f), CornerRadius(w * .05f), style = s)
                    drawArc(color, 200f, 230f, false, Offset(w * .10f, w * .10f), Size(w * .80f, w * .80f), style = s)
                    path(.66f to .09f, .80f to .11f, .79f to .26f)
                }
                "opacity" -> {
                    val drop = Path().apply { moveTo(w * .50f, w * .12f); cubicTo(w * .39f, w * .31f, w * .21f, w * .48f, w * .21f, w * .62f); cubicTo(w * .21f, w * .99f, w * .79f, w * .99f, w * .79f, w * .62f); cubicTo(w * .79f, w * .48f, w * .61f, w * .31f, w * .50f, w * .12f); close() }
                    drawPath(drop, color, style = s); line(.25f, .62f, .75f, .62f)
                }
                "reverse" -> {
                    line(.18f, .20f, .18f, .80f)
                    path(.78f to .22f, .35f to .50f, .78f to .78f, closed = true)
                }
                "freeze" -> {
                    line(.50f, .12f, .50f, .88f); line(.17f, .31f, .83f, .69f); line(.17f, .69f, .83f, .31f)
                    path(.38f to .22f, .50f to .32f, .62f to .22f); path(.38f to .78f, .50f to .68f, .62f to .78f)
                }
                "mask" -> {
                    drawCircle(color, w * .34f, Offset(w * .50f, w * .50f), style = s)
                    line(.50f, .18f, .50f, .82f); line(.58f, .37f, .72f, .37f); line(.58f, .50f, .78f, .50f); line(.58f, .63f, .72f, .63f)
                }
                "duplicate" -> {
                    drawRoundRect(color, Offset(w * .14f, w * .14f), Size(w * .50f, w * .50f), CornerRadius(w * .06f), style = s)
                    drawRoundRect(color, Offset(w * .36f, w * .36f), Size(w * .50f, w * .50f), CornerRadius(w * .06f), style = s)
                }
                "record" -> {
                    drawRoundRect(color, Offset(w * .37f, w * .13f), Size(w * .26f, w * .49f), CornerRadius(w * .13f), style = s)
                    drawArc(color, 0f, 180f, false, Offset(w * .24f, w * .36f), Size(w * .52f, w * .40f), style = s)
                    line(.50f, .76f, .50f, .88f); line(.34f, .88f, .66f, .88f)
                }
                "extract" -> {
                    drawRoundRect(color, Offset(w * .10f, w * .20f), Size(w * .48f, w * .52f), CornerRadius(w * .05f), style = s)
                    line(.48f, .50f, .88f, .50f); path(.75f to .37f, .88f to .50f, .75f to .63f)
                }
            }
        }
    }

    @Composable
    fun SpeakerMuteIcon(size: Dp = 20.dp, color: Color = Color(0xFFD0D2D8)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val spk = Path().apply {
                moveTo(w * 0.16f, w * 0.40f)
                lineTo(w * 0.34f, w * 0.40f)
                lineTo(w * 0.56f, w * 0.22f)
                lineTo(w * 0.56f, w * 0.78f)
                lineTo(w * 0.34f, w * 0.60f)
                lineTo(w * 0.16f, w * 0.60f)
                close()
            }
            drawPath(spk, color = color, style = s)
            drawLine(color, Offset(w * 0.70f, w * 0.36f), Offset(w * 0.70f, w * 0.64f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.82f, w * 0.28f), Offset(w * 0.82f, w * 0.72f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun PencilCoverIcon(size: Dp = 18.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val pen = Path().apply {
                moveTo(w * 0.22f, w * 0.78f)
                lineTo(w * 0.30f, w * 0.54f)
                lineTo(w * 0.66f, w * 0.18f)
                lineTo(w * 0.82f, w * 0.34f)
                lineTo(w * 0.46f, w * 0.70f)
                close()
            }
            drawPath(pen, color = color, style = s)
            drawLine(color, Offset(w * 0.20f, w * 0.84f), Offset(w * 0.80f, w * 0.84f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun SplitClipIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val sw = w * 0.085f
            // Left bracket [
            drawLine(color, Offset(w * 0.22f, w * 0.24f), Offset(w * 0.36f, w * 0.24f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.36f, w * 0.24f), Offset(w * 0.36f, w * 0.76f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.22f, w * 0.76f), Offset(w * 0.36f, w * 0.76f), strokeWidth = sw, cap = StrokeCap.Round)
            // Right bracket ]
            drawLine(color, Offset(w * 0.78f, w * 0.24f), Offset(w * 0.64f, w * 0.24f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.64f, w * 0.24f), Offset(w * 0.64f, w * 0.76f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.78f, w * 0.76f), Offset(w * 0.64f, w * 0.76f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun SpeedometerIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawArc(
                color = color,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(w * 0.14f, w * 0.14f),
                size = Size(w * 0.72f, w * 0.72f),
                style = s,
            )
            drawCircle(color, radius = w * 0.08f, center = Offset(w * 0.50f, w * 0.54f), style = s)
            drawLine(color, Offset(w * 0.55f, w * 0.49f), Offset(w * 0.74f, w * 0.30f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun SpeedNormalGraphIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val sw = w * 0.085f
            drawLine(color, Offset(w * 0.20f, w * 0.20f), Offset(w * 0.20f, w * 0.80f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.20f, w * 0.80f), Offset(w * 0.82f, w * 0.80f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.24f, w * 0.76f), Offset(w * 0.76f, w * 0.28f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun SpeedCurveGraphIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawLine(color, Offset(w * 0.18f, w * 0.20f), Offset(w * 0.18f, w * 0.80f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.18f, w * 0.80f), Offset(w * 0.84f, w * 0.80f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
            val curve = Path().apply {
                moveTo(w * 0.24f, w * 0.66f)
                lineTo(w * 0.44f, w * 0.38f)
                lineTo(w * 0.62f, w * 0.62f)
                lineTo(w * 0.82f, w * 0.30f)
            }
            drawPath(curve, color = color, style = s)
        }
    }

    @Composable
    fun AnimationBoxIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.16f, w * 0.18f),
                size = Size(w * 0.68f, w * 0.64f),
                cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                style = s,
            )
            val tri = Path().apply {
                moveTo(w * 0.42f, w * 0.36f)
                lineTo(w * 0.62f, w * 0.50f)
                lineTo(w * 0.42f, w * 0.64f)
                close()
            }
            drawPath(tri, color = color, style = s)
        }
    }

    @Composable
    fun TrashBinIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawLine(color, Offset(w * 0.18f, w * 0.26f), Offset(w * 0.82f, w * 0.26f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.38f, w * 0.16f), Offset(w * 0.62f, w * 0.16f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.26f, w * 0.26f),
                size = Size(w * 0.48f, w * 0.58f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
                style = s,
            )
        }
    }

    @Composable
    fun OverlayLayerIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.16f, w * 0.18f),
                size = Size(w * 0.68f, w * 0.64f),
                cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                style = s,
            )
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.28f, w * 0.30f),
                size = Size(w * 0.44f, w * 0.40f),
                cornerRadius = CornerRadius(w * 0.05f, w * 0.05f),
                style = s,
            )
        }
    }

    @Composable
    fun AspectRatioBoxIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.18f, w * 0.18f),
                size = Size(w * 0.64f, w * 0.64f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
                style = s,
            )
        }
    }

    @Composable
    fun DoubleChevronLeftIcon(size: Dp = 20.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val p1 = Path().apply {
                moveTo(w * 0.52f, w * 0.24f)
                lineTo(w * 0.26f, w * 0.50f)
                lineTo(w * 0.52f, w * 0.76f)
            }
            val p2 = Path().apply {
                moveTo(w * 0.78f, w * 0.24f)
                lineTo(w * 0.52f, w * 0.50f)
                lineTo(w * 0.78f, w * 0.76f)
            }
            drawPath(p1, color = color, style = s)
            drawPath(p2, color = color, style = s)
        }
    }

    /**
     * Exact yellow Bezier curve thumbnail inside a 64x64 rounded dark card for Kurva Kecepatan!
     */
    @Composable
    fun SpeedCurvePresetCardIcon(presetName: String, size: Dp = 56.dp) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val dashColor = Color(0xFF42424A)
            // Horizontal dashed guide lines
            for (ry in listOf(0.28f, 0.50f, 0.72f)) {
                drawLine(dashColor, Offset(w * 0.10f, h * ry), Offset(w * 0.90f, h * ry), strokeWidth = 1.5f)
            }
            val yellow = Color(0xFFEAB308)
            val stroke = Stroke(width = w * 0.055f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (presetName) {
                "Tidak Ada" -> {
                    val s = Stroke(width = w * 0.06f, cap = StrokeCap.Round)
                    drawCircle(Color(0xFF9E9FA8), radius = w * 0.22f, center = Offset(w * 0.50f, h * 0.50f), style = s)
                    drawLine(Color(0xFF9E9FA8), Offset(w * 0.35f, h * 0.35f), Offset(w * 0.65f, h * 0.65f), strokeWidth = w * 0.06f)
                }
                "Flash In" -> {
                    val p = Path().apply {
                        moveTo(w * 0.10f, h * 0.22f)
                        lineTo(w * 0.90f, h * 0.68f)
                    }
                    drawPath(p, color = yellow, style = stroke)
                }
                "Montase" -> {
                    val p = Path().apply {
                        moveTo(w * 0.10f, h * 0.52f)
                        cubicTo(w * 0.28f, h * 0.50f, w * 0.36f, h * 0.16f, w * 0.48f, h * 0.20f)
                        cubicTo(w * 0.58f, h * 0.24f, w * 0.62f, h * 0.84f, w * 0.70f, h * 0.82f)
                        cubicTo(w * 0.76f, h * 0.80f, w * 0.78f, h * 0.50f, w * 0.90f, h * 0.50f)
                    }
                    drawPath(p, color = yellow, style = stroke)
                }
                "Pahlawan" -> {
                    val p = Path().apply {
                        moveTo(w * 0.10f, h * 0.50f)
                        cubicTo(w * 0.22f, h * 0.20f, w * 0.34f, h * 0.20f, w * 0.42f, h * 0.50f)
                        cubicTo(w * 0.46f, h * 0.78f, w * 0.54f, h * 0.78f, w * 0.58f, h * 0.50f)
                        cubicTo(w * 0.66f, h * 0.20f, w * 0.78f, h * 0.20f, w * 0.90f, h * 0.50f)
                    }
                    drawPath(p, color = yellow, style = stroke)
                }
                "Peluru" -> {
                    val p = Path().apply {
                        moveTo(w * 0.10f, h * 0.28f)
                        lineTo(w * 0.34f, h * 0.28f)
                        cubicTo(w * 0.42f, h * 0.28f, w * 0.44f, h * 0.82f, w * 0.50f, h * 0.82f)
                        cubicTo(w * 0.56f, h * 0.82f, w * 0.58f, h * 0.28f, w * 0.66f, h * 0.28f)
                        lineTo(w * 0.90f, h * 0.28f)
                    }
                    drawPath(p, color = yellow, style = stroke)
                }
                else -> { // Potongan Lompat
                    val p = Path().apply {
                        moveTo(w * 0.10f, h * 0.72f)
                        lineTo(w * 0.36f, h * 0.72f)
                        cubicTo(w * 0.44f, h * 0.72f, w * 0.46f, h * 0.18f, w * 0.52f, h * 0.18f)
                        cubicTo(w * 0.58f, h * 0.18f, w * 0.60f, h * 0.72f, w * 0.68f, h * 0.72f)
                        lineTo(w * 0.90f, h * 0.72f)
                    }
                    drawPath(p, color = yellow, style = stroke)
                }
            }
        }
    }

    @Composable
    fun TextT(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawLine(color, Offset(w * 0.22f, w * 0.22f), Offset(w * 0.78f, w * 0.22f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.50f, w * 0.22f), Offset(w * 0.50f, w * 0.80f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.12f, w * 0.12f),
                size = Size(w * 0.76f, w * 0.76f),
                cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                style = s,
            )
        }
    }

    @Composable
    fun MagicStar(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val star = Path().apply {
                moveTo(w * 0.50f, w * 0.14f)
                lineTo(w * 0.60f, w * 0.38f)
                lineTo(w * 0.86f, w * 0.40f)
                lineTo(w * 0.66f, w * 0.57f)
                lineTo(w * 0.72f, w * 0.84f)
                lineTo(w * 0.50f, w * 0.68f)
                lineTo(w * 0.28f, w * 0.84f)
                lineTo(w * 0.34f, w * 0.57f)
                lineTo(w * 0.14f, w * 0.40f)
                lineTo(w * 0.40f, w * 0.38f)
                close()
            }
            drawPath(star, color = color, style = s)
        }
    }

    @Composable
    fun AudioNote(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawCircle(color, radius = w * 0.36f, center = Offset(w * 0.50f, w * 0.50f), style = s)
            drawCircle(color, radius = w * 0.10f, center = Offset(w * 0.44f, w * 0.58f), style = s)
            drawLine(color, Offset(w * 0.54f, w * 0.58f), Offset(w * 0.54f, w * 0.34f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.54f, w * 0.34f), Offset(w * 0.66f, w * 0.40f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun SparkleRetouch(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawCircle(color, radius = w * 0.22f, center = Offset(w * 0.40f, w * 0.40f), style = s)
            drawCircle(color, radius = w * 0.22f, center = Offset(w * 0.60f, w * 0.40f), style = s)
            drawCircle(color, radius = w * 0.22f, center = Offset(w * 0.50f, w * 0.58f), style = s)
        }
    }

    @Composable
    fun PlayTriangle(size: Dp = 20.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val tri = Path().apply {
                moveTo(w * 0.28f, w * 0.20f)
                lineTo(w * 0.78f, w * 0.50f)
                lineTo(w * 0.28f, w * 0.80f)
                close()
            }
            drawPath(tri, color = color, style = s)
        }
    }

    @Composable
    fun PauseBars(size: Dp = 20.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val sw = w * 0.14f
            drawLine(color, Offset(w * 0.34f, w * 0.22f), Offset(w * 0.34f, w * 0.78f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.66f, w * 0.22f), Offset(w * 0.66f, w * 0.78f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun UndoArrow(size: Dp = 18.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val p = Path().apply {
                moveTo(w * 0.44f, w * 0.22f)
                lineTo(w * 0.22f, w * 0.40f)
                lineTo(w * 0.44f, w * 0.58f)
            }
            drawPath(p, color = color, style = s)
            drawArc(
                color = color,
                startAngle = 270f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(w * 0.22f, w * 0.40f),
                size = Size(w * 0.56f, w * 0.40f),
                style = s,
            )
        }
    }

    @Composable
    fun RedoArrow(size: Dp = 18.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val p = Path().apply {
                moveTo(w * 0.56f, w * 0.22f)
                lineTo(w * 0.78f, w * 0.40f)
                lineTo(w * 0.56f, w * 0.58f)
            }
            drawPath(p, color = color, style = s)
            drawArc(
                color = color,
                startAngle = 270f,
                sweepAngle = -180f,
                useCenter = false,
                topLeft = Offset(w * 0.22f, w * 0.40f),
                size = Size(w * 0.56f, w * 0.40f),
                style = s,
            )
        }
    }

    @Composable
    fun ExpandCorner(size: Dp = 18.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val sw = w * 0.095f
            // Top-left corner
            drawLine(color, Offset(w * 0.18f, w * 0.38f), Offset(w * 0.18f, w * 0.18f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.18f, w * 0.18f), Offset(w * 0.38f, w * 0.18f), strokeWidth = sw, cap = StrokeCap.Round)
            // Top-right corner
            drawLine(color, Offset(w * 0.62f, w * 0.18f), Offset(w * 0.82f, w * 0.18f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.82f, w * 0.18f), Offset(w * 0.82f, w * 0.38f), strokeWidth = sw, cap = StrokeCap.Round)
            // Bottom-left corner
            drawLine(color, Offset(w * 0.18f, w * 0.62f), Offset(w * 0.18f, w * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.18f, w * 0.82f), Offset(w * 0.38f, w * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
            // Bottom-right corner
            drawLine(color, Offset(w * 0.62f, w * 0.82f), Offset(w * 0.82f, w * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.82f, w * 0.62f), Offset(w * 0.82f, w * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun TransportOnOverlayIcon(size: Dp = 20.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.15f, w * 0.18f),
                size = Size(w * 0.50f, w * 0.45f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
                style = s,
            )
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.35f, w * 0.38f),
                size = Size(w * 0.50f, w * 0.45f),
                cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
                style = s,
            )
        }
    }

    @Composable
    fun KeyframeDiamondPlusIcon(size: Dp = 20.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val d = Path().apply {
                moveTo(w * 0.40f, w * 0.18f)
                lineTo(w * 0.65f, w * 0.48f)
                lineTo(w * 0.40f, w * 0.78f)
                lineTo(w * 0.15f, w * 0.48f)
                close()
            }
            drawPath(d, color = color, style = s)
            drawLine(color, Offset(w * 0.72f, w * 0.48f), Offset(w * 0.90f, w * 0.48f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.81f, w * 0.39f), Offset(w * 0.81f, w * 0.57f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun TextAddAIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val sw = w * 0.09f
            // Left leg of A
            drawLine(color, Offset(w * 0.36f, w * 0.20f), Offset(w * 0.18f, w * 0.78f), strokeWidth = sw, cap = StrokeCap.Round)
            // Right leg of A
            drawLine(color, Offset(w * 0.36f, w * 0.20f), Offset(w * 0.54f, w * 0.78f), strokeWidth = sw, cap = StrokeCap.Round)
            // Crossbar of A
            drawLine(color, Offset(w * 0.24f, w * 0.58f), Offset(w * 0.48f, w * 0.58f), strokeWidth = sw, cap = StrokeCap.Round)
            // Plus '+' on the right
            drawLine(color, Offset(w * 0.68f, w * 0.44f), Offset(w * 0.88f, w * 0.44f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.78f, w * 0.34f), Offset(w * 0.78f, w * 0.54f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun PeeledStickerIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val p = Path().apply {
                moveTo(w * 0.20f, w * 0.20f)
                lineTo(w * 0.80f, w * 0.20f)
                lineTo(w * 0.80f, w * 0.55f)
                lineTo(w * 0.55f, w * 0.80f)
                lineTo(w * 0.20f, w * 0.80f)
                close()
            }
            drawPath(p, color = color, style = s)
            drawLine(color, Offset(w * 0.55f, w * 0.80f), Offset(w * 0.55f, w * 0.55f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.55f, w * 0.55f), Offset(w * 0.80f, w * 0.55f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun TextTemplateCardIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.16f, w * 0.18f),
                size = Size(w * 0.68f, w * 0.64f),
                cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                style = s,
            )
            // Letter A inside
            val sw = w * 0.08f
            drawLine(color, Offset(w * 0.50f, w * 0.32f), Offset(w * 0.38f, w * 0.66f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.50f, w * 0.32f), Offset(w * 0.62f, w * 0.66f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.42f, w * 0.54f), Offset(w * 0.58f, w * 0.54f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun AutoLyricsIcon(size: Dp = 22.dp, color: Color = Color.White) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val sw = w * 0.085f
            // Left bracket `[`
            drawLine(color, Offset(w * 0.28f, w * 0.22f), Offset(w * 0.18f, w * 0.22f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.18f, w * 0.22f), Offset(w * 0.18f, w * 0.78f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.18f, w * 0.78f), Offset(w * 0.28f, w * 0.78f), strokeWidth = sw, cap = StrokeCap.Round)
            // Right bracket `]`
            drawLine(color, Offset(w * 0.72f, w * 0.22f), Offset(w * 0.82f, w * 0.22f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.82f, w * 0.22f), Offset(w * 0.82f, w * 0.78f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.82f, w * 0.78f), Offset(w * 0.72f, w * 0.78f), strokeWidth = sw, cap = StrokeCap.Round)
            // Musical note in center
            drawCircle(color, radius = w * 0.08f, center = Offset(w * 0.45f, w * 0.64f))
            drawLine(color, Offset(w * 0.53f, w * 0.64f), Offset(w * 0.53f, w * 0.36f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.53f, w * 0.36f), Offset(w * 0.64f, w * 0.42f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }

    @Composable
    fun TikTokLogo(size: Dp = 20.dp) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val note = Path().apply {
                moveTo(w * 0.52f, w * 0.18f)
                cubicTo(w * 0.60f, w * 0.32f, w * 0.72f, w * 0.38f, w * 0.82f, w * 0.40f)
                lineTo(w * 0.82f, w * 0.55f)
                cubicTo(w * 0.70f, w * 0.54f, w * 0.60f, w * 0.48f, w * 0.52f, w * 0.42f)
                lineTo(w * 0.52f, w * 0.68f)
                cubicTo(w * 0.52f, w * 0.82f, w * 0.38f, w * 0.88f, w * 0.26f, w * 0.80f)
                cubicTo(w * 0.16f, w * 0.72f, w * 0.18f, w * 0.56f, w * 0.30f, w * 0.52f)
                cubicTo(w * 0.36f, w * 0.50f, w * 0.42f, w * 0.52f, w * 0.46f, w * 0.55f)
                lineTo(w * 0.46f, w * 0.18f)
                close()
            }
            drawPath(note, color = Color(0xFF00F2FE))
            drawPath(note, color = Color(0xFFFE2C55))
            drawPath(note, color = Color.White)
        }
    }

    @Composable
    fun FacebookLogo(size: Dp = 20.dp) {
        Box(
            Modifier.size(size).clip(CircleShape).background(Color(0xFF1877F2)),
            contentAlignment = Alignment.Center,
        ) {
            Text("f", color = Color.White, fontSize = (size.value * 0.75f).sp, fontWeight = FontWeight.ExtraBold)
        }
    }

    @Composable
    fun EmailLogo(size: Dp = 20.dp, color: Color = Color(0xFF1E2028)) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.12f, w * 0.22f),
                size = Size(w * 0.76f, w * 0.56f),
                cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                style = s,
            )
            val flap = Path().apply {
                moveTo(w * 0.15f, w * 0.26f)
                lineTo(w * 0.50f, w * 0.52f)
                lineTo(w * 0.85f, w * 0.26f)
            }
            drawPath(flap, color = color, style = s)
        }
    }
}
