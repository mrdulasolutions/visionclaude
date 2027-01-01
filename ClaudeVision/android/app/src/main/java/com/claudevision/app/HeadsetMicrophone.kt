package com.claudevision.app

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * Listens through a Bluetooth headset, which is what the glasses are to the phone. The headset
 * is only held while listening: its call channel would otherwise make replies sound like a
 * phone call instead of music. Without one connected, listening uses the phone's microphone.
 * Use from the main thread only.
 */
class HeadsetMicrophone(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var closeRoute: (() -> Unit)? = null

    /** Whether a headset with a microphone is connected. Always false before Android 12. */
    fun isConnected(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && headset() != null

    /** Calls [ready] once the headset carries the sound, or right away if there is none. */
    fun open(ready: () -> Unit) {
        close()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val device = headset()
            if (device != null) return route(device, ready)
        }
        ready()
    }

    fun close() {
        closeRoute?.invoke()
        closeRoute = null
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun headset(): AudioDeviceInfo? = audio.availableCommunicationDevices.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun route(device: AudioDeviceInfo, ready: () -> Unit) {
        var waiting = true
        val proceed = Runnable {
            if (waiting) {
                waiting = false
                ready()
            }
        }
        val listener = AudioManager.OnCommunicationDeviceChangedListener { if (it?.id == device.id) proceed.run() }
        audio.addOnCommunicationDeviceChangedListener(handler::post, listener)
        closeRoute = {
            waiting = false
            handler.removeCallbacks(proceed)
            audio.removeOnCommunicationDeviceChangedListener(listener)
            audio.clearCommunicationDevice()
            audio.mode = AudioManager.MODE_NORMAL
        }
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (audio.setCommunicationDevice(device)) {
            // The change isn't always reported, so listening starts by then in any case.
            handler.postDelayed(proceed, OPEN_TIMEOUT_MS)
        } else {
            Log.w(TAG, "The headset's microphone is not available; using the phone's")
            close()
            ready()
        }
    }

    companion object {
        private const val TAG = "HeadsetMicrophone"
        private const val OPEN_TIMEOUT_MS = 2_000L
    }
}
