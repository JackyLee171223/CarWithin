import Foundation
import UIKit

/// 影棚场景合成（Android SceneComposer.kt 1:1 移植）。
/// 把「影棚渐变 + 立体石雕 CFMOTO 字（含倒影）+ 车身镜面倒影 + 冷光 + 接地阴影 + 车」
/// 合成到一张 PNG 缓存，作为主页卡片与 Widget 背景。
enum SceneComposer {
    // 绘制逻辑变更时必须 +1，强制缓存失效（否则覆盖安装后旧图被复用）。
    private static let sceneBuild = 2

    private static let top = [17, 18, 22]
    private static let hor = [52, 57, 66]
    private static let bot = [10, 10, 13]

    struct Box {
        let l: CGFloat, t: CGFloat, r: CGFloat, b: CGFloat
        let clx: CGFloat, cly: CGFloat, crx: CGFloat, cry: CGFloat
    }
    struct Spec {
        let w: Int, h: Int
        let fy: CGFloat, horY: CGFloat
        let cx: CGFloat, bikeH: CGFloat, bikeMaxW: CGFloat
        let refl: CGFloat
        let hzX: CGFloat, hzY: CGFloat, hzRx: CGFloat, hzRy: CGFloat
        let markCx: CGFloat, markBase: CGFloat, markW: CGFloat
    }

    private static func spec(_ tag: String) -> Spec {
        switch tag {
        case "large": // 桌面 4×4 / Widget large
            return Spec(w: 338, h: 354, fy: 170, horY: 139.6, cx: 169, bikeH: 122, bikeMaxW: 214,
                        refl: 0.80, hzX: 169, hzY: 104, hzRx: 185.9, hzRy: 80,
                        markCx: 169, markBase: 172, markW: 300)
        case "card": // 主页大卡片
            return Spec(w: 338, h: 354, fy: 150, horY: 132, cx: 169, bikeH: 102, bikeMaxW: 180,
                        refl: 0.66, hzX: 169, hzY: 88, hzRx: 185.9, hzRy: 76,
                        markCx: 169, markBase: 152, markW: 300)
        default: // medium 4×2
            return Spec(w: 338, h: 158, fy: 103, horY: 75.4, cx: 248.4, bikeH: 96, bikeMaxW: 152,
                        refl: 0.85, hzX: 248.4, hzY: 54, hzRx: 142, hzRy: 56,
                        markCx: 233, markBase: 92, markW: 190)
        }
    }

    /// 车图不透明部分边界 + 前后轮接地点（比例）。
    private static func bikeBBox(_ img: UIImage) -> Box {
        let sw = 200
        let sh = max(8, Int(round(CGFloat(sw) * img.size.height / img.size.width)))
        let small = resize(img, to: CGSize(width: sw, height: sh))
        guard let cg = small.cgImage, let provider = cg.dataProvider, let data = provider.data,
              let ptr = CFDataGetBytePtr(data) else {
            return Box(l: 0.04, t: 0.12, r: 0.96, b: 0.86, clx: 0.24, cly: 0.86, crx: 0.76, cry: 0.86)
        }
        let bpr = cg.bytesPerRow
        let first = cg.alphaInfo.rawValue == CGImageAlphaInfo.first.rawValue || cg.alphaInfo.rawValue == CGImageAlphaInfo.premultipliedFirst.rawValue
        let ai = first ? 0 : 3
        var x0 = sw, y0 = sh, x1 = -1, y1 = -1
        var colBottom = [Int](repeating: -1, count: sw)
        for y in 0..<sh {
            for x in 0..<sw {
                if ptr[y * bpr + x * 4 + ai] > 150 {
                    x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                    colBottom[x] = y
                }
            }
        }
        if x1 < 0 || (x1 - x0) <= sw / 5 || (y1 - y0) <= sh / 5 {
            return Box(l: 0.04, t: 0.12, r: 0.96, b: 0.86, clx: 0.24, cly: 0.86, crx: 0.76, cry: 0.86)
        }
        func pick(_ a: Int, _ b: Int) -> (CGFloat, CGFloat) {
            var best = -1
            for x in a...b { if colBottom[x] > best { best = colBottom[x] } }
            var sx = 0, n = 0
            for x in a...b { if colBottom[x] >= best - 1 { sx += x; n += 1 } }
            return ((CGFloat(sx) / CGFloat(max(1, n)) + 0.5) / CGFloat(sw), CGFloat(best + 1) / CGFloat(sh))
        }
        let mid = (x0 + x1) / 2
        let cl = pick(x0, Int(floor(CGFloat(mid))))
        let cr = pick(Int(ceil(CGFloat(mid))), x1)
        return Box(l: CGFloat(x0) / CGFloat(sw), t: CGFloat(y0) / CGFloat(sh),
                   r: CGFloat(x1 + 1) / CGFloat(sw), b: CGFloat(y1 + 1) / CGFloat(sh),
                   clx: cl.0, cly: cl.1, crx: cr.0, cry: cr.1)
    }

