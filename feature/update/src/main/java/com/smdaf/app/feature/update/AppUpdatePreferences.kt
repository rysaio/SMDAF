package com.smdaf.app.feature.update

import android.content.Context
import androidx.core.content.edit

/** 记录用户对某个版本的处置，重启后仍然有效。 */
internal class AppUpdatePreferences(context: Context) {
    private val preferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)

    fun isDeferred(tag: String) = preferences.getString(KEY_DEFERRED, null) == tag
    fun isSkipped(tag: String) = preferences.getString(KEY_SKIPPED, null) == tag
    fun defer(tag: String) = preferences.edit { putString(KEY_DEFERRED, tag) }
    fun skip(tag: String) = preferences.edit { putString(KEY_SKIPPED, tag) }

    private companion object {
        const val KEY_DEFERRED = "deferred_tag"
        const val KEY_SKIPPED = "skipped_tag"
    }
}
