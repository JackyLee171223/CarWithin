import WidgetKit
import SwiftUI

/// 春风车况桌面小组件（移植自 Android VehicleWidget）。
/// 4×2 = systemMedium（续航大号主位，油量/电压小号底部）；
/// 4×4 = systemLarge（完整影棚 + 三栏数据 + 翻牌里程 + 最近骑行）。
/// 通过 App Group 共享 UserDefaults 读取主页卡片写入的车况缓存。

struct VehicleTimelineProvider: TimelineProvider {
    func placeholder(in context: Context) -> VehicleEntry {
        VehicleEntry(date: Date(), data: CfMotoApi.loadCache(), scene: nil, medium: context.family == .systemMedium)
    }
    func getSnapshot(in context: Context, completion: @escaping (VehicleEntry) -> Void) {
        completion(VehicleEntry(date: Date(), data: CfMotoApi.loadCache(),
                                scene: scene(for: context.family), medium: context.family == .systemMedium))
    }
    func getTimeline(in context: Context, completion: @escaping (Timeline<VehicleEntry>) -> Void) {
        let medium = context.family == .systemMedium
        let entry = VehicleEntry(date: Date(), data: CfMotoApi.loadCache(),
                                 scene: scene(for: context.family), medium: medium)
        let next = Calendar.current.date(byAdding: .minute, value: 15, to: Date())!
        completion(Timeline(entries: [entry], policy: .after(next)))
    }
    private func scene(for family: WidgetFamily) -> UIImage? {
        let tag = family == .systemMedium ? "medium" : "large"
        return SceneComposer.getScene(tag, car: CfMotoApi.getCarImage(), stamp: CfMotoApi.carStamp())
    }
}

struct VehicleEntry: TimelineEntry {
    let date: Date
    let data: CfMotoApi.VehicleData?
    let scene: UIImage?
    let medium: Bool
}

struct VehicleWidgetEntryView: View {
    var entry: VehicleTimelineProvider.Entry
    @Environment(\.widgetFamily) var family

    var body: some View {
        if family == .systemMedium {
            MediumView(entry: entry)
        } else {
            LargeView(entry: entry)
        }
    }
}

// MARK: - 4×2 中号
private struct MediumView: View {
    let entry: VehicleEntry
    var body: some View {
        ZStack(alignment: .topLeading) {
            if let scene = entry.scene {
                Image(uiImage: scene).resizable().scaledToFill().edgesIgnoringSafeArea(.all)
            } else {
                Color(red: 0x10/255, green: 0x12/255, blue: 0x16/255)
            }
            LinearGradient(colors: [Color.black.opacity(0.55), Color.black.opacity(0.0), Color.black.opacity(0.65)],
                           startPoint: .top, endPoint: .bottom)
            if let d = entry.data {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(alignment: .top) {
                        VStack(alignment: .leading, spacing: 1) {
                            Text(CfMotoApi.displayName(d.vehicleType)).font(.system(size: 13, weight: .bold)).foregroundColor(ink)
                            Text("CFMOTO").font(.system(size: 7)).foregroundColor(gold)
                        }
                        Spacer()
                        Text(d.online ? "● 在线" : "○ 离线")
                            .font(.system(size: 8)).foregroundColor(d.online ? green : red)
                    }
                    Spacer(minLength: 0)
                    // 续航大号在左下
                    HStack(alignment: .bottom, spacing: 1) {
                        Text(d.mileage.isEmpty ? "—" : d.mileage)
                            .font(.system(size: 42, weight: .light)).foregroundColor(ink).lineLimit(1).minimumScaleFactor(0.6)
                        Text(" km").font(.system(size: 9)).foregroundColor(ink2).padding(.bottom, 5)
                    }
                    Text("续航  RANGE").font(.system(size: 7)).foregroundColor(ink3)
                    // 底部油量/电压小号一行，补单位字符
                    HStack(spacing: 6) {
                        Text(d.isFuel ? "油量 \(d.remainingOil)/\(d.totalOilNum) 格" : "电量 \(d.soc)%")
                        Text("·")
                        Text("电压 \(d.voltage.isEmpty ? "—" : d.voltage) V")
                    }
                    .font(.system(size: 9)).foregroundColor(gold)
                }
                .padding(12)
            } else {
                Text(CfMotoApi.hasToken() ? "暂无车况数据" : "请先在 CarWithin 登录春风车况")
                    .font(.system(size: 11)).foregroundColor(ink2).padding(12)
            }
        }
        .widgetURL(URL(string: "carwithin://vehicle"))
    }
}

