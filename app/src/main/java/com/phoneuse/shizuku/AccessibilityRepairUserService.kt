package com.phoneuse.shizuku

import android.content.Context
import androidx.annotation.Keep
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Runs as a Shizuku user service only while the user has opted in and granted permission. */
@Keep
class AccessibilityRepairUserService() : IAccessibilityRepairService.Stub() {
    private val monitoring = AtomicBoolean(false)
    @Volatile private var monitorThread: Thread? = null
    @Volatile private var lastEnabledReport = "not checked"
    @Volatile private var lastHealthReport = "not checked"
    private val monitorHistoryLock = Any()
    private val monitorHistory = java.util.ArrayDeque<String>()

    private fun recordMonitorEvent(event: String) {
        val line = "wallMs=${System.currentTimeMillis()} elapsedMs=${android.os.SystemClock.elapsedRealtime()} $event"
        synchronized(monitorHistoryLock) {
            monitorHistory.addLast(line)
            while (monitorHistory.size > MAX_MONITOR_EVENTS) monitorHistory.removeFirst()
        }
    }

    override fun accessibilityMonitorDiagnostics(): String = synchronized(monitorHistoryLock) {
        buildString {
            append("monitoring=").append(monitoring.get())
                .append(" · lastEnabledCheck=").append(lastEnabledReport)
                .append(" · lastHealth=").append(lastHealthReport)
            monitorHistory.forEach { append('\n').append(it) }
        }.take(MAX_MONITOR_DIAGNOSTICS_CHARS)
    }
    @Keep
    constructor(context: Context) : this()

    /** Runs inside the authorized Shizuku user-service process, whose UID is the Shizuku shell identity. */
    override fun executeShellCommand(command: String): String {
        if (command.isBlank() || command.length > MAX_COMMAND_CHARS) return "ERROR: empty or oversized shell command."
        return try {
            val process = ProcessBuilder("/system/bin/sh", "-c", command).redirectErrorStream(false).start()
            val stdout = StringBuilder()
            val stderr = StringBuilder()
            fun drain(stream: java.io.InputStream, target: StringBuilder) = Thread {
                runCatching {
                    stream.bufferedReader().useLines { lines -> lines.forEach { line ->
                        synchronized(target) { if (target.length < MAX_OUTPUT_CHARS) target.append(line).append('\n') }
                    } }
                }
            }.apply { isDaemon = true; start() }
            val outReader = drain(process.inputStream, stdout)
            val errReader = drain(process.errorStream, stderr)
            if (!process.waitFor(SHELL_COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return "ERROR: Shizuku shell command timed out; it may have partially completed."
            }
            outReader.join(1_000)
            errReader.join(1_000)
            buildString {
                append("Exit code: ").append(process.exitValue())
                synchronized(stdout) { if (stdout.isNotEmpty()) append("\nSTDOUT:\n").append(stdout) }
                synchronized(stderr) { if (stderr.isNotEmpty()) append("\nSTDERR:\n").append(stderr) }
                if (length > MAX_OUTPUT_CHARS) setLength(MAX_OUTPUT_CHARS)
            }
        } catch (e: Exception) {
            "ERROR: Shizuku shell command failed: ${e.message ?: "unknown error"}"
        }
    }

    override fun repair(serviceComponent: String): String {
        if (!COMPONENT.matches(serviceComponent)) return "ERROR: Invalid accessibility service component."
        return try {
            val process = ProcessBuilder(
                "/system/bin/sh", "-c", REPAIR_SCRIPT, "phoneuse-repair", serviceComponent,
            ).redirectErrorStream(true).start()
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return "ERROR: Android settings command timed out."
            }
            val output = process.inputStream.bufferedReader().use { it.readText().trim() }
            if (process.exitValue() != 0) "ERROR: ${output.ifBlank { "Android refused the settings change." }}"
            else "RESTORED: $output"
        } catch (e: Exception) {
            "ERROR: ${e.message ?: "Shizuku command failed."}"
        }
    }