    /// 石雕字：斜体粗体、实心深蓝灰、顶面窄亮边 + 右下薄暗面（厚度约字高 6%）。
    private static func logoLayer() -> UIImage {
        let sz: CGFloat = 300
        let word = "CFMOTO"
        let base = UIFont.systemFont(ofSize: sz, weight: .bold)
        let traits: UIFontDescriptor.SymbolicTraits = [.traitBold, .traitItalic]
        let font = UIFont(descriptor: base.fontDescriptor.withSymbolicTraits(traits) ?? base.fontDescriptor, size: sz)
        let dep = max(1, Int(sz * 0.06))
        let tw = (word as NSString).size(withAttributes: [.font: font]).width
        let lw = Int(tw + CGFloat(dep) * 1.2 + sz * 0.08)
        let lh = Int(sz * 1.30)
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1; fmt.opaque = false
        return UIGraphicsImageRenderer(size: CGSize(width: lw, height: lh), format: fmt).image { ctx in
            let c = ctx.cgContext
            let base = CGFloat(lh) * 0.74
            func draw(_ color: UIColor, _ dx: CGFloat, _ dy: CGFloat) {
                UIColor.clear.setFill()
                c.setFillColor(color.cgColor)
                (word as NSString).draw(at: CGPoint(x: CGFloat(lw) / 2 - tw / 2 + dx, y: base - sz + dy),
                                        withAttributes: [.font: font, .foregroundColor: color])
            }
            // 右下薄暗面
            for i in stride(from: dep, through: 1, by: -1) {
                let fr = CGFloat(i) / CGFloat(dep)
                let v = Int(30 + (1 - fr) * 13)
                draw(UIColor(red: CGFloat(v)/255, green: CGFloat(v+6)/255, blue: CGFloat(v+14)/255, alpha: 1),
                     CGFloat(i) * 0.8, CGFloat(i) * 0.25)
            }
            // 顶面窄亮边
            for i in stride(from: dep, through: 1, by: -1) {
                let fr = CGFloat(i) / CGFloat(dep)
                let v = Int(66 + (1 - fr) * 34)
                draw(UIColor(red: CGFloat(v)/255, green: CGFloat(v+8)/255, blue: CGFloat(v+18)/255, alpha: 1),
                     -CGFloat(i) * 0.15, -CGFloat(i) * 0.55)
            }
            // 正面深蓝灰实心 #3A4454
            draw(UIColor(red: 0x3A/255, green: 0x44/255, blue: 0x54/255, alpha: 1), 0, 0)
        }
    }

    private static func resize(_ img: UIImage, to size: CGSize) -> UIImage {
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1; fmt.opaque = false
        return UIGraphicsImageRenderer(size: size, format: fmt).image { _ in
            img.draw(in: CGRect(origin: .zero, size: size))
        }
    }
    private static func lerp(_ a: Int, _ b: Int, _ t: CGFloat) -> Int {
        Int(round(CGFloat(a) + (CGFloat(b) - CGFloat(a)) * t))
    }
    private static func bgAt(_ y: Int, _ horp: CGFloat, _ ph: Int) -> UIColor {
        let yy = (y / 4) * 4
        let r, g, b: Int
        if CGFloat(yy) < horp {
            let t = pow(CGFloat(yy) / max(1, horp), 1.7)
            r = lerp(top[0], hor[0], t); g = lerp(top[1], hor[1], t); b = lerp(top[2], hor[2], t)
        } else {
            let t = pow(CGFloat(yy - Int(horp)) / max(1, CGFloat(ph) - horp), 1.15)
            r = lerp(hor[0], bot[0], t); g = lerp(hor[1], bot[1], t); b = lerp(hor[2], bot[2], t)
        }
        return UIColor(red: CGFloat(r)/255, green: CGFloat(g)/255, blue: CGFloat(b)/255, alpha: 1)
    }
    private static func softEllipse(_ c: CGContext, cx: CGFloat, cy: CGFloat, w: CGFloat, h: CGFloat, total: CGFloat, layers: Int) {
        let a = 1 - pow(1 - total, 1.0 / Double(layers))
        for i in 0..<layers {
            let f = CGFloat(i) / CGFloat(layers)
            let ww = w * (1 - 0.62 * f), hh = h * (1 - 0.62 * f)
            c.setFillColor(UIColor(red: 0, green: 0, blue: 0, alpha: CGFloat(a)).cgColor)
            c.fillEllipse(in: CGRect(x: cx - ww/2, y: cy - hh/2, width: ww, height: hh))
        }
    }

