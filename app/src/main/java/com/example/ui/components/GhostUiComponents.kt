package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class GhostAssistantState(val label: String) {
    OFFLINE("Offline"),
    ONLINE("Online"),
    LISTENING("Listening"),
    THINKING("Thinking"),
    SPEAKING("Speaking")
}

@Composable
fun ghostTextFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = GhostCrimson,
    unfocusedBorderColor = GhostSurfaceBorder,
    focusedContainerColor = GhostCharcoal,
    unfocusedContainerColor = GhostCharcoal,
    disabledContainerColor = GhostCharcoal.copy(alpha = 0.6f),
    focusedTextColor = GhostWhite,
    unfocusedTextColor = GhostWhite,
    focusedLabelColor = GhostCrimsonBright,
    unfocusedLabelColor = GhostSilver,
    focusedPlaceholderColor = GhostDimGrey,
    unfocusedPlaceholderColor = GhostSilver,
    cursorColor = GhostCrimsonBright
)

@Composable
fun GhostCard(
    modifier: Modifier = Modifier,
    accentBorder: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val borderBrush = if (accentBorder) {
        Brush.linearGradient(
            listOf(GhostCrimson.copy(alpha = 0.75f), GhostSurfaceBorder, GhostCrimson.copy(alpha = 0.35f))
        )
    } else {
        Brush.linearGradient(
            listOf(GhostSurfaceBorder, GhostSurfaceBorder.copy(alpha = 0.55f))
        )
    }
    val shape = RoundedCornerShape(20.dp)
    val baseModifier = modifier
        .clip(shape)
        .background(
            Brush.verticalGradient(
                colors = listOf(GhostCharcoalElevated.copy(alpha = 0.55f), GhostCharcoal)
            )
        )
        .border(1.dp, borderBrush, shape)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(16.dp)

    Column(modifier = baseModifier, content = content)
}

