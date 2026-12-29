package com.phoneuse.app

import android.content.ComponentName
import android.content.Context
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
        val monitor = if (shizukuRunning && shizukuPermission) {
            runCatching { ShizukuAccessibilityRecovery.accessibilityMonitorDiagnostics(context) }
                .getOrElse { "monitor-diagnostics-error=${it.javaClass.simpleName}:${it.message.orEmpty().take(120)}" }
        } else {
            "not-queryable"
        }
        return "secureEnabledService=$enabled · globalAccessibility=$globalEnabled · " +
            "localInstance=${service != null} · localConnection=${PhoneUseAccessibilityService.connected.value} · " +
            "liveProbe=$liveProbe · shizukuRunning=$shizukuRunning · shizukuPermission=$shizukuPermission · " +
            "recoverySetting=$recoveryConfigured · monitorTrace={$monitor}"
    }
}
