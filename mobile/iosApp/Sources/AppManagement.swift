import Foundation
import ImageIO
import SwiftUI
import UIKit
import Combine
import SharedCore

private final class ManagementRedirectPolicy: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                    completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}

/// 只在本地比较 App Store 版本及系统兼容性，构建号仅用于公告和统计。
struct StoreUpdate: Equatable {
    let version: String
    let title: String
    let notes: String
    let reason: String
    var required: Bool { !reason.isEmpty }
    static let storeURL = URL(string: "https://app.example.invalid/course")!

    private struct Policy: Decodable {
        let version, minSystem, minVersion, title, notes, reason: String
    }
    private struct Envelope: Decodable { let iosPolicy: Policy? }

    // 1.10 高于 1.9，1.3 与 1.3.0 相同。不认识的格式不触发更新。
    private static func components(_ text: String) -> [Int]? {
        let parts = text.split(separator: ".", omittingEmptySubsequences: false)
        guard (2...3).contains(parts.count) else { return nil }
        var result = [Int]()
        for part in parts {
            guard (1...6).contains(part.count), let number = Int(part), number >= 0,
                  String(number) == String(part) else { return nil }
            result.append(number)
        }
        if result.count == 2 { result.append(0) }
        return result
    }

    static func available(in text: String) -> StoreUpdate? {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        guard let envelope = try? decoder.decode(Envelope.self, from: Data(text.utf8)),
              let rule = envelope.iosPolicy,
              let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String,
              let installed = components(version), let target = components(rule.version),
              installed.lexicographicallyPrecedes(target),
              let system = components(rule.minSystem),
              ProcessInfo.processInfo.isOperatingSystemAtLeast(OperatingSystemVersion(
                majorVersion: system[0], minorVersion: system[1], patchVersion: system[2]
              )) else { return nil }
        var reason = ""
        if let minimum = components(rule.minVersion), !target.lexicographicallyPrecedes(minimum),
           installed.lexicographicallyPrecedes(minimum) {
            reason = rule.reason.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return StoreUpdate(version: rule.version, title: rule.title, notes: rule.notes, reason: reason)
    }
}

/// Only the public API is used. iOS does not consume Android APK upgrade/forced-update rules.
@MainActor
final class AppManagementCenter: ObservableObject {
    static let shared = AppManagementCenter()
    @Published private(set) var bootstrap: AppBootstrap?
    @Published private(set) var storeUpdate: StoreUpdate?
    @Published private(set) var updatePrompt: StoreUpdate?

    func postponeUpdate() {
        guard let update = updatePrompt, !update.required else { return }
        UserDefaults.standard.set(update.version + ":" + Self.today(), forKey: "management.snoozedUpdate")
        updatePrompt = nil
    }

    func showUpdate() {
        guard ProcessInfo.processInfo.systemUptime < expiresAt else { return }
        updatePrompt = storeUpdate
    }

    private func setUpdate(_ update: StoreUpdate?) {
        storeUpdate = update
        if let update, !update.required,
           UserDefaults.standard.string(forKey: "management.snoozedUpdate") == update.version + ":" + Self.today() {
            updatePrompt = nil
        } else {
            updatePrompt = update
        }
    }

    private func clearPolicy() {
        bootstrap = nil
        setUpdate(nil)
        expiresAt = 0
    }

    @Published private(set) var announcements: [AppAnnouncement] = []
    @Published private(set) var busy = false
    @Published private(set) var message = ""
    @Published private(set) var readIds: Set<Int32> = []
    @Published private(set) var nextCursor: Int32?
    private let images = NSCache<NSString, UIImage>()
    @Published private(set) var noticeSession = 0
    private var prompted = false
    private var checkedAt: TimeInterval?
    private var dailyAttemptAt: TimeInterval?
    private var pendingDailyRefresh = false
    private var expiresAt: TimeInterval = 0
    private var serverOffset: TimeInterval = 0
    private var expiry: Task<Void, Never>?
    private let redirects = ManagementRedirectPolicy()
    private lazy var session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.httpCookieStorage = nil
        config.urlCache = nil
        config.timeoutIntervalForRequest = 15
        config.timeoutIntervalForResource = 25
        return URLSession(configuration: config, delegate: redirects, delegateQueue: nil)
    }()
    private var versionCode: Int32 { Int32(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "1") ?? 1 }
    private var origin: URL? {
        let value = (Bundle.main.object(forInfoDictionaryKey: "ManagementAPIOrigin") as? String ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: value), url.scheme == "https", url.host != nil,
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil,
              url.path.isEmpty || url.path == "/" else { return nil }
        return url
    }
    var configured: Bool { origin != nil }
    var unreadCount: Int { announcements.filter { !readIds.contains($0.id) }.count }

