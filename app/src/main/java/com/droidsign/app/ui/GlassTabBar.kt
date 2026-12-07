package com.droidsign.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

data class GlassTabItem(val label: String, val icon: ImageVector)

/**
 * A floating, translucent "glass" tab bar. Content scrolls visibly underneath it. A glass lens
 * slides to the selected tab and stretches while it travels, like a drop of liquid.
 */
@Composable
fun GlassTabBar(
    items: List<GlassTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(34.dp)
    val position by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "lensPosition"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(70.dp)
            .shadow(
                elevation = 18.dp,
                shape = shape,
                ambientColor = ElectricBlue.copy(alpha = 0.35f),
                spotColor = Color.Black
            )
            .clip(shape)
            // tinted base so labels stay readable over bright content
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF16284A).copy(alpha = 0.60f), Color(0xFF0B1426).copy(alpha = 0.70f))
                )
            )
            // frosted sheen
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.03f))
                )
            )
            // light catching the rim
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.55f),
                        Color.White.copy(alpha = 0.06f),
                        Color.White.copy(alpha = 0.22f)
                    )
                ),
                shape = shape
            )
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            if (items.isEmpty()) return@Canvas
            val itemWidth = size.width / items.size
            val travel = abs(selectedIndex - position).coerceAtMost(1.5f)
            val lensWidth = itemWidth * (0.92f + 0.30f * travel)
            val lensHeight = size.height * (0.80f - 0.07f * travel)
            val centerX = (position + 0.5f) * itemWidth
            val left = centerX - lensWidth / 2f
            val top = (size.height - lensHeight) / 2f
            val corner = CornerRadius(lensHeight / 2f)
            val lensSize = Size(lensWidth, lensHeight)
            val topLeft = Offset(left, top)

            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(ElectricBlue.copy(alpha = 0.42f), ElectricBlue.copy(alpha = 0.14f)),
                    startY = top,
                    endY = top + lensHeight
                ),
                topLeft = topLeft,
                size = lensSize,
                cornerRadius = corner
            )
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.28f), Color.Transparent),
                    startY = top,
                    endY = top + lensHeight * 0.6f
                ),
                topLeft = topLeft,
                size = lensSize,
                cornerRadius = corner
            )
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.75f),
                        Color.White.copy(alpha = 0.10f),
                        Color.White.copy(alpha = 0.35f)
                    ),
                    start = topLeft,
                    end = Offset(left + lensWidth, top + lensHeight)
                ),
                topLeft = topLeft,
                size = lensSize,
                cornerRadius = corner,
                style = Stroke(width = 1.2.dp.toPx())
            )
        }

        Row(modifier = Modifier.fillMaxSize()) {
            items.forEachIndexed { index, item ->
                GlassTabCell(
                    item = item,
                    selected = index == selectedIndex,
                    onClick = { onSelect(index) }
                )
            }
        }
    }
}

@Composable
private fun RowScope.GlassTabCell(item: GlassTabItem, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val cellScale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else if (selected) 1.06f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
        label = "tabScale"
    )
    val tint by animateColorAsState(
        targetValue = if (selected) Color.White else TextSecondary,
        animationSpec = tween(220),
        label = "tabTint"
    )

    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = {
                    TapSound.play()
                    onClick()
                }
            )
            .graphicsLayer {
                scaleX = cellScale
                scaleY = cellScale
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = item.label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
