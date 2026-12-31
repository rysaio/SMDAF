package com.smdaf.app.feature.update

import android.content.Context
import androidx.core.content.edit

/** 记录用户跳过的版本，重启后仍然有效。 */
internal class AppUpdatePreferences(context: Context) {
    private val preferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)

    fun isSkipped(tag: String) = preferences.getString(KEY_SKIPPED, null) == tag
    fun skip(tag: String) = preferences.edit { putString(KEY_SKIPPED, tag) }
    fun clearSkip(tag: String) {
        if (isSkipped(tag)) preferences.edit { remove(KEY_SKIPPED) }
    }

    private companion object {
        const val KEY_SKIPPED = "skipped_tag"
    }
}
