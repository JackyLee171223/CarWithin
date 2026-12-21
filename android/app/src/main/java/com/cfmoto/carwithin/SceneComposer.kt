package com.cfmoto.carwithin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * 影棚场景合成：一比一复刻 Scriptable「CFMOTO · Atelier」的 sceneImage()。
 * 把「影棚渐变背景 + 立体石雕 CFMOTO 字（含倒影）+ 车身镜面倒影 + 冷色柔光 + 轮胎接地阴影 + 车」
 * 合成到一张 PNG 缓存，作为小组件背景；文字层由 RemoteViews 叠加。
 * 场景只和「车图 + 尺寸」有关，与车况数据无关，故按 (tag, 车图时间戳) 缓存。
 */
object SceneComposer {

    // ---- 调色板（源码 P / sceneImage 常量）----
    object Palette {
        const val INK = 0xFFF4F1EA.toInt()      // 暖白
        const val GOLD = 0xFFD6B26E.toInt()     // 香槟金
        const val WARN = 0xFFFF6A55.toInt()     // 低油量/异常
        const val OK = 0xFF63D6A2.toInt()       // 在线
        const val INK2 = 0x8CF4F1EA.toInt()     // 55%
        const val INK3 = 0x52F4F1EA.toInt()     // 32%
        const val LINE = 0x17FFFFFF.toInt()     // 9%
        const val TILE = 0x0BFFFFFF.toInt()     // 4.5%
    }

    // 场景渲染构建号：每次修改本文件的绘制逻辑（字层/构图/倒影/配色）都必须 +1，
    // 否则覆盖安装后旧缓存 PNG 会被直接复用，新代码根本不生效——这是此前
    // 「改了扁平字/浅色构图却看不到」的根因。混入场景缓存 key 强制失效。
    private const val SCENE_BUILD = 8

    private val TOP = intArrayOf(17, 18, 22)
    private val HOR = intArrayOf(52, 57, 66)
    private val BOT = intArrayOf(10, 10, 13)

    // 浅色影棚（对齐官方 App backgroundPic：顶部浅灰 → 底部近白）
    private val LTOP = intArrayOf(232, 233, 236)
    private val LHOR = intArrayOf(243, 244, 247)
    private val LBOT = intArrayOf(249, 249, 251)

    /** 车图不透明部分边界 + 前后轮接地点（比例，0~1）。 */
    data class Box(
        val l: Float, val t: Float, val r: Float, val b: Float,
        val clx: Float, val cly: Float, val crx: Float, val cry: Float,
    )

    /** 场景参数（单位 pt，基于 338pt 宽；见源码 buildMedium/buildLarge）。 */
    data class Spec(
        val w: Int, val h: Int,
        val fy: Float, val hor: Float,
        val cx: Float, val bikeH: Float, val bikeMaxW: Float,
        val refl: Float,
        val hzX: Float, val hzY: Float, val hzRx: Float, val hzRy: Float,
        val markCx: Float, val markBase: Float, val markW: Float,
    )

    private fun spec(tag: String): Spec = when (tag) {
        "large" -> {
            // buildLarge：WS=338×354。桌面 4×4 插件专用，保持原构图不动。
            Spec(338, 354,
                fy = 170f, hor = 139.6f,
                cx = 169f, bikeH = 122f, bikeMaxW = 214f,
                refl = 0.80f,
                hzX = 169f, hzY = 104f, hzRx = 185.9f, hzRy = 80f,
                markCx = 169f, markBase = 172f, markW = 300f)
        }
        "card" -> {
            // 主页大卡片专用：与桌面 4×4 同款构图，但容器更宽更高。
            // 车整体缩小 ~13% 并上移，避免主页上车显得比桌面大一圈、把下方控件推远；
            // 石雕字脚随接地点一起上移，保持「车在字前、字作背景」的层次关系。
            Spec(338, 354,
                fy = 150f, hor = 132f,
                cx = 169f, bikeH = 102f, bikeMaxW = 180f,
                refl = 0.66f,
                hzX = 169f, hzY = 88f, hzRx = 185.9f, hzRy = 76f,
                markCx = 169f, markBase = 152f, markW = 300f)
        }
        else -> {
            // buildMedium：4×2 插件，车在右侧、续航在左下，字在车后偏下
            Spec(338, 158,
                fy = 103f, hor = 75.4f,
                cx = 248.4f, bikeH = 96f, bikeMaxW = 152f,
                refl = 0.85f,
                hzX = 248.4f, hzY = 54f, hzRx = 142f, hzRy = 56f,
                markCx = 233f, markBase = 92f, markW = 190f)
        }
    }