    private init() {
        readIds = Set((UserDefaults.standard.array(forKey: "management.readIDs") as? [Int] ?? []).compactMap { Int32(exactly: $0) })
    }

    func maintenance(_ key: String) -> String? {
        guard ProcessInfo.processInfo.systemUptime < expiresAt else { return nil }
        return bootstrap?.maintenanceMessage(key: key)
    }

    func onForeground() {
        prompted = false
        if ProcessInfo.processInfo.systemUptime >= expiresAt { clearPolicy() }
        announcements = visible(announcements)
        noticeSession += 1
        Task { await refresh() }
    }

    /// 自动登录教务前问一下开关（和安卓 AppManagement.allows 一致）：正在检查就等它，
    /// 没有新鲜规则就现取一次；取不到按开放处理。后台问的这一次不计入「今天在用」。
    func allows(_ key: String) async -> Bool {
        guard configured else { return true }
        for _ in 0..<40 where busy { try? await Task.sleep(nanoseconds: 200_000_000) }
        let uptime = ProcessInfo.processInfo.systemUptime
        let recent = checkedAt.map { uptime >= $0 && uptime - $0 < 60 } ?? false
        if (bootstrap == nil || uptime >= expiresAt) && !recent && !busy {
            await refresh(manual: true, countDaily: false)
        }
        return maintenance(key) == nil
    }

