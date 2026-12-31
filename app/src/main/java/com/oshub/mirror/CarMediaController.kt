package com.oshub.mirror

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Media-key, volume and audio-route helpers used both by the phone dashboard and the car screen.
 *
 * Honest Android Auto rule: audio playback of apps on the phone (music, video, YouTube, Neshan
 * navigation prompts, Telegram voice notes, …) is already routed by Android to the car speakers
 * over Bluetooth (A2DP) or the Android Auto USB/audio channel. Android Auto does not let a
 * navigation app inject raw PCM into its surface, so OSHub Mirror never takes audio focus and
 * never pauses the user's music — it only provides media transport keys, volume and mute controls
 * plus live routing diagnostics.
 */
object CarMediaController {

    private const val TAG = "OSHubMirrorMedia"

    /** Summary of the currently connected audio output devices. */
    data class AudioRoute(
        val hasBluetooth: Boolean,
        val hasUsb: Boolean,
        val hasWired: Boolean,
        val hasBuiltInSpeaker: Boolean,
        val deviceLabels: List<String>
    ) {
        val hasExternal: Boolean get() = hasBluetooth || hasUsb || hasWired

        fun summary(): String = when {
            hasBluetooth && hasUsb -> "بلوتوث + USB وصل است (صدای گوشی خودکار از سیستم صوتی خودرو پخش می‌شود)"
            hasBluetooth -> "بلوتوث وصل است — صدای برنامه‌های گوشی خودکار از بلندگوی خودرو/هدفون پخش می‌شود"
            hasUsb -> "خروجی USB (Android Auto / هدست) شناسایی شد — صدا از سیستم خودرو پخش می‌شود"
            hasWired -> "هدست/خروجی سیمی وصل است — صدا از آن پخش می‌شود"
            hasBuiltInSpeaker -> "فقط بلندگوی گوشی — برای صدای ماشین بلوتوث یا Android Auto را وصل کنید"
            else -> "خروجی صوتی شناسایی نشد"
        }
    }

    private fun audioManager(context: Context): AudioManager? =
        try {
            context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        } catch (t: Throwable) {
            Log.w(TAG, "AudioManager unavailable", t)
            null
        }

    // ---------------------------------------------------------------------------------------
    // Media transport keys (no audio focus, never pauses the user's music)
    // ---------------------------------------------------------------------------------------

    fun sendMediaKey(context: Context, keyCode: Int) {
        val am = audioManager(context) ?: return
        try {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        } catch (t: Throwable) {
            Log.w(TAG, "dispatchMediaKeyEvent($keyCode) failed", t)
        }
    }

    fun playPause(context: Context) = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

