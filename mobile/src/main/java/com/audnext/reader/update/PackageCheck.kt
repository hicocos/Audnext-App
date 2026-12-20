package com.audnext.reader.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.audnext.reader.core.hex
import java.io.File
import java.security.MessageDigest

@Suppress("DEPRECATION")
private fun PackageInfo.signers() =
    if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners.orEmpty().toSet()
    else signatures.orEmpty().toSet()

/** A digest protects the transfer. Android must also recognize our own signer and package. */
@Suppress("DEPRECATION")
internal fun validatePackage(context: Context, file: File, release: AndroidRelease) {
    if (!file.isFile || file.length() != release.size || !release.valid())
        throw UpdateError("请重新下载")
    val hash = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val block = ByteArray(65536)
        while (true) {
            val n = input.read(block)
            if (n < 0) break
            hash.update(block, 0, n)
        }
    }
    if (hash.digest().hex() != release.sha256) throw UpdateError("安装包校验失败")
    val pm = context.packageManager
    val flags =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
    val local = pm.getPackageInfo(context.packageName, flags)
    val apk = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw UpdateError("安装包无效")
    if (
        apk.packageName != local.packageName ||
            apk.versionName != release.version ||
            PackageInfoCompat.getLongVersionCode(apk) <= PackageInfoCompat.getLongVersionCode(local)
    )
        throw UpdateError("安装包版本不符")
    if (apk.signers().isEmpty() || apk.signers() != local.signers()) throw UpdateError("安装包签名不符")
}
