import Foundation
import Combine
import SharedCore

enum HBPhoneToolPermission: String, CaseIterable, Codable {
    case timetable, academic, charging, social
}

@MainActor
final class HBPhoneTools: ObservableObject {
    static let shared = HBPhoneTools()

    @Published private(set) var enabled: Set<HBPhoneToolPermission> = []
    @Published private(set) var saveFailed = false
    @Published private(set) var pending: AssistantConfirmationUi?
    private var decision: CheckedContinuation<Bool?, Never>?
    private var decisionDeadline: TimeInterval = 0
    private let storage: URL
    private let school = JwProtocolSession.shared
    private let bridge = IosAssistantTools(store: sharedStore, cache: sharedJwCache,
        client: JwProtocolSession.shared.client, friends: sharedFriendStore, orgs: sharedOrgStore)

    private init() {
        let directory = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Handbook", isDirectory: true)
        storage = directory.appendingPathComponent("permissions.json")
        if FileManager.default.fileExists(atPath: storage.path) {
            do {
                enabled = try JSONDecoder().decode(Set<HBPhoneToolPermission>.self, from: Data(contentsOf: storage))
            } catch {
                enabled = []
                saveFailed = true
            }
        } else {
            enabled = Set(HBPhoneToolPermission.allCases)
        }
    }

    func set(_ permission: HBPhoneToolPermission, enabled value: Bool) {
        var next = enabled
        if value { next.insert(permission) } else { next.remove(permission) }
        do {
            var directory = storage.deletingLastPathComponent()
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            var attributes = URLResourceValues()
            attributes.isExcludedFromBackup = true
            try directory.setResourceValues(attributes)
            try JSONEncoder().encode(next).write(to: storage, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            saveFailed = false
        } catch {
            saveFailed = true
            // 存储不可用时仍立即接受撤权，新增授权须保存成功。
            if value { return }
        }
        enabled = next
        if !value, permission == .timetable, let pending {
            respond(to: pending.callId, approved: false)
        }
    }

    var names: [String] {
        AssistantPermissions(timetableEnabled: enabled.contains(.timetable), academicEnabled: enabled.contains(.academic),
                             chargingEnabled: enabled.contains(.charging), socialEnabled: enabled.contains(.social))
            .enabledToolNames()
    }

    private var credentials: JwCredentials? {
        sharedJwCache.current.loginRejected ? nil : school.savedCredentials()
    }

    var expired: Bool { sharedJwCache.current.sessionExpired || sharedJwCache.current.loginRejected }
    private var connected: Bool { !expired && (school.client.hasSession || credentials != nil) }

    // 只缓存供界面展示的布尔值，实际授权和请求仍实时检查。避免在 SwiftUI body 中同步读钥匙串。
    @Published private(set) var displayConnected = false
    func updateConnectionLabel() async {
        let base = school.baseUrl
        var ready = school.client.hasSession
        if !ready && !expired && sharedStore.current.settings.jwAutoLogin {
            ready = await Task.detached(priority: .userInitiated) {
                JwProtocolSession.shared.savedCredentials(for: base) != nil
            }.value
        }
        guard !Task.isCancelled else { return }
        let next = !expired && (school.client.hasSession || ready)
        if displayConnected != next { displayConnected = next }
    }

    func context() throws -> [String: Any] {
        let json = bridge.context(connected: connected)
        return try JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any] ?? [:]
    }

    func shortcuts(for steps: [HBStep]) -> [AssistantShortcut] {
        let names = steps.compactMap { $0.type == "tool_end" && $0.ok == true ? $0.name : nil }
        return bridge.shortcuts(successfulTools: names)
    }

    func parse(_ frame: String) -> IosAssistantCall? { bridge.parseCall(json: frame) }

    func cancel() {
        if let pending { respond(to: pending.callId, approved: false) }
        bridge.cancelQuery()
    }

    func respond(to id: String, approved: Bool?) {
        guard pending?.callId == id, let decision else { return }
        self.decision = nil
        pending = nil
        decision.resume(returning: ProcessInfo.processInfo.systemUptime < decisionDeadline ? approved : nil)
    }

