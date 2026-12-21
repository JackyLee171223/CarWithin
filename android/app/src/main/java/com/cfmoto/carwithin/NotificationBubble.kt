package com.cfmoto.carwithin

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import java.util.ArrayDeque

/** 通知气泡的持久化配置。坐标/尺寸单位均为真实仪表画布 544×512 上的像素。 */
data class NotificationConfig(
    val enabled: Boolean = false,
    val fontSize: Int = 26,          // 正文字号（544×512 画布像素）
    val textColor: Int = Color.WHITE, // 文字颜色 ARGB
    val bgColor: Int = 0xFF141824.toInt(), // 气泡背景颜色 RGB（不含 alpha，透明度单独存）
    val bgAlpha: Int = 230,          // 气泡背景透明度 0–255（越大越不透明）
    val bubbleWidth: Int = 470,      // 气泡宽度
    val posX: Int = 24,              // 气泡左上角 x
    val posY: Int = 56,              // 气泡左上角 y
    val durationSec: Int = 6,        // 每条显示秒数
    val whitelist: Set<String> = emptySet(), // 允许转发通知的包名
    val stackEnabled: Boolean = false, // 堆叠通知：多条竖排同时显示
    val stackCount: Int = 3,          // 同屏堆叠条数 1–5，超出才顶掉最旧一条
) {
    companion object {
        const val CANVAS_W = 544
        const val CANVAS_H = 512
        const val MIN_WIDTH = 120     // 气泡最小宽度（画布像素）
        const val MAX_DURATION = 60   // 单条最大显示秒数
        const val MIN_STACK = 1
        const val MAX_STACK = 5
        const val STACK_GAP = 3       // 竖排气泡间距（画布像素），紧凑堆叠
        const val PAD = 7f            // 气泡内文字到边框的内边距
        /** 三行字号相对正文字号的比例：应用名 / 标题 / 正文。 */
        const val APP_SCALE = 0.72f
        const val TITLE_SCALE = 1.08f
        const val BODY_SCALE = 0.94f
        /** 气泡高度按三行文字实际占高 + 上下内边距算出，让文字铺满而不留大块空白。 */
        fun bubbleHeight(fontSize: Int): Int {
            val b = fontSize.toFloat()
            val app = b * APP_SCALE
            val title = b * TITLE_SCALE
            val body = b * BODY_SCALE
            return (PAD + app * 0.85f + title * 0.92f + body * 0.98f + body * 0.28f + PAD)
                .toInt().coerceIn(48, CANVAS_H)
        }
        // 预设文字颜色：白 / 黄 / 青 / 绿 / 红 / 橙
        val COLOR_PRESETS = intArrayOf(
            0xFFFFFFFF.toInt(), 0xFFFFD54F.toInt(), 0xFF4DE1E1.toInt(),
            0xFF69F0AE.toInt(), 0xFFFF8A80.toInt(), 0xFFFFB74D.toInt(),
        )
        val COLOR_NAMES = arrayOf("白色", "黄色", "青色", "绿色", "红色", "橙色")
        // 预设气泡背景色（深蓝黑 / 纯黑 / 深灰蓝 / 深青 / 深紫 / 深棕）
        val BG_COLOR_PRESETS = intArrayOf(
            0x141824, 0x000000, 0x223044, 0x123A3E, 0x2A1B3D, 0x3A2A1B,
        ).map { (0xFF000000.toInt() or it) }.toIntArray()
        val BG_COLOR_NAMES = arrayOf("深蓝黑", "纯黑", "深灰蓝", "深青", "深紫", "深棕")
    }
}

/** 一条待显示的通知。 */
data class NotificationItem(
    val pkg: String,
    val appName: String,
    val title: String,
    val text: String,
    val accent: Int,
)

/**
 * 通知气泡渲染核心（进程单例）。
 * - 通知服务回调 post() 入队，渲染线程 draw() 出队绘制。
 * - 单条气泡显示 durationSec 后自动切换下一条；文字过长时水平滚动（marquee）。
 * - isActive() 供 VideoPreview 判断是否需要持续产帧（滚动/淡出动画）。
 */