    /// 同后台按北京时间划分自然日，设备更改时区不重复计数。
    private static func today() -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 8 * 3600)!
        let parts = calendar.dateComponents([.year, .month, .day], from: Date())
        return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }

    func refresh(manual: Bool = false, countDaily: Bool = true) async {
        guard configured else { message = "还没有连上更新服务。"; return }
        let day = Self.today()
        let needsDaily = countDaily && UserDefaults.standard.string(forKey: "management.usageDay") != day
        if busy {
            // 查维护开关和翻公告都可能占用请求；结束后补上这次前台统计。
            if needsDaily { pendingDailyRefresh = true }
            return
        }
        let uptime = ProcessInfo.processInfo.systemUptime
        // 当天尚未计数时跳过公告刷新间隔，网络失败后再自动尝试至少间隔 30 秒。
        let recentlyAttemptedDaily = dailyAttemptAt.map { uptime >= $0 && uptime - $0 < 30 } ?? false
        let daily = needsDaily && (manual || !recentlyAttemptedDaily)
        let interval: TimeInterval = storeUpdate?.required == true ? 30 : 900
        if !manual, !daily, let checkedAt, uptime >= checkedAt, uptime - checkedAt < interval { return }
        busy = true
        checkedAt = uptime
        if daily { dailyAttemptAt = uptime }
        defer { finishRequest() }
        do {
            let text = try await get("bootstrap", daily: daily)
            let value = try ManagementProtocol.shared.parseBootstrap(text: text)
            if daily { UserDefaults.standard.set(day, forKey: "management.usageDay") }
            setUpdate(StoreUpdate.available(in: text))
            bootstrap = value
            serverOffset = TimeInterval(value.serverTime) - Date().timeIntervalSince1970
            let ttl = min(max(value.ttlSeconds, 1), 3600)
            expiresAt = ProcessInfo.processInfo.systemUptime + TimeInterval(ttl)
            expiry?.cancel()
            expiry = Task { [weak self] in
                do { try await Task.sleep(nanoseconds: UInt64(ttl) * 1_000_000_000) } catch { return }
                self?.clearPolicy()
                self?.message = "点右侧按钮重新检查更新"
            }
            do {
                let page = try ManagementProtocol.shared.parseAnnouncements(text: try await get("announcements"))
                announcements = visible(page.items)
                nextCursor = page.nextCursor?.int32Value
                message = storeUpdate.map { "可更新至 " + $0.version } ?? "刚刚检查过，暂无可用更新"
            } catch { message = "公告没刷新成功，稍后再试。" }
        } catch {
            clearPolicy()
            expiry?.cancel()
            message = "暂时连不上，稍后再试。课表不受影响。"
        }
    }

    func loadMore() async {
        guard !busy, let cursor = nextCursor else { return }
        busy = true
        defer { finishRequest() }
        do {
            let page = try ManagementProtocol.shared.parseAnnouncements(text: try await get("announcements", before: cursor))
            announcements = visible(announcements + page.items)
            nextCursor = page.nextCursor?.int32Value
            if let nextCursor, nextCursor >= cursor { self.nextCursor = nil }
        } catch { message = "没加载出来，再试一次吧。" }
    }

    private func finishRequest() {
        busy = false
        guard pendingDailyRefresh else { return }
        pendingDailyRefresh = false
        if UserDefaults.standard.string(forKey: "management.usageDay") != Self.today() {
            Task { await refresh() }
        }
    }

    func markRead(_ id: Int32) { markRead([id]) }

    func markRead(_ ids: [Int32]) {
        readIds = Set(readIds.union(ids).sorted(by: >).prefix(1000))
        UserDefaults.standard.set(readIds.map { Int($0) }, forKey: "management.readIDs")
    }


    private func visible(_ items: [AppAnnouncement]) -> [AppAnnouncement] {
        var seen = Set<Int32>()
        let now = Int64(Date().timeIntervalSince1970 + serverOffset)
        return items.filter { ($0.platform == "all" || $0.platform == "ios") && $0.visibleAt(serverNow: now, versionCode: versionCode, appChannel: "stable") && seen.insert($0.id).inserted }
    }

    func nextPrompt() -> AppAnnouncement? {
        guard !prompted, !busy, updatePrompt == nil else { return nil }
        let prefs = UserDefaults.standard
        let today = Self.today()
        let eligible = visible(announcements).filter { item in
            !readIds.contains(item.id) &&
            item.shouldPrompt(lastDay: prefs.string(forKey: "management.notice.\(item.id)") ?? "", today: today)
        }
        guard let item = eligible.max(by: { $0.priority < $1.priority }) else { return nil }
        prompted = true
        prefs.set(today, forKey: "management.notice.\(item.id)")
        return item
    }

    func image(id: Int32, cover: Bool, revision: Int32) async throws -> UIImage? {
        let slot = cover ? "cover" : "image"
        let key = "\(id):\(slot):\(revision)" as NSString
        if let cached = images.object(forKey: key) { return cached }
        guard let origin, var parts = URLComponents(url: origin, resolvingAgainstBaseURL: false) else { return nil }
        parts.path = "/api/v1/announcements/\(id)/images/\(slot)"
        parts.queryItems = [URLQueryItem(name: "channel", value: "stable"), URLQueryItem(name: "platform", value: "ios"),
                            URLQueryItem(name: "version_code", value: String(versionCode))]
        guard let url = parts.url else { return nil }
        let (bytes, response) = try await session.bytes(for: URLRequest(url: url))
        guard let http = response as? HTTPURLResponse, http.statusCode == 200,
              http.mimeType == "image/jpeg", http.expectedContentLength <= 262144 else { return nil }
        var data = Data()
        for try await byte in bytes {
            guard data.count < 262144 else { return nil }
            data.append(byte)
        }
        let rendered = await Task.detached(priority: .userInitiated) { [data] () -> UIImage? in
            let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true,
                                            kCGImageSourceThumbnailMaxPixelSize: 1600,
                                            kCGImageSourceShouldCacheImmediately: true]
            guard let source = CGImageSourceCreateWithData(data as CFData, nil),
                  let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
            return UIImage(cgImage: image)
        }.value
        if let rendered {
            images.countLimit = 3
            images.setObject(rendered, forKey: key)
        }
        return rendered
    }

    private func get(_ path: String, before: Int32? = nil, daily: Bool = false) async throws -> String {
        guard let origin, var parts = URLComponents(url: origin, resolvingAgainstBaseURL: false) else { throw URLError(.badURL) }
        parts.path = "/api/v1/" + path
        parts.queryItems = [URLQueryItem(name: "channel", value: "stable"), URLQueryItem(name: "version_code", value: String(versionCode))]
        parts.queryItems?.append(URLQueryItem(name: "platform", value: "ios"))
        if daily { parts.queryItems?.append(URLQueryItem(name: "daily", value: "1")) }
        if let before { parts.queryItems?.append(URLQueryItem(name: "before_id", value: String(before))) }
        guard let url = parts.url else { throw URLError(.badURL) }
        var request = URLRequest(url: url)
        request.httpShouldHandleCookies = false
        let (bytes, response) = try await session.bytes(for: request)
        guard let response = response as? HTTPURLResponse, response.statusCode == 200,
              response.expectedContentLength <= 1_048_576 else { throw URLError(.badServerResponse) }
        var data = Data()
        for try await byte in bytes {
            guard data.count < 1_048_576 else { throw URLError(.dataLengthExceedsMaximum) }
            data.append(byte)
        }
        guard let text = String(data: data, encoding: .utf8) else { throw URLError(.cannotDecodeContentData) }
        return text
    }
}

