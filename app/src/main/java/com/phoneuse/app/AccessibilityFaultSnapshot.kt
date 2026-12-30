package com.phoneuse.app

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.shizuku.ShizukuAccessibilityRecovery

/** Read-only state captured when a task loses accessibility, to distinguish settings, binding, and Shizuku failures. */
internal object AccessibilityFaultSnapshot {
    suspend fun capture(context: Context, recoveryConfigured: Boolean): String {
        val target = ComponentName(context, PhoneUseAccessibilityService::class.java)
        val enabledServices = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull()
        val enabled = enabledServices?.split(':')?.any { flat ->
            ComponentName.unflattenFromString(flat.trim()) == target
        } == true
        val globalEnabled = runCatching {
            Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
        }.getOrNull()
        val service = PhoneUseAccessibilityService.instance
        val liveProbe = runCatching { service?.runtimeHealthProbe() }.getOrNull()
        val shizukuRunning = ShizukuAccessibilityRecovery.isRunning()
        val shizukuPermission = ShizukuAccessibilityRecovery.hasPermission()
        val recoveryStatus = if (recoveryConfigured) "one-shot-only" else "not-armed"
        val device = "${Build.MANUFACTURER}/${Build.DEVICE} android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT}"
        val appVersion = "${com.phoneuse.BuildConfig.VERSION_NAME}(${com.phoneuse.BuildConfig.VERSION_CODE})"
        val testOptions = AccessibilityTestMode.current
        return "appVersion=$appVersion · testOptions={$testOptions} · device=$device · secureEnabledService=$enabled · globalAccessibility=$globalEnabled · " +
            "localInstance=${service != null} · localConnection=${PhoneUseAccessibilityService.connected.value} · " +
            "liveProbe=$liveProbe · lifecycle=${PhoneUseAccessibilityService.lifecycleTrace()} · " +
            "shizukuRunning=$shizukuRunning · shizukuPermission=$shizukuPermission · " +
            "recoverySetting=$recoveryConfigured · recoveryMode=$recoveryStatus"
    }
}
