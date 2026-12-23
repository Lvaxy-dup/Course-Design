import SwiftUI
import SharedCore

/// 「好友课表」（iOS，对应安卓 `ui/timetable/FriendViews.kt`，HANDOFF 第 73 节）。
///
/// 好友 = 扫码进来的 `OrgMember`，和「我的组织」用同一张二维码，但单独存 `friends.json`：
/// 删组织不带走好友，删好友也不动组织。存储 / 周次对齐 / 更新时间文案都在 `:core` 的 Friend.kt。

/// 好友列表：Documents/friends.json（和 orgs.json 同级），完全离线。
let sharedFriendStore: FriendStore = {
    let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    return FriendStore(file: DocumentsFileStore(url: docs.appendingPathComponent("friends.json")))
}()

/// 课表页正在看谁。nil = 自己。放单例里：切标签 / 课表视图重建都不丢。
final class FriendViewing: ObservableObject {
    static let shared = FriendViewing()
    @Published var friendId: String?
}

/// 好友的第二行：班级 · 几门课 · 几天前更新。
func friendDetail(_ friend: OrgMember, withCourseCount: Bool) -> String {
    var parts: [String] = []
    if friend.timetableSource == "class" { parts.append("班级课表参考 · " + friend.sourceTerm) }
    if !friend.className.isEmpty { parts.append(friend.className) }
    if withCourseCount { parts.append("\(friend.courses.count) 门课") }
    if !friend.timeUnconfirmed.isEmpty { parts.append("\(friend.timeUnconfirmed.count) 项时间待确认") }
    let updated = FriendTimetable.shared.updatedLabel(
        importedAtEpochMs: friend.importedAtEpochMs,
        nowEpochMs: orgNowMs()
    )
    if !updated.isEmpty { parts.append(updated) }
    return parts.joined(separator: " · ")
}

// MARK: - 周次旁的「我 ▾ / 李四 ▾」

struct ViewerChip: View {
    let friendName: String?
    let onTap: () -> Void
    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let isFriend = friendName != nil
        Button(action: onTap) {
            HStack(spacing: 2) {
                Text(friendName ?? "我")
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                    .truncationMode(.tail)
                    .frame(maxWidth: 84)
                Image(systemName: "chevron.down")
                    .font(.caption2.weight(.bold))
            }
            .padding(.leading, 10)
            .padding(.trailing, 8)
            .frame(minHeight: 28)
            .foregroundStyle(isFriend ? Color.white : Color.ctSecondary)
            .background(isFriend ? AnyShapeStyle(accent) : AnyShapeStyle(CT.face(scheme)), in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(isFriend ? "正在看\(friendName ?? "")的课表，点按切换" : "切换看谁的课表")
        .accessibilityIdentifier("viewer-chip")
    }
}

// MARK: - 看好友时的只读提示条

struct FriendBanner: View {
    let name: String
    let detail: String
    let timeUnconfirmed: [WeekOnlyCourse]
    let onBackToMine: () -> Void
    @Environment(\.themeAccent) private var accent

    private var unconfirmedSummary: String {
        let names = timeUnconfirmed.prefix(2)
            .map { $0.name + "（" + $0.weeksLabel + "）" }
            .joined(separator: "；")
        return "时间待确认 · " + "\(timeUnconfirmed.count)" + " 项：" + names
    }

    var body: some View {
        HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 1) {
                // 大字体下「只读」不能被省略号吃掉：文案尽量短，放不下就换行
                Text("「\(name)」的课表 · 只读")
                    .font(.footnote.weight(.semibold))
                    .lineLimit(2)
                if !detail.isEmpty {
                    Text(detail)
                        .font(.caption2)
                        .foregroundStyle(Color.ctSecondary)
                        .lineLimit(1)
                }
                if !timeUnconfirmed.isEmpty {
                    Text(unconfirmedSummary)
                        .font(.caption2)
                        .foregroundStyle(Color.ctSecondary)
                        .lineLimit(2)
                }
            }
            Spacer(minLength: 0)
            Button("回到我的", action: onBackToMine)
                .font(.footnote.weight(.semibold))
                .buttonStyle(.plain)
                .foregroundStyle(accent.ctAsTextAccent)
                .accessibilityIdentifier("friend-back-to-mine")
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .background(accent.opacity(0.10), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .padding(.horizontal, screenMarginForFriend)
        .padding(.bottom, 4)
    }
}

/// 看自己的课表时，只有周次、没有固定星期/节次的安排单独提示，不画进网格（安卓 UnconfirmedBanner）。
/// 看好友时这些已经写在 FriendBanner 里，不重复。
struct UnconfirmedBanner: View {
    let items: [WeekOnlyCourse]
    @Environment(\.colorScheme) private var scheme

