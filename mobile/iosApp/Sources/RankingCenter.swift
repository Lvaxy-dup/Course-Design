import Foundation
import SharedCore

/// 总评排名与学业预警（iOS，对应安卓 `ranking/RankingClient.kt`、`RankingModels.kt`、`RankingRepository.kt`）。
///
/// 数据来自 https://ranking.example.invalid 的学生接口：用教务账号密码换一个 Bearer Token，再读本人的排名批次和预警。
/// - Token 只在内存里，退出登录 / 换账号立即清掉；
/// - 不带 Cookie、不跟随重定向（重定向可能把密码或 Token 带去别处）；
/// - 只有默认教务地址才把凭据发给排名服务，自定义地址（含本地假站）一律不发；
/// - 离线缓存放 Application Support 并排除备份，不放「文件」App 能看到的 Documents。

// MARK: - 数据（字段名和接口一致；缺字段按安卓 kotlinx 的默认值补）

struct RankingReport: Codable {
    let studentId: String
    let batches: [RankingBatch]
    let warning: AcademicWarning?

    enum CodingKeys: String, CodingKey {
        case studentId = "student_id", batches, warning
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        studentId = try c.decode(String.self, forKey: .studentId)
        batches = try c.decodeIfPresent([RankingBatch].self, forKey: .batches) ?? []
        warning = try c.decodeIfPresent(AcademicWarning.self, forKey: .warning)
    }
}

struct RankingBatch: Codable, Identifiable {
    let id: Int
    let name: String
    let uploadedAt: String
    let classInfo: RankingClassInfo
    let className: String?
    let classTotal: Int?
    let weightedClassRank: Int?
    let gpaClassRank: Int?
    let weightedRank: Int
    let gpaRank: Int
    let weightedScore: Double
    let gpa: Double
    let majorTotal: Int
    let stats: RankingStats

    enum CodingKeys: String, CodingKey {
        case id = "batch_id", name = "batch_name", uploadedAt = "uploaded_at", classInfo = "class_info"
        case className = "class_name", classTotal = "class_total"
        case weightedClassRank = "weighted_class_rank", gpaClassRank = "gpa_class_rank"
        case weightedRank = "weighted_rank", gpaRank = "gpa_rank", weightedScore = "weighted_score", gpa
        case majorTotal = "major_total", stats
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(Int.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        uploadedAt = try c.decodeIfPresent(String.self, forKey: .uploadedAt) ?? ""
        classInfo = try c.decodeIfPresent(RankingClassInfo.self, forKey: .classInfo) ?? RankingClassInfo()
        className = try c.decodeIfPresent(String.self, forKey: .className)
        classTotal = try c.decodeIfPresent(Int.self, forKey: .classTotal)
        weightedClassRank = try c.decodeIfPresent(Int.self, forKey: .weightedClassRank)
        gpaClassRank = try c.decodeIfPresent(Int.self, forKey: .gpaClassRank)
        weightedRank = try c.decode(Int.self, forKey: .weightedRank)
        gpaRank = try c.decode(Int.self, forKey: .gpaRank)
        weightedScore = try c.decode(Double.self, forKey: .weightedScore)
        gpa = try c.decode(Double.self, forKey: .gpa)
        majorTotal = try c.decode(Int.self, forKey: .majorTotal)
        stats = try c.decodeIfPresent(RankingStats.self, forKey: .stats) ?? RankingStats()
    }
}

struct RankingClassInfo: Codable {
    var enabled = false
    var status = "missing"
    var notes: [String] = []

    enum CodingKeys: String, CodingKey { case enabled, status, notes }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? false
        status = try c.decodeIfPresent(String.self, forKey: .status) ?? "missing"
        notes = try c.decodeIfPresent([String].self, forKey: .notes) ?? []
    }
}

struct RankingStats: Codable {
    var majorAverage: Double?
    var classAverages: [ClassAverage] = []

    enum CodingKeys: String, CodingKey { case majorAverage = "major_avg", classAverages = "class_avgs" }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        majorAverage = try c.decodeIfPresent(Double.self, forKey: .majorAverage)
        classAverages = try c.decodeIfPresent([ClassAverage].self, forKey: .classAverages) ?? []
    }
}

struct ClassAverage: Codable {
    let name: String
    let avg: Double
    let count: Int
    let isMine: Bool

    enum CodingKeys: String, CodingKey { case name = "class_name", avg, count, isMine = "is_mine" }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        avg = try c.decode(Double.self, forKey: .avg)
        count = try c.decode(Int.self, forKey: .count)
        isMine = try c.decodeIfPresent(Bool.self, forKey: .isMine) ?? false
    }
}

struct AcademicWarning: Codable {
    let status: String
    let publication: WarningPublication?
    let record: WarningRecord?
}

struct WarningPublication: Codable {
    let name: String
    let publishedAt: String

    enum CodingKeys: String, CodingKey { case name, publishedAt = "published_at" }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        publishedAt = try c.decodeIfPresent(String.self, forKey: .publishedAt) ?? ""
    }
}

struct WarningRecord: Codable {
    let failedCredits: Double
    let level: String

    enum CodingKeys: String, CodingKey { case failedCredits = "failed_credits", level = "warning_level" }
}

// MARK: - 网络

struct RankingError: Error {
    let status: Int
    let message: String
}

final class RankingClient {
    static let base = "https://ranking.example.invalid"
    private let session: URLSession

