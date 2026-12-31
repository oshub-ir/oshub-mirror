package com.oshub.mirror

import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * Isolates the Android 14+ (API 34) [android.media.projection.MediaProjectionConfig] reference in
 * its own class so older Android versions (API 26–33) never verify/load a class that does not
 * exist there. Only called behind `Build.VERSION.SDK_INT >= UPSIDE_DOWN_CAKE`.
 */
internal object ScreenCaptureConfigCompat {

    /** Whole-screen capture intent that skips the Android 14 single-app capture picker. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun defaultDisplayCaptureIntent(manager: MediaProjectionManager): Intent =
        manager.createScreenCaptureIntent(
            android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay()
        )
}
