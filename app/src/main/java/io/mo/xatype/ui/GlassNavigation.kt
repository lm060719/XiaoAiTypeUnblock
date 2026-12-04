// Navigation optics adapted from xiaoai-plug's GlassNavBar, based on Apache-2.0 Miuix examples.
package io.mo.xatype.ui

import android.animation.ValueAnimator
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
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
private val BarShadowRadius = 10.dp
private val IndicatorRefractionHeight = 10.dp
private val IndicatorRefractionAmount = 14.dp
private val IndicatorShadowRadius = 8.dp
private val BarPressExpansion = 16.dp
private val BarEdgeTravel = 4.dp
private val DetachDistance = 32.dp
private const val IndicatorPressExpansion = 78f / 56f - 1f
private const val PressedTabScale = 1.2f
private const val DropStretch = 0.55f
private const val DropPinch = 0.22f
private const val SlideThreshold = 0.001f
private const val TapReleaseFraction = 0.025f
private val SlideSpring = spring(dampingRatio = 1f, stiffness = 1000f, visibilityThreshold = SlideThreshold)
private val PressSpring = spring(dampingRatio = 1f, stiffness = 1000f, visibilityThreshold = 0.001f)
private val WidthPressSpring = spring(dampingRatio = 0.6f, stiffness = 250f, visibilityThreshold = 0.001f)
private val HeightPressSpring = spring(dampingRatio = 0.7f, stiffness = 250f, visibilityThreshold = 0.001f)
private val EdgeReturnSpring = spring(dampingRatio = 1f, stiffness = 300f, visibilityThreshold = 0.5f)
private val DropRecoil = spring<Float>(dampingRatio = 0.3f, stiffness = 340f)
private val DropReturn = spring(dampingRatio = 0.65f, stiffness = 600f, visibilityThreshold = Offset(0.5f, 0.5f))
private val GlassRim = EdgeStroke(
    width = 1.dp,
    bevel = 2.dp,
    color = Color.White.copy(alpha = 0.12f),
    primary = EdgeLightSource(0.12f, -0.3f, -0.05f, intensity = 0.75f),
    secondary = EdgeLightSource(0.5f, 0.8f, -0.5f, intensity = 0.3f),
    peak = EdgePeak.Dual,
)

