package com.oshub.mirror

import android.os.IBinder
import java.lang.reflect.Method

/**
 * Tier-2 real display panel power helper (same `SurfaceControl.setDisplayPowerMode` mechanism
 * used by scrcpy / Umbra to turn the physical panel off while mirroring continues).
 *
 * It can run in two ways:
 *  - in-process reflection on Android 8/9 (hidden API restrictions are not enforced there), and
 *  - as a standalone main class executed through Shizuku's shell user via `app_process`
 *    (`CLASSPATH=<apk>:/system/framework/services.jar app_process /system/bin
 *    com.oshub.mirror.PanelPowerCli off|on`) — the shell UID process has no app package, so the
 *    hidden framework methods are reachable, exactly like scrcpy's server.
 *
 * Output protocol: prints `OSHubPanel:<off|on>:OK` on success or `OSHubPanel:<off|on>:ERR:<detail>`.
 */
object PanelPowerCli {

    const val POWER_MODE_OFF = 0
    const val POWER_MODE_NORMAL = 2
    private const val DEFAULT_DISPLAY_ID = 0

    private val INT_TYPE: Class<*> = Int::class.javaPrimitiveType ?: Int::class.javaObjectType
    private val LONG_TYPE: Class<*> = Long::class.javaPrimitiveType ?: Long::class.javaObjectType

    @JvmStatic
    fun main(args: Array<String>) {
        val wantOff = args.firstOrNull()?.equals("off", ignoreCase = true) == true
        val mode = if (wantOff) POWER_MODE_OFF else POWER_MODE_NORMAL
        val error = applyModeWithDetail(mode)
        val tag = if (wantOff) "off" else "on"
        if (error == null) {
            println("OSHubPanel:$tag:OK")
        } else {
            println("OSHubPanel:$tag:ERR:$error")
            System.exit(1)
        }
    }

    /** In-process attempt (only usable where hidden API access is allowed, e.g. Android 8/9). */
    @JvmStatic
    fun applyMode(mode: Int): Boolean = applyModeWithDetail(mode) == null

    /** Returns null on success, or a short error description. */
    @JvmStatic
    fun applyModeWithDetail(mode: Int): String? {
        return try {
            val token = resolveDisplayToken() ?: return "no_display_token"
            val sc = Class.forName("android.view.SurfaceControl")
            val method = sc.getDeclaredMethod(
                "setDisplayPowerMode",
                IBinder::class.java,
                INT_TYPE
            )
            method.isAccessible = true
            method.invoke(null, token, mode)
            null
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            cause.javaClass.simpleName + ":" + (cause.message ?: "").take(120)
        }
    }

    private fun resolveDisplayToken(): IBinder? {
        val sc = try {
            Class.forName("android.view.SurfaceControl")
        } catch (t: Throwable) {
            null
        }
        if (sc != null) {
            // Android 10-13: SurfaceControl.getInternalDisplayToken()
            (invokeStaticNoArgs(sc, "getInternalDisplayToken") as? IBinder)?.let { return it }

            // Android 8/9: SurfaceControl.getBuiltInDisplay(eDisplayIdMain = 0)
            try {
                val m = sc.getDeclaredMethod("getBuiltInDisplay", INT_TYPE)
                m.isAccessible = true
                (m.invoke(null, DEFAULT_DISPLAY_ID) as? IBinder)?.let { return it }
            } catch (_: Throwable) {
            }

            // Android 10+: SurfaceControl.getPhysicalDisplayIds() → getPhysicalDisplayToken(...)
            val ids = invokeStaticNoArgs(sc, "getPhysicalDisplayIds")
            when (ids) {
                is LongArray -> if (ids.isNotEmpty()) {
                    for (param in listOf(LONG_TYPE, INT_TYPE)) {
                        val token = invokeStaticOneArg(
                            sc,
                            "getPhysicalDisplayToken",
                            param,
                            if (param == INT_TYPE) ids[0].toInt() else ids[0]
                        )
                        if (token is IBinder) return token
                    }
                }
                is Array<*> -> {
                    val first = ids.firstOrNull()
                    if (first is IBinder) {
                        val token = invokeStaticOneArg(sc, "getPhysicalDisplayToken", IBinder::class.java, first)
                        if (token is IBinder) return token
                    }
                }
            }
        }

        // Android 14+: com.android.server.display.DisplayControl.getDisplayToken(displayId)
        try {
            val dc = Class.forName("com.android.server.display.DisplayControl")
            for (name in listOf("getDisplayToken", "getPhysicalDisplayToken")) {
                for (param in listOf(INT_TYPE, LONG_TYPE)) {
                    val token = invokeStaticOneArg(
                        dc,
                        name,
                        param,
                        if (param == INT_TYPE) DEFAULT_DISPLAY_ID else DEFAULT_DISPLAY_ID.toLong()
                    )
                    if (token is IBinder) return token
                }
            }
        } catch (_: Throwable) {
        }
        return null
    }

    private fun invokeStaticNoArgs(clazz: Class<*>, name: String): Any? {
        return try {
            val m: Method = clazz.getDeclaredMethod(name)
            m.isAccessible = true
            m.invoke(null)
        } catch (_: Throwable) {
            null
        }
    }

    private fun invokeStaticOneArg(clazz: Class<*>, name: String, paramType: Class<*>, arg: Any): Any? {
        return try {
            val m = clazz.getDeclaredMethod(name, paramType)
            m.isAccessible = true
            m.invoke(null, arg)
        } catch (_: Throwable) {
            null
        }
    }
}