@Composable
fun GhostTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("nav_back_button")
                    .clip(CircleShape)
                    .background(GhostCharcoal)
                    .border(1.dp, GhostSurfaceBorder, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Navigate back",
                    tint = GhostWhite
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = GhostWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = GhostSilver,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/**
 * Futuristic geometric stealth-visor GHOST emblem (no cartoonish ghost art).
 */
@Composable
fun GhostMonogramEmblem(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    glowActive: Boolean = true
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f

        if (glowActive) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(GhostCrimson.copy(alpha = 0.34f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = w * 0.65f
                )
            )
        }

        // Angular stealth cowl polygon
        val cowl = Path().apply {
            moveTo(cx, h * 0.08f)
            lineTo(w * 0.86f, h * 0.30f)
            lineTo(w * 0.78f, h * 0.86f)
            lineTo(cx, h * 0.72f)
            lineTo(w * 0.22f, h * 0.86f)
            lineTo(w * 0.14f, h * 0.30f)
            close()
        }
        drawPath(
            path = cowl,
            brush = Brush.verticalGradient(listOf(GhostCharcoalElevated, GhostPureBlack))
        )
        drawPath(
            path = cowl,
            color = GhostWhite.copy(alpha = 0.9f),
            style = Stroke(width = w * 0.055f, join = StrokeJoin.Miter)
        )

        // Crimson neural visor slit
        val visor = Path().apply {
            moveTo(w * 0.28f, h * 0.43f)
            lineTo(cx, h * 0.50f)
            lineTo(w * 0.72f, h * 0.43f)
        }
        drawPath(
            path = visor,
            color = GhostCrimson,
            style = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * Large animated futuristic AI Voice HUD Orb reacting to Online / Offline / Listening / Thinking / Speaking.
 */
@Composable
fun GhostVoiceOrb(
    state: GhostAssistantState,
    rms: Float = 0f,
    size: Dp = 188.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "ghostOrbTransition")
    val spin by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (state) {
                    GhostAssistantState.THINKING -> 2200
                    GhostAssistantState.SPEAKING -> 3200
                    GhostAssistantState.LISTENING -> 3800
                    else -> 8000
                },
                easing = LinearEasing
            )
        ),
        label = "orbSpin"
    )
    val breathe by infinite.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orbBreathe"
    )

    val reactiveScale = when (state) {
        GhostAssistantState.LISTENING -> (1f + rms.coerceIn(0f, 1f) * 0.16f)
        GhostAssistantState.SPEAKING -> breathe * 1.04f
        GhostAssistantState.THINKING -> breathe
        else -> breathe * 0.96f
    }

    val primaryColor = when (state) {
        GhostAssistantState.OFFLINE -> GhostWarning
        else -> GhostCrimson
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val center = Offset(w / 2f, h / 2f)
            val baseRadius = (minOf(w, h) / 2f) * 0.84f

            // Outer ambient red radial glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = if (state == GhostAssistantState.ONLINE) 0.24f else 0.42f),
                        primaryColor.copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = w * 0.52f
                )
            )

            // Outer orbital scanner ring
            rotate(degrees = spin, pivot = center) {
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(
                            Color.Transparent,
                            primaryColor.copy(alpha = 0.85f),
                            GhostWhite.copy(alpha = 0.7f),
                            Color.Transparent
                        )
                    ),
                    startAngle = 0f,
                    sweepAngle = 220f,
                    useCenter = false,
                    topLeft = Offset(center.x - baseRadius, center.y - baseRadius),
                    size = Size(baseRadius * 2f, baseRadius * 2f),
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Counter-rotating inner orbital ring
            rotate(degrees = -spin * 1.4f, pivot = center) {
                val r2 = baseRadius * 0.82f
                drawArc(
                    color = primaryColor.copy(alpha = 0.55f),
                    startAngle = 30f,
                    sweepAngle = 120f,
                    useCenter = false,
                    topLeft = Offset(center.x - r2, center.y - r2),
                    size = Size(r2 * 2f, r2 * 2f),
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = GhostWhite.copy(alpha = 0.35f),
                    startAngle = 210f,
                    sweepAngle = 95f,
                    useCenter = false,
                    topLeft = Offset(center.x - r2, center.y - r2),
                    size = Size(r2 * 2f, r2 * 2f),
                    style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Harmonic waveform dots around perimeter when Listening or Speaking
            if (state == GhostAssistantState.LISTENING || state == GhostAssistantState.SPEAKING) {
                val tickCount = 24
                val ringR = baseRadius * 0.92f
                for (i in 0 until tickCount) {
                    val angle = (i * (360f / tickCount) + spin * 0.5f) * (PI / 180.0)
                    val amp = if (state == GhostAssistantState.LISTENING) {
                        (0.35f + rms.coerceIn(0f, 1f) * 0.65f) * kotlin.math.abs(sin(i * 0.7 + spin * 0.05)).toFloat()
                    } else {
                        0.6f * kotlin.math.abs(sin(i * 0.5 + spin * 0.08)).toFloat()
                    }
                    val p1 = Offset(
                        center.x + (ringR * cos(angle)).toFloat(),
                        center.y + (ringR * sin(angle)).toFloat()
                    )
                    val p2 = Offset(
                        center.x + ((ringR + 9.dp.toPx() * amp) * cos(angle)).toFloat(),
                        center.y + ((ringR + 9.dp.toPx() * amp) * sin(angle)).toFloat()
                    )
                    drawLine(
                        color = if (i % 2 == 0) primaryColor else GhostWhite.copy(alpha = 0.8f),
                        start = p1,
                        end = p2,
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            // Inner glowing core sphere
            val coreR = baseRadius * 0.60f * reactiveScale.coerceIn(0.85f, 1.08f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        GhostCharcoalElevated,
                        GhostPureBlack,
                        primaryColor.copy(alpha = 0.32f)
                    ),
                    center = center,
                    radius = coreR
                ),
                radius = coreR,
                center = center
            )
            drawCircle(
                color = primaryColor.copy(alpha = 0.85f),
                radius = coreR,
                center = center,
                style = Stroke(width = 1.6.dp.toPx())
            )
        }

        GhostMonogramEmblem(
            size = size * 0.34f,
            glowActive = state != GhostAssistantState.OFFLINE
        )
    }
}

