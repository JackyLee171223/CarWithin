package com.cfmoto.carwithin

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DangerColor = Color(0xFFEF4444)

/** 主页卡片与设置面板之间的轻量刷新信号：车型/颜色切换后自增，触发主页重读车图与场景。 */
object VehicleBus {
    val bikeVersion = mutableIntStateOf(0)
    fun bump() { bikeVersion.intValue++ }
    /** 回到前台（MainActivity.onResume）时自增，触发车况卡片重新拉取最新数据。 */
    val refreshTick = mutableIntStateOf(0)
    fun requestRefresh() { refreshTick.intValue++ }
}

/**
 * 主页车况卡片：只单纯展示车况数据（含刷新）。
 * 账号 / 车名 / 插件主题等配置已移至设置页的「车况设置」展开栏（见 VehicleSettingsPanel）。
 */
/** Scriptable 影棚卡片配色（与桌面插件一致）。 */
private val StudioBg = Color(0xFF101216)
private val StudioInk = Color(0xFFF4F1EA)
private val StudioInk2 = Color(0x8CF4F1EA.toInt())
private val StudioInk3 = Color(0x52F4F1EA.toInt())
private val StudioGold = Color(0xFFD6B26E)
private val StudioGreen = Color(0xFF63D6A2)
private val StudioRed = Color(0xFFFF6A55)

/**
 * 主页车况卡片：一比一复刻 Scriptable「CFMOTO · Atelier」影棚场景。
 * 场景图（影棚渐变 + 石雕 CFMOTO 字 + 车 + 倒影 + 冷光 + 接地阴影）铺底，
 * 暖白金文字层叠加其上；账号 / Token / 车名 / 主题配置仍在设置页。
 */
