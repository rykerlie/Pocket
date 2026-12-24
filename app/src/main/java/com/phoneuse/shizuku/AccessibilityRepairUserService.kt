package com.phoneuse.shizuku

import android.content.Context
import androidx.annotation.Keep
import java.util.concurrent.TimeUnit

/** Runs only after the user enables recovery, grants Shizuku, and taps Restore. */
@Keep
class AccessibilityRepairUserService() : IAccessibilityRepairService.Stub() {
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

    /** Shizuku calls this reserved method when unbinding with remove=true. */
    override fun destroy() {
        System.exit(0)
    }

    private companion object {
        val COMPONENT = Regex("^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$")
        const val COMMAND_TIMEOUT_SECONDS = 8L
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
            updated=__DOLLAR__(settings --user current get secure enabled_accessibility_services 2>/dev/null) || { printf 'Could not verify enabled services.'; exit 13; }
            case ":__DOLLAR__updated:" in
              *":__DOLLAR__target:"*) printf 'Accessibility service restored; existing services preserved.' ;;
              *) printf 'Verification failed; service is still disabled.'; exit 11 ;;
            esac
        """.trimIndent().replace("__DOLLAR__", "$")
    }
}