    private func confirm(_ ui: AssistantConfirmationUi, deadline: TimeInterval) async -> Bool? {
        let duration = min(110, deadline - ProcessInfo.processInfo.systemUptime)
        guard duration > 0 else { return nil }
        decisionDeadline = ProcessInfo.processInfo.systemUptime + duration
        let timer = Task {
            try await Task.sleep(nanoseconds: UInt64(duration * 1_000_000_000))
            respond(to: ui.callId, approved: nil)
        }
        defer { timer.cancel() }
        return await withCheckedContinuation { continuation in
            decision = continuation
            pending = ui
        }
    }

    func results(_ calls: [IosAssistantCall], allowed: Set<String>, progress: (String) -> Void) async throws -> Data {
        let deadline = ProcessInfo.processInfo.systemUptime + 160
        var replies: [ClientToolResultItem] = []
        for call in calls {
            try Task.checkCancellation()
            progress("正在执行：" + (call.label.isEmpty ? "手机工具" : call.label) + "…")
            guard allowed.contains(call.name), names.contains(call.name) else {
                replies.append(call.unauthorized())
                continue
            }
            let now = ProcessInfo.processInfo.systemUptime
            guard now < deadline else { replies.append(call.timeout()); continue }
            if call.needsConfirmation {
                let plan = bridge.prepare(call: call)
                if let immediate = plan.immediate {
                    replies.append(immediate)
                    continue
                }
                guard let ui = plan.ui else { throw HBFailure(message: "无法预览这次课表修改。") }
                progress("等你确认：" + ui.title)
                let approved = await confirm(ui, deadline: deadline)
                try Task.checkCancellation()
                guard names.contains(call.name) else { replies.append(call.unauthorized()); continue }
                guard approved == true else {
                    replies.append(call.failure(code: "user_declined", message: approved == nil
                        ? "未在等待时间内确认，本次操作已取消。" : "用户在确认卡片上选择了取消。"))
                    continue
                }
                progress("正在保存本机修改…")
                if let failure = plan.commit() {
                    replies.append(failure)
                    continue
                }
                StoreWatcher.shared.revision += 1
                let widget = WidgetSnapshotWriter.refresh()
                let reminders = await ReminderScheduler.shared.refreshForAssistant()
                let written = await widget.value
                replies.append(plan.savedResult(outputsRefreshed: written && reminders))
            } else {
                do {
                    let reply = try await read(call, deadline: min(deadline, now + 20))
                    replies.append(reply)
                } catch {
                    try Task.checkCancellation()
                    replies.append(call.failure(code: "tool_failed", message: "手机查询失败，请稍后再试。"))
                }
            }
        }
        try Task.checkCancellation()
        let current = allowed.intersection(names)
        let authorized = zip(calls, replies).map { call, reply in
            current.contains(call.name) ? reply : call.unauthorized()
        }
        guard let json = bridge.payload(results: authorized) else {
            throw HBFailure(message: "手机工具结果无法安全提交，请重新提问。")
        }
        return Data(json.utf8)
    }

    private func read(_ call: IosAssistantCall, deadline: TimeInterval) async throws -> ClientToolResultItem {
        switch call.name {
        case "get_charging_status":
            if let reason = AppManagementCenter.shared.maintenance("charging") {
                return call.failure(code: "maintenance", message: String(reason.prefix(240)))
            }
            let center = ChargingCenter.shared
            center.refresh(force: false)
            while center.busy {
                guard ProcessInfo.processInfo.systemUptime < deadline else { return call.timeout() }
                try await Task.sleep(nanoseconds: 100_000_000)
            }
            return call.charging(snapshot: center.snapshot)
        case "get_academic_ranking":
            return try await ranking(call, deadline: deadline)
        default:
            let remaining = max(0, deadline - ProcessInfo.processInfo.systemUptime)
            let saved = call.name == "get_social_availability" || call.name == "get_my_courses" || call.name == "get_next_course"
                ? nil : credentials
            return try await withCheckedThrowingContinuation { continuation in
                bridge.query(call: call, base: school.baseUrl, saved: saved, timeoutMs: Int64(remaining * 1000)) { result, error in
                    if let result { continuation.resume(returning: result) }
                    else { continuation.resume(throwing: error ?? CancellationError()) }
                }
            }
        }
    }

