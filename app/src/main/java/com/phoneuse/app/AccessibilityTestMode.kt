package com.phoneuse.app

import android.content.Context

/** One-build, opt-in A/B switches for isolating Accessibility regressions. Defaults preserve production behavior. */
object AccessibilityTestMode {
    private const val PREFS = "accessibility_test_mode"
    private const val OMIT_RESTORE_BUBBLE = "omit_restore_bubble"
    private const val LEGACY_PANEL = "legacy_panel_behavior"
    private const val SKIP_SHIZUKU_CALL = "skip_shizuku_recovery_call"
    private const val SKIP_TRANSIENT_CAPTURE = "skip_transient_message_capture"

    data class Options(
        val omitRestoreBubble: Boolean = false,
        val legacyPanelBehavior: Boolean = false,
        val skipShizukuRecoveryCall: Boolean = false,
        val skipTransientMessageCapture: Boolean = false,
    ) {
        override fun toString(): String =
            "omitRestoreBubble=$omitRestoreBubble,legacyPanelBehavior=$legacyPanelBehavior," +
                "skipShizukuRecoveryCall=$skipShizukuRecoveryCall,skipTransientMessageCapture=$skipTransientMessageCapture"
    }

    @Volatile
    var current: Options = Options()
        private set

    fun initialize(context: Context) {
        // Test-only controls were removed from Settings; clear any values left by prior diagnostic builds.
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        current = Options()
    }

    fun read(context: Context): Options {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Options(
            omitRestoreBubble = p.getBoolean(OMIT_RESTORE_BUBBLE, false),
            legacyPanelBehavior = p.getBoolean(LEGACY_PANEL, false),
            skipShizukuRecoveryCall = p.getBoolean(SKIP_SHIZUKU_CALL, false),
            skipTransientMessageCapture = p.getBoolean(SKIP_TRANSIENT_CAPTURE, false),
        )
    }

    fun update(context: Context, options: Options) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(OMIT_RESTORE_BUBBLE, options.omitRestoreBubble)
            .putBoolean(LEGACY_PANEL, options.legacyPanelBehavior)
            .putBoolean(SKIP_SHIZUKU_CALL, options.skipShizukuRecoveryCall)
            .putBoolean(SKIP_TRANSIENT_CAPTURE, options.skipTransientMessageCapture)
            .apply()
        current = options
    }
}
