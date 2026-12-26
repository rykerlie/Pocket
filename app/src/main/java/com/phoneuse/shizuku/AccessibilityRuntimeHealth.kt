package com.phoneuse.shizuku

/** How the privileged monitor interprets the protected in-app service health probe. */
internal enum class AccessibilityRuntimeHealth {
    HEALTHY,
    UNHEALTHY,
    UNKNOWN;

    companion object {
        fun fromShell(output: String, exitCode: Int): AccessibilityRuntimeHealth {
            if (exitCode != 0) return UNKNOWN
            val match = Regex("healthy\\s*=\\s*(true|false)(?=[,}\\]])", RegexOption.IGNORE_CASE)
                .find(output) ?: return UNKNOWN
            return if (match.groupValues[1].equals("true", ignoreCase = true)) HEALTHY else UNHEALTHY
        }
    }
}
