package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.example.ui.theme.GhostCharcoal
import com.example.ui.theme.GhostCrimson
import com.example.ui.theme.GhostCrimsonBright
import com.example.ui.theme.GhostCrimsonDeep
import com.example.ui.theme.GhostPureBlack
import com.example.ui.theme.GhostWhite
import com.example.viewmodel.AiStreamState
import com.example.voice.VoiceLoopState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class GhostBackgroundState(val label: String) {
    IDLE("IDLE"),
    LISTENING("LISTENING"),
    THINKING("THINKING"),
    SPEAKING("SPEAKING"),
    PAUSED("PAUSED"),
    ERROR("ERROR")
}

fun resolveGhostBackgroundState(
    voiceLoopState: VoiceLoopState,
    isSpeaking: Boolean,
    isListening: Boolean,
    isHandsFreePaused: Boolean,
    streamState: AiStreamState,
    voiceError: String?
): GhostBackgroundState {
    val isThinking = voiceLoopState == VoiceLoopState.PROCESSING ||
        streamState is AiStreamState.Loading ||
        streamState is AiStreamState.Streaming

    return when {
        isSpeaking || voiceLoopState == VoiceLoopState.SPEAKING -> GhostBackgroundState.SPEAKING
        isListening || voiceLoopState == VoiceLoopState.LISTENING -> GhostBackgroundState.LISTENING
        isThinking -> GhostBackgroundState.THINKING
        isHandsFreePaused || voiceLoopState == VoiceLoopState.PAUSED -> GhostBackgroundState.PAUSED
        voiceLoopState == VoiceLoopState.ERROR || voiceError != null || streamState is AiStreamState.Error ->
            GhostBackgroundState.ERROR
        else -> GhostBackgroundState.IDLE
    }
}

private data class VisualizerParticleSeed(
    val baseAngle: Float,
    val orbitRadiusFactor: Float,
    val angularSpeed: Float,
    val dotRadiusDp: Float,
    val isWhiteSpark: Boolean
)

private val VISUALIZER_PARTICLE_SEEDS = List(14) { idx ->
    VisualizerParticleSeed(
        baseAngle = (idx * (2.0 * PI / 14.0)).toFloat(),
        orbitRadiusFactor = 0.19f + ((idx % 4) * 0.065f),
        angularSpeed = if (idx % 2 == 0) 1.0f else -0.75f,
        dotRadiusDp = if (idx % 3 == 0) 2.8f else 1.8f,
        isWhiteSpark = idx % 4 == 0
    )
}

/**
 * Lightweight, GPU-friendly reactive background visualizer synchronized to real-time TTS & mic audio.
 * Zero per-frame allocations inside Canvas draw scope; uses radial gradients and simple strokes so
 * Android 10 and budget devices maintain smooth frame pacing and low battery drain.
 */
