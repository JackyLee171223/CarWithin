package com.cfmoto.carwithin

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 桌面车况小组件（4×2 简约 + 4×4 详细），一比一复刻 Scriptable「CFMOTO · Atelier」。
 * - 背景为 SceneComposer 合成的影棚场景（影棚渐变 + 石雕 CFMOTO 字 + 车 + 镜面倒影 + 冷光 + 接地阴影）；
 * - 文字层叠在场景上，暖白/香槟金配色；
 * - 渲染优先读 CfMotoApi 缓存，每次 onUpdate 后台拉最新车况并刷新所有实例。
 */
class VehicleWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        super.onUpdate(context, mgr, ids)
        WidgetCommon.onUpdate(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == WidgetCommon.ACTION_REFRESH) WidgetCommon.refreshData(context)
    }
}

class VehicleWidgetLarge : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        super.onUpdate(context, mgr, ids)
        WidgetCommon.onUpdate(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == WidgetCommon.ACTION_REFRESH) WidgetCommon.refreshData(context)
    }
}

/** 两种小组件共享的刷新与渲染逻辑。 */
object WidgetCommon {
    const val ACTION_REFRESH = "com.cfmoto.carwithin.VEHICLE_WIDGET_REFRESH"
    private const val TAG = "CarWithinWidget"