/// 使用根视图上的遮罩，避免与 iPad 引导登录或公告同时争用 sheet。
struct StoreUpdateHost: ViewModifier {
    let enabled: Bool
    @ObservedObject private var management = AppManagementCenter.shared
    @Environment(\.scenePhase) private var phase

    init(enabled: Bool) { self.enabled = enabled }

    func body(content: Content) -> some View {
        let prompt = enabled ? management.updatePrompt : nil
        content
            .allowsHitTesting(prompt == nil)
            .accessibilityHidden(prompt != nil)
            .overlay {
                if let prompt {
                    ZStack {
                        Color.black.opacity(0.55).ignoresSafeArea()
                            .onTapGesture { management.postponeUpdate() }
                            .accessibilityHidden(true)
                        StoreUpdateCard(update: prompt)
                            .id(prompt.version)
                    }
                    .task(id: phase == .active && prompt.required) {
                        // 前台定期重查，使后台暂停或调整强制规则后能自动恢复。
                        guard phase == .active, prompt.required else { return }
                        while !Task.isCancelled {
                            do { try await Task.sleep(for: .seconds(30)) } catch { return }
                            guard !Task.isCancelled else { return }
                            await management.refresh(countDaily: false)
                        }
                    }
                }
            }
    }
}

private struct StoreUpdateCard: View {
    let update: StoreUpdate
    @ObservedObject private var management = AppManagementCenter.shared
    @Environment(\.colorScheme) private var scheme
    @Environment(\.themeAccent) private var accent
    @Environment(\.openURL) private var openURL
    @State private var failed = false

    init(update: StoreUpdate) { self.update = update }

    private var tint: Color {
        update.required ? accent.ctAsTextAccent : Color(argb: scheme == .dark
            ? DesignTokens.shared.DARK_TONE_SAGE : DesignTokens.shared.TONE_SAGE)
    }

    private var heading: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(update.required ? "更新后继续使用" : "发现新版本")
                .font(.subheadline.weight(.medium)).foregroundStyle(tint)
            Text("徐小助 " + update.version).font(.system(.title2, design: .serif))
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(.leading, 22).padding(.trailing, 10).padding(.vertical, 20)
    }

    private var details: some View {
        VStack(alignment: .leading, spacing: 0) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .bottom, spacing: 0) {
                    heading.fixedSize().frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                    Image("UpdateFlight").resizable().scaledToFit().frame(width: 142).accessibilityHidden(true)
                }.fixedSize(horizontal: false, vertical: true)
                heading
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(tint.opacity(0.10))
            VStack(alignment: .leading, spacing: 10) {
                if update.required {
                    Text(update.reason).font(.subheadline).foregroundStyle(tint)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(12).background(tint.opacity(0.09), in: RoundedRectangle(cornerRadius: 10))
                }
                Text(update.title).font(.headline)
                Text(update.notes).font(.subheadline).foregroundStyle(Color.ctSecondary).lineSpacing(4)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 22).padding(.vertical, 18)
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    var body: some View {
        VStack(spacing: 0) {
            ViewThatFits(in: .vertical) {
                details
                VStack(spacing: 0) {
                    ScrollView { details }.frame(maxHeight: 560)
                    Divider().padding(.bottom, 12)
                }
            }
            if failed {
                Text("暂时无法打开商店，请在 App Store 搜索「徐小助」。")
                    .font(.footnote).foregroundStyle(Color.ctSecondary).padding(.horizontal, 20).padding(.bottom, 8)
            }
            Button {
                failed = false
                openURL(StoreUpdate.storeURL) { accepted in failed = !accepted }
            } label: {
                Label("前往 App Store 更新", systemImage: "arrow.up.right")
                    .font(.subheadline.weight(.semibold)).foregroundStyle(.white)
                    .padding(.horizontal, 12).padding(.vertical, 10)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(CT.accentSolid, in: Capsule())
            }
            .buttonStyle(.plain).padding(.horizontal, 20)
            if update.required {
                Button(management.busy ? "正在检查…" : "重新检查") {
                    Task { await management.refresh(manual: true) }
                }.disabled(management.busy).foregroundStyle(tint).frame(minHeight: 48)
            } else {
                Button("稍后再说") { management.postponeUpdate() }
                    .foregroundStyle(Color.ctSecondary).frame(minHeight: 48)
            }
        }
        .padding(.bottom, 6)
        .frame(maxWidth: 400)
        .background(CT.contentSolid(scheme), in: RoundedRectangle(cornerRadius: 28))
        .clipShape(RoundedRectangle(cornerRadius: 28))
        .padding(.horizontal, 20).padding(.vertical, 16)
    }
}

