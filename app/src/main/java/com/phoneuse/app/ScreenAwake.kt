package com.phoneuse.app

import android.content.Context
import android.os.PowerManager
import android.util.Log

/** Keeps the interactive display awake while a screen-control run is active. */
class ScreenAwake(context: Context) {
    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    @Volatile private var wakeUpOnReacquire = true
    @Volatile private var armed = false

    @Suppress("DEPRECATION")
    private val waking by lazy {
        power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "OpenPhoneUse:run",
        ).apply { setReferenceCounted(false) }
    }

    /** For routines: keeps a lit display on, but never wakes a dark one. */
    @Suppress("DEPRECATION")
    private val keeping by lazy {
        power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "OpenPhoneUse:routine").apply { setReferenceCounted(false) }
    }

    /** Acquire when screen control begins. */
    fun hold(wakeUp: Boolean) {
        wakeUpOnReacquire = wakeUp
        armed = true
        ensureHeld()
    }

    /** Reassert the screen-on lock while a long run is active, including after OEM/system release or expiry. */
    fun ensureHeld() {
        if (!armed) return
        val lock = if (wakeUpOnReacquire) waking else keeping
        val interactive = runCatching { power.isInteractive }.getOrDefault(true)
        val held = runCatching { lock.isHeld }.getOrDefault(false)
        // Some vendor power managers can leave the lock reported as held after the display has gone dark.
        // Re-acquire the wake-up lock in that state so an untouched screen does not strand screen control.
        val reacquire = !held || (wakeUpOnReacquire && !interactive)
        if (!reacquire) return
        runCatching {
            if (held) lock.release()
            lock.acquire(LIMIT_MS)
            Log.i(TAG, "screen-awake lock acquired · wakeUp=$wakeUpOnReacquire · interactive=${power.isInteractive} · held=${lock.isHeld}")
        }.onFailure { Log.w(TAG, "screen-awake lock acquisition failed · wakeUp=$wakeUpOnReacquire", it) }
    }

    fun release() {
        armed = false
        runCatching { if (waking.isHeld) waking.release() }
        runCatching { if (keeping.isHeld) keeping.release() }
        Log.i(TAG, "screen-awake locks released")
    }

    private companion object {
        const val TAG = "PhoneUseScreenAwake"
        const val LIMIT_MS = 2 * 60 * 60 * 1000L
    }
}