@Composable
fun VehicleCardGroup() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(CfMotoApi.getToken(context)) }
    var data by remember { mutableStateOf(CfMotoApi.loadCache(context)) }
    var carBitmap by remember { mutableStateOf(CfMotoApi.getCarImage(context)) }
    var sceneImage by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var lastFetchAt by remember { mutableStateOf(0L) }

    suspend fun refresh(force: Boolean = false) {
        // 首次进入组合 + 回前台 onResume 会连续触发，15 秒内合并成一次；手动点刷新强制拉。
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && now - lastFetchAt < 15_000L) return
        lastFetchAt = now
        loading = true
        error = null
        try {
            val d = withContext(Dispatchers.IO) { CfMotoApi.fetchVehicleData(context) }
            data = d
            // 车图只在登录/换账号时拉取一次（见 VehicleSettingsPanel.refresh），
            // 常规车况刷新只读本地缓存，避免每次刷新都下载图片费电耗流量。
            carBitmap = CfMotoApi.getCarImage(context)
            VehicleBus.bump()
            WidgetCommon.refreshAll(context)
        } catch (e: Exception) {
            error = e.message ?: "获取失败"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        if (token.isNotBlank()) refresh()
    }

    // 回到前台（含从系统设置返回）时重新拉取服务器数据，保证总里程等字段及时更新。
    val refreshTick = VehicleBus.refreshTick.intValue
    LaunchedEffect(refreshTick) {
        if (refreshTick > 0 && token.isNotBlank()) refresh()
    }

    // 后台合成影棚场景图（上万次 Canvas 绘制），不阻塞主线程；失败降级为纯色底。
    // 主页大卡片用 large 场景：车完整居中 + 石雕 CFMOTO 字 + 镜面倒影，对齐参考图。
    // bikeVersion 变化时（设置里切换车型/颜色）重读车图并重合成场景。
    val bikeVersion = VehicleBus.bikeVersion.intValue
    LaunchedEffect(bikeVersion) {
        carBitmap = CfMotoApi.getCarImage(context)
        sceneImage = withContext(Dispatchers.IO) {
            try {
                SceneComposer.getScene(context, "card", carBitmap, CfMotoApi.carStamp(context))?.asImageBitmap()
            } catch (_: Exception) { null }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("车况", Modifier.padding(horizontal = 12.dp),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (token.isBlank()) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                Text("请到「设置 → 我的车辆 → 车况设置」登录春风账号后查看车况。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                    modifier = Modifier.padding(16.dp))
            }
            return@Column
        }

        // 影棚大卡片本体：严格对齐 Scriptable 大卡片（4×4）——
        // 顶部车名/副标/在线状态，中部车完整居中（场景层），底部三栏数据 + 里程计 + 最近骑行。
        Box(
            Modifier.fillMaxWidth().height(340.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(StudioBg)
        ) {
            // large 场景铺底：影棚渐变 + 石雕 CFMOTO 字 + 车 + 镜面倒影 + 冷光 + 接地阴影
            sceneImage?.let { img ->
                Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            // 顶部/底部压暗蒙层：让车从中部透出，文字落在上下暗部，完整车图不被裁切
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color(0xE8080A0E),
                        0.24f to Color(0x4D080A0E),
                        0.48f to Color(0x00080A0E),
                        0.62f to Color(0x8C080A0E),
                        1f to Color(0xF2080A0E),
                    )
                )
            )

            Column(
                Modifier.fillMaxSize().padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // 顶部：车名 + 副标（左）/ 在线状态 + 上报时间 + 刷新（右）
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(CfMotoApi.displayName(context, data?.vehicleType).ifBlank { "春风车况" },
                            color = StudioInk, fontWeight = FontWeight.Bold, fontSize = 17.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("CFMOTO", color = StudioGold, fontSize = 9.sp, maxLines = 1)
                    }
                    val online = data?.online == true
                    val signalText = data?.signal.orEmpty()
                    val lastUpdateText = data?.lastUpdate.orEmpty()
                    // 同时显示服务器上报时间与本次 App 拉取时间：
                    // 拉取时间是新的、上报时间是旧的 ⇒ 车机/服务器尚未上报新里程（不是 App 没刷新）。
                    val fetchedText = (data?.fetchedAt ?: 0L).let { ts ->
                        if (ts > 0) SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts)) else ""
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            (if (online) "● 在线" else "○ 离线") + (if (signalText.isNotBlank()) " · $signalText" else ""),
                            color = if (online) StudioGreen else StudioRed, fontSize = 9.sp, maxLines = 1)
                        Text(
                            buildString {
                                append(if (lastUpdateText.isNotBlank()) "上报 " + shortStamp(lastUpdateText) else "等待上报")
                                if (fetchedText.isNotBlank()) append(" · 拉取 $fetchedText")
                            },
                            color = StudioInk3, fontSize = 8.sp, maxLines = 1)
                    }
                    IconButton(onClick = { scope.launch { refresh(force = true) } }, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Outlined.Refresh, "刷新车况", tint = StudioInk2,
                            modifier = Modifier.size(16.dp))
                    }
                }

                val d = data
                if (d == null) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        if (loading) CircularProgressIndicator(color = StudioGold)
                        else Text("暂无车况数据，点右上角刷新", color = StudioInk2, fontSize = 12.sp)
                    }
                } else {
                    // 中部留白：让场景图里的车完整展示
                    Spacer(Modifier.weight(1f))

                    // 三栏关键数据：续航 / 油量 / 电压（等宽 + 竖线分隔，均匀分布）
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            Text("续航  RANGE", color = StudioInk3, fontSize = 8.sp, maxLines = 1)
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(d.mileage.ifBlank { "—" }, color = StudioInk, fontWeight = FontWeight.Light,
                                    fontSize = 32.sp, maxLines = 1)
                                Text(" km", color = StudioInk2, fontSize = 9.sp, modifier = Modifier.padding(bottom = 4.dp))
                            }
                        }
                        Box(Modifier.width(1.dp).height(34.dp).background(Color(0x17FFFFFF)))
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("油量  FUEL", color = StudioInk3, fontSize = 8.sp, maxLines = 1)
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(if (d.isFuel) "${d.remainingOil}/${d.totalOilNum}" else "${d.soc}%",
                                    color = if (d.isFuel && (d.remainingOil.toIntOrNull() ?: 99) <= 1) StudioRed else StudioGold,
                                    fontWeight = FontWeight.Light, fontSize = 32.sp, maxLines = 1)
                                Text(if (d.isFuel) " 格" else "", color = StudioInk2, fontSize = 9.sp,
                                    modifier = Modifier.padding(bottom = 4.dp))
                            }
                        }
                        Box(Modifier.width(1.dp).height(34.dp).background(Color(0x17FFFFFF)))
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("电压  VOLT", color = StudioInk3, fontSize = 8.sp, maxLines = 1)
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(d.voltage.ifBlank { "—" }, color = StudioInk, fontWeight = FontWeight.Light,
                                    fontSize = 32.sp, maxLines = 1)
                                Text(" v", color = StudioInk2, fontSize = 9.sp, modifier = Modifier.padding(bottom = 4.dp))
                            }
                        }
                    }

                    Spacer(Modifier.height(2.dp))
                    // 里程计：总里程（翻牌格子）+ 本月（与桌面 4×4 完全一致：无油格条）
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            Text("总里程  ODOMETER", color = StudioInk3, fontSize = 8.sp, maxLines = 1)
                            Spacer(Modifier.height(3.dp))
                            StudioOdometer(d.totalMileage)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("本月  MONTH", color = StudioInk3, fontSize = 8.sp, maxLines = 1)
                            Text("${d.monthMileage.ifBlank { "—" }} km", color = StudioInk, fontSize = 15.sp, maxLines = 1)
                        }
                    }

                    // 最近骑行条（与桌面 4×4 完全一致：label+日期同一行，数字+km+地址同一行）
                    Spacer(Modifier.height(2.dp))
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(Color(0x0BFFFFFF)).padding(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("最近骑行  LAST RIDE", color = StudioInk3, fontSize = 8.sp, maxLines = 1)
                            Spacer(Modifier.weight(1f))
                            Text(if (d.rideDate.isNotBlank()) shortDate(d.rideDate) else "—",
                                color = StudioInk2, fontSize = 9.sp, maxLines = 1)
                        }
                        Spacer(Modifier.height(2.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                            Text(if (d.rideDate.isNotBlank()) d.rideDistance else "—",
                                color = StudioGold, fontWeight = FontWeight.Light,
                                fontSize = 24.sp, maxLines = 1)
                            Text(" km", color = StudioInk2, fontSize = 9.sp,
                                modifier = Modifier.padding(bottom = 3.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (d.rideDate.isNotBlank()) d.rideAddr.ifBlank { "—" } else "暂无骑行记录",
                                color = StudioInk2, fontSize = 10.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(bottom = 3.dp)
                            )
                        }
                    }
                }
            }
        }

        error?.let {
            Text(it, color = DangerColor, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 上报时间压缩：2026-12-21 15:30:00 → 12.21 15:30。 */
private fun shortStamp(s: String): String {
    val m = Regex("(\\d{4})[-\\ /](\\d{1,2})[-\\ /](\\d{1,2})[ T](\\d{1,2}):(\\d{2})").find(s)
    return m?.let { "${it.groupValues[2].toInt()}.${it.groupValues[3].toInt()} ${it.groupValues[4]}:${it.groupValues[5]}" }
        ?: s.take(16)
}

/** 最近骑行日期压缩：2026-12-18 10:14 → 12.18 10:14。 */
private fun shortDate(s: String): String {
    val m = Regex("(\\d{4})[-\\ /](\\d{1,2})[-\\ /](\\d{1,2})[ T](\\d{1,2}):(\\d{2})").find(s)
    return m?.let { "${it.groupValues[2].toInt()}.${it.groupValues[3].toInt()}  ${it.groupValues[4]}:${it.groupValues[5]}" }
        ?: s.take(16)
}

/**
 * 翻牌式里程表：整数 4 位 + 小数点 + 小数 1 位，每位一个深色格子，
 * 对齐 Scriptable 原版 odometer（整数暖白、小数与点香槟金）。
 */
@Composable
private fun StudioOdometer(value: String) {
    val odo = value.ifBlank { "0" }
    // 整数部分至少 4 位；里程超过 9999 时自动多显示一位（最多 5 位，摩托总里程 6 位无实际意义）
    val intRaw = odo.substringBefore('.')
    val intWidth = intRaw.length.coerceIn(4, 5)
    val intPart = intRaw.takeLast(intWidth).padStart(intWidth, ' ')
    val decPart = if (odo.contains('.')) odo.substringAfter('.').take(1) else "0"
    val intChars = intPart.toCharArray().toList()
    val digits: List<Char> = intChars + listOf('.', decPart[0])
    Row(verticalAlignment = Alignment.Bottom) {
        digits.forEachIndexed { i, ch ->
            if (ch == '.') {
                Text(".", color = StudioGold, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                    modifier = Modifier.padding(horizontal = 1.dp))
            } else {
                Box(
                    Modifier.width(20.dp).height(24.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0x14FFFFFF)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (ch == ' ') "" else ch.toString(),
                        color = if (i >= intWidth) StudioGold else StudioInk,
                        fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
            if (i < digits.size - 1) Spacer(Modifier.width(2.dp))
        }
        Text(" km", color = StudioInk2, fontSize = 9.sp, modifier = Modifier.padding(bottom = 4.dp, start = 3.dp))
    }
}

/** 影棚风格油量分格：香槟金点亮 / 低油红，暗格白色 9%。 */
@Composable
private fun StudioOilCells(lit: Int, low: Boolean) {
    val litCells = lit.coerceIn(0, 6)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(6) { i ->
            Box(Modifier.weight(1f).height(7.dp).clip(RoundedCornerShape(2.dp))
                .background(if (i < litCells) (if (low) StudioRed else StudioGold) else Color(0x17FFFFFF)))
        }
    }
}

/**
 * 设置页「车况设置」展开栏内容：账号 / Token、车名、插件主题。
 * 改动后即时刷新桌面小组件与缓存。
 */
@Composable
fun VehicleSettingsPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(CfMotoApi.getToken(context)) }
    var data by remember { mutableStateOf(CfMotoApi.loadCache(context)) }
    var customName by remember { mutableStateOf(CfMotoApi.getCustomName(context)) }
    var showLogin by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }

    val nameColor = MaterialTheme.colorScheme.primary
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant

    suspend fun refresh() {
        try {
            withContext(Dispatchers.IO) { CfMotoApi.fetchVehicleData(context) }
            withContext(Dispatchers.IO) { CfMotoApi.refreshCarImage(context) }
            data = CfMotoApi.loadCache(context)
            VehicleBus.bump()
            WidgetCommon.refreshAll(context)
        } catch (_: Exception) {
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (token.isBlank()) "未登录 · 登录后可查看车况" else "已登录 · ${CfMotoApi.displayName(context, data?.vehicleType)}",
            color = textColor, fontSize = 12.sp,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { showLogin = true }, modifier = Modifier.height(32.dp)) {
                Text(if (token.isBlank()) "登录 / 粘贴 Token" else "更换账号 / 管理 Token",
                    color = nameColor, fontSize = 12.sp)
            }
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = { showRename = true }, modifier = Modifier.height(32.dp)) {
                Text("修改车名", color = nameColor, fontSize = 12.sp)
            }
        }
    }

    if (showRename) {
        RenameDialog(
            current = customName,
            suggested = CfMotoApi.mapVehicleName(data?.vehicleType),
            onDismiss = { showRename = false },
            onSave = { name ->
                CfMotoApi.saveCustomName(context, name)
                customName = name.trim()
                showRename = false
                VehicleBus.bump()          // 触发主页卡片重组，立即刷新车名
                WidgetCommon.refreshAll(context)
            },
            onClear = {
                CfMotoApi.saveCustomName(context, "")
                customName = ""
                showRename = false
                VehicleBus.bump()
                WidgetCommon.refreshAll(context)
            },
        )
    }

    if (showLogin) {
        LoginDialog(
            currentToken = token,
            onDismiss = { showLogin = false },
            onToken = { t ->
                CfMotoApi.saveToken(context, t)
                token = t
                data = null
                showLogin = false
                scope.launch { refresh() }
            },
            onLogin = { phone, pw ->
                try {
                    withContext(Dispatchers.IO) { CfMotoApi.loginByPhone(context, phone, pw) }
                    token = CfMotoApi.getToken(context)
                    data = null
                    showLogin = false
                    scope.launch { refresh() }
                    null
                } catch (e: Exception) {
                    e.message ?: "登录失败"
                }
            },
        )
    }
}

