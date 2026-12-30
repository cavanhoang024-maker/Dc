package com.example.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R

/**
 * High-clarity ambient ocean water caustic backdrop so real transparent glass cards
 * visibly refract light, depth, and color cleanly behind every element.
 */
@Composable
fun LiquidGlassBackdrop(
    modifier: Modifier = Modifier,
    intensity: Float = 0.92f,
    content: @Composable BoxScope.() -> Unit
) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_liquid_backdrop)
    } else null

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DeepOceanBg)
    ) {
        AsyncImage(
            model = R.drawable.img_liquid_backdrop,
            contentDescription = null,
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Crop,
            alpha = intensity,
            modifier = Modifier.fillMaxSize()
        )
        // Luminous refractive orbs + subtle edge vignette for real transparent depth
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0x66040B14),
                        Color(0x28061526),
                        Color(0x70040B14)
                    )
                )
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x4032E6FF), Color.Transparent),
                    center = Offset(size.width * 0.14f, size.height * 0.14f),
                    radius = size.width * 0.72f
                ),
                radius = size.width * 0.72f,
                center = Offset(size.width * 0.14f, size.height * 0.14f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x3600D2E8), Color.Transparent),
                    center = Offset(size.width * 0.86f, size.height * 0.72f),
                    radius = size.width * 0.75f
                ),
                radius = size.width * 0.75f,
                center = Offset(size.width * 0.86f, size.height * 0.72f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x2278B8FF), Color.Transparent),
                    center = Offset(size.width * 0.50f, size.height * 0.42f),
                    radius = size.width * 0.55f
                ),
                radius = size.width * 0.55f,
                center = Offset(size.width * 0.50f, size.height * 0.42f)
            )
        }
        content()
    }
}

/**
 * True transparent clear water-glass modifier ("kính trong suốt thật"):
 * - Ultra-low tint fill (0.18..0.34 alpha) so the backdrop refracts visibly through every panel.
 * - Diagonal optical reflection sheen across the pane.
 * - Crisp double-tone specular glass bevel rim (ice white top-left -> aqua bottom-right).
 */
fun Modifier.liquidGlass(
    shape: Shape = RoundedCornerShape(20.dp),
    alphaFill: Float = 0.28f,
    highlighted: Boolean = false,
    borderWidth: Dp = 1.dp
): Modifier {
    val safeFill = alphaFill.coerceIn(0.12f, 0.58f)
    return this
        .clip(shape)
        .background(
            brush = Brush.linearGradient(
                colors = if (highlighted) {
                    listOf(
                        Color.White.copy(alpha = (safeFill * 0.48f).coerceAtMost(0.24f)),
                        Color(0xFF0A2E46).copy(alpha = safeFill),
                        LiquidCyan.copy(alpha = (safeFill * 0.32f).coerceAtMost(0.16f))
                    )
                } else {
                    listOf(
                        Color.White.copy(alpha = (safeFill * 0.36f).coerceAtMost(0.18f)),
                        Color(0xFF071B2E).copy(alpha = safeFill),
                        Color(0xFF0A2A40).copy(alpha = (safeFill * 0.85f))
                    )
                },
                start = Offset.Zero,
                end = Offset(540f, 540f)
            ),
            shape = shape
        )
        .drawBehind {
            // Subtle glossy specular crest along top glass edge
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (highlighted) 0.24f else 0.15f),
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = size.height * 0.42f
                ),
                cornerRadius = CornerRadius(20.dp.toPx(), 20.dp.toPx())
            )
            // Soft bottom caustic bounce line
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        LiquidCyan.copy(alpha = if (highlighted) 0.14f else 0.06f)
                    ),
                    startY = size.height * 0.65f,
                    endY = size.height
                ),
                cornerRadius = CornerRadius(20.dp.toPx(), 20.dp.toPx())
            )
        }
        .border(
            width = borderWidth,
            brush = Brush.linearGradient(
                colors = if (highlighted) {
                    listOf(
                        Color.White.copy(alpha = 0.78f),
                        LiquidCyan.copy(alpha = 0.65f),
                        Color.White.copy(alpha = 0.18f),
                        AquaGlow.copy(alpha = 0.58f)
                    )
                } else {
                    listOf(
                        Color.White.copy(alpha = 0.52f),
                        IceMist.copy(alpha = 0.14f),
                        Color.White.copy(alpha = 0.08f),
                        LiquidCyan.copy(alpha = 0.34f)
                    )
                },
                start = Offset.Zero,
                end = Offset(420f, 520f)
            ),
            shape = shape
        )
}

@Composable
fun GlassStatusDot(
    color: Color,
    pulsing: Boolean = false,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )
    Canvas(modifier = modifier) {
        val r = size.minDimension / 2f
        if (pulsing) {
            drawCircle(
                color = color.copy(alpha = 0.30f * pulse),
                radius = r * (1.25f + 0.5f * pulse)
            )
        }
        drawCircle(color = color, radius = r * 0.72f)
        drawCircle(
            color = Color.White.copy(alpha = 0.75f),
            radius = r * 0.26f,
            center = Offset(center.x - r * 0.18f, center.y - r * 0.18f)
        )
    }
}

@Composable
fun GlassPillBadge(
    text: String,
    accent: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.14f))
            .border(0.8.dp, accent.copy(alpha = 0.52f), shape)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
