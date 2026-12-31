package com.oshub.mirror

/**
 * Pure (no Android dependencies) Android Auto install-source validator rules + the exact
 * KingInstaller `am start` command builder, so both can be unit-tested on a JVM.
 *
 * Proven root cause (Dec 2026, verified against fcaronte/KingInstaller source + README,
 * Fermata #847, aa-torque docs/aa-install-gate.md, Vela #1118):
 *
 *   Android Auto 17.7 / 17.9 / 18.1 validator (`jem.v`) resolves the installer as:
 *     if (initiatingPackageName == "com.google.android.packageinstaller")
 *         installer = getInstallSourceInfo(pkg).getInstallerPackageName();
 *     else
 *         installer = initiatingPackageName;
 *   and it always rejects `initiatingPackageName == "com.android.shell"`.
 *
 * The old silent package-manager install with an installer flag (`-i com.android.vending`) sets
 * installingPackageName=vending but leaves
 * initiatingPackageName=com.android.shell, so Android Auto ALWAYS rejects it. The "Unknown
 * sources" switch does not cover Car App Library TEMPLATE / PROJECTION apps either.
 *
 * KingInstaller therefore NEVER uses silent `pm install`: it always launches the stock system
 * package installer confirmation window (initiator = com.google.android.packageinstaller)
 * carrying EXTRA_INSTALLER_PACKAGE_NAME=com.android.vending + EXTRA_NOT_UNKNOWN_SOURCE=true.
 * From a shell UID (2000, Shizuku or `su 2000`) the installer honors those extras.
 */
object InstallSourceRules {

    const val PLAY_STORE_PACKAGE = "com.android.vending"
    const val SHELL_PACKAGE = "com.android.shell"
    const val GOOGLE_INSTALLER_PACKAGE = "com.google.android.packageinstaller"
    const val AOSP_INSTALLER_PACKAGE = "com.android.packageinstaller"
    const val SAMSUNG_INSTALLER_PACKAGE = "com.samsung.android.packageinstaller"

    const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    const val ACTION_INSTALL_PACKAGE = "android.intent.action.INSTALL_PACKAGE"

    const val EXTRA_INSTALLER_PACKAGE_NAME = "android.intent.extra.INSTALLER_PACKAGE_NAME"
    const val EXTRA_NOT_UNKNOWN_SOURCE = "android.intent.extra.NOT_UNKNOWN_SOURCE"
    const val EXTRA_REFERRER_NAME = "android.intent.extra.REFERRER_NAME"
    const val EXTRA_INSTALL_REASON_PM = "android.content.pm.extra.INSTALL_REASON"
    const val EXTRA_INSTALL_REASON_ANDROID = "android.intent.extra.INSTALL_REASON"
    const val EXTRA_INSTALLER_PACKAGE_NAME_LEGACY = "installerPackageName"

    const val REFERRER_VALUE = "android-app://com.android.vending"

    /** Brand families used by the «راهنما و تنظیمات مخصوص برند گوشی» card. */
    enum class BrandFamily { SAMSUNG, XIAOMI, BBK, STOCK, HUAWEI, OTHER }

    /** Pure brand detection from Build.MANUFACTURER / Build.BRAND (unit-tested on JVM). */
    fun brandFamily(manufacturer: String?, brand: String?): BrandFamily {
        val id = "${manufacturer.orEmpty()} ${brand.orEmpty()}".lowercase()
        if (id.isBlank()) return BrandFamily.OTHER
        return when {
            id.contains("samsung") -> BrandFamily.SAMSUNG
            id.contains("xiaomi") || id.contains("redmi") || id.contains("poco") || id.contains("blackshark") -> BrandFamily.XIAOMI
            id.contains("oneplus") || id.contains("oppo") || id.contains("realme") || id.contains("oplus") -> BrandFamily.BBK
            id.contains("huawei") -> BrandFamily.HUAWEI
            id.contains("google") || id.contains("pixel") || id.contains("nothing") ||
                id.contains("motorola") || id.contains("honor") || id.contains("redmagic") ||
                id.contains("nubia") -> BrandFamily.STOCK
            else -> BrandFamily.OTHER
        }
    }

