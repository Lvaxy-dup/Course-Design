import Foundation
import Security
import SharedCore

/// 账号密码存储：**Keychain**（kSecClassGenericPassword），不是 UserDefaults、不是明文文件。
///
/// kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly：
/// - 首次解锁后就能读（App 在后台做自动登录也够用）；
/// - **ThisDeviceOnly**：不随 iCloud Keychain / 备份迁移到别的设备，换机就要重新输。
///
/// 密码由系统在 Keychain 里加密落盘；这里只负责存/取/清，不做任何日志、
/// 不上报、不发给任何第三方。只会交给 :core 的协议客户端直连学校。
enum JwKeychain {
    private static let service = "me.lovexh.xhagent.course.jw"
    private static let account = "jw-credentials"

    private static var baseQuery: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }

    @discardableResult
    static func save(_ credentials: JwCredentials) -> Bool {
        let payload: [String: String] = [
            "u": credentials.username,
            "p": credentials.password,
            "b": credentials.baseUrl,
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: payload) else { return false }
        clear()
        var query = baseQuery
        query[kSecValueData as String] = data
        // 只有首次解锁后可读，而且不跟着备份迁移（ThisDeviceOnly）
        query[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(query as CFDictionary, nil) == errSecSuccess
    }

    static func load() -> JwCredentials? {
        var query = baseQuery
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var item: CFTypeRef?
        guard
            SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
            let data = item as? Data,
            let object = try? JSONSerialization.jsonObject(with: data) as? [String: String],
            let username = object["u"], let password = object["p"],
            !username.isEmpty, !password.isEmpty
        else { return nil }
        return JwCredentials(username: username, password: password, baseUrl: object["b"] ?? "")
    }

    static func clear() {
        SecItemDelete(baseQuery as CFDictionary)
    }
}