    fun next(context: Context) = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)

    fun previous(context: Context) = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    // ---------------------------------------------------------------------------------------
    // Music volume & mute
    // ---------------------------------------------------------------------------------------

    fun musicVolume(context: Context): Int =
        try {
            audioManager(context)?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
        } catch (t: Throwable) {
            0
        }

    fun musicMaxVolume(context: Context): Int =
        try {
            max(1, audioManager(context)?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 1)
        } catch (t: Throwable) {
            1
        }

    fun musicVolumePercent(context: Context): Int {
        val maxVol = musicMaxVolume(context)
        val vol = musicVolume(context)
        return ((vol.toFloat() / maxVol.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
    }

    fun isMuted(context: Context): Boolean =
        try {
            audioManager(context)?.isStreamMute(AudioManager.STREAM_MUSIC) ?: false
        } catch (t: Throwable) {
            false
        }

    /** Adjusts the media stream by [delta] steps (negative = quieter). Returns the new volume index. */
    fun adjustMusicVolume(context: Context, delta: Int): Int {
        val am = audioManager(context) ?: return 0
        if (delta == 0) return musicVolume(context)
        try {
            val direction = if (delta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            repeat(kotlin.math.abs(delta)) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
            }
            // Raising the volume while muted should also unmute — same as the hardware keys.
            if (delta > 0 && runCatching { am.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false)) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "adjustStreamVolume failed", t)
        }
        return musicVolume(context)
    }

    fun setMusicVolumeToMax(context: Context) {
        val am = audioManager(context) ?: return
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, musicMaxVolume(context), 0)
        } catch (t: Throwable) {
            Log.w(TAG, "setStreamVolume failed", t)
        }
    }

    /** Toggles the media stream mute state. Returns true when now muted. */
    fun toggleMute(context: Context): Boolean {
        val am = audioManager(context) ?: return false
        val nextMuted = !isMuted(context)
        try {
            am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (nextMuted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                0
            )
        } catch (t: Throwable) {
            Log.w(TAG, "toggleMute failed", t)
            return isMuted(context)
        }
        return isMuted(context)
    }

    // ---------------------------------------------------------------------------------------
    // Audio routing diagnostics (Bluetooth / USB / wired outputs)
    // ---------------------------------------------------------------------------------------

    fun getAudioRoute(context: Context): AudioRoute {
        val am = audioManager(context)
        if (am == null) return AudioRoute(false, false, false, false, emptyList())
        val devices: List<AudioDeviceInfo> = try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        } catch (t: Throwable) {
            Log.w(TAG, "getDevices failed", t)
            emptyList()
        }
        var bluetooth = false
        var usb = false
        var wired = false
        var speaker = false
        val labels = ArrayList<String>()
        for (device in devices) {
            val type = device.type
            when (type) {
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> {
                    speaker = true
                    addLabel(labels, "بلندگوی گوشی")
                }
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> addLabel(labels, "دریچهٔ گوشی")
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> {
                    bluetooth = true
                    addLabel(labels, "بلوتوث A2DP")
                }
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                    bluetooth = true
                    addLabel(labels, "بلوتوث SCO")
                }
                AudioDeviceInfo.TYPE_USB_HEADSET -> {
                    usb = true
                    addLabel(labels, "USB Headset")
                }
                AudioDeviceInfo.TYPE_USB_DEVICE -> {
                    usb = true
                    addLabel(labels, "USB")
                }
                AudioDeviceInfo.TYPE_USB_ACCESSORY -> {
                    usb = true
                    addLabel(labels, "USB Accessory")
                }
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> {
                    wired = true
                    addLabel(labels, "هدست سیمی")
                }
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> {
                    wired = true
                    addLabel(labels, "هدفون سیمی")
                }
                AudioDeviceInfo.TYPE_AUX_LINE, AudioDeviceInfo.TYPE_LINE_ANALOG -> {
                    wired = true
                    addLabel(labels, "AUX / Line")
                }
                AudioDeviceInfo.TYPE_LINE_DIGITAL, AudioDeviceInfo.TYPE_HDMI -> {
                    wired = true
                    addLabel(labels, "HDMI / Digital")
                }
                AudioDeviceInfo.TYPE_BLE_HEADSET -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        bluetooth = true
                        addLabel(labels, "بلوتوث LE")
                    }
                }
                AudioDeviceInfo.TYPE_BLE_BROADCAST -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        bluetooth = true
                        addLabel(labels, "بلوتوث LE Broadcast")
                    }
                }
                AudioDeviceInfo.TYPE_BLE_SPEAKER -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        bluetooth = true
                        addLabel(labels, "بلندگوی بلوتوث LE")
                    }
                }
                AudioDeviceInfo.TYPE_TELEPHONY -> addLabel(labels, "Telephony")
                else -> {
                    val name = runCatching { device.productName?.toString() }.getOrNull()
                    if (!name.isNullOrBlank()) addLabel(labels, name.take(24))
                }
            }
        }
        return AudioRoute(bluetooth, usb, wired, speaker, labels)
    }

    private fun addLabel(labels: MutableList<String>, label: String) {
        if (!labels.contains(label) && labels.size < 6) labels.add(label)
    }

    // ---------------------------------------------------------------------------------------
    // Shortcuts
    // ---------------------------------------------------------------------------------------

    /** Opens the system Bluetooth settings page (where the car kit is paired). */
    fun openBluetoothSettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.applicationContext.startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "ACTION_BLUETOOTH_SETTINGS failed", t)
            false
        }
    }
}