object NotificationBubble {
    private const val PREF = "notification_bubble"
    private const val K_ENABLED = "enabled"
    private const val K_FONT = "font"
    private const val K_COLOR = "color"
    private const val K_BG_COLOR = "bg_color"
    private const val K_BG_ALPHA = "bg_alpha"
    private const val K_WIDTH = "width"
    private const val K_X = "x"
    private const val K_Y = "y"
    private const val K_DURATION = "duration"
    private const val K_WHITELIST = "whitelist"
    private const val K_STACK_ENABLED = "stack_enabled"
    private const val K_STACK_COUNT = "stack_count"

    @Volatile
    var config: NotificationConfig = NotificationConfig()
        private set
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        prefs = p
        val font = p.getInt(K_FONT, 26).coerceIn(16, 48)
        val width = p.getInt(K_WIDTH, 470).coerceIn(NotificationConfig.MIN_WIDTH, NotificationConfig.CANVAS_W - 16)
        config = NotificationConfig(
            enabled = p.getBoolean(K_ENABLED, false),
            fontSize = font,
            textColor = p.getInt(K_COLOR, Color.WHITE),
            bgColor = p.getInt(K_BG_COLOR, 0xFF141824.toInt()),
            bgAlpha = p.getInt(K_BG_ALPHA, 230).coerceIn(0, 255),
            bubbleWidth = width,
            posX = p.getInt(K_X, 24).coerceIn(0, NotificationConfig.CANVAS_W - width),
            posY = p.getInt(K_Y, 56).coerceIn(0, NotificationConfig.CANVAS_H - NotificationConfig.bubbleHeight(font)),
            durationSec = p.getInt(K_DURATION, 6).coerceIn(3, NotificationConfig.MAX_DURATION),
            whitelist = p.getStringSet(K_WHITELIST, emptySet())?.toSet() ?: emptySet(),
            stackEnabled = p.getBoolean(K_STACK_ENABLED, false),
            stackCount = p.getInt(K_STACK_COUNT, 3)
                .coerceIn(NotificationConfig.MIN_STACK, NotificationConfig.MAX_STACK),
        )
    }

    /** 统一更新配置并持久化（部分字段）。 */
    fun update(
        enabled: Boolean = config.enabled,
        fontSize: Int = config.fontSize,
        textColor: Int = config.textColor,
        bgColor: Int = config.bgColor,
        bgAlpha: Int = config.bgAlpha,
        bubbleWidth: Int = config.bubbleWidth,
        posX: Int = config.posX,
        posY: Int = config.posY,
        durationSec: Int = config.durationSec,
        whitelist: Set<String> = config.whitelist,
        stackEnabled: Boolean = config.stackEnabled,
        stackCount: Int = config.stackCount,
    ) {
        val font = fontSize.coerceIn(16, 48)
        val width = bubbleWidth.coerceIn(NotificationConfig.MIN_WIDTH, NotificationConfig.CANVAS_W - 16)
        val c = NotificationConfig(
            enabled = enabled,
            fontSize = font,
            textColor = textColor,
            bgColor = bgColor,
            bgAlpha = bgAlpha.coerceIn(0, 255),
            bubbleWidth = width,
            posX = posX.coerceIn(0, NotificationConfig.CANVAS_W - width),
            posY = posY.coerceIn(0, NotificationConfig.CANVAS_H - NotificationConfig.bubbleHeight(font)),
            durationSec = durationSec.coerceIn(3, NotificationConfig.MAX_DURATION),
            whitelist = whitelist,
            stackEnabled = stackEnabled,
            stackCount = stackCount.coerceIn(NotificationConfig.MIN_STACK, NotificationConfig.MAX_STACK),
        )
        config = c
        prefs?.edit()
            ?.putBoolean(K_ENABLED, c.enabled)
            ?.putInt(K_FONT, c.fontSize)
            ?.putInt(K_COLOR, c.textColor)
            ?.putInt(K_BG_COLOR, c.bgColor)
            ?.putInt(K_BG_ALPHA, c.bgAlpha)
            ?.putInt(K_WIDTH, c.bubbleWidth)
            ?.putInt(K_X, c.posX)
            ?.putInt(K_Y, c.posY)
            ?.putInt(K_DURATION, c.durationSec)
            ?.putStringSet(K_WHITELIST, c.whitelist)
            ?.putBoolean(K_STACK_ENABLED, c.stackEnabled)
            ?.putInt(K_STACK_COUNT, c.stackCount)
            ?.apply()
    }

    private val queue = ArrayDeque<NotificationItem>()
    /** 当前同屏显示的若干条；堆叠开启时最多 stackCount 条，关闭时最多 1 条。 */
    private val active = ArrayList<Active>()
    private data class Active(val item: NotificationItem, val shownAt: Long)
    private var testPending = false
    private var testSeq = 0

    /**
     * 诊断开关：把设置页「实时预览」里的示例消息真实投到仪表投屏帧上（常驻、不过期）。
     * 完全绕过通知监听服务，用来区分「绘制链路不通」与「系统没把通知送进来」。
     */
    @Volatile
    var screenPreview: Boolean = false
    /** 帧管线已叠加气泡的帧数（诊断日志用）。 */
    @Volatile
    var drawCount: Long = 0L
    /** 最近一次真正进入队列的通知（诊断日志用，区分"系统没送通知"与"绘制没生效"）。 */
    @Volatile
    var lastPost: String = ""
    /** 监听服务是否已连上系统（诊断日志头部用）。 */
    @Volatile
    var listenerConnected: Boolean = false
    /** 监听服务状态摘要（诊断日志头部用）。 */
    @Volatile
    var listenerStatus: String = "未连接"

    // 监听服务自己的痕迹写进内存环形缓冲，随诊断日志导出，
    // 避免 logcat buffer 被系统日志冲掉后查不到"到底绑定没绑定"。
    private val statusLines = ArrayDeque<String>()
    fun note(line: String) {
        synchronized(this) {
            statusLines.addLast(line)
            while (statusLines.size > 40) statusLines.removeFirst()
        }
    }
    fun statusLog(): List<String> = synchronized(this) { statusLines.toList() }

    private fun limit(): Int =
        if (config.stackEnabled) config.stackCount.coerceIn(NotificationConfig.MIN_STACK, NotificationConfig.MAX_STACK) else 1

    /** 通知服务回调入口：仅白名单内、且已开启功能时入队。 */
    fun post(item: NotificationItem) {
        if (!config.enabled) return
        // 白名单为空 = 转发全部；非空时才按包名过滤。
        if (config.whitelist.isNotEmpty() && item.pkg !in config.whitelist) return
        lastPost = "${item.appName} / ${item.title}"
        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            if (config.stackEnabled) {
                // 堆叠：直接上屏，超过设定条数才顶掉最旧的一条。
                while (active.size >= limit()) active.removeAt(0)
                active.add(Active(item, now))
            } else {
                queue.addLast(item)
                while (queue.size > 8) queue.removeFirst()
            }
        }
    }

    /** 设置页「测试气泡」：注入一条模拟通知，绕过白名单检查。 */
    fun postTest() {
        testPending = true
    }

    private fun testItem(index: Int): NotificationItem = NotificationItem(
        "test", "微信", "消息预览 $index",
        "这是一条用于预览滚动效果的较长通知文字，文字超出气泡宽度时会自动左右滚动显示。",
        NotificationConfig.COLOR_PRESETS[index % NotificationConfig.COLOR_PRESETS.size],
    )

    private fun advance(now: Long) {
        synchronized(this) {
            val life = config.durationSec * 1000L
            active.removeAll { now - it.shownAt >= life }
            val max = limit()
            if (testPending) {
                testPending = false
                while (active.size >= max) active.removeAt(0)
                active.add(Active(testItem(++testSeq), now))
            }
            // 队列补空位：堆叠时一帧内把多条依次铺满，非堆叠时一次一条。
            while (active.size < max && queue.isNotEmpty()) {
                active.add(Active(queue.removeFirst(), now))
            }
            // 堆叠条数被调小后立即收敛，不残留多余条目。
            while (active.size > max) active.removeAt(0)
        }
    }

    /** 气泡是否可见（供帧管线判断是否需要持续产帧）。 */
    fun isActive(): Boolean {
        // 诊断预览不受开关限制：开启即持续产帧并常驻显示，保证一定能验证绘制链路。
        if (screenPreview) return true
        if (!config.enabled) {
            synchronized(this) { if (testPending) return true }
            return false
        }
        advance(SystemClock.elapsedRealtime())
        return synchronized(this) { active.isNotEmpty() }
    }

    /** 当前同屏条目快照（自上而下，最旧在前）。 */
    private fun snapshot(now: Long): List<Pair<NotificationItem, Long>> = synchronized(this) {
        active.map { it.item to (now - it.shownAt) }
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6141824.toInt()
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f; color = 0x884DE1E1.toInt()
    }
    private val appPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /**
     * 把当前气泡画到编码 canvas。canvas 尺寸即实际投屏画布（544×512 或其协商值），
     * 内部按 544×512 逻辑坐标绘制后等比缩放，保证位置与设置一致。
     */
    fun draw(canvas: Canvas, canvasW: Int, canvasH: Int) {
        if (screenPreview) {
            // 与设置页「实时预览」完全同一套示例气泡与 UI，直接投到真实编码帧。
            drawPreview(canvas, canvasW, canvasH)
            drawCount++
            return
        }
        val now = SystemClock.elapsedRealtime()
        advance(now)
        val items = snapshot(now)
        if (items.isEmpty()) return
        forEachSlot(items.size) { i, top, scale ->
            val (item, age) = items[i]
            drawBubble(canvas, canvasW, canvasH, item, age, fadeOf(age), top, scale)
        }
        drawCount++
    }

    /**
     * 设置页实时预览用的常驻示例气泡：不走通知队列、不过期、始终可见且文字持续滚动。
     * 仅在预览 View 调用，不进入投屏帧管线（真实投屏仍只画真实通知）。
     */
    fun drawPreview(canvas: Canvas, canvasW: Int, canvasH: Int) {
        // 堆叠开启时按设定条数铺满示例气泡，所见即所得。
        val n = if (config.stackEnabled) limit() else 1
        forEachSlot(n) { i, top, scale ->
            val item = NotificationItem(
                "preview", "微信", "消息预览 ${i + 1}",
                "这是一条用于预览滚动效果的较长通知文字，文字超出气泡宽度时会自动左右滚动显示。",
                NotificationConfig.COLOR_PRESETS[i % NotificationConfig.COLOR_PRESETS.size],
            )
            // 用持续增长的 age 让文字滚动；fade 恒为 1 保持常亮。
            drawBubble(canvas, canvasW, canvasH, item, SystemClock.elapsedRealtime(), 1f, top, scale)
        }
    }

    /**
     * 竖排槽位：每条气泡用完全一样的 UI，从 posY 起按「气泡高度 + 间距」逐行往下排；
     * 超出画布底部的槽位不画（设置页会提示可调 Y / 字号）。
     */
    private inline fun forEachSlot(count: Int, action: (Int, Float, Float) -> Unit) {
        val c = config
        val h = NotificationConfig.bubbleHeight(c.fontSize).toFloat()
        val step = h + NotificationConfig.STACK_GAP
        for (i in 0 until count) {
            val top = c.posY.toFloat() + i * step
            if (top + h > NotificationConfig.CANVAS_H) break
            action(i, top, 1f)
        }
    }

    /** 当前配置下画布能完整放下几条（供设置页提示）。 */
    fun visibleSlots(): Int {
        val c = config
        val h = NotificationConfig.bubbleHeight(c.fontSize).toFloat()
        val step = h + NotificationConfig.STACK_GAP
        var n = 0
        while (c.posY + (n + 1) * step - NotificationConfig.STACK_GAP <= NotificationConfig.CANVAS_H) n++
        return n
    }

    /** 淡入淡出系数：进入 250ms、结束前 350ms。 */
    private fun fadeOf(age: Long): Float {
        val totalMs = config.durationSec * 1000L
        return when {
            age < 250L -> (age / 250f).coerceIn(0f, 1f)
            totalMs - age < 350L -> ((totalMs - age) / 350f).coerceIn(0f, 1f)
            else -> 1f
        }
    }

    /** 把一条气泡画到 canvas（坐标按 544×512 逻辑坐标后等比缩放）。 */
    private fun drawBubble(
        canvas: Canvas, canvasW: Int, canvasH: Int,
        item: NotificationItem, age: Long, fade: Float,
        slotTop: Float, slotScale: Float,
    ) {
        val c = config
        val sx = canvasW.toFloat() / NotificationConfig.CANVAS_W
        val sy = canvasH.toFloat() / NotificationConfig.CANVAS_H
        canvas.save()
        canvas.scale(sx, sy)
        canvas.translate(0f, slotTop)
        if (slotScale != 1f) canvas.scale(slotScale, slotScale)

        val x = c.posX.toFloat()
        val y = 0f
        val w = c.bubbleWidth.toFloat()
        val h = NotificationConfig.bubbleHeight(c.fontSize).toFloat()

        // 背景色 + 透明度均由设置项决定；边框随透明度一起淡入淡出。
        bgPaint.color = c.bgColor
        bgPaint.alpha = (c.bgAlpha * fade).toInt().coerceIn(0, 255)
        borderPaint.alpha = (136 * fade).toInt().coerceIn(0, 255)

        // 背景 + 边框
        val rect = RectF(x, y, x + w, y + h)
        canvas.drawRoundRect(rect, 11f, 11f, bgPaint)
        canvas.drawRoundRect(rect, 11f, 11f, borderPaint)
        // 左侧强调色竖条
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = item.accent
            this.alpha = (255 * fade).toInt().coerceIn(0, 255)
        }
        canvas.drawRoundRect(RectF(x, y + 6, x + 5, y + h - 6), 2.5f, 2.5f, accentPaint)

        // 内边距收紧，文字尽量铺满气泡宽度。
        val pad = NotificationConfig.PAD
        val left = x + pad + 3f
        val right = x + w - pad
        val baseSize = c.fontSize.toFloat()
        val appSize = baseSize * NotificationConfig.APP_SCALE
        val titleSize = baseSize * NotificationConfig.TITLE_SCALE
        val bodySize = baseSize * NotificationConfig.BODY_SCALE
        appPaint.textSize = appSize
        appPaint.color = item.accent
        appPaint.alpha = (255 * fade).toInt().coerceIn(0, 255)
        titlePaint.textSize = titleSize
        titlePaint.color = c.textColor
        titlePaint.alpha = (255 * fade).toInt().coerceIn(0, 255)
        textPaint.textSize = bodySize
        textPaint.color = c.textColor
        textPaint.alpha = (225 * fade).toInt().coerceIn(0, 255)

        // 三行基线按字号紧排，与 bubbleHeight() 的计算一致。
        val appBaseline = y + pad + appSize * 0.85f
        val titleBaseline = appBaseline + titleSize * 0.92f
        val textBaseline = titleBaseline + bodySize * 0.98f
        // 应用名 + 标题
        canvas.drawText(clip(item.appName, appPaint, right - left), left, appBaseline, appPaint)
        canvas.drawText(clip(item.title, titlePaint, right - left), left, titleBaseline, titlePaint)

        // 正文：超出宽度则水平滚动（marquee）
        val body = item.text.ifBlank { "（通知内容不可见）" }
        val avail = right - left
        val textW = textPaint.measureText(body)
        if (textW <= avail) {
            canvas.drawText(body, left, textBaseline, textPaint)
        } else {
            val scrollSpan = textW - avail
            // 滚动速度约 70 像素/秒，首尾各停顿 hold 毫秒。
            val scrollMs = (scrollSpan / 70f * 1000f).toLong()
            val hold = 900L
            val cycle = scrollMs + hold * 2
            val t = age % cycle
            val scroll = when {
                t < hold -> 0f
                t > cycle - hold -> scrollSpan
                else -> ((t - hold) / (cycle - 2 * hold).toFloat() * scrollSpan).coerceIn(0f, scrollSpan)
            }
            canvas.save()
            canvas.clipRect(left, textBaseline - bodySize, right, textBaseline + bodySize * 0.35f)
            canvas.translate(left - scroll, textBaseline)
            canvas.drawText(body, 0f, 0f, textPaint)
            canvas.restore()
        }
        canvas.restore()
    }

    /** 按可用宽度截断文本并加省略号，避免绘制越界。 */
    private fun clip(text: String, paint: Paint, maxW: Float): String {
        if (paint.measureText(text) <= maxW) return text
        var s = text
        while (s.isNotEmpty() && paint.measureText("$s…") > maxW) s = s.dropLast(1)
        return "$s…"
    }
}