internal data class GlassNavigationItem(
    val icon: ImageVector,
    val label: String?,
    val contentDescription: String?,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GlassNavigation(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    swipePosition: Float?,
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
    val animationsEnabled = ValueAnimator.areAnimatorsEnabled()
    val view = LocalView.current
    val activate by rememberUpdatedState { index: Int ->
        if (index != selectedIndex) {
            SettingsKit.tickHaptic(view)
            onSelect(index)
        }
    }

    BoxWithConstraints(modifier) {
        val barWidth = maxWidth
        val slotWidth = (barWidth - TabInset * 2).coerceAtLeast(0.dp) / items.size
        val density = LocalDensity.current
        val slotPx = with(density) { slotWidth.toPx() }
        val barWidthPx = with(density) { barWidth.toPx() }
        val edgeTravelPx = with(density) { BarEdgeTravel.toPx() }
        val insetPx = with(density) { TabInset.toPx() }
        val detachPx = with(density) { DetachDistance.toPx() }
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
        val lastIndex = items.lastIndex.toFloat()
        val motionScope = rememberCoroutineScope()
        val indicator = remember { Animatable(selectedIndex.toFloat(), SlideThreshold) }
        val dropStretch = remember { Animatable(1f) }
        var dragPosition by remember { mutableFloatStateOf(Float.NaN) }
        var dragVelocity by remember { mutableFloatStateOf(0f) }
        var releasePosition by remember { mutableFloatStateOf(Float.NaN) }
        var releaseVelocity by remember { mutableFloatStateOf(0f) }
        var edgePull by remember { mutableFloatStateOf(0f) }
        var pullOffset by remember { mutableStateOf(Offset.Zero) }
        var detached by remember { mutableStateOf(false) }
        var returnPull by remember { mutableStateOf<Job?>(null) }
        var recoilDrop by remember { mutableStateOf<Job?>(null) }
        var fingerDown by remember { mutableStateOf(false) }
        var tapPulse by remember { mutableStateOf(false) }
        val dragging by remember { derivedStateOf { dragPosition.isFinite() } }
        val tapInMotion by remember(selectedIndex, lastIndex) {
            derivedStateOf {
                tapPulse && abs(indicator.value - selectedIndex) > lastIndex * TapReleaseFraction
            }
        }
        val pressed = fingerDown || dragging || tapInMotion
        val press = animateFloatAsState(
            targetValue = if (pressed) 1f else 0f,
            animationSpec = if (animationsEnabled) PressSpring else snap(),
            label = "glass press",
        )
        val indicatorScaleX = animateFloatAsState(
            targetValue = if (pressed) 1f + IndicatorPressExpansion else 1f,
            animationSpec = when {
                !animationsEnabled -> snap()
                pressed -> WidthPressSpring
                else -> PressSpring
            },
            label = "glass width",
        )
        val indicatorScaleY = animateFloatAsState(
            targetValue = if (pressed) 1f + IndicatorPressExpansion else 1f,
            animationSpec = when {
                !animationsEnabled -> snap()
                pressed -> HeightPressSpring
                else -> PressSpring
            },
            label = "glass height",
        )
        val indicatorPosition = {
            when {
                swipePosition != null -> swipePosition
                dragPosition.isFinite() -> dragPosition
                releasePosition.isFinite() -> releasePosition
                else -> indicator.value
            }.coerceIn(0f, lastIndex)
        }
        val panelOffset = {
            val fraction = (edgePull / barWidthPx.coerceAtLeast(1f)).coerceIn(-1f, 1f)
            edgeTravelPx * fraction.sign * EaseOut.transform(abs(fraction))
        }

        LaunchedEffect(selectedIndex, fingerDown, dragging, animationsEnabled, swipePosition) {
            if (swipePosition != null) {
                indicator.snapTo(swipePosition)
                tapPulse = false
                return@LaunchedEffect
            }
            if (fingerDown || dragging) {
                tapPulse = false
                return@LaunchedEffect
            }
            val fromDrag = releasePosition.isFinite()
            if (fromDrag) {
                indicator.snapTo(releasePosition)
                releasePosition = Float.NaN
            }
            val velocity = releaseVelocity
            releaseVelocity = 0f
            val target = selectedIndex.toFloat()
            tapPulse = !fromDrag && indicator.targetValue != target
            try {
                indicator.animateTo(target, if (animationsEnabled) SlideSpring else snap(), velocity)
            } finally {
                tapPulse = false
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
            .pointerInput(slotPx, lastIndex, direction, detachPx, animationsEnabled) {
                if (slotPx <= 0f) return@pointerInput
                val tracker = VelocityTracker()
                var rawPosition = 0f
                val maxOvershoot = barWidthPx / slotPx
                fun dragSpeed(): Float = if (edgePull == 0f) {
                    (tracker.calculateVelocity().x * direction / slotPx).coerceIn(-12f, 12f)
                } else 0f

                fun finishDrag(commit: Boolean) {
                    releasePosition = dragPosition
                    val selectTab = commit && !detached
                    releaseVelocity = if (selectTab) dragSpeed() else 0f
                    if (selectTab) activate(dragPosition.roundToInt())
                    dragPosition = Float.NaN
                    dragVelocity = 0f
                    if (!animationsEnabled) {
                        edgePull = 0f
                        pullOffset = Offset.Zero
                        detached = false
                    } else if (edgePull != 0f || pullOffset != Offset.Zero || detached) {
                        recoilDrop?.cancel()
                        returnPull = motionScope.launch {
                            if (detached) launch { dropStretch.animateTo(1f, PressSpring) }
                            if (edgePull != 0f) launch {
                                Animatable(edgePull).animateTo(0f, EdgeReturnSpring) { edgePull = value }
                            }
                            if (pullOffset != Offset.Zero || detached) launch {
                                Animatable(pullOffset, Offset.VectorConverter).animateTo(Offset.Zero, DropReturn) {
                                    pullOffset = value
                                }
                                detached = false
                            }
                        }
                    }
                }
                // The pointer input restarts when the bar's geometry changes.
                if (dragging) finishDrag(commit = false)
                detectDragGestures(
                    orientationLock = null,
                    onDragStart = { down, _, _ ->
                        returnPull?.cancel()
                        recoilDrop?.cancel()
                        edgePull = 0f
                        pullOffset = Offset.Zero
                        detached = false
                        tracker.resetTracking()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        val x = if (direction > 0f) down.position.x else size.width - down.position.x
                        val touchedPosition = ((x - insetPx) / slotPx - 0.5f).coerceIn(0f, lastIndex)
                        val currentPosition = indicatorPosition()
                        rawPosition = if (abs(touchedPosition - currentPosition) <= 0.5f) {
                            currentPosition
                        } else touchedPosition
                        dragPosition = rawPosition
                    },
                    onDrag = { change, delta ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (detached) {
                            pullOffset += delta
                        } else {
                            pullOffset = Offset(0f, (pullOffset.y + delta.y).coerceAtMost(0f))
                            if (-pullOffset.y >= detachPx) {
                                detached = true
                                dragVelocity = 0f
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                if (animationsEnabled) {
                                    recoilDrop = motionScope.launch {
                                        dropStretch.snapTo(1f + DropStretch)
                                        dropStretch.animateTo(1f, DropRecoil)
                                    }
                                }
                            } else {
                                rawPosition = (rawPosition + delta.x * direction / slotPx)
                                    .coerceIn(-maxOvershoot, lastIndex + maxOvershoot)
                                dragPosition = rawPosition.coerceIn(0f, lastIndex)
                                edgePull = (rawPosition - dragPosition) * slotPx * direction
                                dragVelocity = dragSpeed()
                            }
                        }
                    },
                    onDragEnd = { up ->
                        // A finger held still before lifting should not inherit its earlier flick.
                        tracker.addPosition(up.uptimeMillis, up.position)
                        finishDrag(commit = true)
                    },
                    onDragCancel = { finishDrag(commit = false) },
                )
            }

        val rimLight = if (backdrop != null) rememberTiltLightState(GlassRim.primary, sensitivity = 0.4f) else null
        val spotlight = Modifier.clip(CircleShape).drawWithContent {
            val progress = press.value
            if (progress > 0f) {
                val position = insetPx + (indicatorPosition() + 0.5f) * slotPx
                val center = Offset(if (direction > 0f) position else size.width - position, size.height / 2f)
                val light = Color.White.copy(alpha = 0.12f * progress)
                drawRect(Color.White.copy(alpha = 0.06f * progress), blendMode = BlendMode.Plus)
                drawRect(
                    Brush.radialGradient(
                        0f to light,
                        0.5f to light,
                        1f to Color.Transparent,
                        center = center,
                        radius = (size.minDimension * 1.2f).coerceAtLeast(1f),
                    ),
                    blendMode = BlendMode.Plus,
                )
            }
            drawContent()
        }
        val shell = Modifier.graphicsLayer {
            translationX = panelOffset()
            if (backdrop != null) {
                val scale = 1f + BarPressExpansion.toPx() / size.width.coerceAtLeast(1f) * press.value
                scaleX = scale
                scaleY = scale
            }
        }.dropShadow(
            CircleShape,
            Shadow(radius = BarShadowRadius, color = Color.Black, alpha = if (dark) 0.2f else 0.1f),
        ).then(if (backdrop == null) {
            Modifier.background(container, CircleShape)
        } else {
            Modifier.navigationGlass(backdrop, blurred, tint)
                .edgeStroke(CircleShape, stroke = { GlassRim.copy(primary = requireNotNull(rimLight).value) })
                .then(spotlight)
        })
        val recordedTabs = if (backdrop != null) rememberLayerBackdrop() else null

        // Only these foreground tabs participate in hit testing and accessibility.
        GlassTabRow(
            items = items,
            selectedIndex = selectedIndex,
            onSelect = activate,
            foreground = colors.onSurface,
            modifier = Modifier.fillMaxWidth()
                .then(gestures)
                .then(shell),
        )

        if (backdrop != null && recordedTabs != null) {
            // Record the same capsule with accent-colored tabs for the moving lens to sample.
            GlassTabRow(
                items = items,
                selectedIndex = selectedIndex,
                onSelect = null,
                foreground = colors.primary,
                modifier = Modifier.matchParentSize()
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(recordedTabs)
                    .graphicsLayer { translationX = panelOffset() }
                    .navigationGlass(backdrop, blurred, tint)
                    .then(spotlight),
                contentScale = { 1f + (PressedTabScale - 1f) * press.value },
            )
        }
        val indicatorBackdrop = if (backdrop != null && recordedTabs != null) {
            rememberCombinedBackdrop(backdrop, recordedTabs)
        } else null

        if (slotPx > 0f) {
            Box(Modifier.matchParentSize().padding(TabInset), contentAlignment = Alignment.CenterStart) {
                val position = Modifier.width(slotWidth).fillMaxHeight().graphicsLayer {
                    val up = -pullOffset.y
                    val tension = (up / detachPx).coerceIn(0f, 1f)
                    translationX = indicatorPosition() * slotPx * direction + panelOffset() + pullOffset.x
                    translationY = if (detached) pullOffset.y else -up * (0.35f + 0.45f * tension)
                    if (indicatorBackdrop != null) {
                        if (detached) {
                            scaleY = if (animationsEnabled) dropStretch.value else 1f
                            scaleX = 1f / scaleY.coerceAtLeast(0.2f)
                            transformOrigin = TransformOrigin.Center
                        } else {
                            scaleY = 1f + DropStretch * tension
                            scaleX = 1f - DropPinch * tension
                            transformOrigin = TransformOrigin(0.5f, 1f)
                        }
                    }
                }
                if (indicatorBackdrop == null) {
                    Box(position.clip(CircleShape).background(colors.primary.copy(alpha = 0.15f))) {
                        GlassTabRow(
                            items = items,
                            selectedIndex = selectedIndex,
                            onSelect = null,
                            foreground = colors.primary,
                            modifier = Modifier.align(Alignment.CenterStart)
                                .clearAndSetSemantics {}
                                .wrapContentWidth(Alignment.Start, unbounded = true)
                                .requiredWidth(slotWidth * items.size)
                                .graphicsLayer { translationX = -indicatorPosition() * slotPx * direction },
                            horizontalInset = 0.dp,
                        )
                    }
                } else {
                    Box(
                        position
                            .graphicsLayer {
                                val velocity = if (dragging) dragVelocity else indicator.velocity
                                val stretch = velocity * press.value / (10f * lastIndex.coerceAtLeast(1f))
                                scaleX = indicatorScaleX.value / (1f - (stretch * 0.75f).coerceIn(-0.2f, 0.2f))
                                scaleY = indicatorScaleY.value * (1f - (stretch * 0.25f).coerceIn(-0.2f, 0.2f))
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
        padding = maxOf(padding, refraction + BarPressExpansion.toPx())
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
    modifier: Modifier,
    horizontalInset: Dp = TabInset,
    contentScale: () -> Float = { 1f },
) {
    Row(
        modifier.padding(horizontal = horizontalInset).then(
            if (onSelect != null) Modifier.selectableGroup() else Modifier,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, item ->
            val selected = index == selectedIndex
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
                ).graphicsLayer {
                    val scale = contentScale()
                    scaleX = scale
                    scaleY = scale
                },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(TabLabelGap, Alignment.CenterVertically),
            ) {
                Icon(item.icon, contentDescription = if (item.label == null) item.contentDescription else null,
                    modifier = Modifier.size(TabIconSize), tint = foreground)
                item.label?.let { Text(it, color = foreground, fontSize = TabLabelSize, textAlign = TextAlign.Center) }
            }
        }
    }
}
