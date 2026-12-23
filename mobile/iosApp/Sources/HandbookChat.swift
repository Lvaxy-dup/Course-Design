import Foundation
import Combine
import SharedCore

struct HBCitation: Equatable, Codable, Identifiable {
    var id: String
    var title: String?
    var excerpt: String?
    var edition: String?
}

struct HBStep: Equatable, Codable {
    var type: String?
    var id: String?
    var label: String?
    var title: String?
    var ok: Bool?
    var name: String?
}

struct HBMessage: Equatable, Codable, Identifiable {
    var id: String
    var role: String
    var content: String = ""
    var status: String?
    var citations: [HBCitation]?
    var created_at: Double?
    var steps: [HBStep]?
    var feedback: Int?
}

struct HBConversation: Decodable, Identifiable {
    var id: String
    var title: String?
    var messages: [HBMessage]?
    var generating: Bool?
    var has_more: Bool?
    var updated_at: Double?
}

private struct HBList: Decodable { var conversations: [HBConversation] }
private struct HBSessionReply: Decodable { var csrf_token: String }
private struct HBEvent: Decodable {
    var type: String
    var text: String?
    var content: String?
    var message: String?
    var message_id: String?
    var name: String?
    var label: String?
    var title: String?
    var id: String?
    var ok: Bool?
    var status: String?
    var citation: HBCitation?
    var citations: [HBCitation]?
    var steps: [HBStep]?
    var saved: Bool?
}

private struct HBSavedSession: Codable {
    var cookie = ""
    var expires = 0.0
    var conversation = ""
}

struct HBFailure: LocalizedError {
    var message: String
    var code: Int = 0
    var errorDescription: String? { message }
}

/// 独立于教务和浏览器的会话；禁止重定向携带 Cookie/CSRF。
private final class HBRedirectPolicy: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                    completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}

@MainActor
final class HandbookChatModel: ObservableObject {
    // HomeShell 会卸载非当前标签，保留同一条正在生成的消息及确认卡。
    static let shared = HandbookChatModel()
    private let tools = HBPhoneTools.shared
    @Published private(set) var messages: [HBMessage] = []
    @Published private(set) var conversations: [HBConversation] = []
    @Published private(set) var title = "新对话"
    @Published private(set) var conversationID = ""
    @Published private(set) var ready = false
    @Published private(set) var loading = false
    @Published private(set) var loadingHistory = false
    @Published private(set) var loadingOlder = false
    @Published private(set) var generating = false
    @Published private(set) var remoteGenerating = false
    @Published private(set) var stopping = false
    @Published private(set) var hasMore = false
    @Published private(set) var error: String?
    @Published private(set) var historyError: String?
    @Published private(set) var progress = ""
    @Published private(set) var scrollRevision = 0
    @Published private(set) var feedbackPending: Set<String> = []
    var busy: Bool { loading || loadingOlder || generating || remoteGenerating || stopping }

    private let base = URL(string: "https://assistant.example.invalid/api/")!
    private let decoder = JSONDecoder()
    private let session: URLSession
    private let storage: URL
    private var saved: HBSavedSession
    private var csrf = ""
    private var streamTask: Task<Void, Never>?
    private var historyRevision = 0
    private var waitingForResults = false
    private var bufferedText = ""
    private var textFlush: Task<Void, Never>?

    /// 首段立即显示。后续小片段合并，避免每个网络片段都触发排版、滚动和历史消息遍历。
    private func appendDelta(_ text: String) {
        guard !text.isEmpty else { return }
        if progress != "正在整理回答…" { progress = "正在整理回答…" }
        bufferedText += text
        if messages.last?.content.isEmpty == true { flushText(); return }
        guard textFlush == nil else { return }
        textFlush = Task { [weak self] in
            do { try await Task.sleep(nanoseconds: 60_000_000) } catch { return }
            self?.flushText()
        }
    }

