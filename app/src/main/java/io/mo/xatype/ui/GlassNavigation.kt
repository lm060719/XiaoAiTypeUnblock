// Navigation optics adapted from xiaoai-plug's GlassNavBar, based on Apache-2.0 Miuix examples.
package io.mo.xatype.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.colorControls
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.material.EdgeLightSource
import top.yukonga.miuix.kmp.material.EdgePeak
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.edgeStroke
import top.yukonga.miuix.kmp.material.rememberTiltLightState
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val BarHeight = 64.dp
private val TabInset = 4.dp
private val TabIconSize = 22.dp
private val TabLabelSize = 11.sp
private val TabLabelGap = 1.dp
private val BarBlur = 4.dp
private val BarRefraction = 24.dp
private val IndicatorRefractionHeight = 10.dp
private val IndicatorRefractionAmount = 14.dp
private val IndicatorShadowRadius = 8.dp
private val BarPressExpansion = 16.dp
private val DetachDistance = 32.dp
private const val IndicatorPressExpansion = 78f / 56f - 1f
private const val DropStretch = 0.55f
private const val DropPinch = 0.22f
private val SlideSpring = spring<Float>(dampingRatio = 1f, stiffness = 380f)
private val PressSpring = spring<Float>(dampingRatio = 0.7f, stiffness = 380f)
private val DropRecoil = spring<Float>(dampingRatio = 0.3f, stiffness = 340f)
private val DropReturn = spring<Offset>(dampingRatio = 0.55f, stiffness = 260f)
private val GlassRim = EdgeStroke(
    width = 1.dp,
    bevel = 2.dp,
    color = Color.White.copy(alpha = 0.12f),
    primary = EdgeLightSource(0.12f, -0.3f, -0.05f, intensity = 0.75f),
    secondary = EdgeLightSource(0.5f, 0.8f, -0.5f, intensity = 0.3f),
    peak = EdgePeak.Dual,
)

