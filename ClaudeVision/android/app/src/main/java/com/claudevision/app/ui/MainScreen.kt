package com.claudevision.app.ui

import androidx.camera.core.CameraSelector
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ArrowCircleUp
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicNone
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NoPhotography
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.claudevision.app.DetectedCode
import com.claudevision.app.FrameStatus
import com.claudevision.app.SessionState
import com.claudevision.app.SessionViewModel
import com.claudevision.app.TranscriptMessage
import com.claudevision.app.VisionMode
import kotlinx.coroutines.delay

@Composable
fun MainScreen(
    vm: SessionViewModel,
    cameraAllowed: Boolean,
    // False while Settings covers the screen: a running preview under it can hold the display
    // at 60 Hz, which makes scrolling Settings stutter, and it isn't seen anyway.
    cameraOn: Boolean,
    onOpenSettings: () -> Unit,
    onRequestPermissions: () -> Unit,
    glassesActions: GlassesActions,
) {
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        when {
            vm.config.useGlasses -> GlassesView(vm.glassesStatus, vm.glassesView, vm.glassesPhoto, glassesActions)
            !cameraAllowed -> NoCameraNotice(onRequestPermissions)
            cameraOn -> CameraPreview(vm)
        }

        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.55f)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f), Color.Black.copy(alpha = 0.85f))
                    )
                )
        )
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(140.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent)))
        )

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            TopBar(vm, onOpenSettings, Modifier.padding(horizontal = 16.dp).padding(top = 4.dp))
            ModeSelector(vm, Modifier.padding(top = 6.dp))
            QuickActions(vm.modes.activeMode, onPick = vm::sendText)

            Spacer(Modifier.weight(1f))

            if (vm.transcript.isNotEmpty()) {
                Transcript(
                    vm.transcript,
                    Modifier
                        .padding(horizontal = 12.dp)
                        .heightIn(max = screenHeight * 0.35f)
                )
            }
            AnimatedVisibility(vm.liveTranscription.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
                LiveTranscription(vm.liveTranscription, Modifier.padding(horizontal = 16.dp).padding(top = 8.dp))
            }
            vm.codeToast?.let { code ->
                CodeToast(
                    code = code,
                    onCopy = { vm.copyCode(code) },
                    onSend = { vm.sendCodeToChat(code) },
                    onDismiss = vm::dismissCode,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(top = 6.dp),
                )
            }
            vm.errorMessage?.let { message ->
                ErrorBanner(message, onDismiss = { vm.errorMessage = null }, Modifier.padding(horizontal = 16.dp).padding(top = 6.dp))
            }
            TextInputBar(onSend = vm::sendText, Modifier.padding(horizontal = 16.dp).padding(top = 10.dp))
            BottomControls(vm, Modifier.padding(top = 8.dp, bottom = 8.dp))
        }
    }
}

// Camera

@Composable
private fun CameraPreview(vm: SessionViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
    LaunchedEffect(vm.lensFacing, lifecycleOwner) {
        vm.camera.bind(lifecycleOwner, previewView.surfaceProvider, vm.lensFacing)
    }
    DisposableEffect(Unit) {
        onDispose { vm.camera.unbind() }
    }
}

@Composable
private fun NoCameraNotice(onRequestPermissions: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.NoPhotography, null, tint = ClaudeOrange.copy(alpha = 0.6f), modifier = Modifier.size(52.dp))
        Text("Camera access is off", color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(top = 12.dp))
        TextButton(onClick = onRequestPermissions) { Text("Allow camera and microphone") }
    }
}

// Top