    /** One-shot recovery, invoked only after OpenPhoneUse detects that its live service is unavailable. */
    override fun recoverOnce(serviceComponent: String): String {
        if (!COMPONENT.matches(serviceComponent)) return "ERROR: Invalid accessibility service component."
        val startedWall = System.currentTimeMillis()
        val startedElapsed = android.os.SystemClock.elapsedRealtime()
        val global = readSetting("accessibility_enabled")
        val services = readSetting("enabled_accessibility_services")
        val listedBefore = services?.split(':')?.any { it.equals(serviceComponent, ignoreCase = true) } ?: false
        val action = when {
            global == null || services == null -> "SKIPPED: settings-read-failed; no changes made"
            global != "1" -> "SKIPPED: global-accessibility-off; preserved user choice"
            !listedBefore -> repair(serviceComponent)
            // The app's live Accessibility probe has already failed before Shizuku is called. Cross-check
            // the independent framework state, but never toggle an enabled service here: that can tear down
            // a possibly recovering binding and remove its accessibility-owned overlay windows.
            else -> {
                val frameworkHealth = runtimeHealth(serviceComponent)
                "SKIPPED: service-already-listed; no settings write or forced rebind; " +
                    "frameworkHealth=$frameworkHealth; healthEvidence={$lastHealthReport}; " +
                    "hypothesis=app-live-probe-failed-while-enabled-entry-remains; " +
                    "alternatives=framework-unbound-or-crashed,probe-false-negative,process-or-OEM-binding-loss"
            }
        }
        val globalAfter = readSetting("accessibility_enabled") ?: "unreadable"
        val servicesAfter = readSetting("enabled_accessibility_services")
        val listedAfter = servicesAfter?.split(':')?.any { it.equals(serviceComponent, ignoreCase = true) } ?: false
        val elapsed = android.os.SystemClock.elapsedRealtime() - startedElapsed
        return "ONE_SHOT_ACCESSIBILITY_RECOVERY{wallMs=$startedWall;elapsedMs=$startedElapsed;durationMs=$elapsed;before={global=$global;listed=$listedBefore};action=$action;immediateAfter={global=$globalAfter;listed=$listedAfter}}"
    }

    override fun captureFailureEvidence(serviceComponent: String): String {
        if (!COMPONENT.matches(serviceComponent)) return "ERROR: Invalid accessibility service component."
        return "postWait={${recoveryState(serviceComponent)}};filteredLog={${filteredRecoveryLog(serviceComponent)}}"
    }

    private fun readSetting(key: String): String? {
        val result = runCommand(listOf("/system/bin/settings", "--user", "current", "get", "secure", key)) ?: return null
        return result.first.trim().takeIf { result.second == 0 }
    }

    /** Minimal state only: no screen text, prompts, arguments, or other apps' logs. */
    private fun recoveryState(component: String): String {
        val global = readSetting("accessibility_enabled") ?: "unreadable"
        val enabledRaw = readSetting("enabled_accessibility_services")
        val enabled = enabledRaw?.split(':')?.any { it.equals(component, ignoreCase = true) } ?: false
        val packageName = component.substringBefore('/')
        val className = component.substringAfter('/').substringAfterLast('.')
        val pid = runCommand(listOf("/system/bin/pidof", packageName))?.first?.trim()?.take(80).orEmpty().ifBlank { "absent" }
        val resolved = runCommand(listOf("/system/bin/cmd", "package", "resolve-service", "--brief", "--user", "current", "-n", component))
            ?.let { (output, exit) -> if (exit == 0) output.lineSequence().firstOrNull()?.take(120) else "unresolved(exit=$exit)" }
            ?: "resolve-unavailable"
        val dump = runCommand(listOf("/system/bin/dumpsys", "accessibility"))?.first.orEmpty()
        val flags = listOf("Enabled", "Bound", "Binding", "Crashed").joinToString(",") { section ->
            "$section=${componentInSection(dump, section, component, packageName, className)}"
        }
        val user = runCommand(listOf("/system/bin/am", "get-current-user"))?.first?.trim()?.take(16) ?: "unknown"
        return "user=$user global=$global listed=$enabled pid=$pid resolved=$resolved $flags"
    }

    private fun componentInSection(dump: String, section: String, component: String, packageName: String, className: String): Boolean {
        val needles = listOf(component, "$packageName/.$className", className).map { it.lowercase() }
        var inSection = false
        for (line in dump.lineSequence()) {
            val lower = line.lowercase()
            val heading = Regex("^\\s*(enabled|bound|binding|crashed) services?\\s*:.*$").find(lower)
            if (heading != null) inSection = heading.groupValues[1].equals(section, ignoreCase = true)
            if (inSection && needles.any(lower::contains)) return true
        }
        return false
    }