    private func flushText() {
        textFlush?.cancel()
        textFlush = nil
        guard !bufferedText.isEmpty else { return }
        if let index = messages.indices.last, messages[index].role == "assistant" {
            messages[index].content += bufferedText
        }
        bufferedText = ""
    }

    init() {
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = 45
        config.timeoutIntervalForResource = 600
        session = URLSession(configuration: config, delegate: HBRedirectPolicy(), delegateQueue: nil)
        let directory = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Handbook", isDirectory: true)
        storage = directory.appendingPathComponent("session.json")
        saved = (try? Data(contentsOf: storage)).flatMap { try? JSONDecoder().decode(HBSavedSession.self, from: $0) } ?? HBSavedSession()
    }

    private func persist(_ next: HBSavedSession) throws {
        var directory = storage.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var attributes = URLResourceValues(); attributes.isExcludedFromBackup = true
        try directory.setResourceValues(attributes)
        try JSONEncoder().encode(next).write(to: storage, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        saved = next
    }

    private func path(_ id: String) throws -> String {
        guard let uuid = UUID(uuidString: id) else { throw HBFailure(message: "对话编号无法识别，请刷新后重试。") }
        return "conversations/" + uuid.uuidString.lowercased()
    }

    private func request(_ path: String, method: String = "GET", body: [String: Any]? = nil) throws -> URLRequest {
        guard let url = URL(string: path, relativeTo: base)?.absoluteURL, url.host == base.host else {
            throw HBFailure(message: "问答服务地址无效。")
        }
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.setValue("application/json, text/event-stream", forHTTPHeaderField: "Accept")
        if saved.expires > Date().timeIntervalSince1970 && !saved.cookie.isEmpty {
            request.setValue("xh_handbook_session=" + saved.cookie, forHTTPHeaderField: "Cookie")
        }
        if method != "GET" { request.setValue(csrf, forHTTPHeaderField: "X-CSRF-Token") }
        if let body {
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }
        return request
    }

    private func validate(_ response: URLResponse, data: Data? = nil) throws {
        guard let http = response as? HTTPURLResponse else { throw HBFailure(message: "问答服务返回了无法识别的响应。") }
        guard (200..<300).contains(http.statusCode) else {
            let detail = data.flatMap { try? JSONSerialization.jsonObject(with: $0) } as? [String: Any]
            throw HBFailure(message: detail?["detail"] as? String ?? (http.statusCode == 401
                ? "会话已过期，请刷新后重试。" : "问答服务暂时不可用（\(http.statusCode)）"), code: http.statusCode)
        }
    }

    @discardableResult
    private func api(_ path: String, method: String = "GET", body: [String: Any]? = nil) async throws -> Data {
        let (data, response) = try await session.data(for: request(path, method: method, body: body))
        try Task.checkCancellation()
        try validate(response, data: data)
        if path == "session", let http = response as? HTTPURLResponse {
            let headers = http.allHeaderFields.reduce(into: [String: String]()) { result, entry in
                result[String(describing: entry.key)] = String(describing: entry.value)
            }
            if let cookie = HTTPCookie.cookies(withResponseHeaderFields: headers, for: base).first(where: { $0.name == "xh_handbook_session" }) {
                var next = saved
                if cookie.value != saved.cookie { next.conversation = ""; conversations = [] }
                next.cookie = cookie.value
                next.expires = cookie.expiresDate?.timeIntervalSince1970 ?? Date().addingTimeInterval(86400).timeIntervalSince1970
                try persist(next)
            }
        }
        return data
    }

    private func fetch(_ id: String, before: Double? = nil) async throws -> HBConversation {
        let cursor = before.map { "?before=\($0)" } ?? ""
        return try decoder.decode(HBConversation.self, from: await api(path(id) + cursor))
    }

    private func apply(_ conversation: HBConversation?) {
        conversationID = conversation?.id ?? ""
        title = conversation?.title ?? "新对话"
        messages = conversation?.messages ?? []
        hasMore = conversation?.has_more == true
        remoteGenerating = conversation?.generating == true
        error = nil
        scrollRevision += 1
    }

    func load(force: Bool = false) async {
        guard !loading, !generating, !stopping, !loadingOlder, force || !ready else { return }
        loading = true; error = nil
        invalidateHistory()
        defer { loading = false }
        do {
            csrf = try decoder.decode(HBSessionReply.self, from: await api("session")).csrf_token
            if saved.conversation.isEmpty { apply(nil) }
            else {
                do { apply(try await fetch(saved.conversation)) }
                catch let failure as HBFailure where failure.code == 404 {
                    var next = saved; next.conversation = ""; try persist(next); apply(nil)
                }
            }
            ready = true
            await refreshHistory()
        } catch { ready = false; self.error = readable(error) }
    }

    func refreshHistory() async {
        guard ready else { return }
        historyRevision += 1; let version = historyRevision
        loadingHistory = true; historyError = nil
        defer { if historyRevision == version { loadingHistory = false } }
        do {
            let list = try decoder.decode(HBList.self, from: await api("conversations"))
            guard historyRevision == version else { return }
            conversations = list.conversations
            if let current = conversations.first(where: { $0.id == conversationID }) { title = current.title ?? "新对话" }
        } catch { if historyRevision == version { historyError = readable(error) } }
    }

    private func invalidateHistory() {
        // 网络取消不是瞬时的；旧列表结果不能覆盖刚成功的重命名/删除或新 Cookie 会话。
        historyRevision += 1
        loadingHistory = false
    }

    func open(_ id: String) async -> Bool {
        guard ready, !busy else { return false }
        loading = true; error = nil
        defer { loading = false }
        do {
            let conversation = try await fetch(id)
            var next = saved; next.conversation = conversation.id; try persist(next)
            apply(conversation); return true
        } catch { self.error = readable(error); return false }
    }

    func newConversation() -> Bool {
        guard ready, !busy else { return false }
        do { var next = saved; next.conversation = ""; try persist(next); apply(nil); return true }
        catch { self.error = readable(error); return false }
    }

    func rename(_ id: String, title: String) async -> Bool {
        let clean = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard ready, !busy, !clean.isEmpty, clean.count <= 80 else { return false }
        loading = true; error = nil
        invalidateHistory()
        defer { loading = false }
        do {
            try await api(path(id), method: "PATCH", body: ["title": clean])
            if id == conversationID { self.title = clean }
            conversations = conversations.map { var c = $0; if c.id == id { c.title = clean }; return c }
            return true
        } catch { self.error = readable(error); return false }
    }

    func delete(_ id: String) async -> Bool {
        guard ready, !busy else { return false }
        loading = true; error = nil
        invalidateHistory()
        defer { loading = false }
        do {
            try await api(path(id), method: "DELETE", body: [:])
            if saved.conversation == id {
                var next = saved; next.conversation = ""; try persist(next); apply(nil)
            }
            conversations.removeAll { $0.id == id }; return true
        } catch { self.error = readable(error); return false }
    }

    func older() async {
        guard ready, !busy, hasMore, let before = messages.first?.created_at, before > 0 else { return }
        loadingOlder = true; error = nil
        defer { loadingOlder = false }
        do {
            let page = try await fetch(conversationID, before: before)
            let ids = Set(messages.map(\.id))
            messages.insert(contentsOf: (page.messages ?? []).filter { !ids.contains($0.id) }, at: 0)
            hasMore = page.has_more == true
        } catch { self.error = readable(error) }
    }

    func feedback(_ id: String, value: Int) async {
        guard !busy, !feedbackPending.contains(id), (-1...1).contains(value),
              messages.contains(where: { $0.id == id && $0.status == "completed" }), UUID(uuidString: id) != nil else { return }
        feedbackPending.insert(id)
        defer { feedbackPending.remove(id) }
        do {
            try await api("messages/\(id)/feedback", method: "POST", body: ["value": value])
            if let index = messages.firstIndex(where: { $0.id == id }) { messages[index].feedback = value }
        } catch { self.error = readable(error) }
    }

    @discardableResult
    func send(_ raw: String) -> Bool {
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard ready, !busy, !text.isEmpty, text.count <= 4000 else { return false }
        messages.append(HBMessage(id: UUID().uuidString, role: "user", content: text, created_at: Date().timeIntervalSince1970))
        messages.append(HBMessage(id: UUID().uuidString, role: "assistant", status: "generating"))
        generating = true; error = nil; progress = "正在连接…"; scrollRevision += 1
        streamTask = Task { await generate(text) }
        return true
    }

    private func generate(_ text: String) async {
        var done = false
        waitingForResults = false
        defer {
            flushText()
            waitingForResults = false
            streamTask = nil
            if !done, let index = messages.indices.last { messages[index].status = "interrupted" }
            generating = false; progress = ""
            Task { await refreshHistory() }
        }
        do {
            if saved.conversation.isEmpty {
                let c = try decoder.decode(HBConversation.self, from: await api("conversations", method: "POST", body: [:]))
                var next = saved; next.conversation = c.id; try persist(next); conversationID = c.id
            }
            try Task.checkCancellation()
            if stopping { throw CancellationError() }
            let conversationPath = try path(saved.conversation)
            let allowed = tools.names
            var body: [String: Any] = ["request_id": UUID().uuidString.lowercased(), "message": text]
            if !allowed.isEmpty {
                body["client_tools"] = allowed
                body["client_context"] = try tools.context()
            }
            var next = try request(conversationPath + "/stream", method: "POST", body: body)
            var seen = Set<String>()
            var rounds = 0
            while true {
                let (end, calls) = try await receive(next)
                guard end.status == "waiting_tool" else {
                    done = true
                    break
                }
                waitingForResults = end.saved == true
                try Task.checkCancellation()
                guard !stopping else { throw CancellationError() }
                guard waitingForResults, (1...8).contains(calls.count),
                      calls.allSatisfy({ seen.insert($0.callId).inserted }) else {
                    throw HBFailure(message: "手机工具请求未能确认，请刷新对话后重试。")
                }
                rounds += 1
                guard rounds <= 6 else { throw HBFailure(message: "这次调用手机工具次数较多，请拆成几个问题再试。") }
                let payload = try await tools.results(calls, allowed: Set(allowed)) { self.progress = $0 }
                try Task.checkCancellation()
                guard !stopping else { throw CancellationError() }
                progress = "正在提交查询结果…"
                next = try request(conversationPath + "/tool_results", method: "POST")
                next.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
                next.httpBody = payload
            }
        } catch is CancellationError { }
        catch {
            guard !stopping, !Task.isCancelled else { return }
            if waitingForResults {
                do { try await api(path(saved.conversation) + "/stop", method: "POST", body: [:]) }
                catch { remoteGenerating = true }
            }
            self.error = readable(error)
        }
    }

    private func receive(_ request: URLRequest) async throws -> (HBEvent, [IosAssistantCall]) {
        let (bytes, response) = try await session.bytes(for: request)
        try validate(response)
        guard (response as? HTTPURLResponse)?.value(forHTTPHeaderField: "Content-Type")?.hasPrefix("text/event-stream") == true else {
            throw HBFailure(message: "问答服务返回了无法识别的响应。")
        }
        var frame: [String] = []
        var calls: [IosAssistantCall] = []
        var invalidCall = false
        for try await line in bytes.lines {
            try Task.checkCancellation()
            if line.hasPrefix("data:") {
                let value = String(line.dropFirst(5))
                frame.append(value.hasPrefix(" ") ? String(value.dropFirst()) : value)
            }
            guard line.isEmpty, !frame.isEmpty else { continue }
            let json = frame.joined(separator: "\n")
            frame.removeAll(keepingCapacity: true)
            let event = try decoder.decode(HBEvent.self, from: Data(json.utf8))
            if event.type == "meta" { waitingForResults = false }
            if event.type == "tool_request" {
                if calls.count < 8, let call = tools.parse(json) { calls.append(call) }
                else { invalidCall = true }
            }
            apply(event)
            if event.type == "done" { return (event, invalidCall ? [] : calls) }
        }
        throw HBFailure(message: "连接中断，回答可能尚未完成，请刷新对话核实。")
    }

    private func apply(_ event: HBEvent) {
        if event.type == "delta" { appendDelta(event.text ?? ""); return }
        // 工具、引用及结束事件不可被异步文字更新越过。
        flushText()
        guard let index = messages.indices.last else { return }
        switch event.type {
        case "meta": if let id = event.message_id, !id.isEmpty { messages[index].id = id }
        case "status": progress = event.message ?? "正在查阅资料…"
        case "tool_start", "tool_end":
            if event.type == "tool_start" { messages[index].content = ""; progress = event.label ?? "正在查阅资料…" }
            var steps = messages[index].steps ?? []
            steps.removeAll { $0.id == event.id && $0.type == event.type }
            steps.append(HBStep(type: event.type, id: event.id, label: event.label, title: event.title, ok: event.ok, name: event.name))
            messages[index].steps = steps
        case "citation":
            if let citation = event.citation {
                var citations = messages[index].citations ?? []; citations.removeAll { $0.id == citation.id }
                citations.append(citation); messages[index].citations = citations
            }
        case "answer_final", "done":
            messages[index].content = event.content ?? ""
            if event.type == "done", event.status == "waiting_tool" {
                var citations = messages[index].citations ?? []
                for item in event.citations ?? [] {
                    citations.removeAll { $0.id == item.id }
                    citations.append(item)
                }
                messages[index].citations = citations
                var steps = messages[index].steps ?? []
                for step in event.steps ?? [] {
                    steps.removeAll { $0.id == step.id && $0.type == step.type }
                    steps.append(step)
                }
                messages[index].steps = steps
            } else {
                messages[index].citations = event.citations ?? []
                messages[index].steps = event.steps ?? []
            }
            messages[index].status = event.status ?? messages[index].status
            if event.type == "done", event.saved != true { error = "回答未能确认保存，请刷新对话核实。" }
        case "error": error = event.message
        default: break
        }
    }

    func stop() async {
        guard (generating || remoteGenerating), !stopping else { return }
        stopping = true; progress = "正在停止…"
        defer { stopping = false }
        let local = generating && !waitingForResults
        let running = streamTask
        if waitingForResults {
            running?.cancel()
            tools.cancel()
        }
        do {
            if !saved.conversation.isEmpty { try await api(path(saved.conversation) + "/stop", method: "POST", body: [:]) }
            if local {
                // 服务端停生成后会发送 done；超时则结束本地流，保留部分回答供刷新核实。
                for _ in 0..<40 {
                    if !generating { break }
                    try await Task.sleep(nanoseconds: 250_000_000)
                }
                if generating { streamTask?.cancel(); await streamTask?.value }
            } else {
                await running?.value
                var c = try await fetch(saved.conversation)
                for _ in 0..<12 {
                    if c.generating != true { break }
                    try await Task.sleep(nanoseconds: 250_000_000); c = try await fetch(saved.conversation)
                }
                apply(c)
            }
        } catch {
            if !local || !generating { remoteGenerating = true }
            self.error = "停止失败，请重试。" + readable(error)
        }
    }

    private func readable(_ error: Error) -> String {
        if let failure = error as? HBFailure {
            if failure.code == 401 { ready = false }
            return failure.message
        }
        return "暂时无法完成请求，请检查网络并刷新重试。已有对话会保留。"
    }
}
