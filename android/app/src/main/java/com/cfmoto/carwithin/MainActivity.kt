package com.cfmoto.carwithin

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.graphics.SurfaceTexture
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.toArgb
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.remember
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.cfmoto.carwithin.ui.theme.CarWithinTheme
import com.cfmoto.carwithin.vendor.VendorDetector
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Slider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

class MainActivity : ComponentActivity() {
    private var projection by mutableStateOf<ProjectionService?>(null)
    private var bound = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            projection = (binder as ProjectionService.LocalBinder).service
            projection?.maybeAutoStart()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            projection = null
        }
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasWifiPermission()) {
            projection?.scan()
            projection?.maybeAutoStart()
        } else projection?.record("请授予附近 Wi-Fi 设备或精确位置权限，然后重新扫描")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        bound = bindService(Intent(this, ProjectionService::class.java), connection, Context.BIND_AUTO_CREATE)
        setContent { CarWithinTheme { Interface() } }
    }

    private enum class Page { HOME, SETTINGS, ABOUT, FULLSCREEN, MARGINS, NOTIFY, APP_PICKER }

    @Composable
    private fun Interface() {
        var page by rememberSaveable { mutableStateOf(Page.HOME) }
        // 预览横屏由「横屏」按钮显式切换，不强制、不依赖物理旋转。
        // configChanges 已声明，切换方向不重建 Activity，投屏与触控链路保持连续。
        var previewLandscape by rememberSaveable { mutableStateOf(false) }
        DisposableEffect(page == Page.FULLSCREEN, previewLandscape) {
            requestedOrientation = if (page == Page.FULLSCREEN && previewLandscape)
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            onDispose { }
        }
        fun depth(destination: Page) = when (destination) {
            Page.HOME -> 0
            Page.SETTINGS, Page.FULLSCREEN -> 1
            Page.ABOUT, Page.MARGINS, Page.NOTIFY -> 2
            Page.APP_PICKER -> 3
        }
        val service = projection
        val state = service?.state?.collectAsState()?.value ?: ProjectionState()
        // 日志显示双保险：本地即时标记 + service 持久化状态，两者都开启才显示日志项。
        var logsDismissed by remember { mutableStateOf(false) }
        val logsShown = state.logsEnabled && !logsDismissed
        // 「我的车辆」：主页是否显示车况卡片；设置页可切换，默认关闭。
        var vehicleCardEnabled by remember {
            mutableStateOf(CfMotoApi.isVehicleCardEnabled(this@MainActivity))
        }
        val idle = service != null && !state.carLifeRunning && !state.outputRunning && !state.connecting
        fun back() {
            page = when (page) {
                Page.ABOUT, Page.MARGINS, Page.NOTIFY -> Page.SETTINGS
                Page.APP_PICKER -> Page.NOTIFY
                else -> Page.HOME
            }
        }
        BackHandler(page != Page.HOME) { back() }
        if (page == Page.FULLSCREEN && service != null) {
            BoxWithConstraints(Modifier.fillMaxSize().background(UiColor(0xFF030819))) {
                // aspect 取解码器实时帧宽高比，改分辨率会自动跟着变、等比缩放，绝不拉伸变形。
                val aspect = (state.width.toFloat() / state.height.coerceAtLeast(1).toFloat())
                    .coerceIn(0.3f, 4f)
                val btnShape = RoundedCornerShape(12.dp)
                if (!previewLandscape) {
                    // 竖屏：画面铺满宽度居中，底部横排「横屏 / 退出」。
                    Box(Modifier.fillMaxSize()) {
                        AndroidView(
                            modifier = Modifier.align(Alignment.Center).fillMaxWidth()
                                .aspectRatio(aspect),
                            factory = { PreviewView(it, service) },
                        )
                        Row(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Button(onClick = { previewLandscape = true }, shape = btnShape,
                                modifier = Modifier.heightIn(min = 44.dp)) { Text("横屏") }
                            Button(onClick = { back() }, shape = btnShape,
                                modifier = Modifier.heightIn(min = 44.dp)) { Text("退出") }
                        }
                    }
                } else {
                    // 横屏：画面在整屏正中、按原始比例等比放大到最大；按钮贴右侧留白区，
                    // 画面两侧各预留按钮宽度，保证居中后也不压到右侧按钮，点按钮不误触画面。
                    val pad = 12.dp
                    val btnW = 88.dp
                    val gap = 16.dp
                    val availW = maxWidth - pad * 2 - (btnW + gap) * 2
                    val availH = maxHeight - pad * 2
                    var vw = availW
                    var vh = vw / aspect
                    if (vh > availH) {
                        vh = availH
                        vw = vh * aspect
                    }
                    Box(Modifier.fillMaxSize().padding(pad)) {
                        AndroidView(
                            modifier = Modifier.align(Alignment.Center).size(vw, vh),
                            factory = { PreviewView(it, service) },
                        )
                        Column(
                            Modifier.align(Alignment.CenterEnd).width(btnW),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Button(onClick = { previewLandscape = false }, shape = btnShape,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
                                Text("竖屏")
                            }
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { back() }, shape = btnShape,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
                                Text("退出")
                            }
                        }
                    }
                }
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
                        .statusBarsPadding().heightIn(min = 58.dp).padding(horizontal = 16.dp)) {
                        val title = when (page) {
                            Page.HOME -> "CarWithin"
                            Page.SETTINGS -> "设置"
                            Page.ABOUT -> "关于"
                            Page.FULLSCREEN -> "CarLife"
                            Page.MARGINS -> "Car+ 画面调节"
                            Page.NOTIFY -> "通知投屏"
                            Page.APP_PICKER -> "选择应用"
                        }
                        Text(
                            title,
                            modifier = Modifier.align(if (page == Page.HOME) Alignment.CenterStart else Alignment.Center),
                            style = if (page == Page.HOME) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        if (page != Page.HOME && page != Page.ABOUT) {
                            IconButton(onClick = { back() }, modifier = Modifier.align(Alignment.CenterStart)) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        if (page == Page.ABOUT) {
                            TextButton(onClick = { back() }, modifier = Modifier.align(Alignment.CenterEnd)) { Text("完成") }
                        } else if (page == Page.HOME) {
                            IconButton(onClick = { page = Page.SETTINGS }, modifier = Modifier.align(Alignment.CenterEnd)) {
                                Icon(Icons.Outlined.Settings, "设置", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                },
            ) { padding ->
                AnimatedContent(
                    targetState = page,
                    modifier = Modifier.fillMaxSize().padding(padding).clipToBounds(),
                    transitionSpec = {
                        val direction = if (depth(targetState) >= depth(initialState)) 1 else -1
                        (slideInHorizontally(tween(250, easing = FastOutSlowInEasing)) { direction * it / 5 } +
                            fadeIn(tween(200))) togetherWith
                            (slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -direction * it / 7 } +
                                fadeOut(tween(140)))
                    },
                    label = "CarWithin page transition",
                ) { visiblePage ->
                    // 白名单选择器、通知页、画面调节页各自带滚动容器，不塞进外层滚动 Column。
                    if (visiblePage == Page.APP_PICKER) {
                        if (service != null) AppPickerPage(service, state, onClose = { back() })
                    } else if (visiblePage == Page.NOTIFY) {
                        if (service != null) {
                            DisposableEffect(Unit) {
                                service.refreshNotificationAuthorized()
                                onDispose { }
                            }
                            NotifySettings(service, state, { page = Page.APP_PICKER })
                        }
                    } else if (visiblePage == Page.MARGINS) {
                        if (service != null) Margins(service, state)
                    } else Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        when (visiblePage) {
                            Page.HOME -> {
                                if (service == null) Text("正在启动投屏服务…")
                                else Home(service, state, { page = Page.FULLSCREEN }, visiblePage == page,
                                    vehicleCardEnabled)
                            }
                            Page.SETTINGS -> {
                                Group("我的车辆") {
                                    var vehicleCfgExpanded by remember { mutableStateOf(false) }
                                    // 开关与展开箭头分离：开关单独切主页显示，点击文字区域展开配置。
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = 62.dp)
                                            .clickable { vehicleCfgExpanded = !vehicleCfgExpanded }
                                            .padding(horizontal = 16.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Box(Modifier.size(36.dp).background(Indigo, RoundedCornerShape(10.dp)),
                                            contentAlignment = Alignment.Center) {
                                            Icon(Icons.Outlined.CheckCircle, contentDescription = null,
                                                tint = UiColor.White, modifier = Modifier.size(22.dp))
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text("我的车辆", style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (vehicleCardEnabled) "开 · 主页显示车况卡片" else "关",
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Switch(checked = vehicleCardEnabled,
                                            onCheckedChange = {
                                                CfMotoApi.setVehicleCardEnabled(this@MainActivity, it)
                                                vehicleCardEnabled = it
                                            })
                                        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp).graphicsLayer(
                                                rotationZ = if (vehicleCfgExpanded) 180f else 0f))
                                    }
                                    if (vehicleCfgExpanded) VehicleSettingsPanel()
                                }
                                Group("连接与画面") {
                                    var vendorExpanded by remember { mutableStateOf(false) }
                                    Box(Modifier.fillMaxWidth()) {
                                        Setting(Icons.Outlined.Search, Indigo, "车联品牌",
                                            state.vendorName + (if (state.vendorAuto) " · 自动" else " · 手动"),
                                            enabled = idle,
                                            trailing = {
                                                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.graphicsLayer(
                                                        rotationZ = if (vendorExpanded) 180f else 0f))
                                            }) { vendorExpanded = true }
                                        Box(Modifier.align(Alignment.TopEnd)) {
                                            DropdownMenu(vendorExpanded, { vendorExpanded = false },
                                                modifier = Modifier.width(190.dp).heightIn(max = 320.dp)) {
                                                DropdownMenuItem(text = { Text("自动检测机型") }, onClick = {
                                                    service?.selectVendor(-1)
                                                    vendorExpanded = false
                                                })
                                                HorizontalDivider()
                                                intArrayOf(VendorDetector.MODE_OPLUS, VendorDetector.MODE_XIAOMI,
                                                    VendorDetector.MODE_VIVO, VendorDetector.MODE_HONOR).forEach { mode ->
                                                    DropdownMenuItem(text = { Text(VendorDetector.name(mode)) }, onClick = {
                                                        service?.selectVendor(mode)
                                                        vendorExpanded = false
                                                    })
                                                }
                                            }
                                        }
                                    }
                                    Rule()
                                    var fpsExpanded by remember { mutableStateOf(false) }
                                    Box(Modifier.fillMaxWidth()) {
                                        Setting(ImageVector.vectorResource(R.drawable.ic_frame_speed), Indigo, "画面帧率", "${state.fps} FPS",
                                            enabled = idle,
                                            trailing = {
                                                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.graphicsLayer(
                                                        rotationZ = if (fpsExpanded) 180f else 0f))
                                            }) { fpsExpanded = true }
                                        Box(Modifier.align(Alignment.TopEnd)) {
                                            DropdownMenu(fpsExpanded, { fpsExpanded = false },
                                                modifier = Modifier.width(150.dp).heightIn(max = 300.dp)) {
                                                FpsOptions.forEach { fps ->
                                                    DropdownMenuItem(text = { Text("$fps FPS") }, onClick = {
                                                        service?.selectFps(fps)
                                                        fpsExpanded = false
                                                    })
                                                }
                                            }
                                        }
                                    }
                                    Rule()
                                    var bitrateExpanded by remember { mutableStateOf(false) }
                                    Box(Modifier.fillMaxWidth()) {
                                        Setting(ImageVector.vectorResource(R.drawable.ic_frame_speed), Indigo, "推流码率",
                                            bitrateLabel(state.bitrate), enabled = idle,
                                            trailing = {
                                                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.graphicsLayer(
                                                        rotationZ = if (bitrateExpanded) 180f else 0f))
                                            }) { bitrateExpanded = true }
                                        Box(Modifier.align(Alignment.TopEnd)) {
                                            DropdownMenu(bitrateExpanded, { bitrateExpanded = false },
                                                modifier = Modifier.width(150.dp).heightIn(max = 300.dp)) {
                                                BitrateOptions.forEach { bps ->
                                                    DropdownMenuItem(text = { Text(bitrateLabel(bps)) }, onClick = {
                                                        service?.selectBitrate(bps)
                                                        bitrateExpanded = false
                                                    })
                                                }
                                            }
                                        }
                                    }
                                    Rule()
                                    Setting(Icons.Outlined.Settings, Indigo, "Car+ 画面调节",
                                        "缩放 ${state.zoom}%") { page = Page.MARGINS }
                                    Rule()
                                    Setting(Icons.Outlined.Refresh, Indigo, "自动连接",
                                        if (state.autoConnect) "开 · 启动后 1 分钟内自动连" else "关",
                                        trailing = {
                                            Switch(checked = state.autoConnect,
                                                onCheckedChange = { service?.setAutoConnect(it) })
                                        })
                                    Rule()
                                    Setting(
                                        Icons.Outlined.Notifications,
                                        Indigo,
                                        "通知气泡",
                                        if (state.notificationEnabled) "开 · 已选 ${state.notificationWhitelist.size} 个应用" else "关",
                                        trailing = {
                                            Switch(checked = state.notificationEnabled,
                                                onCheckedChange = { service?.setNotificationEnabled(it) })
                                        }
                                    ) { page = Page.NOTIFY }
                                }
                                Group("投屏") {
                                    Text(state.output, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                                    Rule()
                                    if (state.outputRunning) {
                                        Setting(ImageVector.vectorResource(R.drawable.ic_stop_screen), Red, "停止仪表投屏") { service?.pauseOutput() }
                                    } else {
                                        var testExpanded by remember { mutableStateOf(false) }
                                        Box(Modifier.fillMaxWidth()) {
                                            Setting(ImageVector.vectorResource(R.drawable.ic_test_grid), Orange, "投送测试图",
                                                "动态 / 标定", enabled = state.connected,
                                                trailing = {
                                                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.graphicsLayer(
                                                            rotationZ = if (testExpanded) 180f else 0f))
                                                }) { testExpanded = true }
                                            Box(Modifier.align(Alignment.TopEnd)) {
                                                DropdownMenu(testExpanded, { testExpanded = false },
                                                    modifier = Modifier.width(160.dp).heightIn(max = 200.dp)) {
                                                    DropdownMenuItem(text = { Text("动态测试图") }, onClick = {
                                                        service?.startOutput(MirrorSession.TEST_DYNAMIC)
                                                        testExpanded = false
                                                    })
                                                    DropdownMenuItem(text = { Text("定位标定图") }, onClick = {
                                                        service?.startOutput(MirrorSession.TEST_CALIBRATION)
                                                        testExpanded = false
                                                    })
                                                }
                                            }
                                        }
                                    }
                                }
                                Group("支持") {
                                    Setting(Icons.Outlined.Info, Blue, "关于", BuildConfig.VERSION_NAME) { page = Page.ABOUT }
                                }
                                if (logsShown) Group("日志") {
                                    if (service != null) Row(
                                        Modifier.fillMaxWidth().heightIn(min = 62.dp)
                                            .padding(horizontal = 16.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        // 左：点击复制日志
                                        Row(
                                            Modifier.weight(1f).clickable { copyLogs(service) },
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        ) {
                                            Box(Modifier.size(36.dp).background(Indigo, RoundedCornerShape(10.dp)),
                                                contentAlignment = Alignment.Center) {
                                                Icon(Icons.AutoMirrored.Outlined.List, contentDescription = null,
                                                    tint = UiColor.White, modifier = Modifier.size(22.dp))
                                            }
                                            Text("点击复制日志", style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1, softWrap = false)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        // 右：一键分享日志（txt）
                                        Row(
                                            Modifier.clickable { shareLogs(service) }
                                                .background(MaterialTheme.colorScheme.surfaceVariant,
                                                    RoundedCornerShape(10.dp))
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(Icons.Outlined.Share, contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp))
                                            Text("一键分享日志", style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1, softWrap = false,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Rule()
                                    // 短按清空日志；长按 3 秒关闭日志功能（减小体积，隐藏日志项并停止收集）。
                                    if (service != null) {
                                        Row(
                                            Modifier.fillMaxWidth().heightIn(min = 62.dp)
                                                .padding(horizontal = 16.dp, vertical = 11.dp)
                                                .shortOrLongClick(
                                                    onClick = { clearLogs(service) },
                                                    onLongPress = {
                                                        service.setLogsEnabled(false)
                                                        logsDismissed = true
                                                        android.widget.Toast.makeText(
                                                            this@MainActivity,
                                                            "日志已关闭（设置页隐藏、后台停止收集）。可在关于页连点 logo 3 次重开",
                                                            android.widget.Toast.LENGTH_LONG).show()
                                                    },
                                                ),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        ) {
                                            Box(Modifier.size(36.dp).background(Red, RoundedCornerShape(10.dp)),
                                                contentAlignment = Alignment.Center) {
                                                Icon(Icons.Outlined.Close, contentDescription = null,
                                                    tint = UiColor.White, modifier = Modifier.size(22.dp))
                                            }
                                            Column(Modifier.weight(1f)) {
                                                Text("清空 / 关闭日志", style = MaterialTheme.typography.bodyMedium)
                                                Text("短按清空 · 长按 3 秒关闭日志", style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                    Rule()
                                    if (state.logs.isEmpty()) Text("暂无日志", Modifier.padding(16.dp))
                                    else state.logs.forEach { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                                        style = MaterialTheme.typography.bodySmall) }
                                }
                            }
                            Page.ABOUT -> {
                                var logoClicks by remember { mutableStateOf(0) }
                                var lastLogoClickAt by remember { mutableStateOf(0L) }
                                val updateScope = rememberCoroutineScope()
                                var checking by remember { mutableStateOf(false) }
                                var release by remember { mutableStateOf<UpdateChecker.Release?>(null) }
                                var updateMsg by remember { mutableStateOf<String?>(null) }
                                Group {
                                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        ) {
                                            Image(painterResource(R.drawable.carwithin_ios_icon), null,
                                                Modifier.size(60.dp).clip(RoundedCornerShape(16.dp))
                                                    .clickable {
                                                        val now = System.currentTimeMillis()
                                                        logoClicks = if (now - lastLogoClickAt < 2000) logoClicks + 1 else 1
                                                        lastLogoClickAt = now
                                                        if (logoClicks >= 3) {
                                                            logoClicks = 0
                                                            service?.setLogsEnabled(true)
                                                            logsDismissed = false
                                                            android.widget.Toast.makeText(
                                                                this@MainActivity, "日志功能已开启",
                                                                android.widget.Toast.LENGTH_SHORT).show()
                                                        }
                                                    })
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text("CFMOTO CarWithin", style = MaterialTheme.typography.titleLarge,
                                                    fontWeight = FontWeight.Bold)
                                                Text("Android ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    style = MaterialTheme.typography.bodyMedium)
                                            }
                                        }
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .65f))
                                        Text("在安卓手机上运行本机 CarLife，并把画面投送到兼容仪表。",
                                            style = MaterialTheme.typography.bodyMedium)
                                        Setting(Icons.Outlined.Refresh, Indigo, "检查更新",
                                            if (checking) "检查中…" else "当前 ${BuildConfig.VERSION_NAME}") {
                                            if (checking) return@Setting
                                            checking = true; updateMsg = null
                                            updateScope.launch {
                                                val r = withContext(Dispatchers.IO) {
                                                    try { UpdateChecker.check() } catch (e: Exception) { null }
                                                }
                                                checking = false
                                                if (r == null) updateMsg = "检查更新失败，请检查网络后重试"
                                                else if (UpdateChecker.isNewer(r.tag, BuildConfig.VERSION_NAME)) release = r
                                                else updateMsg = "已是最新版本（${BuildConfig.VERSION_NAME}）"
                                            }
                                        }
                                    }
                                }
                                release?.let { r ->
                                    androidx.compose.material3.AlertDialog(
                                        onDismissRequest = { release = null },
                                        title = { Text("发现新版本 ${r.tag}") },
                                        text = {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text("当前版本 ${BuildConfig.VERSION_NAME}")
                                                if (r.body.isNotBlank()) Text(
                                                    r.body.take(600),
                                                    style = MaterialTheme.typography.bodySmall)
                                                if (r.apkUrl == null) Text("该版本暂未提供 APK 安装包",
                                                    color = MaterialTheme.colorScheme.error)
                                            }
                                        },
                                        confirmButton = {
                                            TextButton(onClick = {
                                                UpdateChecker.requestInstallPermission(this@MainActivity)
                                                UpdateChecker.download(this@MainActivity, r)
                                                release = null
                                            }) { Text("下载安装") }
                                        },
                                        dismissButton = {
                                            TextButton(onClick = { release = null }) { Text("取消") }
                                        }
                                    )
                                }
                                updateMsg?.let { msg ->
                                    androidx.compose.material3.AlertDialog(
                                        onDismissRequest = { updateMsg = null },
                                        title = { Text("检查更新") },
                                        text = { Text(msg) },
                                        confirmButton = { TextButton(onClick = { updateMsg = null }) { Text("好") } }
                                    )
                                }
                            }
                            Page.FULLSCREEN -> Unit
                            Page.MARGINS -> Unit   // 画面调节页自带 LazyColumn，已在上面单独分发
                            Page.NOTIFY -> Unit    // 通知页自带 LazyColumn，已在上面单独分发
                            Page.APP_PICKER -> Unit
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Home(
        service: ProjectionService, state: ProjectionState, fullScreen: () -> Unit, showLiveSurface: Boolean,
        vehicleCardEnabled: Boolean,
    ) {
        // 「我的车辆」开关打开后，才在主页最顶部显示车况卡片。
        if (vehicleCardEnabled) VehicleCardGroup()
        Group {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("本机 CarLife", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(state.vendorName + (if (state.vendorAuto) " · 自动检测" else " · 手动"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (state.carLifeRunning) TextButton(onClick = fullScreen) { Text("全屏") }
                }
                Box(
                    Modifier.fillMaxWidth().aspectRatio(state.width.toFloat() / state.height)
                        .clip(RoundedCornerShape(14.dp)).background(UiColor(0xFF080F24)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.carLifeRunning && showLiveSurface) {
                        AndroidView(modifier = Modifier.fillMaxSize(), factory = { PreviewView(it, service) })
                    } else {
                        Image(painterResource(R.drawable.carwithin_ios_icon), null,
                            Modifier.size(62.dp).clip(RoundedCornerShape(14.dp)))
                    }
                }
                Text(state.source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(
                    onClick = {
                        if (state.carLifeRunning) service.stopCarLife()
                        else {
                            service.startCarLife(withInstrument = true, canReconnect = hasWifiPermission())
                            service.launchVendorApp()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text(if (state.carLifeRunning) "停止 CarLife" else "启动本机 CarLife") }
            }
        }
        Group("输出") {
            Setting(Icons.Outlined.Share, Indigo, "当前输出", state.model.title, enabled = false)
            Rule()
            Setting(Icons.Outlined.CheckCircle, Blue, state.connection, enabled = false)
            if (!state.connected && !state.connecting) {
                Rule()
                Setting(Icons.Outlined.Refresh, Blue, "扫描仪表", onClick = ::scan)
                state.peers.filter { state.model.matches(it.deviceName) }
                    .sortedBy { it.deviceName.orEmpty() }.forEach { device ->
                        Rule()
                        Setting(ImageVector.vectorResource(R.drawable.ic_output_screen), Indigo,
                            device.deviceName.orEmpty(), device.deviceAddress.orEmpty()) {
                            service.connect(device)
                        }
                    }
            }
            if (state.connected || state.connecting) {
                Rule()
                Setting(Icons.Outlined.Close, Red, "断开仪表", onClick = service::disconnect)
            }
        }
    }

    /** 一键复制日志到剪贴板：后台抓取，主线程提示，方便直接粘贴发我排查。 */
    private fun copyLogs(service: ProjectionService) {
        Thread {
            val text = runCatching { service.collectLogs() }.getOrDefault("收集日志失败")
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("CarWithin 日志", text))
            mainHandler.post {
                android.widget.Toast.makeText(this, "日志已复制到剪贴板（${text.length} 字），可直接粘贴", android.widget.Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** 一键分享日志为 txt：后台抓取写文件，主线程用系统分享面板发出。 */
    private fun shareLogs(service: ProjectionService) {
        Thread {
            val text = runCatching { service.collectLogs() }.getOrDefault("收集日志失败")
            val dir = java.io.File(cacheDir, "logs").apply { mkdirs() }
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.getDefault())
                .format(java.util.Date())
            val file = java.io.File(dir, "CarWithin-日志-$stamp.txt")
            runCatching { file.writeText(text, Charsets.UTF_8) }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "CarWithin 诊断日志 $stamp")
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            mainHandler.post {
                runCatching {
                    startActivity(Intent.createChooser(intent, "分享 CarWithin 日志"))
                }.onFailure {
                    android.widget.Toast.makeText(this, "分享失败：${it.message}", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** 清空日志缓冲：复现问题前先清空，再复制就是本次干净的短日志。 */
    private fun clearLogs(service: ProjectionService) {
        service.clearLogs()
        android.widget.Toast.makeText(this, "日志已清空，重新操作后再复制即可", android.widget.Toast.LENGTH_SHORT).show()
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun hasWifiPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES
        else Manifest.permission.ACCESS_FINE_LOCATION
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun scan() {
        if (hasWifiPermission()) projection?.scan()
        else permissions.launch(
            if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }

    override fun onResume() {
        super.onResume()
        // 从系统「通知使用权」设置返回后，刷新授权状态显示。
        projection?.refreshNotificationAuthorized()
        // 从后台回到前台也重新拉一次车况（总里程等），避免只显示上次缓存。
        VehicleBus.requestRefresh()
    }

    override fun onDestroy() {
        if (bound) unbindService(connection)
        super.onDestroy()
    }

}


private val Blue = UiColor(0xFF1575D4)
private val Indigo = UiColor(0xFF5759D4)
private val Orange = UiColor(0xFFAC5314)
private val Red = UiColor(0xFFBE3854)

/** 春风 450CL-C 圆屏仪表投屏画布（投送时由 PXC 协商为 544×512）。边距值就是此画布上的像素。 */
private const val PANEL_W = 544f
private const val PANEL_H = 512f

/** Car+ 画面调节：圆形仪表预览（所见即所得）+ 三个可折叠调节项（四边边距/画面缩放/画面位移）。 */
@Composable
private fun Margins(service: ProjectionService, state: ProjectionState) {
    val ml = state.marginLeft; val mt = state.marginTop
    val mr = state.marginRight; val mb = state.marginBottom
    val zoom = state.zoom
    val ox = state.offsetX; val oy = state.offsetY

    // 预览画面吸顶固定：滚到顶部即停住，调节下方边距/缩放/位移时始终可见。
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        stickyHeader {
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
                .padding(vertical = 4.dp)) {
                Group("圆屏预览（真实投屏画面，随边距/缩放/位移变化）") {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                        // 整个预览框用与真实投屏完全相同的裁切算法：Car+ 画面按边距内缩 + 缩放 + 位移、四周填黑（被遮挡），
                        // 圆只是仪表观察窗参考线。拖动滑块，Car+ 画面本身实时变化。
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().aspectRatio(PANEL_W / PANEL_H)
                                .clip(RoundedCornerShape(10.dp)),
                            factory = { MarginCanvasView(it, service) },
                        )
                    }
                }
            }
        }

        item {
            // 三个调节项的展开状态，默认全部收纳。
            var marginExpanded by remember { mutableStateOf(false) }
            var zoomExpanded by remember { mutableStateOf(false) }
            var offsetExpanded by remember { mutableStateOf(false) }

            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CollapsibleGroup("四边边距", "$ml/$mt/$mr/$mb", marginExpanded, { marginExpanded = !marginExpanded }) {
                    fun apply(l: Int = ml, t: Int = mt, r: Int = mr, b: Int = mb) = service.setMargins(l, t, r, b)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        CompactSlider("左边距", ml, 0..240, unit = " px") { apply(l = it) }
                        CompactSlider("上边距", mt, 0..240, unit = " px") { apply(t = it) }
                        CompactSlider("右边距", mr, 0..240, unit = " px") { apply(r = it) }
                        CompactSlider("下边距", mb, 0..240, unit = " px") { apply(b = it) }
                        TextButton(onClick = { apply(0, 0, 0, 0) }, modifier = Modifier.height(34.dp)) { Text("重置为 0") }
                    }
                }

                CollapsibleGroup("画面缩放", "$zoom%", zoomExpanded, { zoomExpanded = !zoomExpanded }) {
                    Column {
                        CompactSlider("画面缩放", zoom, 50..200, unit = "%") { service.setZoom(it) }
                        Text("100% = 恰好填满边距安全区；调大放大画面，调小则画面缩小、四周留黑。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { service.setZoom(100) }, modifier = Modifier.height(34.dp)) { Text("重置为 100%") }
                    }
                }

                CollapsibleGroup("画面位移", "左右 $ox / 上下 $oy", offsetExpanded, { offsetExpanded = !offsetExpanded }) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        CompactSlider("左右位移", ox, -100..100, unit = " px") { service.setOffset(it, oy) }
                        CompactSlider("上下位移", oy, -100..100, unit = " px") { service.setOffset(ox, it) }
                        Text("正值=画面往右/往下移动，负值相反；0=居中不偏移。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { service.setOffset(0, 0) }, modifier = Modifier.height(34.dp)) { Text("重置为 0") }
                    }
                }

                Text("按 544×512 仪表画布预览真实投屏画面：Car+ 画面先按四边边距内缩，再按缩放比例显示，最后按位移偏移，四周填黑（被遮挡区域）；圆圈只是仪表观察窗参考线。点开上面三项调节，拖动滑块实时改变投屏画面，所见即所得。",
                    Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 可折叠调节组：标题行右侧箭头，未展开为「>」，展开为向下；点击标题切换，滑块内容默认收纳。 */
@Composable
private fun CollapsibleGroup(
    title: String, summary: String, expanded: Boolean, onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodyMedium)
                    Text(summary, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(
                    if (expanded) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (expanded) {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .65f))
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), content = content)
            }
        }
    }
}

@Composable
private fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title, Modifier.padding(horizontal = 12.dp),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun Rule() = HorizontalDivider(Modifier.padding(start = 66.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .65f))

/**
 * 紧凑滑块控件：标签+数值与滑块放在同一行，高度压到一行，兼顾滑块的连续手感与省空间，
 * 让预览画面和调节项尽量同屏。拖动即生效。
 */
@Composable
private fun CompactSlider(
    label: String,
    value: Int,
    valueRange: IntRange,
    unit: String = "",
    modifier: Modifier = Modifier,
    onChange: (Int) -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("$label $value$unit", Modifier.width(96.dp), style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Slider(
            value = value.toFloat().coerceIn(valueRange.first.toFloat(), valueRange.last.toFloat()),
            onValueChange = { onChange(it.toInt().coerceIn(valueRange)) },
            valueRange = valueRange.first.toFloat()..valueRange.last.toFloat(),
            modifier = Modifier.weight(1f).height(36.dp),
        )
    }
}

/**
 * 短按 onClick、长按 3 秒 onLongPress 的手势修饰符。
 *
 * 消费 DOWN 事件，避免外层 verticalScroll 抢走手势、导致 waitForUpOrCancellation
 * 返回 null 而取消计时协程。按下满 3 秒立即触发长按（无需抬手）；3 秒内抬手算短按。
 */
@Composable
private fun Modifier.shortOrLongClick(
    onClick: () -> Unit,
    onLongPress: () -> Unit,
): Modifier {
    val scope = rememberCoroutineScope()
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            down.consume()
            var longFired = false
            val holdJob = scope.launch {
                delay(3000)
                longFired = true
                onLongPress()
            }
            val up = waitForUpOrCancellation()
            holdJob.cancel()
            if (up != null && !longFired) onClick()
        }
    }
}

@Composable
private fun Setting(
    icon: ImageVector, accent: UiColor, label: String, detail: String? = null,
    enabled: Boolean = true, trailing: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null,
) {
    val action = if (onClick == null) Modifier else Modifier.clickable(enabled = enabled, onClick = onClick)
    Row(
        Modifier.fillMaxWidth().then(action).heightIn(min = 62.dp)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tileColor = if (enabled) accent else accent.copy(alpha = .48f)
        Box(Modifier.size(36.dp).background(tileColor, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = UiColor.White, modifier = Modifier.size(22.dp))
        }
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (trailing != null) trailing()
        else if (onClick != null && enabled) Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * 边距页所见即所得预览：整个预览框都用与真实投屏【完全相同】的裁切算法绘制 Car+ 画面
 * （边距内缩 + 等比裁切填满 + 四周黑=被遮挡区域），不再画圆外完整画面对比。
 * 圆只作为仪表观察窗参考线叠加在最上层。逐帧刷新，拖动滑块时画面本身实时变大变小。
 */
private class MarginCanvasView(
    context: Context, private val service: ProjectionService,
    previewBubble: Boolean = false,
) : android.view.View(context) {
    /** 是否叠加示例气泡（通知设置页常驻预览用）；关闭通知投屏时置 false。 */
    var previewBubble: Boolean = previewBubble
        private set
    fun setPreviewBubble(value: Boolean) { previewBubble = value; schedule() }

    private val circleStroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9FB0C0.toInt(); style = android.graphics.Paint.Style.STROKE; strokeWidth = 4f
    }
    private var invalidateScheduled = false

    private val tick = object : Runnable {
        override fun run() {
            invalidateScheduled = false
            invalidate()
        }
    }

    init { setWillNotDraw(false) }

    private fun schedule() {
        if (invalidateScheduled) return
        invalidateScheduled = true
        postOnAnimation(tick)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        service.setMarginsPageVisible(true)   // 边距页可见：开启软解实时预览
        schedule()
    }

    override fun onDetachedFromWindow() {
        service.setMarginsPageVisible(false)  // 离开边距页：未投屏时停软解省 CPU
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        val w = width; val h = height
        if (w <= 0 || h <= 0) return
        // 整个预览框统一显示真实投屏效果：Car+ 画面按边距内缩缩放、四周填黑（被遮挡区域）。
        service.renderPreviewFrame(canvas, w, h, withMargins = true, previewBubble = previewBubble)
        // 仪表观察窗（圆）参考线叠加在最上层，圆内外都是同一幅真实投屏画面。
        val r = minOf(w, h) / 2f
        canvas.drawCircle(w / 2f, h / 2f, r, circleStroke)
        // 只要挂着就持续刷新，跟随实时解码画面。
        schedule()
    }
}

private class PreviewView(context: Context, private val service: ProjectionService) :
    TextureView(context), TextureView.SurfaceTextureListener {
    // 诊断开关：true = 退回"双指缩放协议修复"之前的触控逻辑（无长按保活、无复合通道），
    // 用于排查小米 CarLife 输入法失效是否与触摸修复相关。正式发布时改回 false。
    companion object { const val DIAG_LEGACY_TOUCH = true }

    private var surface: android.view.Surface? = null
    private var dragging = false
    private var lastX = 0f
    private var lastY = 0f

    // 双指缩放状态机：单指走已验证的单点通道；第二指按下后整笔手势切到复合动作通道（0x68001）。
    // 两条通道各维护一套指针状态，不能混用，故一旦 multiActive，主指的移动也走复合通道。
    private var slot1Down = false          // 第二根手指是否按住
    private var slot1X = 0f                // 第二根手指坐标（归一化，id1）
    private var slot1Y = 0f
    private var mainX = 0f                 // 主指实时坐标（归一化，id0）——双指 MOVE 每帧都要带
    private var mainY = 0f
    private var multiActive = false        // 本次手势是否走复合通道
    private var pointerId1 = -1            // 主指 pointerId（id0）
    private var pointerId2 = -1            // 第二指 pointerId（id1）

    // 长按保活：手机端 Car+ 注入触摸后，长按靠 DOWN 与 UP 的时间差识别。
    // 若按住期间长时间没有任何后续事件，部分手机端会把这次触摸当成一次瞬时点击而提前结束，
    // 导致长按（如导航长按选点、图标拖动）识别不到。单指按住时每 250ms 补发一次同坐标 MOVE，
    // 明确告诉手机端"手指仍按住"，直到抬手或取消才停。双指手势不需要、也不应发保活。
    private val keepAlive = object : Runnable {
        override fun run() {
            if (dragging && !multiActive) {
                service.touch(MotionEvent.ACTION_MOVE, lastX, lastY)
                postDelayed(this, 250L)
            }
        }
    }

    private fun stopKeepAlive() = removeCallbacks(keepAlive)

    // 复合动作（0x68001）：action 低字节为动作码，指针索引在高字节。
    // 手机侧（CarLifeOutput.touch / OPPO Car+ 同款）每帧用本条消息的触点【整体替换】触点集合：
    // field2/3 = 第一指(id0)、field4/5 = 第二指(id1)。所以每帧 MOVE 都必须把两指坐标一起带上，
    // 只发一根会让双指永远建立不起来、坐标在两指间跳（缩放不生效且乱跑）。<0 的槽位不写该 field。
    private fun touchAction(action: Int, x1: Float, y1: Float, x2: Float, y2: Float, ptrIndex: Int = 1): Boolean =
        service.touchAction(action or (ptrIndex shl 8), x1, y1, x2, y2)

    init {
        surfaceTextureListener = this
        isOpaque = true
        contentDescription = "CarLife 画面与触控区域"
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        surface = android.view.Surface(texture)
        surface?.let(service::attachPreview)
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        cancelTouch()
        surface?.let(service::detachPreview)
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 诊断分支：完全复刻修复前的单点触控逻辑，排除保活 MOVE / 复合通道的干扰。
        if (DIAG_LEGACY_TOUCH) return legacyTouch(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 新手势开始：先清掉上一次可能异常中断残留的双指状态，
                // 避免下一手势第一帧就被当作"仍在双指"而错乱。
                slot1Down = false
                multiActive = false
                pointerId2 = -1
                pointerId1 = event.getPointerId(0)
                mainX = (event.getX(0) / width).coerceIn(0f, 1f)
                mainY = (event.getY(0) / height).coerceIn(0f, 1f)
                dragging = send(event, MotionEvent.ACTION_DOWN, 0)
                if (dragging) {
                    parent.requestDisallowInterceptTouchEvent(true)
                    stopKeepAlive()
                    postDelayed(keepAlive, 250L)
                }
                return dragging
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                if (dragging && !slot1Down && idx >= 0) {
                    pointerId2 = event.getPointerId(idx)
                    slot1X = (event.getX(idx) / width).coerceIn(0f, 1f)
                    slot1Y = (event.getY(idx) / height).coerceIn(0f, 1f)
                    // 主指当前位置（第一条复合消息也要带齐两指坐标）。
                    val i1 = event.findPointerIndex(pointerId1)
                    if (i1 >= 0) {
                        mainX = (event.getX(i1) / width).coerceIn(0f, 1f)
                        mainY = (event.getY(i1) / height).coerceIn(0f, 1f)
                    }
                    slot1Down = true
                    multiActive = true
                    stopKeepAlive()  // 双指不走长按保活
                    // 复合通道从 DOWN 起一整笔手势，比半路插入 POINTER_DOWN 更稳：
                    // 先 DOWN（只带主指 id0、field4/5 空），再 POINTER_DOWN（两指坐标写全）。
                    // 手机侧每帧用本条触点整体替换，所以真正建立两指的是第二条。
                    touchAction(MotionEvent.ACTION_DOWN, mainX, mainY, 0f, 0f, ptrIndex = 0)
                    touchAction(MotionEvent.ACTION_POINTER_DOWN, mainX, mainY, slot1X, slot1Y, ptrIndex = 1)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                if (multiActive) {
                    // 双指：每帧把两指坐标写在同一条复合 MOVE 里，手机侧据此整体更新两点。
                    val i1 = event.findPointerIndex(pointerId1)
                    if (i1 >= 0) {
                        mainX = (event.getX(i1) / width).coerceIn(0f, 1f)
                        mainY = (event.getY(i1) / height).coerceIn(0f, 1f)
                    }
                    if (slot1Down) {
                        val i2 = event.findPointerIndex(pointerId2)
                        if (i2 >= 0) {
                            slot1X = (event.getX(i2) / width).coerceIn(0f, 1f)
                            slot1Y = (event.getY(i2) / height).coerceIn(0f, 1f)
                        }
                        touchAction(MotionEvent.ACTION_MOVE, mainX, mainY, slot1X, slot1Y, ptrIndex = 1)
                    } else {
                        touchAction(MotionEvent.ACTION_MOVE, mainX, mainY, 0f, 0f, ptrIndex = 0)
                    }
                } else if (dragging) {
                    send(event, MotionEvent.ACTION_MOVE, 0)
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                if (slot1Down && idx >= 0 && event.getPointerId(idx) == pointerId2) {
                    // 第二指(id1)抬起：contacts 下标=1。带齐两指坐标，手机侧 merge 后移除 id1。
                    touchAction(MotionEvent.ACTION_POINTER_UP, mainX, mainY, slot1X, slot1Y, ptrIndex = 1)
                    slot1Down = false
                } else if (slot1Down && idx >= 0 && event.getPointerId(idx) == pointerId1) {
                    // 主指(id0)先抬起：contacts 下标=0，第二指坐标放 field4/5。
                    touchAction(MotionEvent.ACTION_POINTER_UP, mainX, mainY, slot1X, slot1Y, ptrIndex = 0)
                    // 关键：把第二指提升为新的主指(id0)。否则 pointerId1 仍指向已抬起的手指，
                    // 后续 MOVE 取不到坐标、mainX/mainY 停在旧值，会把一个停在旧位置的幽灵
                    // id0 反复注入，手机侧整体替换后就成了偶发乱跳。提升后 slot1Down=false，
                    // 后续 MOVE 走单指分支，只在 field2/3 带新主指坐标。
                    pointerId1 = pointerId2
                    mainX = slot1X
                    mainY = slot1Y
                    slot1Down = false
                    // 关键：手机端此刻持有的是 id1（原第二指），而我们后续一律用 id0 发送。
                    // 立即补发一条复合 MOVE（id0、field2/3=新主指坐标）把手机端触点重映射为 id0，
                    // 否则最后那根手指抬起时，我们发 id0 的 UP、手机端却只有 id1 →
                    // 匹配不上 → 跳过"移动到抬起点"那帧直接清空，表现为偶发跳一下。
                    touchAction(MotionEvent.ACTION_MOVE, mainX, mainY, 0f, 0f, ptrIndex = 0)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) return false
                stopKeepAlive()
                val idx = event.actionIndex.coerceAtLeast(0)
                if (multiActive) {
                    // 收尾顺序固定：先 POINTER_UP（若第二指还按着），再 ACTION_UP。
                    // UP 的 contacts：field2/3=抬起的主指(id0)，field4/5=第二指（若仍按着）。
                    if (slot1Down) {
                        touchAction(MotionEvent.ACTION_POINTER_UP, mainX, mainY, slot1X, slot1Y, ptrIndex = 1)
                        slot1Down = false
                    }
                    val ux = (event.getX(idx) / width).coerceIn(0f, 1f)
                    val uy = (event.getY(idx) / height).coerceIn(0f, 1f)
                    touchAction(MotionEvent.ACTION_UP, ux, uy, 0f, 0f, ptrIndex = 0)
                } else {
                    send(event, MotionEvent.ACTION_UP, idx)
                }
                resetGesture()
                parent.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelTouch()
                return true
            }
        }
        return dragging
    }

    override fun performClick(): Boolean = super.performClick()

    private fun send(event: MotionEvent, action: Int, index: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val i = index.coerceAtMost(event.pointerCount - 1).coerceAtLeast(0)
        lastX = (event.getX(i) / width).coerceIn(0f, 1f)
        lastY = (event.getY(i) / height).coerceIn(0f, 1f)
        return service.touch(action, lastX, lastY)
    }

    private fun resetGesture() {
        dragging = false
        slot1Down = false
        multiActive = false
        pointerId1 = -1
        pointerId2 = -1
    }

    private fun cancelTouch() {
        stopKeepAlive()
        if (dragging) {
            if (multiActive) {
                if (slot1Down) touchAction(MotionEvent.ACTION_POINTER_UP, mainX, mainY, slot1X, slot1Y, ptrIndex = 1)
                touchAction(MotionEvent.ACTION_UP, lastX, lastY, 0f, 0f, ptrIndex = 0)
            } else {
                service.touch(MotionEvent.ACTION_UP, lastX, lastY)
            }
            parent?.requestDisallowInterceptTouchEvent(false)
            resetGesture()
        }
    }

    // 诊断用：修复前的单点触控逻辑。所有触摸只发 0x68002/3/4 单点消息，无保活 MOVE、无复合通道。
    private fun legacyTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = send(event, MotionEvent.ACTION_DOWN, 0)
                if (dragging) parent.requestDisallowInterceptTouchEvent(true)
                return dragging
            }
            MotionEvent.ACTION_MOVE -> if (dragging) { send(event, MotionEvent.ACTION_MOVE, 0); return true }
            MotionEvent.ACTION_UP -> {
                if (!dragging) return false
                send(event, MotionEvent.ACTION_UP, 0)
                dragging = false
                parent.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) { service.touch(MotionEvent.ACTION_UP, lastX, lastY); dragging = false }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return dragging
    }
}

/**
 * 通知气泡投屏设置页：授权、开关、字号/颜色、气泡长度、位置(xy)、时长、白名单入口与测试按钮。
 * 所有数值均由 ProjectionService 持久化，进度条实时生效。
 */
@Composable
private fun NotifySettings(
    service: ProjectionService,
    state: ProjectionState,
    openAppPicker: () -> Unit,
) {
    val authorized = state.notificationAuthorized
    val enabled = state.notificationEnabled

    // 进入通知设置页就把预览里的示例消息真实投到仪表，离开自动停止：
    // 调 X/Y/字号/颜色时仪表实时跟随，所见即所得，无需依赖通知授权。
    DisposableEffect(Unit) {
        service.setNotificationScreenPreview(true)
        onDispose { service.setNotificationScreenPreview(false) }
    }

    val authLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { service.refreshNotificationAuthorized() }
    fun openAuthSettings() {
        val intent = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
        runCatching { authLauncher.launch(intent) }.onFailure {
            authLauncher.launch(Intent(android.provider.Settings.ACTION_SETTINGS))
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Group("授权与开关") {
        // 授权状态行
        Row(
            Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(36.dp).background(
                if (authorized) Blue else Red, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Notifications, contentDescription = null,
                    tint = UiColor.White, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("通知使用权", style = MaterialTheme.typography.bodyMedium)
                Text(if (authorized) "已授权 · 可读取白名单应用通知" else "未授权 · 需在系统设置中开启",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("监听服务：" + state.notificationListenerStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.notificationListenerStatus.startsWith("已连接")) Blue else Red)
            }
                if (!authorized) TextButton(onClick = { openAuthSettings() }) { Text("去授权") }
                TextButton(onClick = { service.forceRebindNotification(); service.refreshNotificationAuthorized() }) {
                    Text("重新绑定")
                }
            }
            if (authorized && !state.notificationListenerStatus.startsWith("已连接")) {
                Text("系统显示已授权，但监听服务未连上（授权 ≠ 绑定成功）。"
                        + "多为 ColorOS/一加的后台限制：请给 CarWithin 开启「允许后台运行 / 自启动 / 关闭电池优化」，"
                        + "把「通知使用权」关掉再打开一次，然后点右侧「重新绑定」。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            Rule()
            // 应用白名单移到通知使用权下面，方便快速进入。
            Setting(Icons.Outlined.CheckCircle, Indigo, "应用白名单",
                if (state.notificationWhitelist.isEmpty()) "未选择（当前转发全部）" else "已选 ${state.notificationWhitelist.size} 个",
                onClick = openAppPicker)
            Rule()
            Setting(Icons.Outlined.Notifications, Indigo, "通知气泡投屏",
                if (enabled) "开" else "关", trailing = {
                    Switch(checked = enabled, onCheckedChange = { service.setNotificationEnabled(it) })
                })
            Rule()
            // 诊断入口：把实时预览里的示例消息真实投到仪表画面，绕过通知监听。
            Setting(Icons.Outlined.Notifications, Orange, "预览消息真实投到仪表",
                if (state.notificationScreenPreview) "投送中 · 仪表应能看到" else "已暂停",
                trailing = {
                    Switch(checked = state.notificationScreenPreview,
                        onCheckedChange = { service.setNotificationScreenPreview(it) })
                })
            Text("进入本页自动投送，与上方预览同一套示例气泡、常驻不消失，完全不依赖通知授权。"
                    + "在下面调 X/Y/字号/颜色时仪表实时跟随；离开本页自动停止。"
                    + "仪表看不到就导出日志，看头部「气泡已绘制 N 帧」：N>0 是位置/画布问题，N=0 是投屏帧管线没跑。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            Rule()
            Setting(Icons.Outlined.Notifications, Indigo, "堆叠通知",
                if (state.notificationStackEnabled) "开 · 同屏 ${state.notificationStackCount} 条" else "关 · 单条",
                trailing = {
                    Switch(checked = state.notificationStackEnabled,
                        onCheckedChange = { service.setNotificationStack(it, state.notificationStackCount) })
                })
            if (state.notificationStackEnabled) {
                Rule()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("同屏条数", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f))
                    for (n in NotificationConfig.MIN_STACK..NotificationConfig.MAX_STACK) {
                        val picked = state.notificationStackCount == n
                        Box(
                            Modifier.size(34.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (picked) Indigo else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { service.setNotificationStack(true, n) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("$n", color = if (picked) UiColor.White
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Text("多条消息用同样的气泡依次往下排；第 " + (state.notificationStackCount + 1)
                    + " 条进来时顶掉最旧一条。当前位置最多可完整放下 "
                    + state.notificationVisibleSlots + " 条。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                if (state.notificationStackCount > state.notificationVisibleSlots) {
                    Text("当前 Y / 上边距 / 字号下放不下 "
                        + state.notificationStackCount + " 条，超出部分不显示；可调小字号或上边距。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
            }
            }
        }

    // 只把预览画面本身做成 stickyHeader：滚到顶部即吸顶固定，X/Y 调节放到下方跟随滚动。
    stickyHeader {
        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
            .padding(vertical = 4.dp)) {
            Group("实时预览（544×512 仪表画布）") {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
                    .aspectRatio(PANEL_W / PANEL_H)
                    .clip(RoundedCornerShape(10.dp))) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().aspectRatio(PANEL_W / PANEL_H),
                        factory = { MarginCanvasView(it, service, previewBubble = true) },
                        update = { it.setPreviewBubble(enabled) },
                    )
                }
            }
        }
    }

    // 气泡位置 X/Y 调节与说明，移到预览下方、跟随滚动，不再占用吸顶高度。
    item {
        Group("气泡位置（544×512 画布坐标）") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                CompactSlider("X 横向", state.notificationX,
                    0..(NotificationConfig.CANVAS_W - state.notificationWidth).coerceAtLeast(0), unit = " px") {
                    service.setNotificationLayout(state.notificationWidth, it, state.notificationY, state.notificationDuration)
                }
                CompactSlider("Y 纵向", state.notificationY,
                    0..(NotificationConfig.CANVAS_H - NotificationConfig.bubbleHeight(state.notificationFontSize))
                        .coerceAtLeast(0), unit = " px") {
                    service.setNotificationLayout(state.notificationWidth, state.notificationX, it, state.notificationDuration)
                }
                Text("气泡独立叠加在 544×512 仪表画布上：X 向右、Y 向下为正，左上角为原点，"
                        + "坐标只在本画布内生效，与边距 / 缩放 / 位移等画面调节完全无关。"
                        + "调字号/颜色/背景/位置时预览与仪表同步变化。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    // 外观设置放在预览下面，可点箭头收起/展开。
    item {
        var appearanceExpanded by remember { mutableStateOf(true) }
        CollapsibleGroup("外观（字号 / 颜色 / 背景 / 长度 / 时长）", "点击收起", appearanceExpanded,
            { appearanceExpanded = !appearanceExpanded }) {
        // 字号
        CompactSlider("字体大小", state.notificationFontSize, 16..48, unit = " px") {
            service.setNotificationFont(it, state.notificationTextColor)
        }
        Rule()
        // 文字颜色
        Column(Modifier.padding(vertical = 8.dp)) {
            Text("字体颜色", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NotificationConfig.COLOR_PRESETS.forEachIndexed { index, argb ->
                    val selected = state.notificationTextColor == argb
                    Box(
                        Modifier.size(36.dp)
                            .background(UiColor(argb), RoundedCornerShape(50))
                            .clickable { service.setNotificationFont(state.notificationFontSize, argb) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Icon(Icons.Outlined.CheckCircle, "已选",
                            tint = UiColor(0xFF101820), modifier = Modifier.size(20.dp))
                    }
                }
            }
            Text(NotificationConfig.COLOR_NAMES[NotificationConfig.COLOR_PRESETS.indexOfFirst {
                it == state.notificationTextColor
            }.coerceAtLeast(0)], style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Rule()
        // 背景颜色
        Column(Modifier.padding(vertical = 8.dp)) {
            Text("气泡背景颜色", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NotificationConfig.BG_COLOR_PRESETS.forEach { argb ->
                    val selected = state.notificationBgColor == argb
                    Box(
                        Modifier.size(36.dp)
                            .background(UiColor(argb), RoundedCornerShape(10.dp))
                            .clickable { service.setNotificationBg(argb, state.notificationBgAlpha) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Icon(Icons.Outlined.CheckCircle, "已选",
                            tint = UiColor.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Text(NotificationConfig.BG_COLOR_NAMES[NotificationConfig.BG_COLOR_PRESETS.indexOfFirst {
                it == state.notificationBgColor
            }.coerceAtLeast(0)], style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Rule()
        // 背景透明度（用百分比显示，内部换算成 0..255）
        CompactSlider("背景透明度", state.notificationBgAlpha * 100 / 255, 0..100, unit = "%") { pct ->
            service.setNotificationBg(state.notificationBgColor, pct * 255 / 100)
        }
        Rule()
        // 气泡长度
        CompactSlider("气泡长度", state.notificationWidth,
            NotificationConfig.MIN_WIDTH..NotificationConfig.CANVAS_W - 16, unit = " px") { w ->
            service.setNotificationLayout(
                w, state.notificationX.coerceAtMost(NotificationConfig.CANVAS_W - w),
                state.notificationY, state.notificationDuration)
        }
        Rule()
        // 显示时长
            CompactSlider("每条显示时长", state.notificationDuration, 3..NotificationConfig.MAX_DURATION,
                unit = " 秒") {
                service.setNotificationLayout(state.notificationWidth, state.notificationX, state.notificationY, it)
            }
        }
    }

    // 说明文字（测试气泡已删除：实时预览里的示例气泡常驻，无需手动触发）。
    item {
        Text(
            "说明：气泡叠加在 CarLife 投屏画面之上，仪表端无需改动。文字过长时自动水平滚动。" +
                "通知内容仅在本地处理并投送到你的仪表，不上传任何服务器。" +
                "iOS 系统无读取其他应用通知的公开接口，故仅 Android 支持。",
            Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
}

/**
 * App 白名单选择器：底部弹出式面板，默认约 62% 高度，上滑铺满全屏，下滑到底关闭。
 * 已选应用置顶；按 A-Z 分组（中文名取拼音首字母）；右侧字母检索条点击跳转。
 */
/**
 * App 白名单选择器：独立全屏页面（走导航返回），不是底部弹层。
 * 已选应用置顶；按 A-Z 分组（中文名取拼音首字母）；右侧字母检索条可滑动，点击/拖动跳转并高亮当前字母。
 */
@Composable
private fun AppPickerPage(
    service: ProjectionService,
    state: ProjectionState,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var apps by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) { AppPickerData.loadInstalledApps(context) }
        apps = loaded
        loading = false
    }

    val selectedSet = state.notificationWhitelist
    fun toggle(pkg: String) {
        val next = if (pkg in selectedSet) selectedSet - pkg else selectedSet + pkg
        service.setNotificationWhitelist(next)
    }

    val filtered = apps.filter {
        query.isBlank() || it.label.contains(query, ignoreCase = true) ||
            it.pkg.contains(query, ignoreCase = true)
    }
    val selectedApps = filtered.filter { it.pkg in selectedSet }.sortedBy { it.label }
    val others = filtered.filter { it.pkg !in selectedSet }
    val sections = AppPickerData.sectionIndex(others)
    val listState = rememberLazyListState()

    // 每个字母分组在 LazyColumn 中的起始索引（含置顶区与前面分组的偏移）。
    fun indexOfLetter(letter: String): Int {
        var index = 0
        if (selectedApps.isNotEmpty()) index += selectedApps.size + 2 // 标题 + 条目 + 分隔
        for (l in sections) {
            if (l == letter) return index
            index += 1 + others.count { it.initial == l }
        }
        return index
    }

    // 当前滚动位置所在的字母（含置顶★），用于右侧检索条高亮。
    val currentLetter by remember {
        derivedStateOf {
            val idx = listState.firstVisibleItemIndex
            var remaining = idx
            if (selectedApps.isNotEmpty()) {
                val selectedEnd = selectedApps.size + 2
                if (idx < selectedEnd) return@derivedStateOf "★"
                remaining -= selectedEnd
            }
            for (l in sections) {
                val count = others.count { it.initial == l }
                if (remaining <= count) return@derivedStateOf l
                remaining -= count + 1 // 该分组的标题行
            }
            sections.lastOrNull() ?: ""
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("已选 ${selectedSet.size}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton(onClick = { service.setNotificationWhitelist(emptySet()) }) { Text("清空") }
            TextButton(onClick = onClose) { Text("完成") }
        }
        Text("勾选的应用通知会显示在仪表上；未选任何应用时默认转发全部。已选应用自动置顶。",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.OutlinedTextField(
            value = query, onValueChange = { query = it },
            label = { Text("搜索应用名称（中英文）") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )

        if (loading) {
            Box(Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(state = listState,
                    modifier = Modifier.fillMaxSize().padding(end = 30.dp)) {
                    if (selectedApps.isNotEmpty()) {
                        item(key = "header_selected") {
                            Text("已选择（置顶）", Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium, color = Blue)
                        }
                        items(selectedApps, key = { "sel_" + it.pkg }) { app ->
                            AppRow(app, true) { toggle(app.pkg) }
                        }
                        item(key = "divider_selected") {
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        }
                    }
                    sections.forEach { letter ->
                        item(key = "letter_" + letter) {
                            Text(letter, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium, color = Blue)
                        }
                        items(others.filter { it.initial == letter }.sortedBy { it.label },
                            key = { "app_" + it.pkg }) { app ->
                            AppRow(app, false) { toggle(app.pkg) }
                        }
                    }
                    item(key = "tail_spacer") { Spacer(Modifier.height(24.dp)) }
                }
                // 右侧 A-Z 检索条：可上下滑动；当前字母高亮；点击/拖动定位。
                val letters = buildList {
                    if (selectedApps.isNotEmpty()) add("★")
                    addAll(sections)
                }
                Column(
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                        .width(30.dp)
                        .verticalScroll(rememberScrollState())
                        .pointerInput(letters) {
                            detectVerticalDragGestures(
                                onDragStart = { offset -> jumpToLetter(offset.y, size.height, letters, listState, scope, ::indexOfLetter) },
                                onVerticalDrag = { change, _ ->
                                    change.consume()
                                    jumpToLetter(change.position.y, size.height, letters, listState, scope, ::indexOfLetter)
                                },
                            )
                        },
                    verticalArrangement = Arrangement.Center,
                ) {
                    letters.forEach { letter ->
                        val active = letter == currentLetter
                        Box(
                            Modifier.fillMaxWidth().height(22.dp)
                                .background(
                                    if (active) Blue.copy(alpha = .22f) else UiColor.Transparent,
                                    RoundedCornerShape(6.dp),
                                )
                                .clickable {
                                    scope.launch {
                                        val idx = if (letter == "★") 0 else indexOfLetter(letter)
                                        listState.animateScrollToItem(idx.coerceAtLeast(0))
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(letter,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) Blue else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** 拖动右侧字母条时，按落点 y 计算字母并跳转列表。 */
private fun jumpToLetter(
    y: Float, height: Int, letters: List<String>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    scope: kotlinx.coroutines.CoroutineScope,
    indexOfLetter: (String) -> Int,
) {
    if (letters.isEmpty() || height <= 0) return
    val idx = (y / height * letters.size).toInt().coerceIn(0, letters.lastIndex)
    val letter = letters[idx]
    scope.launch {
        val target = if (letter == "★") 0 else indexOfLetter(letter)
        listState.scrollToItem(target.coerceAtLeast(0))
    }
}

@Composable
private fun AppRow(app: AppInfo, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 应用名称/包名在左；勾选框在右，更符合列表多选的操作习惯。
        Column(Modifier.weight(1f)) {
            Text(app.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(app.pkg, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Icon(
            Icons.Outlined.CheckCircle,
            contentDescription = if (checked) "已选" else "未选",
            tint = if (checked) Blue else MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(24.dp),
        )
    }
}