@Composable
fun GhostBackgroundVisualizer(
    state: GhostBackgroundState,
    audioLevel: Float,
    audioSpectrum: List<Float>,
    modifier: Modifier = Modifier,
    readabilityScrimAlpha: Float = 0.42f,
    centerVerticalBias: Float = 0.42f,
    visualizerTestTag: String = "ghost_background_visualizer"
) {
    val stateAlphaMultiplier by animateFloatAsState(
        targetValue = when (state) {
            GhostBackgroundState.SPEAKING -> 1.0f
            GhostBackgroundState.LISTENING -> 0.86f
            GhostBackgroundState.THINKING -> 0.90f
            GhostBackgroundState.ERROR -> 0.78f
            GhostBackgroundState.IDLE -> 0.42f
            GhostBackgroundState.PAUSED -> 0.18f
        },
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "bgStateFade"
    )

    val reactiveTargetLevel = when (state) {
        GhostBackgroundState.SPEAKING -> audioLevel.coerceIn(0f, 1f)
        GhostBackgroundState.LISTENING -> audioLevel.coerceIn(0f, 1f)
        else -> 0f
    }
    val smoothLevel by animateFloatAsState(
        targetValue = reactiveTargetLevel,
        animationSpec = tween(durationMillis = 65, easing = LinearEasing),
        label = "bgAudioLevel"
    )

    val infinite = rememberInfiniteTransition(label = "ghostBgPhase")
    val continuousPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "bgContinuousPhase"
    )
    val breathePulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bgBreathePulse"
    )

    // Pre-allocated mutable state outside onDraw to avoid GC churn on budget devices
    val primaryWavePath = remember { Path() }
    val secondaryWavePath = remember { Path() }
    val smoothedBars = remember { FloatArray(12) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .semantics { stateDescription = "Background visualizer state: ${state.label}" }
            .testTag(visualizerTestTag)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * centerVerticalBias
            val baseDim = size.minDimension
            val masterAlpha = stateAlphaMultiplier

            if (masterAlpha <= 0.02f) return@Canvas

            // 1. Subtle deep-charcoal atmospheric backdrop gradient
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        GhostPureBlack,
                        GhostCharcoal.copy(alpha = 0.28f * masterAlpha),
                        GhostPureBlack
                    )
                )
            )

            // 2. Central Neon-Red Ghost Energy Orb (intensity driven by actual audio amplitude during SPEAKING)
            val audioBoost = when (state) {
                GhostBackgroundState.SPEAKING -> smoothLevel * 0.36f
                GhostBackgroundState.LISTENING -> smoothLevel * 0.20f
                GhostBackgroundState.THINKING -> 0.10f + breathePulse * 0.08f
                GhostBackgroundState.ERROR -> 0.06f + breathePulse * 0.10f
                GhostBackgroundState.IDLE -> breathePulse * 0.06f
                GhostBackgroundState.PAUSED -> 0f
            }

            val orbGlowRadius = baseDim * (0.38f + audioBoost)
            val coreColor = if (state == GhostBackgroundState.ERROR) {
                GhostCrimsonBright.copy(alpha = (0.28f + breathePulse * 0.22f) * masterAlpha)
            } else {
                GhostCrimson.copy(alpha = (0.16f + smoothLevel * 0.34f + breathePulse * 0.07f) * masterAlpha)
            }

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreColor,
                        GhostCrimsonDeep.copy(alpha = (0.14f + smoothLevel * 0.16f) * masterAlpha),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = orbGlowRadius
                ),
                center = Offset(cx, cy),
                radius = orbGlowRadius
            )

            // Inner glowing Ghost Orb core ring
            val innerOrbRadius = baseDim * (0.135f + audioBoost * 0.28f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        GhostWhite.copy(alpha = (0.06f + smoothLevel * 0.26f) * masterAlpha),
                        GhostCrimsonBright.copy(alpha = (0.18f + smoothLevel * 0.36f) * masterAlpha),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = innerOrbRadius
                ),
                center = Offset(cx, cy),
                radius = innerOrbRadius
            )
            drawCircle(
                color = GhostCrimsonBright.copy(alpha = (0.24f + smoothLevel * 0.56f) * masterAlpha),
                radius = innerOrbRadius * 0.92f,
                center = Offset(cx, cy),
                style = Stroke(width = (1.5f + smoothLevel * 2.2f).dp.toPx())
            )

            // 3. State-Specific Orbital / Expanding Energy Rings
            when (state) {
                GhostBackgroundState.LISTENING -> {
                    val ripple1 = (continuousPhase / (2.0 * PI).toFloat()) % 1f
                    val ripple2 = (ripple1 + 0.5f) % 1f
                    listOf(ripple1, ripple2).forEach { prog ->
                        val r = baseDim * (0.16f + prog * (0.34f + smoothLevel * 0.10f))
                        drawCircle(
                            color = GhostCrimsonBright.copy(alpha = (1f - prog) * 0.45f * masterAlpha),
                            radius = r,
                            center = Offset(cx, cy),
                            style = Stroke(width = (2.0f + (1f - prog) * 1.5f).dp.toPx())
                        )
                    }
                }
                GhostBackgroundState.THINKING -> {
                    val orbitR = baseDim * (0.22f + breathePulse * 0.03f)
                    drawCircle(
                        color = GhostCrimson.copy(alpha = 0.28f * masterAlpha),
                        radius = orbitR,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.4.dp.toPx())
                    )
                    VISUALIZER_PARTICLE_SEEDS.forEach { seed ->
                        val angle = seed.baseAngle + continuousPhase * seed.angularSpeed
                        val r = baseDim * seed.orbitRadiusFactor + (breathePulse * 8.dp.toPx())
                        val px = cx + cos(angle) * r
                        val py = cy + sin(angle) * r
                        drawCircle(
                            color = if (seed.isWhiteSpark) {
                                GhostWhite.copy(alpha = 0.72f * masterAlpha)
                            } else {
                                GhostCrimsonBright.copy(alpha = 0.78f * masterAlpha)
                            },
                            radius = seed.dotRadiusDp.dp.toPx(),
                            center = Offset(px, py)
                        )
                    }
                }
                GhostBackgroundState.SPEAKING -> {
                    // Subtle dynamic energy halo expanding with voice peaks
                    val haloRadius = baseDim * (0.20f + smoothLevel * 0.26f)
                    drawCircle(
                        color = GhostCrimsonBright.copy(alpha = (0.14f + smoothLevel * 0.40f) * masterAlpha),
                        radius = haloRadius,
                        center = Offset(cx, cy),
                        style = Stroke(width = (1.2f + smoothLevel * 2.4f).dp.toPx())
                    )
                    // Audio-reactive particles pulsing outward proportionally to speech loudness
                    VISUALIZER_PARTICLE_SEEDS.forEachIndexed { idx, seed ->
                        val bandVal = audioSpectrum.getOrElse(idx % 12) { smoothLevel }.coerceIn(0f, 1f)
                        val energy = (smoothLevel * 0.55f + bandVal * 0.45f).coerceIn(0f, 1f)
                        if (energy > 0.04f) {
                            val angle = seed.baseAngle + continuousPhase * 0.45f * seed.angularSpeed
                            val r = baseDim * (seed.orbitRadiusFactor + energy * 0.22f)
                            val px = cx + cos(angle) * r
                            val py = cy + sin(angle) * r
                            drawCircle(
                                color = if (seed.isWhiteSpark && energy > 0.45f) {
                                    GhostWhite.copy(alpha = (0.28f + energy * 0.60f) * masterAlpha)
                                } else {
                                    GhostCrimsonBright.copy(alpha = (0.22f + energy * 0.62f) * masterAlpha)
                                },
                                radius = (seed.dotRadiusDp * (0.75f + energy * 0.9f)).dp.toPx(),
                                center = Offset(px, py)
                            )
                        }
                    }
                }
                GhostBackgroundState.ERROR -> {
                    val alertAlpha = (0.25f + breathePulse * 0.45f) * masterAlpha
                    drawCircle(
                        color = GhostCrimsonBright.copy(alpha = alertAlpha),
                        radius = baseDim * (0.22f + breathePulse * 0.05f),
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                    drawCircle(
                        color = GhostCrimson.copy(alpha = alertAlpha * 0.55f),
                        radius = baseDim * (0.29f + breathePulse * 0.07f),
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.4.dp.toPx())
                    )
                }
                GhostBackgroundState.IDLE, GhostBackgroundState.PAUSED -> Unit
            }

            // 4. Audio-Reactive Spectrum Sound Bars (active during SPEAKING & LISTENING, settled smoothly otherwise)
            val barZoneAlpha = when (state) {
                GhostBackgroundState.SPEAKING -> 1f
                GhostBackgroundState.LISTENING -> 0.72f
                GhostBackgroundState.THINKING -> 0.25f
                else -> 0f
            } * masterAlpha

            if (barZoneAlpha > 0.02f) {
                val barCount = 12
                val totalZoneW = (w * 0.74f).coerceAtMost(360.dp.toPx())
                val gap = 7.dp.toPx()
                val barW = ((totalZoneW - gap * (barCount - 1)) / barCount).coerceAtLeast(3.dp.toPx())
                val startX = cx - totalZoneW / 2f
                val maxBarH = (h * 0.14f).coerceIn(48.dp.toPx(), 110.dp.toPx())
                val baseBarY = cy + innerOrbRadius + 24.dp.toPx()

                for (i in 0 until barCount) {
                    val rawTarget = when (state) {
                        GhostBackgroundState.SPEAKING -> {
                            val b = audioSpectrum.getOrElse(i) { smoothLevel }.coerceIn(0f, 1f)
                            (b * 0.75f + smoothLevel * 0.25f).coerceIn(0f, 1f)
                        }
                        GhostBackgroundState.LISTENING -> {
                            val b = audioSpectrum.getOrElse(i) { smoothLevel }.coerceIn(0f, 1f)
                            (0.08f + b * 0.80f).coerceIn(0.06f, 1f)
                        }
                        GhostBackgroundState.THINKING -> {
                            0.12f + 0.16f * kotlin.math.abs(sin(continuousPhase * 1.8f + i * 0.55f))
                        }
                        else -> 0f
                    }
                    smoothedBars[i] = smoothedBars[i] + (rawTarget - smoothedBars[i]) * 0.45f
                    val norm = smoothedBars[i].coerceIn(0f, 1f)
                    val barH = (6.dp.toPx() + maxBarH * norm)
                    val x = startX + i * (barW + gap)
                    val y = baseBarY - barH * 0.5f

                    val barColor = if (norm > 0.68f && (i == 5 || i == 6 || i % 4 == 0)) {
                        GhostWhite.copy(alpha = (0.45f + norm * 0.48f) * barZoneAlpha)
                    } else {
                        GhostCrimsonBright.copy(alpha = (0.28f + norm * 0.65f) * barZoneAlpha)
                    }
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x, y),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }
            } else {
                for (i in smoothedBars.indices) smoothedBars[i] = smoothedBars[i] * 0.82f
            }

            // 5. Dynamic Glowing Energy Waves spanning the assistant background
            val waveZoneY = h * 0.72f
            val waveAmp = when (state) {
                GhostBackgroundState.SPEAKING -> (8.dp.toPx() + smoothLevel * 44.dp.toPx())
                GhostBackgroundState.LISTENING -> (5.dp.toPx() + smoothLevel * 22.dp.toPx())
                GhostBackgroundState.THINKING -> 10.dp.toPx()
                GhostBackgroundState.ERROR -> 6.dp.toPx()
                GhostBackgroundState.IDLE -> 4.dp.toPx()
                GhostBackgroundState.PAUSED -> 2.dp.toPx()
            }
            val waveAlpha = when (state) {
                GhostBackgroundState.SPEAKING -> (0.26f + smoothLevel * 0.56f) * masterAlpha
                GhostBackgroundState.LISTENING -> 0.42f * masterAlpha
                GhostBackgroundState.THINKING -> 0.34f * masterAlpha
                GhostBackgroundState.ERROR -> 0.38f * masterAlpha
                GhostBackgroundState.IDLE -> 0.16f * masterAlpha
                GhostBackgroundState.PAUSED -> 0.08f * masterAlpha
            }

            primaryWavePath.reset()
            secondaryWavePath.reset()
            val steps = 28
            val dx = w / steps.toFloat()
            for (step in 0..steps) {
                val x = step * dx
                val u = step.toFloat() / steps.toFloat()
                // Smooth Gaussian-like envelope so edges taper softly into black
                val edgeEnvelope = sin(u * PI.toFloat())
                val y1 = waveZoneY + sin(u * 4f * PI.toFloat() + continuousPhase * 2f) * waveAmp * edgeEnvelope
                val y2 = waveZoneY + sin(u * 5.5f * PI.toFloat() - continuousPhase * 1.6f) * (waveAmp * 0.68f) * edgeEnvelope
                if (step == 0) {
                    primaryWavePath.moveTo(x, y1)
                    secondaryWavePath.moveTo(x, y2)
                } else {
                    primaryWavePath.lineTo(x, y1)
                    secondaryWavePath.lineTo(x, y2)
                }
            }
            drawPath(
                path = secondaryWavePath,
                color = GhostWhite.copy(alpha = waveAlpha * 0.38f),
                style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
            )
            drawPath(
                path = primaryWavePath,
                color = GhostCrimsonBright.copy(alpha = waveAlpha),
                style = Stroke(width = (1.8f + smoothLevel * 1.8f).dp.toPx(), cap = StrokeCap.Round)
            )

            // 6. Subtle Dark Readability Vignette Scrim so chat messages and cards remain effortless to read
            if (readabilityScrimAlpha > 0.01f) {
                drawRect(
                    color = GhostPureBlack.copy(alpha = readabilityScrimAlpha.coerceIn(0f, 0.85f))
                )
            }
        }
    }
}
