package com.example.carwithin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

internal enum class InstrumentModel(val title: String, val profile: StreamProfile) {
    NINEBOT_FIVE("九号 5 寸", StreamProfile.defaults()),
    NINEBOT_SEVEN("九号 7 寸（实验）", StreamProfile.sevenInch()),
    TAILING("台铃 4.3 寸", StreamProfile.tailing43()),
    ZEEHO("极核 6.2 寸", StreamProfile.zeeho62()),
    NINEBOT_JPEG("九号 4.3 寸（实验）", StreamProfile.jpeg43()),
    CFMOTO_CLC("春风450CLC 3.5寸(圆屏)", StreamProfile.cfmoto35());

    fun matches(name: String?) = when (this) {
        NINEBOT_SEVEN -> name?.matches(Regex("DIRECT-[A-Za-z0-9]{8}")) == true
        TAILING -> DeviceCatalog.tailingCandidate(name)
        ZEEHO -> DeviceCatalog.zeehoCandidate(name)
        CFMOTO_CLC -> DeviceCatalog.cfmotoCandidate(name)
        else -> DeviceCatalog.ninebotCandidate(name)
    }
}

/** The decoder owns its input bitmap. Copy once only for an active instrument output. */
internal class VideoPreview {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var bitmap: Bitmap? = null
    private var serial = 0L
    // Car+ 画面四边边距（输出坐标像素）。改动时递增 serial 触发重绘。
    @Volatile private var marginL = 0; @Volatile private var marginT = 0
    @Volatile private var marginR = 0; @Volatile private var marginB = 0

    @Synchronized
    fun setMargins(l: Int, t: Int, r: Int, b: Int) {
        marginL = l; marginT = t; marginR = r; marginB = b; serial++
    }
    fun invalidateMargins() { synchronized(this) { serial++ } }

    @Synchronized
    fun update(frame: Bitmap) {
        val previous = bitmap
        val target = if (previous?.width == frame.width && previous.height == frame.height) {
            previous
        } else {
            previous?.recycle()
            Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888).also { bitmap = it }
        }
        Canvas(target).drawBitmap(frame, 0f, 0f, paint)
        serial++
    }

    @Synchronized
    fun clear() {
        bitmap?.recycle()
        bitmap = null
        serial++
    }

    fun source(profile: StreamProfile): MirrorSession.FrameSource = object : MirrorSession.FrameSource {
        private var drawn = -1L
        private var fresh = false
        private var updates = 0L
        private val area = RectF()
        private val src = android.graphics.Rect()

        override fun draw(canvas: Canvas, paint: Paint, frame: Int): Boolean = synchronized(this@VideoPreview) {
            val picture = bitmap ?: return@synchronized false
            if (drawn != serial) {
                val ml = marginL.toFloat(); val mt = marginT.toFloat()
                val mr = marginR.toFloat(); val mb = marginB.toFloat()
                canvas.drawColor(Color.BLACK)
                if (profile.transport() == StreamProfile.Transport.CFMOTO_TCP) {
                    // 春风圆屏：仪表在圆屏中央的矩形窗口显示投屏内容，四周是原生 UI。
                    // 画布整幅送给仪表；四边边距从画布边缘往内缩，Car+ 画面等比居中裁切
                    // 填满内缩后的矩形（不留黑边、不变形），画布其余部分填黑以避开原生 UI。
                    val w = canvas.width.toFloat()
                    val h = canvas.height.toFloat()
                    val dstL = ml
                    val dstT = mt
                    val dstR = (w - mr).coerceAtLeast(dstL + 1f)
                    val dstB = (h - mb).coerceAtLeast(dstT + 1f)
                    val dstW = dstR - dstL
                    val dstH = dstB - dstT
                    val pw = picture.width
                    val ph = picture.height
                    val pAspect = pw.toFloat() / ph
                    val dAspect = dstW / dstH
                    if (pAspect > dAspect) {
                        // 画面更宽：居中裁切左右
                        val sh = ph
                        val sw = (ph * dAspect).toInt().coerceAtLeast(1)
                        val sx = (pw - sw) / 2
                        src.set(sx, 0, sx + sw, sh)
                    } else {
                        // 画面更高：居中裁切上下
                        val sw = pw
                        val sh = (pw / dAspect).toInt().coerceAtLeast(1)
                        val sy = (ph - sh) / 2
                        src.set(0, sy, sw, sy + sh)
                    }
                    area.set(dstL, dstT, dstR, dstB)
                    canvas.drawBitmap(picture, src, area, this@VideoPreview.paint)
                } else {
                    // 其他机型保持 FIT：完整显示画面。
                    val bounds = profile.rect(picture.width, picture.height)
                    val left = bounds[0] + ml
                    val top = bounds[1] + mt
                    val right = (bounds[2] - mr).coerceAtLeast(left + 1f)
                    val bottom = (bounds[3] - mb).coerceAtLeast(top + 1f)
                    area.set(left, top, right, bottom)
                    canvas.drawBitmap(picture, null, area, this@VideoPreview.paint)
                }
                drawn = serial
                fresh = true
                updates++
            }
            true
        }

        override fun hasFreshFrame(): Boolean = synchronized(this@VideoPreview) {
            bitmap != null && (drawn != serial || fresh)
        }
        override fun freshFrame() = fresh
        override fun freshFrames() = updates
        override fun submitted() { fresh = false }
    }
}

internal class InstrumentOutput(
    context: Context,
    route: P2pController.Route,
    profile: StreamProfile,
    preview: VideoPreview?,
    onStatus: (String) -> Unit,
    onLog: (String) -> Unit,
    onFinished: () -> Unit,
) {
    private val session = MirrorSession(context, route, null, false, profile, preview?.source(profile), object : MirrorSession.Listener {
        override fun log(message: String) {
            if (!message.startsWith("FPS：") && !message.startsWith("手机耗时") &&
                !message.startsWith("新来源帧") && !message.startsWith("封包/发送") &&
                !message.startsWith("节奏：") && !message.startsWith("RTCP #") &&
                !message.startsWith("KCP待确认")) onLog(message)
        }
        override fun stats(message: String) = onStatus(message)
        override fun finished() = onFinished()
    })

    fun run() = session.run()
    fun stop() = session.stop()

    companion object {
        const val WIDTH = 848
        const val HEIGHT = 480
        const val FPS = 20
    }
}
