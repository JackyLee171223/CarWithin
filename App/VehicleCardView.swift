import UIKit

/// 主页车况卡片：一比一复刻 Android 主页大卡片 / Scriptable「CFMOTO · Atelier」影棚风格。
/// 场景图（影棚渐变 + 石雕字 + 车 + 倒影 + 冷光 + 阴影）铺底，暖白金文字层叠加其上。
final class VehicleCardView: UIView {
    var data: CfMotoApi.VehicleData? { didSet { setNeedsDisplay() } }
    var scene: UIImage? { didSet { setNeedsDisplay() } }
    var onRefresh: (() -> Void)?

    private let ink = UIColor(red: 0xF4/255, green: 0xF1/255, blue: 0xEA/255, alpha: 1)
    private let ink2 = UIColor(red: 0xF4/255, green: 0xF1/255, blue: 0xEA/255, alpha: 0.55)
    private let ink3 = UIColor(red: 0xF4/255, green: 0xF1/255, blue: 0xEA/255, alpha: 0.32)
    private let gold = UIColor(red: 0xD6/255, green: 0xB2/255, blue: 0x6E/255, alpha: 1)
    private let green = UIColor(red: 0x63/255, green: 0xD6/255, blue: 0xA2/255, alpha: 1)
    private let red = UIColor(red: 0xFF/255, green: 0x6A/255, blue: 0x55/255, alpha: 1)
    private let bg = UIColor(red: 0x10/255, green: 0x12/255, blue: 0x16/255, alpha: 1)

