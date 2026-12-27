package com.claudevision.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.claudevision.app.GlassesStatus

/** What the person can do about the glasses from a button. */
class GlassesActions(val connect: () -> Unit, val allowCamera: () -> Unit, val update: () -> Unit, val retry: () -> Unit)

/**
 * Stands in for the camera preview: what the glasses see now, else the last photo Claude was
 * shown, else the next step to take. The whole picture, never cropped, because it is for aiming.
 */
@Composable
fun GlassesView(status: GlassesStatus, live: Bitmap?, photo: ByteArray?, actions: GlassesActions) {
    val still = remember(photo) {
        photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
    }
    val picture = live?.asImageBitmap() ?: still
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (picture != null) {
            Image(picture, contentDescription = if (live != null) "What the glasses see" else "The last photo from the glasses", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        if (picture == null || status != GlassesStatus.Ready) GlassesStep(status, actions, Modifier.padding(32.dp))
    }
}

/** Where the glasses are, in one line, with the button for the next step if there is one. */
@Composable
fun GlassesStep(status: GlassesStatus, actions: GlassesActions, modifier: Modifier = Modifier) {
    val (text, button, action) = when (status) {
        GlassesStatus.Off -> Triple("The glasses are off.", "Connect", actions.retry)
        GlassesStatus.NeedsMetaAi -> Triple("Connect VisionClaude to your glasses in the Meta AI app.", "Open Meta AI", actions.connect)
        GlassesStatus.NeedsCamera -> Triple("Let VisionClaude use the glasses' camera.", "Ask Meta AI", actions.allowCamera)
        GlassesStatus.NeedsUpdate -> Triple("The glasses need an update from Meta AI. Keep them on and nearby.", "Update in Meta AI", actions.update)
        GlassesStatus.Connecting -> Triple("Connecting to the glasses…", null, null)
        GlassesStatus.Ready -> Triple("The glasses are ready. Ask what you're looking at.", null, null)
        GlassesStatus.Paused -> Triple("The glasses are paused. Put them on and tap the touchpad once.", "Reconnect", actions.retry)
        is GlassesStatus.Problem -> Triple(status.message, "Reconnect", actions.retry)
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text, color = Color.White.copy(alpha = 0.8f), textAlign = TextAlign.Center)
        if (button != null && action != null) TextButton(onClick = action) { Text(button) }
    }
}