    /** Android version buckets for the «راهنما و تنظیمات مخصوص نسخهٔ اندروید» card. */
    enum class AndroidBucket { A8_9, A10_11, A12, A13, A14, A15, A16_17, OTHER }

    /** Pure Android-version bucket from Build.VERSION.SDK_INT (unit-tested on JVM). */
    fun androidVersionBucket(sdkInt: Int): AndroidBucket = when {
        sdkInt <= 0 -> AndroidBucket.OTHER
        sdkInt <= 28 -> AndroidBucket.A8_9
        sdkInt <= 30 -> AndroidBucket.A10_11
        sdkInt <= 32 -> AndroidBucket.A12
        sdkInt == 33 -> AndroidBucket.A13
        sdkInt == 34 -> AndroidBucket.A14
        sdkInt == 35 -> AndroidBucket.A15
        else -> AndroidBucket.A16_17
    }

    /** Package names that must be granted read access to the FileProvider APK URI. */
    val INSTALLER_PACKAGES: List<String> = listOf(
        SHELL_PACKAGE,
        GOOGLE_INSTALLER_PACKAGE,
        AOSP_INSTALLER_PACKAGE,
        SAMSUNG_INSTALLER_PACKAGE,
        "com.sec.android.app.samsungapps",
        "com.miui.packageinstaller",
        "com.coloros.packageinstaller",
        "com.oplus.packageinstaller",
        "com.huawei.appmarket"
    )

    /**
     * True when [pkg] is a stock system package installer (Google, AOSP or OEM-renamed).
     * `com.android.shell` is explicitly NOT an installer — Android Auto rejects it.
     */
    fun isInstallerPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        if (pkg == SHELL_PACKAGE) return false
        return pkg == GOOGLE_INSTALLER_PACKAGE ||
            pkg == AOSP_INSTALLER_PACKAGE ||
            pkg == SAMSUNG_INSTALLER_PACKAGE ||
            pkg.endsWith(".packageinstaller")
    }

    /**
     * Android Auto readiness truth table (matches KingInstaller's getAACompatibilityStatus):
     *  - installingPackageName (Installed by) MUST be com.android.vending;
     *  - initiatingPackageName (Requested by) MUST be the Play Store itself or a stock package
     *    installer (Google / AOSP / Samsung / OEM *.packageinstaller) and NEVER com.android.shell.
     */
    fun isAaReady(installer: String?, initiator: String?): Boolean {
        if (installer != PLAY_STORE_PACKAGE) return false
        if (initiator.isNullOrBlank()) return false
        if (initiator == PLAY_STORE_PACKAGE) return true
        return isInstallerPackage(initiator)
    }

    /** The exact broken state produced by the old silent shell-install method. */
    fun isShellInitiatorRejected(installer: String?, initiator: String?): Boolean =
        installer == PLAY_STORE_PACKAGE && initiator == SHELL_PACKAGE

    /**
     * The exact `am start` command used by KingInstaller's Shizuku UserService / Root path
     * (ShizukuUtils.kt + RootUtils.launchInstallerAsShell), with every dynamic argument quoted
     * through [ShellQuote] so it is safe for `/system/bin/sh -c`.
     */
    @JvmOverloads
    fun buildInstallAmStartCommand(
        uri: String,
        component: String?,
        vending: String = PLAY_STORE_PACKAGE
    ): String {
        val target = if (component.isNullOrBlank()) "" else " -n " + ShellQuote.quote(component)
        return "am start" + target +
            " -a " + ACTION_INSTALL_PACKAGE +
            " --grant-read-uri-permission" +
            " -d " + ShellQuote.quote(uri) +
            " -t " + APK_MIME_TYPE +
            " --es " + EXTRA_INSTALLER_PACKAGE_NAME + " " + ShellQuote.quote(vending) +
            " --ez " + EXTRA_NOT_UNKNOWN_SOURCE + " true" +
            " --es " + EXTRA_REFERRER_NAME + " " + ShellQuote.quote(REFERRER_VALUE) +
            " --ei " + EXTRA_INSTALL_REASON_PM + " 1"
    }
}
