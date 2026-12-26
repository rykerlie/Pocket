package com.phoneuse.service

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/** Read-only health probe used by the opted-in Shizuku monitor (the provider requires android.permission.DUMP). */
class AccessibilityHealthProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (method != METHOD_HEALTH) return Bundle().apply { putBoolean(KEY_HEALTHY, false) }
        val service = PhoneUseAccessibilityService.instance
        return Bundle().apply {
            putBoolean(KEY_HEALTHY, service?.runtimeHealthProbe() == true)
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.phoneuse.accessibilityhealth"
        const val METHOD_HEALTH = "health"
        const val KEY_HEALTHY = "healthy"
    }
}
