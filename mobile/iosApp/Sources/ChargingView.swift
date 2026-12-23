import SwiftUI
import SharedCore

/// 充电页的状态（和安卓 ChargingRepository 对应）：只放内存，不落盘。
/// 查询、解析、汇总都在 :core 的 ChargingBoard，这里只管「什么时候查」和「同一时刻只查一次」。
@MainActor
final class ChargingCenter: ObservableObject {
    static let shared = ChargingCenter()

    private let board: ChargingBoard
    @Published private(set) var snapshot: ChargingSnapshot
    @Published private(set) var busy = false

    private init() {
        board = ChargingBoard()
        snapshot = board.initial()
    }

    /// force = 手动刷新；自动刷新距上次不到 60 秒就跳过（节流在 :core）。
    func refresh(force: Bool) {
        guard !busy else { return }
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        guard force || ChargingBoard.companion.needsAutoRefresh(snapshot: snapshot, nowEpochMs: now) else { return }
        busy = true
        board.refresh(previous: snapshot) { [weak self] next, _ in
            DispatchQueue.main.async {
                guard let self else { return }
                // 每台设备的失败都在 snapshot 里；这里的 error 只会是取消，保留原数据即可。
                if let next { self.snapshot = next }
                self.busy = false
            }
        }
    }
}

/// 校园充电：按地点看来点电充电桩有几个插口空着（和安卓 ChargingScreen 同一套展示规则）。
///
/// 顶部下拉归窗帘，不做下拉刷新；切到这一页 / 回到前台自动查，右上角按钮手动刷新。
/// 失败、旧数据、未知都单独写出来，不显示成「空闲 0」。
@MainActor
struct ChargingView: View {
    let active: Bool
    var onBack: (() -> Void)? = nil
    @ObservedObject private var center = ChargingCenter.shared
    @Environment(\.colorScheme) private var scheme
    @Environment(\.themeAccent) private var accent
    @Environment(\.primaryTabClearance) private var tabClearance
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        let snapshot = center.snapshot
        let locations = snapshot.locations
        ScrollView {
            PullableScrollMark()
            LazyVStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .center) {
                    if let onBack {
                        Button(action: onBack) {
                            Image(systemName: "chevron.left").font(.title3)
                        }
                        .frame(width: 40, height: 44)
                        .accessibilityLabel("返回小工具")
                    }
                    VStack(alignment: .leading, spacing: 7) {
                        Kicker(text: "CHARGING", color: accent.ctAsTextAccent)
                        Text("校园充电").font(.system(.largeTitle, design: .serif))
                        Text(statusLine(snapshot)).font(.caption).foregroundStyle(Color.ctSecondary)
                    }
                    Spacer()
                    Button { center.refresh(force: true) } label: {
                        if center.busy {
                            ProgressView()
                        } else {
                            Image(systemName: "arrow.clockwise").font(.title3)
                        }
                    }
                    .frame(width: 44, height: 44)
                    .disabled(center.busy)
                    .accessibilityLabel("刷新充电桩状态")
                }
                .padding(.top, 10)
                Hairline()
                ForEach(snapshot.areas, id: \.name) { area in
                    if !area.name.isEmpty {
                        Text(area.name)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(Color.ctSecondary)
                            .padding(.leading, 4)
                            .padding(.top, 6)
                            .accessibilityAddTraits(.isHeader)
                    }
                    ForEach(area.locations, id: \.location.id) { status in
                        ChargingLocationCard(status: status, initiallyExpanded: locations.count <= 2)
                    }
                }
                Text("共收录 \(locations.count) 处充电点、\(deviceCount(snapshot)) 台设备，名称沿用各平台登记。数据只表示平台报告的状态，不保证现场插口完好或车位空着。")
                    .font(.caption)
                    .foregroundStyle(Color.ctSecondary)
                    .padding(.horizontal, 4)
            }
            .padding(.horizontal, 20)
            .padding(.top, 12)
            .padding(.bottom, 24 + tabClearance)
        }
        .onAppear { if active { center.refresh(force: false) } }
        .onChange(of: active) { _, now in if now { center.refresh(force: false) } }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active && active { center.refresh(force: false) }
        }
    }

    private func deviceCount(_ snapshot: ChargingSnapshot) -> Int {
        snapshot.locations.reduce(0) { $0 + $1.devices.count }
    }

    private func statusLine(_ snapshot: ChargingSnapshot) -> String {
        let refreshed = snapshot.refreshedAtEpochMs
        if refreshed <= 0 { return center.busy ? "正在查询充电桩…" : "还没有查询" }
        if center.busy { return "正在刷新…" }
        let devices = deviceCount(snapshot)
        let failed = snapshot.locations.reduce(0) { $0 + Int($1.failedDeviceCount) }
        let time = chargingTimeLabel(refreshed, withSeconds: true)
        // 刷新时刻不等于数据时刻：失败时不能写「更新于」
        if failed > 0 && failed >= devices { return time + " 查询失败" }
        if failed > 0 { return "更新于 " + time + "，部分设备查询失败" }
        return "更新于 " + time
    }
}

private struct ChargingLocationCard: View {
    let status: ChargingLocationStatus
    @State private var expanded: Bool
    @Environment(\.colorScheme) private var scheme

    init(status: ChargingLocationStatus, initiallyExpanded: Bool) {
        self.status = status
        _expanded = State(initialValue: initiallyExpanded)
    }