    private final class NoRedirect: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }

    init() {
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = 25
        session = URLSession(configuration: config, delegate: NoRedirect(), delegateQueue: nil)
    }

    func login(username: String, password: String) async throws -> String {
        struct Login: Decodable {
            let token: String
            let student_id: String
        }
        let body = try JSONSerialization.data(withJSONObject: ["username": username, "password": password])
        let result = try JSONDecoder().decode(Login.self, from: try await request("/api/student/login", body: body))
        guard result.student_id == username, !result.token.isEmpty else {
            throw RankingError(status: 502, message: "排名服务返回的登录身份不一致")
        }
        return result.token
    }

    func report(token: String, username: String) async throws -> RankingReport {
        let result = try JSONDecoder().decode(RankingReport.self, from: try await request("/api/student/ranks", token: token))
        guard result.studentId == username else { throw RankingError(status: 502, message: "排名数据的身份不一致，未展示") }
        return result
    }

    private func request(_ path: String, token: String? = nil, body: Data? = nil) async throws -> Data {
        guard let url = URL(string: Self.base + path) else { throw RankingError(status: 0, message: "排名服务地址无效") }
        var request = URLRequest(url: url)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("no-store", forHTTPHeaderField: "Cache-Control")
        if let token { request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization") }
        if let body {
            request.httpMethod = "POST"
            request.httpBody = body
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }
        let (data, response) = try await session.data(for: request)
        if data.count > 2_000_000 { throw RankingError(status: 502, message: "排名服务响应过大") }
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(status) else {
            let detail = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["detail"] as? String
            throw RankingError(status: status, message: detail.map { String($0.prefix(300)) } ?? "排名服务暂不可用（\(status)）")
        }
        return data
    }
}

// MARK: - 状态与缓存

@MainActor
final class RankingCenter: ObservableObject {
    static let shared = RankingCenter()

    @Published private(set) var report: RankingReport?
    @Published private(set) var updatedAt: Int64 = 0
    @Published private(set) var busy = false
    @Published private(set) var error = ""
    @Published private(set) var needsLogin = false

    private struct Cached: Codable {
        let report: RankingReport
        let updatedAt: Int64
    }

    private let client = RankingClient()
    private var token = ""
    private var username = ""
    /// 退出 / 换号时 +1：还在路上的请求回来发现代数变了就丢掉结果。
    private var generation = 0

    private static var fileURL: URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return dir.appendingPathComponent("ranking_cache.json")
    }

    private init() {
        if let data = try? Data(contentsOf: Self.fileURL), let cached = try? JSONDecoder().decode(Cached.self, from: data) {
            report = cached.report
            updatedAt = cached.updatedAt
            username = cached.report.studentId
        }
    }

    func clear() {
        generation += 1
        token = ""
        username = ""
        report = nil
        updatedAt = 0
        busy = false
        error = ""
        needsLogin = false
        try? FileManager.default.removeItem(at: Self.fileURL)
    }

    /// 刚登录教务：只有默认教务地址才把凭据交给排名服务（自定义地址、本地假站的账号不能发去生产服务）。
    @discardableResult
    func afterSchoolLogin(base: String, user: String, password: String) async -> String? {
        guard Self.isDefaultSchool(base) else { return nil }
        return await refresh(saved: JwCredentials(username: user.trimmingCharacters(in: .whitespaces), password: password, baseUrl: base),
                             forceLogin: true)
    }

    /// 返回失败说明（成功为 nil）。正在读时再点一次直接忽略。
    @discardableResult
    func refresh(saved: JwCredentials?, forceLogin: Bool = false) async -> String? {
        guard !busy else { return nil }
        let expected = generation
        let validSaved = saved.flatMap { Self.isDefaultSchool($0.baseUrl) ? $0 : nil }
        let user = validSaved?.username.trimmingCharacters(in: .whitespaces) ?? username
        if user != username {
            token = ""
            username = user
            report = nil
            updatedAt = 0
            try? FileManager.default.removeItem(at: Self.fileURL)
        }
        busy = true
        error = ""
        needsLogin = false
        do {
            var session = token
            let authenticated = forceLogin || session.isEmpty
            if authenticated {
                guard let validSaved else { throw RankingError(status: 401, message: "请重新登录教务账号以读取排名和预警") }
                session = try await client.login(username: user, password: validSaved.password)
            }
            let fetched: RankingReport
            do {
                fetched = try await client.report(token: session, username: user)
            } catch let failure as RankingError where failure.status == 401 && validSaved != nil && !authenticated {
                session = try await client.login(username: user, password: validSaved!.password)
                fetched = try await client.report(token: session, username: user)
            }
            guard expected == generation else { return nil }
            let now = Int64(Date().timeIntervalSince1970 * 1000)
            token = session
            report = fetched
            updatedAt = now
            busy = false
            save(Cached(report: fetched, updatedAt: now))
            return nil
        } catch is CancellationError {
            if expected == generation { busy = false }
            return nil
        } catch {
            guard expected == generation else { return nil }
            let failure = error as? RankingError
            let message = failure?.message ?? "排名与预警读取失败，请检查网络后重试"
            if failure?.status == 401 {
                token = ""
                needsLogin = true
            }
            self.error = message
            busy = false
            return message
        }
    }

    private func save(_ cached: Cached) {
        guard let data = try? JSONEncoder().encode(cached) else { return }
        var url = Self.fileURL
        try? FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        guard (try? data.write(to: url, options: [.atomic, .completeFileProtection])) != nil else { return }
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? url.setResourceValues(values)
    }

    private static func isDefaultSchool(_ base: String) -> Bool {
        JwUrl.shared.normalizeBase(baseUrl: base) == JwUrl.shared.normalizeBase(baseUrl: JwUrl.shared.DEFAULT_BASE_URL)
    }
}