    private static func compose(_ s: Spec, _ img: UIImage, _ box: Box, _ k: Int) -> UIImage {
        let W = s.w * k, H = s.h * k
        let u = CGFloat(k) / 2
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1; fmt.opaque = false
        return UIGraphicsImageRenderer(size: CGSize(width: W, height: H), format: fmt).image { ctx in
            let c = ctx.cgContext
            let fyp = s.fy * CGFloat(k), horp = s.horY * CGFloat(k)

            // 影棚逐行渐变
            var y = 0
            while y < H {
                c.setFillColor(bgAt(y, horp, H).cgColor)
                c.fill(CGRect(x: 0, y: CGFloat(y), width: CGFloat(W), height: CGFloat(min(y + 4, H))))
                y += 4
            }

            let slN = max(1, Int(round(1.5 * u)))
            let slF = max(1, Int(round(2.5 * u)))

            // 石雕字
            let L = logoLayer()
            let sW = (s.markW * CGFloat(k)) / CGFloat(L.size.width)
            let lw = L.size.width * sW, lh = L.size.height * sW
            let baseY = round(s.markBase * CGFloat(k))
            let left = s.markCx * CGFloat(k) - lw / 2
            let top = baseY - lh
            L.draw(in: CGRect(x: left, y: top, width: lw, height: lh))

            // 字淡倒影
            let Ll = lh * 0.85
            c.saveGState()
            c.clip(to: CGRect(x: left, y: baseY + 1, width: lw, height: min(Ll, CGFloat(H) - baseY - 1)))
            c.translateBy(x: 0, y: 2 * baseY + 1); c.scaleBy(x: 1, y: -1)
            L.draw(in: CGRect(x: left, y: top, width: lw, height: lh))
            c.restoreGState()
            var d: CGFloat = 0
            while d < Ll {
                let sl = CGFloat(d < Ll * 0.4 ? slN : slF)
                let ra = 0.20 * pow(1 - d / Ll, 1.3)
                c.setFillColor(bgAt(Int(round(baseY + 1 + d)), horp, H).withAlphaComponent(1 - ra).cgColor)
                c.fill(CGRect(x: left - 6*u, y: baseY + 1 + d, width: lw + 12*u, height: sl))
                d += sl
            }
            softEllipse(c, cx: left + lw/2, cy: baseY + 2*u, w: lw * 1.04, h: 12*u, total: 0.42, layers: 8)

            // 车：按 bbox 缩放
            let bwF = box.r - box.l, bhF = box.b - box.t
            let aspect = (bwF * img.size.width) / (bhF * img.size.height)
            var dh = s.bikeH * CGFloat(k)
            var dw = dh * aspect
            if dw > s.bikeMaxW * CGFloat(k) { dw = s.bikeMaxW * CGFloat(k); dh = dw / aspect }
            let cx = s.cx * CGFloat(k)
            let dx = cx - dw / 2
            let scW = dw / bwF, scH = dh / bhF
            let fullX = dx - box.l * scW
            let fullY = fyp - dh - box.t * scH
            let xf = fullX + box.clx * scW, yf = fullY + box.cly * scH
            let xr = fullX + box.crx * scW, yr = fullY + box.cry * scH
            let scaledCar = resize(img, to: CGSize(width: max(1, Int(round(scW))), height: max(1, Int(round(scH)))))

            func groundAt(_ x: CGFloat) -> CGFloat {
                if abs(xr - xf) < 1 { return max(yf, yr) }
                let t = max(0, min(1, (x - xf) / (xr - xf)))
                return yf + (yr - yf) * t
            }

            // 车身倒影：分带镜像
            let M = dw * 0.15
            let x0 = dx - M, span = dw + 2 * M
            let NB = max(8, Int(ceil(span / (10 * u))))
            let Lr = min(dh * (s.refl > 0 ? s.refl : 0.9), CGFloat(H) - min(yf, yr) - 3)
            for b in 0..<NB {
                let e0 = Int(round(x0 + CGFloat(b) * span / CGFloat(NB)))
                let e1 = Int(round(x0 + CGFloat(b + 1) * span / CGFloat(NB)))
                if e1 - e0 <= 0 { continue }
                let g = groundAt(CGFloat(e0 + e1) / 2)
                c.saveGState()
                c.clip(to: CGRect(x: CGFloat(e0), y: g + 1, width: CGFloat(e1 - e0), height: min(Lr, CGFloat(H) - g - 1)))
                c.translateBy(x: 0, y: 2 * g + 1); c.scaleBy(x: 1, y: -1)
                scaledCar.draw(in: CGRect(x: fullX, y: fullY, width: scaledCar.size.width, height: scaledCar.size.height))
                c.restoreGState()
                var dd: CGFloat = 0
                while dd < Lr {
                    let sl = CGFloat(dd < Lr * 0.4 ? slN : slF)
                    let yy = g + 1 + dd
                    let ra = 0.58 * pow(1 - dd / Lr, 1.1)
                    c.setFillColor(bgAt(Int(round(yy)), horp, H).withAlphaComponent(1 - ra).cgColor)
                    c.fill(CGRect(x: CGFloat(e0), y: yy, width: CGFloat(e1 - e0), height: sl))
                    dd += sl
                }
            }

            // 冷色柔光
            for i in 0..<20 {
                let f = CGFloat(i) / 20
                let rx = s.hzRx * CGFloat(k) * (1 - 0.92 * f)
                let ry = s.hzRy * CGFloat(k) * (1 - 0.92 * f)
                c.setFillColor(UIColor(red: 0xA9/255, green: 0xC2/255, blue: 0xC8/255,
                                       alpha: CGFloat(0.0032 + 0.0022 * f)).cgColor)
                c.fillEllipse(in: CGRect(x: s.hzX * CGFloat(k) - rx, y: s.hzY * CGFloat(k) - ry,
                                         width: 2*rx, height: 2*ry))
            }

            // 轮胎接地阴影
            softEllipse(c, cx: (xf + xr)/2, cy: (yf + yr)/2 + 2*u, w: dw * 0.94, h: 22*u, total: 0.34, layers: 8)
            for i in 0...8 {
                let t = CGFloat(i) / 8
                softEllipse(c, cx: xf + (xr - xf) * t, cy: yf + (yr - yf) * t, w: dw * 0.28, h: 8*u, total: 0.26, layers: 4)
            }
            softEllipse(c, cx: xf, cy: yf, w: dw * 0.38, h: 13*u, total: 0.88, layers: 8)
            softEllipse(c, cx: xr, cy: yr, w: dw * 0.30, h: 11*u, total: 0.82, layers: 8)

            // 车本体
            scaledCar.draw(in: CGRect(x: fullX, y: fullY, width: scaledCar.size.width, height: scaledCar.size.height))
        }
    }

    /// 生成/读取缓存场景图。tag = "card" / "large" / "medium"。
    static func getScene(_ tag: String, car: UIImage?, stamp: Int64) -> UIImage? {
        guard let car = car else { return nil }
        let key = "scene_b\(sceneBuild)_\(tag)_\(stamp)"
        let f = CfMotoApi.containerDir().appendingPathComponent("\(key).png")
        if let data = try? Data(contentsOf: f), let cached = UIImage(data: data) { return cached }
        let s = spec(tag)
        let bmp = compose(s, car, bikeBBox(car), 2)
        if let png = bmp.pngData() { try? png.write(to: f) }
        // 清理同 tag 旧场景
        if let files = try? FileManager.default.contentsOfDirectory(at: CfMotoApi.containerDir(), includingPropertiesForKeys: nil) {
            let prefix = "scene_b\(sceneBuild)_\(tag)_"
            for file in files where file.lastPathComponent.hasPrefix(prefix) && file != f {
                try? FileManager.default.removeItem(at: file)
            }
        }
        return bmp
    }
}