    // ------------------------------------------------------------------
    // 车身边界：读缩放图 alpha（Android 直接读像素，比 Scriptable 解 PNG 简单）
    // ------------------------------------------------------------------
    fun bikeBBox(img: Bitmap): Box {
        val sw = 200
        val sh = max(8, round(200f * img.height / img.width).toInt())
        val small = Bitmap.createScaledBitmap(img, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        var x0 = sw; var y0 = sh; var x1 = -1; var y1 = -1
        val colBottom = IntArray(sw) { -1 }
        for (y in 0 until sh) for (x in 0 until sw) {
            if (((px[y * sw + x] ushr 24) and 0xFF) > 150) {
                if (x < x0) x0 = x
                if (x > x1) x1 = x
                if (y < y0) y0 = y
                if (y > y1) y1 = y
                colBottom[x] = y
            }
        }
        if (x1 < 0 || (x1 - x0) <= sw * 0.2 || (y1 - y0) <= sh * 0.2) {
            return Box(0.04f, 0.12f, 0.96f, 0.86f, 0.24f, 0.86f, 0.76f, 0.86f)
        }
        fun pick(from: Int, to: Int): Pair<Float, Float> {
            var best = -1
            for (x in from..to) if (colBottom[x] > best) best = colBottom[x]
            var sx = 0; var n = 0
            for (x in from..to) if (colBottom[x] >= best - 1) { sx += x; n++ }
            return Pair((sx / n.toFloat() + 0.5f) / sw, (best + 1).toFloat() / sh)
        }
        val mid = (x0 + x1) / 2f
        val cl = pick(x0, floor(mid).toInt())
        val cr = pick(ceil(mid).toInt(), x1)
        return Box(x0 / sw.toFloat(), y0 / sh.toFloat(), (x1 + 1) / sw.toFloat(), (y1 + 1) / sh.toFloat(),
            cl.first, cl.second, cr.first, cr.second)
    }

    // ------------------------------------------------------------------
    // 石雕字（源码 logoLayer）：一比一复刻 Scriptable 原版 7A 的「斜体薄浮雕深蓝灰字」。
    // 原版特征（放大逐像素确认）：向右倾斜的斜体、实心笔画（非镂空）、
    // 顶面一道窄亮边 + 右下很薄的暗面、正面深蓝灰实心、字高接近车高、横向铺满卡片。
    // 厚度极薄（字高约 6%），亮边朝上——此前正体/右下厚挤出/镂空都和原版差太多。
    // ------------------------------------------------------------------
    private fun logoLayer(light: Boolean): Bitmap {
        val sz = 300
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC) // 斜体
        paint.textSize = sz.toFloat()
        paint.textAlign = Paint.Align.CENTER
        paint.style = Paint.Style.FILL
        val word = "CFMOTO"
        val dep = (sz * 0.06f).toInt().coerceAtLeast(1) // 极薄挤出：字高 6%
        val tw = paint.measureText(word)
        val lw = (tw + dep * 1.2f + sz * 0.08f).toInt().coerceAtLeast(1)
        val lh = (sz * 1.30f).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val base = lh * 0.74f
        // 右下薄暗面
        for (i in dep downTo 1) {
            val fr = i / dep.toFloat()
            val v = (30 + (1 - fr) * 13).toInt()
            paint.color = rgb(v, v + 6, v + 14)
            c.drawText(word, lw / 2f + i * 0.8f, base + i * 0.25f, paint)
        }
        // 顶面窄亮边（朝上偏移）
        for (i in dep downTo 1) {
            val fr = i / dep.toFloat()
            val v = (66 + (1 - fr) * 34).toInt()
            paint.color = rgb(v, v + 8, v + 18)
            c.drawText(word, lw / 2f - i * 0.15f, base - i * 0.55f, paint)
        }
        // 正面深蓝灰实心（原版色 #3A4454），浅色分支保留但主链路已固定深色
        paint.color = if (light) Color.parseColor("#9AA3B0") else Color.parseColor("#3A4454")
        c.drawText(word, lw / 2f, base, paint)
        return bmp
    }