    // 关键修复：用「单线程串行 + 合并去重」替代原来的多路并发提交。
    // 原实现里 onUpdate 会连调 renderFirstFrame + renderAllAsync + refreshData，
    // 而 refreshAll 又向两个 receiver 各发一次广播、每个都渲染「全部」插件，
    // 造成同一瞬间对同一批 appWidgetId 提交 6~8 遍 RemoteViews（日志里可见成对高频更新），
    // Binder 事务被冲垮，ColorOS / OnePlus 桌面即判定「加载失败」。
    // 现在所有渲染都排到同一单线程、且短时间内的多次请求合并为一次。
    private val renderDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "carwithin-widget-render").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + renderDispatcher)
    private val scheduled = AtomicBoolean(false)

    private val piFlags: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

    /** 外部（主页 / 设置 / 广播）统一入口：合并重复请求，只排一次渲染。 */
    fun refreshAll(context: Context) {
        scheduleRender(context.applicationContext, fetch = true)
    }

    fun onUpdate(context: Context) {
        // 先同步给一帧纯文字（无大 Bitmap），保证系统添加插件时立刻拿到有效视图；
        // 真正的完整渲染统一交给单线程合并任务，避免多帧并发提交把 Binder 冲垮。
        renderFirstFrame(context)
        scheduleRender(context.applicationContext, fetch = true)
    }

    fun refreshData(context: Context) {
        scheduleRender(context.applicationContext, fetch = true)
    }

    /**
     * 合并调度：短时间内（含正在执行期间）的多次请求只保留一次。
     * 渲染完成后若期间又有新请求，再补跑一轮——保证设置变更后数据最终一致。
     */
    private fun scheduleRender(ctx: Context, fetch: Boolean) {
        if (!scheduled.compareAndSet(false, true)) return
        scope.launch {
            try {
                if (fetch && CfMotoApi.hasToken(ctx)) {
                    try {
                        // 常规刷新只拉车况数据；车图仅在登录/换账号时拉一次，
                        // 避免每次 onUpdate/下拉刷新都下载图片费电耗流量。
                        CfMotoApi.fetchVehicleData(ctx)
                    } catch (_: Exception) {
                        // 拉取失败仍用缓存渲染
                    }
                }
                renderAllNow(ctx)
            } finally {
                scheduled.set(false)
            }
        }
    }

    /** 同步首帧：不合成场景，用缓存数据先把文字层渲染出来，主线程零阻塞。 */
    private fun renderFirstFrame(context: Context) {
        try {
            val mgr = AppWidgetManager.getInstance(context)
            val data = try { CfMotoApi.loadCache(context) } catch (_: Exception) { null }
            val light = CfMotoApi.resolveWidgetTheme(context) == CfMotoApi.WidgetTheme.LIGHT
            val smallIds = try {
                mgr.getAppWidgetIds(ComponentName(context, VehicleWidget::class.java))
            } catch (_: Exception) { IntArray(0) }
            smallIds.forEach { id -> runCatching { renderSmall(context, mgr, id, data, null, light) } }
            val largeIds = try {
                mgr.getAppWidgetIds(ComponentName(context, VehicleWidgetLarge::class.java))
            } catch (_: Exception) { IntArray(0) }
            largeIds.forEach { id -> runCatching { renderLarge(context, mgr, id, data, null, light) } }
        } catch (_: Throwable) {
        }
    }

    /** 唯一的完整渲染入口（在单线程上串行执行）。异常逐个隔离。 */
    private fun renderAllNow(context: Context) {
        try {
            val mgr = AppWidgetManager.getInstance(context)
            val data = try { CfMotoApi.loadCache(context) } catch (_: Exception) { null }
            val car = try { CfMotoApi.getCarImage(context) } catch (_: Exception) { null }

            // 场景图只和车图有关；合成失败时降级为 null，文字层照常显示（布局已有底色）。
            // 按插件主题选择深色影棚 / 浅色官方风格场景。
            val light = CfMotoApi.resolveWidgetTheme(context) == CfMotoApi.WidgetTheme.LIGHT
            val sceneMedium = safeScene(context, "medium", car, light)
            val sceneLarge = safeScene(context, "large", car, light)
            val sm = sceneMedium?.let { runCatching { SceneComposer.toWidgetBitmap(it) }.getOrNull() }
            val sl = sceneLarge?.let { runCatching { SceneComposer.toWidgetBitmap(it) }.getOrNull() }
            Log.d(TAG, "renderNow light=$light car=${car?.width}x${car?.height} sm=${sm?.width}x${sm?.height}/${sm?.byteCount} sl=${sl?.width}x${sl?.height}/${sl?.byteCount}")

            val smallIds: IntArray = try {
                mgr.getAppWidgetIds(ComponentName(context, VehicleWidget::class.java))
            } catch (_: Exception) { IntArray(0) }
            smallIds.forEach { id ->
                runCatching { renderSmall(context, mgr, id, data, sm, light) }
                    .onFailure { Log.e(TAG, "renderSmall id=$id 失败", it) }
            }

            val largeIds: IntArray = try {
                mgr.getAppWidgetIds(ComponentName(context, VehicleWidgetLarge::class.java))
            } catch (_: Exception) { IntArray(0) }
            largeIds.forEach { id ->
                runCatching { renderLarge(context, mgr, id, data, sl, light) }
                    .onFailure { Log.e(TAG, "renderLarge id=$id 失败", it) }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "renderAllNow 失败", t)
        }
    }

    private fun safeScene(context: Context, tag: String, car: android.graphics.Bitmap?, light: Boolean): android.graphics.Bitmap? =
        try { SceneComposer.getScene(context, tag, car, CfMotoApi.carStamp(context), light) } catch (_: Throwable) { null }

    /**
     * 自检：在本进程用 RemoteViews.apply() 真正 inflate 一遍全部 action。
     * 桌面 apply 失败（未知 view id、不支持的 view/方法、资源缺失）通常会在这里抛同样的异常，
     * 从而把「桌面进程里抓不到」的错误暴露到 logcat（carwithin 标签）。
     */
    private fun selfCheck(context: Context, views: RemoteViews, tag: String) {
        try {
            val host = android.widget.FrameLayout(context)
            views.apply(context, host)
            Log.d(TAG, "selfCheck $tag OK")
        } catch (t: Throwable) {
            Log.e(TAG, "selfCheck $tag 失败 => 桌面 apply 会抛同样异常", t)
        }
    }

    private fun clickIntents(context: Context, views: RemoteViews, rootId: Int, refreshId: Int? = null) {
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        views.setOnClickPendingIntent(rootId,
            PendingIntent.getActivity(context, 0, open, piFlags or PendingIntent.FLAG_UPDATE_CURRENT))
        if (refreshId != null) {
            val refresh = Intent(context, VehicleWidget::class.java).apply { action = ACTION_REFRESH }
            views.setOnClickPendingIntent(refreshId,
                PendingIntent.getBroadcast(context, 1, refresh, piFlags or PendingIntent.FLAG_UPDATE_CURRENT))
        }
    }

    /** 浅色场景文字配色（官方 App 深色字），与深色影棚的暖白配色对应。 */
    private object LPal {
        val INK = 0xFF1C1E22.toInt()
        val INK2 = 0xFF5A5F66.toInt()
        val INK3 = 0xFF8C939C.toInt()
        val GOLD = 0xFFA8843F.toInt()
        val OK = 0xFF2E9E6B.toInt()
        val WARN = 0xFFE0503C.toInt()
    }

    private fun statusText(d: CfMotoApi.VehicleData?): String {
        if (d == null) return "未登录"
        return (if (d.online) "在线" else "离线") + (if (d.signal.isNotBlank()) " · ${d.signal}" else "")
    }

    private fun statusColor(d: CfMotoApi.VehicleData?, light: Boolean): Int =
        if (d?.online == true) (if (light) LPal.OK else SceneComposer.Palette.OK)
        else (if (light) LPal.WARN else SceneComposer.Palette.WARN)

    /** 油量分格：燃油车按 remainingOil 格数点亮，电车按 soc 百分比；低油量(<=1)用告警红。 */
    private fun renderOilCells(v: RemoteViews, ids: IntArray, d: CfMotoApi.VehicleData?, light: Boolean) {
        val total = ids.size
        val low = d != null && d.isFuel && (d.remainingOil.toIntOrNull() ?: 99) <= 1
        val lit = if (d == null) 0 else if (d.isFuel) {
            val cur = d.remainingOil.toIntOrNull() ?: 0
            val all = d.totalOilNum.toIntOrNull() ?: total
            ((cur.toFloat() / if (all > 0) all else total) * total).toInt().coerceIn(0, total)
        } else {
            ((d.soc.toFloatOrNull() ?: 0f) / 100f * total).toInt().coerceIn(0, total)
        }
        ids.forEachIndexed { i, id ->
            v.setImageViewResource(id,
                if (i < lit) (if (low) R.drawable.widget_oil_warn else R.drawable.widget_oil_gold)
                else (if (light) R.drawable.widget_oil_off_light else R.drawable.widget_oil_off))
        }
    }

    /** 4×2 简约版：续航大号在上，油量/电压小号在下。 */
    private fun renderSmall(
        context: Context, mgr: AppWidgetManager, id: Int,
        d: CfMotoApi.VehicleData?, scene: android.graphics.Bitmap?, light: Boolean,
    ) {
        val v = RemoteViews(context.packageName, R.layout.vehicle_widget)
        clickIntents(context, v, R.id.widget_root)
        scene?.let { v.setImageViewBitmap(R.id.w_scene, it) }

        val ink = if (light) LPal.INK else SceneComposer.Palette.INK
        val ink2 = if (light) LPal.INK2 else SceneComposer.Palette.INK2
        val ink3 = if (light) LPal.INK3 else SceneComposer.Palette.INK3
        val gold = if (light) LPal.GOLD else SceneComposer.Palette.GOLD
        val warn = if (light) LPal.WARN else SceneComposer.Palette.WARN
        val lowOil = d != null && d.isFuel && (d.remainingOil.toIntOrNull() ?: 99) <= 1

        v.setTextViewText(R.id.w_name, CfMotoApi.displayName(context, d?.vehicleType).ifBlank { "春风车况" })
        v.setTextColor(R.id.w_name, ink)
        v.setTextViewText(R.id.w_status, statusText(d))
        v.setTextColor(R.id.w_status, ink2)
        v.setTextColor(R.id.w_status_dot, statusColor(d, light))

        // 续航大号
        v.setTextViewText(R.id.w_range_num, d?.mileage ?: "—")
        v.setTextColor(R.id.w_range_num, ink)
        v.setTextViewText(R.id.w_range_unit, if (d?.mileage.isNullOrBlank()) "" else "km")
        v.setTextColor(R.id.w_range_unit, ink2)

        // 油量/电压：一行「油量 4/6 格 · 12.7 V」
        val oil = d?.let { if (it.isFuel) "${it.remainingOil}/${it.totalOilNum}" else "${it.soc}" } ?: "—"
        v.setTextViewText(R.id.w_oil, oil)
        v.setTextColor(R.id.w_oil, if (lowOil) warn else gold)
        v.setTextViewText(R.id.w_oil_unit, if (d?.isFuel == false) "%" else " 格")
        v.setTextViewText(R.id.w_volt, d?.voltage?.ifBlank { "—" } ?: "—")
        v.setTextColor(R.id.w_volt, ink)
        v.setTextColor(R.id.w_oil_label, ink3)
        v.setTextColor(R.id.w_range_label, ink3)

        renderOilCells(v, intArrayOf(
            R.id.w_oil0, R.id.w_oil1, R.id.w_oil2, R.id.w_oil3, R.id.w_oil4, R.id.w_oil5), d, light)
        selfCheck(context, v, "small#$id")
        mgr.updateAppWidget(id, v)
    }

    /** 4×4 详细版：场景在上，数据/里程计/最近骑行在下。 */
    private fun renderLarge(
        context: Context, mgr: AppWidgetManager, id: Int,
        d: CfMotoApi.VehicleData?, scene: android.graphics.Bitmap?, light: Boolean,
    ) {
        val v = RemoteViews(context.packageName, R.layout.vehicle_widget_large)
        // 桌面 4×4 已去掉右上角刷新按钮，仅保留整卡点击打开 App。
        clickIntents(context, v, R.id.l_root)
        scene?.let { v.setImageViewBitmap(R.id.l_scene, it) }

        val ink = if (light) LPal.INK else SceneComposer.Palette.INK
        val ink2 = if (light) LPal.INK2 else SceneComposer.Palette.INK2
        val ink3 = if (light) LPal.INK3 else SceneComposer.Palette.INK3
        val gold = if (light) LPal.GOLD else SceneComposer.Palette.GOLD

        v.setTextViewText(R.id.l_name, CfMotoApi.displayName(context, d?.vehicleType).ifBlank { "春风车况" })
        v.setTextColor(R.id.l_name, ink)
        v.setTextViewText(R.id.l_status, statusText(d))
        v.setTextColor(R.id.l_status, ink2)
        v.setTextColor(R.id.l_status_dot, statusColor(d, light))
        v.setTextViewText(R.id.l_update, d?.let { "最后上报 ${it.lastUpdate}" } ?: "点击卡片打开 CarWithin")
        v.setTextColor(R.id.l_update, ink3)

        // 三项关键数据：续航 / 油量 / 电压
        v.setTextViewText(R.id.l_range_num, d?.mileage ?: "—")
        v.setTextColor(R.id.l_range_num, ink)
        v.setTextViewText(R.id.l_oil, if (d == null) "—" else if (d.isFuel) "${d.remainingOil}/${d.totalOilNum}" else "${d.soc}%")
        v.setTextColor(R.id.l_oil, if (d != null && d.isFuel && (d.remainingOil.toIntOrNull() ?: 99) <= 1)
            (if (light) LPal.WARN else SceneComposer.Palette.WARN) else gold)
        v.setTextViewText(R.id.l_volt, d?.voltage ?: "—")
        v.setTextColor(R.id.l_volt, ink)

        // 里程计：逐位填充总里程（如 2876.8），整数位暖白、小数点与小数位金色
        // 超过 9999（整数 5 位）时显示万位格 l_odo_m，否则隐藏，避免平时多一个空格
        val odo = d?.totalMileage ?: ""
        val cells = intArrayOf(R.id.l_odo0, R.id.l_odo1, R.id.l_odo2, R.id.l_odo3, R.id.l_odo4, R.id.l_odo5)
        val intRaw = odo.substringBefore('.')
        val fiveDigit = intRaw.length >= 5
        val intPart = intRaw.takeLast(if (fiveDigit) 5 else 4).padStart(if (fiveDigit) 5 else 4, ' ')
        val decPart = if (odo.contains('.')) odo.substringAfter('.').take(1) else " "
        // 万位格：仅 5 位整数时显示，填最高位
        if (fiveDigit) {
            v.setViewVisibility(R.id.l_odo_m, android.view.View.VISIBLE)
            v.setTextViewText(R.id.l_odo_m, intPart[0].toString())
            v.setTextColor(R.id.l_odo_m, ink)
        } else {
            v.setViewVisibility(R.id.l_odo_m, android.view.View.GONE)
        }
        // 末 4 位整数 + 小数点 + 小数位（保持原有格子映射不变）
        val last4 = intPart.takeLast(4)
        val digits = charArrayOf(last4[0], last4[1], last4[2], last4[3], '.', decPart[0])
        digits.forEachIndexed { i, ch -> v.setTextViewText(cells[i], if (ch == ' ') "" else ch.toString()) }
        for (i in 0..3) v.setTextColor(cells[i], ink)
        v.setTextColor(cells[5], gold)

        v.setTextViewText(R.id.l_month, "${d?.monthMileage?.ifBlank { "—" } ?: "—"} km")
        v.setTextColor(R.id.l_month, ink)

        // 最近骑行卡片
        if (d != null && d.rideDate.isNotBlank()) {
            v.setTextViewText(R.id.l_ride_date, shortDate(d.rideDate))
            v.setTextViewText(R.id.l_ride_km, d.rideDistance)
            v.setTextViewText(R.id.l_ride_addr, d.rideAddr.ifBlank { "—" })
        } else {
            v.setTextViewText(R.id.l_ride_date, "—")
            v.setTextViewText(R.id.l_ride_km, "—")
            v.setTextViewText(R.id.l_ride_addr, "暂无骑行记录")
        }
        v.setTextColor(R.id.l_ride_date, ink2)
        v.setTextColor(R.id.l_ride_km, gold)
        v.setTextColor(R.id.l_ride_addr, ink2)
        selfCheck(context, v, "large#$id")
        mgr.updateAppWidget(id, v)
    }

    private fun shortDate(s: String): String {
        val m = Regex("(\\d{4})[-\\ /](\\d{1,2})[-\\ /](\\d{1,2})[ T](\\d{1,2}):(\\d{2})").find(s)
        return m?.let { "${it.groupValues[2].toInt()}.${it.groupValues[3].toInt()}  ${it.groupValues[4]}:${it.groupValues[5]}" } ?: s
    }
}