// MARK: - 4×4 大号
private struct LargeView: View {
    let entry: VehicleEntry
    var body: some View {
        ZStack(alignment: .topLeading) {
            if let scene = entry.scene {
                Image(uiImage: scene).resizable().scaledToFill().edgesIgnoringSafeArea(.all)
            } else {
                Color(red: 0x10/255, green: 0x12/255, blue: 0x16/255)
            }
            LinearGradient(colors: [Color(red: 0x08/255, green: 0x0A/255, blue: 0x0E/255).opacity(0.9),
                                    Color.black.opacity(0.0), Color.black.opacity(0.0),
                                    Color.black.opacity(0.6), Color.black.opacity(0.95)],
                           startPoint: .top, endPoint: .bottom)
            if let d = entry.data {
                VStack(alignment: .leading, spacing: 0) {
                    // 顶部车名 + 状态
                    HStack(alignment: .top) {
                        VStack(alignment: .leading, spacing: 1) {
                            Text(CfMotoApi.displayName(d.vehicleType)).font(.system(size: 15, weight: .bold)).foregroundColor(ink).lineLimit(1)
                            Text("CFMOTO").font(.system(size: 8)).foregroundColor(gold)
                        }
                        Spacer()
                        VStack(alignment: .trailing, spacing: 1) {
                            Text(d.online ? "● 在线" : "○ 离线").font(.system(size: 8)).foregroundColor(d.online ? green : red)
                            Text(d.lastUpdate.isEmpty ? "" : "\(d.lastUpdate)").font(.system(size: 7)).foregroundColor(ink3).lineLimit(1)
                        }
                    }
                    Spacer(minLength: 0)
                    // 三栏数据
                    HStack(alignment: .bottom) {
                        VStack(alignment: .leading, spacing: 1) {
                            Text("续航  RANGE").font(.system(size: 7)).foregroundColor(ink3)
                            HStack(alignment: .bottom, spacing: 1) {
                                Text(d.mileage.isEmpty ? "—" : d.mileage).font(.system(size: 32, weight: .light)).foregroundColor(ink).lineLimit(1).minimumScaleFactor(0.6)
                                Text(" km").font(.system(size: 8)).foregroundColor(ink2).padding(.bottom, 4)
                            }
                        }
                        Spacer()
                        Rectangle().fill(Color.white.opacity(0.09)).frame(width: 1, height: 34)
                        Spacer()
                        VStack(alignment: .center, spacing: 1) {
                            Text("油量  FUEL").font(.system(size: 7)).foregroundColor(ink3)
                            HStack(alignment: .bottom, spacing: 1) {
                                Text(d.isFuel ? "\(d.remainingOil)/\(d.totalOilNum)" : "\(d.soc)%")
                                    .font(.system(size: 32, weight: .light)).foregroundColor(oilColor(d)).lineLimit(1).minimumScaleFactor(0.6)
                                Text(d.isFuel ? " 格" : "").font(.system(size: 8)).foregroundColor(ink2).padding(.bottom, 4)
                            }
                        }
                        Spacer()
                        Rectangle().fill(Color.white.opacity(0.09)).frame(width: 1, height: 34)
                        Spacer()
                        VStack(alignment: .trailing, spacing: 1) {
                            Text("电压  VOLT").font(.system(size: 7)).foregroundColor(ink3)
                            HStack(alignment: .bottom, spacing: 1) {
                                Text(d.voltage.isEmpty ? "—" : d.voltage).font(.system(size: 32, weight: .light)).foregroundColor(ink).lineLimit(1).minimumScaleFactor(0.6)
                                Text(" v").font(.system(size: 8)).foregroundColor(ink2).padding(.bottom, 4)
                            }
                        }
                    }
                    // 里程 + 本月
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("总里程  ODOMETER").font(.system(size: 7)).foregroundColor(ink3)
                            Text(d.totalMileage.isEmpty ? "—" : d.totalMileage)
                                .font(.system(size: 15, weight: .bold)).foregroundColor(ink).lineLimit(1)
                        }
                        Spacer()
                        VStack(alignment: .trailing, spacing: 2) {
                            Text("本月  MONTH").font(.system(size: 7)).foregroundColor(ink3)
                            Text("\(d.monthMileage.isEmpty ? "—" : d.monthMileage) km").font(.system(size: 12)).foregroundColor(ink)
                        }
                    }
                    .padding(.top, 6)
                    // 最近骑行
                    VStack(alignment: .leading, spacing: 2) {
                        HStack {
                            Text("最近骑行  LAST RIDE").font(.system(size: 7)).foregroundColor(ink3)
                            Spacer()
                            Text(d.rideDate.isEmpty ? "—" : Self.shortDate(d.rideDate)).font(.system(size: 8)).foregroundColor(ink2)
                        }
                        HStack(alignment: .bottom) {
                            Text(d.rideDate.isEmpty ? "—" : d.rideDistance).font(.system(size: 20, weight: .light)).foregroundColor(gold).lineLimit(1)
                            Text(" km").font(.system(size: 8)).foregroundColor(ink2).padding(.bottom, 3)
                            Spacer()
                            Text(d.rideDate.isEmpty ? "暂无骑行记录" : (d.rideAddr.isEmpty ? "—" : d.rideAddr))
                                .font(.system(size: 9)).foregroundColor(ink2).lineLimit(1)
                        }
                    }
                    .padding(.top, 6)
                    .padding(8)
                    .background(Color.white.opacity(0.045))
                    .cornerRadius(12)
                }
                .padding(EdgeInsets(top: 14, leading: 14, bottom: 12, trailing: 14))
            } else {
                Text(CfMotoApi.hasToken() ? "暂无车况数据" : "请先在 CarWithin 登录春风车况")
                    .font(.system(size: 12)).foregroundColor(ink2).padding(16)
            }
        }
        .widgetURL(URL(string: "carwithin://vehicle"))
    }
    private func oilColor(_ d: CfMotoApi.VehicleData) -> Color {
        (d.isFuel && (Int(d.remainingOil) ?? 99) <= 1) ? red : gold
    }
    static func shortDate(_ s: String) -> String {
        let pattern = "(\\d{4})[-\\ /](\\d{1,2})[-\\ /](\\d{1,2})[ T](\\d{1,2}):(\\d{2})"
        guard let regex = try? NSRegularExpression(pattern: pattern),
              let m = regex.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) else { return String(s.prefix(16)) }
        func g(_ i: Int) -> String { String(s[Range(m.range(at: i), in: s)!]) }
        return "\(Int(g(2)) ?? 0).\(Int(g(3)) ?? 0)  \(g(4)):\(g(5))"
    }
}

// MARK: - 配色
private let ink = Color(red: 0xF4/255, green: 0xF1/255, blue: 0xEA/255)
private let ink2 = Color(red: 0xF4/255, green: 0xF1/255, blue: 0xEA/255).opacity(0.55)
private let ink3 = Color(red: 0xF4/255, green: 0xF1/255, blue: 0xEA/255).opacity(0.32)
private let gold = Color(red: 0xD6/255, green: 0xB2/255, blue: 0x6E/255)
private let green = Color(red: 0x63/255, green: 0xD6/255, blue: 0xA2/255)
private let red = Color(red: 0xFF/255, green: 0x6A/255, blue: 0x55/255)

@main
struct VehicleWidgetBundle: WidgetBundle {
    var body: some Widget {
        VehicleWidget()
    }
}

struct VehicleWidget: Widget {
    let kind = "VehicleWidget"
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: VehicleTimelineProvider()) { entry in
            VehicleWidgetEntryView(entry: entry)
        }
        .configurationDisplayName("春风车况")
        .description("450CLC 续航 / 油量 / 电压 / 里程，登录 CarWithin 后自动同步。")
        .supportedFamilies([.systemMedium, .systemLarge])
    }
}