    override init(frame: CGRect) {
        super.init(frame: frame)
        isOpaque = true; backgroundColor = bg
        layer.cornerRadius = 20; layer.cornerCurve = .continuous; clipsToBounds = true
        heightAnchor.constraint(equalToConstant: 340).isActive = true
        let tap = UITapGestureRecognizer(target: self, action: #selector(refreshTapped))
        addGestureRecognizer(tap)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) is not supported") }
    @objc private func refreshTapped() { onRefresh?() }

    override func draw(_ rect: CGRect) {
        bg.setFill(); UIRectFill(bounds)
        let W = bounds.width, H = bounds.height
        // 场景铺底（等比裁切填满）
        if let scene = scene {
            let scale = max(W / scene.size.width, H / scene.size.height)
            let dw = scene.size.width * scale, dh = scene.size.height * scale
            scene.draw(in: CGRect(x: (W - dw)/2, y: (H - dh)/2, width: dw, height: dh))
        }
        // 上下压暗蒙层，车从中部透出
        let grad = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(),
                              colors: [UIColor(red: 0x08/255, green: 0x0A/255, blue: 0x0E/255, alpha: 0.94).cgColor,
                                       UIColor(red: 0x08/255, green: 0x0A/255, blue: 0x0E/255, alpha: 0.30).cgColor,
                                       UIColor(red: 0x08/255, green: 0x0A/255, blue: 0x0E/255, alpha: 0).cgColor,
                                       UIColor(red: 0x08/255, green: 0x0A/255, blue: 0x0E/255, alpha: 0.55).cgColor,
                                       UIColor(red: 0x08/255, green: 0x0A/255, blue: 0x0E/255, alpha: 0.95).cgColor] as CFArray,
                              locations: [0, 0.24, 0.48, 0.62, 1])!
        guard let c = UIGraphicsGetCurrentContext() else { return }
        c.drawLinearGradient(grad, start: CGPoint(x: 0, y: 0), end: CGPoint(x: 0, y: H), options: [])

        let pad: CGFloat = 16
        let top: CGFloat = 14
        // 顶部车名 + 状态
        let name = CfMotoApi.displayName(data?.vehicleType).isEmpty ? "春风车况" : CfMotoApi.displayName(data?.vehicleType)
        drawText(name, CGRect(x: pad, y: top, width: W - 80, height: 22), size: 17, color: ink, bold: true)
        drawText("CFMOTO", CGRect(x: pad, y: top + 22, width: 120, height: 14), size: 9, color: gold)
        let online = data?.online == true
        let status = (online ? "● 在线" : "○ 离线") + (data?.signal.isEmpty == false ? " · \(data!.signal)" : "")
        drawText(status, CGRect(x: W - pad - 160, y: top, width: 160, height: 14), size: 9,
                 color: online ? green : red, align: .right)
        let last = data?.lastUpdate ?? ""
        drawText(last.isEmpty ? "点击卡片刷新" : "最后上报 \(last)",
                 CGRect(x: W - pad - 170, y: top + 15, width: 170, height: 13), size: 8, color: ink3, align: .right)

        guard let d = data else {
            drawText("暂无车况数据，点卡片刷新", CGRect(x: pad, y: H/2, width: W - 2*pad, height: 30),
                     size: 12, color: ink2, align: .center)
            return
        }

        // 底部数据区（从下往上排布）
        var y = H - 12
        // 最近骑行条
        let rideH: CGFloat = 56
        let rideY = y - rideH
        c.setFillColor(UIColor(white: 1, alpha: 0.045).cgColor)
        c.fill(UIBezierPath(roundedRect: CGRect(x: pad, y: rideY, width: W - 2*pad, height: rideH), cornerRadius: 12).cgPath)
        drawText("最近骑行  LAST RIDE", CGRect(x: pad + 8, y: rideY + 6, width: 180, height: 12), size: 8, color: ink3)
        drawText(Self.shortDate(d.rideDate), CGRect(x: W - pad - 110, y: rideY + 6, width: 102, height: 12),
                 size: 9, color: ink2, align: .right)
        drawText(d.rideDate.isEmpty ? "—" : d.rideDistance,
                 CGRect(x: pad + 8, y: rideY + 24, width: 90, height: 26), size: 24, color: gold, light: true)
        drawText(" km", CGRect(x: pad + 8 + Self.textWidth(d.rideDistance, 24, light: true), y: rideY + 34, width: 30, height: 14), size: 9, color: ink2)
        drawText(d.rideDate.isEmpty ? "暂无骑行记录" : (d.rideAddr.isEmpty ? "—" : d.rideAddr),
                 CGRect(x: pad + 110, y: rideY + 32, width: W - 2*pad - 120, height: 18), size: 10, color: ink2)
        y = rideY - 8

        // 里程计行
        drawText("总里程  ODOMETER", CGRect(x: pad, y: y - 12, width: 180, height: 12), size: 8, color: ink3)
        drawText("本月  MONTH", CGRect(x: W - pad - 120, y: y - 12, width: 120, height: 12), size: 8, color: ink3, align: .right)
        drawOdometer(d.totalMileage, x: pad, y: y - 40)
        drawText("\(d.monthMileage.isEmpty ? "—" : d.monthMileage) km",
                 CGRect(x: W - pad - 120, y: y - 36, width: 120, height: 20), size: 15, color: ink, align: .right)
        y = y - 58

        // 三栏数据（续航 / 油量 / 电压）
        let colW = (W - 2*pad) / 3
        let rowH: CGFloat = 52
        let rowY = y - rowH
        func sep(_ x: CGFloat) {
            c.setFillColor(UIColor(white: 1, alpha: 0.09).cgColor)
            c.fill(CGRect(x: x, y: rowY + 8, width: 1, height: 34))
        }
        // 续航（左对齐）
        drawText("续航  RANGE", CGRect(x: pad, y: rowY, width: colW, height: 12), size: 8, color: ink3)
        drawText(d.mileage.isEmpty ? "—" : d.mileage, CGRect(x: pad, y: rowY + 14, width: colW, height: 34), size: 32, color: ink, light: true)
        drawText(" km", CGRect(x: pad + Self.textWidth(d.mileage, 32, light: true) + 2, y: rowY + 36, width: 30, height: 14), size: 9, color: ink2)
        sep(pad + colW)
        // 油量（居中）
        let oil = d.isFuel ? "\(d.remainingOil)/\(d.totalOilNum)" : "\(d.soc)%"
        let oilColor = (d.isFuel && (Int(d.remainingOil) ?? 99) <= 1) ? red : gold
        drawText("油量  FUEL", CGRect(x: pad + colW, y: rowY, width: colW, height: 12), size: 8, color: ink3, align: .center)
        drawText(oil, CGRect(x: pad + colW, y: rowY + 14, width: colW, height: 34), size: 32, color: oilColor, light: true, align: .center)
        sep(pad + 2*colW)
        // 电压（右对齐）
        drawText("电压  VOLT", CGRect(x: W - pad - colW, y: rowY, width: colW, height: 12), size: 8, color: ink3, align: .right)
        drawText(d.voltage.isEmpty ? "—" : d.voltage, CGRect(x: W - pad - colW, y: rowY + 14, width: colW, height: 34), size: 32, color: ink, light: true, align: .right)
    }

