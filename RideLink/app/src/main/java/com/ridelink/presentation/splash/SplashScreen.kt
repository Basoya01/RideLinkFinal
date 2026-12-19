package com.ridelink.presentation.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ridelink.R
import com.ridelink.presentation.theme.LocalRideLinkColors
import com.ridelink.presentation.theme.RideLinkColors
import com.ridelink.presentation.theme.RideLinkTextStyles
import com.ridelink.presentation.theme.RideLinkTheme
import com.ridelink.presentation.theme.RideLinkTypography
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Industrial automotive launch sequence:
 * A modern Chetak-inspired electric scooty enters smoothly from off-screen left,
 * glides across the horizon, and accelerates cleanly off-screen right before opening Home.
 */
@Composable
fun SplashScreen(
    onFinished: () -> Unit
) {
    val scootyX = remember { Animatable(-0.26f) }
    val titleAlpha = remember { Animatable(0f) }

    val motion = rememberInfiniteTransition(label = "splash_motion")
    val wheelPhase by motion.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 340, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wheel_phase"
    )
    val dashOffset by motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 540, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "dash_offset"
    )
    val rideBob by motion.animateFloat(
        initialValue = -0.7f,
        targetValue = 0.7f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 260, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ride_bob"
    )

    LaunchedEffect(Unit) {
        launch {
            titleAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 520, delayMillis = 160, easing = FastOutSlowInEasing)
            )
        }

        scootyX.animateTo(
            targetValue = 0.48f,
            animationSpec = tween(durationMillis = 720, easing = FastOutSlowInEasing)
        )
        scootyX.animateTo(
            targetValue = 0.56f,
            animationSpec = tween(durationMillis = 380, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1.0f))
        )
        scootyX.animateTo(
            targetValue = 1.36f,
            animationSpec = tween(durationMillis = 620, easing = FastOutLinearInEasing)
        )

        onFinished()
    }

    val colors = LocalRideLinkColors.current
    val isDark = colors.isDark
    val shadowColor = if (isDark) Color(0x99000000) else Color(0x2E0F141B)
    val beamStartColor = if (isDark) Color(0x4AF2F4F7) else colors.accentCobalt.copy(alpha = 0.24f)
    val bodyTopColor = if (isDark) Color(0xFFE0E6ED) else Color(0xFF556375)
    val bodyBottomColor = if (isDark) Color(0xFF707D8C) else Color(0xFF242E3B)
    val fenderTopColor = if (isDark) Color(0xFFD5DCE4) else Color(0xFF4B596A)
    val fenderBottomColor = if (isDark) Color(0xFF758291) else Color(0xFF222B37)
    val cowlColor = if (isDark) Color(0xFFD5DCE4) else Color(0xFF475567)
    val mirrorColor = if (isDark) Color(0xFFC8D1DC) else Color(0xFF3E4B5C)
    val grabRailColor = if (isDark) Color(0xFFB8C2CE) else Color(0xFF3C4959)
    val forkColor = if (isDark) Color(0xFF8E99A8) else Color(0xFF5C6B7C)
    val headlampColor = if (isDark) colors.textPrimary else Color(0xFFFFFFFF)
    val wheelRimColor = if (isDark) colors.textSecondary else Color(0xFFCFD7E2)
    val wheelSpokeColor = if (isDark) colors.textPrimary else Color(0xFFF4F6F9)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = stringResource(R.string.app_name).uppercase(),
                style = RideLinkTypography.displaySmall,
                letterSpacing = 5.sp,
                color = colors.textPrimary,
                modifier = Modifier.alpha(titleAlpha.value)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.splash_subtitle),
                style = RideLinkTextStyles.SectionHeader,
                color = colors.textSecondary,
                modifier = Modifier.alpha(titleAlpha.value)
            )

            Spacer(modifier = Modifier.height(44.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
            ) {
                val w = size.width
                val h = size.height
                val roadY = h * 0.80f

                // Precision hairline horizon
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            colors.borderStrong,
                            colors.borderStrong,
                            Color.Transparent
                        )
                    ),
                    start = Offset(0f, roadY),
                    end = Offset(w, roadY),
                    strokeWidth = 1.2.dp.toPx()
                )

                // Scrolling road lane markers
                val dashSpacing = 54.dp.toPx()
                val dashLength = 20.dp.toPx()
                var dashX = -(dashOffset * dashSpacing)
                while (dashX < w + dashSpacing) {
                    drawLine(
                        color = colors.borderHairline,
                        start = Offset(dashX, roadY + 10.dp.toPx()),
                        end = Offset(dashX + dashLength, roadY + 10.dp.toPx()),
                        strokeWidth = 1.6.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    dashX += dashSpacing
                }

                // Modern electric scooty proportions (facing right)
                val scootyW = 104.dp.toPx()
                val scootyH = 66.dp.toPx()
                val left = scootyX.value * w - (scootyW * 0.5f)
                val bob = rideBob.dp.toPx()
                val wheelRadius = 11.5.dp.toPx()
                val wheelY = roadY - wheelRadius + 0.5.dp.toPx()
                val rearWheelX = left + scootyW * 0.22f
                val frontWheelX = left + scootyW * 0.81f
                val bodyBaseY = roadY - 12.dp.toPx() + bob
                val bodyTopY = bodyBaseY - scootyH

                // Ground contact shadow
                drawOval(
                    color = shadowColor,
                    topLeft = Offset(left + 8.dp.toPx(), roadY - 3.dp.toPx()),
                    size = Size(scootyW - 14.dp.toPx(), 6.dp.toPx())
                )

                // Subtle tail-light light trace behind rear cowl
                val tailY = bodyTopY + scootyH * 0.54f
                val trailW = 64.dp.toPx()
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, colors.statusRed.copy(alpha = 0.55f)),
                        startX = left - trailW,
                        endX = left + 8.dp.toPx()
                    ),
                    topLeft = Offset(left - trailW, tailY),
                    size = Size(trailW + 8.dp.toPx(), 3.dp.toPx())
                )

                // LED headlamp sweep from upper handlebar headlight
                val headlampX = left + scootyW * 0.77f
                val headlampY = bodyTopY + scootyH * 0.14f
                val beamLen = 112.dp.toPx()
                val beamPath = Path().apply {
                    moveTo(headlampX + 4.dp.toPx(), headlampY - 3.dp.toPx())
                    lineTo(headlampX + beamLen, headlampY - 14.dp.toPx())
                    lineTo(headlampX + beamLen, roadY)
                    lineTo(headlampX + 4.dp.toPx(), headlampY + 8.dp.toPx())
                    close()
                }
                drawPath(
                    path = beamPath,
                    brush = Brush.horizontalGradient(
                        colors = listOf(beamStartColor, Color.Transparent),
                        startX = headlampX,
                        endX = headlampX + beamLen
                    )
                )

                // Spinning front & rear scooter alloy wheels (drawn behind fenders/body)
                drawScootyWheel(
                    center = Offset(rearWheelX, wheelY),
                    radius = wheelRadius,
                    phaseRad = wheelPhase,
                    rimColor = wheelRimColor,
                    spokeColor = wheelSpokeColor,
                    hubColor = colors.accentCobalt
                )
                drawScootyWheel(
                    center = Offset(frontWheelX, wheelY),
                    radius = wheelRadius,
                    phaseRad = wheelPhase,
                    rimColor = wheelRimColor,
                    spokeColor = wheelSpokeColor,
                    hubColor = colors.accentCobalt
                )

                // Front fork & suspension tube connecting steering stem to front axle
                drawLine(
                    color = forkColor,
                    start = Offset(left + scootyW * 0.71f, bodyTopY + scootyH * 0.30f),
                    end = Offset(frontWheelX, wheelY),
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // Front curved mudguard fender over front wheel
                val frontFender = Path().apply {
                    moveTo(frontWheelX - wheelRadius * 1.05f, wheelY - wheelRadius * 0.35f)
                    quadraticTo(
                        frontWheelX + wheelRadius * 0.15f,
                        wheelY - wheelRadius * 1.48f,
                        frontWheelX + wheelRadius * 1.18f,
                        wheelY - wheelRadius * 0.25f
                    )
                    lineTo(frontWheelX + wheelRadius * 0.80f, wheelY - wheelRadius * 0.05f)
                    quadraticTo(
                        frontWheelX + wheelRadius * 0.05f,
                        wheelY - wheelRadius * 1.05f,
                        frontWheelX - wheelRadius * 0.75f,
                        wheelY - wheelRadius * 0.10f
                    )
                    close()
                }
                drawPath(
                    path = frontFender,
                    brush = Brush.verticalGradient(
                        colors = listOf(fenderTopColor, fenderBottomColor),
                        startY = wheelY - wheelRadius * 1.5f,
                        endY = wheelY
                    )
                )

                // Iconic step-through scooty body: sculpted rear cowl + flat floorboard + curved front apron
                val bodyPath = Path().apply {
                    // Start at rear tail tip
                    moveTo(left + scootyW * 0.06f, bodyTopY + scootyH * 0.50f)
                    // Sweeping top edge of rear side cowl under the seat
                    cubicTo(
                        left + scootyW * 0.18f, bodyTopY + scootyH * 0.39f,
                        left + scootyW * 0.38f, bodyTopY + scootyH * 0.42f,
                        left + scootyW * 0.48f, bodyTopY + scootyH * 0.56f
                    )
                    // Step-through inner cutout down to flat floorboard
                    lineTo(left + scootyW * 0.50f, bodyBaseY - 6.dp.toPx())
                    lineTo(left + scootyW * 0.65f, bodyBaseY - 6.dp.toPx())
                    // Inner vertical leg-shield rising up toward handlebars
                    lineTo(left + scootyW * 0.68f, bodyTopY + scootyH * 0.24f)
                    // Top stem collar into handlebar cowl
                    lineTo(left + scootyW * 0.77f, bodyTopY + scootyH * 0.24f)
                    // Sleek curved outer front apron sweeping downward
                    cubicTo(
                        left + scootyW * 0.85f, bodyTopY + scootyH * 0.42f,
                        left + scootyW * 0.83f, bodyTopY + scootyH * 0.68f,
                        left + scootyW * 0.72f, bodyBaseY + 2.dp.toPx()
                    )
                    // Flat lower floorboard underside back to rear wheel arch
                    lineTo(left + scootyW * 0.40f, bodyBaseY + 2.dp.toPx())
                    // Rear wheel cutout arch
                    quadraticTo(
                        rearWheelX + wheelRadius * 0.2f,
                        wheelY - wheelRadius * 1.15f,
                        left + scootyW * 0.08f,
                        bodyTopY + scootyH * 0.68f
                    )
                    close()
                }
                drawPath(
                    path = bodyPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(bodyTopColor, bodyBottomColor),
                        startY = bodyTopY + scootyH * 0.22f,
                        endY = bodyBaseY + 2.dp.toPx()
                    )
                )

                // Subtle metallic crease line along the rear side panel
                drawLine(
                    color = colors.accentCobalt.copy(alpha = 0.85f),
                    start = Offset(left + scootyW * 0.14f, bodyTopY + scootyH * 0.58f),
                    end = Offset(left + scootyW * 0.44f, bodyTopY + scootyH * 0.64f),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // Floorboard rubber deck accent
                drawLine(
                    color = Color(0xFF151A21),
                    start = Offset(left + scootyW * 0.49f, bodyBaseY - 4.dp.toPx()),
                    end = Offset(left + scootyW * 0.66f, bodyBaseY - 4.dp.toPx()),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // Contoured dark rider saddle seat
                val seatPath = Path().apply {
                    moveTo(left + scootyW * 0.12f, bodyTopY + scootyH * 0.44f)
                    cubicTo(
                        left + scootyW * 0.24f, bodyTopY + scootyH * 0.31f,
                        left + scootyW * 0.41f, bodyTopY + scootyH * 0.33f,
                        left + scootyW * 0.49f, bodyTopY + scootyH * 0.47f
                    )
                    lineTo(left + scootyW * 0.47f, bodyTopY + scootyH * 0.53f)
                    quadraticTo(
                        left + scootyW * 0.28f, bodyTopY + scootyH * 0.44f,
                        left + scootyW * 0.11f, bodyTopY + scootyH * 0.49f
                    )
                    close()
                }
                drawPath(path = seatPath, color = Color(0xFF171D25))

                // Rear grab-rail handle behind seat
                drawLine(
                    color = grabRailColor,
                    start = Offset(left + scootyW * 0.05f, bodyTopY + scootyH * 0.45f),
                    end = Offset(left + scootyW * 0.14f, bodyTopY + scootyH * 0.43f),
                    strokeWidth = 2.4.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // Handlebar cowl, grip & small sleek flyscreen/mirror stalk
                val cowlPath = Path().apply {
                    moveTo(left + scootyW * 0.65f, bodyTopY + scootyH * 0.24f)
                    lineTo(left + scootyW * 0.68f, bodyTopY + scootyH * 0.08f)
                    lineTo(left + scootyW * 0.78f, bodyTopY + scootyH * 0.09f)
                    lineTo(left + scootyW * 0.79f, bodyTopY + scootyH * 0.24f)
                    close()
                }
                drawPath(path = cowlPath, color = cowlColor)

                // Handlebar grip & subtle side mirror
                drawLine(
                    color = Color(0xFF2B3440),
                    start = Offset(left + scootyW * 0.61f, bodyTopY + scootyH * 0.14f),
                    end = Offset(left + scootyW * 0.69f, bodyTopY + scootyH * 0.14f),
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = forkColor,
                    start = Offset(left + scootyW * 0.69f, bodyTopY + scootyH * 0.09f),
                    end = Offset(left + scootyW * 0.66f, bodyTopY - 2.dp.toPx()),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawOval(
                    color = mirrorColor,
                    topLeft = Offset(left + scootyW * 0.61f, bodyTopY - 6.dp.toPx()),
                    size = Size(8.dp.toPx(), 4.5.dp.toPx())
                )

                // Crisp circular/pill LED headlamp & red tail-lamp
                drawRoundRect(
                    color = headlampColor,
                    topLeft = Offset(headlampX - 1.dp.toPx(), headlampY - 3.dp.toPx()),
                    size = Size(5.5.dp.toPx(), 7.dp.toPx()),
                    cornerRadius = CornerRadius(3f, 3f)
                )
                drawRoundRect(
                    color = colors.statusRed,
                    topLeft = Offset(left + scootyW * 0.05f, tailY - 1.dp.toPx()),
                    size = Size(5.dp.toPx(), 6.dp.toPx()),
                    cornerRadius = CornerRadius(2.5f, 2.5f)
                )
            }
        }
    }
}