@Composable
internal fun GlassNavigation(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop?,
    blurred: Boolean,
    modifier: Modifier,
) {
    if (items.isEmpty()) return
    val dark = isSystemInDarkTheme()
    val colors = MiuixTheme.colorScheme
    val container = colors.surfaceContainer
    val tint = container.copy(alpha = 0.4f)
    val restingIndicator = if (dark) Color.White else Color.Black
    val view = LocalView.current
    val activate by rememberUpdatedState { index: Int ->
        if (index != selectedIndex) {
            SettingsKit.tickHaptic(view)
            onSelect(index)
        }
    }

    BoxWithConstraints(modifier) {
        val slotWidth = (maxWidth - TabInset * 2).coerceAtLeast(0.dp) / items.size
        val density = LocalDensity.current
        val slotPx = with(density) { slotWidth.toPx() }
        val detachPx = with(density) { DetachDistance.toPx() }
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
        val motionScope = rememberCoroutineScope()
        val indicator = remember { Animatable(selectedIndex.toFloat()) }
        val dropStretch = remember { Animatable(1f) }
        var dragPosition by remember { mutableFloatStateOf(Float.NaN) }
        var releasePosition by remember { mutableFloatStateOf(Float.NaN) }
        var releaseVelocity by remember { mutableFloatStateOf(0f) }
        var pullOffset by remember { mutableStateOf(Offset.Zero) }
        var detached by remember { mutableStateOf(false) }
        var returnDrop by remember { mutableStateOf<Job?>(null) }
        var recoilDrop by remember { mutableStateOf<Job?>(null) }
        var fingerDown by remember { mutableStateOf(false) }
        val dragging by remember { derivedStateOf { dragPosition.isFinite() } }
        val press = animateFloatAsState(
            targetValue = if (fingerDown || dragging || indicator.isRunning || detached) 1f else 0f,
            animationSpec = PressSpring,
            label = "glass press",
        )
        val indicatorPosition = {
            when {
                dragPosition.isFinite() -> dragPosition
                releasePosition.isFinite() -> releasePosition
                else -> indicator.value
            }.coerceIn(0f, items.lastIndex.toFloat())
        }

        LaunchedEffect(selectedIndex, dragging) {
            if (!dragging) {
                if (releasePosition.isFinite()) {
                    indicator.snapTo(releasePosition)
                    releasePosition = Float.NaN
                }
                val velocity = releaseVelocity
                releaseVelocity = 0f
                indicator.animateTo(selectedIndex.toFloat(), SlideSpring, initialVelocity = velocity)
            }
        }

        val gestures = Modifier
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    fingerDown = true
                    try {
                        // Observe the press without taking clicks away from the tab below.
                        while (awaitPointerEvent(PointerEventPass.Final).changes.any { it.pressed }) {
                            // The press lasts until the final pointer is lifted.
                        }
                    } finally {
                        fingerDown = false
                    }
                }
            }
            .pointerInput(slotPx, items.size, direction, detachPx) {
                if (slotPx <= 0f) return@pointerInput
                val tracker = VelocityTracker()
                fun finishDrag(commit: Boolean) {
                    releasePosition = dragPosition
                    if (commit && !detached && -pullOffset.y < detachPx / 2f) {
                        releaseVelocity = (tracker.calculateVelocity().x * direction / slotPx).coerceIn(-12f, 12f)
                        activate(dragPosition.roundToInt())
                    }
                    dragPosition = Float.NaN
                    if (pullOffset != Offset.Zero || detached) {
                        returnDrop = motionScope.launch {
                            Animatable(pullOffset, Offset.VectorConverter).animateTo(Offset.Zero, DropReturn) {
                                pullOffset = value
                            }
                            detached = false
                        }
                    }
                }
                detectDragGestures(
                    onDragStart = { point ->
                        returnDrop?.cancel()
                        recoilDrop?.cancel()
                        pullOffset = Offset.Zero
                        detached = false
                        tracker.resetTracking()
                        val x = if (direction > 0f) point.x else size.width - point.x
                        dragPosition = ((x - TabInset.toPx()) / slotPx - 0.5f)
                            .coerceIn(0f, items.lastIndex.toFloat())
                    },
                    onDrag = { change, delta ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (detached) {
                            pullOffset += delta
                        } else {
                            pullOffset = Offset(0f, (pullOffset.y + delta.y).coerceAtMost(0f))
                            dragPosition = (dragPosition + delta.x * direction / slotPx)
                                .coerceIn(0f, items.lastIndex.toFloat())
                            if (-pullOffset.y >= detachPx) {
                                detached = true
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                recoilDrop = motionScope.launch {
                                    dropStretch.snapTo(1f + DropStretch)
                                    dropStretch.animateTo(1f, DropRecoil)
                                }
                            }
                        }
                    },
                    onDragEnd = { finishDrag(commit = true) },
                    onDragCancel = { finishDrag(commit = false) },
                )
            }

        val rimLight = if (backdrop != null) rememberTiltLightState(GlassRim.primary, sensitivity = 0.4f) else null
        val shell = if (backdrop == null) {
            Modifier.background(container, CircleShape)
        } else {
            Modifier.graphicsLayer {
                val scale = 1f + BarPressExpansion.toPx() / size.width.coerceAtLeast(1f) * press.value
                scaleX = scale
                scaleY = scale
            }.navigationGlass(backdrop, blurred, tint)
                .edgeStroke(CircleShape, stroke = { GlassRim.copy(primary = requireNotNull(rimLight).value) })
                .drawWithContent {
                    val progress = press.value
                    if (progress > 0f) {
                        val position = TabInset.toPx() + (indicatorPosition() + 0.5f) * slotPx
                        val center = Offset(if (direction > 0f) position else size.width - position, size.height / 2f)
                        drawRect(
                            Brush.radialGradient(
                                listOf(Color.White.copy(alpha = 0.15f * progress), Color.Transparent),
                                center = center,
                                radius = (size.height * 1.2f).coerceAtLeast(1f),
                            ),
                        )
                    }
                    drawContent()
                }
        }
        val recordedTabs = if (backdrop != null) rememberLayerBackdrop() else null

        // Only these foreground tabs participate in hit testing and accessibility.
        GlassTabRow(
            items = items,
            selectedIndex = selectedIndex,
            onSelect = activate,
            foreground = colors.onSurface,
            selectedColor = if (backdrop == null) colors.primary else colors.onSurface,
            modifier = Modifier.fillMaxWidth()
                .then(gestures)
                .dropShadow(CircleShape, Shadow(radius = 10.dp, color = Color.Black, alpha = if (dark) 0.2f else 0.1f))
                .then(shell),
        )

        if (backdrop != null && recordedTabs != null) {
            // Record the same capsule with accent-colored tabs for the moving lens to sample.
            GlassTabRow(
                items = items,
                selectedIndex = selectedIndex,
                onSelect = null,
                foreground = colors.primary,
                selectedColor = colors.primary,
                modifier = Modifier.matchParentSize()
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(recordedTabs)
                    .navigationGlass(backdrop, blurred, tint),
            )
        }
        val indicatorBackdrop = if (backdrop != null && recordedTabs != null) {
            rememberCombinedBackdrop(backdrop, recordedTabs)
        } else null

        if (slotPx > 0f) {
            Box(Modifier.matchParentSize().padding(TabInset)) {
                val position = Modifier.offset {
                    IntOffset((indicatorPosition() * slotPx).roundToInt(), 0)
                }.width(slotWidth).fillMaxHeight().graphicsLayer {
                    val up = -pullOffset.y
                    val tension = (up / detachPx).coerceIn(0f, 1f)
                    translationX = pullOffset.x
                    translationY = if (detached) pullOffset.y else -up * (0.35f + 0.45f * tension)
                    if (detached) {
                        scaleY = dropStretch.value
                        scaleX = 1f / scaleY
                    } else {
                        scaleY = 1f + DropStretch * tension
                        scaleX = 1f - DropPinch * tension
                    }
                }
                if (indicatorBackdrop == null) {
                    Box(position.background(colors.primary.copy(alpha = 0.12f), CircleShape))
                } else {
                    Box(
                        position
                            .graphicsLayer {
                                val expansion = IndicatorPressExpansion * press.value
                                val stretch = (indicator.velocity / 10f).coerceIn(-0.15f, 0.15f)
                                scaleX = (1f + expansion) / (1f - stretch)
                                scaleY = (1f + expansion) * (1f - stretch)
                            }
                            .drawBackdrop(
                                backdrop = indicatorBackdrop,
                                shape = { CircleShape },
                                effects = {
                                    val progress = press.value.coerceIn(0f, 1f)
                                    lens(
                                        refractionHeight = IndicatorRefractionHeight.toPx() * progress,
                                        refractionAmount = IndicatorRefractionAmount.toPx() * progress,
                                        depthEffect = true,
                                        chromaticAberration = 0.5f,
                                    )
                                },
                                onDrawSurface = {
                                    val progress = press.value.coerceIn(0f, 1f)
                                    drawRect(restingIndicator.copy(alpha = 0.1f * (1f - progress)))
                                    drawRect(Color.Black.copy(alpha = 0.03f * progress))
                                },
                            )
                            .innerShadow(CircleShape) {
                                radius = IndicatorShadowRadius.toPx() * press.value
                                color = Color.Black
                                alpha = 0.15f * press.value
                            }
                            .edgeStroke(CircleShape, stroke = {
                                val progress = press.value
                                if (progress <= 0f) null else GlassRim.copy(
                                    color = GlassRim.color.copy(alpha = 0.12f * progress),
                                    primary = requireNotNull(rimLight).value.copy(intensity = progress),
                                    secondary = GlassRim.secondary.copy(intensity = 0.4f * progress),
                                )
                            }),
                    )
                }
            }
        }
    }
}