    // MARK: - 绘制辅助
    private func drawText(_ text: String, _ rect: CGRect, size: CGFloat, color: UIColor,
                          bold: Bool = false, light: Bool = false, align: NSTextAlignment = .left) {
        var font: UIFont
        if light { font = UIFont.systemFont(ofSize: size, weight: .light) }
        else if bold { font = UIFont.boldSystemFont(ofSize: size) }
        else { font = UIFont.systemFont(ofSize: size, weight: .regular) }
        let p = NSMutableParagraphStyle(); p.alignment = align; p.lineBreakMode = .byTruncatingTail
        (text as NSString).draw(in: rect, withAttributes: [.font: font, .foregroundColor: color, .paragraphStyle: p])
    }
    private func textWidth(_ text: String, _ size: CGFloat, light: Bool) -> CGFloat {
        let font = light ? UIFont.systemFont(ofSize: size, weight: .light) : UIFont.systemFont(ofSize: size)
        return (text as NSString).size(withAttributes: [.font: font]).width
    }
    private func drawOdometer(_ value: String, x: CGFloat, y: CGFloat) {
        let odo = value.isEmpty ? "0" : value
        let intPart = String(odo.split(separator: ".").first ?? Substring("0"))
        let digits = Array(intPart.suffix(4).leftPadded(to: 4))
        let dec = odo.contains(".") ? String(Array(odo.split(separator: ".").last ?? Substring("0")).first ?? Character("0")) : "0"
        var cx = x
        for ch in digits {
            cell(String(ch), cx, y, color: ink); cx += 23
        }
        // 小数点
        drawText(".", CGRect(x: cx, y: y + 4, width: 10, height: 20), size: 18, color: gold, bold: true); cx += 11
        cell(dec, cx, y, color: gold); cx += 23
        drawText(" km", CGRect(x: cx + 2, y: y + 8, width: 30, height: 14), size: 9, color: ink2)
    }
    private func cell(_ ch: String, _ x: CGFloat, _ y: CGFloat, color: UIColor) {
        guard let c = UIGraphicsGetCurrentContext() else { return }
        c.setFillColor(UIColor(white: 1, alpha: 0.08).cgColor)
        c.fill(UIBezierPath(roundedRect: CGRect(x: x, y: y, width: 20, height: 24), cornerRadius: 4).cgPath)
        drawText(ch == " " ? "" : ch, CGRect(x: x, y: y + 2, width: 20, height: 20), size: 15, color: color, bold: true, align: .center)
    }
    static func shortDate(_ s: String) -> String {
        let pattern = "(\\d{4})[-\\ /](\\d{1,2})[-\\ /](\\d{1,2})[ T](\\d{1,2}):(\\d{2})"
        guard let regex = try? NSRegularExpression(pattern: pattern),
              let m = regex.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) else { return String(s.prefix(16)) }
        func g(_ i: Int) -> String { String(s[Range(m.range(at: i), in: s)!]) }
        return "\(Int(g(2))!).\(Int(g(3))!)  \(g(4)):\(g(5))"
    }
}

private extension String {
    func leftPadded(to length: Int) -> String {
        count >= length ? String(suffix(length)) : String(repeating: " ", count: length - count) + self
    }
}