private fun DrawScope.drawScootyWheel(
    center: Offset,
    radius: Float,
    phaseRad: Float,
    rimColor: Color,
    spokeColor: Color,
    hubColor: Color
) {
    // Tire
    drawCircle(color = Color(0xFF151A21), radius = radius, center = center)
    drawCircle(
        color = Color(0xFF2B3440),
        radius = radius,
        center = center,
        style = Stroke(width = 1.5.dp.toPx())
    )
    // Alloy rim
    drawCircle(
        color = rimColor,
        radius = radius * 0.58f,
        center = center,
        style = Stroke(width = 1.8.dp.toPx())
    )
    // 4-spoke spinning electric scooter hub
    for (i in 0 until 4) {
        val angle = phaseRad + (i * (PI / 2.0)).toFloat()
        val end = Offset(
            x = center.x + cos(angle) * (radius * 0.54f),
            y = center.y + sin(angle) * (radius * 0.54f)
        )
        drawLine(
            color = spokeColor,
            start = center,
            end = end,
            strokeWidth = 1.3.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
    drawCircle(color = hubColor, radius = 2.2.dp.toPx(), center = center)
}

@Preview(showBackground = true)
@Composable
private fun SplashScootyPreview() {
    RideLinkTheme {
        SplashScreen(onFinished = {})
    }
}
