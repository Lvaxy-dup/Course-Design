import Foundation
import SharedCore

/// 全 App 唯一一份教务协议会话（和安卓 AppContainer.jwClient / jwData 对应）。
///
/// 导入页、我的页刷新、自动同步、只读教务网页的 Cookie 交接都用这一份：
/// 一次登录后共享 Cookie；切换地址/退出登录时由 JwProtocolClient 自己清会话。
/// Kotlin 抛出的异常在 Swift 侧是 NSError，正文在 userInfo["KotlinException"].message。
/// 直接读 localizedDescription 会得到 "The operation couldn’t be completed..."，界面上不可读。
func jwErrorText(_ error: Error) -> String {
    let ns = error as NSError
    if let throwable = ns.userInfo["KotlinException"] as? KotlinThrowable,
       let message = throwable.message, !message.isEmpty {
        return message
    }
    if let message = ns.userInfo[NSLocalizedDescriptionKey] as? String,
       !message.isEmpty, !message.hasPrefix("The operation") {
        return message
    }
    return error.localizedDescription
}

final class JwProtocolSession {
    static let shared = JwProtocolSession()

    let client: JwProtocolClient
    let data: JwDataSync

    private init() {
        let client = JwProtocolClient()
        self.client = client
        self.data = JwDataSync(client: client, store: sharedStore, cache: sharedJwCache)
    }

    /// 当前设置里的教务地址（去掉尾斜杠和误填的 /jwglxt；和 JwUrl.resolve 的输入一致）。
    var baseUrl: String {
        JwUrl.shared.normalizeBase(baseUrl: JwEndpoints.initialBaseUrl)
    }

    /// 地址对得上、且用户勾过「记住账号密码」时，才把 Keychain 里的凭据交给协议层重登。
    func savedCredentials(for base: String? = nil) -> JwCredentials? {
        guard sharedStore.current.settings.jwAutoLogin, let saved = JwKeychain.load() else { return nil }
        let target = (base ?? baseUrl).lowercased()
        guard !target.isEmpty,
              JwUrl.shared.normalizeBase(baseUrl: saved.baseUrl).lowercased() == target else { return nil }
        return saved
    }

    /// 退出登录：清协议 Cookie/内存身份（Keychain 与缓存由调用方一起清）。
    func clear(completion: (() -> Void)? = nil) {
        client.clear { _ in
            DispatchQueue.main.async { completion?() }
        }
    }
}
