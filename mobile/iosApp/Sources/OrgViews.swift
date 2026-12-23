import SwiftUI
import CoreImage
import SharedCore

/// 「我的组织」的原生界面（iOS）：列表 / 详情 / 一周可用性表 / 我的二维码。
///
/// 和安卓 `OrgScreens.kt` 一一对应：数据模型、二维码编解码、可用性聚合全在 :core，
/// 这里只负责画出来。视觉沿用 `contentCard()` + 细描边，不新造颜色。
///
/// 「我」不落盘：每次用当前课表 + 作息实时拼一份快照（`FriendKt.shareMemberOf`，带周次 / 开学日期 / 作息起止），
/// 所以改了课表之后可用性表和二维码都跟着变。

/// 当前时间的 epoch 毫秒。Kotlin 侧是 Long。
func orgNowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

// MARK: - 列表

struct OrgListView: View {
    @ObservedObject private var watcher = StoreWatcher.shared
    @Environment(\.colorScheme) private var scheme
    let onOpen: (Organization) -> Void
    @State private var showCreate = false

    var body: some View {
        let orgs = sharedOrgStore.current.organizations
        VStack(alignment: .leading, spacing: 12) {
            orgCard {
                orgActionRow(
                    title: "创建组织",
                    subtitle: "起个名字，之后让同学扫码加入",
                    identifier: "org-create"
                ) { showCreate = true }
            }

            if orgs.isEmpty {
                Text("还没有组织。创建之后，把你的二维码给同学扫，或者扫同学的二维码，" +
                     "他们的课表就会出现在「一周可用性」里。")
                    .font(.subheadline)
                    .foregroundStyle(Color.ctSecondary)
                    .padding(16)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentCard()
            } else {
                ForEach(orgs, id: \.id) { org in
                    orgCard {
                        orgActionRow(
                            title: org.name,
                            subtitle: orgSummary(org),
                            identifier: "org-row-" + org.id
                        ) { onOpen(org) }
                    }
                }
            }
        }
        .sheet(isPresented: $showCreate) {
            CreateOrgSheet { org in
                showCreate = false
                onOpen(org)
            }
        }
    }

    private func orgSummary(_ org: Organization) -> String {
        var parts = ["我"]
        if !org.members.isEmpty { parts[0] = "我 + \(org.members.count) 位成员" }
        let created = JwCacheStoreKt.epochMillisLabel(epochMs: org.createdAtEpochMs)
        if !created.isEmpty { parts.append("创建于 " + created) }
        return parts.joined(separator: " · ")
    }
}

// MARK: - 创建组织

private struct CreateOrgSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    let onCreated: (Organization) -> Void

    @State private var name = ""
    @State private var error: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("创建组织")
                .font(.title3.weight(.semibold))
            Text("给这个小组起个名字（最多 30 个字）。所有数据只存在这台手机上。")
                .font(.subheadline)
                .foregroundStyle(Color.ctSecondary)
                .fixedSize(horizontal: false, vertical: true)

            orgField("例如：算法小组", text: $name, identifier: "org-name-field", scheme: scheme)

            if let error {
                Text(error)
                    .font(.caption)
                    .foregroundStyle(CT.danger)
            }
            Spacer(minLength: 0)

            HStack {
                Button("取消") { dismiss() }
                    .accessibilityIdentifier("org-create-cancel")
                Spacer()
                Button("创建") { create() }
                    .buttonStyle(.borderedProminent)
                    .accessibilityIdentifier("org-create-confirm")
            }
        }
        .padding(20)
        .presentationDetents([.height(320)])
        .presentationDragIndicator(.visible)
    }

    private func create() {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            error = "名字不能为空"
            return
        }
        guard let org = sharedOrgStore.createOrganization(name: trimmed, epochMs: orgNowMs()) else {
            error = "已经有同名组织，换个名字吧"
            return
        }
        StoreWatcher.shared.revision += 1
        dismiss()
        onCreated(org)
    }
}

