package com.phoneuse.shizuku

/** How the privileged monitor interprets the protected in-app service health probe. */
internal enum class AccessibilityRuntimeHealth {
    HEALTHY,
    UNHEALTHY,
    UNKNOWN;

    companion object {
        /** An explicit live probe overrides the framework's potentially stale bound-service listing. */
        fun fromSources(probe: AccessibilityRuntimeHealth, framework: AccessibilityRuntimeHealth): AccessibilityRuntimeHealth =
            if (probe == UNKNOWN) framework else probe

        fun fromShell(output: String, exitCode: Int): AccessibilityRuntimeHealth {
            if (exitCode != 0) return UNKNOWN
            val match = Regex("healthy\\s*=\\s*(true|false)(?=[,}\\]])", RegexOption.IGNORE_CASE)
                .find(output) ?: return UNKNOWN
            return if (match.groupValues[1].equals("true", ignoreCase = true)) HEALTHY else UNHEALTHY
        }

        /** Reads only the framework's bound-services section, not its enabled-services setting. */
        fun fromAccessibilityDump(output: String, component: String): AccessibilityRuntimeHealth {
            if (output.isBlank() || '/' !in component) return UNKNOWN
            val packageName = component.substringBefore('/')
            val serviceClass = component.substringAfter('/').substringAfterLast('.')
            val wanted = listOf(component, "$packageName/.$serviceClass", serviceClass).map(String::lowercase)
            val lines = output.lines()
            val blocks = ArrayList<String>()
            for (index in lines.indices) {
                val heading = lines[index]
                val normalized = heading.lowercase()
                if (!(normalized.contains("bound services") || normalized.contains("mboundservices") || normalized.contains("mBoundServices".lowercase()))) continue
                val indent = heading.takeWhile { it.isWhitespace() }.length
                val block = StringBuilder(heading).append('\n')
                for (next in index + 1 until lines.size) {
                    val line = lines[next]
                    if (line.isBlank()) continue
                    val nextIndent = line.takeWhile { it.isWhitespace() }.length
                    val lower = line.lowercase()
                    if (nextIndent <= indent && (':' in line || '=' in line) &&
                        !lower.contains("bound services") && !lower.contains("mboundservices")
                    ) break
                    block.append(line).append('\n')
                }
                blocks += block.toString().lowercase()
            }
            if (blocks.isEmpty()) return UNKNOWN
            return if (blocks.any { block -> wanted.any(block::contains) }) HEALTHY else UNHEALTHY
        }
    }
}
