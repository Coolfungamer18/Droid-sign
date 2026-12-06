package com.droidsign.app.ui

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidsign.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SplashBackground = Color(0xFF010107)

/**
 * Start-up animation: the logo springs in over a pulsing glow, "DroidSign" slides up, and a
 * signature is drawn underneath it. Tap to skip. It is skipped entirely if the user has
 * turned system animations off.
 */
@Composable
fun DroidSplash(onFinished: () -> Unit) {
    val context = LocalContext.current

    val logoAlpha = remember { Animatable(0f) }
    val logoScale = remember { Animatable(0.55f) }
    val textAlpha = remember { Animatable(0f) }
    val textShift = remember { Animatable(40f) }
    val signature = remember { Animatable(0f) }
    val overall = remember { Animatable(1f) }

    val pulse by rememberInfiniteTransition(label = "glow").animateFloat(
        initialValue = 0.8f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glowPulse"
    )

    LaunchedEffect(Unit) {
        val animationScale = try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        } catch (_: Exception) {
            1f
        }
        if (animationScale == 0f) {
            onFinished()
            return@LaunchedEffect
        }
        launch { logoAlpha.animateTo(1f, tween(450)) }
        launch { logoScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessLow)) }
        delay(500)
        launch { textAlpha.animateTo(1f, tween(450)) }
        launch { textShift.animateTo(0f, tween(450, easing = FastOutSlowInEasing)) }
        delay(350)
        signature.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
        delay(400)
        overall.animateTo(0f, tween(350))
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overall.value }
            .background(SplashBackground)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onFinished() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(380.dp)) {
            val radius = size.minDimension / 2f * pulse
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(ElectricBlue.copy(alpha = 0.38f * logoAlpha.value), Color.Transparent),
                    radius = radius
                ),
                radius = radius
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(R.drawable.droidsign_logo),
                contentDescription = "DroidSign logo",
                modifier = Modifier
                    .size(168.dp)
                    .graphicsLayer {
                        alpha = logoAlpha.value
                        scaleX = logoScale.value
                        scaleY = logoScale.value
                    }
                    .clip(RoundedCornerShape(38.dp))
            )
            Spacer(Modifier.height(26.dp))
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = TextPrimary)) { append("Droid") }
                    withStyle(SpanStyle(color = ElectricBlueBright)) { append("Sign") }
                },
                fontSize = 38.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value
                    translationY = textShift.value
                }
            )
            Spacer(Modifier.height(8.dp))
            Canvas(modifier = Modifier.width(220.dp).height(40.dp)) {
                val w = size.width
                val h = size.height
                val path = Path().apply {
                    moveTo(0f, h * 0.75f)
                    cubicTo(w * 0.04f, h * 0.0f, w * 0.20f, h * -0.05f, w * 0.18f, h * 0.45f)
                    cubicTo(w * 0.16f, h * 1.0f, w * 0.0f, h * 0.80f, w * 0.10f, h * 0.50f)
                    cubicTo(w * 0.22f, h * 0.22f, w * 0.45f, h * 0.95f, w * 0.62f, h * 0.55f)
                    cubicTo(w * 0.75f, h * 0.30f, w * 0.88f, h * 0.70f, w * 1.0f, h * 0.30f)
                }
                val measure = PathMeasure()
                measure.setPath(path, false)
                val visible = Path()
                measure.getSegment(0f, measure.length * signature.value, visible, true)
                drawPath(
                    path = visible,
                    brush = Brush.horizontalGradient(listOf(ElectricBlue, ElectricBlueBright, Color.White)),
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
    }
}
