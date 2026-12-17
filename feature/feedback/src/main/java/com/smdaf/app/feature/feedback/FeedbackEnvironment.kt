package com.smdaf.app.feature.feedback

import android.content.Context
import android.os.Build
import java.util.UUID

@Suppress("DEPRECATION")
internal fun feedbackAutoInfo(context: Context): FeedbackAutoInfo {
    val prefs = context.getSharedPreferences("smdaf_feedback", Context.MODE_PRIVATE)
    val clientId = prefs.getString("client_id", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("client_id", it).apply()
    }
    val version = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull()
    return FeedbackAutoInfo(
        appVersion = version.orEmpty().take(40),
        device = "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(120).ifBlank { "Android" },
        platform = "android",
        clientId = clientId.take(64),
    )
}
