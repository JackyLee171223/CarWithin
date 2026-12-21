import Foundation
import UIKit
import CryptoKit

/// 春风 CFMOTO 车况数据层（Android CfMotoApi.kt 1:1 移植）。
/// 签名 sign = md5(sha1(sortQuery + param + APP_SECRET))。
/// 数据 / 车图 / 场景缓存全部写入 App Group 共享容器，供主页卡片与桌面 Widget 复用。
enum CfMotoApi {
    static let base = "https://c.cfmoto.com"
    static let appId = "gxNLnk9s"
    static let appSecret = "6111dac838d2f918347c5bb739483215e4eeb62a"
    static let ua = "MOBILE|Android|12|KLICEN_APP|5.9.13| (Linux; U; Android 13; REDMI K60 PRO)|1080*2588||100"

    /// App Group：主 App 与 Widget 共享 UserDefaults / 文件。
    static let appGroup = "group.com.cfmoto.carwithin.cfvehicle"
    static let prefs = UserDefaults(suiteName: appGroup) ?? .standard

    private enum K {
        static let token = "token"
        static let device = "device_id"
        static let cache = "vehicle_cache_json"
        static let customName = "custom_vehicle_name"
        static let carImageUrl = "car_image_url"
        static let carUpright = "car_upright_ver"
        static let showVehicle = "show_vehicle_card"
    }
    static let carImageName = "car_thumb.png"

    // MARK: - 数据模型
    struct VehicleData: Codable {
        var vehicleType: String = "春风摩托"
        var online: Bool = false
        var signal: String = ""
        var isFuel: Bool = true
        var remainingOil: String = ""
        var totalOilNum: String = ""
        var oilDisplay: String = ""
        var oilPercent: Int = 0
        var soc: String = ""
        var voltage: String = ""
        var voltageDisplay: String = ""
        var mileage: String = ""
        var powerUseAvg: String = ""
        var totalMileage: String = ""
        var monthMileage: String = ""
        var rideDate: String = ""
        var rideDistance: String = ""
        var rideAddr: String = ""
        var lastUpdate: String = ""
        var imageUrl: String = ""
        var fetchedAt: Int64 = 0
    }

    struct ApiError: Error, CustomStringConvertible {
        let message: String
        var description: String { message }
        init(_ m: String) { message = m }
    }

