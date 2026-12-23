import SwiftUI
import SharedCore

/// 「小工具」：先放充电，后面继续加。工具页自己有返回按钮。
struct ToolsView: View {
    @ObservedObject private var management = AppManagementCenter.shared
    let active: Bool
    @Environment(\.colorScheme) private var scheme
    @Environment(\.primaryTabClearance) private var tabClearance
    @Environment(\.themeAccent) private var accent

    @Binding var requested: Tool?
    @State private var selected: Tool?

    enum Tool: String, Identifiable {
        case charging
        case snore
        case selection
        case evaluation
        case rooms
        var id: String { rawValue }
    }

    var body: some View {
        Group {
            if let selected {
                switch selected {
                case .rooms:
                    RoomView(active: active, onBack: { self.selected = nil })
                case .evaluation:
                    EvaluationView(active: active, onBack: { self.selected = nil })
                case .selection:
                    SelectionView(active: active, onBack: { self.selected = nil })
                case .charging:
                    if let message = management.maintenance("charging") {
                        ManagedMaintenanceView(kicker: "CHARGING", title: "校园充电", message: message,
                                               icon: ProfileIconGeometry.shared.CHARGE,
                                               onBack: { self.selected = nil })
                    } else {
                        ChargingView(active: active, onBack: { self.selected = nil })
                    }
                case .snore:
                    SnoreMeterView(active: active, onBack: { self.selected = nil })
                }
            } else {
                toolsHome
            }
        }
        .onChange(of: requested, initial: true) { _, destination in
            guard let destination else { return }
            selected = destination
            requested = nil
        }
    }

    private var toolsHome: some View {
        ScrollView {
            PullableScrollMark()
            LazyVStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 6) {
                    Text("小工具").font(.system(.largeTitle, design: .serif))
                    Text("课表之外的小帮手").font(.caption).foregroundStyle(Color.ctSecondary)
                }
                .padding(.top, 10)

                toolCard(
                    title: "选课助手", subtitle: "选教学班、整理待选清单，在开放时间内选课",
                    systemImage: "checklist", identifier: "tool-selection", action: { selected = .selection }
                )
                toolCard(
                    title: "教学评价", subtitle: "读取本学期问卷，逐位老师填写并确认提交",
                    systemImage: "list.star", identifier: "tool-evaluation", action: { selected = .evaluation }
                )
                toolCard(
                    title: "空闲教室", subtitle: "按校区、周次与节次，找一间自习空间",
                    systemImage: "door.left.hand.open", identifier: "tool-rooms", action: { selected = .rooms }
                )
                toolCard(
                    title: "校园充电",
                    subtitle: "看教学楼、宿舍区充电桩有几个插口空着",
                    systemImage: "bolt.fill",
                    identifier: "tool-charging",
                    action: { selected = .charging }
                )
                toolCard(
                    title: "舍友呼噜分贝仪",
                    subtitle: "用麦克风估算呼噜声有多响，记录峰值和平均",
                    systemImage: "waveform",
                    identifier: "tool-snore",
                    action: { selected = .snore }
                )
                Text("更多小工具会陆续放进来。")
                    .font(.caption2)
                    .foregroundStyle(Color.ctTertiary)
                    .padding(.leading, 4)
                    .padding(.top, 6)
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 24 + tabClearance)
        }
    }

    private func toolCard(
        title: String,
        subtitle: String,
        systemImage: String,
        identifier: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: systemImage)
                    .font(.system(size: 22, weight: .medium))
                    .foregroundStyle(accent)
                    .frame(width: 46, height: 46)
                    .background(accent.opacity(0.12), in: Circle())
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).font(.headline)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                        .multilineTextAlignment(.leading)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Color.ctTertiary)
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentCard()
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(identifier)
    }
}
