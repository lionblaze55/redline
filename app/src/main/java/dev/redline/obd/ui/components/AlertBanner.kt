/*
 * The banner that slides in at the top when an alert fires (e.g. "Coolant temperature high, 232
 * °F") and hides itself after a few seconds. Deliberately small: a warning should never cover the
 * gauges.
 */
package dev.redline.obd.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.ui.theme.LocalGauge
import kotlinx.coroutines.delay

/** A small pill at the top of the screen when an alert fires. Calm, readable, gone in five seconds. */
@Composable
fun AlertBanner(app: RedlineApp, modifier: Modifier = Modifier) {
    val g = LocalGauge.current
    var text by remember { mutableStateOf<String?>(null) }
    var stamp by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) { app.obd.alerts.collect { e -> text = app.alertPlayer.describe(e); stamp = e.time } }
    LaunchedEffect(stamp) { if (stamp > 0) { delay(5_000); text = null } }
    AnimatedVisibility(text != null, modifier, enter = slideInVertically { -it }, exit = fadeOut()) {
        Row(
            Modifier.padding(12.dp).clip(RoundedCornerShape(50)).background(Color(0xF01A1410))
                .border(1.dp, g.warn.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(g.warn)
            Spacer(Modifier.width(10.dp))
            Text(text ?: "", color = Color(0xFFFFE2B0), fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}
