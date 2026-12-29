package com.phoneuse.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

object ShizukuAccessibilityRecovery {
    const val PERMISSION_REQUEST = 8417
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private val recoveryMutex = Mutex()
    private var lastRecoveryElapsed: Long = 0L
    private var lastRecoveryResult: String? = null

    fun isRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean = isRunning() && runCatching {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestPermission() {
        check(isRunning()) { "Start Shizuku, then try again." }
        Shizuku.requestPermission(PERMISSION_REQUEST)
    }

    suspend fun stopMonitoring(context: Context) {
        if (!hasPermission()) return
        val args = Shizuku.UserServiceArgs(ComponentName(context, AccessibilityRepairUserService::class.java))
            .daemon(true).processNameSuffix("accessibility_repair").tag("phoneuse_accessibility_repair").version(4)
        runCatching { Shizuku.unbindUserService(args, null, true) }
    }

    suspend fun startMonitoring(context: Context, serviceComponent: ComponentName): String {
        check(hasPermission()) { "Shizuku permission is not granted." }
        return withTimeout(12_000L) {
            suspendCancellableCoroutine { continuation ->
                val args = Shizuku.UserServiceArgs(ComponentName(context, AccessibilityRepairUserService::class.java))
                    .daemon(true).processNameSuffix("accessibility_repair").tag("phoneuse_accessibility_repair").version(4)
                val done = AtomicBoolean(false)
                lateinit var connection: ServiceConnection
                fun finish(message: String) {
                    if (!done.compareAndSet(false, true)) return
                    runCatching { Shizuku.unbindUserService(args, connection, false) }
                    if (continuation.isActive) continuation.resume(message)
                }
                connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        Thread {
                            val result = runCatching {
                                IAccessibilityRepairService.Stub.asInterface(binder)?.startMonitoring(serviceComponent.flattenToString())
                                    ?: "ERROR: Monitor service did not connect."
                            }.getOrElse { "ERROR: ${it.message ?: "Could not start automatic recovery."}" }
                            finish(result)
                        }.start()
                    }
                    override fun onServiceDisconnected(name: ComponentName?) { finish("ERROR: Shizuku disconnected.") }
                }
                continuation.invokeOnCancellation { if (done.compareAndSet(false, true)) runCatching { Shizuku.unbindUserService(args, connection, false) } }
                try { Shizuku.bindUserService(args, connection) } catch (e: Exception) { finish("ERROR: ${e.message ?: "Could not start recovery monitor."}") }
            }
        }
    }

    suspend fun executeShellCommand(context: Context, command: String): String {
        check(hasPermission()) { "Shizuku is stopped or OpenPhoneUse lacks Shizuku permission." }
        return withTimeout(130_000L) {
            suspendCancellableCoroutine { continuation ->
                val args = Shizuku.UserServiceArgs(ComponentName(context, AccessibilityRepairUserService::class.java))
                    .daemon(true).processNameSuffix("accessibility_repair").tag("phoneuse_accessibility_repair").version(4)
                val done = AtomicBoolean(false)
                lateinit var connection: ServiceConnection
                fun finish(message: String) {
                    if (!done.compareAndSet(false, true)) return
                    runCatching { Shizuku.unbindUserService(args, connection, false) }
                    if (continuation.isActive) continuation.resume(message)
                }
                connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        Thread {
                            val result = runCatching {
                                IAccessibilityRepairService.Stub.asInterface(binder)?.executeShellCommand(command)
                                    ?: "ERROR: Shizuku shell service did not connect."
                            }.getOrElse { "ERROR: ${it.message ?: "Shizuku shell command failed."}" }
                            finish(result)
                        }.apply { this.name = "PhoneUseShizukuCommand"; isDaemon = true; start() }
                    }
                    override fun onServiceDisconnected(name: ComponentName?) {
                        finish("ERROR: Shizuku disconnected while the command was running.")
                    }
                }
                continuation.invokeOnCancellation {
                    if (done.compareAndSet(false, true)) runCatching { Shizuku.unbindUserService(args, connection, false) }
                }
                try { Shizuku.bindUserService(args, connection) }
                catch (e: Exception) { finish("ERROR: ${e.message ?: "Could not start the Shizuku shell service."}") }
            }
        }
    }

    suspend fun accessibilityMonitorDiagnostics(context: Context): String {
        if (!hasPermission()) return "shizuku-unavailable-or-not-authorized"
        return withTimeout(5_000L) {
            suspendCancellableCoroutine { continuation ->
                val args = Shizuku.UserServiceArgs(ComponentName(context, AccessibilityRepairUserService::class.java))
                    .daemon(true).processNameSuffix("accessibility_repair").tag("phoneuse_accessibility_repair").version(4)
                val done = AtomicBoolean(false)
                lateinit var connection: ServiceConnection
                fun finish(message: String) {
                    if (!done.compareAndSet(false, true)) return
                    runCatching { Shizuku.unbindUserService(args, connection, false) }
                    if (continuation.isActive) continuation.resume(message)
                }
                connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        Thread {
                            val result = runCatching {
                                IAccessibilityRepairService.Stub.asInterface(binder)?.accessibilityMonitorDiagnostics()
                                    ?: "monitor-diagnostics-binder-unavailable"
                            }.getOrElse { "monitor-diagnostics-error=${it.javaClass.simpleName}:${it.message.orEmpty().take(120)}" }
                            finish(result)
                        }.apply { this.name = "PhoneUseAccessibilityDiagnostics"; isDaemon = true; start() }
                    }
                    override fun onServiceDisconnected(name: ComponentName?) {
                        finish("monitor-diagnostics-service-disconnected")
                    }
                }
                continuation.invokeOnCancellation {
                    if (done.compareAndSet(false, true)) runCatching { Shizuku.unbindUserService(args, connection, false) }
                }
                try { Shizuku.bindUserService(args, connection) }
                catch (e: Exception) { finish("monitor-diagnostics-bind-error=${e.javaClass.simpleName}:${e.message.orEmpty().take(120)}") }
            }
        }
    }

    /** Runs a single Shizuku recovery attempt after the app's normal live-service check fails. */
    suspend fun recoverOnce(context: Context, serviceComponent: ComponentName): String = recoveryMutex.withLock {
        val now = SystemClock.elapsedRealtime()
        lastRecoveryResult?.takeIf { now - lastRecoveryElapsed < 15_000L }?.let { return@withLock "DUPLICATE: reused recent one-shot result; $it" }
        check(hasPermission()) { "Shizuku permission is not granted." }
        val result = withTimeout(12_000L) {
            suspendCancellableCoroutine { continuation ->
                val args = Shizuku.UserServiceArgs(ComponentName(context, AccessibilityRepairUserService::class.java))
                    .daemon(false).processNameSuffix("accessibility_repair").tag("phoneuse_accessibility_repair").version(4)
                val finished = AtomicBoolean(false)
                lateinit var connection: ServiceConnection
                fun finish(message: String) {
                    if (!finished.compareAndSet(false, true)) return
                    runCatching { Shizuku.unbindUserService(args, connection, true) }
                    if (continuation.isActive) continuation.resume(message)
                }
                connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        Thread {
                            val result = runCatching {
                                IAccessibilityRepairService.Stub.asInterface(binder)?.recoverOnce(serviceComponent.flattenToString())
                                    ?: "ERROR: Shizuku recovery service did not connect."
                            }.getOrElse { "ERROR: ${it.message ?: "Shizuku recovery failed."}" }
                            finish(result)
                        }.apply { this.name = "PhoneUseShizukuRecovery"; isDaemon = true; start() }
                    }
                    override fun onServiceDisconnected(name: ComponentName?) {
                        finish("ERROR: Shizuku disconnected before recovery completed.")
                    }
                }
                continuation.invokeOnCancellation {
                    if (finished.compareAndSet(false, true)) runCatching { Shizuku.unbindUserService(args, connection, true) }
                }
                try { Shizuku.bindUserService(args, connection) }
                catch (e: Exception) { finish("ERROR: ${e.message ?: "Could not start one-shot Shizuku recovery."}") }
            }
        }
        lastRecoveryElapsed = SystemClock.elapsedRealtime()
        lastRecoveryResult = result
        result
    }

    /** Read-only final snapshot after the app's reconnect wait expires. */
    suspend fun captureFailureEvidence(context: Context, serviceComponent: ComponentName): String {
        if (!hasPermission()) return "ERROR: Shizuku is unavailable or not authorized."
        return withTimeout(30_000L) {
            suspendCancellableCoroutine { continuation ->
                val args = Shizuku.UserServiceArgs(ComponentName(context, AccessibilityRepairUserService::class.java))
                    .daemon(false).processNameSuffix("accessibility_repair").tag("phoneuse_accessibility_repair").version(4)
                val finished = AtomicBoolean(false)
                lateinit var connection: ServiceConnection
                fun finish(message: String) {
                    if (!finished.compareAndSet(false, true)) return
                    runCatching { Shizuku.unbindUserService(args, connection, true) }
                    if (continuation.isActive) continuation.resume(message)
                }
                connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        Thread {
                            val result = runCatching {
                                IAccessibilityRepairService.Stub.asInterface(binder)?.captureFailureEvidence(serviceComponent.flattenToString())
                                    ?: "ERROR: Shizuku evidence service did not connect."
                            }.getOrElse { "ERROR: ${it.message ?: "Could not capture final Accessibility state."}" }
                            finish(result)
                        }.apply { this.name = "PhoneUseAccessibilityEvidence"; isDaemon = true; start() }
                    }
                    override fun onServiceDisconnected(name: ComponentName?) {
                        finish("ERROR: Shizuku disconnected before final evidence capture.")
                    }
                }
                continuation.invokeOnCancellation {
                    if (finished.compareAndSet(false, true)) runCatching { Shizuku.unbindUserService(args, connection, true) }
                }
                try { Shizuku.bindUserService(args, connection) }
                catch (e: Exception) { finish("ERROR: ${e.message ?: "Could not capture final Accessibility state."}") }
            }
        }
    }

    suspend fun restore(context: Context, serviceComponent: ComponentName): String {
        check(hasPermission()) { "Shizuku permission is not granted." }
        return withTimeout(12_000L) {
            suspendCancellableCoroutine { continuation ->
                val args = Shizuku.UserServiceArgs(
                    ComponentName(context, AccessibilityRepairUserService::class.java),
                ).daemon(false).processNameSuffix("accessibility_repair").tag("phoneuse_accessibility_repair").version(4)
                val finished = AtomicBoolean(false)
                lateinit var connection: ServiceConnection

                fun finish(message: String) {
                    if (!finished.compareAndSet(false, true)) return
                    runCatching { Shizuku.unbindUserService(args, connection, true) }
                    if (continuation.isActive) continuation.resume(message)
                }

                connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        val remote = IAccessibilityRepairService.Stub.asInterface(binder)
                        Thread {
                            val result = runCatching {
                                remote?.repair(serviceComponent.flattenToString())
                                    ?: "ERROR: Shizuku repair service did not connect."
                            }.getOrElse { "ERROR: ${it.message ?: "Shizuku repair failed."}" }
                            finish(result)
                        }.start()
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        finish("ERROR: Shizuku disconnected before the repair completed.")
                    }
                }

                continuation.invokeOnCancellation {
                    if (finished.compareAndSet(false, true)) {
                        runCatching { Shizuku.unbindUserService(args, connection, true) }
                    }
                }
                try {
                    Shizuku.bindUserService(args, connection)
                } catch (e: Exception) {
                    finish("ERROR: ${e.message ?: "Could not start the Shizuku repair service."}")
                }
            }
        }
    }
}
