package com.phoneuse.shizuku

import android.content.Context
import androidx.annotation.Keep
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Runs only after the user enables recovery, grants Shizuku, and taps Restore. */
@Keep
class AccessibilityRepairUserService() : IAccessibilityRepairService.Stub() {
    private val monitoring = AtomicBoolean(false)
    @Volatile private var monitorThread: Thread? = null
    @Keep
    constructor(context: Context) : this()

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

    private fun isEnabled(serviceComponent: String): Boolean {
        val process = ProcessBuilder(
            "/system/bin/sh", "-c", CHECK_SCRIPT, "phoneuse-check", serviceComponent,
        ).redirectErrorStream(true).start()
        if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return true // Fail closed: never write settings when the current state could not be read.
        }
        return process.exitValue() == 0
    }

    override fun startMonitoring(serviceComponent: String): String {
        if (!COMPONENT.matches(serviceComponent)) return "ERROR: Invalid accessibility service component."
        if (monitoring.compareAndSet(false, true)) {
            monitorThread = Thread {
                while (monitoring.get()) {
                    // Only write the setting after detecting the component is absent.
                    runCatching {
                        if (!isEnabled(serviceComponent)) repair(serviceComponent)
                    }
                    try { Thread.sleep(2_000) } catch (_: InterruptedException) { break }
                }
            }.apply { name = "PhoneUseAccessibilityRecovery"; isDaemon = true; start() }
        }
        return "MONITORING"
    }

    override fun stopMonitoring() {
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
        val CHECK_SCRIPT = """
            current=__DOLLAR__(settings --user current get secure enabled_accessibility_services 2>/dev/null) || exit 2
            enabled=__DOLLAR__(settings --user current get secure accessibility_enabled 2>/dev/null) || exit 2
            case ":__DOLLAR__current:" in *":__DOLLAR__1:"*) [ "__DOLLAR__enabled" = "1" ] && exit 0 ;; esac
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
