package com.androidharness.app.data.env

/** How usable one execution backend is right now. */
enum class CapabilityLevel { READY, NEEDS_ACTION, UNAVAILABLE }

/** One row of the backend dashboard: what it is, its live state, what it unlocks, and how to get it. */
data class BackendCapability(
    val id: String,
    val name: String,
    val level: CapabilityLevel,
    val status: String,
    val enables: String,
    val nextStep: String? = null,
)

/** Plain inputs, so the dashboard logic is testable without Android services. */
data class BackendInputs(
    val env: EnvState,
    val externalTermuxInstalled: Boolean,
    val shizuku: ShizukuState,
    val service: UserServiceState,
    val privilegedUid: Int?,
    val wirelessPaired: Boolean,
    val wirelessConnected: Boolean,
    val wirelessActive: Boolean,
    val rootReady: Boolean,
    val rootStatusLabel: String,
    val rootDenied: Boolean,
    val rootUnavailable: Boolean,
    val rootProvider: String?,
    val paused: Boolean,
)

/**
 * The execution backends AndroidHarness can use, in the order the shell tool
 * considers them, with what each one unlocks. It only reports state; it never
 * requests a permission or starts a connection.
 */
object BackendCapabilities {
    fun build(i: BackendInputs): List<BackendCapability> {
        val pausedNote = if (i.paused) " · privileged access paused" else ""
        val shell = BackendCapability("shell", "App shell", CapabilityLevel.READY, "Ready · runs as this app",
            "Commands in the workspace and this app's storage; no access to other apps or system settings.")

        val linux = when (val env = i.env) {
            EnvState.Ready -> BackendCapability("linux", "Linux environment (Termux packages)", CapabilityLevel.READY, "Installed",
                "git, python, node, build tools and pkg installs inside this app.")
            EnvState.NotInstalled -> BackendCapability("linux", "Linux environment (Termux packages)", CapabilityLevel.NEEDS_ACTION, "Not installed",
                "git, python, node, build tools and pkg installs inside this app.", "Install it from Settings → Environment.")
            is EnvState.Failed -> BackendCapability("linux", "Linux environment (Termux packages)", CapabilityLevel.UNAVAILABLE,
                "Install failed: ${env.message.take(120)}", "git, python, node, build tools and pkg installs inside this app.",
                "Retry the install from Settings → Environment.")
            else -> BackendCapability("linux", "Linux environment (Termux packages)", CapabilityLevel.NEEDS_ACTION, "Installing…",
                "git, python, node, build tools and pkg installs inside this app.")
        }.let { if (i.externalTermuxInstalled) it.copy(status = it.status + " · Termux app also installed (separate, its files are private to Termux)") else it }

        val shizuku = when (i.shizuku) {
            ShizukuState.NOT_INSTALLED -> BackendCapability("shizuku", "Shizuku", CapabilityLevel.UNAVAILABLE, "Not installed",
                SHIZUKU_ENABLES, "Install Shizuku, or use Wireless ADB below without it.")
            ShizukuState.NOT_RUNNING -> BackendCapability("shizuku", "Shizuku", CapabilityLevel.NEEDS_ACTION, "Installed, not running",
                SHIZUKU_ENABLES, "Start Shizuku in its app.")
            ShizukuState.RUNNING_NO_PERMISSION -> BackendCapability("shizuku", "Shizuku", CapabilityLevel.NEEDS_ACTION, "Running, not granted",
                SHIZUKU_ENABLES, "Grant AndroidHarness access in Settings → Environment.")
            ShizukuState.GRANTED -> when (i.service) {
                UserServiceState.BOUND_READY, UserServiceState.COMPAT_READY -> BackendCapability("shizuku", "Shizuku", CapabilityLevel.READY,
                    "Ready" + (i.privilegedUid?.let { " · UID $it" } ?: "") + (if (i.service == UserServiceState.COMPAT_READY) " · compatibility mode" else "") + pausedNote,
                    SHIZUKU_ENABLES)
                UserServiceState.BINDING -> BackendCapability("shizuku", "Shizuku", CapabilityLevel.NEEDS_ACTION, "Connecting…", SHIZUKU_ENABLES)
                UserServiceState.BIND_FAILED -> BackendCapability("shizuku", "Shizuku", CapabilityLevel.UNAVAILABLE, "Granted, connection failed",
                    SHIZUKU_ENABLES, "Restart Shizuku, then reconnect in Settings → Environment.")
                UserServiceState.NOT_BOUND -> BackendCapability("shizuku", "Shizuku", CapabilityLevel.NEEDS_ACTION, "Granted, not connected",
                    SHIZUKU_ENABLES, "Reconnect in Settings → Environment.")
            }
        }

        val wireless = when {
            i.wirelessConnected && i.wirelessActive -> BackendCapability("wireless_adb", "Wireless ADB", CapabilityLevel.READY,
                "Connected" + (i.privilegedUid?.let { " · UID $it" } ?: "") + pausedNote, WIRELESS_ENABLES)
            i.wirelessConnected -> BackendCapability("wireless_adb", "Wireless ADB", CapabilityLevel.READY,
                "Connected, Shizuku is the active privileged shell" + pausedNote, WIRELESS_ENABLES)
            i.wirelessPaired -> BackendCapability("wireless_adb", "Wireless ADB", CapabilityLevel.NEEDS_ACTION, "Paired, not connected",
                WIRELESS_ENABLES, "Turn on Wireless debugging (Wi-Fi required) and connect in Settings → Environment.")
            else -> BackendCapability("wireless_adb", "Wireless ADB", CapabilityLevel.NEEDS_ACTION, "Not paired",
                WIRELESS_ENABLES, "Pair once in Settings → Environment → Wireless debugging. Needs Developer options and Wi-Fi.")
        }

        val provider = i.rootProvider?.let { " ($it)" }.orEmpty()
        val root = when {
            i.rootReady -> BackendCapability("root", "Root", CapabilityLevel.READY, "Ready · UID 0$provider$pausedNote", ROOT_ENABLES)
            i.rootDenied -> BackendCapability("root", "Root", CapabilityLevel.UNAVAILABLE, "Access denied$provider", ROOT_ENABLES,
                "Allow AndroidHarness in your root manager, then reconnect.")
            i.rootUnavailable -> BackendCapability("root", "Root", CapabilityLevel.UNAVAILABLE, "Not available on this device", ROOT_ENABLES)
            else -> BackendCapability("root", "Root", CapabilityLevel.NEEDS_ACTION, i.rootStatusLabel + provider, ROOT_ENABLES,
                "Enable root in Settings → Environment if this device is rooted.")
        }
        return listOf(shell, linux, shizuku, wireless, root)
    }

    /** Compact text for env_status and diagnostics reports. */
    fun summary(rows: List<BackendCapability>): String = buildString {
        appendLine("Backend capabilities:")
        rows.forEach { row ->
            val mark = when (row.level) { CapabilityLevel.READY -> "ready"; CapabilityLevel.NEEDS_ACTION -> "needs action"; CapabilityLevel.UNAVAILABLE -> "unavailable" }
            append("- ${row.name}: $mark — ${row.status}")
            row.nextStep?.let { append(" Next: $it") }
            appendLine()
        }
    }.trimEnd()

    private const val SHIZUKU_ENABLES = "ADB-shell (UID 2000) commands: dumpsys, pm, am, cmd, settings, logcat for all apps; no root."
    private const val WIRELESS_ENABLES = "The same ADB-shell commands as Shizuku, without the Shizuku app."
    private const val ROOT_ENABLES = "UID 0 commands for system files and other apps' data, only when requested per call and allowed."
}
