package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.ServiceStatus
import com.example.ui.theme.DeepPurple
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalPurple
import com.example.ui.theme.SoftLavender
import com.example.ui.theme.StopCrimson
import com.example.ui.theme.StopCrimsonDeep

/**
 * Ultra-clean RTL Arabic Home Screen.
 * Strictly obsidian black with royal purple accents and ONLY TWO interactive buttons:
 * 1. تشغيل / إيقاف (starts/stops translation + dubbing together)
 * 2. الإعدادات
 */
@Composable
fun HomeScreen(
    serviceStatus: ServiceStatus,
    onToggleService: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isActive = serviceStatus != ServiceStatus.STOPPED &&
        serviceStatus != ServiceStatus.API_KEY_INVALID

    val pulseTransition = rememberInfiniteTransition(label = "sada_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.22f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_scale",
    )
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.36f,
        targetValue = 0.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_alpha",
    )

    val coreColor by animateColorAsState(
        targetValue = if (isActive) StopCrimson else RoyalPurple,
        animationSpec = spring(stiffness = 280f),
        label = "core_color",
    )
    val coreEdgeColor by animateColorAsState(
        targetValue = if (isActive) StopCrimsonDeep else DeepPurple,
        animationSpec = spring(stiffness = 280f),
        label = "core_edge_color",
    )
    val glowColor = if (isActive) StopCrimson else ElectricViolet

    val toggleLabel = stringResource(if (isActive) R.string.home_stop else R.string.home_start)
    val toggleDesc = stringResource(
        if (isActive) R.string.cd_toggle_service_stop else R.string.cd_toggle_service_start,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBlack),
    ) {
        // Atmospheric obsidian & violet radial backdrop
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.5f, size.height * 0.44f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowColor.copy(alpha = if (isActive) 0.24f else 0.16f),
                        DeepPurple.copy(alpha = 0.07f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = size.minDimension * 0.85f,
                ),
                radius = size.minDimension * 0.85f,
                center = center,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .widthIn(max = 520.dp)
                .align(Alignment.Center)
                .padding(horizontal = 32.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Minimal brand mark header (non-interactive)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(top = 12.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.sada_app_icon_1798169078429),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    color = PureWhite,
                )
            }

            // Button 1: Primary التشغيل / إيقاف circular action button
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(260.dp),
            ) {
                // Ambient resonance rings
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val baseRadius = size.minDimension * 0.36f
                    drawCircle(
                        color = glowColor.copy(alpha = if (isActive) pulseAlpha else 0.14f),
                        radius = baseRadius * (if (isActive) pulseScale * 1.08f else 1.18f),
                        center = center,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                    drawCircle(
                        color = glowColor.copy(alpha = if (isActive) pulseAlpha * 0.65f else 0.08f),
                        radius = baseRadius * (if (isActive) pulseScale * 1.28f else 1.34f),
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }

                val interactionSource = remember { MutableInteractionSource() }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(182.dp)
                        .scale(if (isActive) 1f + (pulseScale - 1f) * 0.14f else 1f)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(coreColor, coreEdgeColor),
                            ),
                        )
                        .border(
                            width = 2.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    PureWhite.copy(alpha = 0.35f),
                                    SoftLavender.copy(alpha = 0.18f),
                                ),
                            ),
                            shape = CircleShape,
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, color = PureWhite.copy(alpha = 0.25f)),
                            role = Role.Button,
                            onClick = onToggleService,
                        )
                        .semantics { contentDescription = toggleDesc }
                        .testTag("toggle_service_button"),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = if (isActive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = PureWhite,
                            modifier = Modifier.size(56.dp),
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = toggleLabel,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = PureWhite,
                        )
                    }
                }
            }

            // Button 2: الإعدادات
            OutlinedButton(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = ObsidianCard,
                    contentColor = SoftLavender,
                ),
                border = androidx.compose.foundation.BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 320.dp)
                    .height(58.dp)
                    .semantics {
                        contentDescription = "فتح إعدادات التطبيق"
                    }
                    .testTag("open_settings_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = null,
                    tint = SoftLavender,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.home_settings),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 17.sp),
                    color = PureWhite,
                )
            }
        }
    }
}
