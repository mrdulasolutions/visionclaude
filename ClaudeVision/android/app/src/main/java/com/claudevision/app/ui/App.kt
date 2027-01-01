package com.claudevision.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.claudevision.app.SessionState
import com.claudevision.app.SessionViewModel
import kotlinx.coroutines.delay

@Composable
fun VisionClaudeApp(vm: SessionViewModel = viewModel()) {
    val context = LocalContext.current
    var cameraAllowed by remember { mutableStateOf(context.has(Manifest.permission.CAMERA)) }
    // First launch: there is no Mac address yet, so start in Settings.
    var showSettings by rememberSaveable { mutableStateOf(vm.config.baseUrl() == null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        cameraAllowed = context.has(Manifest.permission.CAMERA)
        vm.onPermissionsChecked(cameraAllowed, context.has(Manifest.permission.RECORD_AUDIO))
    }
    val requestPermissions = {
        permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }

    LaunchedEffect(Unit) {
        if (context.has(Manifest.permission.CAMERA) && context.has(Manifest.permission.RECORD_AUDIO)) {
            vm.onPermissionsChecked(cameraAllowed = true, micAllowed = true)
        } else {
            requestPermissions()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.onAppStarted()
                Lifecycle.Event.ON_STOP -> vm.onAppStopped()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // The screen stays on while a conversation is going and for a minute after it, then the
    // phone's own timeout applies. With the screen off the activity stops, and the camera and
    // the microphone with it. Kept on for good (as the iPhone app does), the camera running
    // nonstop heats the phone even when it lies untouched. Waiting for Claude ends on its own
    // after a few minutes, so an unanswered question doesn't keep the screen on either.
    val talking = vm.state == SessionState.Listening || vm.state == SessionState.Thinking ||
        vm.state == SessionState.Speaking
    val view = LocalView.current
    LaunchedEffect(talking) {
        if (!talking) delay(KEEP_SCREEN_ON_AFTER_MS)
        view.keepScreenOn = talking
    }

    Box(Modifier.fillMaxSize()) {
        MainScreen(
            vm = vm,
            cameraAllowed = cameraAllowed,
            cameraOn = !showSettings,
            onOpenSettings = { showSettings = true },
            onRequestPermissions = requestPermissions,
        )
        if (showSettings) {
            SettingsScreen(
                vm = vm,
                onClose = {
                    showSettings = false
                    vm.onSettingsClosed()
                },
            )
        }
    }
}

private const val KEEP_SCREEN_ON_AFTER_MS = 60_000L

private fun Context.has(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
