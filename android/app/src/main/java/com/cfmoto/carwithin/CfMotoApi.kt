package com.cfmoto.carwithin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/**
 * 春风 CFMOTO 车况数据层。
 *
 * 从 iOS Scriptable 脚本 (CFMOTO 卡片脚本.js) 1:1 移植：
 *   签名  sign = md5(sha1(sortQuery + param + APP_SECRET))
 *   GET   /cfmotoservervehicle/app/vehicle/mine          取 deviceId + 车辆图
 *   GET   /cfmotoservervehicle/app/vehicle/detail/v1     取车况
 *   POST  /cfmotoservermall/user/loginByPhone/           手机号+密码登录
 *
 * 全部为同步网络调用，调用方需在后台线程执行。token / deviceId / 车况缓存 / 车辆图
 * 存在 SharedPreferences 与 filesDir，App 与桌面小组件同进程可直接复用。
 */
object CfMotoApi {
    const val BASE = "https://c.cfmoto.com"
    const val APP_ID = "gxNLnk9s"
    const val APP_SECRET = "6111dac838d2f918347c5bb739483215e4eeb62a"
    const val UA = "MOBILE|Android|12|KLICEN_APP|5.9.13| (Linux; U; Android 13; REDMI K60 PRO)|1080*2588||100"

    private const val PREFS = "cfmoto_vehicle"
    private const val K_TOKEN = "token"
    private const val K_DEVICE = "device_id"
    private const val K_CACHE = "vehicle_cache_json"
    private const val K_CUSTOM_NAME = "custom_vehicle_name"
    private const val K_WIDGET_THEME = "widget_theme"
    private const val K_SHOW_VEHICLE = "show_vehicle_card"
    private const val CAR_IMG = "car_thumb.jpg"

    // ---------------- 数据模型 ----------------
    data class VehicleData(
        val vehicleType: String = "春风摩托",
        val online: Boolean = false,
        val signal: String = "",
        val isFuel: Boolean = true,
        val remainingOil: String = "",
        val totalOilNum: String = "",
        val oilDisplay: String = "",
        val oilPercent: Int = 0,
        val soc: String = "",
        val voltage: String = "",
        val voltageDisplay: String = "",
        val mileage: String = "",
        val powerUseAvg: String = "",
        val totalMileage: String = "",
        val monthMileage: String = "",
        val rideDate: String = "",
        val rideDistance: String = "",
        val rideAddr: String = "",
        val lastUpdate: String = "",
        val imageUrl: String = "",
        val fetchedAt: Long = 0L,
    )

    class ApiException(message: String) : Exception(message)