// MARK: - 详情

struct OrgDetailView: View {
    let orgId: String
    let onOpenQr: () -> Void
    let onOpenScan: () -> Void
    let onDeleted: () -> Void

    @ObservedObject private var watcher = StoreWatcher.shared
    @Environment(\.colorScheme) private var scheme

    @State private var pendingAlert: OrgAlert?
    @State private var selectedWeek: Int32 = OrgAvailability.shared.currentWeek(semester: sharedStore.current.semester, epochMs: orgNowMs())

    private enum OrgAlert: Identifiable {
        case remove(OrgMember)
        case exit

        var id: String {
            switch self {
            case .remove(let member): return "remove-" + member.id
            case .exit: return "exit"
            }
        }
    }

    var body: some View {
        Group {
            if let org = sharedOrgStore.current.organizations.first(where: { $0.id == orgId }) {
                content(org)
            } else {
                Text("这个组织已经不在了，返回上一级重新选择。")
                    .font(.subheadline)
                    .foregroundStyle(Color.ctSecondary)
                    .padding(16)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentCard()
            }
        }
        .alert(item: $pendingAlert) { alert in
            switch alert {
            case .remove(let member):
                return Alert(
                    title: Text("移除成员"),
                    message: Text("把「\(member.name)」和他的课表从组织里删掉？删掉之后可用性表会立刻更新。"),
                    primaryButton: .destructive(Text("移除")) { removeMember(member.id) },
                    secondaryButton: .cancel(Text("取消"))
                )
            case .exit:
                return Alert(
                    title: Text("退出组织"),
                    message: Text("这个组织和里面的成员课表会从这台手机删掉，不能恢复。"),
                    primaryButton: .destructive(Text("退出并删除")) { deleteOrg() },
                    secondaryButton: .cancel(Text("取消"))
                )
            }
        }
    }

