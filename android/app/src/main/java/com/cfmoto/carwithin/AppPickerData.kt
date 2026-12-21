package com.cfmoto.carwithin

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.icu.text.Transliterator
import android.os.Build

/** 白名单选择器里的一条应用信息。 */
data class AppInfo(
    val pkg: String,
    val label: String,
    val initial: String, // A-Z 索引字母，中文取拼音首字母，其他取 #
) {
    /** 中文名也返回，供界面同时展示中英文（英文名即 label 本身）。 */
    val displayName: String get() = label
}

object AppPickerData {
    /** 把名称归一化为 A-Z 首字母：中文用 ICU 转拼音取首字母，英文直接取，其余归 #。 */
    private var translit: Transliterator? = null

    fun initialOf(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "#"
        val first = trimmed.first()
        if (first.isASCIILetter()) return first.uppercaseChar().toString()
        if (first.isDigit()) return "#"
        // 中文：转拼音后取首个字母
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                val t = translit ?: Transliterator.getInstance("Han-Latin").also { translit = it }
                val pinyin = t.transliterate(trimmed).trim()
                val c = pinyin.firstOrNull { it.isASCIILetter() }
                if (c != null) return c.uppercaseChar().toString()
            } catch (_: Exception) {
            }
        }
        return "#"
    }

    private fun Char.isASCIILetter() = this in 'a'..'z' || this in 'A'..'Z'

    /** 加载设备上所有带启动入口的应用，去重包名后按初始字母排序。 */
    fun loadInstalledApps(context: Context): List<AppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolve = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }
        val seen = HashSet<String>()
        val list = ArrayList<AppInfo>()
        for (ri in resolve) {
            val pkg = ri.activityInfo.packageName ?: continue
            if (!seen.add(pkg)) continue
            val label = try {
                ri.loadLabel(pm).toString()
            } catch (_: Exception) {
                pkg.substringAfterLast('.')
            }
            list.add(AppInfo(pkg, label, initialOf(label)))
        }
        return list
    }

    /** 索引条里实际出现的字母（升序），恒含 # 置底。 */
    fun sectionIndex(apps: List<AppInfo>): List<String> {
        val set = apps.map { it.initial }.filter { it != "#" }.toSortedSet()
        val result = ArrayList<String>(set)
        if (apps.any { it.initial == "#" }) result.add("#")
        return result
    }
}