/// 「我的 → 消息中心」保留原有版本信息和手动刷新。
struct AppServicesView: View {
    var navigate: (String) -> Void
    @State private var category = 0
    @ObservedObject private var management = AppManagementCenter.shared
    @State private var selected: AppAnnouncement?
    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme
    @Environment(\.primaryTabClearance) private var tabClearance
    private var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "" }

    private var grouped: [[AppAnnouncement]] {
        let filtered = management.announcements.filter {
            category == 0 || ($0.category == "product") == (category == 2)
        }.sorted { $0.startsAt > $1.startsAt }
        var groups = Array(repeating: [AppAnnouncement](), count: 3)
        for item in filtered {
            let date = Date(timeIntervalSince1970: TimeInterval(item.startsAt))
            let slot = Calendar.current.isDateInToday(date) ? 0 : (Calendar.current.isDateInYesterday(date) ? 1 : 2)
            groups[slot].append(item)
        }
        return groups
    }

    var body: some View {
        let groups = grouped
        ScrollView {
            PullableScrollMark()
            LazyVStack(alignment: .leading, spacing: 0) {
                HStack {
                    Text("消息中心").font(.system(size: 29, weight: .bold, design: .serif))
                    if management.unreadCount > 0 {
                        Text("\(management.unreadCount) 未读").font(.caption).foregroundStyle(accent.ctAsTextAccent)
                            .padding(.horizontal, 8).padding(.vertical, 4).background(accent.opacity(0.11), in: Capsule())
                    }
                    Spacer()
                    Button(management.nextCursor == nil ? "全部已读" : "本页已读") { management.markRead(management.announcements.map(\.id)) }
                        .font(.subheadline).disabled(management.unreadCount == 0)
                }.padding(.vertical, 10)
                HStack(spacing: 25) {
                    ForEach(0..<3, id: \.self) { index in
                        Button { category = index } label: {
                            Text(["全部", "系统公告", "产品更新"][index])
                                .font(.subheadline.weight(category == index ? .semibold : .regular))
                                .foregroundStyle(category == index ? Color.primary : Color.ctSecondary)
                                .padding(.vertical, 13)
                                .overlay(alignment: .bottom) {
                                    if category == index { Capsule().fill(accent).frame(width: 28, height: 3) }
                                }
                        }
                    }
                }
                Divider()
                if groups.allSatisfy({ $0.isEmpty }) {
                    Text(management.busy ? "正在读取消息…" : "这里暂时没有消息").foregroundStyle(Color.ctSecondary).padding(.vertical, 28)
                }
                ForEach(0..<3, id: \.self) { idx in
                    if !groups[idx].isEmpty {
                        Text(["今天","昨天","更早"][idx]).font(.caption).foregroundStyle(Color.ctSecondary).padding(.top, 22)
                        ForEach(groups[idx], id: \.id) { item in
                            Button {
                                management.markRead(item.id)
                                selected = item
                            } label: {
                                NoticeRow(item: item, unread: !management.readIds.contains(item.id))
                            }.buttonStyle(.plain)
                            Divider().padding(.leading, 52)
                        }
                    }
                }
                if management.nextCursor != nil {
                    Button("看更早的消息") { Task { await management.loadMore() } }
                        .disabled(management.busy).padding(.top, 16)
                }
                versionCard.padding(.top, 24)
            }.padding(.horizontal, 20).padding(.bottom, tabClearance + 24)
        }
        .task { await management.refresh() }
        .onChange(of: management.announcements.map(\.id)) { _, ids in
            if let current = selected, !ids.contains(current.id) { selected = nil }
        }
        .sheet(isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } })) {
            if let selected { NoticeSheet(item: selected, navigate: navigate) }
        }
    }

    private var versionCard: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 14) {
                Image("AppMark")
                    .resizable()
                    .scaledToFit()
                    .frame(width: 48, height: 48)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(CT.contentCardStroke(scheme)))
                VStack(alignment: .leading, spacing: 2) {
                    Text("徐小助 · 当前版本").font(.caption.weight(.medium)).tracking(1.2).foregroundStyle(Color.ctSecondary)
                    Text(version).font(.system(.title3, design: .serif)).lineLimit(1)
                    Text(management.message.isEmpty ? "打开 App 时会自动检查" : management.message)
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                }
                Spacer(minLength: 0)
                Button { Task { await management.refresh(manual: true) } } label: {
                    if management.busy { ProgressView() } else { Image(systemName: "arrow.clockwise").font(.title3) }
                }
                .frame(width: 44, height: 44)
                .disabled(!management.configured || management.busy)
                .accessibilityLabel("检查更新")
            }
            if let update = management.storeUpdate {
                Divider()
                Button {
                    management.showUpdate()
                } label: {
                    HStack {
                        Text("查看 " + update.version + " 更新内容")
                        Spacer()
                        Image(systemName: "chevron.right")
                    }.font(.subheadline.weight(.medium)).frame(minHeight: 44)
                }
            }
        }
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentCard(cornerRadius: CT.radiusLg)
    }

    /// 「11月2日」；不是今年的带上年份。
    static func dateLabel(_ epochSeconds: Int64) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(epochSeconds))
        let calendar = Calendar.current
        let parts = calendar.dateComponents([.year, .month, .day], from: date)
        let md = "\(parts.month ?? 1)月\(parts.day ?? 1)日"
        return parts.year == calendar.component(.year, from: Date()) ? md : "\(parts.year ?? 0)年" + md
    }
}