@Composable
private fun TopBar(vm: SessionViewModel, onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Pill {
            Box(
                Modifier
                    .size(8.dp)
                    .background(if (vm.isConnected) ReadyGreen else ListeningRed, CircleShape)
            )
            Icon(
                if (vm.isConnected) Icons.Filled.Bolt else Icons.Filled.WifiOff,
                contentDescription = if (vm.isConnected) "Connected to the Mac" else "Not connected",
                tint = if (vm.isConnected) Color.White else Color.White.copy(alpha = 0.5f),
                modifier = Modifier.size(13.dp),
            )
            Icon(
                frameIcon(vm.frameStatus),
                contentDescription = null,
                tint = frameColor(vm.frameStatus),
                modifier = Modifier.size(13.dp),
            )
        }
        Pill {
            Icon(stateIcon(vm.state), null, tint = stateColor(vm.state), modifier = Modifier.size(13.dp))
            Text(vm.state.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        if (vm.isProcessing) {
            CircularProgressIndicator(Modifier.size(18.dp), color = ClaudeOrange, strokeWidth = 2.dp)
        }
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Glass)
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onOpenSettings()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun Pill(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .background(Glass, CircleShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

// Modes

@Composable
private fun ModeSelector(vm: SessionViewModel, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    val modes = vm.modes.visibleModes
    val activeId = vm.modes.activeMode.id
    val listState = rememberLazyListState()
    LaunchedEffect(activeId) {
        val index = modes.indexOfFirst { it.id == activeId }
        if (index >= 0) listState.animateScrollToItem(index)
    }
    LazyRow(
        modifier,
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(modes, key = { it.id }) { mode ->
            ModePill(mode, active = mode.id == activeId) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                vm.modes.setActive(mode)
            }
        }
    }
}

@Composable
private fun ModePill(mode: VisionMode, active: Boolean, onClick: () -> Unit) {
    val color = parseHexColor(mode.color)
    val tint = if (active) Color.White else Color.White.copy(alpha = 0.75f)
    Row(
        Modifier
            .clip(CircleShape)
            .background(if (active) color.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.1f))
            .then(if (active) Modifier.border(1.5.dp, color, CircleShape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(ModeIcons.forName(mode.icon), contentDescription = null, tint = tint, modifier = Modifier.size(12.dp))
        Text(mode.name, color = tint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Suggested questions, shown for a few seconds after the mode changes. */
@Composable
private fun QuickActions(mode: VisionMode, onPick: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(mode.id) {
        visible = true
        delay(4000)
        visible = false
    }
    val color = parseHexColor(mode.color)
    AnimatedVisibility(visible, enter = fadeIn(tween(200)), exit = fadeOut(tween(500))) {
        LazyRow(
            Modifier.padding(top = 6.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(mode.quickActions) { action ->
                Text(
                    action,
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(color.copy(alpha = 0.3f))
                        .border(0.5.dp, Color.White.copy(alpha = 0.15f), CircleShape)
                        .clickable { onPick(action) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

// Conversation

@Composable
private fun Transcript(messages: List<TranscriptMessage>, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }
    LazyColumn(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.3f)),
        state = listState,
        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(messages, key = { it.key }) { MessageBubble(it) }
    }
}

@Composable
private fun MessageBubble(message: TranscriptMessage) {
    val user = message.fromUser
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        horizontalArrangement = if (user) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier
                .widthIn(max = 290.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = if (user) 16.dp else 4.dp,
                        bottomEnd = if (user) 4.dp else 16.dp,
                    )
                )
                .background(if (user) Color(0xFF0A84FF).copy(alpha = 0.25f) else Color.White.copy(alpha = 0.1f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = if (user) Alignment.End else Alignment.Start,
        ) {
            Text(
                if (user) "YOU" else "CLAUDE",
                color = if (user) Color(0xFF64A8FF) else ClaudeOrange,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                message.text,
                color = Color.White,
                fontSize = 14.sp,
                textAlign = if (user) TextAlign.End else TextAlign.Start,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun LiveTranscription(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Glass)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.GraphicEq, null, tint = ClaudeOrange, modifier = Modifier.size(15.dp))
        Text(text, color = Color.White, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CodeToast(
    code: DetectedCode,
    onCopy: () -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val green = Color(0xFF30D158)
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Glass)
            .border(1.dp, green.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.QrCode, null, tint = green, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f)) {
            Text(code.type.uppercase(), color = green.copy(alpha = 0.8f), fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text(code.value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.ContentCopy, "Copy code", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
        }
        IconButton(onClick = onSend, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.ArrowCircleUp, "Ask Claude about this code", tint = green, modifier = Modifier.size(28.dp))
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Filled.Close, "Dismiss", tint = Color.White.copy(alpha = 0.5f), modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFD70015).copy(alpha = 0.85f))
            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.Warning, null, tint = Color.White, modifier = Modifier.size(15.dp))
        Text(message, color = Color.White, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Filled.Close, "Dismiss error", tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(14.dp))
        }
    }
}

// Bottom

@Composable
private fun TextInputBar(onSend: (String) -> Boolean, modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf("") }
    val send = {
        // Text the app couldn't send (still waiting for Claude, not connected) stays in the box.
        if (text.isBlank() || onSend(text)) text = ""
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Glass)
            .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 12.dp)
                .semantics { contentDescription = "Message" },
            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
            cursorBrush = SolidColor(ClaudeOrange),
            maxLines = 4,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            decorationBox = { inner ->
                Box {
                    if (text.isEmpty()) Text("Message...", color = Color.White.copy(alpha = 0.45f), fontSize = 15.sp)
                    inner()
                }
            },
        )
        AnimatedVisibility(text.isNotEmpty(), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
            IconButton(onClick = send) {
                Icon(Icons.Filled.ArrowCircleUp, "Send", tint = ClaudeOrange, modifier = Modifier.size(30.dp))
            }
        }
    }
}

@Composable
private fun BottomControls(vm: SessionViewModel, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Glass)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SideButton(Icons.Filled.RestartAlt, "Reset", Color.White.copy(alpha = 0.65f), Modifier.weight(1f)) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            vm.resetConversation()
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            MicButton(vm)
        }
        SideButton(
            Icons.Filled.Cameraswitch,
            if (vm.lensFacing == CameraSelector.LENS_FACING_BACK) "Back" else "Front",
            frameColor(vm.frameStatus),
            Modifier.weight(1f),
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            vm.flipCamera()
        }
    }
}

@Composable
private fun SideButton(icon: ImageVector, label: String, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Text(label, color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun MicButton(vm: SessionViewModel) {
    val haptic = LocalHapticFeedback.current
    val color = when (vm.state) {
        SessionState.Listening -> ListeningRed
        SessionState.Thinking -> ClaudeOrange
        SessionState.Speaking -> SpeakingBlue
        else -> if (vm.isConnected) ClaudeOrange else Color.Gray
    }
    val description = when {
        vm.state == SessionState.Speaking -> "Stop speaking"
        vm.isProcessing -> "Stop waiting"
        vm.state == SessionState.Listening -> "Stop listening"
        vm.isConnected -> "Talk"
        else -> "Connect"
    }
    Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) {
        if (vm.state == SessionState.Listening) {
            val pulse = rememberInfiniteTransition(label = "pulse")
            val scale by pulse.animateFloat(1f, 1.18f, infiniteRepeatable(tween(1200), RepeatMode.Restart), label = "scale")
            val alpha by pulse.animateFloat(0.7f, 0f, infiniteRepeatable(tween(1200), RepeatMode.Restart), label = "alpha")
            Box(
                Modifier
                    .size(76.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    }
                    .border(3.dp, ListeningRed, CircleShape)
            )
        }
        Box(
            Modifier
                .size(72.dp)
                .shadow(12.dp, CircleShape, ambientColor = color, spotColor = color)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(color, color.copy(alpha = 0.8f))))
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.onMicPressed()
                }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            if (vm.isProcessing) {
                CircularProgressIndicator(Modifier.size(26.dp), color = Color.White, strokeWidth = 2.5.dp)
            } else {
                Icon(micIcon(vm.state), contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
            }
        }
    }
}

// Helpers

private fun stateIcon(state: SessionState): ImageVector = when (state) {
    SessionState.Disconnected -> Icons.Filled.WifiOff
    SessionState.Connecting -> Icons.Filled.Sync
    SessionState.Ready -> Icons.Filled.Check
    SessionState.Listening -> Icons.Filled.GraphicEq
    SessionState.Thinking -> Icons.Filled.Psychology
    SessionState.Speaking -> Icons.AutoMirrored.Filled.VolumeUp
}

private fun stateColor(state: SessionState): Color = when (state) {
    SessionState.Disconnected -> ListeningRed
    SessionState.Connecting -> ThinkingYellow
    SessionState.Ready -> ReadyGreen
    SessionState.Listening -> ClaudeOrange
    SessionState.Thinking -> ThinkingYellow
    SessionState.Speaking -> SpeakingBlue
}

private fun micIcon(state: SessionState): ImageVector = when (state) {
    SessionState.Listening -> Icons.Filled.Mic
    SessionState.Thinking -> Icons.Filled.MoreHoriz
    SessionState.Speaking -> Icons.Filled.Stop
    SessionState.Disconnected, SessionState.Connecting -> Icons.Filled.WifiOff
    SessionState.Ready -> Icons.Filled.MicNone
}

private fun frameIcon(status: FrameStatus): ImageVector =
    if (status is FrameStatus.Error) Icons.Filled.NoPhotography else Icons.Filled.PhotoCamera

private fun frameColor(status: FrameStatus): Color = when (status) {
    FrameStatus.On -> ReadyGreen
    FrameStatus.Starting -> ThinkingYellow
    is FrameStatus.Error -> ListeningRed
    FrameStatus.Off -> Color.White.copy(alpha = 0.5f)
}