    private func ranking(_ call: IosAssistantCall, deadline: TimeInterval) async throws -> ClientToolResultItem {
        let center = RankingCenter.shared
        if center.report == nil {
            if let reason = AppManagementCenter.shared.maintenance("ranking") {
                return call.failure(code: "maintenance", message: String(reason.prefix(240)))
            }
            if center.busy {
                // 成绩页发起的请求只等待，不随本次对话一起取消。
                while center.busy {
                    guard ProcessInfo.processInfo.systemUptime < deadline else { return call.timeout() }
                    try await Task.sleep(nanoseconds: 100_000_000)
                }
            } else if let saved = credentials {
                let refresh = Task { await center.refresh(saved: saved) }
                let remaining = max(0, deadline - ProcessInfo.processInfo.systemUptime)
                let timer = Task {
                    try await Task.sleep(nanoseconds: UInt64(remaining * 1_000_000_000))
                    refresh.cancel()
                }
                defer { timer.cancel() }
                _ = await withTaskCancellationHandler(operation: { await refresh.value }, onCancel: { refresh.cancel() })
                try Task.checkCancellation()
                if refresh.isCancelled { return call.timeout() }
            }
        }
        guard let report = center.report else {
            if center.needsLogin || (!connected && center.error.isEmpty) {
                return call.failure(code: "jw_login_required", message: "本机尚未连接教务系统，请先在徐小助中登录教务。")
            }
            return call.failure(code: "ranking_unavailable", message: "暂时没有可用的排名或预警报告，请在成绩页刷新后重试。")
        }
        let data = try report.assistantSummary(updatedAt: center.updatedAt, includeClasses: call.includeClassAverages)
        return call.ranking(rowsJson: String(decoding: data, as: UTF8.self))
    }
}

// 只投影回答需要的排名和预警字段。完整报告中的学号及其他个人资料留在本机。
private extension RankingReport {
    func assistantSummary(updatedAt: Int64, includeClasses: Bool) throws -> Data {
        func limited<T>(_ source: [T], count: Int, bytes: Int, project: (T) throws -> [String: Any]) throws -> [[String: Any]] {
            var rows: [[String: Any]] = []
            var size = 2
            for entry in source.prefix(count) {
                let row = try project(entry)
                size += try JSONSerialization.data(withJSONObject: row).count + 1
                if size > bytes { break }
                rows.append(row)
            }
            return rows
        }

        let rows = try limited(batches, count: 10, bytes: 5500) { batch in
            var row: [String: Any] = [
                "batch_name": String(batch.name.prefix(100)), "weighted_rank": batch.weightedRank,
                "gpa_rank": batch.gpaRank, "major_total": batch.majorTotal
            ]
            if batch.weightedScore.isFinite { row["weighted_score"] = batch.weightedScore }
            if batch.gpa.isFinite { row["gpa"] = batch.gpa }
            row["class_name"] = batch.className.map { String($0.prefix(60)) }
            row["class_total"] = batch.classTotal
            row["weighted_class_rank"] = batch.weightedClassRank
            row["gpa_class_rank"] = batch.gpaClassRank
            if let average = batch.stats.majorAverage, average.isFinite { row["major_avg"] = average }
            if includeClasses {
                let classes = batch.stats.classAverages.sorted { $0.isMine && !$1.isMine }
                row["class_averages"] = try limited(classes, count: 15, bytes: 1100) { item in
                    var details: [String: Any] = ["class_name": String(item.name.prefix(60)),
                                                  "count": item.count, "is_mine": item.isMine]
                    if item.avg.isFinite { details["avg"] = item.avg }
                    return details
                }
            }
            return row
        }
        var summary: [String: Any] = ["batches": rows, "total_count": batches.count]
        if updatedAt > 0 { summary["updated_at_ms"] = updatedAt }
        if let warning {
            var details: [String: Any] = ["status": String(warning.status.prefix(60))]
            details["publication"] = warning.publication.map { String($0.name.prefix(100)) }
            if let record = warning.record {
                if record.failedCredits.isFinite { details["failed_credits"] = record.failedCredits }
                details["warning_level"] = String(record.level.prefix(60))
            }
            summary["warning"] = details
        }
        return try JSONSerialization.data(withJSONObject: summary)
    }
}
