package dev.doorman.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.doorman.Log
import dev.doorman.brief
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A thick, clear piece of glass. In the middle it shows what's behind it as it is; towards the edge that bends inwards, with a little colour,
 * and the rim catches light from the top left. A soft shadow falls in the margin around it.
 */
private const val GLASS = """
uniform shader content;
uniform float2 size;
uniform float margin;
uniform float corner;
uniform float depth;
uniform float bend;
uniform float line;
uniform float shade;
layout(color) uniform half4 tint;
layout(color) uniform half4 rim;

float outside(float2 p, float2 h) {
    float2 q = abs(p) - h + corner;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner;
}

half4 main(float2 at) {
    float2 h = size * 0.5;
    float2 middle = h + margin;
    float2 p = at - middle;
    float d = outside(p, h);
    float s = max(outside(p - float2(0.0, margin * 0.2), h), 0.0);
    half4 shadow = half4(0.0, 0.0, 0.0, half(shade * exp(-5.0 * s * s / (margin * margin))));
    if (d > 1.0) return shadow;

    float2 q = abs(p) - h + corner;
    float2 n = max(q.x, q.y) > 0.0 ? normalize(max(q, 0.0)) * sign(p) : (q.x > q.y ? float2(sign(p.x), 0.0) : float2(0.0, sign(p.y)));
    float t = clamp(1.0 + d / depth, 0.0, 1.0);
    float push = bend * (1.0 - sqrt(1.0 - t * t));
    float2 from = at;
    half4 c = content.eval(from - n * push);
    c.r = content.eval(from - n * push * 0.94).r;
    c.b = content.eval(from - n * push * 1.06).b;
    c = half4(tint.rgb * tint.a, tint.a) + c * (1.0 - tint.a);

    float light = dot(n, float2(-0.5, -0.866));
    float shine = (0.22 + 0.78 * light * light) * (1.0 - smoothstep(0.0, line, abs(d + line * 0.7)));
    c = mix(c, half4(rim.rgb, 1.0), half(shine * rim.a));
    return mix(shadow, c, half(clamp(0.5 - d, 0.0, 1.0)));
}
"""

/** The pages, as something the glass can look through. */
class Behind(internal val layer: GraphicsLayer) { internal var at by mutableStateOf(Offset.Zero) }

@Composable
fun rememberBehind(): Behind { val layer = rememberGraphicsLayer(); return remember(layer) { Behind(layer) } }

/** Towards the end, over [room], the page fades into its [paper], so that text and the bar don't run into each other. */
fun Modifier.behindGlass(b: Behind, paper: Color, room: Dp) = onGloballyPositioned { b.at = it.positionInRoot() }
    .drawWithContent { b.layer.record { this@drawWithContent.drawContent() }; drawLayer(b.layer) }
    .background(paper)
    .drawWithContent {
        drawContent()
        val top = size.height - room.toPx()
        drawRect(Brush.verticalGradient(0f to paper.copy(alpha = 0f), .55f to paper.copy(alpha = .8f), 1f to paper, startY = top), Offset(0f, top), Size(size.width, room.toPx()))
    }

/** Which page is shown, also halfway: 0.5 is between the first and the second. */
val PagerState.place get() = currentPage + currentPageOffsetFraction

private val Top = Color(0xFF1F6455)
private val Low = Color(0xFF0C362D)
private val Quiet = Color(0xFFA3D3C3)

/** How far the lens sticks out of the bar. */
val LensOut = 13.dp

/**
 * The tabs on a solid bar, floating over the pages. A lens of clear glass, a bit larger than the bar, lies over the page that's open. It goes
 * along with a finger that swipes the pages, can be dragged itself, and stretches as it moves.
 */
