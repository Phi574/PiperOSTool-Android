package com.piperostool

import android.content.Context
import com.android.apksig.ApkVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal data class ApkSignatureSchemes(
    val schemes: List<Int>
) {
    fun displayLabel(): String = schemes
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" + ") { "V$it" }
        ?: "Không xác định được scheme V1–V3"
}

internal object ApkSignatureSchemeChecker {
    suspend fun inspectInstalled(context: Context): ApkSignatureSchemes = withContext(Dispatchers.IO) {
        val apk = File(context.applicationInfo.sourceDir)
        if (!apk.isFile) throw IOException("Không đọc được APK đang cài")

        val result = ApkVerifier.Builder(apk).build().verify()
        if (!result.isVerified) throw IOException("APK hiện tại không vượt qua xác minh chữ ký")

        val schemes = buildList {
            if (result.isVerifiedUsingV1Scheme) add(1)
            if (result.isVerifiedUsingV2Scheme) add(2)
            if (result.isVerifiedUsingV3Scheme) add(3)
        }
        ApkSignatureSchemes(schemes = schemes)
    }
}
