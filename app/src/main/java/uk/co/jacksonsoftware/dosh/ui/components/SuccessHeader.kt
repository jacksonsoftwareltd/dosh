package uk.co.jacksonsoftware.dosh.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.co.jacksonsoftware.dosh.ui.theme.SuccessGreen

@Composable
fun SuccessHeader(title: String, style: TextStyle = MaterialTheme.typography.headlineLarge) {
    val circle = remember { Animatable(0f) }
    val tick = remember { Animatable(0f) }
    val message = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { circle.animateTo(1f, tween(350)) }
        launch { message.animateTo(1f, tween(300, delayMillis = 240)) }
        tick.animateTo(0.4f, tween(110, delayMillis = 130))
        tick.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 350f))
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(120.dp).graphicsLayer {
                alpha = circle.value
                scaleX = 0.4f + 0.6f * circle.value
                scaleY = scaleX
            }.background(SuccessGreen, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.background,
                modifier = Modifier.size(80.dp).graphicsLayer {
                    scaleX = tick.value
                    scaleY = tick.value
                },
            )
        }
        Spacer(Modifier.height(28.dp))
        Text(
            title,
            style = style,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer {
                alpha = message.value
                translationY = 12.dp.toPx() * (1f - message.value)
            },
        )
    }
}