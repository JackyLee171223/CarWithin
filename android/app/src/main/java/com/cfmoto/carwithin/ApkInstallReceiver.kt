package com.cfmoto.carwithin

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** 系统下载完成回调：拉起 APK 安装（侧载自用）。 */
class ApkInstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
        val last = ctx.getSharedPreferences("update", Context.MODE_PRIVATE).getLong("last_download_id", -1)
        if (id != last) return
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri = dm.getUriForDownloadedFile(id) ?: return
        tryInstall(ctx, uri)
    }

    companion object {
        fun tryInstall(ctx: Context, uri: Uri) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
                Toast.makeText(ctx, "请先允许 CarWithin 安装未知应用，再点击下载通知安装", Toast.LENGTH_LONG).show()
                UpdateChecker.requestInstallPermission(ctx)
                return
            }
            val shared: Uri = if (uri.scheme == "content") uri else
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", File(uri.path!!))
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(shared, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try { ctx.startActivity(intent) } catch (e: Exception) {
                Toast.makeText(ctx, "无法打开安装包：${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
