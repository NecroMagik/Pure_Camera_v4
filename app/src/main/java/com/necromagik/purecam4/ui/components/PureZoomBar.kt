package com.necromagik.purecam4.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln

@Composable
fun PureZoomBar(
    currentZoom: Float,
    accent: Color = Color(0xFF00E676),
    uiRotation: Float = 0f,
    onZoomChange: (zoom: Float, isContinuous: Boolean, force: Boolean) -> Unit,
    onHapticTick: () -> Unit
) {
    // --- КОНФИГУРАЦИЯ ПРЕСЕТОВ И МАГНИТОВ ---
    val presets = remember { listOf(0.66f to "0.6", 1.0f to "1", 3.0f to "3") }
    val magnets = remember { listOf(0.66f, 1.0f, 2.0f, 3.0f, 5.0f, 10.0f) }
    val minZoom = 0.66f
    val maxZoom = 10.0f
    val minLn = remember { ln(minZoom) }
    val maxLn = remember { ln(maxZoom) }

    // --- СОСТОЯНИЕ ЖЕСТОВ И АНИМАЦИИ ---
    val latestZoom by rememberUpdatedState(currentZoom)
    var isDragging by remember { mutableStateOf(false) }
    var internalLn by remember { mutableFloatStateOf(ln(currentZoom.coerceIn(minZoom, maxZoom))) }
    var lastMagnet by remember { mutableFloatStateOf(-1f) }

    // Плавный пролёт зума при тапе по пресету (0.6 / 1 / 3)
    var targetPresetZoom by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(targetPresetZoom) {
        val target = targetPresetZoom ?: return@LaunchedEffect
        val anim = Animatable(latestZoom)
        anim.animateTo(
            targetValue = target,
            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
        ) {
            onZoomChange(value, true, false)
        }
        onZoomChange(target, false, true)
        targetPresetZoom = null
    }

    LaunchedEffect(currentZoom, isDragging) {
        if (!isDragging) {
            internalLn = ln(currentZoom.coerceIn(minZoom, maxZoom))
        }
    }

    // --- ГЕОМЕТРИЯ КАПСУЛЫ И ПЛАВАЮЩЕГО КРУЖКА ---
    val buttonSize = 36.dp
    val buttonSpacing = 8.dp
    val capsulePadding = 6.dp
    val idleWidth = capsulePadding * 2 + buttonSize * 3 + buttonSpacing * 2 // 136.dp

    val selectedIndex = when {
        currentZoom < 0.95f -> 0
        currentZoom < 2.85f -> 1
        else -> 2
    }

    // Анимация ширины капсулы при свайпе
    val capsuleWidth by animateDpAsState(
        targetValue = if (isDragging) 256.dp else idleWidth,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "zoomCapsuleWidth"
    )

    // Анимация перемещения плавающего кружка между 0.6, 1 и 3
    val floatingCircleOffset by animateDpAsState(
        targetValue = (buttonSize + buttonSpacing) * selectedIndex,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "floatingCircleOffset"
    )

    // --- КОРНЕВОЙ КОНТЕЙНЕР ---
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // =====================================================================
        // КОМПОНЕНТ 1: Выплывающий бейдж текущего зума (строго НАД линейкой)
        // =====================================================================
        AnimatedVisibility(
            visible = isDragging,
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 0.8f)
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xDD141417))
                    .border(1.dp, accent.copy(alpha = 0.55f), CircleShape)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = String.format(Locale.US, "%.1fx", currentZoom).replace(".0x", "x"),
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.rotate(uiRotation)
                )
            }
        }

        // =====================================================================
        // КОМПОНЕНТ 2: Основная капсула (кнопки в покое / волновая линейка в свайпе)
        // =====================================================================
        Box(
            modifier = Modifier
                .width(capsuleWidth)
                .height(48.dp)
                .clip(CircleShape)
                .background(Color(0xCC141417))
                .border(1.dp, accent.copy(alpha = if (isDragging) 0.55f else 0.35f), CircleShape)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            targetPresetZoom = null
                            isDragging = true
                            internalLn = ln(latestZoom.coerceIn(minZoom, maxZoom))
                            lastMagnet = -1f
                        },
                        onDragEnd = {
                            isDragging = false
                            onZoomChange(exp(internalLn).coerceIn(minZoom, maxZoom), false, true)
                        },
                        onDragCancel = {
                            isDragging = false
                            onZoomChange(exp(internalLn).coerceIn(minZoom, maxZoom), false, true)
                        },
                        onHorizontalDrag = { _, dragAmount ->
                            // Относительный сдвиг строго от текущего зума
                            internalLn = (internalLn - dragAmount / 240f).coerceIn(minLn, maxLn)
                            val rawZoom = exp(internalLn)

                            val nearest = magnets.minByOrNull { abs(it - rawZoom) }
                            val finalZoom = if (nearest != null && abs(nearest - rawZoom) / nearest < 0.04f) {
                                if (lastMagnet != nearest) {
                                    lastMagnet = nearest
                                    onHapticTick()
                                }
                                nearest
                            } else {
                                lastMagnet = -1f
                                rawZoom
                            }
                            onZoomChange(finalZoom, true, false)
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            if (!isDragging) {
                // =============================================================
                // КОМПОНЕНТ 2.1: Режим покоя — плавающий кружок + кнопки 0.6 / 1 / 3
                // =============================================================
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = capsulePadding),
                    contentAlignment = Alignment.CenterStart
                ) {
                    // Плавающий кружок-подсветка активного модуля
                    Box(
                        modifier = Modifier
                            .offset(x = floatingCircleOffset)
                            .size(buttonSize)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.24f))
                            .border(1.dp, accent.copy(alpha = 0.65f), CircleShape)
                    )

                    // Слой кликабельных цифр поверх плавающего кружка
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(buttonSpacing),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        presets.forEachIndexed { index, (z, label) ->
                            val isSelected = index == selectedIndex
                            Box(
                                modifier = Modifier
                                    .size(buttonSize)
                                    .clip(CircleShape)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        onHapticTick()
                                        targetPresetZoom = z
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isSelected) {
                                        String.format(Locale.US, "%.1fx", currentZoom).replace(".0x", "x")
                                    } else {
                                        label
                                    },
                                    color = if (isSelected) accent else Color.White.copy(alpha = 0.85f),
                                    fontSize = if (isSelected) 11.sp else 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    modifier = Modifier.rotate(uiRotation)
                                )
                            }
                        }
                    }
                }
            } else {
                // =============================================================
                // КОМПОНЕНТ 2.2: Режим свайпа — волновая линейка с засечками и указателем
                // =============================================================
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp)
                ) {
                    val centerX = size.width / 2f
                    val halfWidth = size.width / 2f
                    val centerY = size.height / 2f
                    val pxPerLn = 155.dp.toPx()

                    // Обычные засечки с эффектом плавной «волны» к центру
                    val steps = 54
                    for (i in 0..steps) {
                        val tickLn = minLn + (maxLn - minLn) * (i.toFloat() / steps)
                        val x = centerX + (tickLn - internalLn) * pxPerLn
                        if (x in 4f..(size.width - 4f)) {
                            val normDist = (abs(x - centerX) / halfWidth).coerceIn(0f, 1f)
                            // Косинусная волна: в центре засечки выше и ярче, к краям затухают
                            val wave = (cos(normDist * Math.PI.toFloat()) + 1f) * 0.5f
                            val halfTickH = (3.dp + 7.dp * wave).toPx()

                            drawLine(
                                color = Color.White.copy(alpha = 0.15f + 0.35f * wave),
                                start = Offset(x, centerY - halfTickH),
                                end = Offset(x, centerY + halfTickH),
                                strokeWidth = 1.2.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                    }

                    // Засечки-магниты (0.6, 1, 2, 3, 5, 10)
                    magnets.forEach { m ->
                        val x = centerX + (ln(m) - internalLn) * pxPerLn
                        if (x in 4f..(size.width - 4f)) {
                            val normDist = (abs(x - centerX) / halfWidth).coerceIn(0f, 1f)
                            val wave = (cos(normDist * Math.PI.toFloat()) + 1f) * 0.5f
                            val isHit = abs(currentZoom - m) < 0.06f
                            val halfTickH = (6.dp + 8.dp * wave).toPx()

                            drawLine(
                                color = if (isHit) accent else Color.White.copy(alpha = 0.45f + 0.5f * wave),
                                start = Offset(x, centerY - halfTickH),
                                end = Offset(x, centerY + halfTickH),
                                strokeWidth = if (isHit) 2.5.dp.toPx() else 2.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                    }

                    // Центральный неподвижный указатель (стрелка-игла)
                    drawLine(
                        color = accent,
                        start = Offset(centerX, 6.dp.toPx()),
                        end = Offset(centerX, size.height - 6.dp.toPx()),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}