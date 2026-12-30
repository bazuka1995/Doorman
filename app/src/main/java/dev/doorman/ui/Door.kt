package dev.doorman.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private fun arch(size: Size, inset: Float = 0f): Path = Path().apply {
    val w = size.width - 2 * inset
    moveTo(inset, size.height)
    lineTo(inset, inset + w / 2)
    arcTo(androidx.compose.ui.geometry.Rect(inset, inset, inset + w, inset + w), 180f, 180f, false)
    lineTo(inset + w, size.height)
    close()
}

private val ArchShape = androidx.compose.foundation.shape.GenericShape { size, _ -> addPath(arch(size)) }

/**
 * The front door, and the hotspot's switch. Switched on it swings open, and [people] inside stand in the light. With animations
 * turned off in Android it just changes, as those run at no speed at all then.
 */
@Composable
fun Door(on: Boolean, busy: Boolean, people: Int, enabled: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier, width: Dp = 148.dp) {
    val height = width * 1.42f
    // Ajar while it's still switching on, so that a tap is answered at once.
    val target = when { on && !busy -> 1f; busy -> 0.25f; else -> 0f }
    val open by animateFloatAsState(target, spring(dampingRatio = 0.72f, stiffness = 90f), label = "door")
    val frame = MaterialTheme.colorScheme.surfaceContainerHighest
    val edge = MaterialTheme.colorScheme.outlineVariant
    val ground = MaterialTheme.colorScheme.background
    val paint = LocalPaint.current
    val state = when { busy -> "One moment"; on && people == 1 -> "On, 1 device connected"; on -> "On, $people devices connected"; else -> "Off" }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(width, height).clip(ArchShape)
                .toggleable(on, remember { MutableInteractionSource() }, ripple(), enabled && !busy, Role.Switch, onToggle)
                .semantics { contentDescription = "Hotspot"; stateDescription = state },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawPath(arch(size), frame)
                drawPath(arch(size, 9.dp.toPx()), Brush.radialGradient(listOf(Color(0xFFFFF0C9), Lamp, Color(0xFFE9A92E)), Offset(size.width * .62f, size.height * .42f), size.height * .8f))
                drawPath(arch(size, 9.dp.toPx()), Color.Black.copy(alpha = .35f * (1 - open.coerceIn(0f, 1f))))
                drawPath(arch(size, 1f), edge, style = Stroke(1.dp.toPx()))
            }
            // How many are in, beside the open door.
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 20.dp, top = height * .12f).graphicsLayer { alpha = ((open - .5f) * 2).coerceIn(0f, 1f) }.clearAndSetSemantics {},
                horizontalAlignment = Alignment.End,
            ) {
                // It must fit the door, so it doesn't grow with the phone's text size. The line beside the door does.
                val big = with(LocalDensity.current) { (width * .36f).toSp() }
                Text("$people", style = MaterialTheme.typography.displayLarge.copy(fontSize = big, lineHeight = big).numbers, color = Color(0xFF332300))
            }
            Canvas(
                Modifier.fillMaxSize().padding(start = 9.dp, top = 9.dp, end = 9.dp).graphicsLayer {
                    transformOrigin = TransformOrigin(0f, .5f)
                    rotationY = -68f * open
                    cameraDistance = 9f * density
                },
            ) { leaf(open, paint) }
        }
        // The light on the floor outside.
        Canvas(Modifier.size(width * 1.12f, 26.dp)) {
            val side = width.toPx() * .06f
            drawRect(edge, Offset(0f, 0f), Size(size.width, 1.dp.toPx()))
            val light = Path().apply {
                moveTo(side + 9.dp.toPx(), 0f); lineTo(size.width - side - 9.dp.toPx(), 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close()
            }
            drawPath(light, Brush.verticalGradient(listOf(Lamp.copy(alpha = .85f * open.coerceIn(0f, 1f)), ground.copy(alpha = 0f))))
        }
    }
}

private fun DrawScope.leaf(open: Float, paint: Paint) {
    val shade = lerp(paint.leaf, paint.leafOpen, open.coerceIn(0f, 1f))
    val line = paint.line
    drawPath(arch(size), shade)
    val gap = size.width * .13f
    // Two panels: the upper one follows the arch.
    val top = Path().apply {
        val w = size.width - 2 * gap; val low = size.height * .56f
        moveTo(gap, low); lineTo(gap, gap + w / 2)
        arcTo(androidx.compose.ui.geometry.Rect(gap, gap, gap + w, gap + w), 180f, 180f, false)
        lineTo(gap + w, low); close()
    }
    val stroke = Stroke(1.5.dp.toPx())
    drawPath(top, line, style = stroke)
    drawRoundRect(line, Offset(gap, size.height * .64f), Size(size.width - 2 * gap, size.height * .28f), CornerRadius(3.dp.toPx()), stroke)
    drawCircle(paint.deep, 7.dp.toPx(), Offset(size.width - gap * .52f, size.height * .6f + 1.dp.toPx()))
    drawCircle(Lamp, 5.5.dp.toPx(), Offset(size.width - gap * .52f, size.height * .6f))
}
