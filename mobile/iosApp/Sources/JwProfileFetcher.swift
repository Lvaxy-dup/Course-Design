import Foundation
import SharedCore

/// 「我的」页的取数器：走 :core 的协议客户端读个人信息 / 成绩 / 考试 / 首页菜单 + 头像，
/// 写进 sharedJwCache。和安卓 JwDataSync.refreshProfile 是同一份实现。
///
/// **只读**：只 GET 页面和照片，绝不提交任何报名 / 选课 / 维护表单。
/// 会话过期 → 自动重登一次 → 重试原来那一步的节流在 :core 的 JwSessionRecovery 里；
/// 重登失败不循环提交密码（正方会锁账号）。
final class JwProfileFetcher: ObservableObject {

    static let shared = JwProfileFetcher()

    @Published private(set) var busy = false
    @Published private(set) var status = ""
    /// 最近一次失败的说明（成功时为空）。界面拿来显示一行提示。
    @Published private(set) var message: String?
    /// 每完成一次取数就 +1；界面据此重读 sharedJwCache.current。
    @Published private(set) var revision = 0

    /// 同一时刻只跑一个：自动同步正在跑时先不抢着取数。
    func refresh() {
        guard !busy, !JwAutoSyncCenter.shared.running else { return }
        let base = JwProtocolSession.shared.baseUrl
        guard !base.isEmpty else {
            message = "先填教务系统地址"
            return
        }
        let saved = JwProtocolSession.shared.savedCredentials(for: base)
        busy = true
        message = nil
        status = "正在读取个人信息…"
        JwProtocolSession.shared.data.refreshProfile(base: base, saved: saved, progress: { [weak self] label in
            DispatchQueue.main.async { self?.status = label }
        }) { [weak self] problems, error in
            DispatchQueue.main.async {
                guard let self else { return }
                self.busy = false
                if let error {
                    let text = error.localizedDescription
                    self.status = text
                    self.message = text
                } else if let problems, !problems.isEmpty {
                    let text = problems.joined(separator: "；")
                    self.status = "部分数据未更新：" + text
                    self.message = text
                } else {
                    self.status = "已更新"
                    self.message = nil
                }
                self.revision += 1
            }
        }
    }
}