    var body: some View {
        let fetched = status.totalCount > 0
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .center) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(status.location.name).font(.headline)
                    let sub = subtitle(fetched: fetched)
                    if !sub.isEmpty {
                        Text(sub).font(.caption).foregroundStyle(Color.ctSecondary)
                    }
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 0) {
                    HStack(alignment: .lastTextBaseline, spacing: 0) {
                        Text(fetched ? "\(status.idleCount)" : "—")
                            .font(.system(size: 30, weight: .semibold))
                            .foregroundStyle(status.idleCount > 0 ? CT.chargeIdle(scheme) : Color.ctSecondary)
                        if fetched {
                            Text(" / \(status.totalCount)").font(.subheadline).foregroundStyle(Color.ctSecondary)
                        }
                    }
                    Text("空闲").font(.caption2).foregroundStyle(Color.ctSecondary)
                }
                Image(systemName: expanded ? "chevron.up" : "chevron.down")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Color.ctSecondary)
                    .padding(.leading, 8)
                    .accessibilityLabel(expanded ? "收起插口" : "展开插口")
            }
            // 多台的地点只出一行汇总，不然 11 台一起断网就是 11 行红字
            if let summary = failureSummary {
                Text(summary).font(.caption).foregroundStyle(CT.danger)
            }
            if expanded {
                let multiple = status.devices.count > 1
                ForEach(Array(status.devices.enumerated()), id: \.offset) { index, device in
                    if multiple {
                        Text(deviceLabel(index: index, device: device))
                            .font(.caption)
                            .foregroundStyle(device.failed ? CT.danger : Color.ctSecondary)
                    }
                    if !device.ports.isEmpty {
                        ChargingPortGrid(ports: device.ports).opacity(device.stale ? 0.45 : 1)
                    }
                }
                if let seconds = lastActive {
                    Text("设备最近上报 " + chargingTimeLabel(seconds * 1000))
                        .font(.caption2).foregroundStyle(Color.ctSecondary)
                }
            }
        }
        .padding(16)
        .background(CT.contentSolid(scheme), in: RoundedRectangle(cornerRadius: CT.radiusLg))
        .overlay(RoundedRectangle(cornerRadius: CT.radiusLg).stroke(CT.contentCardStroke(scheme), lineWidth: 1))
        .contentShape(RoundedRectangle(cornerRadius: CT.radiusLg))
        .onTapGesture { expanded.toggle() }
    }

    private var lastActive: Int64? {
        status.devices.filter { !$0.failed }.compactMap { $0.lastActiveEpochSec?.int64Value }.max()
    }

    /// 片区已经是分组小标题，这里不再重复。
    private func subtitle(fetched: Bool) -> String {
        var parts: [String] = []
        if status.deviceCount > 1 { parts.append("\(status.deviceCount) 台") }
        if fetched { parts.append("充电中 \(status.chargingCount)") }
        if fetched && status.unknownCount > 0 { parts.append("未知 \(status.unknownCount)") }
        return parts.joined(separator: " · ")
    }

    private var failureSummary: String? {
        var seen = Set<String>()
        let failed = status.devices.filter { seen.insert($0.device.deviceId).inserted && $0.failed }
        if failed.isEmpty { return nil }
        if status.deviceCount == 1, let only = failed.first { return failureLabel(only) }
        var reasons: [String] = []
        for device in failed where !reasons.contains(device.error) { reasons.append(device.error) }
        let stale = failed.contains { $0.stale } ? "灰色的是旧数据，不计入空闲数。" : ""
        return "\(failed.count) 台查询失败：\(reasons.joined(separator: "；"))。\(stale)"
    }

    private func deviceLabel(index: Int, device: ChargingDeviceStatus) -> String {
        let base = "第 \(index + 1) 台 · 尾号 \(device.device.suidTail)"
        if device.stale { return base + " · 查询失败，下面是 \(chargingTimeLabel(device.fetchedAtEpochMs)) 的旧数据" }
        if device.failed { return base + " · 查询失败" }
        return base
    }

    private func failureLabel(_ device: ChargingDeviceStatus) -> String {
        device.stale
            ? "\(device.error)。下面是 \(chargingTimeLabel(device.fetchedAtEpochMs)) 的旧数据，不计入空闲数。"
            : device.error
    }
}

private struct ChargingPortGrid: View {
    let ports: [ChargingPort]
    @Environment(\.colorScheme) private var scheme
    @Environment(\.themeAccent) private var accent
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 6), count: 6)

    var body: some View {
        LazyVGrid(columns: columns, spacing: 6) {
            ForEach(ports, id: \.index) { port in
                let (color, label) = style(port.state)
                VStack(spacing: 0) {
                    Text("\(port.number)").font(.subheadline.weight(.semibold))
                    Text(label).font(.system(size: 9)).multilineTextAlignment(.center)
                }
                .foregroundStyle(color)
                .frame(maxWidth: .infinity, minHeight: 44)
                .padding(.vertical, 2)
                .background(color.opacity(0.12), in: RoundedRectangle(cornerRadius: CT.radiusSm))
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(port.number) 号插口，\(label)")
            }
        }
    }

    private func style(_ state: ChargingPortState) -> (Color, String) {
        if state == ChargingPortState.idle { return (CT.chargeIdle(scheme), "空闲") }
        if state == ChargingPortState.charging { return (accent.ctAsTextAccent, "充电中") }
        return (Color.ctSecondary, "未知")
    }
}

/// 今天只显示时刻，跨天带日期（和安卓 ChargingScreen 的 timeLabel 一致）。
private func chargingTimeLabel(_ epochMs: Int64, withSeconds: Bool = false) -> String {
    let date = Date(timeIntervalSince1970: TimeInterval(epochMs) / 1000)
    let clock = withSeconds ? "HH:mm:ss" : "HH:mm"
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "zh_CN")
    formatter.dateFormat = Calendar.current.isDateInToday(date) ? clock : "M月d日 " + clock
    return formatter.string(from: date)
}
