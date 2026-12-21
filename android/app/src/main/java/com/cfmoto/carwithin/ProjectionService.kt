package com.cfmoto.carwithin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.ComponentName
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.net.wifi.p2p.WifiP2pDevice
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import com.cfmoto.carwithin.vendor.carlife.CarLifeLink
import com.cfmoto.carwithin.vendor.CarPlusLauncher
import com.cfmoto.carwithin.vendor.VendorDetector
import com.cfmoto.carwithin.vendor.media.H264Decoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** 帧率选项：按 5 递增到 60。 */
internal val FpsOptions = listOf(5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60)
/** 推流码率选项（bps）：低端手机可选更低码率换取稳定。 */
internal val BitrateOptions = listOf(1_000_000, 1_500_000, 2_000_000, 2_500_000, 3_000_000, 4_000_000, 5_000_000)
internal fun bitrateLabel(bps: Int) = "%.1f Mbps".format(bps / 1_000_000f)

internal data class ProjectionState(
    val source: String = "CarLife 未连接",
    val connection: String = "仪表未连接",
    val output: String = "投屏未开始",
    val peers: List<WifiP2pDevice> = emptyList(),
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val carLifeRunning: Boolean = false,
    val width: Int = InstrumentOutput.WIDTH,
    val height: Int = InstrumentOutput.HEIGHT,
    val outputRunning: Boolean = false,
    val testPattern: Boolean = false,
    val fps: Int = 20,
    val bitrate: Int = 2_500_000,
    val model: InstrumentModel = InstrumentModel.CFMOTO_CLC,
    // 车联档位：由机型自动检测得出，用户也可手动覆盖（-1 表示自动）。
    val vendorMode: Int = VendorDetector.MODE_OPLUS,
    val vendorName: String = VendorDetector.name(VendorDetector.MODE_OPLUS),
    val vendorAuto: Boolean = true,
    val logs: List<String> = emptyList(),
    // 日志功能开关：关闭后不收集日志、设置页不显示日志项（关于页连点 logo 3 次可重开）。
    val logsEnabled: Boolean = true,
    // Car+ 画面四边边距（输出坐标像素），用于春风圆屏等需要往里缩画面的场景。
    val marginLeft: Int = 0,
    val marginTop: Int = 0,
    val marginRight: Int = 0,
    val marginBottom: Int = 0,
    // Car+ 画面缩放（50–200，100=恰好填满边距安全区）。
    val zoom: Int = 100,
    // Car+ 画面位移（-100–100，正值=画面往右/往下移动）。
    val offsetX: Int = 0,
    val offsetY: Int = 0,
    // 自动连接：开启后 App 启动自动开 CarLife、扫描并连接仪表（60 秒窗口）。
    val autoConnect: Boolean = false,
    // 通知气泡投屏配置。
    val notificationEnabled: Boolean = false,
    val notificationAuthorized: Boolean = false,
    val notificationFontSize: Int = 26,
    val notificationTextColor: Int = 0xFFFFFFFF.toInt(),
    val notificationBgColor: Int = 0xFF141824.toInt(),
    val notificationBgAlpha: Int = 230,
    val notificationWidth: Int = 470,
    val notificationX: Int = 24,
    val notificationY: Int = 56,
    val notificationDuration: Int = 6,
    val notificationWhitelist: Set<String> = emptySet(),
    val notificationStackEnabled: Boolean = false,
    val notificationStackCount: Int = 3,
    val notificationVisibleSlots: Int = 3,
    val notificationScreenPreview: Boolean = false,
    val notificationListenerStatus: String = "未连接",
)

class ProjectionService : Service() {
    internal inner class LocalBinder : Binder() {
        val service get() = this@ProjectionService
    }

    private val main = Handler(Looper.getMainLooper())
    private val receiver = Executors.newSingleThreadExecutor()
    private val sender = Executors.newSingleThreadExecutor()
    private val mutableState = MutableStateFlow(ProjectionState())
    internal val state = mutableState.asStateFlow()
    private val preview = VideoPreview()
    private var previewSurface: Surface? = null
    // 边距调节页是否可见：只有它可见或正在投屏时才需要软解，主页纯硬解省 CPU。
    @Volatile private var marginsPageVisible = false
    private lateinit var p2p: P2pController
    private var route: P2pController.Route? = null
    private var source: CarLifeSession? = null
    private var output: InstrumentOutput? = null
    private var foreground = false
    private var autoOutput = false
    // 投屏会话异常中断后的自动重连：退避 2/4/8/15 秒，成功稳定运行后清零。
    private var reconnectAttempts = 0
    private var reconnectRunnable: Runnable? = null
    private var sessionGeneration = 0L
    private var sessionStartedAt = 0L
    // 仅 CarLife 自动投屏会话允许断线重连；测试图、用户主动停止均不重连。
    private var reconnectEnabled = false
    private val settings by lazy { getSharedPreferences("projection", MODE_PRIVATE) }
    // 自动连接：本次冷启动是否已触发、1 分钟省电窗口是否已过期。
    private var autoStartDone = false
    private var autoConnectDeadline = 0L
    private val autoConnectTimeout = Runnable {
        if (SystemClock.elapsedRealtime() >= autoConnectDeadline && autoConnectDeadline > 0) {
            record("自动连接：1 分钟未连上仪表，已停止自动尝试（省电）")
        }
    }

