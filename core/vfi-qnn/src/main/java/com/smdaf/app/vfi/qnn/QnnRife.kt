package com.smdaf.app.vfi.qnn

import android.os.Build

object QnnRife {
    val supported: Boolean
        get() = BuildConfig.BUNDLED && Build.VERSION.SDK_INT >= 31 &&
            Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a" && Build.SOC_MODEL.startsWith("SM8850", ignoreCase = true)

    val files = listOf("libQnnHtpV81Skel.so") + listOf("1280x768", "1920x1088").flatMap { size ->
        listOf("head", "block0", "block1", "block2", "block3", "block4").map { "$size/$it.bin" }
    }

    fun open(directory: String): Long {
        System.loadLibrary("smdaf_vfi_qnn")
        return create(directory)
    }

    private external fun create(directory: String): Long
}