    // ---------------- 主页车况卡片开关 ----------------
    /** 是否在软件主页显示车辆详情卡片。默认关闭，需用户在设置里手动打开。 */
    fun isVehicleCardEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_SHOW_VEHICLE, false)

    fun setVehicleCardEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(K_SHOW_VEHICLE, enabled).apply()
    }

    // ---------------- 车辆名称 ----------------
    /** 自定义车辆名称（用户设置，优先级最高）。 */
    fun getCustomName(ctx: Context): String =
        prefs(ctx).getString(K_CUSTOM_NAME, "") ?: ""

    fun saveCustomName(ctx: Context, name: String) {
        prefs(ctx).edit().putString(K_CUSTOM_NAME, name.trim()).apply()
    }

    /** 车型代号 → 友好名称；接口返回的 vehicleType 常见为 cf400-10 / cf400-15 等。 */
    fun mapVehicleName(raw: String?): String {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return "春风摩托"
        val key = s.lowercase().replace(" ", "").replace("_", "-")
        return when {
            key.contains("cf400-10") || key == "cf40010" -> "450CLC"
            key.contains("cf400-15") || key == "cf40015" -> "450CLC AMT"
            key.contains("150sc") || key.contains("150-sc") -> "150SC"
            else -> s
        }
    }

    /** 最终展示名称：自定义名 > 代号映射 > 原值。 */
    fun displayName(ctx: Context, raw: String?): String {
        val custom = getCustomName(ctx)
        return if (custom.isNotBlank()) custom else mapVehicleName(raw)
    }

    // ---------------- 车图：登录后用 token 拉取官方原图 ----------------
    // 不再使用本地 assets 染色图，也不再有车型/颜色选择。
    // 官方图来自接口 vehicle/mine 的 assistantWholeCarPic（3/4 视角透明底 1125×900 原图），
    // 下载到 car_thumb.jpg 作为主页与插件唯一车图源，避免任何抠图/染色失真。

    /**
     * 用 token 从 mine 接口拉取官方整车图 URL 并下载到本地。
     * 登录/刷新时调用：即使 deviceId 已缓存，也重新取一次图片 URL，
     * 保证换账号后车图同步切换。返回是否成功拿到并下载图片。
     */
    fun refreshCarImage(ctx: Context): Boolean {
        val token = getToken(ctx)
        if (token.isBlank()) return false
        // 主动从 mine 接口读取最新官方图 URL（不依赖 deviceId 缓存）
        try {
            val resp = get("/cfmotoservervehicle/app/vehicle/mine", mapOf("position" to "1"), token)
            val code = resp.optString("code", resp.optInt("code", -1).toString())
            if (code == "0" || code == "200") {
                val d = resp.opt("data")
                val item = if (d is org.json.JSONArray) d.optJSONObject(0) else d as? org.json.JSONObject
                val pic = item?.optString("assistantWholeCarPic", "")
                    ?.ifBlank { item?.optString("vehicleTypeImageUrl", "") ?: "" } ?: ""
                if (pic.isNotBlank()) saveImageUrl(ctx, pic)
            }
        } catch (_: Exception) {}
        val url = prefs(ctx).getString("car_image_url", "") ?: ""
        if (url.isBlank()) return false
        // maxSide=1200：官方原图 1125×900 不缩小，保留最高清晰度
        return downloadCarImage(ctx, url, 1200)
    }

    // ---------------- 小组件主题 ----------------
    // light / dark / auto（auto 按时间：7:00-19:00 浅色，其余深色）
    enum class WidgetTheme { LIGHT, DARK }

    fun getWidgetTheme(ctx: Context): String =
        prefs(ctx).getString(K_WIDGET_THEME, "auto") ?: "auto"

    fun saveWidgetTheme(ctx: Context, theme: String) {
        prefs(ctx).edit().putString(K_WIDGET_THEME, theme).apply()
    }

    fun resolveWidgetTheme(ctx: Context): WidgetTheme {
        // 已放弃浅色版：插件固定深色影棚风格。保留函数以兼容既有调用点。
        return WidgetTheme.DARK
    }

    // ---------------- 签名 ----------------
    private fun sha1(s: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun md5(s: String): String {
        val d = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun randomString(n: Int): String {
        val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        return (1..n).map { chars[Random.nextInt(chars.length)] }.joinToString("")
    }

    private fun sortQuery(params: Map<String, String>): String =
        params.keys.sorted().joinToString("&") { "$it=${params[it]}" }

    private data class SignHeaders(val map: Map<String, String>)

    private fun buildSign(signStr: String): SignHeaders {
        val nonce = randomString(16) + System.currentTimeMillis().toString()
        val timestamp = System.currentTimeMillis().toString()
        val param = "appId=$APP_ID&nonce=$nonce&timestamp=$timestamp"
        val sign = md5(sha1(signStr + param + APP_SECRET))
        return SignHeaders(
            mapOf(
                "Cfmoto-X-Sign" to sign,
                "Cfmoto-X-Param" to param,
                "Cfmoto-X-Sign-Type" to "0",
                "appId" to APP_ID,
                "nonce" to nonce,
                "signature" to sign,
                "timestamp" to timestamp,
            )
        )
    }

    private fun baseHeaders(token: String): MutableMap<String, String> = mutableMapOf(
        "cookie" to token,
        "user-agent" to UA,
        "x-app-info" to UA,
        "interfaceversion" to "2",
        "accept" to "application/json",
    )

    // ---------------- HTTP ----------------
    private fun request(method: String, urlStr: String, headers: Map<String, String>, body: String?): String {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.doInput = true
            headers.forEach { conn.setRequestProperty(it.key, it.value) }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw ApiException("HTTP $code: ${text.take(120)}")
            return text
        } finally {
            conn?.disconnect()
        }
    }

    private fun get(path: String, params: Map<String, String>, token: String): JSONObject {
        val query = sortQuery(params)
        val url = if (query.isEmpty()) BASE + path else "$BASE$path?$query"
        val h = buildSign(query).map.toMutableMap()
        h.putAll(baseHeaders(token))
        val resp = request("GET", url, h, null)
        return JSONObject(resp)
    }

    // ---------------- Token ----------------
    fun getToken(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_TOKEN, "") ?: ""

    fun saveToken(ctx: Context, token: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(K_TOKEN, token.trim())
            .remove(K_DEVICE) // 换账号时清掉 deviceId，强制重新走 mine
            .remove(K_CACHE)
            .apply()
    }

    fun hasToken(ctx: Context): Boolean = getToken(ctx).isNotBlank()

    /** 手机号+密码登录，成功返回 cookie 字符串并持久化。 */
    fun loginByPhone(ctx: Context, phone: String, password: String): String {
        val body = "{\"password\":\"${jsonEscape(password)}\",\"phone\":\"${jsonEscape(phone)}\"}"
        val h = buildSign(body).map.toMutableMap()
        h.putAll(baseHeaders(""))
        val resp = request("POST", BASE + "/cfmotoservermall/user/loginByPhone/", h, body)
        val raw = JSONObject(resp)
        val data = raw.optJSONObject("data") ?: raw
        val ticket = data.optString("ticket", raw.optString("ticket", ""))
        val user = data.optJSONObject("user") ?: raw.optJSONObject("user")
        val userId = (user?.optString("user_id", user.optString("id", user.optString("userId", ""))) ?: "")
            .ifEmpty { data.optString("userId", data.optString("user_id", "")) }
        if (ticket.isBlank()) throw ApiException(raw.optString("msg", raw.optString("message", "登录失败 code=${raw.optString("code")}")))
        val cookie = "ticket=$ticket" + (if (userId.isNotBlank()) "; user_id=$userId" else "")
        saveToken(ctx, cookie)
        return cookie
    }

    private fun jsonEscape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

    // ---------------- deviceId ----------------
    private fun getDeviceId(ctx: Context, token: String): String {
        val cached = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_DEVICE, "") ?: ""
        if (normalizeDeviceId(cached).isNotEmpty()) return cached
        // mine 接口重试 4 次，防止车型信息晚同步
        var lastErr: Exception? = null
        repeat(4) { attempt ->
            try {
                val resp = get("/cfmotoservervehicle/app/vehicle/mine", mapOf("position" to "1"), token)
                val code = resp.optString("code", resp.optInt("code", -1).toString())
                if (code != "0" && code != "200") throw ApiException("mine code=$code ${resp.optString("msg", "")}")
                val d = resp.opt("data")
                val item = if (d is JSONArray) d.optJSONObject(0) else d as? JSONObject
                val id = normalizeDeviceId(
                    (item?.optString("deviceId", item.optString("device_id", item.optString("vehicleId", ""))) ?: "")
                )
                if (id.isNotEmpty()) {
                    ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(K_DEVICE, id).apply()
                    val pic = item?.optString("assistantWholeCarPic", item.optString("vehicleTypeImageUrl", "")) ?: ""
                    if (pic.isNotBlank()) saveImageUrl(ctx, pic)
                    return id
                }
                lastErr = ApiException("deviceId 无效")
            } catch (e: Exception) {
                lastErr = e
            }
            if (attempt < 3) Thread.sleep(1200)
        }
        throw lastErr ?: ApiException("无法获取 deviceId")
    }

    private fun normalizeDeviceId(v: String?): String {
        val s = v?.trim() ?: return ""
        if (s.isEmpty() || s == "null" || s == "undefined" || s == "NaN") return ""
        val n = s.toDoubleOrNull() ?: return ""
        return if (n > 0 && n.isFinite()) s else ""
    }

    // ---------------- 车况 ----------------
    fun fetchVehicleData(ctx: Context): VehicleData {
        val token = getToken(ctx)
        if (token.isBlank()) throw ApiException("未登录，请先在车况卡片里登录或粘贴 Token")
        val deviceId = getDeviceId(ctx, token)
        val resp = get(
            "/cfmotoservervehicle/app/vehicle/detail/v1",
            mapOf("deviceId" to deviceId, "type" to "2"),
            token,
        )
        val code = resp.optString("code", resp.optInt("code", -1).toString())
        if (code != "0" && code != "200") {
            // deviceId 可能失效，清掉让它下次重新走 mine
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(K_DEVICE).apply()
            throw ApiException("detail code=$code ${resp.optString("msg", "")}")
        }
        val d = resp.optJSONObject("data") ?: throw ApiException("detail 无 data")
        val data = parseData(d)
        saveCache(ctx, data)
        // 诊断留痕：导出日志里可直接看到服务器本次返回的原始总里程与数据上报时间，
        // 用来区分"车机/服务器没上报新数据"和"App 没拉或没显示"。
        android.util.Log.i("CarWithinVehicle",
            "车况已拉取 totalRideMile=" + data.totalMileage +
                " monthMileage=" + data.monthMileage +
                " dataLastUpdateTime=" + data.lastUpdate +
                " fetchedAt=" + data.fetchedAt)
        return data
    }

    private fun parseData(d: JSONObject): VehicleData {
        val oilCur = d.optString("remainingOil", "")
        val oilTotal = d.optString("totalOilNum", "")
        val pct = try {
            val c = oilCur.toFloat(); val t = oilTotal.toFloat()
            if (t > 0) ((c / t) * 100).toInt().coerceIn(0, 100) else 0
        } catch (_: Exception) { 0 }
        val hist = d.optJSONObject("vehicleRideHistoryListVO")
        val monthM = d.optString("rideMileageMonth", "")
        val monthKm = try {
            val m = monthM.toFloat(); String.format(Locale.getDefault(), "%.1f", m / 1000f)
        } catch (_: Exception) { "" }
        return VehicleData(
            vehicleType = d.optString("vehicleType", "春风摩托"),
            online = d.optString("deviceState", "").equals("ONLINE", true),
            signal = d.optString("gsmRxLevStr", ""),
            isFuel = d.optString("energyType", "1") == "1",
            remainingOil = oilCur,
            totalOilNum = oilTotal,
            oilDisplay = d.optString("remainingOilDisplay", ""),
            oilPercent = pct,
            soc = d.optString("bmsSoc", ""),
            voltage = d.optString("fireVoltage", ""),
            voltageDisplay = d.optString("fireVoltageDisplay", ""),
            mileage = d.optString("hmiRidableMile", ""),
            powerUseAvg = d.optString("powerUseAvg", ""),
            totalMileage = d.optString("totalRideMile", ""),
            monthMileage = monthKm,
            rideDate = hist?.optString("startTime", "") ?: "",
            rideDistance = hist?.let {
                it.optString("dayRideMileage", it.optString("rideMileage", ""))
            } ?: "",
            rideAddr = hist?.optString("endAddr", "") ?: "",
            lastUpdate = d.optString("dataLastUpdateTime", ""),
            imageUrl = if (d.optString("vehicleTypeImageUrl", "").isNotBlank()) d.optString("vehicleTypeImageUrl") else "",
            fetchedAt = System.currentTimeMillis(),
        )
    }

    // ---------------- 缓存 ----------------
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun saveCache(ctx: Context, d: VehicleData) {
        val o = JSONObject().apply {
            put("vehicleType", d.vehicleType); put("online", d.online); put("signal", d.signal)
            put("isFuel", d.isFuel); put("remainingOil", d.remainingOil); put("totalOilNum", d.totalOilNum)
            put("oilDisplay", d.oilDisplay); put("oilPercent", d.oilPercent); put("soc", d.soc)
            put("voltage", d.voltage); put("voltageDisplay", d.voltageDisplay); put("mileage", d.mileage)
            put("powerUseAvg", d.powerUseAvg); put("totalMileage", d.totalMileage); put("monthMileage", d.monthMileage)
            put("rideDate", d.rideDate); put("rideDistance", d.rideDistance); put("rideAddr", d.rideAddr)
            put("lastUpdate", d.lastUpdate); put("imageUrl", d.imageUrl); put("fetchedAt", d.fetchedAt)
        }
        prefs(ctx).edit().putString(K_CACHE, o.toString()).apply()
    }

    fun loadCache(ctx: Context): VehicleData? {
        val s = prefs(ctx).getString(K_CACHE, "") ?: return null
        return try {
            val o = JSONObject(s)
            VehicleData(
                vehicleType = o.optString("vehicleType", "春风摩托"),
                online = o.optBoolean("online"),
                signal = o.optString("signal", ""),
                isFuel = o.optBoolean("isFuel", true),
                remainingOil = o.optString("remainingOil", ""),
                totalOilNum = o.optString("totalOilNum", ""),
                oilDisplay = o.optString("oilDisplay", ""),
                oilPercent = o.optInt("oilPercent"),
                soc = o.optString("soc", ""),
                voltage = o.optString("voltage", ""),
                voltageDisplay = o.optString("voltageDisplay", ""),
                mileage = o.optString("mileage", ""),
                powerUseAvg = o.optString("powerUseAvg", ""),
                totalMileage = o.optString("totalMileage", ""),
                monthMileage = o.optString("monthMileage", ""),
                rideDate = o.optString("rideDate", ""),
                rideDistance = o.optString("rideDistance", ""),
                rideAddr = o.optString("rideAddr", ""),
                lastUpdate = o.optString("lastUpdate", ""),
                imageUrl = o.optString("imageUrl", ""),
                fetchedAt = o.optLong("fetchedAt"),
            )
        } catch (_: Exception) { null }
    }

    // ---------------- 车辆图片 ----------------
    private fun saveImageUrl(ctx: Context, url: String) {
        prefs(ctx).edit().putString("car_image_url", url).apply()
    }

    /** 车图资源版本：车图来源逻辑变更时 +1，强制场景缓存失效。 */
    private const val CAR_ASSET_VERSION = 6L
    // 车图摆正迁移版本：读取本地图时按此版本做一次性摆正，避免重复旋转。
    private const val K_CAR_UPRIGHT = "car_upright_ver"
    private const val CAR_UPRIGHT_VER = 1

    /**
     * 场景缓存 stamp：跟随「官方图 URL + 资源版本」变化。
     * 换账号/官方图更新后，场景会立即重算。
     */
    fun carStamp(ctx: Context): Long {
        val url = prefs(ctx).getString("car_image_url", "") ?: ""
        val f = File(ctx.filesDir, CAR_IMG)
        val imgStamp = if (f.exists()) f.lastModified() else 0L
        val payload = "$url|$imgStamp"
        return (CAR_ASSET_VERSION shl 48) or (payload.hashCode().toLong() and 0xFFFFFFFFL)
    }

    fun getCarImage(ctx: Context): Bitmap? {
        // 唯一车图源：登录后用 token 从接口下载并持久化的官方原图。
        val f = File(ctx.filesDir, CAR_IMG)
        if (!f.exists()) return null
        var bmp = try { BitmapFactory.decodeFile(f.absolutePath) } catch (_: Exception) { null } ?: return null
        // 一次性摆正迁移：早期版本没摆正 / 或只按写死的 11° 旋转过。覆盖安装后
        // 读取本地旧图时按接地点真实角度补正，并写回 + 打标记，保证幂等不重复旋转。
        if ((prefs(ctx).getInt(K_CAR_UPRIGHT, 0) ?: 0) < CAR_UPRIGHT_VER) {
            try {
                val ang = groundTilt(bmp)
                if (kotlin.math.abs(ang) > 1.5f) {
                    val rot = android.graphics.Matrix().apply { setRotate(-ang) }
                    val up = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, rot, true)
                    up.compress(Bitmap.CompressFormat.PNG, 92, f.outputStream())
                    bmp = up
                }
                prefs(ctx).edit().putInt(K_CAR_UPRIGHT, CAR_UPRIGHT_VER).apply()
            } catch (_: Exception) {}
        }
        return bmp
    }

    /** 车图前后轮接地点的连线倾角（度，正=右低）。用于幂等摆正。 */
    private fun groundTilt(img: Bitmap): Float {
        val sw = 120
        val sh = maxOf(8, (sw * img.height.toFloat() / img.width).toInt())
        val small = Bitmap.createScaledBitmap(img, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        val bottom = IntArray(sw) { -1 }
        for (y in 0 until sh) for (x in 0 until sw) {
            if (((px[y * sw + x] ushr 24) and 0xFF) > 150) bottom[x] = y
        }
        val xs = bottom.indices.filter { bottom[it] >= 0 }
        if (xs.size < sw / 4) return 0f
        val x0 = xs.first(); val x1 = xs.last(); val mid = (x0 + x1) / 2
        fun pick(a: Int, b: Int): Pair<Float, Float> {
            var best = -1
            for (x in a..b) if (bottom[x] > best) best = bottom[x]
            var sx = 0; var n = 0
            for (x in a..b) if (bottom[x] >= best - 1) { sx += x; n++ }
            return Pair(sx / n.toFloat(), (best + 1).toFloat())
        }
        val l = pick(x0, mid); val r = pick(mid + 1, x1)
        val dx = r.first - l.first; val dy = r.second - l.second
        return if (kotlin.math.abs(dx) < 1f) 0f
        else Math.toDegrees(Math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
    }

    /** 下载车辆图并缩到最长边 <= maxSide，存到 filesDir。返回是否成功。 */
    fun downloadCarImage(ctx: Context, url: String, maxSide: Int = 900): Boolean {
        val src = when {
            url.startsWith("data:") -> {
                val i = url.indexOf("base64,")
                if (i < 0) return false
                try { android.util.Base64.decode(url.substring(i + 7), android.util.Base64.DEFAULT) } catch (_: Exception) { return false }
            }
            url.startsWith("http") -> {
                var conn: HttpURLConnection? = null
                try {
                    conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 10000; conn.readTimeout = 10000
                    conn.inputStream.use { it.readBytes() }
                } catch (_: Exception) { return false } finally { conn?.disconnect() }
            }
            else -> {
                try { android.util.Base64.decode(url, android.util.Base64.DEFAULT) } catch (_: Exception) { return false }
            }
        }
        var bmp = try { BitmapFactory.decodeByteArray(src, 0, src.size) } catch (_: Exception) { return false } ?: return false
        // 官方 assistantWholeCarPic 是右高左低的俯视 3/4，车身明显倾斜（前后轮接地相差约11°）。
        // 顺时针旋转 11° 让前后轮落在同一水平线，接近官方 App 首页那种水平车视角。
        try {
            val rot = android.graphics.Matrix().apply { setRotate(11f) }
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, rot, true)
        } catch (_: Exception) {}
        val m = maxOf(bmp.width, bmp.height)
        if (m > maxSide) {
            val k = maxSide.toFloat() / m
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true)
        }
        return try {
            File(ctx.filesDir, CAR_IMG).outputStream().use {
                bmp.compress(Bitmap.CompressFormat.PNG, 92, it)
            }
            true
        } catch (_: Exception) { false }
    }
}