/// 维护提示卡：功能自己的图标 +「×× 暂时维护中」+ 后台写的原因（和安卓 MaintenanceCard 一致）。
struct ManagedMaintenanceCard: View {
    let feature: String
    let message: String
    let icon: String

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            IconChip(path: icon, tone: .ochre, size: 48, iconSize: 26)
            Text("\(feature)暂时维护中").font(.system(.title2, design: .serif))
            Text(message).font(.subheadline)
            Divider()
            Text("课表、成绩和其他功能照常使用。").font(.caption).foregroundStyle(Color.ctSecondary)
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentCard(cornerRadius: CT.radiusLg)
    }
}

/// 整页维护：页头和原页面一样（小工具里带返回箭头），下面一张维护卡。
struct ManagedMaintenanceView: View {
    let kicker: String
    let title: String
    let message: String
    let icon: String
    var onBack: (() -> Void)? = nil
    @Environment(\.themeAccent) private var accent
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .lastTextBaseline) {
                    if let onBack {
                        Button(action: onBack) {
                            Image(systemName: "chevron.left").font(.title3)
                        }
                        .frame(width: 40, height: 44)
                        .accessibilityLabel("返回小工具")
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        Kicker(text: kicker, color: accent.ctAsTextAccent)
                        Text(title).font(.system(.largeTitle, design: .serif))
                    }
                    Spacer(minLength: 0)
                }
                .padding(.top, 10)
                Hairline()
                ManagedMaintenanceCard(feature: title, message: message, icon: icon)
            }
            .padding(.horizontal, 20)
        }
    }
}

struct NoticeRow: View {
    let item: AppAnnouncement
    let unread: Bool
    var compact = false
    @Environment(\.themeAccent) private var accent

    var body: some View {
        let tint: Color = item.priority == 2 ? .red : (item.action == "rooms" ? accent :
            (item.category == "product" ? .blue : Color(red: 0.31, green: 0.49, blue: 0.38)))
        HStack(alignment: compact ? .center : .top, spacing: 12) {
            Image(systemName: item.priority == 2 ? "exclamationmark.circle" :
                (item.action == "rooms" ? "door.left.hand.open" : (item.category == "product" ? "sparkles" : "bell")))
                .font(.system(size: 18, weight: .medium)).foregroundStyle(tint)
                .frame(width: 39, height: 39).background(tint.opacity(0.13), in: RoundedRectangle(cornerRadius: 14))
            VStack(alignment: .leading, spacing: 5) {
                HStack(spacing: 6) {
                    if unread { Circle().fill(accent).frame(width: 7, height: 7).accessibilityLabel("未读") }
                    Text(item.title).font(.system(size: 15, weight: unread || compact ? .semibold : .medium))
                        .lineLimit(compact ? 1 : 2).foregroundStyle(Color.primary)
                    Spacer(minLength: 0)
                    if !compact {
                        let date = Date(timeIntervalSince1970: Double(item.startsAt))
                        Text(Calendar.current.isDateInToday(date) ? date.formatted(date: .omitted, time: .shortened) : AppServicesView.dateLabel(item.startsAt))
                            .font(.caption2).foregroundStyle(Color.ctSecondary).fixedSize()
                    }
                }
                Text(item.summary).font(.system(size: 13)).foregroundStyle(Color.ctSecondary)
                    .lineSpacing(3).lineLimit(compact ? 1 : 2)
            }.multilineTextAlignment(.leading)
        }.padding(.vertical, 15).contentShape(Rectangle())
    }
}