private fun Modifier.navigationGlass(
    backdrop: Backdrop,
    blurred: Boolean,
    tint: Color,
) = drawBackdrop(
    backdrop = backdrop,
    shape = { CircleShape },
    effects = {
        val refraction = BarRefraction.toPx()
        padding = maxOf(padding, refraction)
        colorControls(saturation = 1.5f)
        if (blurred) blur(BarBlur.toPx())
        lens(refractionHeight = refraction, refractionAmount = refraction)
    },
    onDrawSurface = { drawRect(tint) },
)

@Composable
private fun GlassTabRow(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    onSelect: ((Int) -> Unit)?,
    foreground: Color,
    selectedColor: Color,
    modifier: Modifier,
) {
    Row(
        modifier.padding(horizontal = TabInset).then(
            if (onSelect != null) Modifier.selectableGroup() else Modifier,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, item ->
            val selected = index == selectedIndex
            val color = if (selected) selectedColor else foreground
            Column(
                Modifier.weight(1f).heightIn(min = BarHeight).then(
                    if (onSelect != null) {
                        Modifier.selectable(
                            selected = selected,
                            interactionSource = null,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        )
                    } else Modifier,
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(TabLabelGap, Alignment.CenterVertically),
            ) {
                Icon(item.icon, contentDescription = if (item.label == null) item.contentDescription else null,
                    modifier = Modifier.size(TabIconSize), tint = color)
                item.label?.let { Text(it, color = color, fontSize = TabLabelSize, textAlign = TextAlign.Center) }
            }
        }
    }
}
