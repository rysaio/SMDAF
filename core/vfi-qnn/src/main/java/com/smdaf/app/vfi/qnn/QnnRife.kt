package com.smdaf.app.vfi.qnn

import android.os.Build

object QnnRife {
    val supported: Boolean
        get() = BuildConfig.BUNDLED && Build.VERSION.SDK_INT >= 31 &&
            Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a" && Build.SOC_MODEL.startsWith("SM8850", ignoreCase = true)

    val files = listOf("model.onnx", "libQnnHtpV81Skel.so")

    fun open(directory: String, nativeLibraries: String): Long {
        System.loadLibrary("smdaf_vfi_qnn")
        return create(directory, nativeLibraries)
    }

    private external fun create(directory: String, nativeLibraries: String): Long
}