private struct NoticeImage: View {
    let id: Int32
    let cover: Bool
    let revision: Int32
    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image {
                if cover {
                    Color.clear.aspectRatio(2.38, contentMode: .fit)
                        .overlay { Image(uiImage: image).resizable().scaledToFill() }
                        .clipShape(RoundedRectangle(cornerRadius: 15))
                } else {
                    Image(uiImage: image).resizable().scaledToFit().clipShape(RoundedRectangle(cornerRadius: 12))
                }
            } else {
                Color.clear.frame(height: 1)
            }
        }
        .task(id: "\(id):\(revision)") {
            image = nil
            let result = try? await AppManagementCenter.shared.image(id: id, cover: cover, revision: revision)
            if !Task.isCancelled { image = result }
        }
    }
}

/// 链接逐个交给 UIKit 处理，保留原生打开、长按复制/分享及文字选择。
private struct NoticeLinkedLine: UIViewRepresentable {
    let runs: [NoticeRun]
    let heading: Bool
    let accent: Color
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView()
        view.isEditable = false
        view.isSelectable = true
        view.isScrollEnabled = false
        view.backgroundColor = .clear
        view.textContainerInset = .zero
        view.textContainer.lineFragmentPadding = 0
        view.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return view
    }

    func updateUIView(_ view: UITextView, context: Context) {
        let content = NSMutableAttributedString(string: "")
        let paragraph = NSMutableParagraphStyle()
        paragraph.lineSpacing = 5
        let font = UIFont.preferredFont(forTextStyle: heading ? .headline : .body, compatibleWith: view.traitCollection)
        let strong = font.fontDescriptor.withSymbolicTraits(.traitBold).map { UIFont(descriptor: $0, size: font.pointSize) } ?? font
        for run in runs {
            var attrs: [NSAttributedString.Key: Any] = [
                .font: run.bold ? strong : font, .foregroundColor: UIColor.label, .paragraphStyle: paragraph
            ]
            if !run.url.isEmpty, let url = URL(string: run.url) { attrs[.link] = url }
            content.append(NSAttributedString(string: run.text, attributes: attrs))
        }
        view.linkTextAttributes = [.foregroundColor: UIColor(accent), .underlineStyle: NSUnderlineStyle.single.rawValue]
        if !view.attributedText.isEqual(to: content) { view.attributedText = content }
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UITextView, context: Context) -> CGSize? {
        guard let width = proposal.width, width > 0 else { return nil }
        return uiView.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude))
    }
}