@Composable
fun GlassBar(tabs: List<Tab>, pager: PagerState, behind: Behind, onTab: (Int) -> Unit, modifier: Modifier = Modifier, canDrag: Boolean = true, up: FocusRequester = FocusRequester.Default) {
    val scope = rememberCoroutineScope()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val shader = remember { runCatching { RuntimeShader(GLASS) }.onFailure { Log.add("no glass: ${it.brief()}") }.getOrNull() }
    val strip = rememberGraphicsLayer()
    val lens = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }

    // The side that leads is quick and the other follows, so the lens gets longer the faster it goes, and wobbles a little as it lands.
    val quick = remember(pager) { Follower(pager.place, .72f, 38f) }
    val slow = remember(pager) { Follower(pager.place, .78f, 20f) }
    LaunchedEffect(pager) {
        val scale = coroutineContext[MotionDurationScale]
        while (true) {
            snapshotFlow { pager.place }.first { !quick.isAt(it) || !slow.isAt(it) }
            var last = withFrameNanos { it }
            while (!quick.isAt(pager.place) || !slow.isAt(pager.place)) withFrameNanos { t ->
                val still = scale?.scaleFactor == 0f // may change while the app is open
                val seconds = ((t - last) / 1e9f).coerceAtMost(.05f); last = t
                quick.follow(pager.place, seconds, still); slow.follow(pager.place, seconds, still)
            }
        }
    }
    val place by remember(quick, slow) { derivedStateOf { (quick.value + slow.value) / 2 } }
    val drag = rememberDraggableState { by -> pager.dispatchRawDelta(by * pager.layoutInfo.pageSize * tabs.size / strip.size.width.coerceAtLeast(1)) }

    Box(
        modifier.widthIn(max = 112.dp * tabs.size).fillMaxWidth()
            .onGloballyPositioned { at = it.positionInRoot() }
            .drawWithContent {
                strip.record { this@drawWithContent.drawContent() }
                drawLayer(strip)

                val step = size.width / tabs.size
                val stretch = min(abs(quick.value - slow.value), 1f)
                val out = LensOut.toPx() * (1 - .35f * stretch)
                val wide = (1 + abs(quick.value - slow.value)) * step + 18.dp.toPx()
                val start = min(quick.value, slow.value) * step - 9.dp.toPx()
                val left = if (rtl) size.width - start - wide else start
                lens(shader, lens, Offset(left, -out), Size(wide, size.height + 2 * out), dark) {
                    translate(behind.at.x - at.x, behind.at.y - at.y) { drawLayer(behind.layer) }
                    drawLayer(strip)
                }
            }
            .background(Brush.verticalGradient(listOf(Top, Low)), CircleShape)
            .draggable(drag, Orientation.Horizontal, enabled = canDrag, reverseDirection = rtl, onDragStopped = { speed ->
                // The page the lens would glide to.
                val to = (pager.place + (speed / 2500f).coerceIn(-.5f, .5f)).roundToInt().coerceIn(tabs.indices)
                scope.launch { pager.animateScrollToPage(to) }
            })
            .selectableGroup().focusGroup(),
    ) {
        Row(Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { i, t ->
                val touch = remember { MutableInteractionSource() }
                val focused by touch.collectIsFocusedAsState()
                Column(
                    // The name goes on the tab itself: Android skips a text that can't be seen, and TalkBack would only say "tab".
                    Modifier.weight(1f).semantics { text = AnnotatedString(t.label) }
                        .drawBehind { if (focused) drawRoundRect(Color.White, Offset(6.dp.toPx(), 6.dp.toPx()), Size(size.width - 12.dp.toPx(), size.height - 12.dp.toPx()), CornerRadius(size.height), Stroke(2.dp.toPx())) }
                        .heightIn(min = 60.dp).focusProperties { this.up = up }
                        .selectable(pager.targetPage == i, touch, null, role = Role.Tab) { onTab(i) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    fun near() = (1 - abs(place - i)).coerceIn(0f, 1f)
                    // The name shows under the open one; the others are only their picture, in the middle.
                    var name by remember { mutableIntStateOf(0) }
                    Box(Modifier.graphicsLayer { translationY = (1 - near()) * name / 2f }) {
                        Icon(t.icon, null, Modifier.graphicsLayer { alpha = 1 - near() }, Quiet)
                        Icon(t.icon, null, Modifier.graphicsLayer { alpha = near() }, Color.White)
                    }
                    Text(t.label, Modifier.clearAndSetSemantics {}.onSizeChanged { name = it.height }.graphicsLayer { alpha = near() }, Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Goes after something that keeps moving, like a weight on a spring. An `Animatable` would lose a frame each time its goal moves, so it would stand still for as long as a finger doesn't. */
private class Follower(at: Float, private val damping: Float, private val stiffness: Float) {
    var value by mutableFloatStateOf(at); private set
    private var speed = 0f
    fun isAt(to: Float) = value == to && speed == 0f
    fun follow(to: Float, seconds: Float, still: Boolean) {
        var at = value
        val steps = ceil(seconds / .004f).toInt()
        repeat(steps) { val dt = seconds / steps; speed += (stiffness * stiffness * (to - at) - 2 * damping * stiffness * speed) * dt; at += speed * dt }
        if (still || abs(to - at) < .0005f && abs(speed) < .01f) { at = to; speed = 0f }
        value = at
    }
}

/** Draws the glass of [size] at [at], over whatever [behind] draws, which is asked in the same coordinates. */
private fun DrawScope.lens(shader: RuntimeShader?, layer: GraphicsLayer, at: Offset, size: Size, dark: Boolean, behind: DrawScope.() -> Unit) {
    val corner = 30.dp.toPx().coerceAtMost(size.minDimension / 2)
    val line = 1.3.dp.toPx()
    if (shader == null || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
        // Without the graphics chip there's nothing to bend with: only its outline.
        drawRoundRect(Color.White.copy(alpha = .14f), at, size, CornerRadius(corner))
        drawRoundRect(Color.White.copy(alpha = .6f), at, size, CornerRadius(corner), Stroke(line))
        return
    }
    val margin = 18.dp.toPx()
    val from = IntOffset((at.x - margin).roundToInt(), (at.y - margin).roundToInt())
    layer.record(size = IntSize((size.width + 2 * margin).roundToInt(), (size.height + 2 * margin).roundToInt())) {
        translate(-from.x.toFloat(), -from.y.toFloat()) { behind() }
    }
    shader.setFloatUniform("size", size.width, size.height)
    shader.setFloatUniform("margin", margin)
    shader.setFloatUniform("corner", corner)
    shader.setFloatUniform("depth", 12.dp.toPx())
    shader.setFloatUniform("bend", 20.dp.toPx())
    shader.setFloatUniform("line", line)
    shader.setFloatUniform("shade", if (dark) .3f else .11f)
    shader.setColorUniform("tint", Color.White.copy(alpha = if (dark) .07f else .1f).toArgb())
    shader.setColorUniform("rim", Color.White.copy(alpha = if (dark) .75f else 1f).toArgb())
    layer.renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    layer.topLeft = from
    drawLayer(layer)
}
