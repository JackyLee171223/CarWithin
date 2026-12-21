package com.cfmoto.carwithin

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 检查更新（软件内下载 APK）：从用户的 GitHub 仓库拉最新 release，
 * 找到 .apk 资产，用系统 DownloadManager 下载，完成后 FileProvider 拉起安装。
 */
object UpdateChecker {
    private const val REPO = "JackyLee171223/CarWithin"
    private const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"

    data class Release(val tag: String, val name: String, val body: String, val apkUrl: String?, val apkName: String?, val size: Long)

    /** 返回最新 release（后台线程调用）。 */
    fun check(): Release {
        val conn = URL(API_LATEST).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "CarWithin-UpdateChecker")
        val text = try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        } finally {
            conn.disconnect()
        }
        val o = JSONObject(text)
        val tag = o.optString("tag_name", "")
        if (tag.isBlank() || o.has("message")) throw Exception(o.optString("message", "未找到最新版本"))
        val assets = o.optJSONArray("assets") ?: JSONArray()
        var apkUrl: String? = null; var apkName: String? = null; var size = 0L
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val n = a.optString("name", "")
            if (n.endsWith(".apk", true) && !n.contains("unsigned")) {
                apkUrl = a.optString("browser_download_url", "")
                apkName = n
                size = a.optLong("size", 0)
                break
            }
        }
        return Release(tag, o.optString("name", tag), o.optString("body", ""), apkUrl, apkName, size)
    }

    /**
     * 判断远端 release 是否真的比当前版本新。
     * tag 形如 v1.4.0 / 1.4.0，忽略前导 v/V 与 -beta 等后缀，按数字段逐位比较。
     * 相等或更低一律返回 false —— 避免当前版本就等于 latest 时仍误弹“发现新版本”。
     */
    fun isNewer(releaseTag: String, currentVersion: String): Boolean {
        fun parse(v: String): IntArray {
            val s = v.trim().trimStart('v', 'V')
            val segs = mutableListOf<Int>()
            val sb = StringBuilder()
            for (ch in s) {
                when {
                    ch.isDigit() -> sb.append(ch)
                    ch == '.' -> {
                        if (sb.length == 0) break
                        segs.add(sb.toString().toIntOrNull() ?: 0)
                        sb.setLength(0)
                    }
                    else -> break // 遇到 -beta / +build 等后缀即截断
                }
            }
            if (sb.isNotEmpty()) segs.add(sb.toString().toIntOrNull() ?: 0)
            return if (segs.isEmpty()) intArrayOf(0) else segs.toIntArray()
        }
        val remote = parse(releaseTag)
        val local = parse(currentVersion)
        val n = maxOf(remote.size, local.size)
        for (i in 0 until n) {
            val r = if (i < remote.size) remote[i] else 0
            val l = if (i < local.size) local[i] else 0
            if (r != l) return r > l
        }
        return false
    }

    /** 用系统下载器下载 APK，完成后由 DownloadCompleteReceiver 拉起安装。 */
    fun download(ctx: Context, release: Release) {
        val url = release.apkUrl ?: run {
            Toast.makeText(ctx, "该版本未提供 APK 安装包", Toast.LENGTH_SHORT).show(); return
        }
        val name = release.apkName ?: "CarWithin-${release.tag}.apk"
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val req = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle("CarWithin ${release.tag}")
            setDescription("正在下载安装包…")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            setAllowedOverMetered(true)
            setAllowedOverRoaming(true)
        }
        val id = dm.enqueue(req)
        ctx.getSharedPreferences("update", Context.MODE_PRIVATE).edit().putLong("last_download_id", id).apply()
        Toast.makeText(ctx, "已开始下载，完成后点击通知安装", Toast.LENGTH_SHORT).show()
    }

    /** 打开未知来源安装权限设置（首次安装前引导）。 */
    fun requestInstallPermission(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** 从缓存目录的 APK 拉起安装（保留备用）。 */
    fun installFromCache(ctx: Context, file: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    }
}
