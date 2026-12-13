package com.coc.suncode.core.system.hotupdate

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.coc.suncode.core.util.basic.ShowMessage
import java.io.File

/** Only expose the verified APK, never other private files or credentials. */
internal object ApkUpdate {
    var ready by mutableStateOf(0L)
        private set
    private var prompted = 0L

    private fun path(context: Context, version: Long) = File(context.cacheDir, "updates/sun_$version.apk")

    @Suppress("DEPRECATION")
    fun stage(context: Context, file: File, version: Long) {
        val pm = context.packageManager
        val candidate = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNATURES) ?: error("无法解析 APK")
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        require(candidate.packageName == context.packageName && PackageInfoCompat.getLongVersionCode(candidate) == version &&
            version > PackageInfoCompat.getLongVersionCode(installed)) { "APK 包名或版本不匹配" }
        val signers = candidate.signatures
        require(!signers.isNullOrEmpty() && signers.toSet() == installed.signatures?.toSet()) { "APK 签名与当前安装版本不一致" }
        val target = path(context, version)
        target.parentFile?.mkdirs()
        check(file.renameTo(target)) { "无法保存 APK" }
    }

    fun available(context: Context, version: Long) = ready == version && path(context, version).isFile

    fun clear(context: Context) {
        ready = 0L
        prompted = 0L
        File(context.cacheDir, "updates").listFiles()?.filter { it.name.matches(Regex("sun_[0-9]+\\.apk")) }?.forEach { it.delete() }
    }

    fun present(context: Context, version: Long) {
        ready = version
        if (prompted == version) return
        prompted = version
        ShowMessage("新版 APK 已验证，请确认系统安装提示，或在设置顶部点击安装", false)
        if (canInstall(context)) install(context)
    }

    private fun canInstall(context: Context) = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun install(context: Context) {
        if (!available(context, ready)) return
        try {
            // Android owns the confirmation UI and verifies the installed package again.
            val intent = if (!canInstall(context)) {
                ShowMessage("授权后请返回设置再次点击安装", false)
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            } else {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", path(context, ready))
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Exception) {
            ShowMessage("请从设置重试安装：${error.message}", false)
        }
    }
}