/** 登录对话框：密码登录 / 粘贴 Token 两种方式。 */
@Composable
private fun LoginDialog(
    currentToken: String,
    onDismiss: () -> Unit,
    onToken: (String) -> Unit,
    onLogin: suspend (String, String) -> String?, // 返回错误信息，null 表示成功
) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(if (currentToken.isNotBlank()) 1 else 0) }
    var phone by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var tokenInput by remember { mutableStateOf(currentToken) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("春风车况登录", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { tab = 0 }) {
                        Text("密码登录", color = if (tab == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { tab = 1 }) {
                        Text("粘贴 Token", color = if (tab == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (tab == 0) {
                    OutlinedTextField(value = phone, onValueChange = { phone = it },
                        label = { Text("手机号") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = password, onValueChange = { password = it },
                        label = { Text("登录密码") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("使用春风 App 注册手机号与登录密码（非短信验证码）。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    OutlinedTextField(value = tokenInput, onValueChange = { tokenInput = it },
                        label = { Text("Cookie / Token") }, minLines = 3, maxLines = 5,
                        placeholder = { Text("ticket=TK-...; user_id=...") }, modifier = Modifier.fillMaxWidth())
                    Text("从抓包工具复制完整 Cookie 整串粘贴，需包含 ticket 和 user_id。", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                err?.let { Text(it, color = DangerColor, fontSize = 12.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(onClick = {
                        if (busy) return@Button
                        busy = true
                        err = null
                        scope.launch {
                            if (tab == 1) {
                                if (tokenInput.isNotBlank()) onToken(tokenInput)
                                else { err = "Token 不能为空"; busy = false }
                            } else {
                                if (phone.isBlank() || password.isBlank()) {
                                    err = "请输入手机号和密码"; busy = false
                                } else {
                                    val e = onLogin(phone.trim(), password)
                                    if (e != null) { err = e; busy = false }
                                }
                            }
                        }
                    }, modifier = Modifier.weight(1f), enabled = !busy) {
                        Text(if (busy) "处理中…" else "确定")
                    }
                }
            }
        }
    }
}

/** 修改车辆展示名称：可自定义，也可一键还原为代号映射名。 */
@Composable
private fun RenameDialog(
    current: String,
    suggested: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
) {
    var name by remember { mutableStateOf(current) }
    val nameColor = MaterialTheme.colorScheme.primary
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("车辆名称", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(value = name, onValueChange = { name = it },
                    label = { Text("自定义名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("接口代号会自动映射：cf400-10 → 450CLC，cf400-15 → 450CLC AMT。留空则使用映射名。",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { name = suggested }, modifier = Modifier.height(30.dp)) {
                    Text("填入映射名「$suggested」", color = nameColor, fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onClear, modifier = Modifier.weight(1f)) { Text("还原默认") }
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(onClick = { onSave(name) }, modifier = Modifier.weight(1f)) { Text("保存") }
                }
            }
        }
    }
}