    private fun filteredRecoveryLog(component: String): String {
        val className = component.substringAfter('/').substringAfterLast('.')
        val lines = runCommand(listOf("/system/bin/logcat", "-d", "-t", "400", "-v", "brief"))?.first.orEmpty()
            .lineSequence()
            .filter { line ->
                (line.contains(component, ignoreCase = true) || line.contains(className, ignoreCase = true)) &&
                    Regex("bind|unbind|connect|disconnect|crash|exception|kill|destroy|start", RegexOption.IGNORE_CASE).containsMatchIn(line)
            }
            .toList()
            .takeLast(12)
            .map { it.replace(Regex("\\s+"), " ").take(180) }
            .toList()
        return lines.joinToString(" | ").take(1_500).ifBlank { "no-matching-lines" }
    }

    private fun isEnabled(serviceComponent: String): Boolean {
        return try {
            val process = ProcessBuilder(
                "/system/bin/sh", "-c", CHECK_SCRIPT, "phoneuse-check", serviceComponent,
            ).redirectErrorStream(true).start()
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                lastEnabledReport = "unknown-timeout"
                true // Fail closed: never write settings when the current state could not be read.
            } else {
                val exit = process.exitValue()
                val output = process.inputStream.bufferedReader().use { it.readText().trim() }
                lastEnabledReport = "${output.ifBlank { "no-state-output" }} exit=$exit"
                exit != 1 // Fail closed for read/command errors.
            }
        } catch (e: Exception) {
            lastEnabledReport = "unknown-${e.javaClass.simpleName}"
            true
        }
    }

    private fun runtimeHealth(serviceComponent: String): AccessibilityRuntimeHealth {
        // The process-local probe is the live service's state; dumpsys can temporarily retain a stale bound record.
        val probeRun = runCommand(listOf("/system/bin/sh", "-c", HEALTH_SCRIPT, "phoneuse-health"))
        val probe = probeRun?.let { AccessibilityRuntimeHealth.fromShell(it.first, it.second) }
            ?: AccessibilityRuntimeHealth.UNKNOWN
        val frameworkRun = runCommand(listOf("/system/bin/dumpsys", "accessibility"))
        val framework = frameworkRun?.let { AccessibilityRuntimeHealth.fromAccessibilityDump(it.first, serviceComponent) }
            ?: AccessibilityRuntimeHealth.UNKNOWN
        val selected = AccessibilityRuntimeHealth.fromSources(probe, framework)
        val probeOutput = probeRun?.first?.replace(Regex("\\s+"), " ")?.take(64).orEmpty()
        lastHealthReport = "probe=$probe probeExit=${probeRun?.second} probeOutput=$probeOutput " +
            "framework=$framework frameworkExit=${frameworkRun?.second} selected=$selected"
        return selected
    }

    /** Consume output concurrently so a verbose dumpsys cannot block on a full process pipe. */
    private fun runCommand(command: List<String>): Pair<String, Int>? = try {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = StringBuffer()
        val reader = Thread {
            runCatching { process.inputStream.bufferedReader().useLines { lines -> lines.forEach { output.append(it).append('\n') } } }
        }.apply { isDaemon = true; name = "PhoneUseAccessibilityProbe"; start() }
        if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            reader.join(500)
            null
        } else {
            reader.join(1_000)
            output.toString() to process.exitValue()
        }
    } catch (_: Exception) {
        null
    }

    /** Force Android to unbind/rebind only OpenPhoneUse, leaving every other accessibility service enabled. */
    private fun forceRebind(serviceComponent: String): String {
        if (!COMPONENT.matches(serviceComponent)) return "ERROR: Invalid accessibility service component."
        return try {
            val process = ProcessBuilder(
                "/system/bin/sh", "-c", REBIND_SCRIPT, "phoneuse-rebind", serviceComponent,
            ).redirectErrorStream(true).start()
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return "ERROR: Accessibility rebind timed out."
            }
            val output = process.inputStream.bufferedReader().use { it.readText().trim() }
            if (process.exitValue() == 0) "REBOUND: $output" else "ERROR: ${output.ifBlank { "Could not restart the accessibility binding." }}"
        } catch (e: Exception) {
            "ERROR: ${e.message ?: "Could not restart accessibility."}"
        }
    }

    override fun startMonitoring(serviceComponent: String): String {
        if (!COMPONENT.matches(serviceComponent)) return "ERROR: Invalid accessibility service component."
        if (monitoring.compareAndSet(false, true)) {
            recordMonitorEvent("monitor-start component=$serviceComponent")
            monitorThread = Thread {
                var consecutiveRuntimeFailures = 0
                var lastRebindAt = 0L
                var lastHealthState: AccessibilityRuntimeHealth? = null
                while (monitoring.get()) {
                    try {
                        if (!isEnabled(serviceComponent)) {
                            recordMonitorEvent("enabled-check=$lastEnabledReport action=repair-start")
                            val repairResult = repair(serviceComponent)
                            recordMonitorEvent("repair-result=$repairResult")
                            consecutiveRuntimeFailures = 0
                            lastHealthState = null
                        } else {
                            val health = runtimeHealth(serviceComponent)
                            if (health != lastHealthState) {
                                recordMonitorEvent("health-transition=$health $lastHealthReport")
                                lastHealthState = health
                            }
                            when (health) {
                                AccessibilityRuntimeHealth.HEALTHY -> consecutiveRuntimeFailures = 0
                                AccessibilityRuntimeHealth.UNHEALTHY -> {
                                    consecutiveRuntimeFailures++
                                    recordMonitorEvent("unhealthy-sample=$consecutiveRuntimeFailures $lastHealthReport")
                                    val now = System.currentTimeMillis()
                                    if (consecutiveRuntimeFailures >= RUNTIME_FAILURES_BEFORE_REBIND &&
                                        now - lastRebindAt >= REBIND_COOLDOWN_MS
                                    ) {
                                        recordMonitorEvent("force-rebind-start consecutive=$consecutiveRuntimeFailures")
                                        val result = forceRebind(serviceComponent)
                                        recordMonitorEvent("force-rebind-result=$result")
                                        lastRebindAt = now
                                        consecutiveRuntimeFailures = 0
                                    }
                                }
                                AccessibilityRuntimeHealth.UNKNOWN -> consecutiveRuntimeFailures = 0
                            }
                        }
                    } catch (e: Exception) {
                        recordMonitorEvent("monitor-exception=${e.javaClass.simpleName}:${e.message.orEmpty().take(120)}")
                    }
                    try { Thread.sleep(MONITOR_INTERVAL_MS) } catch (_: InterruptedException) { break }
                }
                recordMonitorEvent("monitor-stop")
            }.apply { name = "PhoneUseAccessibilityRecovery"; isDaemon = true; start() }
        } else {
            recordMonitorEvent("monitor-start-request already-running=true")
        }
        return "MONITORING"
    }

    override fun stopMonitoring() {
        recordMonitorEvent("monitor-stop-request")
        monitoring.set(false)
        monitorThread?.interrupt()
        monitorThread = null
    }

    /** Shizuku calls this reserved method when unbinding with remove=true. */
    override fun destroy() {
        stopMonitoring()
        System.exit(0)
    }

    private companion object {
        val COMPONENT = Regex("^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$")
        const val COMMAND_TIMEOUT_SECONDS = 8L
        const val SHELL_COMMAND_TIMEOUT_SECONDS = 120L
        const val MAX_COMMAND_CHARS = 12_000
        const val MAX_OUTPUT_CHARS = 16_000
        const val MAX_MONITOR_EVENTS = 40
        const val MAX_MONITOR_DIAGNOSTICS_CHARS = 8_000
        const val MONITOR_INTERVAL_MS = 2_000L
        const val RUNTIME_FAILURES_BEFORE_REBIND = 3
        const val REBIND_COOLDOWN_MS = 30_000L
        val HEALTH_SCRIPT = """
            result=__DOLLAR__(content call --user current --uri content://com.phoneuse.accessibilityhealth --method health 2>/dev/null) || exit 2
            case "__DOLLAR__result" in
              *healthy=true*) printf 'healthy=true'; exit 0 ;;
              *healthy=false*) printf 'healthy=false'; exit 0 ;;
              *) exit 2 ;;
            esac
        """.trimIndent().replace("__DOLLAR__", "$")
        val REBIND_SCRIPT = """
            target="__DOLLAR__1"
            current=__DOLLAR__(settings --user current get secure enabled_accessibility_services 2>/dev/null) || { printf 'Could not read enabled services; nothing changed.'; exit 12; }
            enabled=__DOLLAR__(settings --user current get secure accessibility_enabled 2>/dev/null) || exit 13
            [ "__DOLLAR__enabled" = "1" ] || { printf 'Accessibility is globally disabled; preserving that choice.'; exit 14; }
            case ":__DOLLAR__current:" in *":__DOLLAR__target:"*) ;; *) printf 'Target service is no longer enabled.'; exit 15 ;; esac
            others=""
            old_ifs=__DOLLAR__IFS
            IFS=:
            for service in __DOLLAR__current; do
              [ -n "__DOLLAR__service" ] || continue
              [ "__DOLLAR__service" = "__DOLLAR__target" ] && continue
              if [ -n "__DOLLAR__others" ]; then others="__DOLLAR__others:__DOLLAR__service"; else others="__DOLLAR__service"; fi
            done
            IFS=__DOLLAR__old_ifs
            settings --user current put secure enabled_accessibility_services "__DOLLAR__others" >/dev/null || exit 16
            sleep 1
            if [ -n "__DOLLAR__others" ]; then updated="__DOLLAR__others:__DOLLAR__target"; else updated="__DOLLAR__target"; fi
            settings --user current put secure enabled_accessibility_services "__DOLLAR__updated" >/dev/null || exit 17
            settings --user current put secure accessibility_enabled 1 >/dev/null || exit 18
            verify=__DOLLAR__(settings --user current get secure enabled_accessibility_services 2>/dev/null) || exit 19
            case ":__DOLLAR__verify:" in *":__DOLLAR__target:"*) printf 'Accessibility binding restarted; other enabled services preserved.' ;; *) printf 'Could not verify the service was re-enabled.'; exit 20 ;; esac
        """.trimIndent().replace("__DOLLAR__", "$")
        val CHECK_SCRIPT = """
            current=__DOLLAR__(settings --user current get secure enabled_accessibility_services 2>/dev/null) || { printf 'enabled-services-read-failed'; exit 2; }
            enabled=__DOLLAR__(settings --user current get secure accessibility_enabled 2>/dev/null) || { printf 'global-setting-read-failed'; exit 2; }
            [ "__DOLLAR__enabled" = "1" ] || { printf 'global-accessibility-off'; exit 1; }
            case ":__DOLLAR__current:" in *":__DOLLAR__1:"*) printf 'component-enabled'; exit 0 ;; esac
            printf 'component-missing'
            exit 1
        """.trimIndent().replace("__DOLLAR__", "$")
        // The component arrives as $1 (not shell-interpolated text); preserve every other enabled service.
        val REPAIR_SCRIPT = """
            target="__DOLLAR__1"
            current=__DOLLAR__(settings --user current get secure enabled_accessibility_services 2>/dev/null) || { printf 'Could not read enabled services; nothing changed.'; exit 12; }
            [ "__DOLLAR__current" = "null" ] && current=""
            case ":__DOLLAR__current:" in
              *":__DOLLAR__target:"*) ;;
              *) if [ -n "__DOLLAR__current" ]; then current="__DOLLAR__current:__DOLLAR__target"; else current="__DOLLAR__target"; fi ;;
            esac
            settings --user current put secure enabled_accessibility_services "__DOLLAR__current" >/dev/null || exit 10
            settings --user current put secure accessibility_enabled 1 >/dev/null || exit 14
            updated=__DOLLAR__(settings --user current get secure enabled_accessibility_services 2>/dev/null) || { printf 'Could not verify enabled services.'; exit 13; }
            enabled=__DOLLAR__(settings --user current get secure accessibility_enabled 2>/dev/null) || exit 15
            case ":__DOLLAR__updated:" in
              *":__DOLLAR__target:"*) [ "__DOLLAR__enabled" = "1" ] && printf 'Accessibility service restored; existing services preserved.' ;;
              *) printf 'Verification failed; service is still disabled.'; exit 11 ;;
            esac
        """.trimIndent().replace("__DOLLAR__", "$")
    }
}