@Composable
fun StatusBadge(
    label: String,
    active: Boolean,
    activeColor: Color = GhostSuccess,
    inactiveColor: Color = GhostSilver
) {
    val color = if (active) activeColor else inactiveColor
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.13f))
            .border(1.dp, color.copy(alpha = 0.42f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun GhostPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    testTag: String = ""
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = 48.dp)
            .let { if (testTag.isNotEmpty()) it.testTag(testTag) else it },
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = GhostCrimson,
            contentColor = GhostWhite,
            disabledContainerColor = GhostCharcoalElevated,
            disabledContentColor = GhostDimGrey
        )
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GhostOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            if (enabled) GhostCrimson.copy(alpha = 0.6f) else GhostSurfaceBorder
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = GhostCharcoal.copy(alpha = 0.65f),
            contentColor = GhostWhite,
            disabledContentColor = GhostDimGrey
        )
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (enabled) GhostCrimsonBright else GhostDimGrey, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GhostEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    GhostCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(GhostCrimsonSubtle)
                    .border(1.dp, GhostCrimson.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = GhostCrimsonBright, modifier = Modifier.size(26.dp))
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, color = GhostWhite, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(4.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = GhostSilver, textAlign = TextAlign.Center)
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(12.dp))
                GhostOutlinedButton(text = actionLabel, onClick = onAction)
            }
        }
    }
}

@Composable
fun GhostLoadingBanner(
    message: String,
    modifier: Modifier = Modifier
) {
    GhostCard(accentBorder = true, modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = GhostCrimson,
                strokeWidth = 2.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = GhostWhite)
        }
    }
}

@Composable
fun GhostErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null
) {
    Surface(
        color = GhostCrimsonDeep.copy(alpha = 0.35f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, GhostCrimson.copy(alpha = 0.7f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = GhostCrimsonBright)
            Spacer(modifier = Modifier.width(10.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = GhostWhite, modifier = Modifier.weight(1f))
            if (onRetry != null) {
                TextButton(onClick = onRetry) {
                    Text("Retry", color = GhostCrimsonBright)
                }
            }
        }
    }
}

@Composable
fun GhostSuccessBanner(
    message: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = GhostSuccess.copy(alpha = 0.12f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, GhostSuccess.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = GhostSuccess)
            Spacer(modifier = Modifier.width(10.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = GhostWhite)
        }
    }
}

@Composable
fun GhostPermissionGateCard(
    icon: ImageVector,
    title: String,
    explanation: String,
    actionLabel: String,
    onGrant: () -> Unit,
    testTag: String = ""
) {
    GhostCard(accentBorder = true, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GhostCrimsonSubtle)
                    .border(1.dp, GhostCrimson.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = GhostCrimsonBright)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Permission Required", style = MaterialTheme.typography.labelSmall, color = GhostCrimsonBright)
                Text(title, style = MaterialTheme.typography.titleMedium, color = GhostWhite)
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(explanation, style = MaterialTheme.typography.bodyMedium, color = GhostSilver)
        Spacer(modifier = Modifier.height(12.dp))
        GhostPrimaryButton(
            text = actionLabel,
            icon = Icons.Outlined.VerifiedUser,
            modifier = Modifier.fillMaxWidth(),
            testTag = testTag,
            onClick = onGrant
        )
    }
}

@Composable
fun PulsingCrimsonGlowBox(
    active: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "ghostGlow")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.24f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )
    Box(
        modifier = modifier.drawBehind {
            val alpha = if (active) pulse else 0.20f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        GhostCrimson.copy(alpha = alpha),
                        GhostCrimson.copy(alpha = 0.05f),
                        Color.Transparent
                    ),
                    center = Offset(size.width / 2f, size.height / 2f),
                    radius = size.minDimension * 0.65f
                )
            )
        },
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = GhostCrimsonBright,
        fontWeight = FontWeight.Bold,
        modifier = modifier.padding(top = 4.dp, bottom = 2.dp)
    )
}