    private var summary: String {
        items.prefix(3).map { $0.name + "（" + $0.weeksLabel + "）" }.joined(separator: "；") +
            (items.count > 3 ? " 等 \(items.count) 项" : "")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("时间待确认 · \(items.count) 项")
                .font(.footnote.weight(.semibold))
            Text(summary)
                .font(.caption2)
                .foregroundStyle(Color.ctSecondary)
                .lineLimit(2)
            Text("这些安排只有周次，没有固定星期/节次，未编入网格。")
                .font(.caption2)
                .foregroundStyle(Color.ctSecondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .background(CT.face(scheme), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .padding(.horizontal, screenMarginForFriend)
        .padding(.bottom, 4)
        .accessibilityIdentifier("unconfirmed-banner")
    }
}

/// 和课表页的 screenMargin 一致（那边是 private）。
let screenMarginForFriend: CGFloat = 12

// MARK: - 「看谁的课表」

struct FriendSwitcherSheet: View {
    let selectedId: String?
    let onSelect: (String?) -> Void
    let onAddFriend: () -> Void
    let onShowMyQr: () -> Void

    @ObservedObject private var watcher = StoreWatcher.shared
    @Environment(\.colorScheme) private var scheme
    @Environment(\.themeAccent) private var accent
    @State private var pendingRemove: OrgMember?

    var body: some View {
        let friends = sharedFriendStore.current.friends
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text("看谁的课表")
                    .font(.system(.title3, design: .serif).weight(.semibold))
                    .padding(.horizontal, 24)
                    .padding(.top, 24)
                Text("课表保存在本机，可离线查看。按班级重新查询或再扫个人二维码，可更新对应课表。")
                    .font(.caption)
                    .foregroundStyle(Color.ctSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 24)
                    .padding(.top, 4)
                    .padding(.bottom, 8)

                row(name: "我", detail: "我的课表（可编辑）", avatar: "我", selected: selectedId == nil, friend: nil)
                ForEach(friends, id: \.id) { friend in
                    Divider().padding(.leading, 76).padding(.trailing, 24)
                    row(
                        name: friend.name,
                        detail: friendDetail(friend, withCourseCount: true),
                        avatar: String(friend.name.trimmingCharacters(in: .whitespaces).prefix(1)),
                        selected: selectedId == friend.id,
                        friend: friend
                    )
                }

                if friends.isEmpty {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("还没有好友").font(.subheadline.weight(.semibold))
                        Text("点「添加朋友课表」按班级查询；也可让同学打开「我的 → 我的课表二维码」后扫码导入个人课表；" +
                             "截图发给你也可以，从相册选。")
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .padding(14)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(CT.face(scheme), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .padding(.horizontal, 20)
                    .padding(.vertical, 8)
                }

                HStack(spacing: 10) {
                    Button(action: onAddFriend) {
                        Text("添加朋友课表")
                            .font(.subheadline.weight(.semibold))
                            .lineLimit(1)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .foregroundStyle(Color.white)
                            .background(accent, in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("friend-add")
                    Button(action: onShowMyQr) {
                        Text("我的二维码")
                            .font(.subheadline.weight(.semibold))
                            .lineLimit(1)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .foregroundStyle(Color.primary)
                            .overlay(Capsule().strokeBorder(CT.contentCardStroke(scheme)))
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("friend-my-qr")
                }
                .padding(.horizontal, 20)
                .padding(.top, 16)
                .padding(.bottom, 20)
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .alert(
            "删除好友",
            isPresented: Binding(get: { pendingRemove != nil }, set: { if !$0 { pendingRemove = nil } }),
            presenting: pendingRemove
        ) { friend in
            Button("删除", role: .destructive) {
                if friend.id == selectedId { onSelect(nil) }
                sharedFriendStore.remove(id: friend.id)
                StoreWatcher.shared.revision += 1
                pendingRemove = nil
            }
            Button("取消", role: .cancel) { pendingRemove = nil }
        } message: { friend in
            Text("把「\(friend.name)」和他的课表从这台手机上删掉？之后可按班级查询或扫码重新添加。")
        }
    }

    private func row(name: String, detail: String, avatar: String, selected: Bool, friend: OrgMember?) -> some View {
        let colors = CoursePalettesKt.courseColorsFor(
            courseName: name,
            colorIndex: -1,
            dark: scheme == .dark,
            saturationBoost: sharedStore.current.settings.courseSaturation
        )
        return HStack(spacing: 16) {
            Text(avatar.isEmpty ? "?" : avatar)
                .font(.headline)
                .foregroundStyle(Color(argb: colors.content))
                .frame(width: 40, height: 40)
                .background(Color(argb: colors.container), in: Circle())
            VStack(alignment: .leading, spacing: 2) {
                Text(name).font(.body.weight(.medium)).lineLimit(1)
                if !detail.isEmpty {
                    Text(detail)
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                        .lineLimit(2)
                }
            }
            Spacer(minLength: 0)
            Image(systemName: selected ? "largecircle.fill.circle" : "circle")
                .font(.title3)
                .foregroundStyle(selected ? accent : Color.ctSecondary)
            if let friend {
                Button {
                    pendingRemove = friend
                } label: {
                    Image(systemName: "xmark")
                        .font(.body.weight(.semibold))
                        .frame(width: 40, height: 40)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("删除好友\(name)")
            } else {
                // 和带删除按钮的行对齐单选圈
                Color.clear.frame(width: 40, height: 40)
            }
        }
        .padding(.leading, 20)
        .padding(.trailing, 8)
        .frame(minHeight: 64)
        .contentShape(Rectangle())
        .onTapGesture { onSelect(friend?.id) }
        .accessibilityAddTraits(selected ? AccessibilityTraits([.isButton, .isSelected]) : AccessibilityTraits.isButton)
    }
}

// MARK: - 好友课程的只读详情

/// sheet(item:) 要 Identifiable。
struct FriendCourseItem: Identifiable {
    let id: String
    let course: Course
    let owner: String
}

struct FriendCourseSheet: View {
    let item: FriendCourseItem
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let course = item.course
        let colors = CoursePalettesKt.courseColorsFor(
            courseName: course.name,
            colorIndex: course.colorIndex,
            dark: scheme == .dark,
            saturationBoost: sharedStore.current.settings.courseSaturation
        )
        VStack(alignment: .leading, spacing: 12) {
            Text("「\(item.owner)」的课 · 只读")
                .font(.footnote)
                .foregroundStyle(Color.ctSecondary)
            HStack(spacing: 10) {
                Circle().fill(Color(argb: colors.container)).frame(width: 12, height: 12)
                Text(CourseDisplay.shared.title(course: course))
                    .font(.title3.weight(.semibold))
            }
            detailLine("时间", CourseDisplay.shared.whenLabel(course: course))
            detailLine("周次", CourseDisplay.shared.weeks(course: course))
            detailLine("教师", CourseDisplay.shared.value(text: course.teacher))
            detailLine("教室", CourseDisplay.shared.value(text: course.location))
            Spacer(minLength: 0)
        }
        .padding(24)
        .frame(maxWidth: .infinity, alignment: .leading)
        .presentationDetents([.height(300)])
        .presentationDragIndicator(.visible)
    }

    private func detailLine(_ label: String, _ value: String) -> some View {
        HStack(alignment: .top, spacing: 0) {
            Text(label)
                .font(.body)
                .foregroundStyle(Color.ctSecondary)
                .frame(width: 56, alignment: .leading)
            Text(value).font(.body)
        }
    }
}

// MARK: - 从切换弹层进去的两页：扫码添加好友 / 我的二维码

enum FriendRoute: String, Identifiable {
    case scan
    case myQr
    var id: String { rawValue }
}

struct FriendRouteSheet: View {
    let route: FriendRoute
    /// 扫码加到的好友 id：调用方据此直接切到他的课表。
    let onFriendAdded: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text(route == .scan ? "添加朋友课表" : "我的课表二维码").font(.headline)
                Spacer()
                Button("完成") { dismiss() }
                    .font(.body.weight(.semibold))
                    .accessibilityIdentifier("friend-route-close")
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 14)

            switch route {
            case .scan:
                // 按班级保存后直接收起，回到课表看到的就是他的课表。
                MemberImportView(onDone: { dismiss() }, saveLabel: "添加到朋友课表", onSaved: { outcome in
                    dismiss()
                    ToastCenter.shared.show(outcome.noticeText)
                }, onImported: { member in
                    let imported = sharedFriendStore.add(member: member, epochMs: orgNowMs())
                    StoreWatcher.shared.revision += 1
                    let className = member.className.isEmpty ? "未填班级" : member.className
                    if let added = imported as? OrgMemberImportAdded {
                        onFriendAdded(added.member.id)
                        return MemberScanOutcome(
                            success: true,
                            title: "已添加好友",
                            message: "\(member.name)（\(className)）的 \(member.courses.count) 门课已保存。" +
                                "点「完成」回到课表就是他的课表，点周次旁的名字可以切回自己。",
                            notice: "已添加 \(member.name) · \(member.courses.count) 门课，点「回到我的」可切回自己"
                        )
                    } else if let updated = imported as? OrgMemberImportUpdated {
                        onFriendAdded(updated.member.id)
                        return MemberScanOutcome(
                            success: true,
                            title: "已更新好友课表",
                            message: "\(member.name)（\(className)）之前就是你的好友，课表已换成本次导入的（\(member.courses.count) 门课）。",
                            notice: "已更新 \(member.name) 的课表 · \(member.courses.count) 门课"
                        )
                    }
                    return MemberScanOutcome(
                        success: false,
                        title: "没能添加好友",
                        message: "二维码里没有姓名，请对方填上姓名后重新生成。"
                    )
                })
            case .myQr:
                ScrollView {
                    OrgQrView()
                        .padding(.horizontal, 16)
                        .padding(.top, 4)
                        .padding(.bottom, 24)
                }
            }
        }
        .presentationDragIndicator(.visible)
    }
}