    private func content(_ org: Organization) -> some View {
        let myName = selfName()
        let myClass = selfClass()

        return VStack(alignment: .leading, spacing: 12) {
            orgCard {
                VStack(alignment: .leading, spacing: 2) {
                    Text(org.name).font(.headline)
                    Text("我 + \(org.members.count) 位成员 · 全部存在本机")
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
            }

            orgCard {
                orgActionRow(
                    title: "我的课表二维码",
                    subtitle: "同学扫我：姓名 + 班级 + 我的课表",
                    identifier: "org-qr"
                ) { onOpenQr() }
                divider()
                orgActionRow(
                    title: "导入成员",
                    subtitle: "按班级查询，或扫描个人课表二维码",
                    identifier: "org-scan"
                ) { onOpenScan() }
            }

            orgCard {
                memberRow(name: myName, className: myClass, isMe: true, identifier: "org-member-me")
                ForEach(Array(org.members.enumerated()), id: \.element.id) { index, member in
                    if index >= 0 { divider() }
                    memberRow(
                        name: member.name,
                        className: member.className + (member.timetableSource == "class" ? " · 班级课表参考 · " + member.sourceTerm : ""),
                        isMe: false,
                        identifier: "org-member-" + member.id
                    ) {
                        pendingAlert = .remove(member)
                    }
                }
            }

            availabilityCard(org: org, myName: myName)

            orgCard {
                Button {
                    pendingAlert = .exit
                } label: {
                    VStack(spacing: 2) {
                        Text("退出组织")
                            .font(.body.weight(.medium))
                            .foregroundStyle(CT.danger)
                        Text("会把这台手机上的组织与成员数据一起清掉")
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(16)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("org-exit")
            }
        }
    }

    private func availabilityCard(org: Organization, myName: String) -> some View {
        let rows = availabilityRows(org: org, myName: myName)
        return orgCard {
            VStack(alignment: .leading, spacing: 0) {
                Text("一周可用性").font(.subheadline.weight(.semibold))
                HStack {
                    Button("上一周") { selectedWeek -= 1 }.disabled(selectedWeek <= 1)
                    Text("第 \(selectedWeek) 周")
                    Button("下一周") { selectedWeek += 1 }.disabled(selectedWeek >= sharedStore.current.semester.totalWeeks)
                }.font(.caption).padding(.vertical, 8)
                Text("行 = 周一到周日，列 = 上午 / 下午；列出这个时间段有课的成员")
                    .font(.caption2)
                    .foregroundStyle(Color.ctSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 2)

                HStack(spacing: 0) {
                    Text("").frame(width: 40, alignment: .leading)
                    Text("上午").font(.caption.weight(.medium)).foregroundStyle(Color.ctSecondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Text("下午").font(.caption.weight(.medium)).foregroundStyle(Color.ctSecondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.top, 10)
                .padding(.bottom, 6)

                divider()

                ForEach(Array(rows.enumerated()), id: \.offset) { index, row in
                    if index > 0 { divider() }
                    HStack(alignment: .top, spacing: 0) {
                        Text(row.label)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(Color.ctSecondary)
                            .frame(width: 40, alignment: .leading)
                        Text(row.morning.text)
                            .font(.caption)
                            .foregroundStyle(row.morning.busy ? Color.primary : Color.ctSecondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.trailing, 6)
                        Text(row.afternoon.text)
                            .font(.caption)
                            .foregroundStyle(row.afternoon.busy ? Color.primary : Color.ctSecondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.trailing, 6)
                    }
                    .padding(.vertical, 9)
                }

                Text("上午 = 12:00 前；下午 = 12:00 起（18:00 后的课暂归下午）。" +
                     "按所选周和各成员开学日期计算。班级课表仅作参考，可能不含个人选课差异；旧二维码缺周次的数据仍需重新导入。")
                    .font(.caption2)
                    .foregroundStyle(Color.ctSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 8)
            }
            .padding(14)
        }
    }

    private func availabilityRows(org: Organization, myName: String) -> [AvailabilityRow] {
        OrgAvailability.shared.tableForWeek(org: org, mine: sharedStore.current, myName: myName, week: selectedWeek)
    }

    private func selfName() -> String {
        let stored = sharedOrgStore.current.selfName
        if !stored.isEmpty { return stored }
        let fromProfile = sharedJwCache.current.profile?.name ?? ""
        return fromProfile.isEmpty ? "我" : fromProfile
    }

    private func selfClass() -> String {
        let stored = sharedOrgStore.current.selfClassName
        if !stored.isEmpty { return stored }
        return sharedJwCache.current.profile?.className ?? ""
    }

    private func removeMember(_ memberId: String) {
        sharedOrgStore.removeMember(orgId: orgId, memberId: memberId)
        StoreWatcher.shared.revision += 1
    }

    private func deleteOrg() {
        sharedOrgStore.deleteOrganization(id: orgId)
        StoreWatcher.shared.revision += 1
        onDeleted()
    }

    private func divider() -> some View {
        Divider().overlay(CT.contentCardStroke(scheme))
    }
}

// MARK: - 我的二维码

struct OrgQrView: View {
    @ObservedObject private var watcher = StoreWatcher.shared
    @Environment(\.colorScheme) private var scheme

    @State private var name = ""
    @State private var className = ""
    @State private var initialized = false
    @State private var saved = false

    var body: some View {
        let data = sharedStore.current
        // 带上周次 / 开学日期 / 作息起止：对方在课表页看你的课时按真实日期对齐（好友课表，HANDOFF 第 73 节）
        let member = FriendKt.shareMemberOf(
            name: name,
            className: className,
            semester: data.semester,
            courses: data.courses
        )
        let encoded = MemberQrCode.shared.encode(member: member)

        return VStack(alignment: .leading, spacing: 12) {
            orgCard {
                VStack(alignment: .leading, spacing: 10) {
                    Text("二维码里带什么").font(.subheadline.weight(.semibold))
                    Text("姓名 + 班级 + 你的 \(data.courses.count) 门课（含周次）+ 开学日期和作息。" +
                         "只在这台手机上生成，不联网；对方扫到之后，这些内容会存进对方的手机。")
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                        .fixedSize(horizontal: false, vertical: true)

                    labeledField("姓名", text: $name, identifier: "org-self-name", placeholder: "例如：张三")
                    labeledField("班级", text: $className, identifier: "org-self-class", placeholder: "例如：计科2301")

                    HStack(spacing: 8) {
                        Button("记住姓名和班级") {
                            sharedOrgStore.setSelfIdentity(name: name, className: className)
                            StoreWatcher.shared.revision += 1
                            saved = true
                        }
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(orgAccentText(scheme))
                        .accessibilityIdentifier("org-self-save")
                        if saved {
                            Text("已保存").font(.caption2).foregroundStyle(Color.ctSecondary)
                        }
                    }
                }
                .padding(16)
            }

            if let ok = encoded as? MemberQrEncodeEncoded {
                orgCard {
                    VStack(spacing: 10) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                .fill(Color.white)
                            if let image = makeOrgQrImage(ok.text) {
                                Image(uiImage: image)
                                    .interpolation(.none)
                                    .resizable()
                                    .scaledToFit()
                                    .padding(14)
                                    .accessibilityIdentifier("org-qr-image")
                            } else {
                                Text("生成二维码失败").foregroundStyle(CT.danger)
                            }
                        }
                        .frame(width: 264, height: 264)

                        Text("内容 " + String(ok.bytes) + " 字节 · 上限 " +
                             String(MemberQrCode.shared.MAX_CONTENT_BYTES) + " 字节（约 1.8 KB）")
                            .font(.caption2)
                            .foregroundStyle(Color.ctSecondary)
                            .accessibilityIdentifier("org-qr-size")

                        Text("加好友：对方在课表页点周次旁的「我 ▾」→「扫码添加好友」，就能切换着看你的课表。\n" +
                             "进组织：对方打开「我的组织 → 导入成员」扫这张码，你会出现在「一周可用性」里。")
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(16)
                }
            } else if let large = encoded as? MemberQrEncodeTooLarge {
                errorCard(
                    title: "二维码内容太大，没有生成",
                    body: "当前 " + String(large.bytes) + " 字节，安全上限 " + String(large.limit) + " 字节。继续压缩会生成一张" +
                        "扫不出来的码，所以这里直接停下。可以先删掉一些课程再试。"
                )
            } else if let failed = encoded as? MemberQrEncodeFailed {
                errorCard(title: "还不能生成二维码", body: failed.message + "。填上姓名后再看这一页。")
            }
        }
        .onAppear {
            guard !initialized else { return }
            let org = sharedOrgStore.current
            let profile = sharedJwCache.current.profile
            name = org.selfName.isEmpty ? (profile?.name ?? "") : org.selfName
            className = org.selfClassName.isEmpty ? (profile?.className ?? "") : org.selfClassName
            initialized = true
        }
        .onChange(of: name) { _, _ in saved = false }
        .onChange(of: className) { _, _ in saved = false }
    }

    private func labeledField(
        _ title: String,
        text: Binding<String>,
        identifier: String,
        placeholder: String
    ) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.caption).foregroundStyle(Color.ctSecondary)
            orgField(placeholder, text: text, identifier: identifier, scheme: scheme)
        }
    }

    private func errorCard(title: String, body: String) -> some View {
        orgCard {
            VStack(alignment: .leading, spacing: 6) {
                Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(CT.danger)
                Text(body)
                    .font(.caption)
                    .foregroundStyle(Color.ctSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// CoreImage 生成二维码：M 级纠错（capacity first），和安卓 ZXing 的设置一致。
func makeOrgQrImage(_ text: String) -> UIImage? {
    guard let filter = CIFilter(name: "CIQRCodeGenerator") else { return nil }
    filter.setValue(Data(text.utf8), forKey: "inputMessage")
    filter.setValue("M", forKey: "inputCorrectionLevel")
    guard let output = filter.outputImage else { return nil }
    let scaled = output.transformed(by: CGAffineTransform(scaleX: 12, y: 12))
    let context = CIContext()
    guard let cg = context.createCGImage(scaled, from: scaled.extent) else { return nil }
    return UIImage(cgImage: cg)
}

// MARK: - 小零件（和 ProfileView 的观感一致）

/// 输入框的「面」用 App 自己的令牌，不用系统的 .roundedBorder——
/// 深色下系统输入框是近黑色，在磨砂玻璃上像两个黑洞（和 HANDOFF 第 30/32 节同一类问题）。
func orgField(
    _ placeholder: String,
    text: Binding<String>,
    identifier: String,
    scheme: ColorScheme
) -> some View {
    TextField(placeholder, text: text)
        .textFieldStyle(.plain)
        .autocorrectionDisabled()
        .textInputAutocapitalization(.never)
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(CT.face(scheme), in: RoundedRectangle(cornerRadius: CT.radiusSm, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: CT.radiusSm, style: .continuous)
                .strokeBorder(CT.contentCardStroke(scheme), lineWidth: 1)
        )
        .accessibilityIdentifier(identifier)
}

@ViewBuilder
/// 强调色当文字用：浅色用 accent-text，深色提亮（和 CT.accent.ctAsTextAccent 同一套规则）。
func orgAccentText(_ scheme: ColorScheme) -> Color {
    scheme == .dark ? CT.accent.ctAsTextAccent : CT.accentText
}

@ViewBuilder
func orgCard<Content: View>(@ViewBuilder content: () -> Content) -> some View {
    VStack(alignment: .leading, spacing: 0) { content() }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentCard()
}

struct OrgActionRowView: View {
    @Environment(\.colorScheme) private var scheme
    let title: String
    let subtitle: String
    let identifier: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.body).foregroundStyle(Color.primary)
                    if !subtitle.isEmpty {
                        Text(subtitle).font(.caption).foregroundStyle(Color.ctSecondary)
                    }
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Color.ctTertiary)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 14)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(identifier)
    }
}

func orgActionRow(
    title: String,
    subtitle: String,
    identifier: String,
    action: @escaping () -> Void
) -> OrgActionRowView {
    OrgActionRowView(title: title, subtitle: subtitle, identifier: identifier, action: action)
}

private struct OrgMemberRow: View {
    @Environment(\.colorScheme) private var scheme
    let name: String
    let className: String
    let isMe: Bool
    let onRemove: (() -> Void)?

    var body: some View {
        HStack(spacing: 12) {
            ZStack {
                Circle().fill(CT.accent.opacity(0.18))
                Text(String(name.prefix(1)).isEmpty ? "?" : String(name.prefix(1)))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(CT.accentText)
            }
            .frame(width: 34, height: 34)

            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(name).font(.body).lineLimit(1)
                    if isMe, name != "我" {
                        Text("我")
                            .font(.caption2)
                            .foregroundStyle(CT.accentText)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 1)
                            .background(CT.accent.opacity(0.18), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                    }
                }
                if !className.isEmpty {
                    Text(className).font(.caption2).foregroundStyle(Color.ctSecondary)
                }
            }
            Spacer(minLength: 0)
            if let onRemove, !isMe {
                Button("移除", action: onRemove)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(CT.danger)
                    .buttonStyle(.plain)
            }
        }
        .padding(.leading, 16)
        .padding(.trailing, 16)
        .padding(.vertical, 12)
    }
}

private func memberRow(
    name: String,
    className: String,
    isMe: Bool,
    identifier: String,
    onRemove: (() -> Void)? = nil
) -> some View {
    OrgMemberRow(name: name, className: className, isMe: isMe, onRemove: onRemove)
        .accessibilityIdentifier(identifier)
}
