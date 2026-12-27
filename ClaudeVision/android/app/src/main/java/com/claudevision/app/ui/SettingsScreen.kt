package com.claudevision.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.claudevision.app.ElevenLabsVoice
import com.claudevision.app.FrameStatus
import com.claudevision.app.SessionState
import com.claudevision.app.SessionViewModel
import com.claudevision.app.SpeechLanguage
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val Background = Color(0xFF0E0E0E)
private val Card = Color(0xFF1C1C1E)
private val Secondary = Color.White.copy(alpha = 0.55f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SessionViewModel, glassesActions: GlassesActions, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var showAddMode by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = Background,
        contentColor = Color.White,
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Background),
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            ConnectionSection(vm)
            ServerSection(vm)
            ModesSection(vm, onAdd = { showAddMode = true })
            GlassesSection(vm, glassesActions)
            CameraSection(vm)
            VoiceSection(vm)
            ElevenLabsSection(vm)
            Spacer(Modifier.height(32.dp))
        }
    }

    if (showAddMode) {
        AddModeDialog(
            onDismiss = { showAddMode = false },
            onSave = { name, icon, color, prompt, actions ->
                vm.modes.addCustomMode(name, icon, color, prompt, actions)
                showAddMode = false
            },
        )
    }
}

@Composable
private fun Section(title: String, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Text(
        title.uppercase(),
        color = Secondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 22.dp, bottom = 8.dp, start = 4.dp),
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Card)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
    if (footer != null) {
        Text(footer, color = Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp))
    }
}

@Composable
private fun ConnectionSection(vm: SessionViewModel) {
    Section("Connection") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val color = when {
                vm.isConnected -> ReadyGreen
                vm.state == SessionState.Connecting -> ThinkingYellow
                else -> ListeningRed
            }
            Box(
                Modifier
                    .size(10.dp)
                    .background(color, CircleShape)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        vm.isConnected -> "Connected to Claude Code"
                        vm.state == SessionState.Connecting -> "Connecting…"
                        else -> "Not connected"
                    },
                    fontWeight = FontWeight.SemiBold,
                )
                Text(vm.config.displayAddress, color = Secondary, fontSize = 13.sp)
            }
            if (vm.isConnected) {
                OutlinedButton(onClick = vm::disconnect) { Text("Disconnect") }
            } else {
                Button(onClick = vm::connect) { Text("Connect") }
            }
        }
    }
}