    // MARK: - 共享容器路径
    static func containerDir() -> URL {
        if let u = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup) {
            try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
            return u
        }
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let u = docs.appendingPathComponent("cfvehicle", isDirectory: true)
        try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
        return u
    }
    static func carImageURL() -> URL { containerDir().appendingPathComponent(carImageName) }

    // MARK: - 主页卡片开关（默认开启，新装用户直接能看到车况卡片）
    static func isVehicleCardEnabled() -> Bool {
        guard prefs.object(forKey: K.showVehicle) != nil else { return true }
        return prefs.bool(forKey: K.showVehicle)
    }
    static func setVehicleCardEnabled(_ on: Bool) { prefs.set(on, forKey: K.showVehicle) }

    // MARK: - 车辆名称
    static func getCustomName() -> String { prefs.string(forKey: K.customName) ?? "" }
    static func saveCustomName(_ name: String) {
        prefs.set(name.trimmingCharacters(in: .whitespacesAndNewlines), forKey: K.customName)
    }
    static func mapVehicleName(_ raw: String?) -> String {
        let s = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if s.isEmpty { return "春风摩托" }
        let key = s.lowercased().replacingOccurrences(of: " ", with: "").replacingOccurrences(of: "_", with: "-")
        if key.contains("cf400-10") || key == "cf40010" { return "450CLC" }
        if key.contains("cf400-15") || key == "cf40015" { return "450CLC AMT" }
        if key.contains("150sc") || key.contains("150-sc") { return "150SC" }
        return s
    }
    static func displayName(_ raw: String?) -> String {
        let custom = getCustomName()
        return custom.isEmpty ? mapVehicleName(raw) : custom
    }

    // MARK: - 签名
    private static func sha1(_ s: String) -> String {
        Insecure.SHA1.hash(data: Data(s.utf8)).map { String(format: "%02x", $0) }.joined()
    }
    private static func md5(_ s: String) -> String {
        Insecure.MD5.hash(data: Data(s.utf8)).map { String(format: "%02x", $0) }.joined()
    }
    private static func randomString(_ n: Int) -> String {
        let chars = Array("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")
        return String((0..<n).map { _ in chars.randomElement()! })
    }
    private static func sortQuery(_ params: [String: String]) -> String {
        params.keys.sorted().map { "\($0)=\(params[$0]!)" }.joined(separator: "&")
    }
    private static func millis() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    private static func buildSign(_ signStr: String) -> [String: String] {
        let nonce = randomString(16) + String(millis())
        let timestamp = String(millis())
        let param = "appId=\(appId)&nonce=\(nonce)&timestamp=\(timestamp)"
        let sign = md5(sha1(signStr + param + appSecret))
        return [
            "Cfmoto-X-Sign": sign,
            "Cfmoto-X-Param": param,
            "Cfmoto-X-Sign-Type": "0",
            "appId": appId,
            "nonce": nonce,
            "signature": sign,
            "timestamp": timestamp,
        ]
    }
    private static func baseHeaders(_ token: String) -> [String: String] {
        ["cookie": token, "user-agent": ua, "x-app-info": ua,
         "interfaceversion": "2", "accept": "application/json"]
    }

    // MARK: - HTTP（同步，调用方需在后台线程）
    private static func request(_ method: String, _ urlStr: String, headers: [String: String], body: String?) throws -> String {
        guard let url = URL(string: urlStr) else { throw ApiError("无效 URL: \(urlStr)") }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = 15
        headers.forEach { req.setValue($0.value, forHTTPHeaderField: $0.key) }
        if let body = body {
            req.httpBody = Data(body.utf8)
            req.setValue("application/json; charset=UTF-8", forHTTPHeaderField: "Content-Type")
        }
        var result: Result<String, Error>?
        let sem = DispatchSemaphore(value: 0)
        URLSession.shared.dataTask(with: req) { data, resp, err in
            if let err = err { result = .failure(err) }
            else if let http = resp as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
                let text = data.map { String(data: $0, encoding: .utf8) ?? "" } ?? ""
                result = .failure(ApiError("HTTP \(http.statusCode): \(text.prefix(120))"))
            } else {
                result = .success(data.map { String(data: $0, encoding: .utf8) ?? "" } ?? "")
            }
            sem.signal()
        }.resume()
        sem.wait()
        switch result {
        case .success(let s): return s
        case .failure(let e): throw e
        case .none: throw ApiError("网络超时")
        }
    }

    private static func get(_ path: String, _ params: [String: String], _ token: String) throws -> [String: Any] {
        let query = sortQuery(params)
        let url = query.isEmpty ? base + path : "\(base)\(path)?\(query)"
        var h = buildSign(query)
        baseHeaders(token).forEach { h[$0.key] = $0.value }
        let text = try request("GET", url, headers: h, body: nil)
        return try jsonDict(text)
    }

    private static func jsonDict(_ text: String) throws -> [String: Any] {
        guard let d = text.data(using: .utf8),
              let o = try? JSONSerialization.jsonObject(with: d),
              let dict = o as? [String: Any] else { throw ApiError("响应解析失败") }
        return dict
    }
    private static func s(_ d: [String: Any], _ k: String, _ def: String = "") -> String {
        guard let v = d[k], !(v is NSNull) else { return def }
        if let str = v as? String { return str }
        return "\(v)"
    }
    private static func b(_ d: [String: Any], _ k: String, _ def: Bool = false) -> Bool {
        guard let v = d[k] else { return def }
        if let x = v as? Bool { return x }
        if let x = v as? NSNumber { return x.boolValue }
        if let x = v as? String { return x == "true" || x == "1" }
        return def
    }
    private static func i(_ d: [String: Any], _ k: String, _ def: Int = 0) -> Int {
        guard let v = d[k] else { return def }
        if let x = v as? Int { return x }
        if let x = v as? NSNumber { return x.intValue }
        if let x = v as? String { return Int(x) ?? def }
        return def
    }
    private static func jsonEscape(_ s: String) -> String {
        s.replacingOccurrences(of: "\\", with: "\\\\")
            .replacingOccurrences(of: "\"", with: "\\\"")
            .replacingOccurrences(of: "\n", with: "\\n")
            .replacingOccurrences(of: "\r", with: "\\r")
            .replacingOccurrences(of: "\t", with: "\\t")
    }

    // MARK: - Token
    static func getToken() -> String { prefs.string(forKey: K.token) ?? "" }
    static func hasToken() -> Bool { !getToken().isEmpty }
    static func saveToken(_ token: String) {
        prefs.set(token.trimmingCharacters(in: .whitespacesAndNewlines), forKey: K.token)
        prefs.removeObject(forKey: K.device)   // 换账号清 deviceId
        prefs.removeObject(forKey: K.cache)
    }

    /// 手机号+密码登录，成功返回 cookie 并持久化。
    static func loginByPhone(_ phone: String, _ password: String) throws -> String {
        let body = "{\"password\":\"\(jsonEscape(password))\",\"phone\":\"\(jsonEscape(phone))\"}"
        var h = buildSign(body)
        baseHeaders("").forEach { h[$0.key] = $0.value }
        let text = try request("POST", base + "/cfmotoservermall/user/loginByPhone/", headers: h, body: body)
        let raw = try jsonDict(text)
        let data = raw["data"] as? [String: Any] ?? raw
        let ticket = s(data, "ticket", s(raw, "ticket"))
        let user = data["user"] as? [String: Any] ?? raw["user"] as? [String: Any]
        var userId = ""
        if let user = user {
            userId = s(user, "user_id", s(user, "id", s(user, "userId")))
        }
        if userId.isEmpty { userId = s(data, "userId", s(data, "user_id")) }
        if ticket.isEmpty { throw ApiError(s(raw, "msg", s(raw, "message", "登录失败 code=\(s(raw, "code"))"))) }
        let cookie = "ticket=\(ticket)" + (userId.isEmpty ? "" : "; user_id=\(userId)")
        saveToken(cookie)
        return cookie
    }

    // MARK: - deviceId
    private static func normalizeDeviceId(_ v: String?) -> String {
        guard let s = v?.trimmingCharacters(in: .whitespacesAndNewlines),
              !s.isEmpty, s != "null", s != "undefined", s != "NaN",
              let n = Double(s), n > 0, n.isFinite else { return "" }
        return s
    }
    private static func getDeviceId(_ token: String) throws -> String {
        let cached = prefs.string(forKey: K.device) ?? ""
        if !normalizeDeviceId(cached).isEmpty { return cached }
        var lastErr: Error = ApiError("无法获取 deviceId")
        for attempt in 0..<4 {
            do {
                let resp = try get("/cfmotoservervehicle/app/vehicle/mine", ["position": "1"], token)
                let code = s(resp, "code", String(i(resp, "code", -1)))
                if code != "0" && code != "200" { throw ApiError("mine code=\(code) \(s(resp, "msg"))") }
                let item: [String: Any]?
                if let arr = resp["data"] as? [[String: Any]] { item = arr.first }
                else { item = resp["data"] as? [String: Any] }
                guard let it = item else { throw ApiError("mine 无 data") }
                let id = normalizeDeviceId(s(it, "deviceId", s(it, "device_id", s(it, "vehicleId"))))
                if !id.isEmpty {
                    prefs.set(id, forKey: K.device)
                    let pic = s(it, "assistantWholeCarPic", s(it, "vehicleTypeImageUrl"))
                    if !pic.isEmpty { saveImageUrl(pic) }
                    return id
                }
                lastErr = ApiError("deviceId 无效")
            } catch { lastErr = error }
            if attempt < 3 { Thread.sleep(forTimeInterval: 1.2) }
        }
        throw lastErr
    }

    // MARK: - 车况
    static func fetchVehicleData() throws -> VehicleData {
        let token = getToken()
        if token.isEmpty { throw ApiError("未登录，请先登录或粘贴 Token") }
        let deviceId = try getDeviceId(token)
        let resp = try get("/cfmotoservervehicle/app/vehicle/detail/v1",
                           ["deviceId": deviceId, "type": "2"], token)
        let code = s(resp, "code", String(i(resp, "code", -1)))
        if code != "0" && code != "200" {
            prefs.removeObject(forKey: K.device)
            throw ApiError("detail code=\(code) \(s(resp, "msg"))")
        }
        guard let d = resp["data"] as? [String: Any] else { throw ApiError("detail 无 data") }
        let data = parseData(d)
        saveCache(data)
        return data
    }

    private static func parseData(_ d: [String: Any]) -> VehicleData {
        let oilCur = s(d, "remainingOil")
        let oilTotal = s(d, "totalOilNum")
        var pct = 0
        if let c = Float(oilCur), let t = Float(oilTotal), t > 0 {
            pct = max(0, min(100, Int((c / t) * 100)))
        }
        let hist = d["vehicleRideHistoryListVO"] as? [String: Any]
        var monthKm = ""
        if let m = Float(s(d, "rideMileageMonth")) {
            monthKm = String(format: "%.1f", m / 1000)
        }
        return VehicleData(
            vehicleType: s(d, "vehicleType", "春风摩托"),
            online: s(d, "deviceState").uppercased() == "ONLINE",
            signal: s(d, "gsmRxLevStr"),
            isFuel: s(d, "energyType", "1") == "1",
            remainingOil: oilCur, totalOilNum: oilTotal,
            oilDisplay: s(d, "remainingOilDisplay"), oilPercent: pct,
            soc: s(d, "bmsSoc"), voltage: s(d, "fireVoltage"),
            voltageDisplay: s(d, "fireVoltageDisplay"),
            mileage: s(d, "hmiRidableMile"), powerUseAvg: s(d, "powerUseAvg"),
            totalMileage: s(d, "totalRideMile"), monthMileage: monthKm,
            rideDate: hist.map { s($0, "startTime") } ?? "",
            rideDistance: hist.map { s($0, "dayRideMileage", s($0, "rideMileage")) } ?? "",
            rideAddr: hist.map { s($0, "endAddr") } ?? "",
            lastUpdate: s(d, "dataLastUpdateTime"),
            imageUrl: s(d, "vehicleTypeImageUrl"),
            fetchedAt: millis()
        )
    }

    // MARK: - 缓存
    static func saveCache(_ d: VehicleData) {
        guard let data = try? JSONEncoder().encode(d),
              let str = String(data: data, encoding: .utf8) else { return }
        prefs.set(str, forKey: K.cache)
    }
    static func loadCache() -> VehicleData? {
        guard let str = prefs.string(forKey: K.cache), let data = str.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(VehicleData.self, from: data)
    }

    // MARK: - 车图
    private static func saveImageUrl(_ url: String) { prefs.set(url, forKey: K.carImageUrl) }
    private static let carAssetVersion: Int64 = 6
    private static let carUprightVer = 1

    /// 场景缓存 stamp：跟随官方图 URL + 图片修改时间 + 资源版本。
    static func carStamp() -> Int64 {
        let url = prefs.string(forKey: K.carImageUrl) ?? ""
        var imgStamp: Int64 = 0
        if let attrs = try? FileManager.default.attributesOfItem(atPath: carImageURL().path),
           let m = attrs[.modificationDate] as? Date {
            imgStamp = Int64(m.timeIntervalSince1970 * 1000)
        }
        let payload = "\(url)|\(imgStamp)"
        var h: UInt64 = 0
        for b in payload.utf8 { h = h &* 31 &+ UInt64(b) }
        return (carAssetVersion << 48) | Int64(truncatingIfNeeded: h & 0xFFFFFFFF)
    }

    /// 从 mine 接口拉官方整车图 URL 并下载到本地（登录/换账号时调用）。
    static func refreshCarImage() -> Bool {
        let token = getToken()
        if token.isEmpty { return false }
        do {
            let resp = try get("/cfmotoservervehicle/app/vehicle/mine", ["position": "1"], token)
            let code = s(resp, "code", String(i(resp, "code", -1)))
            if code == "0" || code == "200" {
                let item: [String: Any]?
                if let arr = resp["data"] as? [[String: Any]] { item = arr.first }
                else { item = resp["data"] as? [String: Any] }
                let pic = item.map { s($0, "assistantWholeCarPic", s($0, "vehicleTypeImageUrl")) } ?? ""
                if !pic.isEmpty { saveImageUrl(pic) }
            }
        } catch { /* 忽略，继续用已缓存 URL */ }
        let url = prefs.string(forKey: K.carImageUrl) ?? ""
        if url.isEmpty { return false }
        return downloadCarImage(url, maxSide: 1200)
    }

    static func getCarImage() -> UIImage? {
        guard FileManager.default.fileExists(atPath: carImageURL().path),
              let data = try? Data(contentsOf: carImageURL()),
              var img = UIImage(data: data) else { return nil }
        // 幂等摆正：旧图按接地点真实角度补正一次并写回。
        if (prefs.integer(forKey: K.carUpright)) < carUprightVer {
            let ang = groundTilt(img)
            if abs(ang) > 1.5 {
                if let upright = rotate(img, by: -ang) {
                    if let png = upright.pngData() { try? png.write(to: carImageURL()) }
                    img = upright
                }
            }
            prefs.set(carUprightVer, forKey: K.carUpright)
        }
        return img
    }

    /// 下载车辆图，缩到最长边 <= maxSide，顺时针旋转 11°，存共享容器。
    static func downloadCarImage(_ url: String, maxSide: Int = 900) -> Bool {
        var data: Data?
        if url.hasPrefix("data:") {
            guard let comma = url.range(of: "base64,") else { return false }
            data = Data(base64Encoded: String(url[comma.upperBound...]))
        } else if url.hasPrefix("http") {
            data = try? Data(contentsOf: URL(string: url)!)
        } else {
            data = Data(base64Encoded: url)
        }
        guard let d = data, var img = UIImage(data: d) else { return false }
        if let rotated = rotate(img, by: 11) { img = rotated }
        let m = max(img.size.width, img.size.height)
        if m > CGFloat(maxSide) {
            let k = CGFloat(maxSide) / m
            img = resize(img, to: CGSize(width: img.size.width * k, height: img.size.height * k))
        }
        guard let png = img.pngData() else { return false }
        do { try png.write(to: carImageURL()); return true } catch { return false }
    }

    // MARK: - 图像工具
    private static func resize(_ img: UIImage, to size: CGSize) -> UIImage {
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1; fmt.opaque = false
        return UIGraphicsImageRenderer(size: size, format: fmt).image { _ in
            img.draw(in: CGRect(origin: .zero, size: size))
        }
    }
    private static func rotate(_ img: UIImage, by degrees: CGFloat) -> UIImage? {
        let rad = degrees * .pi / 180
        let s = img.size
        // 扩画布容纳旋转后的图像
        let bounds = CGRect(origin: .zero, size: s)
        let rotated = bounds.applying(CGAffineTransform(rotationAngle: rad))
        var minX: CGFloat = .greatestFiniteMagnitude, minY: CGFloat = .greatestFiniteMagnitude
        var maxX: CGFloat = -.greatestFiniteMagnitude, maxY: CGFloat = -.greatestFiniteMagnitude
        for p in [rotated.origin, CGPoint(x: rotated.maxX, y: rotated.minY),
                  CGPoint(x: rotated.minX, y: rotated.maxY), CGPoint(x: rotated.maxX, y: rotated.maxY)] {
            minX = min(minX, p.x); minY = min(minY, p.y); maxX = max(maxX, p.x); maxY = max(maxY, p.y)
        }
        let outSize = CGSize(width: maxX - minX, height: maxY - minY)
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1; fmt.opaque = false
        return UIGraphicsImageRenderer(size: outSize, format: fmt).image { ctx in
            let c = ctx.cgContext
            c.translateBy(x: -minX, y: -minY)
            c.translateBy(x: outSize.width / 2, y: outSize.height / 2)
            c.rotate(by: rad)
            img.draw(in: CGRect(x: -s.width / 2, y: -s.height / 2, width: s.width, height: s.height))
        }
    }

    /// 前后轮接地点连线倾角（度，正=右低）。用于幂等摆正。
    private static func groundTilt(_ img: UIImage) -> CGFloat {
        let sw = 120
        let sh = max(8, Int(round(CGFloat(sw) * img.size.height / img.size.width)))
        guard let cg = img.cgImage else { return 0 }
        let small = resize(img, to: CGSize(width: sw, height: sh))
        guard let scg = small.cgImage,
              let provider = scg.dataProvider, let data = provider.data else { return 0 }
        guard let ptr = CFDataGetBytePtr(data) else { return 0 }
        let bytesPerRow = scg.bytesPerRow
        let first = scg.alphaInfo.rawValue == CGImageAlphaInfo.first.rawValue || scg.alphaInfo.rawValue == CGImageAlphaInfo.premultipliedFirst.rawValue
        let alphaIndex = first ? 0 : 3
        var bottom = [Int](repeating: -1, count: sw)
        for y in 0..<sh {
            for x in 0..<sw {
                let a = ptr[y * bytesPerRow + x * 4 + alphaIndex]
                if a > 150 { bottom[x] = y }
            }
        }
        let xs = bottom.enumerated().filter { $0.element >= 0 }.map { $0.offset }
        if xs.count < sw / 4 { return 0 }
        let x0 = xs.first!, x1 = xs.last!, mid = (x0 + x1) / 2
        func pick(_ a: Int, _ b: Int) -> (CGFloat, CGFloat) {
            var best = -1
            for x in a...b { if bottom[x] > best { best = bottom[x] } }
            var sx = 0, n = 0
            for x in a...b { if bottom[x] >= best - 1 { sx += x; n += 1 } }
            return (CGFloat(sx) / CGFloat(max(1, n)), CGFloat(best + 1))
        }
        let l = pick(x0, mid), r = pick(mid + 1, x1)
        let dx = r.0 - l.0, dy = r.1 - l.1
        if abs(dx) < 1 { return 0 }
        return atan2(dy, dx) * 180 / .pi
    }
}