    override fun onCreate() {
        super.onCreate()

        // 通知气泡：从独立 SharedPreferences 读入，供投屏帧管线与设置页共用。
        NotificationBubble.init(this)
        syncNotificationState()

        val savedModel = InstrumentModel.entries.find { it.name == settings.getString("model", null) }
        val savedMargins = intArrayOf(
            settings.getInt("margin_l", 0), settings.getInt("margin_t", 0),
            settings.getInt("margin_r", 0), settings.getInt("margin_b", 0))
        val savedZoom = settings.getInt("zoom", 100).takeIf { it in 50..200 } ?: 100
        val savedOffsetX = settings.getInt("offset_x", 0).takeIf { it in -100..100 } ?: 0
        val savedOffsetY = settings.getInt("offset_y", 0).takeIf { it in -100..100 } ?: 0
        mutableState.update {
            it.copy(fps = settings.getInt("fps", 20).takeIf { fps -> fps in FpsOptions } ?: 20,
                bitrate = settings.getInt("bitrate", 2_500_000).takeIf { it in BitrateOptions } ?: 2_500_000,
                model = savedModel ?: it.model,
                marginLeft = savedMargins[0],
                marginTop = savedMargins[1],
                marginRight = savedMargins[2],
                marginBottom = savedMargins[3],
                zoom = savedZoom,
                offsetX = savedOffsetX,
                offsetY = savedOffsetY,
                autoConnect = settings.getBoolean("auto_connect", false),
                logsEnabled = settings.getBoolean("logs_enabled", true))
        }
        // 边距、缩放与位移必须同时写入预览渲染器，否则投送画面里的值恒为默认（旧版 bug）。
        preview.setMargins(savedMargins[0], savedMargins[1], savedMargins[2], savedMargins[3])
        preview.setZoom(savedZoom)
        preview.setOffset(savedOffsetX, savedOffsetY)

        // 机型自动检测：读取用户手动覆盖档位，否则按 Build.MANUFACTURER / BRAND 猜一家。
        // -1 = 自动；>=0 = 用户手动选的档位。识别不了默认 OPPO（历史行为）。
        val detected = VendorDetector.detect(Build.MANUFACTURER, Build.BRAND)
                ?: VendorDetector.MODE_OPLUS
        val savedMode = settings.getInt("vendor_mode", -1)
        val autoMode = savedMode < 0
        val effectiveMode = if (autoMode) detected else savedMode
        mutableState.update {
            it.copy(vendorMode = effectiveMode, vendorName = VendorDetector.name(effectiveMode),
                vendorAuto = autoMode)
        }
        // 车联拉起日志汇入本应用日志缓冲，便于「一键复制日志」排查。
        CarPlusLauncher.setSink { message -> record(message) }
        record("车联档位：" + (if (autoMode) "自动检测 → " else "手动 → ") + VendorDetector.name(effectiveMode)
                + "（" + Build.MANUFACTURER + " / " + Build.BRAND + "）" + CarPlusLauncher.describe(this))
        p2p = P2pController(this, object : P2pController.Listener {
            override fun log(message: String) = record(message)
            override fun peers(peers: List<WifiP2pDevice>) {
                mutableState.update { it.copy(peers = peers) }
                maybeAutoConnect(peers)
            }
            override fun route(next: P2pController.Route?) {
                if (next != route) {
                    stopOutput()
                    if (next == null) { cancelReconnect(); reconnectAttempts = 0 }
                }
                route = next
                mutableState.update { it.copy(
                    connected = next != null,
                    connecting = false,
                    connection = next?.let { "已连接 " + it.target().name() } ?: it.connection,
                    output = if (next == null && autoOutput) "等待连接仪表" else it.output,
                ) }
                if (next != null) {
                    val key = state.value.model.name
                    settings.edit().putString("target_name_" + key, next.target().name())
                        .putString("target_mac_" + key, next.target().mac()).apply()
                    if (autoOutput) startOutput()
                }
            }
            override fun connectionStatus(message: String, connecting: Boolean) {
                mutableState.update { it.copy(connection = message, connecting = connecting) }
            }
        })
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "投屏会话", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onBind(intent: Intent): IBinder = LocalBinder()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopOutput()
            stopCarLife()
        }
        return START_NOT_STICKY
    }

    internal fun scan() = p2p.scan()

    private fun hasNearbyPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES
        else Manifest.permission.ACCESS_FINE_LOCATION
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    /** 设置自动连接开关（持久化）。开启时若当前空闲，立即启动一次自动流程。 */
    internal fun setAutoConnect(enabled: Boolean) {
        mutableState.update { it.copy(autoConnect = enabled) }
        settings.edit().putBoolean("auto_connect", enabled).apply()
        record("自动连接已" + if (enabled) "开启" else "关闭")
        if (enabled && !state.value.carLifeRunning && route == null && !autoStartDone) {
            maybeAutoStart()
        }
    }

    /** 把 NotificationBubble 的当前配置同步到 UI 状态。 */
    private fun syncNotificationState() {
        val c = NotificationBubble.config
        mutableState.update {
            it.copy(
                notificationEnabled = c.enabled,
                notificationFontSize = c.fontSize,
                notificationTextColor = c.textColor,
                notificationBgColor = c.bgColor,
                notificationBgAlpha = c.bgAlpha,
                notificationWidth = c.bubbleWidth,
                notificationX = c.posX,
                notificationY = c.posY,
                notificationDuration = c.durationSec,
                notificationWhitelist = c.whitelist,
                notificationStackEnabled = c.stackEnabled,
                notificationStackCount = c.stackCount,
                notificationVisibleSlots = NotificationBubble.visibleSlots(),
                notificationScreenPreview = NotificationBubble.screenPreview,
                notificationListenerStatus = NotificationBubble.listenerStatus,
                notificationAuthorized = isNotificationAuthorized(),
            )
        }
    }

    /** 是否已获得系统通知使用权。 */
    internal fun isNotificationAuthorized(): Boolean {
        val enabled = android.provider.Settings.Secure.getString(
            contentResolver, "enabled_notification_listeners"
        ) ?: return false
        // 部分 ROM 存的是短格式（pkg/.Service）而非完整扁平名，做兼容匹配。
        return enabled.split(":").any { entry ->
            entry.startsWith(packageName, ignoreCase = true) &&
                entry.endsWith("NotificationForwardService", ignoreCase = true)
        }
    }

    /** 通知页每次可见时刷新授权状态（用户可能刚从系统设置返回）。 */
    internal fun refreshNotificationAuthorized() {
        syncNotificationState()
        // 覆盖安装 / 系统重启后，通知监听服务的绑定常常不会自动恢复；
        // 主动请求系统重新绑定一次，避免"设置里显示已授权、实际却收不到通知"。
        rebindNotificationListener()
    }

    /** 设置页「重新绑定」按钮：强制请求一次系统绑定，不受 30 秒限频影响。 */
    internal fun forceRebindNotification() {
        rebindNotificationListener(force = true)
    }

    private var lastRebindAt = 0L

    /**
     * 请求系统重新绑定通知监听服务（未授权时系统会自动忽略）。
     * 系统对 requestRebind 有退避/限频，调用过密反而会被判定为滥用而拒绝绑定；
     * 这里 30 秒内最多一次，且监听服务已连上就不再打扰系统。
     */
    private fun rebindNotificationListener(force: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRebindAt < 30_000L) return
        if (!force && NotificationBubble.listenerConnected) return
        lastRebindAt = now
        try {
            android.service.notification.NotificationListenerService.requestRebind(
                ComponentName(this, NotificationForwardService::class.java))
            NotificationBubble.note("已请求系统重新绑定（授权=" + isNotificationAuthorized() + "）")
            record("已请求系统重新绑定通知监听服务")
        } catch (t: Throwable) {
            NotificationBubble.note("通知监听重绑失败：" + (t.message ?: t.javaClass.simpleName))
            record("通知监听重绑失败：" + (t.message ?: t.javaClass.simpleName))
        }
    }

    internal fun setNotificationEnabled(enabled: Boolean) {
        // 气泡是独立叠加在 544×512 编码画布上的一层，坐标只由 X/Y 决定，
        // 与边距/缩放/位移只作用于 CarLife 画面的合成完全无关，这里不做任何位置干预。
        NotificationBubble.update(enabled = enabled)
        if (enabled) rebindNotificationListener()
        syncNotificationState()
        record("通知气泡投屏已" + if (enabled) "开启" else "关闭")
    }

    internal fun setNotificationFont(size: Int, color: Int) {
        NotificationBubble.update(fontSize = size, textColor = color)
        syncNotificationState()
    }

    internal fun setNotificationBg(color: Int, alpha: Int) {
        NotificationBubble.update(bgColor = color, bgAlpha = alpha)
        syncNotificationState()
    }

    internal fun setNotificationLayout(width: Int, x: Int, y: Int, duration: Int) {
        NotificationBubble.update(bubbleWidth = width, posX = x, posY = y, durationSec = duration)
        syncNotificationState()
    }

    internal fun setNotificationWhitelist(pkgs: Set<String>) {
        NotificationBubble.update(whitelist = pkgs)
        syncNotificationState()
        record("通知白名单已更新：${pkgs.size} 个应用")
    }

    /** 堆叠通知：同屏显示 1–5 条同样式气泡，逐行下排；超过条数顶掉最旧一条。 */
    internal fun setNotificationStack(enabled: Boolean, count: Int) {
        NotificationBubble.update(stackEnabled = enabled, stackCount = count)
        syncNotificationState()
        record("堆叠通知已" + (if (enabled) "开启（同屏 ${NotificationBubble.config.stackCount} 条）" else "关闭"))
    }

    /** 发一条测试气泡，验证位置/字号/滚动效果。 */
    internal fun testNotificationBubble() {
        NotificationBubble.postTest()
    }

    /**
     * 诊断：把设置页「实时预览」里的示例消息真实投到仪表投屏帧（常驻、不过期）。
     * 绕过通知监听服务，用来一锤定音区分"绘制链路不通"和"系统没送通知"。
     * 开启后 3 秒 / 10 秒各记一条叠加帧数，导出日志即可确认帧管线确实画了气泡。
     */
    internal fun setNotificationScreenPreview(enabled: Boolean) {
        val before = NotificationBubble.drawCount
        NotificationBubble.screenPreview = enabled
        NotificationBubble.drawCount = 0L
        syncNotificationState()
        record(if (enabled) "预览消息真实投屏已开启（常驻示例气泡，绕过通知监听）"
               else "预览消息真实投屏已关闭（累计叠加 " + before + " 帧）")
        if (enabled) {
            main.postDelayed({
                record("气泡投屏诊断：3 秒内已叠加 " + NotificationBubble.drawCount + " 帧"
                    + if (NotificationBubble.drawCount > 0) "（绘制链路正常）" else "（帧管线未绘制，检查投屏是否在运行）")
            }, 3000L)
            main.postDelayed({
                record("气泡投屏诊断：10 秒内已叠加 " + NotificationBubble.drawCount + " 帧")
            }, 10000L)
        }
    }

    /**
     * 冷启动自动连接入口：由 MainActivity 在服务绑定后调用一次。
     * 开启开关时自动拉起本机 CarLife + 厂商车联 App、扫描仪表，并开启 1 分钟省电窗口。
     */
    internal fun maybeAutoStart() {
        if (!state.value.autoConnect || autoStartDone) return
        autoStartDone = true
        autoConnectDeadline = SystemClock.elapsedRealtime() + 60_000L
        main.postDelayed(autoConnectTimeout, 60_000L)
        record("自动连接：正在自动开启 CarLife、扫描并连接仪表（1 分钟内）")
        if (!state.value.carLifeRunning && source == null) {
            startCarLife(withInstrument = true, canReconnect = hasNearbyPermission())
            launchVendorApp()
        }
        if (hasNearbyPermission()) scan()
        else record("自动连接：缺少附近 Wi-Fi / 定位权限，请在设置授予")
    }

    /** 扫描到设备时自动挑选仪表连接：优先上次连过的那台，否则第一台符合当前车型的。 */
    private fun maybeAutoConnect(peers: List<WifiP2pDevice>) {
        if (!state.value.autoConnect) return
        if (autoConnectDeadline <= 0 || SystemClock.elapsedRealtime() >= autoConnectDeadline) return
        if (route != null || state.value.connecting || !state.value.carLifeRunning) return
        val model = state.value.model
        val candidates = peers.filter { model.matches(it.deviceName) }
        if (candidates.isEmpty()) return
        val key = model.name
        val lastName = settings.getString("target_name_" + key, null)
        val lastMac = settings.getString("target_mac_" + key, null)
        val chosen = candidates.firstOrNull { d ->
            !lastMac.isNullOrBlank() && d.deviceAddress.equals(lastMac, ignoreCase = true)
                    || !lastName.isNullOrBlank() && d.deviceName == lastName
        } ?: candidates.first()
        val isLast = !lastMac.isNullOrBlank() && chosen.deviceAddress.equals(lastMac, ignoreCase = true)
        record("自动连接：发现仪表 " + (chosen.deviceName ?: "?") + (if (isLast) "（上次连接）" else "") + "，正在连接")
        runCatching { Target(chosen.deviceName.orEmpty(), chosen.deviceAddress.orEmpty()) }
            .onSuccess { p2p.connect(it, false) }
            .onFailure { record("自动连接：仪表信息不完整，跳过") }
    }

    internal fun selectModel(model: InstrumentModel) {
        if (state.value.connecting || route != null) return
        mutableState.update { it.copy(model = model) }
        settings.edit().putString("model", model.name).apply()
    }

    /** 手动选择车联档位（-1 = 回到自动检测）；会话进行中不允许切换。 */
    internal fun selectVendor(mode: Int) {
        if (state.value.carLifeRunning) {
            record("请先停止 CarLife 再切换车联品牌")
            return
        }
        val auto = mode < 0
        val effective = if (auto) {
            VendorDetector.detect(Build.MANUFACTURER, Build.BRAND) ?: VendorDetector.MODE_OPLUS
        } else mode
        mutableState.update { it.copy(vendorMode = effective, vendorName = VendorDetector.name(effective), vendorAuto = auto) }
        settings.edit().putInt("vendor_mode", if (auto) -1 else mode).apply()
        record("车联档位已设为 " + (if (auto) "自动检测（" + VendorDetector.name(effective) + "）"
                else VendorDetector.name(effective)))
    }

    /** 拉起当前档位对应的厂商车联 App（手机端画面源）。返回是否发出 Intent。 */
    internal fun launchVendorApp(): Boolean {
        val mode = state.value.vendorMode
        val launched = CarPlusLauncher.launchVendor(this, mode)
        if (VendorDetector.needsManualConnect(mode)) {
            record("请在 " + VendorDetector.name(mode) + " 页面点一次「连接」，端口开启后本应用会自动接上")
        } else if (launched) {
            record("已拉起 " + VendorDetector.name(mode) + "，请进入 CarLife / 互联界面")
        } else {
            record("无法直接拉起 " + VendorDetector.name(mode) + "，请在系统车联界面手动进入 CarLife")
        }
        return launched
    }

    internal fun connect(device: WifiP2pDevice) {
        if (!state.value.model.matches(device.deviceName)) return
        runCatching { Target(device.deviceName.orEmpty(), device.deviceAddress.orEmpty()) }
            .onSuccess { p2p.connect(it, false) }
            .onFailure { record("设备缺少完整名称或地址") }
    }

    internal fun disconnect() = p2p.disconnect()

    internal fun selectFps(fps: Int) {
        if (source != null || output != null || fps !in FpsOptions) return
        mutableState.update { it.copy(fps = fps) }
        settings.edit().putInt("fps", fps).apply()
    }

    internal fun selectBitrate(bitrate: Int) {
        if (source != null || output != null || bitrate !in BitrateOptions) return
        mutableState.update { it.copy(bitrate = bitrate) }
        settings.edit().putInt("bitrate", bitrate).apply()
    }

    /** 设置 Car+ 画面四边边距（0–400 像素）。即使正在投屏也可实时调整。 */
    internal fun setMargins(l: Int, t: Int, r: Int, b: Int) {
        val clamp = { v: Int -> v.coerceIn(0, 400) }
        val left = clamp(l); val top = clamp(t); val right = clamp(r); val bottom = clamp(b)
        mutableState.update { it.copy(marginLeft = left, marginTop = top, marginRight = right, marginBottom = bottom) }
        settings.edit().putInt("margin_l", left).putInt("margin_t", top)
            .putInt("margin_r", right).putInt("margin_b", bottom).apply()
        // 把边距真正写入预览渲染器，投送画面才会按四边内缩（旧版只做了 invalidate，值没生效）。
        preview.setMargins(left, top, right, bottom)
    }

    /** 设置 Car+ 画面缩放（50–200%，100=恰好填满边距安全区）。投屏中也可实时调整。 */
    internal fun setZoom(zoom: Int) {
        val value = zoom.coerceIn(50, 200)
        mutableState.update { it.copy(zoom = value) }
        settings.edit().putInt("zoom", value).apply()
        preview.setZoom(value)
    }

    /** 设置 Car+ 画面位移（-100–100%，正值=往右/往下）。投屏中也可实时调整。 */
    internal fun setOffset(x: Int, y: Int) {
        val vx = x.coerceIn(-100, 100)
        val vy = y.coerceIn(-100, 100)
        mutableState.update { it.copy(offsetX = vx, offsetY = vy) }
        settings.edit().putInt("offset_x", vx).putInt("offset_y", vy).apply()
        preview.setOffset(vx, vy)
    }

    /**
     * 边距页实时预览：用与真实投屏【完全相同】的裁切算法把当前帧画到 canvas。
     * 边距是 544×512 仪表画布坐标像素，按预览画布比例换算，做到所见即所得。
     * @param withMargins true=圆内仪表观察窗（画面随边距内缩缩放）；false=圆外完整 Car+ 画面参照
     */
    internal fun renderPreviewFrame(
        canvas: android.graphics.Canvas, width: Int, height: Int,
        withMargins: Boolean = true, previewBubble: Boolean = false,
    ) {
        val s = state.value
        val sx = width.toFloat() / PANEL_W
        val sy = height.toFloat() / PANEL_H
        val ml = if (withMargins) (s.marginLeft * sx).toInt() else 0
        val mt = if (withMargins) (s.marginTop * sy).toInt() else 0
        val mr = if (withMargins) (s.marginRight * sx).toInt() else 0
        val mb = if (withMargins) (s.marginBottom * sy).toInt() else 0
        preview.renderFrame(canvas, ml, mt, mr, mb, width, height, previewBubble = previewBubble)
    }

    internal fun startCarLife(withInstrument: Boolean = false, canReconnect: Boolean = false) {
        if (source != null) return
        if (state.value.testPattern) stopOutput()
        keepRunning()
        val session = CarLifeSession(state.value.fps, state.value.vendorMode)
        source = session
        autoOutput = withInstrument
        session.attach(previewSurface)
        mutableState.update { it.copy(carLifeRunning = true,
            source = "等待 " + state.value.vendorName + " 的本机 CarLife 连接") }
        receiver.execute { session.link.connect(45_000) }
        if (autoOutput) prepareInstrument(canReconnect)
        main.postDelayed({
            if (source === session && !session.hasPicture) {
                receiver.execute { session.link.requestKeyframe() }
            }
        }, 50_000)
        main.postDelayed({
            if (source === session && !session.hasPicture) {
                finishSource(session, "等待 CarLife 首帧超时，请检查 " + state.value.vendorName
                        + " 版本和车联界面（vivo/荣耀需在厂商页面点一次连接）")
            }
        }, 75_000)
    }

    private fun prepareInstrument(canReconnect: Boolean) {
        if (route != null) {
            startOutput()
            return
        }
        val model = state.value.model
        val key = model.name
        val name = settings.getString("target_name_" + key, null)
        val mac = settings.getString("target_mac_" + key, null)
        val target = if (name != null && mac != null && model.matches(name)) {
            runCatching { Target(name, mac) }.getOrNull()
        } else null
        val message = when {
            state.value.connecting -> "等待连接仪表"
            target == null -> "请在当前输出中选择仪表"
            !canReconnect -> "请在当前输出中授权并连接仪表"
            else -> "正在重连上次的仪表"
        }
        mutableState.update { it.copy(output = message) }
        record("CarLife 自动输出 · " + message)
        if (target != null && canReconnect && !state.value.connecting) p2p.connect(target, true)
    }

    internal fun stopCarLife() {
        source?.let { finishSource(it, "CarLife 已停止") }
    }

    private fun finishSource(session: CarLifeSession, message: String) {
        if (source !== session) return
        source = null
        autoOutput = false
        cancelReconnect()
        reconnectAttempts = 0
        if (!state.value.testPattern) {
            stopOutput()
            mutableState.update { it.copy(output = "投屏已停止") }
        }
        session.close()
        mutableState.update { it.copy(carLifeRunning = false, source = message) }
        record(message)
        releaseForegroundIfIdle()
    }

    internal fun startOutput(testMode: Int = MirrorSession.TEST_NONE) {
        val target = route ?: return
        val testPattern = testMode != MirrorSession.TEST_NONE
        if ((!testPattern && source == null) || output != null) return
        keepRunning()
        cancelReconnect()
        val generation = ++sessionGeneration
        sessionStartedAt = SystemClock.elapsedRealtime()
        // 只要是基于 CarLife 画面的投屏（非测试图），异常中断都自动重连；
        // 测试图是一次性诊断用途，用户主动停止由 pauseOutput/finishSource 取消重连。
        reconnectEnabled = !testPattern
        lateinit var session: InstrumentOutput
        val settings = state.value
        val model = settings.model
        val profile = model.profile.withBitrate(settings.bitrate)
        record("推流码率 " + settings.bitrate / 1000 + " kbps")
        var failed: String? = null
        session = InstrumentOutput(
            this, target, profile, if (testPattern) null else preview, testMode,
            onStatus = { status ->
                main.post {
                    if (output === session) {
                        // 收到逐帧反馈说明会话真的在推流，视为稳定，清空断线退避计数。
                        if (status.startsWith("投屏中")) reconnectAttempts = 0
                        mutableState.update { it.copy(output = status) }
                    }
                }
            },
            onLog = { message ->
                main.post {
                    if (output === session) {
                        if (message.contains("失败")) failed = message
                        record(message)
                    }
                }
            },
            onFinished = {
                main.post {
                    if (output === session) {
                        val reason = failed ?: "仪表投屏会话已结束"
                        stopOutput(reason)
                        if (reconnectEnabled && failed != null) {
                            scheduleReconnect(generation, reason)
                        }
                    }
                }
            },
        )
        output = session
        if (!testPattern) {
            source?.enableInstrument(true)
            source?.updateSoftDecodeDemand()   // 投屏中：软解全速
        }
        mutableState.update { it.copy(
            outputRunning = true,
            testPattern = testPattern,
            output = when (testMode) {
                MirrorSession.TEST_DYNAMIC -> "正在发送动态测试图"
                MirrorSession.TEST_CALIBRATION -> "正在发送定位标定图（拍照发我可精确定位遮挡）"
                else -> "等待 CarLife 画面"
            },
        ) }
        sender.execute { session.run() }
    }

    internal fun pauseOutput() {
        autoOutput = false
        cancelReconnect()
        reconnectAttempts = 0
        stopOutput()
    }

    private fun stopOutput(message: String = "投屏已停止") {
        val session = output ?: return
        output = null
        session.stop()
        // 不再关闭软解：边距页可见时仍需实时画面；若边距页也不可见则按需喂帧会停下。
        source?.updateSoftDecodeDemand()
        mutableState.update { it.copy(outputRunning = false, testPattern = false, output = message) }
        releaseForegroundIfIdle()
    }

    /** 取消排队中的自动重连；用户主动停止、CarLife/Car+ 断开、仪表断开时调用。 */
    private fun cancelReconnect() {
        reconnectRunnable?.let { main.removeCallbacks(it) }
        reconnectRunnable = null
        reconnectEnabled = false
    }

    /**
     * 投屏会话异常中断后自动重连。退避 2/4/8/15 秒（封顶 15 秒），
     * 一旦会话稳定推流（onStatus 收到逐帧反馈）计数即清零。
     * 仅在 CarLife 自动投屏、且 Car+ 与仪表都还在时生效；generation 防止旧会话回调误触发。
     */
    private fun scheduleReconnect(generation: Long, reason: String) {
        if (generation != sessionGeneration || !reconnectEnabled) return
        if (source == null || route == null || output != null) return
        cancelScheduledReconnectOnly()
        val delays = longArrayOf(2_000L, 4_000L, 8_000L, 15_000L)
        val delay = delays[reconnectAttempts.coerceAtMost(delays.lastIndex)]
        reconnectAttempts++
        mutableState.update { it.copy(output = "$reason · ${delay / 1000} 秒后自动重连") }
        record("投屏中断，${delay / 1000} 秒后自动重连（第 $reconnectAttempts 次）：$reason")
        val task = Runnable {
            reconnectRunnable = null
            if (generation != sessionGeneration || !reconnectEnabled) return@Runnable
            if (output != null || source == null || route == null) return@Runnable
            record("正在自动重连仪表投屏")
            startOutput()
        }
        reconnectRunnable = task
        main.postDelayed(task, delay)
    }

    /** 只移除待执行的重连任务，不改 reconnectEnabled（供 scheduleReconnect 内部去重）。 */
    private fun cancelScheduledReconnectOnly() {
        reconnectRunnable?.let { main.removeCallbacks(it) }
        reconnectRunnable = null
    }

    internal fun attachPreview(surface: Surface) {
        previewSurface = surface
        source?.let { session ->
            session.attach(surface)
            receiver.execute { session.requestFrame() }
        }
    }

    internal fun detachPreview(surface: Surface) {
        if (previewSurface !== surface) return
        previewSurface = null
        source?.attach(null)
    }

    /** 边距调节页可见性：可见时开启软解预览（降频），离开且未投屏时停止软解省 CPU。 */
    internal fun setMarginsPageVisible(visible: Boolean) {
        marginsPageVisible = visible
        source?.updateSoftDecodeDemand()
    }

    // 触控时序诊断：长按靠 DOWN→UP 的时间差在手机端识别，这里记录每次事件的时刻与坐标。
    // DOWN/UP 全记；MOVE 每 10 条记 1 条，避免连续滑动刷屏。
    private var touchLogSeq = 0

    internal fun touch(action: Int, x: Float, y: Float): Boolean {
        val session = source ?: return false
        val width = session.link.canvasWidth
        val height = session.link.canvasHeight
        if (!session.hasPicture || width <= 0 || height <= 0) return false
        val px = (x * width).toInt()
        val py = (y * height).toInt()
        val label = when (action) {
            android.view.MotionEvent.ACTION_DOWN -> "DOWN"
            android.view.MotionEvent.ACTION_UP -> "UP"
            android.view.MotionEvent.ACTION_MOVE -> "MOVE"
            else -> "ACT$action"
        }
        val keep = label != "MOVE" || (touchLogSeq++ % 10 == 0)
        val ok = session.link.touch(action, px, py)
        if (keep) record("触控 $label ($px,$py) -> $ok")
        return ok
    }

    // 复合动作通道（0x68001）：双指缩放。action 已含指针索引高字节。
    // x1/y1 = 第一指(id0)，x2/y2 = 第二指(id1)；任一为负表示该槽位无手指（单指阶段已退回单点通道）。
    internal fun touchAction(action: Int, x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val session = source ?: return false
        val width = session.link.canvasWidth
        val height = session.link.canvasHeight
        if (!session.hasPicture || width <= 0 || height <= 0) return false
        val px1 = (x1 * width).toInt()
        val py1 = (y1 * height).toInt()
        // 无第二指必须发 0：手机侧用 proto.number(4)!=0 || proto.number(5)!=0 判断第二指是否存在，
        // 发 -1 会被当成真实手指并 clamp 成 (0,0) 幽灵触点，导致捏合结束后地图偶发跳左上角。
        val px2 = if (x2 < 0f) 0 else (x2 * width).toInt()
        val py2 = if (y2 < 0f) 0 else (y2 * height).toInt()
        val ok = session.link.touchAction(action, px1, py1, px2, py2)
        // DOWN/UP/POINTER_DOWN/POINTER_UP 等关键动作每条都记，MOVE 每 3 条记 1 条——
        // 便于精确定位偶发乱跳发生在哪两指/哪次抬指，同时不至于把日志撑爆。
        val code = action and 0xFF
        if (code == 0 || code == 1 || code == 5 || code == 6 || code == 3 || touchLogSeq++ % 3 == 0)
            record("触控 ACTION(${code},idx=${action shr 8}) ($px1,$py1)/($px2,$py2) -> $ok")
        return ok
    }

    // 一键复制日志用的完整环形缓冲（带时间戳），与 UI 展示的 30 条分开。
    private val logBook = ArrayDeque<String>()
    private val logBookLock = Any()
    private var logCatCleared = false

    /** 清空日志：复现问题前先点一次，复制出来的就是本次干净的日志，不会被历史记录撑爆。 */
    internal fun clearLogs() {
        synchronized(logBookLock) { logBook.clear() }
        mutableState.update { it.copy(logs = emptyList()) }
        logCatCleared = true
    }

    /** 日志总开关：关闭时清空缓冲并停止记录，减小内存/存储占用；关于页连点 logo 3 次可重开。 */
    internal fun setLogsEnabled(enabled: Boolean) {
        settings.edit().putBoolean("logs_enabled", enabled).apply()
        if (!enabled) {
            synchronized(logBookLock) { logBook.clear() }
            mutableState.update { it.copy(logs = emptyList()) }
        }
        mutableState.update { it.copy(logsEnabled = enabled) }
        if (enabled) record("日志功能已开启")
    }

    internal fun record(message: String) {
        if (message.isBlank()) return
        // 日志关闭时连 logcat 都不写，真正停掉收集。
        if (!state.value.logsEnabled) return
        android.util.Log.i("CarWithin", message)
        val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date())
        synchronized(logBookLock) {
            logBook.addLast("[$stamp] $message")
            while (logBook.size > 600) logBook.removeFirst()
        }
        mutableState.update { it.copy(logs = (listOf(message) + it.logs).take(30)) }
    }

    /** 收集完整诊断日志文本（供一键复制）：设备/版本/状态 + 会话日志 + logcat 崩溃栈补充。 */
    internal fun collectLogs(): String {
        val sb = StringBuilder()
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        sb.append("===== CarWithin 诊断日志 ").append(now).append(" =====\n")
        sb.append("机型: ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append('\n')
        sb.append("系统: Android ").append(android.os.Build.VERSION.RELEASE)
            .append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n")
        sb.append("应用: ").append(packageName).append(" v").append(BuildConfig.VERSION_NAME).append('\n')
        val s = state.value
        sb.append("输出: ").append(s.model.title).append("  连接: ").append(s.connection).append('\n')
        sb.append("会话: ").append(s.output).append("  CarLife: ").append(s.source).append('\n')
        sb.append("画面: ").append(s.width).append('x').append(s.height).append('\n')
        sb.append("边距 L/T/R/B: ").append(s.marginLeft).append('/').append(s.marginTop)
            .append('/').append(s.marginRight).append('/').append(s.marginBottom)
            .append("  缩放: ").append(s.zoom).append('%')
            .append("  位移 X/Y: ").append(s.offsetX).append('/').append(s.offsetY).append('\n')
        sb.append("通知: 使用权=").append(if (isNotificationAuthorized()) "已授权" else "未授权")
            .append("  开关=").append(if (NotificationBubble.config.enabled) "开" else "关")
            .append("  堆叠=").append(NotificationBubble.config.stackCount)
            .append("  预览真实投屏=").append(if (NotificationBubble.screenPreview) "开" else "关")
            .append("  气泡已绘制 ").append(NotificationBubble.drawCount).append(" 帧")
            .append("  最近通知=[").append(NotificationBubble.lastPost).append("]\n")
        sb.append("监听服务: ").append(NotificationBubble.listenerStatus)
            .append("  活跃通知痕迹 ").append(NotificationBubble.statusLog().size).append(" 条\n\n")
        sb.append("----- 会话日志（含时间戳）-----\n")
        synchronized(logBookLock) { logBook.forEach { sb.append(it).append('\n') } }
        // 通知监听服务自己的痕迹（不走 logcat，避免被系统日志冲掉）。
        val notifyLines = NotificationBubble.statusLog()
        if (notifyLines.isNotEmpty()) {
            sb.append("\n----- 通知监听服务 -----\n")
            notifyLines.forEach { sb.append(it).append('\n') }
        }
        // 尽力补充 logcat：性能日志与崩溃栈（无权限时忽略，不影响内存日志）。
        // 用户点过"清空日志"后不再追加历史 logcat，避免复制内容过长；只保留本次会话日志。
        val extra = if (logCatCleared) "" else try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "threadtime"))
            val text = p.inputStream.bufferedReader().use { it.readText() }
            p.destroy()
            text.lineSequence().filter {
                it.contains("CarWithin", true) ||
                it.contains("FATAL EXCEPTION") || it.contains("AndroidRuntime") ||
                it.contains("DEBUG") || it.contains("AppWidget", true) ||
                it.contains("RemoteViews", true) || it.contains("Binder", true) ||
                it.contains("TRANSACTION") || it.contains("Launcher", true) ||
                it.contains("WidgetHost", true) || it.contains("inflate", true)
            }.toList().takeLast(200).joinToString("\n")
        } catch (t: Throwable) { "" }
        if (extra.isNotBlank()) sb.append("\n----- logcat 补充（性能/崩溃）-----\n").append(extra).append('\n')
        return sb.toString()
    }

    private fun keepRunning() {
        if (foreground) return
        startService(Intent(this, ProjectionService::class.java))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0, Intent(this, ProjectionService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_slideshow)
            .setContentTitle("CarWithin")
            .setContentText("车联会话运行中")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止", stop).build())
            .build()
        startForeground(1, notification)
        foreground = true
    }

    private fun releaseForegroundIfIdle() {
        if (source == null && output == null && foreground) {
            foreground = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        reconnectEnabled = false
        reconnectRunnable?.let { main.removeCallbacks(it) }
        reconnectRunnable = null
        output?.stop()
        output = null
        val session = source
        source = null
        session?.close()
        p2p.close()
        receiver.shutdownNow()
        sender.shutdown()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private inner class CarLifeSession(fps: Int, vendorMode: Int) : CarLifeLink.Callback, H264Decoder.Listener {
        val link = CarLifeLink(this, InstrumentOutput.WIDTH, InstrumentOutput.HEIGHT, fps, vendorMode)
        private val surfaceDecoder = SurfaceAvcDecoder(main)
        private var instrumentDecoder: H264Decoder? = null
        private var instrumentWaitingForKey = false
        private var sps: ByteArray? = null
        private var pps: ByteArray? = null
        private var received = 0L
        private var lastReceived = 0L
        private var lastRendered = 0L
        private var lastRequested = 0L
        private var width = InstrumentOutput.WIDTH
        private var height = InstrumentOutput.HEIGHT
        private var lastPts = 0L
        private var lastReport = 0L
        private var closed = false
        @Volatile var hasPicture = false
            private set

        override fun onState(message: String) = dispatch {
            mutableState.update { it.copy(source = message) }
            record(message)
        }

        @Synchronized
        override fun onVideoInit(width: Int, height: Int, fps: Int) {
            if (width !in 16..3840 || height !in 16..2160) {
                dispatch { finishSource(this, "收到不支持的 CarLife 画布 " + width + "×" + height) }
                return
            }
            this.width = width
            this.height = height
            dispatch { mutableState.update { it.copy(width = width, height = height) } }
            onState("CarLife 已协商 " + width + "×" + height + " · " + fps + " FPS，等待画面")
        }

        @Synchronized
        override fun onVideoFrame(data: ByteArray, timestampSec: Long) {
            if (closed) return
            try {
                val bytes = Avc.annexB(data)
                lastPts = maxOf(lastPts + 1, SystemClock.elapsedRealtimeNanos() / 1000)
                received++
                val key = Avc.hasNal(bytes, 5)
                sps = Avc.parameterSet(bytes, 7) ?: sps
                pps = Avc.parameterSet(bytes, 8) ?: pps
                if (key && sps != null && pps != null && !hasPicture) {
                    hasPicture = true
                    dispatch { record("CarLife 已接收首个完整关键帧") }
                    // Car+ 一连上就开启常驻软解，边距页随时能看到实时画面并随边距缩放。
                    ensurePreviewDecoder()
                }
                surfaceDecoder.feed(bytes, key, sps, pps, lastPts, width, height)
                feedInstrument(bytes, key)
                report()
            } catch (error: Exception) {
                dispatch { finishSource(this, "CarLife 视频格式异常 · " + error.message) }
            }
        }

        override fun onClosed(reason: String) = dispatch { finishSource(this, reason) }
        override fun onDecoderReady(width: Int, height: Int) = Unit
        override fun onDecoderError(message: String) = dispatch {
            // 解码失败也当作投屏异常中断：停止当前会话并调度自动重连，
            // 避免画面定格在那里再也恢复不了（旧版只 stopOutput，卡死后只能手动重连）。
            val wasRunning = output != null
            stopOutput("仪表转码失败 · " + message)
            record(message)
            if (wasRunning && reconnectEnabled) {
                scheduleReconnect(sessionGeneration, "仪表转码失败")
            }
        }

        override fun onBitmap(bitmap: Bitmap) = preview.update(bitmap)
        override fun onFrameRendered(totalFrames: Long, luminance: Int) = Unit

        @Synchronized
        fun attach(surface: Surface?) {
            if (!closed) surfaceDecoder.attach(surface)
        }

        fun requestFrame() {
            if (!link.isClosed) link.requestKeyframe()
        }

        /**
         * 软解一路 CarLife 帧到 bitmap，投屏编码与边距页预览共用同一份，只跑一路软解。
         * 按需启动：仅当「正在投屏」或「边距调节页可见」时才软解；主页纯硬解直出，省 CPU。
         */
        @Synchronized
        fun ensurePreviewDecoder() {
            if (closed || instrumentDecoder != null) return
            instrumentDecoder = H264Decoder(this)
            instrumentWaitingForKey = true
            receiver.execute { requestFrame() }
        }

        /** 是否需要软解：投屏中（仪表画面依赖软解位图）或边距页可见（实时预览）。 */
        private fun softDecodeActive(): Boolean = output != null || marginsPageVisible

        /** 边距页可见性变化 / 投屏启停时调用，调整软解的渲染节流。 */
        fun updateSoftDecodeDemand() {
            val decoder = instrumentDecoder ?: return
            // 投屏中必须全速（仪表帧率）；仅边距预览时降到约半帧率省 CPU。
            decoder.setRenderStride(if (output != null) 1 else 2)
            if (softDecodeActive()) receiver.execute { requestFrame() }
        }

        /** 兼容原调用点：true=需要软解时确保创建；false 不主动释放（按需喂帧里会停）。 */
        @Synchronized
        fun enableInstrument(enabled: Boolean) {
            if (enabled) ensurePreviewDecoder()
        }

        private var wasSoftActive = false

        private fun feedInstrument(bytes: ByteArray, key: Boolean) {
            // 主页且未投屏：完全跳过软解，避免逐像素转换与位图更新拖慢主线程。
            // 每帧仍照常喂给硬解（onVideoFrame 里 surfaceDecoder.feed），主画面不受影响。
            val active = softDecodeActive()
            if (!active) {
                wasSoftActive = false
                return
            }
            val decoder = instrumentDecoder ?: return

            // 从「暂停」恢复的那一刻，解码器状态已停滞：强制等下一个关键帧重建参考链，防止花屏。
            if (!wasSoftActive) {
                wasSoftActive = true
                instrumentWaitingForKey = true
                receiver.execute { requestFrame() }
            }

            // 降频只在解码器内部「跳渲染」实现（renderStride），所有帧仍完整喂入解码，
            // 绝不在这里丢帧——丢 P 帧会破坏 H.264 参考链导致花屏。
            var frame = bytes
            if (instrumentWaitingForKey) {
                if (!key) return
                val serial = sps ?: return
                val picture = pps ?: return
                frame = Avc.join(Avc.join(serial, picture), bytes)
                instrumentWaitingForKey = false
            }
            decoder.feed(frame, 0, frame.size, lastPts, width, height)
        }

        private fun report() {
            val now = SystemClock.elapsedRealtime()
            if (lastReport == 0L) {
                lastReport = now
                return
            }
            val duration = now - lastReport
            if (duration < 1000) return
            val rendered = surfaceDecoder.framesRendered
            val actualWidth = surfaceDecoder.width.takeIf { it > 0 } ?: width
            val actualHeight = surfaceDecoder.height.takeIf { it > 0 } ?: height
            val description = String.format(
                java.util.Locale.ROOT,
                "CarLife %d×%d · 接收 %.1f / 预览 %.1f FPS",
                actualWidth, actualHeight,
                (received - lastReceived) * 1000.0 / duration,
                (rendered - lastRendered) * 1000.0 / duration,
            )
            lastReport = now
            lastReceived = received
            lastRendered = rendered
            android.util.Log.i("CarWithinPreview", description + " · 解码输入丢帧 " + surfaceDecoder.dropped)
            dispatch { mutableState.update { it.copy(source = description, width = actualWidth, height = actualHeight) } }
            if (surfaceDecoder.needsKeyFrame && now - lastRequested >= 3000) {
                lastRequested = now
                receiver.execute { requestFrame() }
            }
        }

        private fun dispatch(block: () -> Unit) {
            main.post { if (source === this) block() }
        }

        @Synchronized
        fun close() {
            closed = true
            link.stop()
            surfaceDecoder.closeCodec()
            instrumentDecoder?.release()
            instrumentDecoder = null
            preview.clear()
        }
    }

    companion object {
        const val PANEL_W = 544
        const val PANEL_H = 512
        private const val CHANNEL = "projection"
        private const val STOP = "com.cfmoto.carwithin.STOP_PROJECTION"
    }
}