@Composable
private fun ServerSection(vm: SessionViewModel) {
    val config = vm.config
    val scope = rememberCoroutineScope()
    var portText by remember { mutableStateOf(config.port.toString()) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    Section(
        "Mac",
        footer = "On the Mac, open http://localhost:18790 while Claude Code runs with the visionclaude channel. The dashboard shows the Mac's IP address and the channel token. The phone must be on the same network.",
    ) {
        OutlinedTextField(
            value = config.host,
            onValueChange = { vm.updateConfig(vm.config.copy(host = it.trim())) },
            label = { Text("Mac IP address, or an https:// address") },
            placeholder = { Text("192.168.1.20") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = portText,
            onValueChange = { value ->
                portText = value.filter(Char::isDigit).take(5)
                portText.toIntOrNull()?.let { vm.updateConfig(vm.config.copy(port = it)) }
            },
            label = { Text("Port") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        SecretField("Channel token", config.channelToken) { vm.updateConfig(vm.config.copy(channelToken = it.trim())) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    testResult = null
                    scope.launch {
                        testResult = vm.testConnection()
                        testing = false
                    }
                },
            ) { Text("Test connection") }
            if (testing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        testResult?.let { Text(it, fontSize = 13.sp, color = Color.White.copy(alpha = 0.8f)) }
    }
}

@Composable
private fun SecretField(label: String, value: String, onChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (visible) "Hide $label" else "Show $label",
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ModesSection(vm: SessionViewModel, onAdd: () -> Unit) {
    Section(
        "Modes",
        footer = "A mode adds expert instructions to every message. Switch built-in modes off to hide them from the bar.",
    ) {
        Text("Active: ${vm.modes.activeMode.name}", color = Secondary, fontSize = 13.sp)
        vm.modes.allModes.forEach { mode ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(parseHexColor(mode.color)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(ModeIcons.forName(mode.icon), null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(12.dp))
                Text(mode.name, modifier = Modifier.weight(1f))
                if (mode.isBuiltIn) {
                    Switch(
                        checked = vm.modes.isVisible(mode.id),
                        onCheckedChange = { vm.modes.toggleBuiltInVisibility(mode.id) },
                    )
                } else {
                    Text("Custom", color = Secondary, fontSize = 12.sp)
                    IconButton(onClick = { vm.modes.deleteCustomMode(mode.id) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete ${mode.name}", tint = ListeningRed)
                    }
                }
            }
        }
        TextButton(onClick = onAdd) {
            Icon(Icons.Filled.Add, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add custom mode")
        }
    }
}

@Composable
private fun GlassesSection(vm: SessionViewModel, actions: GlassesActions) {
    val config = vm.config
    Section(
        "Ray-Ban Meta glasses",
        footer = "Each question takes a photo with the glasses, and their light shows while the camera is ready. " +
            "Needs the Meta AI app with Developer Mode on. Talking through the glasses works without it, " +
            "with the phone's camera, once they are connected to the phone over Bluetooth.",
    ) {
        SwitchRow("Look through the glasses", config.useGlasses, vm::setUseGlasses)
        if (config.useGlasses) GlassesStep(vm.glassesStatus, actions)
        SwitchRow("Talk through the glasses", config.useHeadsetMic) {
            vm.updateConfig(vm.config.copy(useHeadsetMic = it))
        }
        if (config.useHeadsetMic && !vm.headsetConnected) {
            Text("No Bluetooth headset is connected, so the phone's microphone is used.", color = Secondary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CameraSection(vm: SessionViewModel) {
    val config = vm.config
    Section(
        "Camera",
        footer = "Claude gets the latest frame with each message. A shorter interval keeps it fresher; higher quality reads small text better but sends more data.",
    ) {
        LabeledSlider(
            label = "Frame interval",
            valueText = String.format(Locale.US, "%.1f s", config.frameIntervalSec),
            value = config.frameIntervalSec,
            range = 0.5f..5f,
            steps = 8,
        ) { vm.updateConfig(vm.config.copy(frameIntervalSec = (it * 2).roundToInt() / 2f)) }
        LabeledSlider(
            label = "JPEG quality",
            valueText = "${(config.jpegQuality * 100).roundToInt()}%",
            value = config.jpegQuality,
            range = 0.1f..1f,
            steps = 8,
        ) { vm.updateConfig(vm.config.copy(jpegQuality = (it * 10).roundToInt() / 10f)) }
        val context = LocalContext.current
        val cameraAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        Row {
            Text("Status", modifier = Modifier.weight(1f))
            Text(
                when (val s = vm.frameStatus) {
                    is FrameStatus.Error -> s.message
                    else -> if (cameraAllowed) "Paused while Settings is open" else "No camera access"
                },
                color = Secondary,
            )
        }
    }
}

@Composable
private fun VoiceSection(vm: SessionViewModel) {
    val config = vm.config
    var languageMenuOpen by remember { mutableStateOf(false) }
    val phoneLanguage = Locale.getDefault().let { "Phone language (${it.getDisplayLanguage(it)})" }
    Section(
        "Voice",
        footer = "Pick the language you speak: the app listens in it, the phone's voice reads replies in it, " +
            "and Claude answers in it. The pause is how long the app waits after you stop talking before it sends.",
    ) {
        Box {
            OutlinedButton(onClick = { languageMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                val current = if (config.speechLanguage.isEmpty()) phoneLanguage else SpeechLanguage.nameFor(config.speechLanguage)
                Text("Speech language: $current")
            }
            DropdownMenu(expanded = languageMenuOpen, onDismissRequest = { languageMenuOpen = false }) {
                (listOf(SpeechLanguage("", phoneLanguage)) + SpeechLanguage.all).forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.name) },
                        onClick = {
                            vm.updateConfig(vm.config.copy(speechLanguage = option.tag))
                            languageMenuOpen = false
                        },
                    )
                }
            }
        }
        LabeledSlider(
            label = "Pause before sending",
            valueText = String.format(Locale.US, "%.1f s", config.pauseThresholdSec),
            value = config.pauseThresholdSec,
            range = 0.5f..3f,
            steps = 4,
        ) { vm.updateConfig(vm.config.copy(pauseThresholdSec = (it * 2).roundToInt() / 2f)) }
        Row {
            Text("Reply voice", modifier = Modifier.weight(1f))
            Text(if (config.elevenLabsApiKey.isBlank()) "Phone voice" else "ElevenLabs", color = Secondary)
        }
        if (!vm.speechAvailable) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Warning, null, tint = ThinkingYellow, modifier = Modifier.size(16.dp))
                Text(
                    "This phone has no speech recognition service, so you'll need to type. Turning on the Google app usually adds one.",
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun ElevenLabsSection(vm: SessionViewModel) {
    val config = vm.config
    var menuOpen by remember { mutableStateOf(false) }
    val voice = ElevenLabsVoice.forId(config.elevenLabsVoiceId)
    Section(
        "ElevenLabs",
        footer = "Optional. When the Mac has its own ElevenLabs key (set on the dashboard), replies arrive as audio and this isn't used. Otherwise a key here gives a better voice than the phone's.",
    ) {
        SecretField("ElevenLabs API key", config.elevenLabsApiKey) { vm.updateConfig(vm.config.copy(elevenLabsApiKey = it.trim())) }
        Box {
            OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Voice: ${voice.name} · ${voice.description}")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                ElevenLabsVoice.all.forEach { option ->
                    DropdownMenuItem(
                        text = { Text("${option.name} · ${option.description}") },
                        onClick = {
                            vm.updateConfig(vm.config.copy(elevenLabsVoiceId = option.id))
                            menuOpen = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Column {
        Row {
            Text(label, modifier = Modifier.weight(1f))
            Text(valueText, color = Secondary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddModeDialog(
    onDismiss: () -> Unit,
    onSave: (name: String, icon: String, color: String, prompt: String, quickActions: List<String>) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf("star") }
    var color by remember { mutableStateOf(ModeColors.first()) }
    var prompt by remember { mutableStateOf("") }
    var actions by remember { mutableStateOf("") }
    val canSave = name.isNotBlank() && prompt.isNotBlank()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Background)
                .systemBarsPadding()
                .imePadding()
        ) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Text("New mode", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                TextButton(
                    enabled = canSave,
                    onClick = {
                        val quick = actions.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        onSave(name, icon, color, prompt, quick)
                    },
                ) { Text("Save") }
            }
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    placeholder = { Text("e.g. Chef, Gardener, Tutor") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Icon", color = Secondary, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeIcons.customChoices.forEach { (key, vector) ->
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (key == icon) parseHexColor(color) else Color.White.copy(alpha = 0.08f))
                                .clickable { icon = key },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(vector, contentDescription = key, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                Text("Color", color = Secondary, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ModeColors.forEach { hex ->
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(parseHexColor(hex))
                                .then(if (hex == color) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
                                .clickable { color = hex }
                        )
                    }
                }
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("Instructions for Claude") },
                    placeholder = { Text("The expertise and the style of answer you want in this mode") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = actions,
                    onValueChange = { actions = it },
                    label = { Text("Quick actions, separated by commas") },
                    placeholder = { Text("What is this?, Check condition, Read label") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