struct NoticeSheet: View {
    let item: AppAnnouncement
    let navigate: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.themeAccent) private var accent
    @State private var height: CGFloat = 470
    @Environment(\.openURL) private var openURL
    @State private var hint = ""

    private var website: URL? {
        item.externalUrl.isEmpty ? nil : URL(string: item.externalUrl)
    }

    private var hasAction: Bool { website != nil || !item.destination.isEmpty }

    private func copy(_ text: String, label: String) {
        UIPasteboard.general.string = text
        hint = label + "已复制"
    }

    private var actions: some View {
        let links = NoticeLinks.shared.urls(item: item)
        let text = NoticeLinks.shared.shareText(item: item)
        return Menu {
            Button { copy(text, label: "公告全文") } label: { Label("复制全文", systemImage: "doc.on.doc") }
            if links.count == 1, let link = links.first {
                Button { copy(link, label: "链接") } label: { Label("复制链接", systemImage: "link") }
            }
            ShareLink(item: text) { Label("分享公告", systemImage: "square.and.arrow.up") }
        } label: {
            Image(systemName: "ellipsis").frame(width: 40, height: 40).contentShape(Rectangle())
        }.accessibilityLabel("公告操作")
    }

    private func accept(_ open: Bool) {
        AppManagementCenter.shared.markRead(item.id)
        if open, let website {
            openURL(website) { opened in
                if !opened { hint = "无法打开网页，请复制链接" }
            }
            return
        }
        dismiss()
        if open && !item.destination.isEmpty { navigate(item.destination) }
    }

    @ViewBuilder private func inline(_ line: String) -> some View {
        let runs = NoticeLinks.shared.runs(line: line)
        if runs.contains(where: { !$0.url.isEmpty }) {
            NoticeLinkedLine(runs: runs, heading: line.hasPrefix("## "), accent: accent)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            runs.reduce(Text("")) { result, run in
                let part = Text(verbatim: run.text)
                return result + (run.bold ? part.bold() : part)
            }
        }
    }

    @ViewBuilder private func lineView(_ line: String) -> some View {
        if line == "![配图](image)" && item.hasImage {
            NoticeImage(id: item.id, cover: false, revision: item.revision)
        } else if line.isEmpty {
            Color.clear.frame(height: 8)
        } else if line.hasPrefix("## ") {
            inline(line).font(.headline).foregroundStyle(Color.primary)
        } else if line.hasPrefix("> ") {
            inline(line).padding(10).frame(maxWidth: .infinity, alignment: .leading)
                .background(accent.opacity(0.08), in: RoundedRectangle(cornerRadius: 9))
        } else {
            inline(line)
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 7) {
                    Image("AppMark").resizable().scaledToFit().frame(width: 24, height: 24).clipShape(RoundedRectangle(cornerRadius: 7))
                    Text("徐小助团队 · " + AppServicesView.dateLabel(item.startsAt)).font(.caption).foregroundStyle(Color.ctSecondary)
                    if item.priority == 2 { Text("紧急").font(.caption.bold()).foregroundStyle(.red) }
                    Spacer()
                    actions
                    Button { dismiss() } label: {
                        Image(systemName: "xmark").font(.caption).foregroundStyle(Color.ctSecondary)
                            .frame(width: 32, height: 32).background(Color.secondary.opacity(0.1), in: Circle())
                    }.accessibilityLabel("关闭")
                }
                if item.hasCover { NoticeImage(id: item.id, cover: true, revision: item.revision) }
                Text(item.title).font(.system(size: 25, weight: .bold, design: .serif))
                VStack(alignment: .leading, spacing: 5) {
                    ForEach(Array(item.body.components(separatedBy: .newlines).enumerated()), id: \.offset) { _, line in
                        lineView(line)
                    }
                }.font(.body).lineSpacing(5).textSelection(.enabled)
                Button { accept(true) } label: {
                    HStack {
                        Text(hasAction ? item.actionLabel : "我知道了")
                        if hasAction { Image(systemName: "arrow.right") }
                    }.font(.body.weight(.semibold)).foregroundStyle(Color.white).frame(maxWidth: .infinity, minHeight: 48)
                        .background(CT.accentSolid, in: Capsule())
                }.padding(.top, 6)
                if let host = website?.host {
                    Text(verbatim: host).font(.caption).foregroundStyle(Color.ctSecondary).frame(maxWidth: .infinity)
                }
                if hasAction {
                    Button("我知道了") { accept(false) }.font(.subheadline).foregroundStyle(Color.ctSecondary)
                        .frame(maxWidth: .infinity, minHeight: 32)
                }
            }.padding(.horizontal, 22).padding(.top, 26).padding(.bottom, 20)
                .background(GeometryReader { geo in
                    Color.clear.onChange(of: geo.size.height, initial: true) { _, h in
                        if h > 0 && abs(height - h) > 1 { height = h }
                    }
                })
        }
        .overlay(alignment: .bottom) {
            if !hint.isEmpty {
                Text(hint).font(.callout).padding(.horizontal, 16).padding(.vertical, 9)
                    .background(.regularMaterial, in: Capsule()).padding(.bottom, 20).allowsHitTesting(false)
            }
        }
        .task(id: hint) {
            guard !hint.isEmpty else { return }
            try? await Task.sleep(nanoseconds: 1_600_000_000)
            if !Task.isCancelled { hint = "" }
        }
        .presentationDetents([.height(min(680, max(260, height))), .large])
            .presentationDragIndicator(.visible).presentationCornerRadius(28)
    }
}
