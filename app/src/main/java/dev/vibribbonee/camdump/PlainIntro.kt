package dev.vibribbonee.camdump

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow

private const val PLAIN_MS = 1150L
private const val PLAIN_EXIT_MS = 320L

/**
 * The splash when GB mode is off: the smooth app icon springs in, the name rises in under it, then it all fades
 * into the app. About a second and a half; a tap skips it. No sound (sounds belong to GB mode).
 */
@Composable
fun PlainIntro(title: String, startedAt: Long, onDone: () -> Unit) {
    val done by rememberUpdatedState(onDone)
    var t by remember { mutableLongStateOf(0L) }
    var exitAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(startedAt) {
        while (true) {
            withFrameMillis { }
            t = android.os.SystemClock.uptimeMillis() - startedAt
            if (exitAt == null && t >= PLAIN_MS) exitAt = PLAIN_MS
            val e = exitAt
            if (e != null && t >= e + PLAIN_EXIT_MS) break
        }
        done()
    }
    androidx.activity.compose.BackHandler { if (exitAt == null) exitAt = t }
    val e = exitAt
    val out = if (e == null) 0f else ((t - e).toFloat() / PLAIN_EXIT_MS).coerceIn(0f, 1f)
    fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).pow(3)
    // Icon: a spring from small to full size (a little overshoot, settles), fading in over the first part.
    val q = (t / 520f).coerceIn(0f, 1f)
    val spring = 1f - exp(-5.5f * q) * kotlin.math.cos(2.2f * PI.toFloat() * q) * (1f - q)
    val iconScale = (0.55f + 0.45f * spring) * (1f + 0.06f * ease(out))
    val iconAlpha = ease(t / 220f)
    // Name: rises 14 dp and fades in, a beat after the icon.
    val n = ease((t - 260) / 380f)
    val sub = ease((t - 420) / 380f)
    val c = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = 1f - out }.background(c.background)
            .clickable(remember { MutableInteractionSource() }, null) { if (exitAt == null) exitAt = t },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(Modifier.size(112.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale; alpha = iconAlpha }
                .clip(RoundedCornerShape(30.dp))) {
                // The adaptive icon's own layers (an adaptive icon can't be drawn whole here); the 108-unit art is
                // cropped to its middle 72 units like a launcher does.
                Image(painterResource(R.drawable.ic_modern_background), null, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.5f; scaleY = 1.5f })
                Image(painterResource(R.drawable.ic_modern_foreground), null, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.5f; scaleY = 1.5f })
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val words = title.split(' ', limit = 2)
                Text(words[0], style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, color = c.onBackground,
                    modifier = Modifier.graphicsLayer { alpha = n; translationY = (1f - n) * 14.dp.toPx() })
                if (words.size > 1) Text(words[1], style = MaterialTheme.typography.titleMedium, color = c.primary,
                    modifier = Modifier.padding(top = 2.dp).graphicsLayer { alpha = sub; translationY = (1f - sub) * 10.dp.toPx() })
            }
        }
    }
}