    // ------------------------------------------------------------------
    // 场景合成（源码 sceneImage）
    // ------------------------------------------------------------------
    private fun compose(W: Int, H: Int, s: Spec, img: Bitmap, box: Box, k: Int, light: Boolean): Bitmap {
        val PW = W * k
        val PH = H * k
        val u = k / 2f
        val bmp = Bitmap.createBitmap(PW, PH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val fyp = s.fy * k
        val horp = s.hor * k

        // 背景色查找：墙顶暗 → 地平线亮 → 地面暗（浅色用官方浅灰渐变）
        val cTop = if (light) LTOP else TOP
        val cHor = if (light) LHOR else HOR
        val cBot = if (light) LBOT else BOT
        fun lerpA(a: IntArray, b: IntArray, t: Float) = IntArray(3) { (a[it] + (b[it] - a[it]) * t).roundToInt() }
        fun bgAt(y: Int): Int {
            val yy = (y / 4) * 4
            val col = if (yy < horp) lerpA(cTop, cHor, (yy / max(1f, horp)).toFloat().pow(1.7f))
            else lerpA(cHor, cBot, ((yy - horp) / max(1f, (PH - horp).toFloat())).toFloat().pow(1.15f))
            return Color.rgb(col[0], col[1], col[2])
        }
        // 影棚逐行渐变
        var y = 0
        while (y < PH) {
            paint.color = bgAt(y)
            paint.style = Paint.Style.FILL
            c.drawRect(0f, y.toFloat(), PW.toFloat(), min(y + 4, PH).toFloat(), paint)
            y += 4
        }

        // 细条扫描参数（倒影渐隐遮罩用）
        val slN = round(1.5f * u).toInt().coerceAtLeast(1)
        val slF = round(2.5f * u).toInt().coerceAtLeast(1)

        // 水印字：深浅两版同款扁平斜体字、同位置同大小，只有颜色不同。
        // 立在车后，缩放到 mark.w，脚在 mark.base（一比一复刻原版构图）。
        val L = logoLayer(light)
        val sW = (s.markW * k) / L.width
        val w = L.width * sW
        val h = L.height * sW
        val baseY = round(s.markBase * k)
        val left = s.markCx * k - w / 2f
        val top = baseY - h
        paint.colorFilter = null
        c.drawBitmap(L, null, RectF(left, top, left + w, top + h), paint)

        if (!light) {
            // 深色：扁平字淡倒影（低对比，避免横纹污染字本）
            val Ll = h * 0.85f
            c.save()
            c.clipRect(left, baseY + 1f, left + w, min(baseY + 1 + Ll, PH.toFloat()))
            c.translate(0f, 2f * baseY + 1f)
            c.scale(1f, -1f)
            c.drawBitmap(L, null, RectF(left, top, left + w, top + h), paint)
            c.restore()
            var d = 0f
            while (d < Ll) {
                val sl = (if (d < Ll * 0.4f) slN else slF).toFloat()
                val ra = 0.20 * (1 - d / Ll).toDouble().pow(1.3)
                paint.color = withAlpha(bgAt((baseY + 1 + d).roundToInt()), 1 - ra.toFloat())
                c.drawRect(left - 6 * u, baseY + 1 + d, left + w + 6 * u, baseY + 1 + d + sl, paint)
                d += sl
            }
            // 字接地阴影
            softEllipse(c, left + w / 2f, baseY + 2 * u, w * 1.04f, 12 * u, 0.42f, 8)
        }
        // 浅色：无倒影无阴影，与官方浅色 App 一致（车下只保留一条极淡接地阴影）

        // 车：按 bbox 缩放，使最低接地点落在 fy
        val bwF = box.r - box.l
        val bhF = box.b - box.t
        val aspect = (bwF * img.width) / (bhF * img.height)
        var dh = s.bikeH * k
        var dw = dh * aspect
        if (dw > s.bikeMaxW * k) { dw = s.bikeMaxW * k; dh = dw / aspect }
        val cx = s.cx * k
        val dx = cx - dw / 2f
        val scW = dw / bwF
        val scH = dh / bhF
        val fullX = dx - box.l * scW
        val fullY = fyp - dh - box.t * scH
        val xf = fullX + box.clx * scW; val yf = fullY + box.cly * scH
        val xr = fullX + box.crx * scW; val yr = fullY + box.cry * scH

        // 关键：把车图真实缩放到 (scW, scH) 再绘制。
        // 旧代码直接画原图（900px），坐标却按缩放后算，导致高清图被放大裁切。
        // 缩放后整图尺寸 = (scW, scH)，与 fullX/fullY 坐标体系完全一致。
        val carW = max(1, round(scW).toInt())
        val carH = max(1, round(scH).toInt())
        val scaledCar = if (carW != img.width || carH != img.height)
            Bitmap.createScaledBitmap(img, carW, carH, true) else img

        fun groundAt(x: Float): Float {
            if (kotlin.math.abs(xr - xf) < 1) return max(yf, yr)
            val t = ((x - xf) / (xr - xf)).coerceIn(0f, 1f)
            return yf + (yr - yf) * t
        }

        val carPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (!light) {
            // 车身倒影：分带镜像，每带以该处接地高度为镜面，越往下越淡
            val M = dw * 0.15f
            val x0 = dx - M
            val span = dw + 2 * M
            val NB = max(8, ceil(span / (10 * u)).toInt())
            val Lr = min(dh * (if (s.refl > 0) s.refl else 0.9f), PH - min(yf, yr) - 3)
            for (b in 0 until NB) {
                val e0 = round(x0 + b * span / NB).toInt()
                val e1 = round(x0 + (b + 1) * span / NB).toInt()
                val bw = e1 - e0
                if (bw <= 0) continue
                val g = groundAt((e0 + e1) / 2f)
                carPaint.colorFilter = null
                c.save()
                c.clipRect(e0.toFloat(), g + 1f, e1.toFloat(), min(g + 1 + Lr, PH.toFloat()))
                c.translate(0f, 2f * g + 1f)
                c.scale(1f, -1f)
                c.drawBitmap(scaledCar, fullX, fullY, carPaint)
                c.restore()
                var dd = 0f
                while (dd < Lr) {
                    val sl = (if (dd < Lr * 0.4f) slN else slF).toFloat()
                    val yy = g + 1 + dd
                    val ra = 0.58 * (1 - dd / Lr).toDouble().pow(1.1)
                    paint.color = withAlpha(bgAt(yy.roundToInt()), 1 - ra.toFloat())
                    c.drawRect(e0.toFloat(), yy, e1.toFloat(), yy + sl, paint)
                    dd += sl
                }
            }

            // 冷色柔光（放在倒影之后、车之前；压低强度避免冲淡车身清晰度）
            for (i in 0 until 20) {
                val f = i / 20f
                val rx = s.hzRx * k * (1 - 0.92f * f)
                val ry = s.hzRy * k * (1 - 0.92f * f)
                paint.color = Color.argb(((0.0032 + 0.0022 * f) * 255).roundToInt(), 0xA9, 0xC2, 0xC8)
                c.drawOval(s.hzX * k - rx, s.hzY * k - ry, s.hzX * k + rx, s.hzY * k + ry, paint)
            }

            // 深色轮胎接地阴影：加深、贴地，消除悬空感
            softEllipse(c, (xf + xr) / 2f, (yf + yr) / 2f + 2 * u, dw * 0.94f, 22 * u, 0.34f, 8)
            for (i in 0..8) {
                val t = i / 8f
                softEllipse(c, xf + (xr - xf) * t, yf + (yr - yf) * t, dw * 0.28f, 8 * u, 0.26f, 4)
            }
            softEllipse(c, xf, yf, dw * 0.38f, 13 * u, 0.88f, 8)
            softEllipse(c, xr, yr, dw * 0.30f, 11 * u, 0.82f, 8)
        } else {
            // 浅色：官方图只保留一条很淡的接地阴影，不悬空也不做镜面倒影
            softEllipse(c, (xf + xr) / 2f, (yf + yr) / 2f + 1 * u, dw * 0.86f, 9 * u, 0.16f, 6)
        }

        // 车本体
        carPaint.colorFilter = null
        c.drawBitmap(scaledCar, fullX, fullY, carPaint)
        return bmp
    }

    private fun softEllipse(c: Canvas, cx: Float, cy: Float, w: Float, h: Float, total: Float, layers: Int) {
        val a = 1 - (1 - total).toDouble().pow(1.0 / layers)
        val p = Paint()
        for (i in 0 until layers) {
            val f = i / layers.toFloat()
            val ww = w * (1 - 0.62f * f)
            val hh = h * (1 - 0.62f * f)
            p.color = Color.argb((a * 255).roundToInt(), 0, 0, 0)
            c.drawOval(cx - ww / 2f, cy - hh / 2f, cx + ww / 2f, cy + hh / 2f, p)
        }
    }

    private fun rgb(r: Int, g: Int, b: Int) = Color.rgb(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha * 255).roundToInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    /**
     * 转成适合 RemoteViews 跨进程传递的安全 Bitmap。
     * 要点：保持 ARGB_8888（RGB_565 在部分 ROM 的 RemoteViews 渲染会失败）；
     * 最长边从 300 提到 480px——300px 铺到 4×4 插件（约 430 物理像素）会明显发糊，
     * 480px 单张仍 <1MB，兼顾清晰度与 Binder 事务安全；
     * 再 copy 成 immutable（RemoteViews 序列化不可变 Bitmap 在部分 launcher 上更稳）。
     */
    fun toWidgetBitmap(src: Bitmap): Bitmap {
        val maxSide = 480
        val scale = min(1f, maxSide.toFloat() / max(src.width, src.height))
        val w = max(1, (src.width * scale).toInt())
        val h = max(1, (src.height * scale).toInt())
        val scaled = if (w != src.width || h != src.height)
            Bitmap.createScaledBitmap(src, w, h, true) else src
        return scaled.copy(Bitmap.Config.ARGB_8888, false)
    }

    /** 生成/读取缓存的场景图。tag = "medium" / "large"。
     *  stampOverride 由调用方传入（官方图 URL + 资源版本），覆盖安装/换账号后立即失效。
     *  light=true 生成官方 App 风格浅色场景（浅灰渐变 + 450 CLC 字），与深色场景分开缓存。 */
    fun getScene(context: Context, tag: String, car: Bitmap?, stampOverride: Long? = null, light: Boolean = false): Bitmap? {
        if (car == null) return null
        val carFile = File(context.filesDir, "car_thumb.jpg")
        val stamp = stampOverride ?: (if (carFile.exists()) carFile.lastModified() else 0L)
        val key = "scene_b${SCENE_BUILD}_${tag}${if (light) "_light" else ""}_${stamp}"
        val f = File(context.filesDir, "$key.png")
        if (f.exists()) {
            try { BitmapFactory.decodeFile(f.absolutePath)?.let { return it } } catch (_: Exception) {}
        }
        val s = spec(tag)
        val k = 2
        val box = bikeBBox(car)
        val bmp = compose(s.w, s.h, s, car, box, k, light)
        try {
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 92, it) }
            // 清理同 tag/主题的旧场景
            val prefix = "scene_b${SCENE_BUILD}_${tag}${if (light) "_light" else ""}_"
            context.filesDir.listFiles { _, n -> n.startsWith(prefix) && n != f.name }
                ?.forEach { it.delete() }
        } catch (_: Exception) {}
        return bmp
    }
}
