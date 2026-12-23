import Foundation
import SharedCore

/// 「登录一次之后课表自动同步」的 iOS 协调器（和安卓 JwBackgroundRunner 的 Sync 分支对应）。
///
/// 用户原话是「学生登录一次后后面就什么都不用管了」：勾过「记住账号密码」且成功导入过
/// 一次之后，打开 App 就后台把课表抓回来，按上次选过的落地方式直接落库。
///
/// 硬约束（判定全部在 :core 的 JwAutoSync 里，两端一致）：
/// - 没勾记住密码 / 没导入过 / 没有匹配的 Keychain 凭据 → 绝不自动跑任何登录；
/// - 节流：超过 6 小时或跨天才跑一次；失败静默、不立即重试（正方会锁账号）；
/// - 会话过期复用 JwSessionRecovery，**最多自动重登一次**。
///
/// **只读**：只 GET 课表查询页 + POST 课表接口（本来就是查课表），绝不提交任何表单。
final class JwAutoSyncCenter: ObservableObject {

    static let shared = JwAutoSyncCenter()

    @Published private(set) var running = false
    /// 一次性轻提示（成功同步）。HomeShellView 弹完就把它清空。
    @Published var toast: String?
    /// 正在问后台「教务自动同步」开关（最多几秒），期间别再发起一次。
    private var checkingSwitch = false

    /// 打开 App / 进「我的」时调一次。资格 + 节流都在这里判定；不满足就直接返回。
    func maybeRun() {
        guard !running, !checkingSwitch, !JwProfileFetcher.shared.busy else { return }
        let base = JwProtocolSession.shared.baseUrl
        guard !base.isEmpty else { return }
        let settings = sharedStore.current.settings
        let saved = JwProtocolSession.shared.savedCredentials(for: base)
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        guard JwAutoSync.shared.shouldRun(
            settings: settings,
            hasCredentials: saved != nil,
            nowEpochMs: now
        ) else { return }

        // 后台把「教务自动同步」设成维护（学校改版、登录总失败）时不自动登录，免得把账号锁住；
        // 拿不到开关照常同步。和安卓 JwBackgroundRunner 一致，手动登录 / 刷新不受影响。
        checkingSwitch = true
        Task { @MainActor [weak self] in
            let allowed = await AppManagementCenter.shared.allows("jw_sync")
            guard let self else { return }
            self.checkingSwitch = false
            guard allowed, !self.running else { return }
            self.start(base: base, saved: saved, now: now)
        }
    }

    private func start(base: String, saved: JwCredentials?, now: Int64) {
        // 先记一次尝试：跑失败也不会在当天反复去登录
        sharedStore.setJwAutoSyncResult(epochMs: now, success: false)
        running = true
        JwProtocolSession.shared.data.importTimetable(base: base, saved: saved) { [weak self] count, error in
            DispatchQueue.main.async {
                guard let self else { return }
                self.running = false
                if error != nil {
                    // 自动同步失败静默；会话过期由 :core 标记到 sharedJwCache.sessionExpired，
                    // 「我的」页会按需要露出「重新登录」入口。
                    return
                }
                let imported = count?.intValue ?? 0
                guard imported > 0 else { return }
                StoreWatcher.shared.revision += 1
                // 成功给一句轻提示（安卓是 snackbar，这里是 HomeShellView 的 toast）
                self.toast = "已自动同步 " + String(imported) + " 节课"
            }
        }
    }
}
